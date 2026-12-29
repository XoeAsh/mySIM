package top.isld.mysim

import java.time.LocalDate
import java.time.ZoneOffset
import java.util.Locale
import kotlin.test.*

class CardToolsTest {
    private val day = LocalDate.of(2028, 2, 29)
    private val original = Card(start = day.minusDays(3), expiry = day, carrier = "Example",
        number = "2025550123", dial = "+1", eid = "89111111111111111111111111111136", iccid = "9".repeat(19))

    @Test fun inactiveProfileShowsBothTails() {
        val row = SimInfoRows.parse(mapOf("sim_id" to "-1", "is_embedded" to "1", "number" to "+12025550123",
            "icc_id" to original.iccid, "eid" to original.eid, "carrier_name" to "无服务", "display_name" to "Example"))
        assertFalse(row.enabled)
        assertEquals("Example", row.carrier)
        assertEquals("+1 ····0123 · ICCID ····9999 · EID", row.summary)
        assertFalse(row.toString().contains(original.number))
        assertEquals("+44 ····0123", SimInfoRows.parse(mapOf("number" to "07700 900123", "country_iso" to "gb")).maskedNumber)
        assertNull(SimInfoRows.parse(emptyMap()).maskedNumber)
    }

    @Test fun simNameAndTextNetworkCodesTakePriority() {
        val row = SimInfoRows.parse(mapOf("spn" to "Home", "display_name" to "Custom", "carrier_name" to "Roaming",
            "carrier_id" to "27", "mcc_string" to "001", "mnc_string" to "007", "mnc" to "7"))
        val card = row.applyTo(original)
        assertEquals("Home", card.carrier)
        assertEquals("27", card.carrierId)
        assertEquals("001 / 007", card.networkCode)
        assertEquals("07", SimInfoRows.parse(mapOf("mnc" to "7")).mnc)
        assertEquals("", SimInfoRows.operator("NO SERVICE", "無服務", "SIM 2"))
        assertEquals("", SimInfoRows.parse(mapOf("carrier_id" to "-1")).carrierId)
        assertEquals(card, SimInfoRows.parse(emptyMap()).applyTo(card))
    }

    @Test fun backupRetainsNewFieldsAndAcceptsOlderCards() {
        val card = original.copy(imei = "123456789012345", mcc = "001", mnc = "01", carrierId = "22", calendarSync = false)
        assertEquals(card, Backup.parse(Backup.export(listOf(card), null)).single())
        val old = JSON.decodeFromString(Card.serializer(), """{"start":"2026-01-01"}""")
        assertTrue(old.calendarSync)
        assertEquals("", old.networkCode)
        assertTrue(card.validNetworkIds())
        assertFalse(card.copy(mcc = "12").validNetworkIds())
        assertFalse(card.copy(mnc = "a1").validNetworkIds())
        assertFalse(card.copy(carrierId = "-1").validNetworkIds())
    }

    private val imei = "123456789012345"
    private val other = "123456789012346"

    @Test fun imeiBarcodeParsing() {
        assertEquals(imei, parseImei(imei))
        assertEquals(imei, parseImei("IMEI 1: " + imei))
        assertNull(parseImei("000000000000000"))
        assertNull(parseImei(imei + other))
    }

    @Test fun scanCode128AndKeepStableDeviceIdentity() {
        val bits = com.google.zxing.oned.Code128Writer().encode(imei, com.google.zxing.BarcodeFormat.CODE_128, 800, 160)
        val pixels = IntArray(bits.width * bits.height) { if (bits.get(it % bits.width, it / bits.width)) -16777216 else -1 }
        assertEquals(imei, Images.imei(com.google.zxing.RGBLuminanceSource(bits.width, bits.height, pixels)))
        val device = Slot(imei)
        val book = DeviceBook().put(device)
        val card = original.copy(type = PHYSICAL).selectSlot(device)
        val corrected = device.copy(imei = other)
        val next = book.put(corrected)
        assertEquals(other, next.resolve(card).imei)
        assertEquals(next, JSON.decodeFromString(DeviceBook.serializer(), JSON.encodeToString(DeviceBook.serializer(), next)))
        assertNotEquals(device.key, next.keyFor(imei))
    }

