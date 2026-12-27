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
    private fun card(fee: String = "0", cycle: Int = -1, start: LocalDate = s) = Card(start = start, fee = fee, renew = cycle)

    @Test fun renewAndUndo() {
        val c = card().copy(expiry = d("2024-01-31"), balance = "10")
        val r = c.renewed(s, "9.9")
        assertEquals(d("2024-02-29"), r.expiry)
        assertEquals("0.1", r.balance)
        assertEquals(c.expiry, r.without(r.records[0]).expiry)
        val moved = r.copy(expiry = d("2025-01-01"))
        assertEquals(d("2025-01-01"), moved.without(moved.records[0]).expiry)
    }

    @Test fun quickRenewalAndBalanceCorrection() {
        val c = card("5", 30).copy(expiry = s.plusDays(10), balance = "12")
        val first = c.quickRenewed(s)
        val second = first.quickRenewed(s)
        assertEquals(s.plusDays(70), second.expiry)
        assertEquals("2", second.balance)
        assertFailsWith<IllegalArgumentException> { second.quickRenewed(s) }
        val last = second.records.last()
        assertEquals(first, second.without(last))
        val corrected = second.updateBalance("2.00", s)
        assertEquals("2", corrected.without(last).balance)
        assertEquals(second.expiry, second.without(second.records.first()).expiry)
        assertEquals("", c.copy(balance = "").quickRenewed(s).balance)
        assertFailsWith<IllegalArgumentException> { c.copy(expiry = null).quickRenewed(s) }
    }

    @Test fun backdatedRenewalUsesOperationDate() {
        val c = card("8", -1).copy(expiry = s.plusDays(5), balance = "10",
            renewalMode = RenewalMode.TODAY, usageDate = s.plusDays(10))
        val renewed = c.renewed(s, "8")
        assertEquals(d("2024-02-29"), renewed.expiry)
        assertEquals(s, renewed.records.single().date)
        assertEquals(c.usageDate, renewed.usageDate)
        assertEquals(c, renewed.without(renewed.records.single()))
        assertFailsWith<IllegalArgumentException> { renewed.quickRenewed(s) }
        assertFailsWith<IllegalArgumentException> { c.renewed(s.minusDays(1), "0") }
    }

    @Test fun legacyKeepDoesNotScheduleReminders() {
        val c = card().copy(renew = -1, expiry = d("2025-01-31"))
        assertEquals(c.expiry, c.due?.date)
        val kept = c.copy(records = listOf(Record(kind = Kind.KEEP, date = d("2024-06-01"))))
        assertEquals(c.due, kept.due)
        assertEquals("到期", c.due!!.label)
        assertEquals("剩 185 天", c.status(s.plusDays(181)))
        assertEquals("已过期 1 天", c.status(d("2025-02-01")))
        assertEquals("长期有效", card().status(s))
        assertFalse(c.dueWithin(s.plusDays(160), 30)); assertFalse(c.dueWithin(d("2025-02-01"), 30))
        assertNull(card().due)
    }

    @Test fun rates() {
        assertEquals("1.25", Card.money(card("15", -12).rate(RateUnit.MONTH)))
        assertEquals("0.04", Card.money(card("15", -12).rate(RateUnit.DAY)))
        assertEquals("30.42", Card.money(card("30", 30).rate(RateUnit.MONTH)))
        assertEquals("1.00", Card.money(card("30", 30).rate(RateUnit.DAY)))
        assertEquals("10.00", Card.money(card("30", -3).rate(RateUnit.MONTH)))
    }

    @Test fun homeStatusIncludesCardType() {
        val physical = card().copy(type = PHYSICAL, expiry = s.plusDays(3))
        assertEquals("实体卡 · 剩3天", physical.homeStatus(s))
        assertEquals("${s.plusDays(3)} 到期", physical.homeExpiry)
        assertEquals("未设定", physical.copy(expiry = null).homeExpiry)
        val esim = physical.copy(type = ESIM)
        assertEquals("eSIM · 今天到期", esim.homeStatus(s.plusDays(3)))
        assertEquals("eSIM · 已过期1天", esim.homeStatus(s.plusDays(4)))
        assertEquals("eSIM · 长期有效", esim.copy(expiry = null).homeStatus(s))
    }

    @Test fun migrateReminderLead() {
        val active = card().copy(expiry = s.plusDays(5), lead = 3)
        val off = active.copy(lead = -1)
        val archived = off.copy(archived = s)
        val permanent = off.copy(expiry = null)
        assertEquals(3, Milestone.initialLead(listOf(active, archived, permanent)))
        assertEquals(-1, Milestone.initialLead(listOf(off, off.copy(expiry = s))))
        assertEquals(0, Milestone.initialLead(listOf(active.copy(lead = 0))))
        assertEquals(7, Milestone.initialLead(listOf(active, off)))
        assertEquals(7, Milestone.initialLead(emptyList()))
        assertNull(Milestone.next(s.plusDays(2), -1, s))
        assertEquals(s.plusDays(2), Milestone.next(s.plusDays(2), 0, s))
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

    @Test fun rechargeAndUndo() {
        val c = card("3", 30).copy(expiry = s, balance = "2.5")
        val r = c.renewed(s, "-10.20")
        val record = r.records.single()
        assertEquals("12.7", r.balance)
        assertEquals("+10.2", record.balanceChange)
        assertEquals("充值保号", record.title)
        assertEquals(s.plusDays(30), r.expiry)
        assertEquals(c.fee, r.fee)
        assertEquals("2.5", r.without(record).balance)
        assertEquals("3", r.updateBalance("3", s).without(record).balance)
        assertEquals("9.7", r.quickRenewed(s).balance)
        assertFailsWith<IllegalArgumentException> { r.quickRenewed(s).without(record) }
        val blank = c.copy(balance = "").renewed(s, "−9")
        assertEquals("9", blank.balance)
        assertEquals("", blank.without(blank.records.single()).balance)
        assertEquals("0", Card.renewalAmount("-0.00"))
        assertEquals("3", Card.renewalAmount("+3.00"))
        for (bad in listOf("-", "--2", "-0.123", "-10000000000", "1E-5"))
            assertFailsWith<IllegalArgumentException> { c.renewed(s, bad) }
        assertFailsWith<IllegalArgumentException> { c.renewed(s, "-9999999999.99") }
    }

    @Test fun activation() {
        for (raw in listOf("1\$test.example\$ABC-123", "1\$test.example\$ABC\$\$1", "1\$test.example\$\$1.2.3"))
            assertEquals("LPA:$raw", Activation.parse(raw).code())
        for (bad in listOf("2\$test.example\$ABC", "1\$test.example\$ABC\$\$0", "1\$\$ABC", "1\$test.example\$a b"))
            assertFailsWith<IllegalArgumentException> { Activation.parse(bad) }
        for (code in listOf("LPA:1\$test.example\$ABC-123", "LPA:1\$test.example\$ABC\$\$1", "LPA:1\$test.example\$\$1.2.3")) assertEquals(code, Activation.parse(code).code())
        for (bad in listOf("https://example.org", "LPA:1\$\$XYZ", "LPA:1\$test.example\$ABC\$\$2")) assertFailsWith<IllegalArgumentException> { Activation.parse(bad) }
    }
}
