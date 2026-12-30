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
import androidx.compose.foundation.text.input.maxLengthReject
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
    var binding by remember { mutableStateOf(false) }
    var usage by remember { mutableStateOf(false) }
    var archive by remember { mutableStateOf(false) }
    var delete by remember { mutableStateOf(false) }
    var renew by remember { mutableStateOf(false) }
    androidx.lifecycle.compose.LifecycleEventEffect(androidx.lifecycle.Lifecycle.Event.ON_STOP) {
        qr = false
        reveal = false
    }
    fun save(card: Card, done: String, success: () -> Unit = {}) {
        if (Repo.writing) return
        Repo.save(card) { ok ->
            if (ok) success()
            ui.toast(if (ok) done else tr("保存失败，请检查日期与存储空间"))
        }
    }

    ListPage(c.title, ui::back, actions = {
        if (c.archived == null) BarButton(MiuixIcons.Symbol.Edit, tr("编辑")) { ui.open(Route.Edit(c.id)) }
    }) {
        item {
            NumberCard(c, today)
            if (c.archived == null && c.expiry != null) Group(tr("快捷操作")) {
                QuickRenew(c, c.expiry) { save(it, tr("已续期至 {0}", it.expiry)) }
                ArrowPreference(title = tr("记录续期"),
                    summary = listOf(tr("到期日 {0}", c.expiry), c.keepMethod).filter { it.isNotBlank() }.joinToString(" · "),
                    onClick = { renew = true }, holdDownState = renew)
            }
            Group(tr("卡片资料")) {
                if (c.archived == null) ValuePreference(tr("当前余额"), c.balanceLabel) { usage = true }
                else Info(tr("当前余额"), c.balanceLabel)
                c.availableCycles?.takeIf { c.archived==null }?.let { count ->
                    Info(tr("可续期次数"), if (count == 0L) tr("余额不足") else tr("{0} 次",count))
                    if (count>0) Info(tr("预计可维持至"),remember(c,today){c.forecast(today)}?.toString())
                }
                Info(tr("套餐信息"), c.plan)
                Info(tr("套餐到期日"), c.planExpiry?.toString())
                Info(tr("标签"), c.tags.tokens().joinToString(" · "))
                if (c.type == PHYSICAL) Info(tr("存放位置"),c.storage)
                if (c.archived == null) Info(tr("下次提醒"),c.nextNotice(Repo.today))
                Info(tr("持有日期"), tr("{0} · 已持有 {1} 天", c.start, c.held(today)))
                Info(tr("国家或地区"), Dial.country(c.iso))
                if (c.archived == null) {
                    if (!Devices.book.managed) {
                        Info(tr("设备名称"), c.manualDevice.ifBlank { tr("未填写") })
                        if (c.type == ESIM) Info(tr("eSIM 载体"), c.manualMedium.ifBlank { tr("未填写") })
                    } else {
                    val slot = Devices.book.device(c)
                    if (c.type == ESIM) {
                        val carrier = Devices.book.carrier(c)
                        ValuePreference(tr("eSIM 载体"), carrier?.label ?: tr("未选择")) { binding = true }
                        Info(tr("设备卡槽"), slot?.let(Devices.book::label)
                            ?: tr("未绑定。请在设备管理中编辑 eSIM 载体，修改所属设备。"))
                    } else ValuePreference(tr("设备卡槽"), slot?.let(Devices.book::label) ?: tr("未绑定")) {
                        if (slot == null) binding = true else ui.open(Route.DeviceSettings(slot.key))
                    }
                    }
                }
                Info(tr("其他备注"), c.note)
            }
            Group(c.termTitle) {
                Info(tr("到期日期"), c.expiry?.toString() ?: tr("长期有效"))
                if (c.expiry != null) {
                    Info(tr("续期逻辑"), c.renewalMode.label)
                    Info(tr("续期方式"), c.keepMethod)
                }
                Info(c.cycleTitle, Cycle.label(c.renew))
                Info(tr("每期费用"), "${c.fee} ${c.currency}")
                if (c.archived != null) Info(tr("归档日期"), c.archived.toString())
            }
            Group(tr("高级信息")) {
                CodesEntry(c)
                CopyInfo("Carrier ID", c.carrierId)
                CopyInfo("MCC / MNC", c.networkCode)
                CopyInfo("ICCID", c.iccid)
                if (c.type == ESIM) {
                    if (Devices.book.managed && c.archived == null) CopyInfo("EID", c.eid, onRow = { binding = true })
                    else CopyInfo("EID", c.eid)
                }
                CopyInfo("IMEI", c.imei, if (Devices.book.managed && c.archived == null && c.type == ESIM && Devices.book.device(c) == null) tr("未绑定") else tr("未填写"))
            }
            Group {
                ArrowPreference(title = tr("流水记录"), summary = tr("共 {0} 条", c.records.size),
                    onClick = { ui.open(Route.Records(c.id)) })
            }
            if (c.type == ESIM && c.hasActivation && !Protection.allowed("activation")) {
                val host = androidx.activity.compose.LocalActivity.current as MainActivity
                Group { ArrowPreference(title = tr("查看激活信息"), onClick = {
                    host.verification.ask { Protection.passed = Protection.passed + "activation" }
                }) }
            } else if (c.type == ESIM && c.hasActivation) Group(tr("eSIM 激活信息")) {
                Info(tr("SM-DP+ 地址"), c.host)
                if (reveal) { Info(tr("激活码"), c.token); Info("OID", c.oid); Info(tr("确认码"), c.confirmation) }
                SwitchPreference(checked = reveal, onCheckedChange = { reveal = it }, title = tr("显示激活码和确认码"))
                if (c.host.isNotEmpty()) ArrowPreference(title = tr("查看激活二维码"), onClick = { reveal = false; qr = true }, holdDownState = qr)
            }
            TextButton(if (c.archived == null) tr("归档卡片") else tr("恢复卡片"), { archive = true }, sheetField.padding(horizontal = 12.dp))
            TextButton(tr("删除卡片"), { delete = true }, Modifier.fillMaxWidth().padding(horizontal = 12.dp), colors = ButtonDefaults.textButtonColors(textColor = MiuixTheme.colorScheme.error))
        }
    }

    val restore = if (archive && c.archived != null) Devices.book.restore(c) else null
    Confirm(archive, if (restore != null) tr("恢复卡片？") else tr("归档卡片？"),
        when {
            restore == null -> tr("保留卡片和流水，暂停提醒。归档时的 EID 和 IMEI 将固定保存，不再跟随设备变更。")
            restore.needsSetup -> tr("原设备不存在或绑定已变更。恢复时将清空本卡的设备编号，请重新选择设备。卡片和流水会保留。")
            else -> tr("恢复后将按全局设置提醒到期，有效卡片将纳入持有成本统计。")
        },
        if (restore != null) tr("恢复") else tr("归档"), { archive = false }) {
        val message = when {
            restore == null -> tr("已归档")
            restore.needsSetup -> tr("已恢复，请重新选择设备")
            else -> tr("已恢复")
        }
        save(restore?.card ?: c.archiveOn(today), message) { ui.back() }
    }
    if (c.expiry != null && c.archived == null) RenewSheet(renew, c, c.expiry, { renew = false }) {
        save(it, tr("已续期至 {0}", it.expiry)) { renew = false }
    }
    Sheet(binding, if (c.type == ESIM) tr("eSIM 载体") else tr("绑定卡槽"), { binding = false }) {
        val book = Devices.book
        if (c.type == ESIM) {
            book.carriers.values.forEach { carrier ->
                ArrowPreference(title = carrier.label, summary = carrier.summary + "\n" +
                    (book.slots[carrier.slotKey]?.let(book::label) ?: tr("未绑定")), enabled = !Repo.writing,
                    onClick = { save(c.selectCarrier(carrier), tr("已更新")) { binding = false } })
            }
            if (book.carrier(c) != null || c.eid.isNotBlank()) {
                ArrowPreference(title = tr("取消设备关联"), onClick = {
                    save(c.selectCarrier(null), tr("已更新")) { binding = false }
                })
            }
        } else book.slots.values.forEach { slot ->
            ArrowPreference(title = Devices.book.label(slot), summary = slot.summary, enabled = !Repo.writing,
                onClick = { save(c.selectSlot(slot), tr("已更新")) { binding = false } })
        }
        TextButton(tr("管理设备"), { binding = false; ui.open(Route.Devices) }, Modifier.fillMaxWidth())
    }
    UsageSheet(usage, c, { usage = false }) { save(it, tr("已更新")) { usage = false } }
    Confirm(delete, tr("删除卡片？"), Repo.library.deleteHint, Repo.library.deleteAction, { delete = false }) {
        Repo.remove(c.id) { ok -> if (ok) { ui.home(); ui.toast(tr("已删除")) } else ui.toast(tr("删除失败")) }
    }
    OverlayDialog(show = qr, title = tr("eSIM 激活二维码"),
        summary = if (Settings.secure) tr("已开启「始终禁止截屏」，可在设置中关闭。")
            else tr("可截图用于激活，请勿分享。二维码不含确认码。"),
        onDismissRequest = { qr = false }) {
        val image = remember(c) { runCatching { Images.qr(c.activation().code()).asImageBitmap() }.getOrNull() }
        Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
            if (image == null) Text(tr("激活信息不完整，请编辑后重试")) else Image(image, tr("激活二维码"), Modifier.fillMaxWidth().heightIn(max = 320.dp))
            TextButton(tr("关闭窗口"), { qr = false }, Modifier.fillMaxWidth())
        }
    }
}

