package top.isld.mysim

import android.Manifest
import android.content.Intent
import android.net.Uri
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import top.yukonga.miuix.kmp.basic.Card as MiuixCard
import top.yukonga.miuix.kmp.utils.PressFeedbackType
import top.yukonga.miuix.kmp.basic.BasicComponent
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.overlay.OverlayDialog
import top.yukonga.miuix.kmp.preference.ArrowPreference
import top.yukonga.miuix.kmp.preference.SwitchPreference
import top.yukonga.miuix.kmp.theme.MiuixTheme

@Composable
fun SettingsPage(padding: PaddingValues) {
    val ui = LocalUi.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var checkingRoot by remember { mutableStateOf(false) }
    var clearDemo by remember { mutableStateOf(false) }
    var notified by remember { mutableStateOf(Reminder.enabled(context)) }
    LifecycleResumeEffect(Unit) { notified = Reminder.enabled(context); onPauseOrDispose { } }
    fun openSystem() {
        val appEnabled = context.getSystemService(android.app.NotificationManager::class.java).areNotificationsEnabled()
        val action = if (appEnabled) android.provider.Settings.ACTION_CHANNEL_NOTIFICATION_SETTINGS else android.provider.Settings.ACTION_APP_NOTIFICATION_SETTINGS
        context.startActivity(Intent(action).putExtra(android.provider.Settings.EXTRA_APP_PACKAGE, context.packageName)
            .putExtra(android.provider.Settings.EXTRA_CHANNEL_ID, "due"))
    }
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { notified = Reminder.enabled(context); if (it) Repo.refresh() else openSystem() }
    Confirm(clearDemo, tr("移除预览示例？"), tr("仅删除内置示例及其修改，手动添加和外部导入的其他卡片不受影响。"), tr("移除"), { clearDemo = false }) {
        Repo.removeDemo { ui.toast(if (it) tr("示例已移除") else tr("移除失败")) }
    }
    ListPage(tr("设置"), outer = padding, gap = 0.dp) {
        item {
            Group(tr("外观")) {
                Choice(tr("语言"), listOf(tr("跟随系统"), "简体中文", "繁體中文", "English"), Language.option, onSelect = Settings::language)
                ArrowPreference(title = tr("主题设置"), summary = Settings.theme.summary, onClick = { ui.open(Route.Theme) })
            }
            Group(tr("功能")) {
                ArrowPreference(title = tr("功能开关"), onClick = { ui.open(Route.Panel("features")) })
                ArrowPreference(title = tr("长按快捷操作"), onClick = { ui.open(Route.Panel("shortcuts")) })
            }
            Group(tr("提醒")) {
                ArrowPreference(title = tr("通知权限"), summary = if (notified) tr("已开启") else tr("未开启，点按授权"), onClick = {
                    if (!notified && Build.VERSION.SDK_INT >= 33 && context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != android.content.pm.PackageManager.PERMISSION_GRANTED) ask.launch(Manifest.permission.POST_NOTIFICATIONS) else openSystem()
                })
                Choice(tr("到期提醒"), Milestone.labels, Milestone.leads.indexOf(Settings.lead),
                    summary = when {
                        Settings.lead >= 0 && Options.value.milestones.isNotEmpty() ->
                            tr("已使用自定义提醒节点，含到期当天")
                        Settings.lead > 1 -> tr("所有卡片在到期前 1 天和当天也会提醒")
                        Settings.lead == 1 -> tr("所有卡片在到期当天也会提醒")
                        else -> tr("适用于所有设有到期日的卡片")
                    }) { Settings.lead(Milestone.leads[it]) }
                Choice(tr("提醒时间"), (0..23).map { "%02d:00".format(it) }, Settings.hour,
                    enabled = Settings.lead >= 0) { Settings.hour(it) }
                ArrowPreference(title = tr("提醒节点与运行状态"), onClick = { ui.open(Route.Panel("notifications")) })
                CalendarSetting()
                if (notified) ArrowPreference(title = tr("发送测试通知"), onClick = { Reminder.test(context) })
            }
            Hint(tr("系统省电可能造成延迟，重要的卡请另外留一份提醒。"))
            Group(tr("隐私")) {
                ArrowPreference(title = tr("应用锁与验证"), onClick = { ui.open(Route.Panel("security")) })
                SwitchPreference(
                    title = tr("使用 Root 模式读卡"), checked = Settings.rootSim, enabled = !checkingRoot,
                    summary = if (checkingRoot) tr("正在检查 su 授权…") else tr("读取系统 SIM 卡时临时复制电话数据库，读取后删除副本"),
                    onCheckedChange = { enable ->
                        if (!enable) Settings.rootSim(false)
                        else if (!checkingRoot) {
                            checkingRoot = true
                            scope.launch {
                                val granted = withContext(Dispatchers.IO) { RootSimReader.hasRoot() }
                                checkingRoot = false
                                Settings.rootSim(granted)
                                if (!granted) ui.toast(tr("未取得 Root 权限，读卡模式保持关闭"))
                            }
                        }
                    },
                )
                SwitchPreference(checked = Settings.secure, onCheckedChange = { Settings.secure(it) }, title = tr("始终禁止截屏"), summary = tr("开启后所有页面禁止截屏。扫码页面始终禁止截屏"))
            }
            Group(tr("数据")) {
                if (Repo.library.recycle) ArrowPreference(title = tr("回收站"), summary = tr("保留 {0} 天 · {1} 张", Repo.library.days, Repo.library.trash.size), onClick = { ui.open(Route.Panel("trash")) })
                if (Repo.book.managed) ArrowPreference(title = tr("设备管理"), summary = tr("{0} 台设备 · {1} 个载体", Devices.book.handsets.size, Devices.book.carriers.size), onClick = { ui.open(Route.Devices) })
                ArrowPreference(title = tr("备份与恢复"), summary = if (Settings.backup.isEmpty()) tr("尚未备份") else if (Settings.dirty) tr("上次备份后有更改") else Settings.backup,
                    onClick = { ui.open(Route.Backup) })
                ArrowPreference(title = tr("已归档"), summary = tr("{0} 张卡", Repo.cards.count { it.archived != null }), onClick = { ui.open(Route.Archive) })
                if (Repo.cards.any { it.isDemo }) ArrowPreference(title = tr("移除预览示例"), onClick = { clearDemo = true })
            }
            Group {
                ValuePreference(tr("关于"), "mySIM " + BuildConfig.VERSION_NAME) { ui.open(Route.About) }
            }
        }
    }
}

