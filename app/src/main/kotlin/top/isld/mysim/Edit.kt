package top.isld.mysim

import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import top.yukonga.miuix.kmp.basic.ButtonDefaults
import top.yukonga.miuix.kmp.basic.TextButton
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.symbol.Ok
import top.yukonga.miuix.kmp.overlay.OverlayDialog
import top.yukonga.miuix.kmp.preference.ArrowPreference
import top.yukonga.miuix.kmp.preference.SwitchPreference

private val UNITS get() = listOf(tr("天"), tr("个月"), tr("年"))

/** 周期输入：数字 + 单位。 */
@Serializable
data class CycleInput(val count: String, val unit: Int) {
    fun value(name: String): Int {
        val n = count.trim().toIntOrNull() ?: 0
        require(n > 0 && n <= if (unit == 0) 36500 else if (unit == 1) 1200 else 100) { tr("{0}请填正整数", name) }
        return when (unit) { 0 -> n; 1 -> -n; else -> -12 * n }
    }
    companion object {
        fun of(cycle: Int) = when {
            cycle > 0 -> CycleInput("$cycle", 0)
            cycle % 12 == 0 && cycle != 0 -> CycleInput("${-cycle / 12}", 2)
            else -> CycleInput("${maxOf(1, -cycle)}", 1)
        }
    }
}

/** 编辑中的草稿；旋转屏幕或进程被回收后可恢复。 */
@Serializable
private data class Draft(val card: Card, val fee: String, val cycle: CycleInput, val balance: String = card.balance)

private val DraftSaver = Saver<Draft, String>({ JSON.encodeToString(Draft.serializer(), it) }, { JSON.decodeFromString(Draft.serializer(), it) })

private fun draftOf(c: Card) = Draft(c, c.fee, CycleInput.of(c.renew))

private fun Draft.checked(): Card {
    val split = if (card.dial.isBlank()) Dial.split(card.number) else null
    val dial = split?.first ?: Dial.normalize(card.dial)
    val zones = Dial.countries(dial)
    val c = card.copy(
        name = card.name.trim(), carrier = card.carrier.trim(), emoji = card.emoji.trim(), dial = dial,
        number = split?.second ?: card.number.trim(), iso = if (card.iso in zones) card.iso else zones.singleOrNull().orEmpty(),
        iccid = card.iccid.filterNot { it.isWhitespace() }, eid = card.eid.filterNot { it.isWhitespace() },
        host = card.host.trim(), token = card.token.trim(), oid = card.oid.trim(), confirmation = card.confirmation.trim(), note = card.note.trim(),
        currency = card.currency.trim().uppercase(), fee = Card.amount(fee), renew = cycle.value(card.cycleTitle),
        plan = card.plan.trim(), keepMethod = card.keepMethod.trim(),
    )
    require((c.name + c.carrier + c.number + c.iccid + c.host).isNotEmpty()) { tr("运营商、备注、号码、ICCID、SM-DP+ 地址至少填一项") }
    require(!c.number.startsWith("+") && (dial.isEmpty() || zones.isNotEmpty())) { tr("请检查号码及国际区号") }
    require(Images.isEmoji(c.emoji)) { tr("自定义图标只能填写一个 emoji") }
    require(Regex("[A-Z]{3}").matches(c.currency)) { tr("币种请填写三位字母，如 CNY") }
    require(c.validNetworkIds()) { tr("Carrier ID 请填非负整数，MCC 为 3 位，MNC 为 2 或 3 位数字") }
    require(c.start <= Repo.today) { tr("持有日期不能晚于今天") }
    require(c.expiry == null || c.expiry >= c.start) { tr("到期日不能早于持有日期") }
    require(c.records.none { it.date < c.start }) { tr("持有日期不能晚于已有流水") }
    if (c.host.isNotEmpty()) c.activation().code()
    require(c.imei.isEmpty() || validImei(c.imei)) { tr("IMEI 需为 15 位数字") }
    return Devices.book.resolve(c).withEditedBalance(balance, Repo.today)
}

