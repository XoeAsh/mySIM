package top.isld.mysim

import java.time.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ModelTest {
    private fun d(s: String) = LocalDate.parse(s)
    private val s = d("2024-01-31")
    private fun card(fee: String = "0", cycle: Int = -1, start: LocalDate = s) = Card(start = start, tariffs = listOf(Tariff(start, fee, cycle)))

    @Test fun periods() {
        val c = card()
        assertEquals(0, c.periods(s.minusDays(1)))
        assertEquals(1, c.periods(d("2024-02-28")))
        assertEquals(2, c.periods(d("2024-02-29")))
        assertEquals(2, c.periods(d("2024-03-30")))
        assertEquals(3, c.periods(d("2024-03-31")))
        for (n in listOf(1, 7, 30, 90, -1, -3, -6, -12)) {
            val next = Cycle.step(s, n)
            assertEquals(1, card(cycle = n).periods(next.minusDays(1)), "$n")
            assertEquals(2, card(cycle = n).periods(next), "$n")
        }
        assertEquals(2, card(cycle = -12, start = d("2024-02-29")).periods(d("2025-02-28")))
    }

    @Test fun costStopsAtExpiry() {
        val c = card("2", 1).copy(initial = "5.1", extra = "0.01", expiry = s.plusDays(1))
        assertEquals("9.11", Card.money(c.cost(s.plusDays(45))))
        assertEquals("5.11", Card.money(c.copy(auto = false).cost(s.plusDays(45))))
    }

    @Test fun priceChangeKeepsHistory() {
        val c = card("10", -1, d("2026-01-15"))
        val today = d("2026-03-20")
        assertEquals("30.00", Card.money(c.cost(today)))
        val next = c.retariffNext("20", -1, today)
        assertEquals("30.00", Card.money(next.cost(today)))
        assertEquals(d("2026-04-15"), next.tariffs.last().from)
        assertEquals("50.00", Card.money(next.cost(d("2026-04-15"))))
        // 再次修改尚未生效的价格应替换它
        val again = next.retariffNext("5", 30, today)
        assertEquals(2, again.tariffs.size)
        assertEquals("35.00", Card.money(again.cost(d("2026-05-14"))))
        assertEquals("40.00", Card.money(again.cost(d("2026-05-15"))))
        assertEquals("60.00", Card.money(c.retariffAll("20", -1).cost(today)))
        Backup.check(again)
    }

    @Test fun restartKeepsTariffsOrdered() {
        val c = card("10", -1, d("2026-01-15")).retariffNext("20", -1, d("2026-03-20"))
        for (day in listOf("2025-12-01", "2026-02-01", "2026-04-15", "2026-06-01")) {
            val r = c.restart(d(day)); Backup.check(r); assertEquals(d(day), r.tariffs.first().from)
        }
        assertEquals("20", c.restart(d("2026-06-01")).tariffs.single().fee)
    }

    @Test fun renewAndUndo() {
        val c = card().copy(expiry = d("2024-01-31"))
        val r = c.renewed(c.renewFrom(c.expiry!!), s, "9.9")
        assertEquals(d("2024-02-29"), r.expiry)
        assertEquals("9.90", Card.money(r.copy(auto = false).cost(s)))
        assertEquals(c.expiry, r.without(r.records[0]).expiry)
        val moved = r.copy(expiry = d("2025-01-01"))
        assertEquals(d("2025-01-01"), moved.without(moved.records[0]).expiry)
    }

    @Test fun keepAliveIsIndependent() {
        val c = card().copy(renew = -1, keep = 180, expiry = d("2025-01-31"))
        assertEquals(s.plusDays(180), c.keepDue)
        val kept = c.copy(records = listOf(Record(kind = Kind.KEEP, date = d("2024-06-01"))))
        assertEquals(d("2024-06-01").plusDays(180), kept.keepDue)
        assertEquals("保号", c.nextDue(s)!!.label)
        assertEquals("保号逾期 1 天", c.status(s.plusDays(181)))
        assertEquals("已过期 1 天", c.status(d("2025-02-01")))
        assertEquals("长期有效", card().status(s))
        assertTrue(c.dueWithin(s.plusDays(160), 30)); assertFalse(c.dueWithin(d("2025-02-01"), 30))
        assertNull(card().nextDue(s))
    }

    @Test fun rates() {
        assertEquals("1.25", card("15", -12).rate(s, true)); assertEquals("0.04", card("15", -12).rate(s, false))
        assertEquals("30.42", card("30", 30).rate(s, true)); assertEquals("1.00", card("30", 30).rate(s, false))
        assertEquals("10.00", card("30", -3).rate(s, true))
    }

    @Test fun milestones() {
        val due = s.plusDays(7)
        assertEquals(listOf(-1, 7, 7, 7, 7, 7, 7, 1, 0, 0, -1), (-1L..9L).map { Milestone.of(due, 7, s.plusDays(it)) })
        assertEquals(-1, Milestone.of(due, -1, due)); assertEquals(0, Milestone.of(due, 0, due))
        assertEquals(due.minusDays(1), Milestone.next(due, 7, s)); assertNull(Milestone.next(due, 7, due))
    }

    @Test fun amountsAndMask() {
        assertEquals("0", Card.amount("  ")); assertEquals("9.5", Card.amount("0009.50")); assertEquals("100", Card.amount("100.00")); assertEquals("0", Card.amount("0.00"))
        for (bad in listOf("-1", "12.333", "12345678901", "1e3", "ABC")) assertFailsWith<IllegalArgumentException> { Card.amount(bad) }
        assertEquals("•••4567", Card.hide("1234567")); assertEquals("12•••6789", Card.hide("123456789")); assertEquals("012••••7890", Card.hide("012-3456-7890"))
    }

    @Test fun dialAndSearch() {
        assertEquals("+852" to "12345678", Dial.split("+852 1234 5678")); assertEquals("+1" to "8435550100", Dial.split("+1 (843) 555-0100"))
        assertNull(Dial.split("12345678")); assertEquals("🇭🇰", Dial.flag("HK")); assertEquals(listOf("HK"), Dial.countries("852"))
        val c = card().copy(dial = "+1", number = "843-555-0100", note = "每半年发一条短信")
        for (q in listOf("", "发一条", "8435550100", "+1 843", "555-0100")) assertTrue(c.matches(q), q)
        assertFalse(c.matches("999"))
    }

    @Test fun activation() {
        for (code in listOf("LPA:1\$test.example\$ABC-123", "LPA:1\$test.example\$ABC\$\$1", "LPA:1\$test.example\$\$1.2.3")) assertEquals(code, Activation.parse(code).code())
        for (bad in listOf("https://example.org", "LPA:1\$\$XYZ", "LPA:1\$test.example\$ABC\$\$2")) assertFailsWith<IllegalArgumentException> { Activation.parse(bad) }
    }
}
