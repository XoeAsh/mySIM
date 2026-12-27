package top.isld.mysim

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.InputTransformation
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.maxLength
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.Alignment
import androidx.compose.ui.semantics.Role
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
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import java.time.LocalDate
import kotlinx.coroutines.delay
import top.yukonga.miuix.kmp.basic.Card as MiuixCard
import top.yukonga.miuix.kmp.utils.PressFeedbackType
import top.yukonga.miuix.kmp.basic.ButtonDefaults
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.BasicComponent
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.TextButton
import top.yukonga.miuix.kmp.basic.TextField
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.symbol.rememberSymbolPainter
import top.yukonga.miuix.kmp.icon.symbol.Copy
import top.yukonga.miuix.kmp.icon.symbol.Edit
import top.yukonga.miuix.kmp.icon.symbol.Ok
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
    Secure(qr || (reveal && c.hasActivation))
    androidx.lifecycle.compose.LifecycleEventEffect(androidx.lifecycle.Lifecycle.Event.ON_STOP) {
        qr = false
        reveal = false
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
                if (c.expiry != null) {
                    QuickRenew(c, c.expiry) { save(it, "已续期至 ${it.expiry}") }
                    ArrowPreference(title = "记录续期",
                        summary = listOf("到期日 ${c.expiry}", c.keepMethod).filter { it.isNotBlank() }.joinToString(" · "),
                        onClick = { renew = true }, holdDownState = renew)
                }
                ArrowPreference(title = "更新余额", summary = c.balance.takeIf { it.isNotEmpty() }?.let { "$it ${c.currency}" }
                    ?: "未填写", onClick = { usage = true }, holdDownState = usage)
            }
            Group(c.termTitle) {
                Info("套餐信息", c.plan)
                Info("持有日期", "${c.start} · 已持有 ${c.held(today)} 天")
                Info("到期日期", c.expiry?.toString() ?: "长期有效")
                if (c.expiry != null) {
                    Info("续期方式", c.renewalMode.label)
                    Info("续期方式备注", c.keepMethod)
                    if (c.archived == null) Info("到期提醒", Card.LEAD_LABELS[Card.LEADS.indexOf(c.lead)])
                }
                Info(c.cycleTitle, Cycle.label(c.renew))
                Info("每期费用", "${c.fee} ${c.currency}")
                if (c.archived != null) Info("归档日期", c.archived.toString())
            }
            Group {
                ArrowPreference(title = "流水记录", summary = "共 ${c.records.size} 条",
                    onClick = { ui.open(Route.Records(c.id)) })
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
            TextButton(if (c.archived == null) "归档卡片" else "恢复卡片", { archive = true }, sheetField.padding(horizontal = 12.dp))
            TextButton("删除卡片", { delete = true }, Modifier.fillMaxWidth().padding(horizontal = 12.dp), colors = ButtonDefaults.textButtonColors(textColor = MiuixTheme.colorScheme.error))
        }
    }

    val restoring = c.archived != null
    Confirm(archive, if (restoring) "恢复卡片？" else "归档卡片？",
        if (restoring) "恢复后将重新启用到期提醒，有效卡片将纳入持有成本统计。" else "保留卡片资料和记录，暂停提醒并从统计中移除。可在设置中恢复。",
        if (restoring) "恢复" else "归档", { archive = false }) {
        save(c.copy(archived = if (restoring) null else today), if (restoring) "已恢复" else "已归档") { ui.back() }
    }
    if (c.expiry != null && c.archived == null) RenewSheet(renew, c, c.expiry, { renew = false }) {
        save(it, "已续期至 ${it.expiry}") { renew = false }
    }
    UsageSheet(usage, c, { usage = false }) { save(it, "已更新") { usage = false } }
    Confirm(delete, "删除卡片？", "本机记录、流水和对应提醒都会被移除，无法恢复。", "删除", { delete = false }) {
        Repo.remove(c.id) { ok -> if (ok) { ui.home(); ui.toast("已删除") } else ui.toast("删除失败") }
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

/** 先展示本次变动，4 秒内再次点按才保存。 */
@Composable
private fun QuickRenew(c: Card, expiry: LocalDate, onSave: (Card) -> Unit) {
    val ui = LocalUi.current
    val haptic = LocalHapticFeedback.current
    var pending by remember(c) { mutableStateOf<Card?>(null) }
    var since by remember { mutableLongStateOf(0L) }
    LaunchedEffect(pending) {
        if (pending != null) {
            delay(4000)
            pending = null
        }
    }
    val next = pending
    val scheme = MiuixTheme.colorScheme
    val back by animateColorAsState(if (next != null) scheme.error else scheme.primary, label = "back")
    val front by animateColorAsState(if (next != null) scheme.onError else scheme.onPrimary, label = "front")
    val label = when {
        next == null -> "快速续期"
        requireNotNull(next.expiry) < expiry -> "确认缩短有效期至 ${next.expiry}"
        else -> "确认续期至 ${next.expiry}"
    }
    TextButton(label, onClick = {
        val now = SystemClock.elapsedRealtime()
        val today = LocalDate.now()
        if (next == null || now - since >= 4000 || next.records.last().date != today) {
            try {
                pending = c.quickRenewed(today)
                since = now
                haptic.performHapticFeedback(HapticFeedbackType.ContextClick)
            } catch (e: IllegalArgumentException) {
                pending = null
                ui.toast(e.message ?: "无法续期")
            }
        } else if (now - since > 350) {
            pending = null
            haptic.performHapticFeedback(HapticFeedbackType.Confirm)
            onSave(next)
        }
    }, enabled = !Repo.writing,
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp).padding(top = 16.dp, bottom = 4.dp),
        colors = ButtonDefaults.textButtonColors(color = back, textColor = front))
    if (next != null) {
        val change = when {
            c.fee == "0" -> "本次免费"
            c.balance.isEmpty() -> "未填写余额，本次不扣款"
            else -> "扣除 ${c.fee} ${c.currency}，剩余 ${next.balance} ${c.currency}"
        }
        Hint(if (requireNotNull(next.expiry) < next.records.last().date) "续期后仍已过期 · $change" else change)
    }
}

