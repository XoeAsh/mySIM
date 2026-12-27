package top.isld.mysim

import java.math.BigDecimal
import java.math.RoundingMode
import java.time.LocalDate
import java.time.YearMonth
import java.time.temporal.ChronoUnit
import java.util.UUID
import kotlinx.serialization.KSerializer
import kotlinx.serialization.Serializable
import kotlinx.serialization.descriptors.PrimitiveKind
import kotlinx.serialization.descriptors.PrimitiveSerialDescriptor
import kotlinx.serialization.encoding.Decoder
import kotlinx.serialization.encoding.Encoder

object DateSerializer : KSerializer<LocalDate> {
    override val descriptor = PrimitiveSerialDescriptor("LocalDate", PrimitiveKind.STRING)
    override fun serialize(encoder: Encoder, value: LocalDate) = encoder.encodeString(value.toString())
    override fun deserialize(decoder: Decoder): LocalDate = LocalDate.parse(decoder.decodeString())
}
typealias Day = @Serializable(DateSerializer::class) LocalDate

const val ESIM = "eSIM"
const val PHYSICAL = "实体卡"

/** 周期：正数为固定天数，负数为自然月数（-12 即一年）。 */
object Cycle {
    fun step(from: LocalDate, cycle: Int, times: Long = 1): LocalDate =
        if (cycle > 0) from.plusDays(cycle * times) else from.plusMonths(-cycle * times)

    /** [from, end] 内已开始的期数，开始当天即为第一期。月底按原始日期推算，不逐期漂移。 */
    fun started(from: LocalDate, end: LocalDate, cycle: Int): Long {
        if (end < from) return 0
        if (cycle > 0) return ChronoUnit.DAYS.between(from, end) / cycle + 1
        val k = ChronoUnit.MONTHS.between(YearMonth.from(from), YearMonth.from(end)) / -cycle
        return if (step(from, cycle, k) > end) k else k + 1
    }

    fun label(cycle: Int): String = when {
        cycle == 0 -> "未设置"
        cycle > 0 -> if (cycle == 1) "每天" else "每 $cycle 天"
        cycle == -1 -> "每月"
        cycle == -12 -> "每年"
        cycle % 12 == 0 -> "每 ${-cycle / 12} 年"
        else -> "每 ${-cycle} 个月"
    }
}

/** 从 [from] 起生效的资费。改价时追加一段，过去的成本不会跟着变。 */
@Serializable
data class Tariff(val from: Day, val fee: String = "0", val cycle: Int = -1, val anchor: Day? = null) {
    // 仅改价时沿用原账单日，跨过短月仍按原周期计算。
    fun started(day: LocalDate): Long {
        if (day < from) return 0
        val base = anchor ?: from
        return Cycle.started(base, day, cycle) - Cycle.started(base, from.minusDays(1), cycle)
    }
}

@Serializable
data class BillingChange(val from: Day, val previous: Boolean)

@Serializable
enum class Kind(val label: String) { RENEW("续期"), KEEP("保号（历史）"), DELAY("续期（历史）"), TOPUP("充值"), OTHER("其他支出") }

@Serializable
data class Record(
    val id: String = UUID.randomUUID().toString(),
    val kind: Kind,
    val date: Day,
    val amount: String = "0",
    val note: String = "",
    /** 续期前后的到期日。 */
    val before: Day? = null,
    val after: Day? = null,
    /** 充值到余额，已由套餐扣费统计，避免再次计入消耗。旧流水保留原口径。 */
    val deposit: Boolean = false,
    /** 从已有余额扣除，不属于实付或额外成本。 */
    val debit: String = "0",
    /** 手动校准余额后，旧扣款仅供查阅。 */
    val debitApplied: Boolean = false,
)

data class Due(val label: String, val date: LocalDate)