@Composable
internal fun CopyInfo(label: String, value: String, missing: String = tr("未填写"), onRow: (() -> Unit)? = null) {
    val ui = LocalUi.current
    val context = LocalContext.current
    if (value.isBlank()) {
        if (onRow == null) Info(label, missing) else ValuePreference(label, missing, onRow)
        return
    }
    fun copyValue() {
        val clip = ClipData.newPlainText(label, value)
        clip.description.extras = android.os.PersistableBundle().apply { putBoolean("android.content.extra.IS_SENSITIVE", true) }
        context.getSystemService(ClipboardManager::class.java).setPrimaryClip(clip)
        ui.toast(tr("已复制"))
    }
    BasicComponent(title = label, summary = value, endActions = {
        val action = if (onRow == null) Modifier else Modifier.clickable(onClick = ::copyValue).padding(10.dp)
        Icon(rememberSymbolPainter(MiuixIcons.Symbol.Copy), tr("复制"), modifier = action,
            tint = MiuixTheme.colorScheme.onSurfaceVariantActions)
    }, onClick = onRow ?: ::copyValue)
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
            val clip = ClipData.newPlainText(tr("号码"), c.dial + c.number)
            clip.description.extras = android.os.PersistableBundle().apply { putBoolean("android.content.extra.IS_SENSITIVE", true) }
            context.getSystemService(ClipboardManager::class.java).setPrimaryClip(clip)
            haptic.performHapticFeedback(HapticFeedbackType.Confirm)
            copied++; ui.toast(tr("号码已复制"))
        }),
    ) {
        BasicComponent(title = c.phone(true).ifEmpty { c.title }, summary = "${typeName(c.type)} · ${c.status(today)}", startAction = { Logo(c.logo) }, endActions = {
            if (c.number.isNotEmpty()) AnimatedContent(copied > 0, transitionSpec = { (scaleIn(spring(0.5f, 400f)) + fadeIn()) togetherWith (scaleOut() + fadeOut()) }, label = "copy") { done ->
                Icon(rememberSymbolPainter(if (done) MiuixIcons.Symbol.Ok else MiuixIcons.Symbol.Copy), if (done) tr("已复制") else tr("复制号码"), tint = if (done) MiuixTheme.colorScheme.primary else MiuixTheme.colorScheme.onSurfaceVariantActions)
            }
        })
    }
}

