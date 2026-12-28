package top.isld.mysim

import java.time.LocalDate
import java.time.ZoneOffset
import java.util.Locale
import kotlin.test.*

class CardToolsTest {
    private val day = LocalDate.of(2028, 2, 29)
    private val original = Card(start = day.minusDays(3), expiry = day, carrier = "Example",
        number = "2025550123", dial = "+1", eid = "8".repeat(32), iccid = "9".repeat(19))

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
        val card = row.applyTo(original).first
        assertEquals("Home", card.carrier)
        assertEquals("27", card.carrierId)
        assertEquals("001 / 007", card.networkCode)
        assertEquals("07", SimInfoRows.parse(mapOf("mnc" to "7")).mnc)
        assertEquals("", SimInfoRows.operator("NO SERVICE", "無服務", "SIM 2"))
        assertEquals("", SimInfoRows.parse(mapOf("carrier_id" to "-1")).carrierId)
        assertEquals(card, SimInfoRows.parse(emptyMap()).applyTo(card).first)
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
        val device = Device(imei, "Phone")
        val book = DeviceBook().merge(listOf(device))
        val card = original.selectDevice(device)
        val corrected = device.copy(imei = other)
        val next = book.merge(listOf(corrected), device.key)
        assertEquals(other, next.resolve(card).imei)
        assertEquals(corrected, Device.decode(corrected.key, corrected.encode()))
        assertNotEquals(device.key, next.keyFor(imei))
    }

    @Test fun deviceImportChecksTheWholeFile() {
        val eid = original.eid
        assertEquals(listOf(Device(imei, "Phone", eid), Device(other, "Watch")),
            Devices.parse("\uFEFFIMEI,name,EID\r\n\"$imei\",Phone,$eid\r\n$other，Watch\n"))
        assertFailsWith<IllegalArgumentException> { Devices.parse("$imei,A\n$imei,B") }
        assertFailsWith<IllegalArgumentException> { Devices.parse("$imei,A\n1,Short") }
        assertFailsWith<IllegalArgumentException> { Devices.parse("$imei,  ") }
        assertFailsWith<IllegalArgumentException> { Devices.parse("$imei,A,$eid\n$other,B,$eid") }
    }

    @Test fun boundEidTakesPriorityForEsim() {
        val device = Device(imei, "Phone", original.eid)
        val book = DeviceBook().merge(listOf(device))
        val mismatched = original.copy(imei = other)
        assertEquals("Phone", book.name(original))
        assertEquals("Phone", book.name(mismatched))
        assertEquals(imei, book.resolve(mismatched).imei)
        assertEquals("Phone", book.name(original.copy(imei = imei)))
        assertEquals("Phone", book.name(original.copy(imei = imei, type = PHYSICAL)))
        assertEquals(device, book.bound(original))
        assertFailsWith<IllegalArgumentException> { book.merge(listOf(Device(other, "Other", original.eid))) }
        assertEquals(original.eid, Devices.parse("$imei,Updated", book).single().eid)
        assertNull(book.merge(listOf(device.copy(eid = "")), imei).bound(mismatched))
    }

    @Test fun registeringNewImeiIsIdempotentAndRetainsCustomNames() {
        val book = DeviceBook().merge(listOf(Device(imei, "Phone")))
        val cards = listOf(original, original.copy(imei = imei), original.copy(imei = other), original.copy(imei = other))
        val next = book.register(cards)
        assertEquals(2, next.entries.size)
        assertEquals("Phone", next.entries.getValue(imei).name)
        assertEquals("未命名设备", next.entries.getValue(other).label)
        assertSame(next, next.register(cards))
        assertSame(book, book.register(listOf(original, original.copy(imei = "1234"))))
        assertEquals("New", next.merge(listOf(Device(other, "New"))).name(cards.last()))
    }

    @Test fun devicesWithNoImeiHaveIndependentKeys() {
        val first = Device("", "Phone")
        val second = Device("", "Tablet", original.eid)
        val book = DeviceBook().merge(listOf(first,second))
        assertEquals(2, book.entries.size)
        assertEquals("Tablet", book.name(original))
        assertEquals(second, book.bound(original))
        val edited = book.merge(listOf(Device(imei, "Tablet", original.eid)), second.key)
        assertEquals(imei, edited.bound(original)?.imei)
        assertEquals(2, edited.entries.size)
        assertEquals(first, edited.entries[first.key])
        assertFalse(second.key in edited.entries)
    }

    @Test fun selectedDeviceWithoutImeiRemainsLinkedAcrossRenameAndCompletion() {
        val first = Device("", "Travel")
        val second = Device("", "Travel")
        val selected = original.selectDevice(first)
        val card = Backup.parse(Backup.export(listOf(selected), null)).single()
        val book = DeviceBook().merge(listOf(first,second))
        assertEquals("Travel", book.name(card))
        assertEquals("", book.resolve(card).imei)
        assertEquals(first.key, card.deviceKey)
        assertEquals(first, Device.decode(first.key, first.encode()))
        val completed = first.copy(imei = imei, name = "Renamed")
        val saved = Device.decode(first.key, completed.encode())
        assertEquals(completed, saved)
        val updated = book.merge(listOf(saved), first.key)
        assertEquals("Renamed", updated.name(card))
        assertEquals("Travel", updated.name(card.selectDevice(second)))
        assertEquals(imei, updated.resolve(card).imei)
        assertEquals("Renamed", updated.name(original.copy(imei = imei)))
        assertEquals("", updated.name(card.selectDevice(null)))
        assertEquals("", updated.name(original))
        assertSame(updated, updated.register(listOf(card, original.copy(imei = imei))))
        assertEquals("Renamed", updated.move(original.eid, imei).bound(original)?.name)
        assertEquals(first.key, Devices.parse("$imei,Updated", updated).single().key)
        assertEquals(imei, Backup.parse(Backup.export(listOf(updated.resolve(card)), null)).single().imei)
        assertEquals("", EidMove(original.eid, other).applyTo(listOf(card)).single().deviceKey)
        assertEquals("", SimInfoRows.parse(emptyMap()).applyTo(card).first.deviceKey)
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
        val choices = book.candidates(rows, emptyList(), "Xiaomi 13", emptyMap())
        assertEquals(listOf("Xiaomi 13（卡槽1）","Xiaomi 13（卡槽2）"), choices.map { it.label })
        val renamed = book.merge(listOf(Device(imei, "Personal")))
        assertEquals("Personal", renamed.candidates(rows, emptyList(), "Phone", emptyMap()).first().label)
        assertEquals("未命名设备", book.candidates(emptyList(), listOf(original.copy(imei = imei)), "Other", emptyMap()).single().label)
    }

    @Test fun inactiveProfilesNeverInheritAnotherSlotsImei() {
        val active = SimInfoRows.parse(mapOf("sim_id" to "1", "eid" to original.eid))
        val inactive = active.copy(slot = -1, enabled = false)
        val rows = matchSlots(listOf(active, inactive, inactive.copy(eid = "")), mapOf(0 to imei, 1 to other))
        assertEquals(listOf(other, "", ""), rows.map { it.imei })
        assertEquals("", inactive.applyTo(original.copy(imei = other)).first.imei)
        assertEquals(mapOf(0 to imei), RootSimReader.parseImeis(listOf("0 $imei","1 $other","1 $imei","0 $imei","0 denied"), listOf(0,1)))
    }

    @Test fun choosingAnImeiDoesNotAttachAnEid() {
        val linked = Device(imei, "Phone", original.eid)
        val blank = original.copy(eid = "")
        assertEquals("", blank.selectDevice(linked).eid)
        val physical = blank.copy(type = PHYSICAL)
        assertEquals(physical.copy(imei = imei, deviceKey = imei), physical.selectDevice(linked))
        assertNull(DeviceBook().merge(listOf(linked)).bound(physical.copy(eid = original.eid)))
    }

    @Test fun moveIncludesArchivedProfilesAndLeavesOtherCardsUntouched() {
        val from = Device(imei, "Source", original.eid)
        val to = Device(other, "Target")
        val book = DeviceBook().merge(listOf(from, to))
        val move = EidMove(original.eid, other)
        val source = original.copy(imei = imei)
        val archived = original.copy(id = "archived", archived = day)
        val physical = source.copy(type = PHYSICAL)
        val unrelated = source.copy(eid = "5".repeat(32))
        val cards = listOf(source, archived, physical, unrelated)
        val after = move.applyTo(cards)
        assertEquals(listOf(source.copy(imei = other), archived.copy(imei = other), physical, unrelated), after)
        val updated = book.move(move.eid, move.imei)
        assertEquals(to.copy(eid = original.eid), updated.bound(source))
        assertEquals("", updated.entries.getValue(imei).eid)
        assertEquals(listOf("Target","Target","Source","Source"), after.map(updated::name))
        assertEquals(updated.entries, updated.move(move.eid, move.imei).entries)
        assertEquals(after, move.applyTo(after))
        assertEquals(other, Backup.parse(Backup.export(listOf(after.first()), null)).single().imei)
    }

    @Test fun migrationRequiresAnAvailableTargetAndPreservesOtherLinks() {
        val source = Device(imei, "A", original.eid)
        val busy = Device(other, "B", "3".repeat(32))
        val book = DeviceBook().merge(listOf(source, busy))
        assertFailsWith<IllegalArgumentException> { book.move(original.eid, other) }
        assertFailsWith<IllegalArgumentException> { book.move(original.eid, "") }
        assertEquals(source, book.bound(original))
        assertEquals(busy, book.source(busy.eid))
        val unlinked = DeviceBook().merge(listOf(Device(other, "C")))
        assertEquals(other, unlinked.move(original.eid, other).bound(original)?.imei)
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
