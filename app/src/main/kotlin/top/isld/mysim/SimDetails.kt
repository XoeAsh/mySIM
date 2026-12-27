package top.isld.mysim

/** 只保留导入所需字段，不把原始数据写进日志或保存状态。 */
internal class SimDetails(
    val slot: Int,
    val type: String,
    val carrier: String,
    private val country: String,
    val iccid: String,
    val eid: String,
    val phone: String,
    val enabled: Boolean = slot >= 0,
) {
    val label get() = (if (enabled) "卡 ${slot + 1}" else "未启用") + " · $type  $carrier"
    val summary get() = listOfNotNull(
        "ICCID ····${iccid.takeLast(4)}".takeIf { iccid.isNotBlank() },
        "EID".takeIf { eid.isNotBlank() }, "手机号".takeIf { phone.isNotBlank() },
    ).joinToString(" · ").ifEmpty { "未读到卡号和手机号" }

    fun applyTo(into: Card): Pair<Card, List<String>> {
        val region = country.uppercase()
        val split = Dial.split(phone, region)
        val number = split?.second ?: phone.removePrefix("+")
        val zones = split?.let { Dial.countries(it.first) }.orEmpty()
        val regionDial = Dial.codeForCountry(region)
        val keepPhone = number.isEmpty() && into.number.isNotEmpty()
        val card = into.copy(
            type = type, carrier = carrier.take(80).ifEmpty { into.carrier },
            iccid = iccid.ifEmpty { into.iccid }, eid = eid.ifEmpty { into.eid }, number = number.ifEmpty { into.number },
            dial = if (keepPhone) into.dial else split?.first ?: regionDial ?: into.dial,
            iso = if (keepPhone) into.iso else if (split == null) region.takeIf { regionDial != null } ?: into.iso
                else if (region in zones) region else zones.singleOrNull() ?: into.iso,
        )
        return card to listOfNotNull("号码".takeIf { number.isEmpty() }, "ICCID".takeIf { iccid.isEmpty() },
            "EID".takeIf { type == ESIM && eid.isEmpty() })
    }
}

internal object SimInfoRows {
    private val slots = listOf("sim_id", "sim_slot_index", "slot_index", "slot_id")
    private val iccids = listOf("icc_id", "iccid")
    private val eids = listOf("eid", "card_id", "card_string")
    private val numbers = listOf("number", "phone_number_source_carrier", "phone_number_source_ims",
        "phone_number_source_uicc", "phone_number", "line1_number", "msisdn")
    private val names = listOf("carrier_name", "display_name")
    private val countries = listOf("iso_country_code", "country_iso")
    val columns = slots + iccids + eids + numbers + names + countries + listOf("is_embedded", "uicc_applications_enabled")

    private val iccidPattern = Regex("[0-9]{15,22}[Ff]?")
    private val eidPattern = Regex("[0-9]{32}")
    private val numberPattern = Regex("[+]?[0-9 ()-]{3,32}")

    fun parse(row: Map<String, String>): SimDetails {
        fun values(keys: List<String>) = keys.asSequence().mapNotNull { row[it]?.trim() }
            .filterNot { it.isBlank() || it.equals("null", true) }
        val slot = values(slots).firstOrNull()?.toIntOrNull() ?: -1
        val enabled = slot >= 0 && row["uicc_applications_enabled"]?.lowercase() !in listOf("0", "false")
        val iccid = values(iccids).firstOrNull { iccidPattern.matches(it) && it.any { c -> c in '1'..'9' } }.orEmpty()
        val eid = values(eids).firstOrNull { eidPattern.matches(it) && it.any { c -> c != '0' } }.orEmpty()
        val embedded = when (row["is_embedded"]?.lowercase()) {
            "1", "true" -> true
            "0", "false" -> false
            else -> eid.isNotEmpty()
        }
        val phone = values(numbers).firstOrNull { numberPattern.matches(it) && it.count(Char::isDigit) >= 3 && it.any { c -> c in '1'..'9' } }.orEmpty()
        return SimDetails(slot, if (embedded) ESIM else PHYSICAL, values(names).firstOrNull().orEmpty(),
            values(countries).firstOrNull { it.length == 2 }.orEmpty(), iccid, if (embedded) eid else "", phone, enabled)
    }
}