/** 先展示本次变动，4 秒内再次点按才保存。 */
@Composable
internal fun QuickRenew(c: Card, expiry: LocalDate, asRow: Boolean = false, onSave: (Card) -> Unit) {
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
        next == null -> tr("快速续期")
        requireNotNull(next.expiry) < expiry -> tr("确认缩短有效期至 {0}", next.expiry)
        else -> tr("确认续期至 {0}", next.expiry)
    }
    val activate: () -> Unit = {
        val now = SystemClock.elapsedRealtime()
        val today = LocalDate.now()
        if (next == null || now - since >= 4000 || next.records.last().date != today) {
            try {
                pending = c.quickRenewed(today)
                since = now
                haptic.performHapticFeedback(HapticFeedbackType.ContextClick)
            } catch (e: IllegalArgumentException) {
                pending = null
                ui.toast(e.message ?: tr("无法续期"))
            }
        } else if (now - since > 350) {
            pending = null
            haptic.performHapticFeedback(HapticFeedbackType.Confirm)
            onSave(next)
        }
    }
    if (asRow) ArrowPreference(title = label, enabled = !Repo.writing, onClick = activate)
    else TextButton(label, onClick = activate, enabled = !Repo.writing,
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp).padding(top = 16.dp, bottom = 4.dp),
        colors = ButtonDefaults.textButtonColors(color = back, textColor = front))
    if (next != null) {
        val change = when {
            c.fee == "0" -> tr("本次免费")
            c.balance.isEmpty() -> tr("未填写余额，本次不扣款")
            else -> tr("扣除 {0} {1}，剩余 {2} {3}", c.fee, c.currency, next.balance, c.currency)
        }
        Hint(if (requireNotNull(next.expiry) < next.records.last().date) tr("续期后仍已过期 · {0}", change) else change)
    }
}