internal class ExportRequest(val encrypt: Boolean, val pass: String?, val secrets: Boolean, val data: Transfer)

@Composable
fun BackupPage() {
    val ui = LocalUi.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var encrypt by rememberSaveable { mutableStateOf(true) }
    var secrets by rememberSaveable { mutableStateOf(true) }
    var busy by remember { mutableStateOf(false) }
    // 请求只驻留在内存。页面重建后没有请求时必须重新确认，不能降级为明文。
    var full by remember { mutableStateOf(false) }
    var askNew by remember { mutableStateOf(false) }
    var askPlain by remember { mutableStateOf(false) }
    var locked by remember { mutableStateOf<String?>(null) }
    var askOld by remember { mutableStateOf(false) }
    var plan by remember { mutableStateOf<Transfer?>(null) }
    var mode by rememberSaveable { mutableIntStateOf(0) }
    val modes = listOf(tr("仅新增"), tr("按 ID 合并"), tr("完整恢复"))
    val host = androidx.activity.compose.LocalActivity.current as MainActivity
    fun guardExport(includeActivation: Boolean, action: () -> Unit) {
        val required = listOfNotNull("numbers", "activation".takeIf { includeActivation }).filterNot(Protection::allowed)
        if (required.isEmpty()) action() else host.verification.ask {
            Protection.passed = Protection.passed + required
            action()
        }
    }
    Secure(true)
    var askImport by remember { mutableStateOf(false) }

    fun <T> work(block: () -> T, done: (T) -> Unit) {
        if (busy) return
        busy = true
        scope.launch {
            val r = withContext(Dispatchers.IO) { runCatching(block) }
            busy = false
            r.onSuccess(done).onFailure { ui.toast((it as? IllegalArgumentException)?.message ?: tr("操作失败，请检查文件和存储空间")) }
        }
    }
    fun parse(text: String, pass: String?) = work({ try { Backup.unpack(text, pass) } catch (_: PasswordRequired) { null } }) { cards ->
        if (cards == null) { locked = text; askOld = true }
        else {
            locked = null
            plan = cards
            if (cards.portable != null && Repo.cards.isEmpty() && Repo.library.trash.isEmpty() &&
                Repo.book.handsets.isEmpty() && Repo.book.carriers.isEmpty()) mode = 2
            askImport = true
        }
    }
    val create = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri: Uri? ->
        val request = ui.pendingExport
        ui.pendingExport = null
        if (uri != null && request == null) ui.toast(tr("页面已重建，未写入数据，请重新导出"))
        if (uri != null && request != null) work({
            check(!request.encrypt || !request.pass.isNullOrEmpty())
            val text = Backup.pack(request.data, request.pass)
            context.contentResolver.openOutputStream(uri, "wt")!!.use { it.write(text.toByteArray()) }
            val actual = Images.read(context, uri).decodeToString()
            val expected = if (request.secrets) request.data else request.data.copy(cards=request.data.cards.map {
                it.copy(host="",token="",oid="",required=false,confirmation="")
            })
            check(actual == text && Backup.unpack(actual, request.pass) == expected)
        }) {
            val whenSaved = java.time.LocalDateTime.now().withNano(0).withSecond(0).toString().replace('T', ' ')
            val format = if (request.encrypt) tr("加密") else tr("明文")
            val secretNote = if (request.secrets && request.data.cards.any { it.hasActivation }) tr("含激活信息") else tr("不含激活信息")
            val changed = request.data.cards != Repo.cards || request.data.devices != Repo.book ||
                request.data.portable?.let { it.library != Repo.library.fresh(Repo.today) } == true
            Settings.backedUp("$whenSaved · $format · $secretNote", changed || Repo.damagedCount > 0)
            ui.toast(tr("已校验 {0} 张卡片", request.data.cards.size) + if (Repo.damagedCount > 0) tr("，另有 {0} 条无法导出", Repo.damagedCount) else "")
        }
    }
    val open = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) work({ Images.read(context, uri).decodeToString() }) { parse(it, null) }
    }
    fun export(pass: String?) {
        if (full) {
            if (pass.isNullOrBlank() || !Repo.canSync || Repo.writing) return
            val snapshot = currentTransfer(true)
            val library = Repo.library.fresh(Repo.today)
            work({ fullTransfer(snapshot, library) }) { data ->
                ui.pendingExport = ExportRequest(true, pass, true, data)
                create.launch("mySIM-full-${Repo.today}.json")
            }
        } else guardExport(secrets) {
            ui.pendingExport = ExportRequest(encrypt, pass, secrets, currentTransfer(secrets).copy(prefs = null))
            create.launch(tr("mySIM-{0}{1}.json", Repo.today, if (pass == null) "" else tr("-加密")))
        }
    }

    ListPage(tr("备份与恢复"), ui::back) {
        item {
            if (Settings.backup.isNotEmpty()) Hint(tr("上次校验  {0}", Settings.backup) + if (Settings.dirty) tr("\n此后数据有变动或备份不完整") else "")
            if (Repo.damagedCount > 0) Hint(tr("有 {0} 条记录无法读取，本次仅导出可读卡片。", Repo.damagedCount))
            Group(tr("导出")) {
                SwitchPreference(checked = encrypt, onCheckedChange = { encrypt = it }, title = tr("用密码加密"), summary = tr("忘记密码将无法恢复"))
                SwitchPreference(checked = secrets, onCheckedChange = { secrets = it }, title = tr("包含 eSIM 激活信息"), summary = tr("激活码、确认码等"))
                ArrowPreference(title = tr("导出全部卡片"), summary = if (busy) tr("处理中…") else tr("{0} 张", Repo.cards.size), enabled = !busy && Repo.ready && !Repo.writing && (Repo.canSync || Repo.damagedCount > 0), onClick = { full = false; guardExport(secrets) { if (encrypt) askNew = true else askPlain = true } })
            }
            Hint(tr("卡片导出包含流水和设备库，不包含设置、回收站和保密资料。"))
            Group(tr("换机备份")) {
                ArrowPreference(title = tr("导出所有卡片及设置"),
                    summary = tr("强制加密，包含激活信息、回收站、PIN / PUK、自动备份密码和应用设置。"),
                    enabled = !busy && Repo.canSync && !Repo.writing, onClick = {
                        val begin = { full = true; askNew = true }
                        if (Protection.rules.isNotEmpty() || Settings.prefs.contains("auto-secret") ||
                            Settings.prefs.all.keys.any { it.startsWith("codes.") }) host.verification.ask(begin)
                        else begin()
                    })
            }
            Hint(tr("换机时请选择完整恢复。系统权限、日历和备份目录需重新授权，小组件可在新机套用原样式。"))
            androidx.compose.runtime.key(Repo.revision) { RequireBackupAccess { AutoBackupSettings() } }
            Group(tr("导入")) {
                Choice(tr("恢复方式"), modes, mode) { mode = it }
                ArrowPreference(title = tr("导入备份"), summary = when (mode) {
                    1 -> tr("同 ID 更新，跳过不同 ID 的重复 ICCID，保留现有设备绑定")
                    2 -> tr("替换卡包与设备，恢复备份中的偏好设置")
                    else -> tr("支持旧版备份。只新增，跳过重复 ID 和 ICCID")
                }, enabled = !busy && Repo.canSync && !Repo.writing, onClick = { open.launch(arrayOf("application/json", "text/plain", "application/octet-stream")) })
            }
        }
    }
    PasswordDialog(askNew, tr("设置备份密码"), true, { askNew = false }) { export(it) }
    PasswordDialog(askOld, tr("输入备份密码"), false, { askOld = false }) { pass -> locked?.let { parse(it, pass) } }
    Confirm(askPlain, tr("导出明文备份？"), tr("任何拿到文件的人都能看到号码、卡片标识") + (if (secrets) tr("和激活信息。") else "。"), tr("继续"), { askPlain = false }) { export(null) }
    if (askImport) plan?.let { incoming ->
        val result = remember(incoming, mode, Repo.revision) { runCatching { incoming.compare(Repo.snapshot(), mode) }.getOrNull() }
        if (result == null) {
            LaunchedEffect(incoming) { askImport = false; ui.toast(tr("备份中的设备关系无效")) }
        } else {
            val info = listOfNotNull(
                tr("新增 {0} · 更新 {1} · 跳过 {2} · 移除 {3}", result.added, result.updated, result.skipped, result.removed),
                if (mode == 2 && !result.state.library.recycle) tr("备份已关闭回收站，本机未保留的卡片及流水会被永久删除。") else null,
                if (incoming.portable != null && mode != 2) tr("仅完整恢复会导入设置、回收站和保密资料。") else null,
                if (incoming.portable != null && mode == 2) tr("将替换本机设置、回收站和同 ID 保密资料。恢复后需重新选择备份目录和系统日历。") else null,
                if (incoming.portable?.requestRoot == true && mode == 2) tr("原设备使用 Root 读卡，请在新机重新授权。") else null,
                if (mode == 2 && !incoming.portable?.calendar.isNullOrBlank()) tr("原日历为 {0}", incoming.portable?.calendar) else null,
                tr("恢复后共 {0} 台设备、{1} 个卡槽、{2} 个载体", result.state.devices.handsets.size, result.state.devices.slots.size, result.state.devices.carriers.size),
                if (mode == 2) tr("同 ID 的本地资料和流水会被覆盖。请先另存当前备份。") else null,
                if (mode == 2 && !incoming.secrets) tr("此文件可能不含激活信息，完整恢复会清除未包含的字段。") else null,
                if (mode==1 && result.updated>0) tr("同 ID 的本地资料和流水会被覆盖。请先另存当前备份。") else null
            ).joinToString("\n")
            Sheet(true,modes[mode],{askImport=false}) {
                if (incoming.portable != null) Choice(tr("恢复方式"), modes, mode, enabled = !Repo.writing) { mode = it }
                Hint(info)
                val old = Repo.cards.associateBy(Card::id)
                val included=result.affected.map { it.id }.toSet()
                val final=result.state.cards.associateBy(Card::id)
                val rows=incoming.cards.map { c ->
                    val action=when { c.id !in included -> tr("跳过"); c.id in old -> tr("更新"); else -> tr("新增") }
                    val count=final[c.id]?.records?.size ?: 0
                    val change=if (c.id in included) " · "+tr("流水 {0} → {1} 条",old[c.id]?.records?.size ?: 0,count) else ""
                    "$action · ${c.listTitle()}$change"
                } + old.values.filterNot { it.id in final }.map { result.state.library.deleteAction+" · "+it.listTitle() }
                Hint(rows.joinToString("\n"))
                val links = old.values.mapNotNull { c ->
                    val incomingCard=final[c.id] ?: return@mapNotNull null
                    val before=Repo.book.name(c)
                    val after=result.state.devices.name(incomingCard)
                    if(before==after && c.imei==incomingCard.imei && c.eid==incomingCard.eid) null
                    else c.listTitle()+" · "+before.ifBlank { tr("未绑定") }+" → "+after.ifBlank { tr("未绑定") }
                }
                if(links.isNotEmpty()) { Hint(tr("设备绑定变更")); Hint(links.joinToString("\n")) }
                Buttons(tr("取消"),tr("确认导入"),{askImport=false},!Repo.writing) {
                    val portable = incoming.portable.takeIf { mode == 2 }
                    val revision = Repo.revision
                    fun restore() {
                        if (revision != Repo.revision) { ui.toast(tr("资料已变化，请重新核对")); return }
                        Repo.replace(result.state,result.prefs,portable) { ok ->
                            if (ok) {
                                askImport=false
                                plan=null
                            }
                            ui.toast(if (ok) tr("已恢复卡包") else tr("写入失败，请检查存储空间"))
                        }
                    }
                    if (portable != null && (portable.locks.isNotEmpty() || portable.privateFields.isNotEmpty() || portable.autoPassword != null ||
                            Protection.rules.isNotEmpty() || Settings.prefs.all.keys.any { it.startsWith("codes.") }))
                        host.verification.ask(::restore)
                    else restore()
                }
            }
        }
    }
}

