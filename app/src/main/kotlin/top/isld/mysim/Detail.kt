package top.isld.mysim

import androidx.compose.foundation.Image
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import android.content.ClipData
import android.content.ClipboardManager
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.spring
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.togetherWith
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import java.time.LocalDate
import kotlinx.coroutines.delay
import top.yukonga.miuix.kmp.basic.Card as MiuixCard
import top.yukonga.miuix.kmp.utils.PressFeedbackType
import top.yukonga.miuix.kmp.utils.overScrollVertical
import top.yukonga.miuix.kmp.utils.scrollEndHaptic
import top.yukonga.miuix.kmp.basic.ButtonDefaults
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.BasicComponent
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.TextButton
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.symbol.rememberSymbolPainter
import top.yukonga.miuix.kmp.icon.symbol.Copy
import top.yukonga.miuix.kmp.icon.symbol.Edit
import top.yukonga.miuix.kmp.icon.symbol.Ok
import top.yukonga.miuix.kmp.overlay.OverlayBottomSheet
import top.yukonga.miuix.kmp.overlay.OverlayDialog
import top.yukonga.miuix.kmp.preference.ArrowPreference
import top.yukonga.miuix.kmp.preference.SwitchPreference
import top.yukonga.miuix.kmp.theme.MiuixTheme