    @Test fun deviceImportChecksTheWholeFile() {
        val eid = original.eid
        assertEquals(listOf(Triple(imei, "Phone", eid), Triple(other, "Watch", "")),
            Devices.parse("\uFEFFIMEI,name,EID\r\n\"$imei\",Phone,$eid\r\n$other，Watch\n").map { Triple(it.imei, it.name, it.eid) })
        assertFailsWith<IllegalArgumentException> { Devices.parse("$imei,A\n$imei,B") }
        assertFailsWith<IllegalArgumentException> { Devices.parse("$imei,A\n1,Short") }
        assertFailsWith<IllegalArgumentException> { Devices.parse("$imei,  ") }
        assertFailsWith<IllegalArgumentException> { Devices.parse("$imei,A,$eid\n$other,B,$eid") }
    }

    private val secondEid = "3".repeat(32)
    private fun read(eid: String = original.eid, id: String = imei) =
        SimInfoRows.parse(mapOf("sim_id" to "0", "is_embedded" to "1", "eid" to eid)).copy(imei = id)

    @Test fun oldNamesAndSlotKeysSurviveMigration() {
        val local = Slot().key
        val book = DeviceBook().merge(listOf(Device.decode(local, "${original.eid}\nTablet\n$imei"),
            Device.decode(other, "\nPhone")))
        val card = book.imported(original.copy(imei = other))
        assertEquals(imei, card.imei)
        assertEquals(local, card.deviceKey)
        assertEquals("Tablet", book.carrier(card)?.label)
        assertEquals("Tablet·卡1", book.name(card))
        assertEquals("Phone·卡1", book.name(card.copy(type = PHYSICAL, deviceKey = "", imei = other)))
        assertFailsWith<IllegalArgumentException> { book.merge(listOf(Device(other, "Other", original.eid))) }
        assertEquals(local, Devices.parse("$imei,Updated", book).single().key)
        assertEquals(original.eid, Devices.parse("$imei,Updated", book).single().eid)
        assertEquals(card, Backup.parse(Backup.export(listOf(card), null)).single())
    }

    @Test fun legacyRegistrationIsIdempotentAndSkipsAmbiguousLinks() {
        val book = DeviceBook().merge(listOf(Device(imei, "Phone")))
        val cards = listOf(original.copy(imei = imei), original.copy(imei = imei, eid = secondEid),
            original.copy(type = PHYSICAL, imei = other))
        val next = book.register(cards)
        assertEquals(2, next.slots.size)
        assertEquals(2, next.carriers.size)
        assertTrue(next.bySlot.isEmpty())
        assertEquals("Phone·卡1", next.label(next.byImei.getValue(imei)))
        assertEquals("未命名设备·卡1", next.label(next.byImei.getValue(other)))
        assertSame(next, next.register(cards))
        val legacy = original.copy(eid = "", imei = imei)
        val placeholder = book.register(listOf(legacy))
        assertEquals("Phone·卡1", placeholder.name(placeholder.imported(legacy)))
    }

    @Test fun selectedBlankRecordsAreFilledWithoutRenaming() {
        val first = Slot()
        val second = Slot()
        val e = EsimCarrier(name = "Adapter", slotKey = first.key)
        val book = DeviceBook().put(Handset("Travel", listOf(first, second))).put(e)
        val selected = book.resolve(original.selectCarrier(e))
        val card = Backup.parse(Backup.export(listOf(selected), null)).single()
        val plan = book.planRead(card, read())
        val next = plan.patch!!.apply(book)!!
        assertEquals(2, plan.notes.count { "补填" in it })
        assertEquals(first.copy(imei = imei), next.device(card))
        assertEquals(e.copy(eid = original.eid), next.carrier(card))
        assertEquals(second, next.slots[second.key])
        assertEquals("", book.resolve(card).imei)
        assertEquals(imei, next.resolve(card).imei)
        assertEquals(original.eid, next.resolve(card).eid)
        assertNull(plan.patch.apply(book.put(book.owner.getValue(first.key).copy(name = "Changed"))))
        val physical = card.copy(type = PHYSICAL).selectSlot(second)
        val result = book.planRead(physical, read().copy(type = PHYSICAL, eid = ""))
        assertEquals(second.key, result.card.deviceKey)
        assertEquals(imei, result.card.imei)
        assertEquals(e, result.patch!!.apply(book)!!.carriers[e.key])
    }

