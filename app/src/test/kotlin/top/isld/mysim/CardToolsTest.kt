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
        val card = original.copy(mcc = "001", mnc = "01", carrierId = "22", calendarSync = false)
        assertEquals(card, Backup.parse(Backup.export(listOf(card), null)).single())
        val old = JSON.decodeFromString(Card.serializer(), """{"start":"2026-01-01"}""")
        assertTrue(old.calendarSync)
        assertEquals("", old.networkCode)
        assertTrue(card.validNetworkIds())
        assertFalse(card.copy(mcc = "12").validNetworkIds())
        assertFalse(card.copy(mnc = "a1").validNetworkIds())
        assertFalse(card.copy(carrierId = "-1").validNetworkIds())
    }

    @Test fun eidImportChecksTheWholeFile() {
        val eid = original.eid
        val next = "0".repeat(31) + "1"
        assertEquals(mapOf(eid to "Phone", next to "Watch"),
            Devices.parse("\uFEFFEID,name\r\n\"$eid\",Phone\r\n$next，Watch\n"))
        assertFailsWith<IllegalArgumentException> { Devices.parse("$eid,A\n$eid,B") }
        assertFailsWith<IllegalArgumentException> { Devices.parse("$eid,A\n1,Short") }
        assertFailsWith<IllegalArgumentException> { Devices.parse("$eid,  ") }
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