@Composable
fun DetailPage(id: String) {
    val ui = LocalUi.current
    val today = Repo.today
    // 删除后页面退场期间仍显示最后的内容
    var last by remember { mutableStateOf(Repo.find(id)) }
    Repo.find(id)?.let { last = it }
    val c = last ?: return
    var reveal by remember { mutableStateOf(false) }
    var qr by remember { mutableStateOf(false) }
    var usage by remember { mutableStateOf(false) }
    var archive by remember { mutableStateOf(false) }
    var delete by remember { mutableStateOf(false) }
    var renew by remember { mutableStateOf(false) }
    var add by remember { mutableStateOf(false) }
    var picked by remember { mutableStateOf<Record?>(null) }
    var editRecord by remember { mutableStateOf(false) }
    var remove by remember { mutableStateOf(false) }
    Secure(qr || (reveal && c.hasActivation))
    androidx.lifecycle.compose.LifecycleEventEffect(androidx.lifecycle.Lifecycle.Event.ON_STOP) {
        if (Settings.hideOnLeave) { qr = false; reveal = false }
    }
    fun save(card: Card, done: String, success: () -> Unit = {}) {
        if (Repo.writing) return
        Repo.save(card) { ok ->
            if (ok) success()
            ui.toast(if (ok) done else "保存失败，请检查日期与存储空间")
        }
    }

    ListPage(c.title, ui::back, actions = {
        if (c.archived == null) BarButton(MiuixIcons.Symbol.Edit, "编辑") { ui.open(Route.Edit(c.id)) }
    }) {
        item {
            NumberCard(c, today)
            if (c.archived == null) Group("快捷操作") {
                if (c.expiry != null) ArrowPreference(title = "记录续期",
                    summary = listOf("到期日 ${c.expiry}", c.keepMethod).filter { it.isNotBlank() }.joinToString(" · "),
                    onClick = { renew = true }, holdDownState = renew)
                ArrowPreference(title = "记录充值或支出", onClick = { add = true })
                ArrowPreference(title = "更新余额", summary = c.balance.takeIf { it.isNotEmpty() }?.let { "$it ${c.currency}" }
                    ?: "未填写", onClick = { usage = true }, holdDownState = usage)
            }
            Group("有效期与续期") {
                Info("套餐信息", c.plan)
                Info("持有日期", "${c.start} · 已持有 ${c.held(today)} 天")
                Info("到期日期", c.expiry?.toString() ?: "长期有效")
                if (c.expiry != null) {
                    Info("计费与续期周期", Cycle.label(c.tariff(c.expiry).cycle))
                    Info("续期方式备注", c.keepMethod)
                    if (c.archived == null) Info("到期提醒", Card.LEAD_LABELS[Card.LEADS.indexOf(c.lead)])
                }
                if (c.archived != null) Info("归档日期", c.archived.toString())
            }
            Group("成本 · ${c.currency}") {
                val t = c.tariff(today)
                Info("累计成本", Card.money(c.cost(today)))
                Info("已记录实付", Card.money(c.paid(today)))
                Info("购卡费 / 额外支出", "${c.initial} / ${c.extra}")
                Info("周期费用", "${Cycle.label(t.cycle)} ${t.fee} · 已计 ${c.periods(today)} 期，共 ${Card.money(c.accrued(today))}" + if (!c.auto) " · 自动累计已关" else "")
                c.tariffs.filter { it.from > today }.forEach { Info("${it.from} 起", "${Cycle.label(it.cycle)} ${it.fee}") }
                Info("计入成本的流水", Card.money(c.recorded(today)))
                Info("周期折算", "月均 ${c.rate(today, true)} · 日均 ${c.rate(today, false)}")
            }
        }
        if (c.records.isNotEmpty()) {
            item { top.yukonga.miuix.kmp.basic.SmallTitle("流水记录") }
            items(c.records.sortedByDescending { it.date }, key = { "record-${it.id}" }) { r ->
                Group {
                    BasicComponent(
                        title = r.kind.label + if (r.deposit) " · 存入余额" else "",
                        onClick = if (c.archived == null) ({ picked = r; editRecord = true }) else null,
                        summary = listOfNotNull("${r.date}", r.after?.let { "续至 $it" },
                            r.debit.takeIf { it != "0" }?.let { "余额扣除 $it ${c.currency}" }, r.note.ifBlank { null }).joinToString(" · "),
                        endActions = { if (r.amount != "0") Text(r.amount, style = MiuixTheme.textStyles.body2, color = MiuixTheme.colorScheme.onSurfaceVariantActions) },
                    )
                }
            }
        }
        item {
            if (listOf(c.iccid, c.eid, c.iso, c.note).any { it.isNotEmpty() }) Group("卡片资料") {
                Info("国家或地区", Dial.country(c.iso)); Info("ICCID", c.iccid)
                if (c.type == ESIM) Info("EID", c.eid)
                Info("详细说明", c.note)
            }
            if (c.type == ESIM && c.hasActivation) Group("eSIM 激活信息") {
                Info("SM-DP+ 地址", c.host)
                if (reveal) { Info("激活码", c.token); Info("OID", c.oid); Info("确认码", c.confirmation) }
                SwitchPreference(checked = reveal, onCheckedChange = { reveal = it }, title = "显示激活码和确认码", summary = "显示期间禁止截屏")
                if (c.host.isNotEmpty()) ArrowPreference(title = "查看激活二维码", onClick = { qr = true }, holdDownState = qr)
            }
            TextButton(if (c.archived == null) "归档卡片" else "恢复卡片", { archive = true }, wide.padding(horizontal = 12.dp))
            TextButton("删除卡片", { delete = true }, Modifier.fillMaxWidth().padding(horizontal = 12.dp), colors = ButtonDefaults.textButtonColors(textColor = MiuixTheme.colorScheme.error))
        }
    }

    val restoring = c.archived != null
    Confirm(archive, if (restoring) "恢复卡片？" else "归档卡片？",
        if (restoring) "恢复后将重新启用提醒，并按原规则补算有效期内的周期费用。" else "保留资料和历史费用，暂停提醒与计费。可在设置中恢复。",
        if (restoring) "恢复" else "归档", { archive = false }) {
        save(c.copy(archived = if (restoring) null else today), if (restoring) "已恢复" else "已归档") { ui.back() }
    }
    if (c.expiry != null) RenewSheet(renew, c, c.expiry, { renew = false }) {
        save(it, "已续期至 ${it.expiry}") { renew = false }
    }
    RecordSheet(add, c, { add = false }) { save(it, "已记录") { add = false } }
    UsageSheet(usage, c, { usage = false }) { save(it, "已更新") { usage = false } }
    Confirm(delete, "删除卡片？", "本机记录、流水和对应提醒都会被移除，无法恢复。", "删除", { delete = false }) {
        Repo.remove(c.id) { ok -> if (ok) { ui.home(); ui.toast("已删除") } else ui.toast("删除失败") }
    }
    picked?.let { record ->
        RecordEditor(editRecord, record, c, { editRecord = false }, { editRecord = false; remove = true }) {
            save(it, "流水已更新") { editRecord = false }
        }
    }
    if (remove) picked?.let { record ->
        val next = c.without(record)
        val message = buildList {
            if (next.expiry != c.expiry) add("到期日将恢复为 ${next.expiry ?: "长期有效"}。")
            if (next.balance != c.balance) add("余额将变为 ${next.balance} ${c.currency}。")
            else if (record.debit != "0") add("余额已更新，删除记录不会返还扣款。")
        }.joinToString("").ifEmpty { "删除后无法恢复这条记录。" }
        Confirm(true, "删除这条流水？", message, "删除", { remove = false }) { save(next, "已删除") }
    }
    OverlayDialog(show = qr, title = "eSIM 激活二维码", summary = "请勿向他人展示。二维码不包含确认码本身。", onDismissRequest = { qr = false }) {
        val image = remember(c) { runCatching { Images.qr(c.activation().code()).asImageBitmap() }.getOrNull() }
        Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
            if (image == null) Text("激活信息不完整，请编辑后重试") else Image(image, "激活二维码", Modifier.fillMaxWidth().heightIn(max = 320.dp))
            TextButton("关闭", { qr = false }, Modifier.fillMaxWidth())
        }
    }
}