    @Test fun readCreatesBothRecordsAndRepeatedReadIsIdempotent() {
        val empty = DeviceBook()
        val plan = empty.planRead(original.copy(eid = ""), read())
        val book = plan.patch!!.apply(empty)!!
        assertEquals("未命名设备·卡1", book.name(plan.card))
        assertEquals("未命名设备", book.carrier(plan.card)?.label)
        assertEquals(imei, plan.card.imei)
        assertTrue(empty.slots.isEmpty())
        assertNull(book.planRead(plan.card, read()).patch)
        assertEquals(2, plan.notes.count { "新增" in it })
    }

    @Test fun newEidDisplacesOldCarrierAndNewImeiMovesSameCarrier() {
        val start = DeviceBook().merge(listOf(Device(imei, "Phone", original.eid)))
        val card = start.resolve(original)
        val plan = start.planRead(card, read(secondEid))
        val moved = plan.patch!!.apply(start)!!
        assertEquals("", moved.resolve(card).imei)
        assertEquals(imei, moved.resolve(plan.card).imei)
        assertEquals(1, moved.slots.size)
        assertEquals(2, moved.carriers.size)
        assertTrue(plan.notes.any { "解除" in it })
        val again = moved.planRead(plan.card, read(secondEid, other))
        val next = again.patch!!.apply(moved)!!
        assertEquals(2, next.slots.size)
        assertEquals(other, next.resolve(plan.card).imei)
        assertEquals(1, next.bySlot.size)
    }

    @Test fun noRebindFromIncompleteRead() {
        val start = DeviceBook().merge(listOf(Device(imei, "Phone", original.eid)))
        val card = start.resolve(original)
        val plan = start.planRead(card, read("", other))
        val next = plan.patch!!.apply(start)!!
        assertEquals(imei, plan.card.imei)
        assertEquals(start.bySlot, next.bySlot)
        val inactive = start.planRead(card, read(secondEid, other).copy(enabled = false))
        assertEquals("", inactive.card.imei)
        assertEquals(imei, inactive.patch!!.apply(start)!!.resolve(card).imei)
    }

    @Test fun externalToolsLaunchFirstAndUseTheMatchingGithubPageAsFallback() {
        assertEquals(listOf("im.angry.easyeuicc", "com.simair.app"), externalTools.map { it.packageName })
        for (tool in externalTools) {
            assertTrue(tool.open({ it == tool.packageName }, { error("Should not open a browser") }))
            val calls = mutableListOf<String>()
            assertTrue(tool.open({ calls.add(it); false }, { calls.add(it) }))
            assertEquals(listOf(tool.packageName, tool.github), calls)
            assertTrue(tool.github.startsWith("https://github.com/"))
            assertTrue(tool.description in Language.messages)
            assertFalse(tool.open({ false }, { false }))
        }
    }

    @Test fun deviceImportUsesTheActiveSlotAndPreservesUserNames() {
        val slot = SimInfoRows.parse(mapOf("sim_id" to "0", "eid" to original.eid)).copy(imei = imei)
        val rows = listOf(slot, slot.copy(slot = 1, imei = other, eid = ""))
        val book = DeviceBook().register(listOf(original.copy(imei = imei)))
        val choices = DeviceBook().candidates(rows, emptyList(), "Xiaomi 13").single()
        assertEquals(listOf("Xiaomi 13·卡1", "Xiaomi 13·卡2"), choices.slots.map(choices::label))
        val renamed = book.put(book.handsets.values.single().copy(name = "Personal"))
        assertEquals("Personal", renamed.candidates(rows, emptyList(), "Phone").first().name)
        assertEquals("未命名设备", book.candidates(emptyList(), listOf(original.copy(imei = imei)), "Other").single().name)
    }

