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

    /** 只拆分带 + 的号码，不猜测没有区号的号码。返回 (区号, 本地号码)。 */
    fun split(number: String): Pair<String, String>? {
        val compact = number.trim().replace(Regex("[ ()-]"), "")
        if (!Regex("[+][0-9]+").matches(compact)) return null
        return (2..4).filter { it < compact.length }.map { compact.take(it) }.firstOrNull { it in zones }
            ?.let { it to compact.drop(it.length) }
    }
}
