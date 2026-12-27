package top.isld.mysim

import java.math.BigDecimal
import java.time.LocalDate
import java.time.temporal.ChronoUnit

data class Event(val card: Card, val due: Due, val fee: BigDecimal? = null)

/** 今天的待办也展示，预计扣费只计明天起未来 30 天。 */
fun agenda(cards: List<Card>, today: LocalDate): List<Event> = buildList {
    val end = today.plusDays(30)
    for (c in cards) {
        if (c.archived != null) continue
        for (due in c.dues()) {
            if (due.date > end || c.expired(today) && due.label == "保号") continue
            add(Event(c, due))
        }
        val stop = minOf(c.expiry ?: end, end)
        var date = today
        while (date < stop) {
            val next = c.nextPeriod(date)
            if (next <= date || next > stop) break
            val fee = c.tariff(next).fee.toBigDecimal()
            if (c.billingOn(next) && fee.signum() > 0) add(Event(c, Due("扣费", next), fee))
            date = next
        }
    }
}.sortedWith(compareBy<Event> { it.due.date }.thenBy { it.fee != null }.thenBy { it.card.title })

fun Event.section(today: LocalDate) = when (ChronoUnit.DAYS.between(today, due.date)) {
    in Long.MIN_VALUE..-1L -> "已逾期"
    0L -> "今天"
    in 1L..7L -> "未来 7 天"
    else -> "第 8 至 30 天"
}

private const val DEMO_PREFIX = "d3e00000-0000-4000-8000-00000000000"
val Card.isDemo get() = BuildConfig.BUILD_TYPE == "preview" && id.startsWith(DEMO_PREFIX)
fun demoCards(day: LocalDate): List<Card> {
    val start = day.minusDays(58)
    fun demo(n: Int, carrier: String, name: String, iso: String, dial: String, unit: String, fee: String) =
        Card(id = DEMO_PREFIX + n, carrier = carrier, name = name, iso = iso, dial = dial,
            number = "00000000$n", currency = unit, start = start, tariffs = listOf(Tariff(start, fee, 30)),
            note = "预览示例，不含真实卡片信息")
    return listOf(
        demo(1, "Club SIM", "旅行", "HK", "+852", "HKD", "0").copy(keep = 60, keepMethod = "发送一条短信", expiry = day.plusDays(24)),
        demo(2, "中国移动", "主卡", "CN", "+86", "CNY", "8").copy(type = PHYSICAL, balance = "42", data = "3.2 GB",
            records = listOf(Record(id = "demo-2", kind = Kind.TOPUP, date = start, amount = "50", deposit = true))),
        demo(3, "giffgaff", "备用", "GB", "+44", "GBP", "0").copy(keep = 58, keepMethod = "拨打一次电话", type = PHYSICAL),
        demo(4, "Sakura Mobile", "日本", "JP", "+81", "JPY", "980").copy(expiry = day.plusDays(6), renew = 30),
        demo(5, "AIS", "旅行", "TH", "+66", "THB", "0").copy(expiry = day.minusDays(2), renew = 30)
    )
}