@Composable
fun EditPage(id: String) {
    val ui = LocalUi.current
    val context = LocalContext.current
    val assets = context.assets
    val scope = rememberCoroutineScope()
    val original = remember { Repo.find(id) }
    val newId = rememberSaveable { java.util.UUID.randomUUID().toString() }
    val initial = remember { draftOf(original ?: Card(id = newId, type = PHYSICAL, start = Repo.today)) }
    var draft by rememberSaveable(stateSaver = DraftSaver) { mutableStateOf(initial) }
    val c = Devices.book.resolve(draft.card)
    fun edit(change: Card.() -> Card) { draft = draft.copy(card = draft.card.change()) }
    // 从设备管理返回时，避免旧草稿把刚刚迁移的 IMEI 写回去。
    val stored = Repo.find(id)
    LaunchedEffect(stored?.imei, stored?.deviceKey) {
        if (stored != null && stored.type == ESIM && c.type == ESIM && stored.eid == c.eid &&
            (original?.imei != stored.imei || original?.deviceKey != stored.deviceKey) &&
            draft.card.imei == original?.imei && draft.card.deviceKey == original?.deviceKey) {
            edit { copy(imei = stored.imei, deviceKey = stored.deviceKey) }
        }
    }
    var autoLogo by rememberSaveable { mutableStateOf(false) }
    val logoIndex by rememberLogoIndex(assets)
    LaunchedEffect(c.carrier, c.iso, logoIndex) {
        val presets = logoIndex ?: return@LaunchedEffect
        val carrier = c.carrier.trim()
        fun canMatch() = draft.card.logo.isEmpty() || autoLogo
        if (!canMatch()) return@LaunchedEffect
        if (carrier.isNotEmpty()) delay(450)
        if (!canMatch()) return@LaunchedEffect
        val encoded = withContext(Dispatchers.IO) {
            LogoIndex.bestMatch(presets, carrier, c.iso)?.let { assets.encodedLogo(it) }
        }
        if (canMatch() && draft.card.carrier.trim() == carrier && draft.card.iso == c.iso) {
            autoLogo = encoded != null
            edit { copy(logo = encoded.orEmpty()) }
        }
    }

    var simUpdate by remember { mutableStateOf<Card?>(null) }
    var duplicates by remember { mutableStateOf(emptyList<ProfileMatch>()) }
    var confirmedIccid by remember { mutableStateOf("") }
    var reveal by remember { mutableStateOf(false) }
    var leave by remember { mutableStateOf(false) }
    var twin by remember { mutableStateOf<Card?>(null) }
    var askTwin by remember { mutableStateOf(false) }
    var slots by remember { mutableStateOf(emptyList<SimSlot>()) }
    var readingSim by remember { mutableStateOf(false) }
    var incoming by remember { mutableStateOf<Activation?>(null) }
    var askReplace by remember { mutableStateOf(false) }
    androidx.lifecycle.compose.LifecycleEventEffect(androidx.lifecycle.Lifecycle.Event.ON_STOP) { reveal = false }

    fun fill(a: Activation) {
        edit { copy(host = a.host, token = a.token, oid = a.oid, required = a.required, confirmation = "") }
        ui.toast(tr("已填入激活信息，请核对后保存"))
    }
    fun receive(a: Activation) { if (draft.card.hasActivation) { incoming = a; askReplace = true } else fill(a) }
    LaunchedEffect(ui.scanned) { ui.scanned?.let { ui.scanned = null; receive(it) } }
    LaunchedEffect(ui.pickedLogo) { ui.pickedLogo?.let { autoLogo = false; edit { copy(logo = it) }; ui.pickedLogo = null } }

    // ---- 保存：查重 → 写入 ----
    fun commit(card: Card) {
        if (Repo.writing) return
        val newDevice = validImei(card.imei) && card.imei !in Devices.book.byImei
        Repo.save(card) { ok ->
            if (ok) {
                ui.back()
                if (original == null) ui.open(Route.Detail(card.id))
                ui.toast(if (newDevice) tr("已添加未命名设备，可在设备管理中改名") else tr("已保存"))
            } else ui.toast(tr("保存失败，请检查资料与存储空间"))
        }
    }
    fun attempt(block: () -> Unit) = try { block() } catch (e: IllegalArgumentException) { ui.toast(e.message ?: tr("请检查卡片信息")) }
    fun submit(ignoreTwin: Boolean = false) = attempt {
        val card = draft.checked()
        if (original != null && card.currency != original.currency) {
            require(original.records.none { it.amount != "0" || it.debit != "0" } && original.balance.isEmpty()) {
                tr("已有余额或余额变动记录，不能直接更换币种")
            }
        }
        val same = if (card.iccid.isEmpty()) null else Repo.cards.firstOrNull { it.id != card.id && simKey(it.iccid) == simKey(card.iccid) }
        if (same != null && !ignoreTwin && confirmedIccid != simKey(card.iccid)) { twin = same; askTwin = true } else commit(card)
    }
    fun close() { if (Repo.writing) return; if (draft == initial) ui.back() else leave = true }
    BackHandler { close() }

    // ---- 系统能力 ----
    fun loadSlots() {
        if (readingSim) return
        readingSim = true
        val root = Settings.rootSim
        scope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    if (root) SimReader.readRoot(context).map { row ->
                        SimSlot(row.subId ?: -1, row.slot, row.label, row)
                    } else SimReader.slots(context)
                }
            }
            readingSim = false
            result.onSuccess {
                slots = it
                if (it.isEmpty()) ui.toast(if (root) tr("电话数据库中没有 SIM 记录") else tr("没有读到启用中的 SIM 卡，请手动填写"))
            }.onFailure {
                val failure = it as? RootSimReader.Failure
                if (failure?.denied == true) Settings.rootSim(false)
                ui.toast(failure?.reason ?: if (root) tr("无法读取电话数据库副本，请检查系统兼容性") else tr("系统不允许读取，请检查电话权限"))
            }
        }
    }
    val phone = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        if (it[Manifest.permission.READ_PHONE_STATE] == true) loadSlots() else ui.toast(tr("未授权电话权限，可手动填写"))
    }
    val camera = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { if (it) ui.open(Route.Scan) else ui.toast(tr("未授权相机，可从图片识别")) }
    fun granted(p: String) = context.checkSelfPermission(p) == PackageManager.PERMISSION_GRANTED
    fun <T> load(work: () -> T, done: (T) -> Unit) {
        scope.launch {
            val r = withContext(Dispatchers.IO) { runCatching(work) }
            r.onSuccess(done).onFailure { ui.toast((it as? IllegalArgumentException)?.message ?: tr("读取失败，请换一张图片")) }
        }
    }
    val image = PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
    val logo = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri -> if (uri != null) load({ Images.thumbnail(Images.read(context, uri)) }) { autoLogo = false; edit { copy(logo = it) } } }
    val code = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri -> if (uri != null) load({ Images.activation(Images.read(context, uri)) }, ::receive) }

    ListPage(if (original == null) tr("添加卡片") else tr("编辑卡片"), ::close, actions = {
        BarButton(MiuixIcons.Symbol.Ok, tr("保存")) { submit() }
    }) {
        item("basic") {
            Group(tr("卡片资料")) {
                ArrowPreference(title = tr("读取系统 SIM 卡"), enabled = !readingSim, summary = when {
                    readingSim -> tr("正在读取…")
                    Settings.rootSim -> tr("Root 模式 · 读取 ICCID、EID、IMEI 和手机号")
                    else -> tr("读取系统允许访问的字段，未读到的可手动填写")
                }, onClick = {
                    if (Settings.rootSim || (granted(Manifest.permission.READ_PHONE_STATE) && granted(Manifest.permission.READ_PHONE_NUMBERS))) loadSlots()
                    else phone.launch(arrayOf(Manifest.permission.READ_PHONE_STATE, Manifest.permission.READ_PHONE_NUMBERS))
                })
                ArrowPreference(title = tr("运营商 Logo"), summary = if (c.logo.isEmpty()) tr("自动匹配；未匹配时显示应用图标") else tr("从预设库更换"), startAction = { Logo(c.logo) }, onClick = { ui.open(Route.Logos(c.iso, c.carrier)) })
                ArrowPreference(title = tr("从相册选择 Logo"), onClick = { logo.launch(image) })
                if (c.logo.isNotEmpty()) ArrowPreference(title = tr("移除 Logo"), onClick = { autoLogo = false; edit { copy(logo = "") } })
                DateRow(tr("持有日期"), c.start) { edit { copy(start = it) } }
                Choice(tr("卡片类型"), listOf(ESIM, typeName(PHYSICAL)), if (c.type == ESIM) 0 else 1) { edit { copy(type = if (it == 0) ESIM else PHYSICAL) } }
            }
            Field(tr("运营商"), c.carrier, 80) { value ->
                edit { copy(carrier = value) }
            }
            Field(tr("备注 · 可空"), c.name, 60) { edit { copy(name = it) } }
            Field(tr("国际区号，如 +86"), c.dial, 6, type = KeyboardType.Phone) { v ->
                val zones = Dial.countries(v); edit { copy(dial = v, iso = if (iso in zones) iso else zones.singleOrNull().orEmpty()) }
            }
            val zones = Dial.countries(c.dial)
            if (zones.size > 1) Group {
                val options = listOf("") + zones
                Choice(tr("国家或地区"), options.map { if (it.isEmpty()) tr("未指定") else "${Dial.flag(it)}  ${Dial.country(it)}" }, options.indexOf(c.iso)) { edit { copy(iso = options[it]) } }
            } else if (zones.size == 1) Hint("${Dial.flag(zones[0])} ${Dial.country(zones[0])}")
            Field(tr("手机号，不含区号"), c.number, 32, type = KeyboardType.Phone) { edit { copy(number = it) } }
            Field(tr("自定义 emoji，留空使用国旗"), c.emoji, 64) { edit { copy(emoji = it) } }
            Field("ICCID", c.iccid, 32) { edit { copy(iccid = it) } }
            if (c.type == ESIM) {
                Field("EID", c.eid, 40, type = KeyboardType.Number) { value ->
                    edit {
                        val changed = copy(eid = value.filterNot(Char::isWhitespace))
                        if (changed.eid != eid && Devices.book.bound(this) != null) {
                            Devices.book.resolve(changed.copy(imei = "", deviceKey = ""))
                        } else Devices.book.resolve(changed)
                    }
                }
            }
            if (Devices.book.bound(c) == null && Devices.book.device(c) == null) {
                Field("IMEI", c.imei, 24, type = KeyboardType.Number) { value ->
                    edit { copy(imei = value.filterNot(Char::isWhitespace), deviceKey = "") }
                }
            }
            if (Devices.book.bound(c) == null) Group {
                ImeiImport { value -> edit { copy(imei = value, deviceKey = "") } }
            }
            DevicePicker(c) { device ->
                edit { selectDevice(device) }
            }
            Field("Carrier ID", c.carrierId, 10, type = KeyboardType.Number) { edit { copy(carrierId = it) } }
            Field("MCC", c.mcc, 3, type = KeyboardType.Number) { edit { copy(mcc = it) } }
            Field("MNC", c.mnc, 3, type = KeyboardType.Number) { edit { copy(mnc = it) } }
            Field(tr("套餐信息 · 可空"), c.plan, 500, multiline = true) { edit { copy(plan = it) } }
            Field(tr("详细说明 · 可空"), c.note, 4000, multiline = true) { edit { copy(note = it) } }
        }
        item("term") {
            Group(c.termTitle) {
                SwitchPreference(checked = c.expiry != null, onCheckedChange = { on ->
                    val cycle = runCatching { draft.cycle.value(tr("续期周期")) }.getOrDefault(-1)
                    edit { copy(expiry = if (on) original?.expiry ?: Cycle.step(maxOf(start, Repo.today), cycle) else null) }
                }, title = tr("有到期日"), summary = tr("关闭表示长期有效"))
                if (c.expiry != null) {
                    DateRow(tr("到期日期"), c.expiry) { edit { copy(expiry = it) } }
                    if (CalendarSync.id != null) SwitchPreference(title = tr("同步此卡到系统日历"),
                        checked = c.calendarSync, onCheckedChange = { on -> edit { copy(calendarSync = on) } })
                    Choice(tr("续期逻辑"), RenewalMode.entries.map { it.label }, c.renewalMode.ordinal) { index ->
                        edit { copy(renewalMode = RenewalMode.entries[index]) }
                    }
                }
            }
            if (c.expiry != null) {
                Field(tr("续期方式，如发短信、充值"), c.keepMethod, 120) { edit { copy(keepMethod = it) } }
            }
            CycleField(c.cycleTitle, draft.cycle) { draft = draft.copy(cycle = it) }
            Field(tr("币种代码，如 CNY"), c.currency, 3) { edit { copy(currency = it) } }
            Field(tr("当前余额 · 可空"), draft.balance, 14, type = KeyboardType.Decimal) { draft = draft.copy(balance = it) }
            if (draft.balance != c.balance && c.records.any { it.debitApplied }) {
                Hint(tr("更改余额后，删除之前的流水将不再回退余额。"))
            }
            Field(tr("每期费用"), draft.fee, 14, type = KeyboardType.Decimal) { draft = draft.copy(fee = it) }
        }
        if (c.type == ESIM) item("esim") {
            Group(tr("eSIM 激活信息 · 选填")) {
                ArrowPreference(title = tr("扫描二维码"), onClick = { if (granted(Manifest.permission.CAMERA)) ui.open(Route.Scan) else camera.launch(Manifest.permission.CAMERA) })
                ArrowPreference(title = tr("从图片识别"), onClick = { code.launch(image) })
                SwitchPreference(checked = reveal, onCheckedChange = { reveal = it }, title = tr("显示激活码和确认码"))
                SwitchPreference(checked = c.required, onCheckedChange = { edit { copy(required = it) } }, title = tr("激活需要确认码"))
            }
            Field(tr("SM-DP+ 地址"), c.host, 253, type = KeyboardType.Uri) { edit { copy(host = it) } }
            Field(tr("激活码 · Matching ID"), c.token, 255, type = KeyboardType.Password, hidden = !reveal) { edit { copy(token = it) } }
            Field(tr("SM-DP+ OID · 可空"), c.oid, 128) { edit { copy(oid = it) } }
            Field(tr("确认码，不写入二维码"), c.confirmation, 64, type = KeyboardType.Password, hidden = !reveal) { edit { copy(confirmation = it) } }
            Hint(tr("只管理资料，不会安装或激活 eSIM。"))
        } else if (c.hasActivation || c.eid.isNotEmpty()) item("kept") { Hint(tr("已填写的 EID 和激活信息会保留，改回 eSIM 后仍能查看。")) }
        item("save") { TextButton(tr("保存"), { submit() }, Modifier.fillMaxWidth().padding(horizontal = 12.dp), colors = ButtonDefaults.textButtonColorsPrimary()) }
    }

    simUpdate?.let { next ->
        val updates = listOf(
            Triple(tr("类型"), typeName(c.type), typeName(next.type)), Triple(tr("运营商"), c.carrier, next.carrier),
            Triple(tr("号码"), c.dial + c.number, next.dial + next.number),
            Triple("ICCID", c.iccid, next.iccid), Triple("EID", c.eid, next.eid),
            Triple("IMEI", c.imei, next.imei),
            Triple("Carrier ID", c.carrierId, next.carrierId), Triple("MCC", c.mcc, next.mcc), Triple("MNC", c.mnc, next.mnc),
            Triple(tr("地区"), c.iso, next.iso)
        ).filter { it.second != it.third }.joinToString("\n") { (label, from, to) ->
            "$label  ${from.ifBlank { tr("空") }} → ${to.ifBlank { tr("空") }}"
        }
        val repeated = duplicates
        val conflicts = repeated.joinToString("\n") { match ->
            val fields = listOfNotNull(tr("号码").takeIf { match.samePhone }, "ICCID".takeIf { match.sameIccid })
            match.card.listTitle() + (if (match.card.archived != null) " · " + tr("已归档") else "") +
                " · " + fields.joinToString(" / ")
        }
        val warning = if (repeated.isEmpty()) "" else tr("以下资料存在相同字段，继续填入吗？") + "\n" + conflicts + "\n\n"
        fun dismissRead() { simUpdate = null; duplicates = emptyList() }
        OverlayDialog(show = true, title = if (repeated.isEmpty()) tr("确认更新 SIM 资料？") else tr("发现重复资料"),
            onDismissRequest = ::dismissRead) {
            Column {
                Column(Modifier.heightIn(max = 340.dp).verticalScroll(rememberScrollState())) {
                    if (warning.isNotEmpty()) Text(warning, style = MiuixTheme.textStyles.body1, color = MiuixTheme.colorScheme.error)
                    val summary = if (Devices.book.bound(next) != null)
                        tr("{0}\n此 EID 已绑定设备，将使用设备库中的 IMEI。", updates)
                    else if (c.imei.isNotEmpty() && next.imei.isEmpty())
                        tr("{0}\n未读到 IMEI，填入后将清空此卡的 IMEI。其他未读到的字段保留原值。", updates)
                    else tr("{0}\n未读到的字段保留原值，请核对是否为同一张卡。", updates)
                    Text(summary,
                        style = MiuixTheme.textStyles.body1, color = MiuixTheme.colorScheme.onSurface)
                }
                Buttons(tr("取消"), if (repeated.isEmpty()) tr("填入") else tr("继续填入"), ::dismissRead) {
                    confirmedIccid = if (repeated.any { it.sameIccid }) simKey(next.iccid) else ""
                    edit { next }
                    dismissRead()
                }
            }
        }
    }
    Confirm(leave, tr("放弃编辑？"), tr("本次修改不会保存。"), tr("放弃"), { leave = false }, ui::back)
    Confirm(askTwin, tr("ICCID 已存在"), tr("“{0}”使用了相同的 ICCID，可能是同一张卡。", twin?.title), tr("仍然保存"), { askTwin = false }) { submit(true) }
    Confirm(askReplace, tr("替换激活信息？"), tr("原来的激活信息和确认码会被替换。"), tr("替换"), { askReplace = false }) { incoming?.let(::fill) }
    OverlayDialog(show = slots.isNotEmpty(), title = tr("选择要读取的卡"),
        summary = if (slots.any { it.details?.enabled == false }) tr("未启用项可能包含历史记录，请核对 ICCID 后再填入。") else tr("会更新能读到的资料，不会自动保存。"),
        onDismissRequest = { slots = emptyList() }) {
        Column {
            Column(Modifier.heightIn(max = 360.dp).verticalScroll(rememberScrollState())) {
                slots.forEach { slot ->
                    ArrowPreference(title = slot.label, summary = slot.details?.summary, onClick = {
                        slots = emptyList()
                        val row = slot.details ?: runCatching { SimReader.read(context, slot, draft.card) }.getOrNull()
                        if (row == null) ui.toast(tr("卡槽有变化或系统不允许读取，请重试"))
                        else {
                            val read = row.applyTo(c).first
                            val next = Devices.book.resolve(read)
                            if (row.imei.isNotEmpty() && row.imei != next.imei) {
                                ui.toast(tr("读到的 IMEI 与 EID 绑定不一致，请先迁移 EID"))
                            }
                            val matches = row.matches(Repo.cards, draft.card)
                            if (next == c && matches.isEmpty()) ui.toast(tr("没有可更新的资料"))
                            else { duplicates = matches; simUpdate = next }
                        }
                    })
                }
            }
            TextButton(tr("取消"), { slots = emptyList() }, Modifier.fillMaxWidth().padding(top = 12.dp))
        }
    }
}

@Composable
private fun CycleField(title: String, value: CycleInput, onChange: (CycleInput) -> Unit) {
    Field(tr("{0} · 数量", title), value.count, 5, type = KeyboardType.Number) { onChange(value.copy(count = it)) }
    Group { Choice(tr("{0} · 单位", title), UNITS, value.unit) { onChange(value.copy(unit = it)) } }
}