/** 点按复制号码：触感、图标切换与提示。 */
@Composable
private fun NumberCard(c: Card, today: LocalDate) {
    val ui = LocalUi.current
    val context = LocalContext.current
    val haptic = LocalHapticFeedback.current
    var copied by remember { mutableIntStateOf(0) }
    LaunchedEffect(copied) { if (copied > 0) { delay(1500); copied = 0 } }
    MiuixCard(
        Modifier.fillMaxWidth().padding(horizontal = 12.dp).padding(bottom = 12.dp), pressFeedbackType = PressFeedbackType.Sink, showIndication = c.number.isNotEmpty(),
        onClick = if (c.number.isEmpty()) null else ({
            val clip = ClipData.newPlainText("号码", c.dial + c.number)
            clip.description.extras = android.os.PersistableBundle().apply { putBoolean("android.content.extra.IS_SENSITIVE", true) }
            context.getSystemService(ClipboardManager::class.java).setPrimaryClip(clip)
            haptic.performHapticFeedback(HapticFeedbackType.Confirm)
            copied++; ui.toast("号码已复制")
        }),
    ) {
        BasicComponent(title = c.phone(true).ifEmpty { c.title }, summary = "${c.type} · ${c.status(today)}", startAction = { Logo(c.logo) }, endActions = {
            if (c.number.isNotEmpty()) AnimatedContent(copied > 0, transitionSpec = { (scaleIn(spring(0.5f, 400f)) + fadeIn()) togetherWith (scaleOut() + fadeOut()) }, label = "copy") { done ->
                Icon(rememberSymbolPainter(if (done) MiuixIcons.Symbol.Ok else MiuixIcons.Symbol.Copy), if (done) "已复制" else "复制号码", tint = if (done) MiuixTheme.colorScheme.primary else MiuixTheme.colorScheme.onSurfaceVariantActions)
            }
        })
    }
}

@Composable
private fun Sheet(show: Boolean, title: String, onDismiss: () -> Unit, content: @Composable () -> Unit) =
    OverlayBottomSheet(show = show, title = title, onDismissRequest = onDismiss) {
        Column(Modifier.imePadding().scrollEndHaptic().overScrollVertical().verticalScroll(rememberScrollState(), overscrollEffect = null).padding(bottom = 16.dp)) { content() }
    }

private val wide = Modifier.fillMaxWidth().padding(bottom = 12.dp)

@Composable
private fun RenewSheet(show: Boolean, c: Card, expiry: LocalDate, onDismiss: () -> Unit, onSave: (Card) -> Unit) =
    Sheet(show, "记录续期", onDismiss) {
        val ui = LocalUi.current
        val today = Repo.today
        val fromExpiry = c.renewFrom(expiry)
        var mode by remember(expiry) { mutableIntStateOf(if (fromExpiry < today) 1 else 0) }
        var custom by remember(expiry) { mutableStateOf(c.renewFrom(maxOf(expiry, today))) }
        var debit by remember { mutableStateOf("") }
        var note by remember { mutableStateOf("") }
        val base = if (mode == 1) today else expiry
        val to = if (mode == 2) custom else c.renewFrom(base)
        Group {
            Info("原到期日", expiry.toString())
            Info("续期方式备注", c.keepMethod)
            Choice("计算方式", listOf("从原到期日", "从今天", "自选日期"), mode,
                summary = if (mode == 2) null else Cycle.label(c.tariff(base).cycle)) { mode = it }
            if (mode == 2) DateRow("新到期日", custom) { custom = it }
            else Info("新到期日", if (to < today) "$to（仍已过期）" else to.toString())
            Info("当前余额", if (c.balance.isBlank()) "未填写" else "${c.balance} ${c.currency}")
        }
        if (c.balance.isNotBlank()) {
            Field("从余额扣除 · 留空不扣款", debit, 14, wide, KeyboardType.Decimal) { debit = it }
            if (debit.isNotBlank()) {
                val preview = runCatching { c.balanceAfter(Card.amount(debit)) }
                Hint(preview.fold({ "扣款后余额 $it ${c.currency}，不重复计入成本。" }, { it.message ?: "请检查金额" }))
            }
        } else Hint("如需扣款，请先在卡片详情中更新余额。")
        Field("备注 · 可空", note, 500, wide) { note = it }
        Buttons("取消", "确认续期", onDismiss, enabled = !Repo.writing) {
            try { onSave(c.renewed(to, today, debit, note)) }
            catch (e: IllegalArgumentException) { ui.toast(e.message ?: "请检查日期和金额") }
        }
    }