@Composable
internal fun PasswordDialog(show: Boolean, title: String, create: Boolean, onDismiss: () -> Unit, auto: Boolean = false, onOk: (String) -> Unit) =
    OverlayDialog(show = show, title = title, summary = if (auto) tr("至少 8 位，本机加密保存，请自行记住密码。") else if (create) tr("至少 8 位。密码不会保存，忘记后无法找回。") else null, onDismissRequest = onDismiss) {
        var a by remember { mutableStateOf("") }
        var b by remember { mutableStateOf("") }
        val line = Modifier.fillMaxWidth().padding(bottom = 12.dp)
        Column(Modifier.imePadding()) {
            Field(tr("密码"), a, 128, line, KeyboardType.Password, hidden = true) { a = it }
            if (create) Field(tr("再输入一次"), b, 128, line, KeyboardType.Password, hidden = true) { b = it }
            Buttons(tr("取消"), tr("确定"), onDismiss, enabled = if (create) a.length >= 8 && a == b else a.isNotEmpty()) { onDismiss(); onOk(a) }
        }
    }

@Composable
fun CostPage() {
    val ui = LocalUi.current
    val today = Repo.today
    val rows = remember(Repo.cards, today) {
        Repo.cards.filter { it.archived == null && !it.expired(today) && it.start <= today }
            .sortedWith(Card.displayOrder).map { it to it.rate(RateUnit.MONTH) }
    }
    val totals = remember(rows) {
        rows.groupBy { it.first.currency }.toSortedMap().mapValues { (_, group) ->
            Card.money(group.sumOf { it.second })
        }
    }
    ListPage(tr("持有成本"), ui::back, gap = 0.dp) {
        item {
            Group(tr("合计")) {
                if (rows.isEmpty()) BasicComponent(title = tr("暂无有效卡片"))
                totals.forEach { (currency, monthly) ->
                    BasicComponent(title = currency, endActions = {
                        Text(tr("{0} / 月", monthly), style = MiuixTheme.textStyles.title4)
                    })
                }
            }
        }
        items(rows, key = { it.first.id }) { (card, monthly) ->
            MiuixCard(Modifier.fillMaxWidth().padding(horizontal = 12.dp).padding(bottom = 12.dp),
                pressFeedbackType = PressFeedbackType.Sink, showIndication = true,
                onClick = { ui.open(Route.Detail(card.id)) }) {
                Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp)) {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Text(remember(card.carrier, card.name) { card.listTitle() }, Modifier.weight(1f).padding(end = 8.dp), style = MiuixTheme.textStyles.body1,
                            maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text("${card.currency} ${card.fee} / ${Cycle.duration(card.renew)}",
                            style = MiuixTheme.textStyles.body2, color = MiuixTheme.colorScheme.onSurfaceVariantActions)
                    }
                    val averages = remember(card.fee, card.renew, Language.option) {
                        RateUnit.entries.joinToString(" · ") { unit ->
                            val rate = if (unit == RateUnit.MONTH) monthly else card.rate(unit)
                            "${unit.label} ${Card.money(rate)}"
                        }
                    }
                    Text(averages, Modifier.padding(top = 4.dp), style = MiuixTheme.textStyles.footnote1,
                        color = MiuixTheme.colorScheme.onSurfaceVariantSummary)
                }
            }
        }
    }
}
