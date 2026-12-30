package top.isld.mysim

/** 只保留导入所需字段，不把原始数据写进日志或保存状态。 */
internal data class SimDetails(
    val slot: Int,
    val type: String,
    val carrier: String,
    private val country: String,
    val iccid: String,
    val eid: String,
    val phone: String,
    val enabled: Boolean = slot >= 0,
    val subId: Int? = null,
    val carrierId: String = "",
    val mcc: String = "",
    val mnc: String = "",
    val imei: String = "",
) {
    val label get() = (if (enabled) tr("卡 {0}", slot + 1) else tr("未启用")) + " · ${typeName(type)}  $carrier"
    fun displayLabel(book: DeviceBook): String {
        if (!book.managed) return label
        val known = book.byImei[imei]?.takeIf { enabled } ?: return label
        return book.label(known) + " · ${typeName(type)}  $carrier"
    }
    override fun toString() = "SimDetails(slot=$slot, enabled=$enabled)"

    val maskedNumber: String? get() {
        val split = Dial.split(phone, country.uppercase())
        val dial = split?.first ?: Dial.codeForCountry(country.uppercase()).orEmpty()
        val digits = (split?.second ?: phone).filter(Char::isDigit)
        if (digits.isEmpty()) return null
        return "$dial ····${digits.takeLast(4)}".trim()
    }
    val summary get() = listOfNotNull(
        maskedNumber,
        "ICCID ····${iccid.takeLast(4)}".takeIf { iccid.isNotBlank() },
        "EID".takeIf { eid.isNotBlank() },
    ).joinToString(" · ").ifEmpty { tr("未读到卡号和手机号") }

    fun applyTo(into: Card): Card {
        val region = country.uppercase()
        val split = Dial.split(phone, region)
        val number = split?.second ?: phone.removePrefix("+")
        val zones = split?.let { Dial.countries(it.first) }.orEmpty()
        val regionDial = Dial.codeForCountry(region)
        val keepPhone = number.isEmpty() && into.number.isNotEmpty()
        return into.copy(
            type = type, carrier = carrier.take(80).ifEmpty { into.carrier },
            carrierId = carrierId.ifEmpty { into.carrierId }, mcc = mcc.ifEmpty { into.mcc }, mnc = mnc.ifEmpty { into.mnc },
            imei = imei, deviceKey = "",
            iccid = iccid.ifEmpty { into.iccid }, eid = eid.ifEmpty { into.eid }, number = number.ifEmpty { into.number },
            dial = if (keepPhone) into.dial else split?.first ?: regionDial ?: into.dial,
            iso = if (keepPhone) into.iso else if (split == null) region.takeIf { regionDial != null } ?: into.iso
                else if (region in zones) region else zones.singleOrNull() ?: into.iso,
        )
    }
}

internal object SimInfoRows {
    private val slots = listOf("sim_id", "sim_slot_index", "slot_index", "slot_id")
    private val iccids = listOf("icc_id", "iccid")
    private val eids = listOf("eid", "card_id", "card_string")
    private val numbers = listOf("number", "phone_number_source_carrier", "phone_number_source_ims",
        "phone_number_source_uicc", "phone_number", "line1_number", "msisdn")
    private val names = listOf("sim_operator_name", "spn", "display_name", "carrier_name")
    fun operator(vararg candidates: String?): String = candidates.asSequence()
        .map { it?.trim().orEmpty() }.firstOrNull {
            it.isNotBlank() && it.lowercase() !in setOf("null", "unknown", "no service", "emergency calls only",
                "无服务", "無服務", "仅限紧急呼叫", "未知", "无信号", "無訊號") &&
                !Regex("(?i)(SIM|卡|卡槽) ?[0-9]+").matches(it) && !it.matches(Regex("[+0-9 -]{7,}"))
        }.orEmpty()
    private val countries = listOf("iso_country_code", "country_iso")
    val columns = slots + iccids + eids + numbers + names + countries + listOf("is_embedded", "uicc_applications_enabled",
        "_id", "carrier_id", "mcc_string", "mnc_string", "mcc", "mnc")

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
        val mcc = values(listOf("mcc_string","mcc")).firstOrNull { it.matches(Regex("[0-9]{3}")) && it != "000" }.orEmpty()
        val mnc = values(listOf("mnc_string","mnc")).firstOrNull { it.matches(Regex("[0-9]{1,3}")) }
            ?.padStart(2, '0').orEmpty()
        return SimDetails(slot, if (embedded) ESIM else PHYSICAL, operator(*values(names).toList().toTypedArray()),
            values(countries).firstOrNull { it.length == 2 }.orEmpty(), iccid, if (embedded) eid else "", phone, enabled,
            row["_id"]?.toIntOrNull(), row["carrier_id"]?.toIntOrNull()?.takeIf { it >= 0 }?.toString().orEmpty(), mcc, mnc)
    }
}

internal fun validImei(value: String) = value.length == 15 && value.all { it in '0'..'9' } && value.any { it != '0' }
internal fun validEid(value: String) = value.length == 32 && value.all { it in '0'..'9' }

internal fun validEidChecksum(value: String) = validEid(value) &&
    value.fold(0) { remainder, c -> (remainder * 10 + (c - '0')) % 97 } == 1

internal fun validIccid(raw: String): Boolean {
    val digits = simKey(raw)
    return digits.length in 15..22 && digits.startsWith("89") && validCheckDigit(digits)
}

/** 只使用这次在对应卡槽实际读到的 IMEI。 */
internal fun matchSlots(rows: List<SimDetails>, imeis: Map<Int, String>) = rows.map { row ->
    val id = if (row.enabled && row.slot >= 0) row.imei.ifEmpty { imeis[row.slot].orEmpty() } else ""
    row.copy(imei = id.takeIf(::validImei).orEmpty())
}

internal data class ProfileMatch(val card: Card, val samePhone: Boolean, val sameIccid: Boolean)

internal fun Card.phoneKey(): Pair<String, String>? {
    val raw = number.trim().replace(Regex("[ ()-]"), "")
    if (raw.isEmpty()) return null
    val international = when {
        raw.startsWith("+") -> Dial.split(raw)
        raw.startsWith("00") -> Dial.split("+" + raw.drop(2))
        else -> null
    }
    if (international != null) return international
    if (!raw.all { it in '0'..'9' }) return null
    return (Dial.normalize(dial).ifBlank { Dial.codeForCountry(iso).orEmpty() }) to raw
}

internal fun simKey(raw: String): String {
    val key = raw.filterNot { it.isWhitespace() || it == '-' }.uppercase()
    return if (key.length >= 16 && key.endsWith('F') && key.dropLast(1).all(Char::isDigit)) key.dropLast(1) else key
}

/** 只比较此次真正读到的字段，避免用草稿中保留的旧值触发误报。 */
internal fun SimDetails.matches(cards: List<Card>, draft: Card): List<ProfileMatch> {
    val read = applyTo(Card(id = draft.id, start = draft.start))
    val key = simKey(iccid)
    val phone = read.phoneKey()
    return cards.mapNotNull { saved ->
        if (saved.id == draft.id) return@mapNotNull null
        val sameIccid = key.isNotBlank() && simKey(saved.iccid) == key
        val local = saved.phoneKey()
        val samePhone = phone != null && local != null && phone.second == local.second &&
            (phone.first.isEmpty() || local.first.isEmpty() || phone.first == local.first)
        if (sameIccid || samePhone) ProfileMatch(saved, samePhone, sameIccid) else null
    }
}
