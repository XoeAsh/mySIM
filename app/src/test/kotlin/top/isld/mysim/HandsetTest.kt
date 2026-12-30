package top.isld.mysim

import java.time.LocalDate
import kotlin.test.*

class HandsetTest {
    private val first = "1".repeat(15)
    private val second = "2".repeat(15)
    private val eid = "89111111111111111111111111111136"
    private val card = Card(start = LocalDate.of(2026, 2, 28), carrier = "Demo")

    @Test fun boundsAndUniqueIdentifiers() {
        assertFails { Handset(" ") }
        assertFails { Handset("Phone", emptyList()) }
        assertFails { Handset("Phone", List(9) { Slot() }) }
        val h = Handset("Phone", List(8) { Slot() })
        val book = DeviceBook().put(h)
        assertEquals("Phone 卡8", book.label(h.slots.last()))
        assertEquals("Phone SIM7", book.put(h.copy(simZero = true)).label(h.slots.last()))
        assertFails { book.put(Handset("Other", h.slots)) }
        assertFails { book.put(Handset("Other", listOf(Slot(first), Slot(first)))) }
        assertEquals(2, book.put(Handset("Phone")).handsets.size)
    }

    @Test fun legacyGroupedSlotsKeepIdentitiesAcrossBackup() {
        val raw = """{"slots":{
            "$second":{"key":"$second","name":"卡2","imei":"$second","group":"小米"},
            "$first":{"key":"$first","name":"卡1","imei":"$first","group":"小米"},
            "c":{"key":"c","name":"Phone（卡槽1）"},
            "d":{"key":"d","name":"Phone（卡槽2）"}},
            "carriers":{"local:00000000-0000-4000-8000-000000000001":{"key":"local:00000000-0000-4000-8000-000000000001","slotKey":"$second","eid":"$eid"}}}"""
        val book = decodeBook(JSON.parseToJsonElement(raw))
        assertEquals(2, book.handsets.size)
        assertEquals("Phone 卡2", book.label(book.slots.getValue("d")))
        val sim = book.resolve(card.copy(type = ESIM, eid = eid))
        assertEquals("小米 卡2", book.name(sim))
        assertEquals(second, sim.imei)
        assertEquals(second, sim.deviceKey)
        assertEquals(book, decodeBook(JSON.parseToJsonElement(raw)))
        val old = Backup.export(listOf(sim), null).dropLast(1) + ""","devices":$raw}"""
        val migrated = Backup.unpack(old)
        assertEquals(book, migrated.devices)
        assertEquals(migrated, Backup.unpack(Backup.pack(migrated, null)))
        val h = book.owner.getValue(second)
        val renamed = book.put(h.copy(name = "备用机", simZero = true))
        assertEquals("备用机 SIM1", renamed.name(sim))
        val reduced = renamed.put(h.copy(slots = h.slots.take(1)))
        assertEquals("", reduced.byEid.getValue(eid).slotKey)
        assertEquals("", book.relink(sim, reduced).imei)
        assertEquals(eid, book.relink(sim, reduced).eid)
        assertEquals(first, reduced.slots.getValue(first).imei)
        val frozen = sim.archiveOn(card.start)
        assertEquals(frozen, book.relink(frozen, reduced))
    }

    @Test fun batchAndSystemReadUseOnePhone() {
        val csv = Devices.parse("$first,小米\n$second,小米,$eid")
        val imported = DeviceBook().merge(csv)
        assertEquals(1, imported.handsets.size)
        assertEquals("小米 卡2", imported.name(card.copy(type = ESIM, eid = eid)))
        assertEquals("0".repeat(32), Devices.parse("$first,小米," + "0".repeat(32)).single().eid)
        val row = SimDetails(1, PHYSICAL, "SIM", "", "", "", "", imei = second)
        val initial = DeviceBook()
        val read = initial.planRead(card, row, "local:phone")
        val book = read.patch!!.apply(initial)!!
        assertEquals("未命名设备 卡2", book.name(read.card))
        val fill = book.planRead(card, row.copy(slot = 0, imei = first), "local:phone")
        val updated = fill.patch!!.apply(book)!!
        assertEquals(listOf(first, second), updated.handsets.values.single().slots.map { it.imei })
        assertEquals("未命名设备 卡1", updated.name(fill.card))
        assertNull(fill.patch.apply(updated))
    }

