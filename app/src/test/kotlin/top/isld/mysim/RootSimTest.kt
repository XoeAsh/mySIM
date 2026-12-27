package top.isld.mysim

import java.time.LocalDate
import kotlin.io.path.createTempDirectory
import kotlin.test.*

class RootSimTest {
    private val card = Card(start = LocalDate.of(2026, 1, 1))
    private val iccid = "89" + "1".repeat(17)
    private val eid = "89" + "2".repeat(30)
    private val row = mapOf("sim_id" to "0", "is_embedded" to "1", "icc_id" to iccid,
        "card_id" to eid, "number" to "+44 7700 900123", "iso_country_code" to "gb")

    @Test fun embedded() {
        val (result, missing) = SimInfoRows.parse(row).applyTo(card)
        assertTrue(missing.isEmpty())
        assertEquals(ESIM, result.type)
        assertEquals(eid, result.eid)
        assertEquals(iccid, result.iccid)
        assertEquals("+44", result.dial)
        assertEquals("7700900123", result.number)
    }

    @Test fun physical() {
        val real = row + mapOf("is_embedded" to "0", "card_id" to (iccid + "F"), "number" to "",
            "phone_number_source_ims" to "+12025550123")
        val (result, missing) = SimInfoRows.parse(real).applyTo(card)
        assertTrue(missing.isEmpty())
        assertEquals(PHYSICAL, result.type)
        assertEquals("", result.eid)
        assertEquals("+1", result.dial)
        assertEquals("2025550123", result.number)
        assertEquals("", SimInfoRows.parse(real + ("eid" to eid)).eid)
    }

    @Test fun retainInactiveAndUnassignedRows() {
        val off = SimInfoRows.parse(row + ("sim_id" to "-1"))
        assertFalse(off.enabled)
        assertEquals(eid, off.applyTo(card).first.eid)
        assertEquals(iccid, off.applyTo(card).first.iccid)
        assertTrue(off.label.startsWith("未启用"))
        assertFalse(off.summary.contains(iccid))
        assertFalse(SimInfoRows.parse(row - "sim_id").enabled)
        assertFalse(SimInfoRows.parse(row + ("uicc_applications_enabled" to "0")).enabled)
        assertTrue(SimInfoRows.parse(row).enabled)
    }

    @Test fun missingValuesPreserveDraft() {
        val draft = card.copy(iccid = iccid, eid = eid, number = "2025550123", dial = "+1", iso = "US")
        val masked = row + mapOf("number" to "***", "card_id" to "1234", "icc_id" to "null")
        val (result, missing) = SimInfoRows.parse(masked).applyTo(draft)
        assertEquals(draft, result)
        assertEquals(3, missing.size)
    }

    @Test fun alternateColumnNames() {
        val detail = SimInfoRows.parse(mapOf("slot_index" to "1", "iccid" to iccid, "eid" to eid,
            "phone_number_source_carrier" to "+447700900123"))
        assertEquals(ESIM, detail.type)
        assertEquals(1, detail.slot)
        assertEquals(eid, detail.eid)
        assertEquals(iccid, detail.iccid)
        assertTrue(detail.phone.isNotEmpty())
    }

    @Test fun snapshotFraming() {
        val dir = createTempDirectory().toFile()
        try {
            val db = ByteArray(512) { it.toByte() }
            val stream = "512\n".toByteArray() + db + "3\nwal0\n".toByteArray()
            RootSimReader.unpack(stream.inputStream(), dir)
            assertContentEquals(db, dir.resolve("telephony.db").readBytes())
            assertEquals("wal", dir.resolve("telephony.db-wal").readText())
            assertFalse(dir.resolve("telephony.db-journal").exists())
            for (bad in listOf("67108865\n", "512\nbad", "abc\n", "0\n")) {
                assertFailsWith<IllegalArgumentException> { RootSimReader.unpack(bad.byteInputStream(), dir) }
            }
        } finally { dir.deleteRecursively() }
    }
}
