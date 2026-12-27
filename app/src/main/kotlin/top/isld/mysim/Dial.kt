package top.isld.mysim

import java.util.Locale

/** 离线区号表，数据来自 Google libphonenumber（Apache-2.0）。 */
object Dial {
    val zones: Map<String, List<String>> by lazy {
        Dial::class.java.getResourceAsStream("/dial.txt")!!.bufferedReader().readLines().filter { it.isNotBlank() }
            .associate { line -> line.split(" ").let { "+" + it[0] to it.drop(1) } }
    }

    fun normalize(value: String) = value.trim().let { if (it.isEmpty() || it.startsWith("+")) it else "+$it" }
    fun countries(code: String): List<String> = zones[normalize(code)].orEmpty()
    fun codeForCountry(iso: String): String? = zones.entries.firstOrNull { iso.uppercase(Locale.ROOT) in it.value }?.key
    fun flag(iso: String) = if (iso.length != 2) "" else
        String(Character.toChars(127397 + iso[0].code)) + String(Character.toChars(127397 + iso[1].code))
    fun country(iso: String): String = if (iso.isEmpty()) "" else Locale("", iso).getDisplayCountry(Locale.SIMPLIFIED_CHINESE)

    /** 优先拆分明确带 + 的国际号码；无 + 时仅按系统报告的国家代码拆分。 */
    fun split(number: String, countryHint: String = ""): Pair<String, String>? {
        val compact = number.trim().replace(Regex("[ ()-]"), "")
        val international = compact.startsWith("+")
        val digits = compact.removePrefix("+")
        if (!digits.all(Char::isDigit)) return null
        val code = if (international) {
            (2..4).filter { it < digits.length }.map { "+" + digits.take(it) }.firstOrNull { it in zones }
        } else {
            codeForCountry(countryHint)?.takeIf { digits.startsWith(it.drop(1)) && digits.length > it.length + 4 }
        }
        return code?.let { it to digits.drop(it.length - 1) }
    }
}
