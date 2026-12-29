package top.isld.mysim

import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.ui.Alignment
import top.yukonga.miuix.kmp.basic.Card as MiuixCard
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.sp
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
private data class Draft(val card: Card, val fee: String, val cycle: CycleInput, val balance: String = card.balance,
    val patch: DevicePatch? = null)

private val DraftSaver = Saver<Draft, String>({ JSON.encodeToString(Draft.serializer(), it) }, { JSON.decodeFromString(Draft.serializer(), it) })

private fun draftOf(c: Card) = Draft(c, c.fee, CycleInput.of(c.renew))

private fun Draft.checked(book: DeviceBook): Card {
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
    require(c.planExpiry == null || c.planExpiry >= c.start) { tr("套餐到期日不能早于持有日期") }
    require(c.records.none { it.date < c.start }) { tr("持有日期不能晚于已有流水") }
    if (c.host.isNotEmpty()) c.activation().code()
    require(c.imei.isEmpty() || validImei(c.imei)) { tr("IMEI 需为 15 位数字") }
    val resolved = book.resolve(c)
    val changed = resolved.withEditedBalance(balance, Repo.today)
    return if (Repo.find(c.id) != null && changed.balance != resolved.balance)
        resolved.transact(Kind.ADJUST,balance,Repo.today,"") else changed
}

