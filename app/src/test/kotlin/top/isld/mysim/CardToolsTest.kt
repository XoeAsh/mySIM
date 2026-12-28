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

    @Test fun deviceImportChecksTheWholeFile() {
        val eid = original.eid
        assertEquals(listOf(Device(imei, "Phone", eid), Device(other, "Watch")),
            Devices.parse("\uFEFFIMEI,name,EID\r\n\"$imei\",Phone,$eid\r\n$other，Watch\n"))
        assertFailsWith<IllegalArgumentException> { Devices.parse("$imei,A\n$imei,B") }
        assertFailsWith<IllegalArgumentException> { Devices.parse("$imei,A\n1,Short") }
        assertFailsWith<IllegalArgumentException> { Devices.parse("$imei,  ") }
        assertFailsWith<IllegalArgumentException> { Devices.parse("$imei,A,$eid\n$other,B,$eid") }
    }

    @Test fun bindingsOverrideManualValuesAndAreExclusive() {
        val device = Device(imei, "Phone", original.eid)
        val book = DeviceBook().merge(listOf(device))
        val mismatched = original.copy(imei = other)
        assertEquals(imei, book.resolve(mismatched).imei)
        assertEquals("Phone", book.name(mismatched))
        assertEquals(other, book.effective(mismatched.copy(type = PHYSICAL)))
        assertEquals("未知设备", book.name(mismatched.copy(eid = "")))
        assertFailsWith<IllegalArgumentException> { book.merge(listOf(device.copy(imei = other))) }
        assertEquals(original.eid, Devices.parse("$imei,Updated", book).single().eid)
        assertNull(book.merge(listOf(device.copy(eid = "")), imei).bound(mismatched))
        assertEquals("Phone", book.name(original.copy(eid = "", imei = imei)))
    }

    @Test fun inactiveProfilesUseOnlyUnambiguousMatches() {
        val active = SimInfoRows.parse(mapOf("sim_id" to "1", "eid" to original.eid))
        val inactive = active.copy(slot = -1, enabled = false)
        val slots = mapOf(0 to imei, 1 to other)
        val rows = matchSlots(listOf(active, inactive, inactive.copy(eid = "")), slots)
        assertEquals(listOf(other, other, ""), rows.map { it.imei })
        assertEquals("", matchSlots(listOf(active, active.copy(slot = 0), inactive), slots).last().imei)
        assertEquals(mapOf(0 to imei), RootSimReader.parseImeis(listOf("0 $imei","1 $other","1 $imei","0 $imei","1 denied"), listOf(0,1)))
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
