package top.isld.mysim

import java.math.BigDecimal
import java.math.RoundingMode
import java.time.LocalDate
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
    fun step(from: LocalDate, cycle: Int): LocalDate =
        if (cycle > 0) from.plusDays(cycle.toLong()) else from.plusMonths(-cycle.toLong())

    fun duration(cycle: Int): String = when {
        cycle > 0 -> tr("{0}天", cycle)
        cycle == 0 -> tr("未设置")
        cycle % 12 == 0 -> tr("{0}年", -cycle / 12)
        else -> tr("{0}个月", -cycle)
    }

    fun label(cycle: Int): String = when {
        cycle == 0 -> tr("未设置")
        cycle > 0 -> if (cycle == 1) tr("每天") else tr("每 {0} 天", cycle)
        cycle == -1 -> tr("每月")
        cycle == -12 -> tr("每年")
        cycle % 12 == 0 -> tr("每 {0} 年", -cycle / 12)
        else -> tr("每 {0} 个月", -cycle)
    }
}

@Serializable
enum class RenewalMode(private val key: String) {
    EXPIRY("从原到期日顺延"), TODAY("从操作当天起算");
    val label get() = tr(key)
}

/** 费率按 365 天、12 个月折合一年，展示时再舍入。 */
enum class RateUnit(private val key: String, val perYear: Long) {
    DAY("日均", 365), MONTH("月均", 12), YEAR("年均", 1);
    val label get() = tr(key)
}