@Composable
fun EditPage(id: String) {
    val ui = LocalUi.current
    val context = LocalContext.current
    val assets = context.assets
    val scope = rememberCoroutineScope()
    val original = remember { Repo.find(id) }
    if (id.isNotEmpty() && (original == null || original.archived != null)) {
        LaunchedEffect(id) { ui.back() }
        return
    }
    val newId = rememberSaveable { java.util.UUID.randomUUID().toString() }
    val initial = remember { draftOf(original ?: Card(id = newId, type = PHYSICAL, start = Repo.today)) }
    var draft by rememberSaveable(stateSaver = DraftSaver) { mutableStateOf(initial) }
    LaunchedEffect(ui.toolActivation) {
        if (id.isBlank()) ui.toolActivation?.let { a ->
            draft=draft.copy(card=draft.card.copy(type=ESIM,host=a.host,token=a.token,oid=a.oid,required=a.required))
            ui.toolActivation=null
        }
    }
    val saved = Devices.book
    val book = remember(saved, draft.patch) { draft.patch?.apply(saved) ?: saved }
    val c = book.resolve(draft.card)
    fun edit(change: Card.() -> Card) { draft = draft.copy(card = draft.card.change()) }
    var advanced by rememberSaveable { mutableStateOf(false) }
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
            Repo.library.operators.singleOrNull { op -> op.logo.isNotBlank() &&
                (op.region.isBlank() || c.iso.isBlank() || op.region==c.iso) &&
                (op.name.equals(carrier,true) || op.alias.tokens().any { it.equals(carrier,true) })
            }?.logo ?: LogoIndex.bestMatch(presets, carrier, c.iso)?.let { assets.encodedLogo(it) }
        }
        if (canMatch() && draft.card.carrier.trim() == carrier && draft.card.iso == c.iso) {
            autoLogo = encoded != null
            edit { copy(logo = encoded.orEmpty()) }
        }
    }

    var simUpdate by remember { mutableStateOf<ReadPlan?>(null) }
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
        val update = draft.patch
        val devices = if (update == null) Devices.book else update.apply(Devices.book)
        if (devices == null) { ui.toast(tr("设备记录已变化，请重新读卡或选择设备")); return }
        val newDevice = update != null && (update.slots.size > update.oldSlots.size || update.carriers.size > update.oldCarriers.size)
        Repo.saveWithDevices(card, devices) { ok ->
            if (ok) {
                ui.back()
                if (original == null) ui.open(Route.Detail(card.id))
                ui.toast(if (newDevice) tr("已添加未命名设备，可在设备管理中改名") else tr("已保存"))
            } else ui.toast(tr("保存失败，请检查资料与存储空间"))
        }
    }
    fun attempt(block: () -> Unit) = try { block() } catch (e: IllegalArgumentException) { ui.toast(e.message ?: tr("请检查卡片信息")) }
    fun submit(ignoreTwin: Boolean = false) = attempt {
        val card = draft.copy(card = c).checked(book)
        if (original != null && card.currency != original.currency) {
            require(original.records.none { it.amount != "0" || it.debit != "0" } && original.balance.isEmpty()) {
                tr("已有余额或余额变动记录，不能直接更换币种")
            }
        }
        val key = simKey(card.iccid)
        val same = if (key.isEmpty()) null else Repo.cards.firstOrNull { it.id != card.id && simKey(it.iccid) == key }
        if (same != null && !ignoreTwin && confirmedIccid != key) { twin = same; askTwin = true } else commit(card)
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
    val code = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri -> if (uri != null) load({ Images.activation(Images.read(context, uri)) }, ::receive) }

    ListPage(if (original == null) tr("添加卡片") else tr("编辑卡片"), ::close, actions = {
        BarButton(MiuixIcons.Symbol.Ok, tr("保存")) { submit() }
    }) {
        item("read") {
            Group {
                ArrowPreference(title = tr("读取系统 SIM 卡"), enabled = !readingSim, summary = when {
                    readingSim -> tr("正在读取…")
                    Settings.rootSim -> tr("Root 模式 · 读取 ICCID、EID、IMEI 和手机号")
                    else -> tr("读取系统允许访问的字段，未读到的可手动填写")
                }, onClick = {
                    if (Settings.rootSim || (granted(Manifest.permission.READ_PHONE_STATE) && granted(Manifest.permission.READ_PHONE_NUMBERS))) loadSlots()
                    else phone.launch(arrayOf(Manifest.permission.READ_PHONE_STATE, Manifest.permission.READ_PHONE_NUMBERS))
                })
            }
        }
        item("basic") {
            Group(tr("卡片资料")) {
                val presets = Repo.library.operators
                if (presets.isNotEmpty()) Choice(tr("应用运营商预设"),listOf(tr("未选择"))+presets.map { listOf(it.name,it.region,it.network).filter(String::isNotBlank).joinToString(" · ") },0) { at ->
                    presets.getOrNull(at-1)?.let { op -> edit { op.applyTo(this) }; autoLogo=false }
                }
                ArrowPreference(title = tr("运营商 Logo"), summary = if (c.logo.isEmpty()) tr("自动匹配；未匹配时显示应用图标") else tr("从预设库更换"), startAction = { Logo(c.logo) }, onClick = { ui.open(Route.Logos(c.iso, c.carrier)) })
                if (c.logo.isNotEmpty()) ArrowPreference(title = tr("移除 Logo"), onClick = { autoLogo = false; edit { copy(logo = "") } })
                DateRow(tr("持有日期"), c.start) { edit { copy(start = it) } }
                Choice(tr("卡片类型"), listOf(ESIM, typeName(PHYSICAL)), if (c.type == ESIM) 0 else 1) { index ->
                    val type = if (index == 0) ESIM else PHYSICAL
                    if (type != c.type) draft = draft.copy(card = c.selectSlot(null).copy(type = type,
                        eid = if (draft.patch == null) c.eid else original?.eid.orEmpty(),
                        esimKey = if (draft.patch == null) c.esimKey else original?.esimKey.orEmpty()), patch = null)
                }
            }
            Field(tr("运营商"), c.carrier, 80) { value ->
                edit { copy(carrier = value) }
            }
            Field(tr("备注 · 可空"), c.name, 60) { edit { copy(name = it) } }
            PhoneFields(c) { dial, iso, number -> edit { copy(dial = dial, iso = iso, number = number) } }
            Field(tr("自定义 emoji，留空使用国旗"), c.emoji, 64) { edit { copy(emoji = it) } }
            DevicePicker(c, book) { draft = draft.copy(card = it, patch = null) }
            if (draft.patch != null) Hint(if (book === saved) tr("设备记录已变化，请重新读卡或选择设备")
                else tr("设备变更将在保存卡片时生效。重新选设备将取消本次设备变更。"))
            Field(tr("套餐信息 · 可空"), c.plan, 500, multiline = true) { edit { copy(plan = it) } }
            Field(tr("详细说明 · 可空"), c.note, 4000, multiline = true) { edit { copy(note = it) } }
        }
        item("organize") {
            Group(tr("管理与提醒")) {
                if(c.expiry!=null) SwitchPreference(title=tr("此卡到期提醒"),checked=c.remind,onCheckedChange={ on -> edit { copy(remind=on) } })
                if(c.expiry!=null) SwitchPreference(title=tr("余额预警与续期预测"),checked=c.monitor,onCheckedChange={ on -> edit { copy(monitor=on) } })
                SwitchPreference(title=tr("套餐单独到期"),checked=c.planExpiry!=null,onCheckedChange={ on ->
                    edit { copy(planExpiry=if (on) Repo.today.plusMonths(1) else null) }
                })
                c.planExpiry?.let { day ->
                    DateRow(tr("套餐到期日"),day) { date -> edit { copy(planExpiry=date) } }
                    SwitchPreference(title=tr("套餐提醒"),checked=c.planRemind,onCheckedChange={ on -> edit { copy(planRemind=on) } })
                }
            }
            Field(tr("标签 · 用逗号分隔"),c.tags,400) { edit { copy(tags=it) } }
            val knownTags = Repo.cards.flatMap { it.tags.tokens() }.distinct().filterNot { it in c.tags.tokens() }
            if (knownTags.isNotEmpty()) Group {
                Choice(tr("添加已有标签"),listOf(tr("未选择"))+knownTags,0) { i ->
                    knownTags.getOrNull(i-1)?.let { t ->
                        val combined = (c.tags.tokens()+t).joinToString(", ")
                        if (combined.length<=400) edit { copy(tags=combined) }
                    }
                }
            }
            Hint(tr("每行填一项，例如 Google | 工作账户 | 备用号码。请勿填写密码。"))
            Field(tr("绑定服务与账户别名 · 每行一项"),c.accounts,4000,multiline=true) { edit { copy(accounts=it) } }
            if (c.type==PHYSICAL) Field(tr("存放位置"),c.storage,120) { edit { copy(storage=it) } }
            Field(tr("排序编号 · 小的在前"),if(c.position==0) "" else c.position.toString(),8,type=KeyboardType.Number) {
                edit { copy(position=it.filter(Char::isDigit).toIntOrNull() ?: 0) }
            }
        }
        item("advanced") {
            Group {
                ValuePreference(tr("高级信息"), if (advanced) tr("收起") else tr("展开")) { advanced = !advanced }
                if (advanced) {
                    if (c.type == ESIM) Info("EID", c.eid.ifBlank { tr("未填写") })
                    Info("IMEI", c.imei.ifBlank { if (c.type == ESIM && book.device(c) == null) tr("未绑定") else tr("未填写") })
                }
            }
            if (advanced) {
                Field("Carrier ID", c.carrierId, 10, type = KeyboardType.Number) { edit { copy(carrierId = it) } }
                FieldRow {
                    Field("MCC", c.mcc, 3, Modifier.weight(1f), KeyboardType.Number) { edit { copy(mcc = it) } }
                    Field("MNC", c.mnc, 3, Modifier.weight(1f), KeyboardType.Number) { edit { copy(mnc = it) } }
                }
                Field("ICCID", c.iccid, 32) { edit { copy(iccid = it) } }
            }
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

    simUpdate?.let { plan ->
        val next = plan.card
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
                    val summary = buildList {
                        if (updates.isNotBlank()) add(updates)
                        addAll(plan.notes)
                        if (plan.patch != null) {
                            add(tr("保存卡片后才会更新设备库和关联的未归档资料。"))
                            plan.patch.apply(saved)?.let { proposed ->
                                addAll(saved.impact(proposed, Repo.cards.filterNot { it.id == c.id }))
                            }
                        }
                    }.joinToString("\n")
                    Text(summary, style = MiuixTheme.textStyles.body1, color = MiuixTheme.colorScheme.onSurface)
                }
                Spacer(Modifier.height(16.dp))
                Buttons(tr("取消"), if (repeated.isEmpty()) tr("填入") else tr("继续填入"), ::dismissRead) {
                    confirmedIccid = if (repeated.any { it.sameIccid }) simKey(next.iccid) else ""
                    draft = draft.copy(card = next, patch = plan.patch)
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
                            val plan = Devices.book.planRead(c, row)
                            val matches = row.matches(Repo.cards, draft.card)
                            if (plan.card == c && plan.patch == null && matches.isEmpty()) ui.toast(tr("没有可更新的资料"))
                            else { duplicates = matches; simUpdate = plan }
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
    FieldRow {
        Field(tr("{0} · 数量", title), value.count, 5, Modifier.weight(1f), KeyboardType.Number) { onChange(value.copy(count = it)) }
        MiuixCard(Modifier.weight(1f)) {
            Choice(tr("单位"), UNITS, value.unit) { onChange(value.copy(unit = it)) }
        }
    }
}

@Composable
private fun FieldRow(content: @Composable RowScope.() -> Unit) =
    Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp).padding(bottom = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically, content = content)

@Composable
private fun PhoneFields(card: Card, change: (String, String, String) -> Unit) {
    val zones = Dial.countries(card.dial)
    val height = with(LocalDensity.current) { 32.dp + 24.sp.toDp() }
    FieldRow {
        Field(tr("区号"), card.dial, 6, Modifier.weight(1.15f).height(height), KeyboardType.Phone, horizontalInset = 10.dp) { value ->
            val choices = Dial.countries(value)
            change(value, card.iso.takeIf { it in choices } ?: choices.singleOrNull().orEmpty(), card.number)
        }
        Field(tr("手机号"), card.number, 32, Modifier.weight(4f).height(height), KeyboardType.Phone) {
            change(card.dial, card.iso, it)
        }
    }
    if (zones.size > 1) Group {
        val options = listOf("") + zones
        Choice(tr("国家或地区"), options.map { if (it.isEmpty()) tr("未指定") else "${Dial.flag(it)}  ${Dial.country(it)}" },
            options.indexOf(card.iso)) { change(card.dial, options[it], card.number) }
    } else if (zones.size == 1) Hint("${Dial.flag(zones[0])} ${Dial.country(zones[0])}")
}
