package top.isld.mysim

import androidx.compose.foundation.Image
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
import android.os.SystemClock
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.togetherWith
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableLongStateOf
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
    var renew by remember { mutableStateOf(false) }
    var usage by remember { mutableStateOf(false) }
    var delete by remember { mutableStateOf(false) }
    var adding by remember { mutableStateOf(Kind.KEEP) }
    var add by remember { mutableStateOf(false) }
    var picked by remember { mutableStateOf<Record?>(null) }
    var remove by remember { mutableStateOf(false) }
    Secure(qr || (reveal && c.hasActivation))
    fun save(card: Card, done: String) = ui.toast(if (Repo.save(card)) done else "保存失败，请检查日期与存储空间")

    ListPage(c.title, ui::back, actions = {
        BarButton(MiuixIcons.Symbol.Edit, "编辑") { ui.open(Route.Edit(c.id)) }
    }) {
        item {
            NumberCard(c, today)
            Group("快捷操作") {
                if (c.expiry != null) QuickRenew(c, today) { save(it, "已续期至 ${it.expiry}") }
                ArrowPreference(title = if (c.expiry != null) "自定义续期" else "续期", summary = c.expiry?.let { "当前到期日 $it" } ?: "长期有效，尚未设置到期日", onClick = { renew = true }, holdDownState = renew)
                if (c.keep != 0) ArrowPreference(title = "记录保号", summary = "下次保号 ${c.keepDue}", onClick = { adding = Kind.KEEP; add = true })
                ArrowPreference(title = "记录充值或支出", onClick = { adding = Kind.TOPUP; add = true })
                ArrowPreference(title = "更新余额与流量", summary = listOfNotNull(c.balance.ifEmpty { null }?.let { "余额 $it ${c.currency}" }, c.data.ifEmpty { null }?.let { "流量 $it" }, c.usageDate?.let { "更新于 $it" }).joinToString(" · ").ifEmpty { null }, onClick = { usage = true }, holdDownState = usage)
            }
            Group("有效期") {
                Info("持有日期", "${c.start} · 已持有 ${c.held(today)} 天")
                Info("到期日期", c.expiry?.toString() ?: "长期有效")
                Info("续期周期", Cycle.label(c.renew))
                if (c.keep != 0) Info("保号周期", "${Cycle.label(c.keep)} · 上次 ${if (c.records.any { it.kind == Kind.KEEP }) c.lastKeep else "无记录，从持有日算起"}")
                Info("提醒", if (c.dues().isEmpty()) "无需提醒" else Card.LEAD_LABELS[Card.LEADS.indexOf(c.lead)])
            }
            Group("成本 · ${c.currency}") {
                val t = c.tariff(today)
                Info("累计", Card.money(c.cost(today)))
                Info("购卡费 / 额外支出", "${c.initial} / ${c.extra}")
                Info("周期费用", if (c.auto) "${Cycle.label(t.cycle)} ${t.fee} · 已计 ${c.periods(today)} 期，共 ${Card.money(c.accrued(today))}" else "${Cycle.label(t.cycle)} ${t.fee} · 不自动累计")
                c.tariffs.filter { it.from > today }.forEach { Info("${it.from} 起", "${Cycle.label(it.cycle)} ${it.fee}") }
                Info("流水合计", Card.money(c.recorded))
                Info("周期折算", "月均 ${c.rate(today, true)} · 日均 ${c.rate(today, false)}")
            }
            if (c.records.isNotEmpty()) Group("流水记录") {
                c.records.sortedByDescending { it.date }.forEach { r ->
                    BasicComponent(
                        title = r.kind.label, onClick = { picked = r; remove = true },
                        summary = listOfNotNull("${r.date}", r.after?.let { "续至 $it" }, r.note.ifEmpty { null }).joinToString(" · "),
                        endActions = { if (r.amount != "0") Text(r.amount, style = MiuixTheme.textStyles.body2, color = MiuixTheme.colorScheme.onSurfaceVariantActions) },
                    )
                }
            }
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
            TextButton("删除卡片", { delete = true }, Modifier.fillMaxWidth().padding(horizontal = 12.dp), colors = ButtonDefaults.textButtonColors(textColor = MiuixTheme.colorScheme.error))
        }
    }

    RenewSheet(renew, c, { renew = false }) { save(it, "已续期至 ${it.expiry}") }
    RecordSheet(add, adding, c, { add = false }) { save(it, "已记录") }
    UsageSheet(usage, c, { usage = false }) { save(it, "已更新") }
    Confirm(delete, "删除卡片？", "本机记录、流水和对应提醒都会被移除，无法恢复。", "删除", { delete = false }) {
        if (Repo.remove(c.id)) { ui.home(); ui.toast("已删除") } else ui.toast("删除失败")
    }
    val undo = picked?.let { it.kind == Kind.RENEW && c.without(it).expiry != c.expiry } == true
    Confirm(remove, "删除这条流水？", if (undo) "到期日会恢复为 ${picked?.before ?: "长期有效"}。" else "不会改变到期日。", "删除", { remove = false }) {
        picked?.let { save(c.without(it), "已删除") }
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
            context.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("号码", c.dial + c.number))
            haptic.performHapticFeedback(HapticFeedbackType.Confirm)
            copied++; ui.toast("已复制 ${c.dial} ${c.number}".replace("  ", " "))
        }),
    ) {
        BasicComponent(title = c.phone(true).ifEmpty { c.title }, summary = "${c.type} · ${c.status(today)}", startAction = { Logo(c.logo) }, endActions = {
            if (c.number.isNotEmpty()) AnimatedContent(copied > 0, transitionSpec = { (scaleIn(spring(0.5f, 400f)) + fadeIn()) togetherWith (scaleOut() + fadeOut()) }, label = "copy") { done ->
                Icon(rememberSymbolPainter(if (done) MiuixIcons.Symbol.Ok else MiuixIcons.Symbol.Copy), if (done) "已复制" else "复制号码", tint = if (done) MiuixTheme.colorScheme.primary else MiuixTheme.colorScheme.onSurfaceVariantActions)
            }
        })
    }
}

