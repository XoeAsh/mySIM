package top.isld.mysim

import java.time.LocalDate
import kotlin.test.*

class ArchiveTest {
    private val day = LocalDate.of(2026, 12, 29)
    private val slot = Slot("1".repeat(15))
    private val spare = Slot("2".repeat(15))
    private val chip = EsimCarrier("8".repeat(32), "Adapter", slot.key)
    private val book = DeviceBook().put(slot).put(spare).put(chip)
    private val card = book.resolve(Card(start = day.minusDays(120), eid = chip.eid,
        iccid = "9".repeat(19), number = "123456", balance = "10", records = listOf(Record(kind = Kind.RENEW, date = day))))
    private val physical = card.copy(type = PHYSICAL, esimKey = "", eid = "")

    @Test fun archiveDetachesSingleAndBatchCards() {
        for (c in listOf(card, physical)) {
            val archived = c.archiveOn(day)
            assertEquals(archived, batchChanges(listOf(c), setOf(c.id), true, day).single())
            assertEquals("", archived.esimKey)
            assertEquals("", archived.deviceKey)
            assertEquals(c.imei, archived.imei)
            assertEquals(c.eid, archived.eid)
            assertNull(book.device(archived))
            assertNull(book.carrier(archived))
            assertEquals("", book.name(archived))
            assertNull(archived.due)
        }
    }

    @Test fun legacyArchivesKeepNumbersEvenIfDeviceLibraryChanged() {
        val old = card.copy(archived = day)
        val edited = book.put(slot.copy(imei = "3".repeat(15))).put(chip.copy(eid = "4".repeat(32)))
        for (b in listOf(edited, book.removeCarrier(chip.key), book.removeDevice(book.owner.getValue(slot.key).key), DeviceBook())) {
            assertEquals(card.archiveOn(day), b.resolve(old))
            assertEquals(card.archiveOn(day), b.imported(old))
            assertSame(b, b.register(listOf(old)))
            assertTrue(b.candidates(emptyList(), listOf(old), "Phone").isEmpty())
        }
    }

    @Test fun restoreMatchesIdentifiersAcrossNewRecordKeys() {
        val replacement = Slot(slot.imei)
        val carrier = EsimCarrier(chip.eid, "New carrier", replacement.key)
        val current = DeviceBook().put(replacement).put(carrier)
        for (c in listOf(card, physical)) {
            val archived = Backup.parse(Backup.export(listOf(c.archiveOn(day)), null)).single()
            val result = current.restore(archived)
            assertFalse(result.needsSetup)
            assertEquals(replacement.key, result.card.deviceKey)
            assertEquals(if (c.type == ESIM) carrier.key else "", result.card.esimKey)
            assertNull(result.card.archived)
            assertEquals(c.records, result.card.records)
        }
    }

    @Test fun mismatchedOrMissingRecordsNeverRebindOrDeleteTheCard() {
        val changed = book.put(chip.copy(slotKey = spare.key))
        val archived = card.archiveOn(day)
        for (b in listOf(changed, DeviceBook(), book.removeCarrier(chip.key), book.put(chip.copy(slotKey = "")))) {
            val plan = b.restore(archived)
            assertTrue(plan.needsSetup)
            assertEquals(card.copy(eid = "", imei = "", deviceKey = "", esimKey = ""), plan.card)
            assertEquals(plan.card, b.resolve(plan.card))
        }
        assertEquals(spare, changed.device(card))
        assertEquals(physical, changed.restore(physical.archiveOn(day)).card)
        assertTrue(DeviceBook().restore(physical.archiveOn(day)).needsSetup)
    }

    @Test fun carrierOnlyAndEmptySnapshotsDoNotInventDevices() {
        val unbound = book.removeDevice(book.owner.getValue(slot.key).key)
        val plan = unbound.restore(card.archiveOn(day))
        assertFalse(plan.needsSetup)
        assertEquals(chip.eid, plan.card.eid)
        assertEquals("", plan.card.imei)
        val empty = Card(start = day)
        assertEquals(empty, book.restore(empty.archiveOn(day)).card)
        assertEquals(slot.imei, book.restore(card.archiveOn(day).copy(imei = "")).card.imei)
    }

    @Test fun noExpirySortsAfterDatedAndByShortestHoldingTime() {
        val old = card.copy(start = day.minusYears(3))
        val recent = card.copy(start = day)
        val expiring = old.copy(expiry = day.plusDays(1))
        val expired = old.copy(expiry = day.minusDays(1))
        assertEquals(listOf(expired, expiring, recent, card, old),
            listOf(old, expiring, card, expired, recent).sortedWith(Card.displayOrder))
    }

    @Test fun importAndReadAgreeOnIccidPaddingAndSeparators() {
        val fresh = Card(start = day, iccid = card.iccid.chunked(4).joinToString("-") + "f")
        assertEquals(1, Backup.plan(listOf(fresh), listOf(card)).sameIccid)
        assertEquals(1, Backup.plan(listOf(card, fresh), emptyList()).sameIccid)
        assertEquals("ABCDEF", simKey("AB-CDEF"))
    }
}
