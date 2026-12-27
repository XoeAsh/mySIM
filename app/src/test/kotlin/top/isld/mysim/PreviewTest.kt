package top.isld.mysim

import java.time.LocalDate
import kotlin.test.*

class PreviewTest {
    private val start = LocalDate.of(2026, 1, 31)
    private val feb = LocalDate.of(2026, 2, 28)
    private val mar = LocalDate.of(2026, 3, 31)
    private val c = Card(start = start, carrier = "测试", expiry = feb, fee = "10", renew = -1)

    @Test fun renewalModesAndCycles() {
        val fromOperation = c.copy(renewalMode = RenewalMode.TODAY)
        assertEquals(feb, fromOperation.renewalDate(start))
        assertEquals(mar.minusDays(3), c.renewalDate(start))
        assertEquals(start.plusDays(30), fromOperation.copy(renew = 30).renewalDate(start))
        assertEquals(LocalDate.of(2025,2,28), fromOperation.copy(renew = -12).renewalDate(LocalDate.of(2024,2,29)))
        assertEquals(c, Backup.parse(Backup.export(listOf(c), null)).single())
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

    @Test fun expiryOrderIncludesExpiredCardsFirst() {
        val expired = c.copy(expiry = feb.minusDays(1))
        val older = c.copy(expiry = start)
        val future = c.copy(expiry = mar)
        val permanent = c.copy(expiry = null)
        val cards = listOf(permanent, future, expired, c, older)
        assertEquals(listOf(older, expired, c, future, permanent), cards.sortedBy { it.expiryOrder })
    }

    @Test fun editingBalancePreservesUnchangedHistory() {
        val card = c.copy(currency = "HKD")
        assertEquals("未填写", card.balanceLabel)
        val funded = card.withEditedBalance("10.00", start)
        val renewed = funded.quickRenewed(feb)
        assertEquals("0 HKD", renewed.balanceLabel)
        assertEquals(renewed, renewed.withEditedBalance("0.00", mar))
        val changed = renewed.withEditedBalance("1.25", mar)
        assertEquals("1.25 HKD", changed.balanceLabel)
        assertEquals("1.25", changed.without(changed.records.single()).balance)
        assertEquals("未填写", renewed.withEditedBalance("", mar).balanceLabel)
        assertFailsWith<IllegalArgumentException> { funded.withEditedBalance("-5", feb) }
    }

    @Test fun overdueSchedule() {
        val card = c
        val rows = agenda(listOf(card), start)
        assertEquals(setOf("到期"), rows.map { it.due.label }.toSet())
        assertEquals(feb, card.due?.date)
        assertEquals(7, card.lead)
        assertEquals("到期", agenda(listOf(card), mar).single().due.label)
        assertTrue(agenda(listOf(card.copy(archived = feb)), start).isEmpty())
    }

    @Test fun demoRoundTrip() {
        val cards = demoCards(start)
        assertEquals(cards, Backup.parse(Backup.export(cards, null)))
    }
}