@Composable
private fun RecordSheet(show: Boolean, c: Card, onDismiss: () -> Unit, onSave: (Card) -> Unit) = Sheet(show, "添加流水", onDismiss) {
    val ui = LocalUi.current
    val kinds = listOf(Kind.TOPUP, Kind.OTHER)
    var kind by remember { mutableStateOf(Kind.TOPUP) }
    var deposit by remember { mutableStateOf(c.auto) }
    var date by remember { mutableStateOf(Repo.today) }
    var amount by remember { mutableStateOf("") }
    var note by remember { mutableStateOf("") }
    Group {
        Choice("类型", kinds.map { it.label }, kinds.indexOf(kind)) { kind = kinds[it] }
        DateRow("日期", date) { date = it }
        if (kind == Kind.TOPUP) SwitchPreference(checked = deposit, onCheckedChange = { deposit = it },
            title = "充值到余额", summary = "只记实付，避免与自动扣费重复。余额仍需手动更新。")
    }
    Field("金额 · ${c.currency} · 可空", amount, 14, wide, KeyboardType.Decimal) { amount = it }
    Field("备注 · 可空", note, 500, wide) { note = it }
    Buttons("取消", "保存", onDismiss) {
        try {
            require(date >= c.start) { "流水不能早于持有日期" }
            require(date <= Repo.today) { "日期不能晚于今天" }
            onSave(c.copy(records = c.records + Record(kind = kind, date = date, amount = Card.amount(amount), note = note.trim(), deposit = kind == Kind.TOPUP && deposit)))
        } catch (e: IllegalArgumentException) { ui.toast(e.message ?: "请检查输入") }
    }
}

@Composable
private fun RecordEditor(show: Boolean, record: Record, card: Card, close: () -> Unit, delete: () -> Unit, onSave: (Card) -> Unit) =
    Sheet(show, "编辑${record.kind.label}流水", close) {
        val ui = LocalUi.current
        var date by remember(record) { mutableStateOf(record.date) }
        var amount by remember(record) { mutableStateOf(record.amount) }
        var note by remember(record) { mutableStateOf(record.note) }
        var deposit by remember(record) { mutableStateOf(record.deposit) }
        Group {
            DateRow("日期", date) { date = it }
            if (record.kind == Kind.TOPUP) SwitchPreference(
                checked = deposit, onCheckedChange = { deposit = it }, title = "充值到余额",
                summary = "只记实付，避免与自动扣费重复。余额仍需手动更新。"
            )
            if (record.kind == Kind.RENEW) {
                Info("续期后到期日", record.after?.toString())
                if (record.debit != "0") Info("余额扣除", "${record.debit} ${card.currency}")
            }
        }
        if (record.kind == Kind.TOPUP || record.kind == Kind.OTHER || record.amount != "0") Field("金额 · ${card.currency}", amount, 14, wide, KeyboardType.Decimal) { amount = it }
        Field("备注", note, 500, wide) { note = it }
        if (record.kind == Kind.RENEW) Hint("修改记录日期不会重新计算到期日或扣款。")
        TextButton("删除这条流水", delete, wide, colors = ButtonDefaults.textButtonColors(textColor = MiuixTheme.colorScheme.error))
        Buttons("取消", "保存", close) {
            try {
                require(date in card.start..Repo.today) { "流水日期应在持有日至今天之间" }
                val next = record.copy(date = date, amount = Card.amount(amount), note = note.trim(), deposit = deposit)
                onSave(card.copy(records = card.records.map { if (it.id == next.id) next else it }))
            } catch (e: IllegalArgumentException) { ui.toast(e.message ?: "请检查输入") }
        }
    }

@Composable
private fun UsageSheet(show: Boolean, c: Card, onDismiss: () -> Unit, onSave: (Card) -> Unit) = Sheet(show, "更新余额", onDismiss) {
    val ui = LocalUi.current
    var balance by remember { mutableStateOf(c.balance) }
    Field("余额 · ${c.currency}", balance, 14, wide, KeyboardType.Decimal) { balance = it }
    Hint("只作记录，不计入成本。")
    Buttons("取消", "保存", onDismiss) {
        try {
            onSave(c.updateBalance(balance, Repo.today))
        } catch (e: IllegalArgumentException) { ui.toast(e.message ?: "请检查输入") }
    }
}