    @Test fun inactiveProfilesNeverInheritAnotherSlotsImei() {
        val active = SimInfoRows.parse(mapOf("sim_id" to "1", "eid" to original.eid))
        val inactive = active.copy(slot = -1, enabled = false)
        val rows = matchSlots(listOf(active, inactive, inactive.copy(eid = "")), mapOf(0 to imei, 1 to other))
        assertEquals(listOf(other, "", ""), rows.map { it.imei })
        assertEquals("", inactive.applyTo(original.copy(imei = other)).imei)
        assertEquals(mapOf(0 to imei), RootSimReader.parseImeis(listOf("0 $imei","1 $other","1 $imei","0 $imei","0 denied"), listOf(0,1)))
    }

    @Test fun physicalSlotDoesNotImplyAnEidAndAnUnlinkedCarrierHasNoImei() {
        val s = Slot(imei)
        val e = EsimCarrier(original.eid, "Adapter", s.key)
        val book = DeviceBook().put(s).put(e)
        val physical = original.copy(type = PHYSICAL, eid = "").selectSlot(s)
        assertEquals("", book.resolve(physical).eid)
        assertNull(book.carrier(physical))
        val unlinked = book.put(e.copy(slotKey = ""))
        val c = book.resolve(original)
        assertEquals("", unlinked.resolve(c).imei)
        assertEquals("", unlinked.resolve(c).deviceKey)
        assertEquals(imei, unlinked.resolve(physical).imei)
        assertEquals("", book.removeDevice(book.owner.getValue(s.key).key).resolve(c).imei)
        assertEquals("", book.removeCarrier(e.key).resolve(c).imei)
    }

    @Test fun conflictMovesActiveProfilesOnlyAndLeavesPhysicalAlone() {
        val book = DeviceBook().merge(listOf(Device(imei, "A", original.eid), Device(other, "B", secondEid)))
        val a = book.resolve(original)
        val b = book.resolve(original.copy(eid = secondEid))
        val cards = listOf(a, a.copy(archived = day), a.copy(type = PHYSICAL), b)
        val plan = book.planRead(a, read(original.eid, other))
        val next = plan.patch!!.apply(book)!!
        assertEquals(2, plan.notes.count { "解除" in it })
        assertEquals(listOf(other,imei,imei,""), cards.map { next.resolve(it).imei })
        assertEquals(listOf("B·卡1","","A·卡1",""), cards.map(next::name))
        assertEquals(2, next.carriers.size)
        assertEquals(1, next.bySlot.size)
        assertEquals(other, Backup.parse(Backup.export(listOf(next.resolve(a)), null)).single().imei)
        assertEquals(next, JSON.decodeFromString(DeviceBook.serializer(), JSON.encodeToString(DeviceBook.serializer(), next)))
        assertEquals(next, next.register(cards))
        assertNull(plan.patch.apply(next))
    }

    @Test fun editedTargetCannotBeSilentlyReusedByPendingRead() {
        val slot = Slot(imei)
        val book = DeviceBook().put(slot)
        val plan = book.planRead(original, read())
        assertNull(plan.patch!!.apply(book.put(slot.copy(imei = other))))
        assertNull(plan.patch.apply(book.removeDevice(book.owner.getValue(slot.key).key)))
        val unrelated = Slot(other)
        val result = plan.patch.apply(book.put(unrelated))!!
        assertEquals(unrelated, result.byImei[other])
        assertEquals(imei, result.resolve(plan.card).imei)
    }

    @Test fun rereadingWithoutIdentifiersDoesNotSaveDanglingDraftKeys() {
        val book = DeviceBook()
        val first = book.planRead(original, read())
        val second = book.planRead(first.card, read("", ""))
        assertEquals("", second.card.esimKey)
        assertEquals("", second.card.imei)
        assertEquals("", second.card.eid)
        assertNull(second.patch)
    }