/** 第一次点按变为确认状态，再点一次才续期；4 秒不操作自动恢复。 */
@Composable
private fun QuickRenew(c: Card, today: LocalDate, onSave: (Card) -> Unit) {
    val haptic = LocalHapticFeedback.current
    var armed by remember { mutableStateOf(false) }
    var since by remember { mutableLongStateOf(0L) }
    LaunchedEffect(armed) { if (armed) { delay(4000); armed = false } }
    val to = c.expiry?.let(c::renewFrom)?.takeIf { it >= today } ?: c.renewFrom(today)
    val fee = Card.amount(if (c.auto) "" else c.tariff(today).fee)
    val scheme = MiuixTheme.colorScheme
    val back by animateColorAsState(if (armed) scheme.error else scheme.primary, label = "back")
    val front by animateColorAsState(if (armed) scheme.onError else scheme.onPrimary, label = "front")
    TextButton(
        if (armed) "确认续期至 $to" + (if (fee != "0") "，记 $fee ${c.currency}" else "") + "？" else "快速续期",
        onClick = {
            val now = SystemClock.uptimeMillis()
            if (!armed) { armed = true; since = now; haptic.performHapticFeedback(HapticFeedbackType.ContextClick) }
            else if (now - since > 350) { armed = false; haptic.performHapticFeedback(HapticFeedbackType.Confirm); onSave(c.renewed(to, today, fee)) }
        },
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp).padding(top = 16.dp, bottom = 4.dp),
        colors = ButtonDefaults.textButtonColors(color = back, textColor = front),
    )
}

@Composable
private fun Sheet(show: Boolean, title: String, onDismiss: () -> Unit, content: @Composable () -> Unit) =
    OverlayBottomSheet(show = show, title = title, onDismissRequest = onDismiss) {
        Column(Modifier.imePadding().scrollEndHaptic().overScrollVertical().verticalScroll(rememberScrollState(), overscrollEffect = null).padding(bottom = 16.dp)) { content() }
    }

private val wide = Modifier.fillMaxWidth().padding(bottom = 12.dp)

