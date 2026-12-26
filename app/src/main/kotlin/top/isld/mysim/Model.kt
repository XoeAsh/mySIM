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
data class Tariff(val from: Day, val fee: String = "0", val cycle: Int = -1)

@Serializable
enum class Kind(val label: String) { RENEW("续期"), KEEP("保号"), TOPUP("充值"), OTHER("其他支出") }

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
    /** 续期周期，与计费周期无关。 */
    val renew: Int = -1,
    /** 保号周期，0 为不需要。 */
    val keep: Int = 0,
    /** 提前提醒天数，-1 为关闭。 */
    val lead: Int = 7,
    val currency: String = "CNY",
    val initial: String = "0",
    val extra: String = "0",
    /** 是否自动累计每期费用；关闭后只统计实际流水。 */
    val auto: Boolean = true,
    val tariffs: List<Tariff> = listOf(Tariff(start)),
    val balance: String = "",
    val data: String = "",
    val usageDate: Day? = null,
    val records: List<Record> = emptyList(),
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

    // ---- 保号与到期 ----
    val lastKeep: LocalDate get() = records.filter { it.kind == Kind.KEEP }.maxOfOrNull { it.date } ?: start
    val keepDue: LocalDate? get() = if (keep == 0) null else Cycle.step(lastKeep, keep)
    fun dues(): List<Due> = listOfNotNull(expiry?.let { Due("到期", it) }, keepDue?.let { Due("保号", it) })

    /** 离现在最近的待办；卡已到期时不再催保号。 */
    fun nextDue(day: LocalDate): Due? = if (expired(day)) dues().first() else dues().minByOrNull { it.date }
    fun dueWithin(day: LocalDate, days: Long): Boolean =
        !expired(day) && nextDue(day)?.let { ChronoUnit.DAYS.between(day, it.date) <= days } == true

    /** 先排待办近的，再排长期有效的，已过期的放最后。 */
    fun order(day: LocalDate): Long = when {
        expired(day) -> Long.MAX_VALUE
        else -> nextDue(day)?.let { ChronoUnit.DAYS.between(day, it.date) } ?: (Long.MAX_VALUE - 1)
    }

    fun status(day: LocalDate): String {
        val due = nextDue(day) ?: return "长期有效"
        return describe(due, day)
    }

    // ---- 费用 ----
    fun tariff(day: LocalDate): Tariff = tariffs.lastOrNull { it.from <= day } ?: tariffs.first()
    fun periods(day: LocalDate): Long = segments(day).sumOf { it.second }
    private fun segments(day: LocalDate): List<Pair<Tariff, Long>> {
        val end = expiry?.takeIf { it < day } ?: day
        return tariffs.mapIndexed { i, t ->
            val stop = tariffs.getOrNull(i + 1)?.from?.minusDays(1)?.takeIf { it < end } ?: end
            t to Cycle.started(t.from, stop, t.cycle)
        }
    }

    fun accrued(day: LocalDate): BigDecimal = if (!auto) BigDecimal.ZERO else
        segments(day).fold(BigDecimal.ZERO) { sum, (t, n) -> sum + BigDecimal(t.fee) * BigDecimal(n) }
    val recorded: BigDecimal get() = records.fold(BigDecimal.ZERO) { sum, r -> sum + BigDecimal(r.amount) }
    fun cost(day: LocalDate): BigDecimal = BigDecimal(initial) + BigDecimal(extra) + accrued(day) + recorded

    /** 只折算周期费用；固定天数按每年 365 天折算。 */
    fun rate(day: LocalDate, monthly: Boolean): String {
        val t = tariff(day)
        val (n, d) = if (t.cycle > 0) (if (monthly) 365L to 12L * t.cycle else 1L to t.cycle.toLong())
        else (if (monthly) 1L to -t.cycle.toLong() else 12L to -365L * t.cycle)
        return (BigDecimal(t.fee) * BigDecimal(n)).divide(BigDecimal(d), 2, RoundingMode.HALF_UP).toPlainString()
    }

    /** 下一个计费周期的开始日。 */
    fun nextPeriod(day: LocalDate): LocalDate = tariff(day).let {
        if (it.from > day) it.from else Cycle.step(it.from, it.cycle, Cycle.started(it.from, day, it.cycle))
    }

    /** 更正全部历史。 */
    fun retariffAll(fee: String, cycle: Int) = copy(tariffs = listOf(Tariff(start, fee, cycle)))

    /** 下期起生效，过去不变。尚未生效的旧改价会被替换。 */
    fun retariffNext(fee: String, cycle: Int, day: LocalDate): Card {
        val past = tariffs.filter { it.from <= day }
        if (past.isEmpty()) return retariffAll(fee, cycle)
        return copy(tariffs = past + Tariff(copy(tariffs = past).nextPeriod(day), fee, cycle))
    }

    /** 持有日改变后，让首段资费重新从持有日开始。 */
    fun restart(day: LocalDate): Card {
        val first = tariffs.lastOrNull { it.from <= day } ?: tariffs.first()
        return copy(start = day, tariffs = listOf(first.copy(from = day)) + tariffs.filter { it.from > day && it !== first })
    }

    // ---- 流水 ----
    fun renewFrom(base: LocalDate): LocalDate = Cycle.step(base, renew)
    fun renewed(to: LocalDate, date: LocalDate, amount: String, note: String = "") = copy(
        expiry = to,
        records = records + Record(kind = Kind.RENEW, date = date, amount = amount, note = note, before = expiry, after = to),
    )

    /** 删除流水；若删的是最近一次续期且到期日未再改动，则恢复原到期日。 */
    fun without(record: Record): Card {
        val last = records.lastOrNull { it.kind == Kind.RENEW }
        val undo = record.kind == Kind.RENEW && record.id == last?.id && record.after == expiry
        return copy(records = records.filter { it.id != record.id }, expiry = if (undo) record.before else expiry)
    }

    fun matches(query: String): Boolean {
        val q = query.trim()
        if (q.isEmpty()) return true
        val digits = q.filter { it.isDigit() }
        return listOf(name, carrier, note, "$dial$number", "$dial $number", Dial.country(iso), iccid, eid, data)
            .plus(records.map { it.note }).any { it.contains(q, true) } ||
            (digits.length >= 3 && q.all { it.isDigit() || it in "+ -()" } && (dial + number).filter { it.isDigit() }.contains(digits))
    }

    companion object {
        val LEADS = listOf(-1, 0, 1, 3, 7, 14, 30, 60)
        val LEAD_LABELS = listOf("关闭", "仅当天", "提前 1 天", "提前 3 天", "提前 7 天", "提前 14 天", "提前 30 天", "提前 60 天")

        fun describe(due: Due, day: LocalDate): String {
            val d = ChronoUnit.DAYS.between(day, due.date)
            val keep = due.label == "保号"
            return when {
                d < 0 -> if (keep) "保号逾期 ${-d} 天" else "已过期 ${-d} 天"
                d == 0L -> "今天${due.label}"
                else -> if (keep) "$d 天后保号" else "剩 $d 天"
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
