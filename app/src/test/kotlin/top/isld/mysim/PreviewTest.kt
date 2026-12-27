package top.isld.mysim

import java.time.LocalDate
import kotlin.test.*

class PreviewTest {
    private val start = LocalDate.of(2026, 1, 31)
    private val feb = LocalDate.of(2026, 2, 28)
    private val mar = LocalDate.of(2026, 3, 31)
    private val c = Card(start = start, carrier = "测试", tariffs = listOf(Tariff(start, "10", -1)))

    @Test fun rollingRenewalAndStableBilling() {
        assertEquals(feb, c.renewFrom(start))
        assertEquals(mar.minusDays(3), c.renewFrom(feb))
        assertEquals(start.plusDays(30), c.copy(renew = 30).renewFrom(start))
        assertEquals(LocalDate.of(2025,2,28), c.copy(renew = -12).renewFrom(LocalDate.of(2024,2,29)))
        val changed = c.retariffNext("15", -1, start)
        assertEquals(mar, changed.nextPeriod(feb))
        assertEquals("25.00", Card.money(changed.cost(mar.minusDays(1))))
        assertEquals("40.00", Card.money(changed.cost(mar)))
        assertEquals(changed, Backup.parse(Backup.export(listOf(changed), null)).single())
    }

    @Test fun stillCollectsArrears() {
        val first = LocalDate.of(2026,1,1)
        val old = Card(start = first, expiry = start, tariffs = listOf(Tariff(first, "10", -1)))
        val apr = mar.plusDays(1)
        assertEquals("10.00", Card.money(old.cost(apr)))
        assertEquals("40.00", Card.money(old.renewed(apr.plusMonths(1), apr, "0").cost(apr)))
        assertFailsWith<IllegalArgumentException> { old.renewed(first, apr, "0") }
    }

    @Test fun billingToggleProtectsHistory() {
        val off = c.withBilling(false, start)
        assertEquals(1L, off.periods(mar))
        assertEquals(c, off.withBilling(true, start))
        val on = off.withBilling(true, feb)
        assertEquals(1L, on.periods(feb))
        assertEquals(2L, on.periods(mar))
        assertEquals(3L, on.periods(mar.plusMonths(1)))
        assertEquals(0L, c.copy(auto = false).withBilling(true, feb).periods(feb))
        val changed = c.retariffNext("20", -1, start).withBilling(false, start).withBilling(true, feb)
        assertEquals("30.00", Card.money(changed.cost(mar)))
    }

    @Test fun cashAndConsumption() {
        val topup = Record(kind = Kind.TOPUP, date = feb, amount = "100", deposit = true)
        val loaded = c.copy(records = listOf(topup))
        assertEquals("0.00", Card.money(loaded.paid(start)))
        assertEquals("100.00", Card.money(loaded.paid(feb)))
        assertEquals("20.00", Card.money(loaded.cost(feb)))
        assertEquals("120.00", Card.money(c.copy(records = listOf(topup.copy(deposit = false))).cost(feb)))
    }

    @Test fun exportCannotSilentlyDowngrade() {
        assertFailsWith<IllegalArgumentException> { Backup.exportChecked(listOf(c), true, null, true) }
        assertFailsWith<IllegalArgumentException> { Backup.exportChecked(listOf(c), false, "passphrase", true) }
        val encrypted = Backup.exportChecked(listOf(c), true, "passphrase", true)
        assertFailsWith<PasswordRequired> { Backup.parse(encrypted) }
        assertEquals(listOf(c), Backup.parse(encrypted, "passphrase"))
    }

    @Test fun duplicatesAndMissingId() {
        val a = c.copy(iccid = "1234 F")
        val b = Card(start = start, iccid = "1234f")
        assertEquals(ImportPlan(listOf(a), 0, 1), Backup.plan(listOf(a,b), emptyList()))
        val v3 = """{"format":"mySIM","version":3,"cards":[{"start":"2026-01-31"}]}"""
        assertFailsWith<IllegalArgumentException> { Backup.parse(v3) }
        assertEquals(c.id, Backup.parse(v3.replace("\"start\"", "\"id\":\"${c.id}\",\"start\"")).single().id)
        assertFailsWith<IllegalArgumentException> { Backup.check(c.copy(renew = 36501)) }
    }

    @Test fun overdueAndForecast() {
        val card = c.copy(keep = 28, expiry = feb, keepLead = 3)
        val rows = agenda(listOf(card), start)
        assertEquals(setOf("扣费", "保号", "到期"), rows.map { it.due.label }.toSet())
        assertEquals(3, card.leadFor("保号"))
        assertEquals(7, card.leadFor("到期"))
        assertEquals("到期", agenda(listOf(card), mar).single().due.label)
        assertTrue(agenda(listOf(card.copy(archived = feb)), start).isEmpty())
        assertEquals(1L, card.copy(archived = start).periods(feb))
        val daily = c.retariffAll("1", 1)
        assertEquals(30, agenda(listOf(daily), start).size)
        assertEquals(0, agenda(listOf(daily.withBilling(false, start)), start).size)
        val newFee = c.retariffNext("22", -1, start)
        assertEquals("22", agenda(listOf(newFee), start).single().fee.toString())
    }

    @Test fun demoRoundTrip() {
        val cards = demoCards(start)
        assertEquals(cards, Backup.parse(Backup.export(cards, null)))
    }
}
