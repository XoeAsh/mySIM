package top.isld.mysim

import java.time.LocalDate
import java.util.UUID
import kotlinx.serialization.Serializable

@Serializable
internal data class Operator(
    val key: String = UUID.randomUUID().toString(), val name: String = "", val alias: String = "",
    val region: String = "", val network: String = "", val website: String = "", val query: String = "",
    val method: String = "", val recharge: String = "", val appId: String = "", val support: String = "",
    val logo: String = "", val updated: String = "",
) {
    fun applyTo(c: Card): Card = c.copy(carrier = name, iso = region.ifEmpty { c.iso },
        dial = Dial.codeForCountry(region) ?: c.dial, logo = logo.ifEmpty { c.logo },
        mcc = network.take(3).ifEmpty { c.mcc }, mnc = network.drop(3).ifEmpty { c.mnc },
        keepMethod = method.ifEmpty { c.keepMethod })
}

@Serializable
internal data class Removed(val card: Card, val day: Day)

@Serializable
internal data class Library(val operators: List<Operator> = emptyList(), val trash: List<Removed> = emptyList()) {
    fun fresh(day: Day) = copy(trash = trash.filter { it.day > day.minusDays(30) })
    fun check() {
        require(operators.distinctBy { it.key }.size == operators.size && trash.distinctBy { it.card.id }.size == trash.size)
        operators.forEach { op ->
            require(op.name.isNotBlank() && op.name.length <= 80 && op.method.length <= 120 && op.logo.length <= 80000)
            require(op.alias.length <= 160 && op.website.length <= 256 && op.recharge.length <= 256 &&
                op.query.length <= 120 && op.appId.length <= 160 && op.support.length <= 60 && op.updated.length <= 32)
            require(op.network.isEmpty() || op.network.matches(Regex("[0-9]{5,6}")))
            require(op.region.isEmpty() || Dial.codeForCountry(op.region) != null)
        }
        trash.forEach { Backup.check(it.card) }
    }
}

internal fun String.tokens() = split(',', '，', '、', '\n', ';', '；').map { it.trim() }.filter { it.isNotBlank() }.distinct()
// 兼容早期每行一条自由文本。只在第一个竖线处区分服务与备注。
internal val Card.services get() = accounts.lineSequence().map(String::trim).filter(String::isNotBlank)
    .map { it.substringBefore('|').trim() to it.substringAfter('|', "").trim() }.toList()
internal val Card.serviceWarning get() = if (accounts.isBlank()) "" else tr("请先检查绑定服务：{0}", accounts.take(180)) + "\n"
internal val Card.availableCycles: Long? get() =
    if (!monitor || expiry == null || balance.isBlank() || fee.toBigDecimal().signum() == 0) null
    else balance.toBigDecimal().divideToIntegralValue(fee.toBigDecimal()).toLong()
internal val Card.lowBalance get() = archived == null && availableCycles == 0L

internal fun Card.forecast(today: LocalDate): LocalDate? {
    val count = availableCycles ?: return null
    var day = expiry ?: return null
    if (count == 0L) return day
    if (renewalMode == RenewalMode.TODAY) day = today
    // 逐月顺延保留月末截短效果。最多计算至可显示年份。
    if (renew < 0 && count > 120000) return null
    return runCatching {
        if (renew > 0) day = day.plusDays(Math.multiplyExact(count, renew.toLong()))
        else repeat(count.toInt()) { day = Cycle.step(day, renew) }
        day.takeIf { it.year in 1..9999 }
    }.getOrNull()
}

internal fun Card.transact(kind: Kind, raw: String, date: Day, memo: String): Card {
    require(archived == null && date >= start) { tr("流水日期不能早于持有日期") }
    val note = memo.trim().take(400)
    if (kind == Kind.ADJUST) {
        val next = updateBalance(raw, date)
        require(next.balance != balance) { tr("余额没有变化") }
        val change = "${balance.ifBlank { "—" }} → ${next.balance.ifBlank { "—" }} $currency"
        return next.copy(records = next.records + Record(kind = kind, date = date, note = note, adjustment = change))
    }
    require(kind == Kind.TOPUP || kind == Kind.SPEND)
    val value = Card.amount(raw)
    require(value != "0") { tr("请输入正数金额") }
    val debit = if (kind == Kind.TOPUP) "-$value" else value
    val entry = Record(kind = kind, date = date, debit = debit, note = note, debitApplied = true, initializedBalance = balance.isBlank())
    return copy(balance = balanceAfter(debit), records = records + entry, usageDate = maxOf(usageDate ?: date, date))
}

@Serializable
internal data class HomeFilter(
    val region: String = "", val carrier: String = "", val device: String = "", val medium: String = "",
    val group: String = "", val service: String = "", val tag: String = "", val unbound: Boolean = false, val insufficient: Boolean = false,
) {
    fun accept(c: Card, book: DeviceBook) =
        (region.isEmpty() || region == c.iso) && (carrier.isEmpty() || carrier == c.carrier) &&
        (group.isEmpty() || group == book.device(c)?.group) &&
        (service.isEmpty() || c.services.any { it.first == service }) &&
        (device.isEmpty() || device == book.device(c)?.key) && (medium.isEmpty() || medium == book.carrier(c)?.key) &&
        (tag.isEmpty() || tag in c.tags.tokens()) && (!unbound || book.device(c) == null) && (!insufficient || c.lowBalance)
}
internal fun homeOrder(sort: Int): Comparator<Card> {
    val order = when (sort) {
        1 -> compareByDescending<Card> { it.start }
        2 -> compareBy { it.carrier.lowercase() }
        3 -> compareBy { it.iso }
        4 -> compareByDescending { it.modified }
        5 -> compareBy { it.position }
        else -> Card.displayOrder
    }
    return compareByDescending<Card> { it.pinned }.then(order)
}
