package top.isld.mysim

import java.time.LocalDate
import java.time.temporal.ChronoUnit

data class Event(val card: Card, val due: Due)

fun agenda(cards: List<Card>, today: LocalDate): List<Event> {
    val end = today.plusDays(30)
    return cards.mapNotNull { card ->
        card.due?.takeIf { it.date <= end }?.let { Event(card, it) }
    }.sortedWith(compareBy<Event> { it.due.date }.thenBy { it.card.title })
}

fun Event.section(today: LocalDate) = when (ChronoUnit.DAYS.between(today, due.date)) {
    in Long.MIN_VALUE..-1L -> tr("已逾期")
    0L -> tr("今天")
    in 1L..7L -> tr("未来 7 天")
    else -> tr("第 8 至 30 天")
}

private const val DEMO_PREFIX = "d3e00000-0000-4000-8000-00000000000"
val Card.isDemo get() = BuildConfig.BUILD_TYPE == "preview" && id.startsWith(DEMO_PREFIX)
fun demoCards(day: LocalDate): List<Card> {
    val start = day.minusDays(58)
    fun demo(n: Int, carrier: String, name: String, iso: String, dial: String, unit: String, fee: String) =
        Card(id = DEMO_PREFIX + n, carrier = carrier, name = name, iso = iso, dial = dial,
            number = "00000000$n", currency = unit, start = start, fee = fee, renew = 30,
            note = "预览示例，不含真实卡片信息")
    return listOf(
        demo(1, "Club SIM", "旅行", "HK", "+852", "HKD", "0").copy(keepMethod = "发送一条短信", expiry = day.plusDays(24)),
        demo(2, "中国移动", "主卡", "CN", "+86", "CNY", "8").copy(type = PHYSICAL, balance = "42", plan = "8 元月租套餐", renew = -1),
        demo(3, "giffgaff", "备用", "GB", "+44", "GBP", "0").copy(expiry = day, keepMethod = "拨打一次电话", renewalMode = RenewalMode.TODAY, type = PHYSICAL),
        demo(4, "Sakura Mobile", "日本", "JP", "+81", "JPY", "980").copy(expiry = day.plusDays(6)),
        demo(5, "AIS", "旅行", "TH", "+66", "THB", "0").copy(expiry = day.minusDays(2))
    )
}