    @Test fun reorderingKeepsPhysicalCardsAndCarriersWithTheirImei() {
        val phone = Handset("Phone", listOf(Slot(first), Slot(second)))
        val carrier = EsimCarrier(eid = eid, slotKey = phone.slots.first().key)
        val old = DeviceBook().put(phone).put(carrier)
        val physical = card.copy(type = PHYSICAL).selectSlot(phone.slots.last())
        val esim = old.resolve(card.copy(type = ESIM).selectCarrier(carrier))
        val moved = old.put(phone.copy(slots = phone.slots.reversed()))
        assertEquals(physical, old.relink(physical, moved))
        assertEquals(esim, old.relink(esim, moved))
        assertEquals("Phone 卡1", moved.name(physical))
        assertEquals("Phone 卡2", moved.name(esim))
    }

    @Test fun removedShortcutDoesNotShiftLegacyPreferences() {
        assertEquals(listOf(3), Preferences(menu = listOf(2)).checked().menu)
        assertEquals(listOf(1,4,5), Preferences(menu = listOf(1,2,4,5)).checked().menu)
        assertEquals(shortcuts.keys.toList(), Preferences().menu)
    }

    @Test fun warningsDoNotBlockManualEntryOrBackup() {
        val slot = Slot("12345")
        val carrier = EsimCarrier(eid = "789", slotKey = slot.key)
        val book = DeviceBook().put(slot).put(carrier)
        val saved = book.resolve(card.copy(type = ESIM, iccid = "123").selectCarrier(carrier))
        assertEquals("12345", saved.imei)
        assertEquals("789", saved.eid)
        val snapshot = Transfer(listOf(saved), book)
        assertEquals(snapshot, Backup.unpack(Backup.pack(snapshot, null)))
    }

    @Test fun mergeExpandsSlotsAndKeepsBothTypesOfLinks() {
        val source = Handset("A", listOf(Slot(first), Slot(second)))
        val dest = Handset("B", listOf(Slot("333")), simZero = true)
        val a = EsimCarrier("123", slotKey = source.slots.last().key)
        val b = EsimCarrier("456", slotKey = dest.slots.first().key)
        val old = DeviceBook().put(source).put(dest).put(a).put(b)
        val physical = card.copy(type = PHYSICAL).selectSlot(source.slots.last())
        val previous = card.copy(type = PHYSICAL).selectSlot(dest.slots.first())
        val plan = old.combine(source, dest, listOf(2, 0))
        val book = plan.book
        assertEquals(listOf(second, "", first), book.handsets.values.single().slots.map { it.imei })
        assertEquals("B SIM0", book.name(plan.relink(physical)))
        assertEquals(second, plan.relink(previous).imei)
        assertEquals("B SIM2", book.name(plan.relink(physical.selectSlot(source.slots.first()))))
        assertEquals(second, plan.relink(card.copy(type = ESIM).selectCarrier(a)).imei)
        assertEquals("", plan.relink(card.copy(type = ESIM).selectCarrier(b)).imei)
        assertEquals("", book.byEid.getValue("456").slotKey)
        assertEquals(previous.archiveOn(card.start), plan.relink(previous.archiveOn(card.start)))
        assertEquals("333", old.device(previous)?.imei)
        assertFails { old.combine(source, dest, listOf(0, 0)) }
        assertFails { old.combine(source, dest, listOf(1, 8)) }
        assertFails { old.combine(source, dest, listOf(1)) }
        assertFails { old.combine(source, source, listOf(0, 1)) }
        val saved = Transfer(listOf(plan.relink(physical)), book)
        assertEquals(saved, Backup.unpack(Backup.pack(saved, null)))
    }

    @Test fun emptySlotDoesNotEraseTargetAndNonstandardIdsStillMatch() {
        val source = Handset("A")
        val dest = Handset("B", listOf(Slot("123")))
        val medium = EsimCarrier("456", slotKey = source.slots.single().key)
        val old = DeviceBook().put(source).put(dest).put(medium)
        val book = old.combine(source, dest, listOf(0)).book
        val sim = card.copy(type = ESIM, eid = "456")
        assertEquals("123", book.resolve(sim).imei)
        assertEquals("B 卡1", book.name(card.copy(type = PHYSICAL, imei = "123")))
        val read = book.planRead(card, SimDetails(0, ESIM, "Test", "", "", "456", "", imei = "123"))
        assertNull(read.patch)
        assertEquals("123", read.card.imei)
        assertEquals(medium.key, read.card.esimKey)
    }
}
