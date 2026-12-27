package top.isld.mysim

import java.util.Locale

/** 每行的第一列是唯一图片文件，后续列是同图的其他地区、名称。 */
data class LogoPreset(
    val file: String, val name: String, val regions: List<String>, val brands: Set<String>, val keywords: Set<String>,
) {
    val regionLabel: String get() = when {
        regions.size > 1 -> "多个地区"
        regions.size == 1 -> Dial.country(regions.single())
        else -> "通用"
    }
}

object LogoIndex {
    private val localNames = mapOf(
        "cn_china_broadcast" to "中国广电|广电|CBN", "cn_china_mobile" to "中国移动|移动|CMCC",
        "cn_china_telecom" to "中国电信|电信|CTCC", "cn_china_unicom" to "中国联通|联通|CUCC",
        "hk_cmhk" to "中国移动香港|香港移动|CMHK", "hk_china_mobile_hong_kong" to "中国移动香港",
        "hk_3hk" to "3HK|和记|Three Hong Kong", "hk_three" to "3 香港|和记|3HK",
        "hk_csl" to "csl|香港电讯", "hk_pccw" to "PCCW|HKT|电讯盈科|香港电讯",
        "hk_smartone" to "SmarTone|数码通", "hk_club_sim" to "Club SIM|香港电讯",
        "mo_3_macau" to "3 澳门|和记", "mo_ctm" to "CTM|澳门电讯",
        "tw_cht" to "中华电信|中華電信|Chunghwa", "tw_chunghwa" to "中华电信|中華電信|CHT",
        "tw_fet" to "远传电信|遠傳電信|Far Eastone", "tw_fareastone" to "远传电信|遠傳電信|FET",
        "tw_far_east" to "远传电信|遠傳電信|FET", "tw_taiwan_mobile" to "台湾大哥大|台灣大哥大",
        "jp_docomo" to "NTT docomo", "jp_rakuten" to "Rakuten|乐天", "jp_rakuten_mobile" to "Rakuten Mobile|乐天",
        "jp_softbank" to "SoftBank|软银", "jp_au" to "au|KDDI", "jp_kddi" to "KDDI|au",
        "gb_ctexcel" to "CTExcel|中国电信英国", "gb_giffgaff" to "giffgaff",
        "us_at_t" to "AT&T", "us_att" to "AT&T", "us_tmobile" to "T-Mobile", "us_t_mobile" to "T-Mobile",
        "de_1_1" to "1&1", "de_telekom" to "Telekom|德国电信", "th_ais" to "AIS", "th_dtac" to "dtac",
        "au_vodafone" to "Vodafone|沃达丰", "jp_au_kddi" to "au KDDI",
        "00_esim_gg" to "eSIM.gg|esim gg", "us_1psim" to "1P SIM|1PSIM",
    )
    private val capitals = setOf("ais","ee","kt","sim","mtn","stc","vi","lg","ntt","sfr","tim","csl","bt","o2","a1","xl","du","lte")
    private fun key(s: String) = s.lowercase(Locale.ROOT).filter { it.isLetterOrDigit() }
    private val countryCodes = Locale.getISOCountries().toSet()
    private fun region(alias: String): String? {
        val code = alias.substringBefore('_').uppercase(Locale.ROOT).let { if (it == "UK") "GB" else it }
        return code.takeIf { it in countryCodes }
    }

    fun read(lines: Sequence<String>): List<LogoPreset> {
        val regionWords = mutableMapOf<String, List<String>>()
        return lines.filter { it.isNotBlank() }.map { line ->
            val parts = line.split('\t')
            val file = parts.first()
            val stem = file.substringBeforeLast('.')
            val aliases = listOf(stem) + parts.drop(1)
            val short = stem.substringAfter('_').split('_').filter { it.isNotEmpty() }.joinToString(" ") {
                if (it in capitals) it.uppercase() else it.replaceFirstChar { ch -> ch.uppercase() }
            }
            val name = localNames[stem]?.substringBefore('|') ?: short
            val regions = aliases.mapNotNull(::region).distinct()
            val brands = aliases.flatMap { listOf(it.substringAfter('_')) + localNames[it].orEmpty().split('|') }
                .map(::key).filter { it.isNotEmpty() }.toSet()
            val places = regions.flatMap { code ->
                regionWords.getOrPut(code) {
                    listOf(code, Dial.country(code), Locale.Builder().setRegion(code).build().getDisplayCountry(Locale.ENGLISH))
                }
            }
            LogoPreset(file, name, regions, brands, brands + (places + aliases + name).map(::key))
        }.toList().sortedBy { it.name.lowercase() }
    }

    fun search(all: List<LogoPreset>, query: String, iso: String, carrier: String): List<LogoPreset> {
        val words = query.trim().split(' ').map(::key).filter { it.isNotBlank() }
        val brand = key(carrier)
        val q = key(query)
        return all.filter { item -> words.all { word -> item.keywords.any { word in it } } }
            .sortedByDescending { item ->
                var score = if (iso in item.regions) 2 else 0
                if (brand in item.brands) score += 4
                if (q.isNotEmpty() && q in item.keywords) score += 8
                if (q in item.brands) score += 16
                score
            }
    }

    /** Match a typed carrier name against the closest known brand spelling. */
    fun bestMatch(all: List<LogoPreset>, carrier: String, iso: String): LogoPreset? {
        val q = key(carrier)
        if (q.length < 2) return null
        fun similarity(a: String, b: String): Double {
            if (a == b) return 1.0
            if (a.isEmpty() || b.isEmpty()) return 0.0
            if (b.startsWith(a)) return 0.9 + 0.09 * a.length / b.length
            if (a.startsWith(b)) return 0.86 + 0.09 * b.length / a.length
            if (a in b || b in a) return 0.65 + 0.28 * minOf(a.length, b.length) / maxOf(a.length, b.length)
            var previous = IntArray(b.length + 1) { it }
            for (i in a.indices) {
                val next = IntArray(b.length + 1)
                next[0] = i + 1
                for (j in b.indices) next[j + 1] = minOf(next[j] + 1, previous[j + 1] + 1,
                    previous[j] + if (a[i] == b[j]) 0 else 1)
                previous = next
            }
            return 1.0 - previous[b.length].toDouble() / maxOf(a.length, b.length)
        }
        return all.map { item ->
            val score = item.brands.asSequence().map { similarity(q, it) }.maxOrNull() ?: 0.0
            item to (score + if (iso.isNotBlank() && iso in item.regions) 0.025 else 0.0)
        }.filter { it.second >= 0.62 }.maxWithOrNull(
            compareBy<Pair<LogoPreset, Double>> { it.second }.thenBy { it.first.name }
        )?.first
    }
}