@Composable
private fun RenewSheet(show: Boolean, c: Card, expiry: LocalDate, onDismiss: () -> Unit, onSave: (Card) -> Unit) =
    Sheet(show, tr("记录续期"), onDismiss) {
        val ui = LocalUi.current
        val today = Repo.today
        val amount = rememberTextFieldState()
        val debit = amount.text.toString().replace('−', '-').replace('－', '-')
        var note by remember { mutableStateOf("") }
        var date by remember(show, today) { mutableStateOf(today) }
        val to = c.renewalDate(date)
        Group {
            Info(tr("原到期日"), expiry.toString())
            DateRow(tr("操作日期"), date) { date = it }
            Info(tr("新到期日"), if (to < today) tr("{0}（仍已过期）", to) else to.toString())
            Info(tr("当前余额"), c.balanceLabel)
        }
        val validDate = date in c.start..today
        when {
            !validDate -> Hint(tr("操作日期应在 {0} 至今天之间。", c.start))
            to < expiry -> Hint(tr("按 {0} 起算会缩短有效期，原到期日为 {1}。", date, expiry))
            to == expiry -> Hint(tr("新旧到期日相同，本次余额不变。"))
        }
        TextField(
            state = amount, label = tr("续期金额 · {0}", c.currency), modifier = sheetField,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
            lineLimits = TextFieldLineLimits.SingleLine, inputTransformation = InputTransformation.maxLengthReject(14),
            leadingIcon = {
                Box(Modifier.size(44.dp).clickable(role = Role.Button, onClickLabel = tr("切换正负号")) {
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
                value == "0" -> tr("正数扣款，负数充值保号，留空或填 0 不改变余额。")
                value.startsWith('-') -> (if (c.balance.isEmpty()) tr("原余额按 0 计算。") + (if (Language.english) " " else "") else "") +
                    tr("充值保号 {0} {1}，充值后余额 {2} {3}。", value.drop(1), c.currency, remaining, c.currency)
                else -> tr("扣款后余额 {0} {1}。", remaining, c.currency)
            }
        }
        Hint(preview.getOrElse { it.message ?: tr("请检查金额") })
        Field(tr("备注 · 可空"), note, 500, sheetField) { note = it }
        Buttons(tr("取消"), if (to < expiry) tr("确认缩短有效期") else tr("确认续期"), onDismiss, enabled = !Repo.writing && validDate && to != expiry && preview.isSuccess) {
            try { onSave(c.renewed(date, debit, note)) }
            catch (e: IllegalArgumentException) { ui.toast(e.message ?: tr("请检查日期和金额")) }
        }
    }

@Composable
internal fun UsageSheet(show: Boolean, c: Card, onDismiss: () -> Unit, onSave: (Card) -> Unit) {
    if (!show) return
    Sheet(true, tr("更新余额"), onDismiss) {
        val ui = LocalUi.current
        val kinds=listOf(Kind.TOPUP,Kind.SPEND,Kind.ADJUST)
        var kind by remember(c.id) { mutableStateOf(if (c.balance.isBlank()) Kind.ADJUST else Kind.TOPUP) }
        var value by remember { mutableStateOf("") }
        var date by remember { mutableStateOf(Repo.today) }
        var memo by remember { mutableStateOf("") }
        Choice(tr("操作"),kinds.map { it.label },kinds.indexOf(kind)) {
            kind=kinds[it]; value=if(kind==Kind.ADJUST) c.balance else ""
        }
        DateRow(tr("流水日期"),date) { date=it }
        Field(tr("金额 · {0}",c.currency),value,14,sheetField,KeyboardType.Decimal) { value=it }
        Field(tr("备注 · 可空"),memo,400,sheetField) { memo=it }
        val preview=runCatching { c.transact(kind,value,date,memo) }
        Hint(c.balanceLabel+" → "+(preview.getOrNull()?.balanceLabel ?: "—"))
        if(kind==Kind.ADJUST) Hint(tr("保存后以此余额为准，删除之前的流水将不再改变余额。"))
        Buttons(tr("取消"),tr("保存"),onDismiss,!Repo.writing && date<=Repo.today) {
            preview.onSuccess(onSave).onFailure { ui.toast(it.message ?: tr("请检查输入")) }
        }
    }
}
