package top.isld.mysim

import java.time.LocalDate
import kotlin.test.*

class WalletPreviewTest {
    private val day = LocalDate.of(2026, 1, 31)
    private val base = Card(start = day.minusDays(10), expiry = day, fee = "10", carrier = "Demo", planExpiry = day.plusDays(4))
    private val empty = WalletState(emptyList(), DeviceBook())

    @Test fun independentTransactionsAndUndo() {
        val loaded = base.transact(Kind.TOPUP, "30", day, "one")
        val spent = loaded.transact(Kind.SPEND, "12.50", day, "two")
        assertEquals("17.5", spent.balance)
        assertEquals(day, spent.expiry)
        assertEquals(base.planExpiry, spent.planExpiry)
        assertEquals("30", spent.without(spent.records.last()).balance)
        assertEquals("", loaded.without(loaded.records.last()).balance)
        assertFails { spent.without(spent.records.first()) }
        assertFails { spent.transact(Kind.SPEND, "18", day, "") }
        assertFails { spent.transact(Kind.SPEND, "0", day, "") }
        assertFails { spent.transact(Kind.TOPUP, "2", day.minusDays(11), "") }
        val fixed = spent.transact(Kind.ADJUST, "50", day, "statement")
        assertEquals("50", fixed.without(fixed.records.first()).balance)
        assertEquals(fixed, Backup.parse(Backup.export(listOf(fixed), null)).single())
        assertEquals("40", fixed.quickRenewed(day).balance)
    }

    @Test fun forecastUsesTheSameCyclesAsRenewal() {
        val card = base.copy(balance = "25")
        assertEquals(2L, card.availableCycles)
        assertEquals(LocalDate.of(2026, 3, 28), card.forecast(day))
        assertEquals(card.quickRenewed(day).quickRenewed(day).expiry, card.forecast(day))
        assertEquals(day.plusDays(63), card.copy(renewalMode = RenewalMode.TODAY, renew = 30).forecast(day.plusDays(3)))
        assertNull(card.copy(monitor = false).availableCycles)
        assertNull(card.copy(expiry = null).forecast(day))
        assertNull(card.copy(fee = "0").forecast(day))
        assertTrue(card.copy(balance = "0").lowBalance)
        assertFalse(card.copy(balance = "0").archiveOn(day).lowBalance)
    }

    @Test fun notificationNodesAndOverdue() {
        fun at(n: Long, repeat: Int = 3) = scheduleFor(day, day.plusDays(n), listOf(7, 2), repeat)
        assertEquals(Schedule(null, day.minusDays(7)), at(-10))
        assertEquals(Schedule(day.minusDays(7), day.minusDays(2)), at(-5))
        assertEquals(Schedule(day, day.plusDays(3)), at(0))
        assertEquals(Schedule(day.plusDays(3), day.plusDays(6)), at(4))
        assertEquals(Schedule(null, null), at(2, 0))
    }

    @Test fun encryptedRoundTripAndNamedSlots() {
        val slot = Slot(name = "SIM 1", group = "Demo")
        val e = EsimCarrier(name = "Test", slotKey = slot.key)
        val devices = DeviceBook().put(slot).put(e)
        val card = devices.resolve(base.selectCarrier(e)).copy(tags = "a,b", accounts = "sample")
        val archived = card.copy(id = Card(start = day).id).archiveOn(day)
        val input = Transfer(listOf(card, archived), devices, listOf(Operator(name = "Test")), Preferences(sort = 3))
        val restored = Backup.unpack(Backup.pack(input, "trial-passphrase"), "trial-passphrase")
        assertEquals(input, restored)
        for (mode in 0..2) {
            val state = restored.compare(empty, mode).state
            assertEquals(devices, state.devices)
            assertEquals(input.cards, state.cards)
            assertEquals(slot, state.devices.device(state.cards.first()))
            assertNull(state.devices.device(state.cards.last()))
        }
        assertEquals(card, devices.recoverDeleted(card, day))
    }

    @Test fun mergeKeepsSecretsAndIgnoresCollisions() {
        val card = base.copy(iccid = "8900000000000000001", host = "test.invalid", token = "demo")
        val old = empty.copy(cards = listOf(card))
        val incoming = Transfer(listOf(card.copy(name = "Updated"), Card(start = day, iccid = card.iccid)), secrets = false)
        val data = Backup.unpack(Backup.pack(incoming, null))
        assertTrue(data.cards.all { it.token.isEmpty() })
        assertEquals(2, data.compare(old, 0).skipped)
        val merged = data.compare(old, 1)
        assertEquals(1, merged.updated)
        assertEquals(1, merged.skipped)
        assertEquals(card.copy(name = "Updated"), merged.state.cards.single())
        val reset = Transfer(emptyList()).compare(old, 2)
        assertEquals(card, reset.state.library.trash.single().card)
    }

    @Test fun homeSearchFilterAndTrash() {
        val card = base.copy(tags = "Hong Kong，旅行,旅行", accounts = "sample", balance = "1")
        assertEquals(listOf("Hong Kong", "旅行"), card.tags.tokens())
        assertTrue(HomeFilter(tag = "旅行", insufficient = true, unbound = true).accept(card, empty.devices))
        assertTrue(card.matches("sample"))
        val pinned = card.copy(pinned = true, expiry = null)
        assertEquals(pinned, listOf(card, pinned).sortedWith(homeOrder(0)).first())
        val lib = Library(trash = listOf(Removed(card, day)))
        assertEquals(lib, lib.fresh(day.plusDays(29)))
        assertTrue(lib.fresh(day.plusDays(30)).trash.isEmpty())
    }

    @Test fun comparePhoneAndIccidBeforeEditing() {
        val row = SimDetails(0, PHYSICAL, "New", "US", "8900000000000000001", "", "+12025550123")
        val card = base.copy(type = PHYSICAL, dial = "+1", number = "2025550123", iccid = row.iccid)
        val draft = Card(start = day)
        fun item(c: Card) = Comparison(row, row.matches(listOf(c), draft), draft)
        assertFalse(item(card.archiveOn(day)).enabled)
        assertFalse(item(card.copy(iccid = "8900000000000000002")).enabled)
        val plan = compareSims(listOf(item(card)), empty.copy(cards = listOf(card)), setOf(0))
        val updated = plan.state.cards.single()
        assertEquals(card.number, updated.number)
        assertEquals("New", updated.carrier)
        assertTrue(updated.profileActive == true)
        assertFails { compareSims(listOf(item(card), item(card)), empty.copy(cards = listOf(card)), setOf(0)) }
    }

    @Test fun offlineValidationAndPreset() {
        assertTrue(validCheckDigit("490154203237518"))
        assertFalse(validCheckDigit("490154203237519"))
        assertFalse(validCheckDigit("000000000000000"))
        assertTrue(networkDirectory.size > 500)
        val preset = Operator(name = "Test", region = "HK", network = "45400", method = "Test")
        val card = preset.applyTo(base)
        assertEquals("00", card.mnc)
        assertEquals("454", card.mcc)
        assertEquals("+852", card.dial)
        assertEquals("Test", card.keepMethod)
    }
}