@Serializable
enum class Kind(private val key: String) { RENEW("续期"), KEEP("保号（历史）"), DELAY("续期（历史）"), TOPUP("充值"), OTHER("其他支出"), SPEND("消费"), ADJUST("余额校准");
    val label get() = tr(key)
}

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
    /** 旧充值记录标记。 */
    val deposit: Boolean = false,
    /** 续期金额。正数扣款，负数充值保号，零不变。 */
    val debit: String = "0",
    /** 手动校准余额后，旧余额变动仅供查阅。 */
    val debitApplied: Boolean = false,
    val initializedBalance: Boolean = false,
    val adjustment: String = "",
) {
    val isRecharge get() = debit.startsWith('-')
    val title get() = if (kind == Kind.RENEW && isRecharge) tr("充值保号") else kind.label
    val balanceChange get() = when {
        isRecharge -> "+" + debit.drop(1)
        debit != "0" -> "−$debit"
        else -> null
    }
}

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
    val imei: String = "",
    val deviceKey: String = "", // 为尚无 IMEI 的设备保留稳定的本机关联
    val esimKey: String = "", // eSIM 只通过载体关联卡槽
    val carrierId: String = "",
    val mcc: String = "",
    val mnc: String = "",
    val calendarSync: Boolean = true,
    val note: String = "",
    val host: String = "",
    val token: String = "",
    val oid: String = "",
    val required: Boolean = false,
    val confirmation: String = "",
    val start: Day,
    val expiry: Day? = null,
    val renew: Int = -1,
    val renewalMode: RenewalMode = RenewalMode.EXPIRY,
    val fee: String = "0",
    /** 兼容旧卡片和备份，仅首次迁移全局提醒设置时读取。 */
    val lead: Int = Milestone.DEFAULT_LEAD,
    val currency: String = "CNY",
    val balance: String = "",
    val plan: String = "",
    val data: String = "", // 仅保留旧备份的流量字段
    val usageDate: Day? = null,
    val records: List<Record> = emptyList(),
    val keepMethod: String = "",
    val archived: Day? = null,
    val tags: String = "",
    val accounts: String = "",
    val storage: String = "",
    val planExpiry: Day? = null,
    val remind: Boolean = true,
    val planRemind: Boolean = true,
    val monitor: Boolean = true,
    val pinned: Boolean = false,
    val position: Int = 0,
    val modified: Long = 0L,
    val profileActive: Boolean? = null,
    val checkedOn: Day? = null,
) {
    val title: String
        get() = carrier.ifEmpty { tr("未知运营商") }.let { if (name.isEmpty()) it else "$it（$name）" }
    val balanceLabel get() = if (balance.isBlank()) tr("未填写") else "$balance $currency"
    val cycleTitle get() = if (expiry == null) tr("费用周期") else tr("续期周期")
    val termTitle get() = if (expiry == null) tr("有效期与费用") else tr("有效期与续期")
    val networkCode get() = when {
        mcc.isBlank() && mnc.isBlank() -> ""
        else -> "${mcc.ifBlank { "—" }} / ${mnc.ifBlank { "—" }}"
    }
    fun lastRead() = checkedOn?.let { (if (profileActive==true) tr("已启用") else tr("未启用"))+" · "+it }.orEmpty()

    fun validNetworkIds() = (carrierId.isEmpty() || (carrierId.all { it in '0'..'9' } && carrierId.toIntOrNull() != null)) &&
        (mcc.isEmpty() || mcc.matches(Regex("[0-9]{3}"))) &&
        (mnc.isEmpty() || mnc.matches(Regex("[0-9]{2,3}")))
    val hasActivation get() = (host + token + oid + confirmation).isNotEmpty()

    fun phone(show: Boolean): String =
        listOf(emoji.ifEmpty { Dial.flag(iso) }, dial, if (show) number else hide(number))
            .filter { it.isNotEmpty() }.joinToString(" ")

    fun held(day: LocalDate) = maxOf(0, ChronoUnit.DAYS.between(start, day) + 1)
    fun left(day: LocalDate): Long? = expiry?.let { ChronoUnit.DAYS.between(day, it) }
    fun expired(day: LocalDate) = (left(day) ?: 0) < 0

    // 首页和通知共用唯一的到期日。
    val due: Due? get() = if (archived == null) expiry?.let { Due("到期", it) } else null

    fun dueWithin(day: LocalDate, days: Long) = archived == null && left(day)?.let { it in 0L..days } == true

    val homeExpiry get() = expiry?.let { tr("{0} 到期", it) } ?: tr("未设定")

    fun compactStatus(day: LocalDate): String = status(day).let { if (Language.english) it else it.replace(" ", "") }

    fun homeStatus(day: LocalDate) = "${typeName(type)} · ${compactStatus(day)}"

    fun status(day: LocalDate): String {
        if (archived != null) return tr("已归档")
        return due?.let { describe(it, day) } ?: tr("长期有效")
    }

    fun rate(unit: RateUnit): BigDecimal {
        val periods = if (renew > 0) 365L else 12L
        val divisor = kotlin.math.abs(renew.toLong()) * unit.perYear
        return (BigDecimal(fee) * BigDecimal(periods)).divide(BigDecimal(divisor), 16, RoundingMode.HALF_UP)
    }

    fun renewalDate(date: LocalDate): LocalDate {
        val base = when (renewalMode) {
            RenewalMode.EXPIRY -> requireNotNull(expiry) { tr("请先设置到期日") }
            RenewalMode.TODAY -> date
        }
        return Cycle.step(base, renew)
    }

    fun balanceAfter(debit: String): String {
        if (debit == "0") return balance
        require(balance.isNotEmpty() || debit.startsWith('-')) { tr("请先填写余额再扣款") }
        val remaining = BigDecimal(balance.ifEmpty { "0" }) - BigDecimal(debit)
        require(remaining.signum() >= 0) { tr("余额不足，请更新余额或调整扣款金额") }
        require(remaining < BigDecimal.TEN.pow(10)) { tr("充值后余额超出上限") }
        return amount(remaining.toPlainString())
    }

    fun quickRenewed(today: LocalDate): Card =
        renewed(today, if (balance.isEmpty()) "0" else fee)

    fun renewed(date: LocalDate, deduction: String, note: String = ""): Card {
        val from = requireNotNull(expiry) { tr("请先设置到期日") }
        val to = renewalDate(date)
        require(to.year <= 9999) { tr("新到期日超出范围") }
        require(to != from) { tr("到期日未变，本次余额不变") }
        require(date >= start) { tr("续期日期不能早于持有日期") }
        val debit = renewalAmount(deduction)
        val record = Record(kind = Kind.RENEW, date = date, note = note.trim(), before = from, after = to,
            debit = debit, debitApplied = debit != "0", initializedBalance = balance.isEmpty() && debit.startsWith('-'))
        return copy(expiry = to, records = records + record, balance = balanceAfter(debit),
            usageDate = if (debit == "0") usageDate else maxOf(usageDate ?: date, date))
    }

    /** 仅编辑其他资料或修改金额格式时，保留流水对余额的回退能力。 */
    fun withEditedBalance(value: String, day: LocalDate): Card {
        if (value == balance) return this
        val updated = updateBalance(value, day)
        return if (updated.balance == balance) this else updated
    }

    fun updateBalance(value: String, day: LocalDate): Card {
        val updated = if (value.isBlank()) "" else amount(value)
        return copy(balance = updated, usageDate = day,
            records = records.map { if (it.debitApplied) it.copy(debitApplied = false) else it })
    }

    /** 仅回退仍由这条记录决定的到期日和余额，保留之后手动校正的值。 */
    fun without(record: Record): Card {
        val saved = records.firstOrNull { it.id == record.id } ?: return this
        val undo = saved.kind == Kind.RENEW && saved.after == expiry && saved.after != null &&
            (saved.before == null || saved.before >= start) &&
            records.lastOrNull { it.kind == Kind.RENEW } == saved
        val remaining = records.filterNot { it.id == saved.id }
        val restored = if (saved.debitApplied) {
            val value = BigDecimal(balance) + BigDecimal(saved.debit)
            require(value.signum() >= 0) { tr("余额不足以撤销这笔充值，请先撤销相关扣款或校准余额。") }
            require(value < BigDecimal.TEN.pow(10)) { tr("撤销扣款后余额超出上限，请先校准余额。") }
            if (saved.initializedBalance && value.signum() == 0 && remaining.none { it.debitApplied }) ""
            else amount(value.toPlainString())
        } else balance
        return copy(records = remaining, expiry = if (undo) saved.before else expiry, balance = restored)
    }

    fun matches(query: String): Boolean {
        val q = query.trim()
        if (q.isEmpty()) return true
        val digits = q.filter { it.isDigit() }
        return listOf(name, carrier, note, tags, accounts, storage, keepMethod, "$dial$number", "$dial $number", Dial.country(iso), iccid, eid, imei, carrierId, mcc, mnc, mcc + mnc, plan)
            .plus(records.map { it.note }).any { it.contains(q, true) } ||
            (digits.length >= 3 && q.all { it.isDigit() || it in "+ -()" } && (dial + number).filter { it.isDigit() }.contains(digits))
    }

    companion object {
        // 到期日相同的卡保留原顺序。长期有效的卡排在最后，持有天数少的在前。
        val displayOrder = compareBy<Card> { it.expiry ?: LocalDate.MAX }
            .thenByDescending { if (it.expiry == null) it.start else null }

        fun describe(due: Due, day: LocalDate): String {
            val d = ChronoUnit.DAYS.between(day, due.date)
            return when {
                d < 0 -> tr("已过期 {0} 天", -d)
                d == 0L -> tr("今天到期")
                else -> tr("剩 {0} 天", d)
            }
        }

        fun amount(value: String): String {
            val s = value.trim()
            if (s.isEmpty()) return "0"
            require(Regex("[0-9]{1,10}(\\.[0-9]{1,2})?").matches(s)) { tr("金额请填非负数，最多 10 位整数、2 位小数") }
            return BigDecimal(s).let { if (it.signum() == 0) "0" else it.stripTrailingZeros().toPlainString() }
        }

        fun renewalAmount(value: String): String {
            val s = value.trim().replace('−', '-').replace('－', '-')
            if (s.isEmpty()) return "0"
            require(Regex("[+-]?[0-9]{1,10}(\\.[0-9]{1,2})?").matches(s)) {
                tr("请填写金额，最多 10 位整数、2 位小数")
            }
            return BigDecimal(s).stripTrailingZeros().toPlainString()
        }

        fun money(value: BigDecimal): String =
            if (value.signum() > 0 && value < BigDecimal("0.005")) "< 0.01"
            else value.setScale(2, RoundingMode.HALF_UP).toPlainString()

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
    const val DEFAULT_LEAD = 7
    val leads = listOf(-1, 0, 1, 3, 7, 14, 30, 60)
    val labels get() = leads.map { when (it) {
        -1 -> tr("关闭")
        0 -> tr("仅当天")
        else -> tr("提前 {0} 天", it)
    } }

    fun initialLead(cards: List<Card>): Int =
        cards.mapNotNull { if (it.due != null) it.lead else null }.distinct().singleOrNull() ?: DEFAULT_LEAD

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