@Composable
private fun RenewSheet(show: Boolean, c: Card, expiry: LocalDate, onDismiss: () -> Unit, onSave: (Card) -> Unit) =
    Sheet(show, "记录续期", onDismiss) {
        val ui = LocalUi.current
        val today = Repo.today
        val amount = rememberTextFieldState()
        val debit = amount.text.toString().replace('−', '-').replace('－', '-')
        var note by remember { mutableStateOf("") }
        var date by remember(show, today) { mutableStateOf(today) }
        val to = c.renewalDate(date)
        Group {
            Info("原到期日", expiry.toString())
            if (c.renewalMode == RenewalMode.TODAY) {
                DateRow("操作日期", date) { date = it }
            }
            Info("新到期日", if (to < today) "$to（仍已过期）" else to.toString())
            Info("当前余额", if (c.balance.isBlank()) "未填写" else "${c.balance} ${c.currency}")
        }
        val validDate = date in c.start..today
        when {
            !validDate -> Hint("操作日期应在 ${c.start} 至今天之间。")
            to < expiry -> Hint("按 $date 起算会缩短有效期，原到期日为 $expiry。")
            to == expiry -> Hint("新旧到期日相同，本次余额不变。")
        }
        TextField(
            state = amount, label = "续期金额 · ${c.currency}", modifier = sheetField,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
            lineLimits = TextFieldLineLimits.SingleLine, inputTransformation = InputTransformation.maxLength(14),
            leadingIcon = {
                Box(Modifier.size(44.dp).clickable(role = Role.Button, onClickLabel = "切换正负号") {
                    val value = if (debit.startsWith('-')) debit.drop(1) else "-" + debit.removePrefix("+")
                    amount.setTextAndPlaceCursorAtEnd(value)
                }, contentAlignment = Alignment.Center) {
                    Text("±", style = MiuixTheme.textStyles.title3, color = MiuixTheme.colorScheme.primary)
                }
            },
        )
        val preview = runCatching {
            val value = Card.renewalAmount(debit)
            val remaining = c.balanceAfter(value)
            when {
                value == "0" -> "正数扣款，负数充值保号，留空或填 0 不改变余额。"
                value.startsWith('-') -> (if (c.balance.isEmpty()) "原余额按 0 计算。" else "") +
                    "充值保号 ${value.drop(1)} ${c.currency}，充值后余额 $remaining ${c.currency}。"
                else -> "扣款后余额 $remaining ${c.currency}。"
            }
        }
        Hint(preview.getOrElse { it.message ?: "请检查金额" })
        Field("备注 · 可空", note, 500, sheetField) { note = it }
        Buttons("取消", if (to < expiry) "确认缩短有效期" else "确认续期", onDismiss, enabled = !Repo.writing && validDate && to != expiry && preview.isSuccess) {
            try { onSave(c.renewed(date, debit, note)) }
            catch (e: IllegalArgumentException) { ui.toast(e.message ?: "请检查日期和金额") }
        }
    }

@Composable
private fun UsageSheet(show: Boolean, c: Card, onDismiss: () -> Unit, onSave: (Card) -> Unit) = Sheet(show, "更新余额", onDismiss) {
    val ui = LocalUi.current
    var balance by remember { mutableStateOf(c.balance) }
    Field("余额 · ${c.currency}", balance, 14, sheetField, KeyboardType.Decimal) { balance = it }
    if (c.expiry != null) Hint("快速续期自动扣除每期费用，普通续期可填写正数扣款或负数充值保号。")
    if (c.records.any { it.debitApplied }) Hint("保存后以此余额为准，删除之前的流水将不再改变余额。")
    Buttons("取消", "保存", onDismiss) {
        try {
            onSave(c.updateBalance(balance, Repo.today))
        } catch (e: IllegalArgumentException) { ui.toast(e.message ?: "请检查输入") }
    }
}