    @Test fun duplicateIdentifiersAndDoubleLinksAreRejected() {
        val a = Slot(imei)
        val e = EsimCarrier(original.eid, slotKey = a.key)
        val book = DeviceBook().put(a).put(e)
        assertFailsWith<IllegalArgumentException> { book.put(Slot(imei)) }
        assertFailsWith<IllegalArgumentException> { book.put(EsimCarrier(original.eid)) }
        val b = EsimCarrier(secondEid, slotKey = a.key)
        assertFailsWith<IllegalArgumentException> { book.copy(carriers = book.carriers + (b.key to b)) }
        assertFailsWith<IllegalArgumentException> { book.put(b.copy(slotKey = "unknown")) }
    }

    @Test fun duplicatesCompareNumbersAndIccidsIndependently() {
        val read = SimInfoRows.parse(mapOf("number" to "+1 202-555-0123", "icc_id" to original.iccid + "F"))
        val draft = Card(start = day)
        val saved = listOf(original, Card(start = day, dial = "+1", number = "(202) 555-0123", archived = day),
            Card(start = day, iccid = original.iccid), Card(start = day, number = original.number, dial = "+44"))
        val matches = read.matches(saved, draft)
        assertEquals(listOf(true to true, true to false, false to true), matches.map { it.samePhone to it.sameIccid })
        assertTrue(read.matches(listOf(original), original).isEmpty())
        assertTrue(read.copy(phone = "", iccid = "").matches(saved, draft.copy(number = original.number)).isEmpty())
        assertTrue(read.matches(listOf(original.copy(number = "2025550124", iccid = "")), draft).isEmpty())
    }

    @Test fun onlyChosenCardsChange() {
        val second = Card(start = day)
        val untouched = Card(start = day)
        val archived = Card(start = day, archived = day)
        val cards = listOf(original, second, untouched, archived)
        val ids = setOf(original.id, second.id, archived.id)
        assertEquals(listOf(untouched, archived), batchChanges(cards, ids, false, day))
        val result = batchChanges(cards, ids, true, day)
        assertEquals(listOf(original.copy(archived = day), second.copy(archived = day), untouched, archived), result)
        assertTrue(expiryEvents(result).isEmpty())
    }

    @Test fun calendarHasOneAllDayEventPerEligibleCard() {
        val event = expiryEvents(listOf(original, original.copy(expiry = null), original.copy(calendarSync = false),
            original.copy(archived = day))).single()
        assertEquals(day.atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli(), event.start)
        assertEquals(day.plusDays(1).atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli(), event.end)
        assertFalse(event.title.contains(original.number))
        assertFalse(event.title.contains(original.eid))
        val next = expiryEvents(listOf(original.copy(expiry = day.plusDays(2)))).single()
        assertEquals(event.card, next.card)
        assertNotEquals(event.start, next.start)
    }

    @Test fun allMessagesHaveMatchingArgumentsAndDataStaysUntranslated() {
        assertEquals(1, Language.column(Locale.forLanguageTag("zh-Hant-HK")))
        assertEquals(0, Language.column(Locale.forLanguageTag("zh-Hans")))
        assertEquals(2, Language.column(Locale.ENGLISH))
        val token = Regex("""\{\d+\}""")
        Language.messages.forEach { (key, values) ->
            assertEquals(3, values.size, key)
            assertTrue(values.none { it.isBlank() }, key)
            assertEquals(1, values.map { token.findAll(it).map { m -> m.value }.toSet() }.distinct().size, key)
        }
        val before = Language.option
        try {
            Language.option = 3
            assertEquals("Add card", tr("添加卡片"))
            assertEquals("Held 1 day", tr("持有 {0} 天", 1L))
            assertEquals("Name{1} · Expires", tr("{0} · 到期", "Name{1}"))
            assertEquals("实体卡", PHYSICAL)
            Language.option = 2
            assertEquals("設定", tr("设置"))
        } finally { Language.option = before }
    }
}