@Composable
private fun RenewSheet(show: Boolean, c: Card, onDismiss: () -> Unit, onSave: (Card) -> Unit) = Sheet(show, "续期", onDismiss) {
    val ui = LocalUi.current; val today = Repo.today
    // 从原到期日续一期仍已过期时，默认改从今天算
    val fromOld = c.expiry?.let(c::renewFrom); val fromToday = c.renewFrom(today)
    var mode by remember { mutableIntStateOf(if (fromOld == null || fromOld < today) 1 else 0) }
    var custom by remember { mutableStateOf(maxOf(fromToday, today)) }
    var amount by remember { mutableStateOf(if (c.auto) "" else c.tariff(today).fee) }
    var note by remember { mutableStateOf("") }
    val to = when (mode) { 0 -> fromOld ?: fromToday; 1 -> fromToday; else -> custom }
    Group {
        Choice("计算方式", listOf("从原到期日", "从今天", "自选日期"), mode, summary = "续期周期 ${Cycle.label(c.renew)}") { mode = if (it == 0 && fromOld == null) 1 else it }
        if (mode == 2) DateRow("新到期日", custom) { custom = it }
        Info("续期后到期日", if (to < today) "$to（仍已过期）" else "$to")
    }
    Field(if (c.auto) "额外实付 · 可空" else "实付金额 · ${c.currency}", amount, 14, wide, KeyboardType.Decimal) { amount = it }
    if (c.auto) Hint("这张卡会自动累计周期费用，不用在这里重复填写。")
    Field("备注 · 可空", note, 500, wide) { note = it }
    Buttons("取消", "续期", onDismiss) {
        try { onSave(c.renewed(to, today, Card.amount(amount), note.trim())); onDismiss() } catch (e: IllegalArgumentException) { ui.toast(e.message ?: "请检查输入") }
    }
}

@Composable
private fun RecordSheet(show: Boolean, initial: Kind, c: Card, onDismiss: () -> Unit, onSave: (Card) -> Unit) = Sheet(show, "添加流水", onDismiss) {
    val ui = LocalUi.current
    val kinds = listOf(Kind.KEEP, Kind.TOPUP, Kind.OTHER)
    var kind by remember { mutableStateOf(initial) }
    var date by remember { mutableStateOf(Repo.today) }
    var amount by remember { mutableStateOf("") }
    var note by remember { mutableStateOf("") }
    Group {
        Choice("类型", kinds.map { it.label }, kinds.indexOf(kind)) { kind = kinds[it] }
        DateRow("日期", date) { date = it }
    }
    Field("金额 · ${c.currency} · 可空", amount, 14, wide, KeyboardType.Decimal) { amount = it }
    Field(if (kind == Kind.KEEP) "保号方式，如发短信、拨打电话 · 可空" else "备注 · 可空", note, 500, wide) { note = it }
    Buttons("取消", "保存", onDismiss) {
        try {
            require(date <= Repo.today) { "日期不能晚于今天" }
            onSave(c.copy(records = c.records + Record(kind = kind, date = date, amount = Card.amount(amount), note = note.trim()))); onDismiss()
        } catch (e: IllegalArgumentException) { ui.toast(e.message ?: "请检查输入") }
    }
}

@Composable
private fun UsageSheet(show: Boolean, c: Card, onDismiss: () -> Unit, onSave: (Card) -> Unit) = Sheet(show, "余额与流量", onDismiss) {
    val ui = LocalUi.current
    var balance by remember { mutableStateOf(c.balance) }
    var data by remember { mutableStateOf(c.data) }
    Field("余额 · ${c.currency}", balance, 14, wide, KeyboardType.Decimal) { balance = it }
    Field("剩余流量，如 2.5 GB", data, 40, wide) { data = it }
    Hint("只作记录，不计入成本。")
    Buttons("取消", "保存", onDismiss) {
        try {
            onSave(c.copy(balance = if (balance.isBlank()) "" else Card.amount(balance), data = data.trim(), usageDate = Repo.today)); onDismiss()
        } catch (e: IllegalArgumentException) { ui.toast(e.message ?: "请检查输入") }
    }
}