@Serializable
data class Card(
    val id: String = UUID.randomUUID().toString(),
    val name: String = "",
    val type: String = ESIM,
    val carrier: String = "",
    val logo: String = "",
    val dial: String = "",
    val iso: String = "",
    val number: String = "",
    val emoji: String = "",
    val iccid: String = "",
    val eid: String = "",
    val note: String = "",
    val host: String = "",
    val token: String = "",
    val oid: String = "",
    val required: Boolean = false,
    val confirmation: String = "",
    val start: Day,
    val expiry: Day? = null,
    /** 旧版周期和提醒仅供备份兼容。 */
    val renew: Int = -1,
    val keep: Int = 0,
    /** 提前提醒天数，-1 为关闭。 */
    val lead: Int = 7,
    val currency: String = "CNY",
    val initial: String = "0",
    val extra: String = "0",
    /** 是否自动累计每期费用；切换时在 changes 中保留历史。 */
    val auto: Boolean = true,
    val tariffs: List<Tariff> = listOf(Tariff(start)),
    val balance: String = "",
    val plan: String = "",
    val data: String = "", // 仅保留旧备份的流量字段
    val usageDate: Day? = null,
    val records: List<Record> = emptyList(),
    val changes: List<BillingChange> = emptyList(),
    val keepLead: Int? = null,
    val keepMethod: String = "",
    val archived: Day? = null,
) {
    val title: String
        get() = carrier.ifEmpty { "未知运营商" }.let { if (name.isEmpty()) it else "$it（$name）" }
    val hasActivation get() = (host + token + oid + confirmation).isNotEmpty()

    fun phone(show: Boolean): String =
        listOf(emoji.ifEmpty { Dial.flag(iso) }, dial, if (show) number else hide(number))
            .filter { it.isNotEmpty() }.joinToString(" ")

    fun held(day: LocalDate) = maxOf(0, ChronoUnit.DAYS.between(start, day) + 1)
    fun left(day: LocalDate): Long? = expiry?.let { ChronoUnit.DAYS.between(day, it) }
    fun expired(day: LocalDate) = (left(day) ?: 0) < 0

    // 首页、日程和通知共用唯一的到期日。
    val due: Due? get() = if (archived == null) expiry?.let { Due("到期", it) } else null

    fun dueWithin(day: LocalDate, days: Long) = archived == null && left(day)?.let { it in 0L..days } == true

    fun order(day: LocalDate): Long = when {
        expired(day) -> Long.MAX_VALUE
        else -> left(day) ?: Long.MAX_VALUE - 1
    }

    fun status(day: LocalDate): String {
        if (archived != null) return "已归档"
        return due?.let { describe(it, day) } ?: "长期有效"
    }

    // ---- 费用 ----
    fun tariff(day: LocalDate): Tariff = tariffs.lastOrNull { it.from <= day } ?: tariffs.first()
    /** 开关只影响之后的账期。同一天改回原值，撤销该次变更。 */
    fun withBilling(enabled: Boolean, today: LocalDate): Card {
        val past = changes.filter { it.from <= today }
        val previous = billingOn(today)
        val history = if (enabled == previous) past else past + BillingChange(today.plusDays(1), previous)
        return copy(auto = enabled, changes = history)
    }
    fun billingOn(day: LocalDate) = changes.firstOrNull { it.from > day }?.previous ?: auto
    fun periods(day: LocalDate): Long = segments(day).sumOf { it.second }
    private fun segments(day: LocalDate): List<Pair<Tariff, Long>> {
        val end = minOf(day, expiry ?: day, archived ?: day)
        return tariffs.mapIndexed { index, t ->
            val stop = minOf(end, tariffs.getOrNull(index + 1)?.from?.minusDays(1) ?: end)
            var cursor = t.from
            var count = 0L
            for (change in changes) {
                if (change.from <= cursor) continue
                if (cursor > stop) break
                val until = minOf(stop, change.from.minusDays(1))
                if (change.previous) count += t.started(until) - t.started(cursor.minusDays(1))
                cursor = until.plusDays(1)
            }
            if (cursor <= stop && auto) count += t.started(stop) - t.started(cursor.minusDays(1))
            t to count
        }
    }

    fun accrued(day: LocalDate): BigDecimal =
        segments(day).fold(BigDecimal.ZERO) { sum, (t, n) -> sum + BigDecimal(t.fee) * BigDecimal(n) }
    fun recorded(day: LocalDate, includeDeposits: Boolean = false): BigDecimal = records.fold(BigDecimal.ZERO) { sum, r ->
        if (r.date > day || (!includeDeposits && r.deposit)) sum else sum + BigDecimal(r.amount)
    }
    private fun fixed(day: LocalDate) = if (day < start) BigDecimal.ZERO else BigDecimal(initial) + BigDecimal(extra)
    fun cost(day: LocalDate): BigDecimal = fixed(day) + accrued(day) + recorded(day)
    fun paid(day: LocalDate): BigDecimal = fixed(day) + recorded(day, includeDeposits = true)

    /** 只折算周期费用；固定天数按每年 365 天折算。 */
    fun rate(day: LocalDate, monthly: Boolean): String {
        val t = tariff(day)
        val (n, d) = if (t.cycle > 0) (if (monthly) 365L to 12L * t.cycle else 1L to t.cycle.toLong())
        else (if (monthly) 1L to -t.cycle.toLong() else 12L to -365L * t.cycle)
        return (BigDecimal(t.fee) * BigDecimal(n)).divide(BigDecimal(d), 2, RoundingMode.HALF_UP).toPlainString()
    }

    /** 下一个计费周期的开始日。 */
    fun nextPeriod(day: LocalDate): LocalDate = tariff(day).let {
        val base = it.anchor ?: it.from
        val next = if (it.from > day) it.from else Cycle.step(base, it.cycle, Cycle.started(base, day, it.cycle))
        minOf(next, tariffs.firstOrNull { t -> t.from > day }?.from ?: next)
    }

    /** 更正全部历史。 */
    fun retariffAll(fee: String, cycle: Int) = copy(tariffs = listOf(Tariff(start, fee, cycle)))

    /** 下期起生效，过去不变。尚未生效的旧改价会被替换。 */
    fun retariffNext(fee: String, cycle: Int, day: LocalDate): Card {
        val past = tariffs.filter { it.from <= day }
        if (past.isEmpty()) return retariffAll(fee, cycle)
        val current = past.last()
        if (current.fee == fee && current.cycle == cycle) return copy(tariffs = past)
        val anchor = if (cycle == current.cycle) current.anchor ?: current.from else null
        return copy(tariffs = past + Tariff(copy(tariffs = past).nextPeriod(day), fee, cycle, anchor))
    }

    /** 持有日改变后，让首段资费重新从持有日开始。 */
    fun restart(day: LocalDate): Card {
        val first = tariffs.lastOrNull { it.from <= day } ?: tariffs.first()
        return copy(start = day, tariffs = listOf(first.copy(from = day, anchor = null)) + tariffs.filter { it.from > day && it !== first })
    }

    // ---- 流水 ----
    fun renewFrom(base: LocalDate): LocalDate = Cycle.step(base, tariff(base).cycle)

    fun balanceAfter(debit: String): String {
        if (debit == "0") return balance
        require(balance.isNotEmpty()) { "请先填写余额" }
        val remaining = BigDecimal(balance) - BigDecimal(debit)
        require(remaining.signum() >= 0) { "余额不足，请调整扣款金额" }
        return amount(remaining.toPlainString())
    }

    fun renewed(to: LocalDate, date: LocalDate, deduction: String, note: String = ""): Card {
        val from = requireNotNull(expiry) { "请先设置到期日" }
        require(to > from && to.year <= 9999) { "新到期日须晚于原到期日" }
        require(date >= start) { "续期日期不能早于持有日期" }
        val debit = amount(deduction)
        val record = Record(kind = Kind.RENEW, date = date, note = note.trim(), before = from, after = to,
            debit = debit, debitApplied = debit != "0")
        return copy(expiry = to, records = records + record, balance = balanceAfter(debit),
            usageDate = if (debit == "0") usageDate else date)
    }

    fun updateBalance(value: String, day: LocalDate): Card {
        val updated = if (value.isBlank()) "" else amount(value)
        return copy(balance = updated, usageDate = day,
            records = if (updated == balance) records else records.map { if (it.debitApplied) it.copy(debitApplied = false) else it })
    }

    /** 仅回退仍由这条记录决定的到期日和余额，保留之后手动校正的值。 */
    fun without(record: Record): Card {
        val saved = records.firstOrNull { it.id == record.id } ?: return this
        val undo = saved.kind == Kind.RENEW && saved.after == expiry && saved.after != null &&
            (saved.before == null || saved.before >= start) &&
            records.lastOrNull { it.kind == Kind.RENEW } == saved
        val refund = saved.debitApplied
        return copy(records = records.filterNot { it.id == saved.id },
            expiry = if (undo) saved.before else expiry,
            balance = if (refund) amount((BigDecimal(balance) + BigDecimal(saved.debit)).toPlainString()) else balance)
    }

    fun matches(query: String): Boolean {
        val q = query.trim()
        if (q.isEmpty()) return true
        val digits = q.filter { it.isDigit() }
        return listOf(name, carrier, note, keepMethod, "$dial$number", "$dial $number", Dial.country(iso), iccid, eid, plan)
            .plus(records.map { it.note }).any { it.contains(q, true) } ||
            (digits.length >= 3 && q.all { it.isDigit() || it in "+ -()" } && (dial + number).filter { it.isDigit() }.contains(digits))
    }

    companion object {
        val LEADS = listOf(-1, 0, 1, 3, 7, 14, 30, 60)
        val LEAD_LABELS = listOf("关闭", "仅当天", "提前 1 天", "提前 3 天", "提前 7 天", "提前 14 天", "提前 30 天", "提前 60 天")

        fun describe(due: Due, day: LocalDate): String {
            val d = ChronoUnit.DAYS.between(day, due.date)
            return when {
                d < 0 -> "已过期 ${-d} 天"
                d == 0L -> "今天${due.label}"
                else -> "剩 $d 天"
            }
        }

        fun amount(value: String): String {
            val s = value.trim()
            if (s.isEmpty()) return "0"
            require(Regex("[0-9]{1,10}(\\.[0-9]{1,2})?").matches(s)) { "金额请填非负数，最多 10 位整数、2 位小数" }
            return BigDecimal(s).let { if (it.signum() == 0) "0" else it.stripTrailingZeros().toPlainString() }
        }

        fun money(value: BigDecimal): String = value.setScale(2, RoundingMode.HALF_UP).toPlainString()

        fun hide(raw: String): String {
            val n = raw.filter { it in '0'..'9' }
            if (n.isEmpty()) return if (raw.isEmpty()) "" else "••••"
            val left = if (n.length > 9) 3 else if (n.length == 9) 2 else 0
            val right = maxOf(left, n.length - 4)
            return n.take(left) + "•".repeat(right - left) + n.drop(right)
        }
    }
}

object Milestone {
    /** 已到达的最近提醒节点；漏掉的只补一次。返回 -1 表示无需提醒。 */
    fun of(due: LocalDate, lead: Int, day: LocalDate): Int {
        val d = ChronoUnit.DAYS.between(day, due)
        return when {
            lead < 0 || d > lead || d < -1 -> -1
            d <= 0 -> 0
            d <= 1 -> 1
            else -> lead
        }
    }

    fun next(due: LocalDate, lead: Int, after: LocalDate): LocalDate? =
        if (lead < 0) null else listOf(lead, minOf(lead, 1), 0).map { due.minusDays(it.toLong()) }.filter { it > after }.minOrNull()
}
