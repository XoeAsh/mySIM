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
        assertEquals("Phone·卡8", book.label(h.slots.last()))
        assertEquals("Phone·SIM7", book.put(h.copy(simZero = true)).label(h.slots.last()))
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
        assertEquals("Phone·卡2", book.label(book.slots.getValue("d")))
        val sim = book.resolve(card.copy(type = ESIM, eid = eid))
        assertEquals("小米·卡2", book.name(sim))
        assertEquals(second, sim.imei)
        assertEquals(second, sim.deviceKey)
        assertEquals(book, decodeBook(JSON.parseToJsonElement(raw)))
        val old = Backup.export(listOf(sim), null).dropLast(1) + ""","devices":$raw}"""
        val migrated = Backup.unpack(old)
        assertEquals(book, migrated.devices)
        assertEquals(migrated, Backup.unpack(Backup.pack(migrated, null)))
        val h = book.owner.getValue(second)
        val renamed = book.put(h.copy(name = "备用机", simZero = true))
        assertEquals("备用机·SIM1", renamed.name(sim))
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
        assertEquals("小米·卡2", imported.name(card.copy(type = ESIM, eid = eid)))
        assertFails { Devices.parse("$first,小米," + "0".repeat(32)) }
        val row = SimDetails(1, PHYSICAL, "SIM", "", "", "", "", imei = second)
        val initial = DeviceBook()
        val read = initial.planRead(card, row, "local:phone")
        val book = read.patch!!.apply(initial)!!
        assertEquals("未命名设备·卡2", book.name(read.card))
        val fill = book.planRead(card, row.copy(slot = 0, imei = first), "local:phone")
        val updated = fill.patch!!.apply(book)!!
        assertEquals(listOf(first, second), updated.handsets.values.single().slots.map { it.imei })
        assertEquals("未命名设备·卡1", updated.name(fill.card))
        assertNull(fill.patch.apply(updated))
    }
}
