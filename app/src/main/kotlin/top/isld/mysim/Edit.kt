package top.isld.mysim

import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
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
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.symbol.Ok
import top.yukonga.miuix.kmp.overlay.OverlayDialog
import top.yukonga.miuix.kmp.preference.ArrowPreference
import top.yukonga.miuix.kmp.preference.SwitchPreference

private val UNITS = listOf("天", "个月", "年")

/** 周期输入：数字 + 单位。 */
@Serializable
data class CycleInput(val count: String, val unit: Int) {
    fun value(name: String): Int {
        val n = count.trim().toIntOrNull() ?: 0
        require(n > 0 && n <= if (unit == 0) 36500 else if (unit == 1) 1200 else 100) { "${name}请填正整数" }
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
private data class Draft(val card: Card, val fee: String, val bill: CycleInput, val renew: CycleInput, val keepOn: Boolean, val keep: CycleInput)

private val DraftSaver = Saver<Draft, String>({ JSON.encodeToString(Draft.serializer(), it) }, { JSON.decodeFromString(Draft.serializer(), it) })

private fun draftOf(c: Card) = c.tariffs.last().let {
    Draft(c, it.fee, CycleInput.of(it.cycle), CycleInput.of(c.renew), c.keep != 0, if (c.keep == 0) CycleInput("180", 0) else CycleInput.of(c.keep))
}

/** 校验并整理草稿；资费改动由调用方决定从何时生效。 */
private fun Draft.checked(): Card {
    val split = if (card.dial.isBlank()) Dial.split(card.number) else null
    val dial = split?.first ?: Dial.normalize(card.dial)
    val zones = Dial.countries(dial)
    val c = card.copy(
        name = card.name.trim(), carrier = card.carrier.trim(), emoji = card.emoji.trim(), dial = dial,
        number = split?.second ?: card.number.trim(), iso = if (card.iso in zones) card.iso else zones.singleOrNull().orEmpty(),
        iccid = card.iccid.filterNot { it.isWhitespace() }, eid = card.eid.filterNot { it.isWhitespace() },
        host = card.host.trim(), token = card.token.trim(), oid = card.oid.trim(), confirmation = card.confirmation.trim(), note = card.note.trim(),
        currency = card.currency.trim().uppercase(), initial = Card.amount(card.initial), extra = Card.amount(card.extra),
        renew = renew.value("续期周期"), keep = if (keepOn) keep.value("保号周期") else 0,
    )
    require((c.name + c.carrier + c.number + c.iccid + c.host).isNotEmpty()) { "运营商、备注、号码、ICCID、SM-DP+ 地址至少填一项" }
    require(!c.number.startsWith("+") && (dial.isEmpty() || zones.isNotEmpty())) { "请检查号码及国际区号" }
    require(Images.isEmoji(c.emoji)) { "自定义图标只能填写一个 emoji" }
    require(Regex("[A-Z]{3}").matches(c.currency)) { "币种请填写三位字母，如 CNY" }
    require(c.start <= Repo.today) { "持有日期不能晚于今天" }
    require(c.expiry == null || c.expiry >= c.start) { "到期日不能早于持有日期" }
    require(c.records.none { it.date < c.start }) { "持有日期不能晚于已有流水" }
    if (c.host.isNotEmpty()) c.activation().code()
    return if (c.start == c.tariffs.first().from) c else c.restart(c.start)
}

@Composable
fun EditPage(id: String) {
    val ui = LocalUi.current
    val context = LocalContext.current
    val assets = context.assets
    val scope = rememberCoroutineScope()
    val original = remember { Repo.find(id) }
    val newId = rememberSaveable { java.util.UUID.randomUUID().toString() }
    val initial = remember { draftOf(original ?: Card(id = newId, start = Repo.today)) }
    var draft by rememberSaveable(stateSaver = DraftSaver) { mutableStateOf(initial) }
    val c = draft.card
    fun edit(change: Card.() -> Card) { draft = draft.copy(card = draft.card.change()) }
    var autoLogoData by remember { mutableStateOf<String?>(null) }
    val latestDraft by rememberUpdatedState(draft)
    val latestAutoLogo by rememberUpdatedState(autoLogoData)
    val logoIndex by produceState<List<LogoPreset>?>(null, assets) {
        value = withContext(Dispatchers.IO) {
            assets.open("operator_logos.tsv").bufferedReader().useLines { LogoIndex.read(it) }
        }
    }
    LaunchedEffect(c.carrier, logoIndex) {
        val carrier = c.carrier.trim()
        if (carrier.isBlank() || logoIndex == null) return@LaunchedEffect
        delay(450)
        val current = latestDraft.card
        val previousAuto = latestAutoLogo
        if (current.carrier.trim() != carrier || (current.logo.isNotEmpty() && current.logo != previousAuto)) return@LaunchedEffect
        val match = LogoIndex.bestMatch(logoIndex.orEmpty(), carrier, current.iso) ?: return@LaunchedEffect
        val encoded = withContext(Dispatchers.IO) {
            runCatching {
                java.util.Base64.getEncoder().encodeToString(assets.open("operator_logos/${match.file}").use { it.readBytes() })
            }.getOrNull()
        } ?: return@LaunchedEffect
        val latest = latestDraft.card
        if (latest.carrier.trim() == carrier && (latest.logo.isEmpty() || latest.logo == latestAutoLogo)) {
            autoLogoData = encoded
            edit { copy(logo = encoded) }
        }
    }

    var simUpdate by remember { mutableStateOf<Card?>(null) }
    var reveal by remember { mutableStateOf(false) }
    var leave by remember { mutableStateOf(false) }
    var twin by remember { mutableStateOf<Card?>(null) }
    var askTwin by remember { mutableStateOf(false) }
    var askTariff by remember { mutableStateOf(false) }
    var slots by remember { mutableStateOf(emptyList<SimSlot>()) }
    var askSlot by remember { mutableStateOf(false) }
    var incoming by remember { mutableStateOf<Activation?>(null) }
    var askReplace by remember { mutableStateOf(false) }
    Secure(reveal && c.hasActivation)
    androidx.lifecycle.compose.LifecycleEventEffect(androidx.lifecycle.Lifecycle.Event.ON_STOP) { if (Settings.hideOnLeave) reveal = false }

    fun fill(a: Activation) {
        edit { copy(host = a.host, token = a.token, oid = a.oid, required = a.required, confirmation = "") }
        ui.toast("已填入激活信息，请核对后保存")
    }
    fun receive(a: Activation) { if (draft.card.hasActivation) { incoming = a; askReplace = true } else fill(a) }
    LaunchedEffect(ui.scanned) { ui.scanned?.let { ui.scanned = null; receive(it) } }
    LaunchedEffect(ui.pickedLogo) { ui.pickedLogo?.let { autoLogoData = null; edit { copy(logo = it) }; ui.pickedLogo = null } }

    // ---- 保存：查重 → 资费生效时间 → 写入 ----
    fun commit(card: Card) {
        if (Repo.writing) return
        val result = if (original == null) card else card.copy(auto = original.auto).withBilling(card.auto, Repo.today)
        Repo.save(result) { ok ->
            if (ok) {
                ui.back()
                if (original == null) ui.open(Route.Detail(card.id))
                ui.toast("已保存")
            } else ui.toast("保存失败，请检查资料与存储空间")
        }
    }
    fun attempt(block: () -> Unit) = try { block() } catch (e: IllegalArgumentException) { ui.toast(e.message ?: "请检查卡片信息") }
    fun price(all: Boolean) = attempt {
        val card = draft.checked(); val fee = Card.amount(draft.fee); val cycle = draft.bill.value("计费周期")
        commit(if (all) card.retariffAll(fee, cycle) else card.retariffNext(fee, cycle, Repo.today))
    }
    fun submit(ignoreTwin: Boolean = false) = attempt {
        val card = draft.checked(); val fee = Card.amount(draft.fee); val cycle = draft.bill.value("计费周期")
        if (original != null && card.currency != original.currency) {
            require(original.records.isEmpty() && original.tariffs.all { it.fee == "0" } &&
                original.initial == "0" && original.extra == "0" && original.balance.isEmpty()) {
                "已有费用或余额，不能直接更换历史币种"
            }
        }
        val same = if (card.iccid.isEmpty()) null else Repo.cards.firstOrNull { it.id != card.id && Backup.iccidKey(it.iccid) == Backup.iccidKey(card.iccid) }
        val latest = card.tariffs.last()
        when {
            same != null && !ignoreTwin -> { twin = same; askTwin = true }
            latest.fee == fee && latest.cycle == cycle -> commit(card)
            original == null || card.start == Repo.today -> commit(card.retariffAll(fee, cycle))
            else -> askTariff = true
        }
    }
    fun close() { if (Repo.writing) return; if (draft == initial) ui.back() else leave = true }
    BackHandler { close() }

    // ---- 系统能力 ----
    fun loadSlots() {
        slots = runCatching { SimReader.slots(context) }.getOrDefault(emptyList())
        if (slots.isEmpty()) ui.toast("没有读到启用中的 SIM 卡，请手动填写") else askSlot = true
    }
    val phone = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        if (it[Manifest.permission.READ_PHONE_STATE] == true) loadSlots() else ui.toast("未授权电话权限，可手动填写")
    }
    val camera = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { if (it) ui.open(Route.Scan) else ui.toast("未授权相机，可从图片识别") }
    fun granted(p: String) = context.checkSelfPermission(p) == PackageManager.PERMISSION_GRANTED
    fun <T> load(work: () -> T, done: (T) -> Unit) {
        scope.launch {
            val r = withContext(Dispatchers.IO) { runCatching(work) }
            r.onSuccess(done).onFailure { ui.toast((it as? IllegalArgumentException)?.message ?: "读取失败，请换一张图片") }
        }
    }
    val image = PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
    val logo = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri -> if (uri != null) load({ Images.thumbnail(Images.read(context, uri)) }) { autoLogoData = null; edit { copy(logo = it) } } }
    val code = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri -> if (uri != null) load({ Images.activation(Images.read(context, uri)) }, ::receive) }

    ListPage(if (original == null) "添加卡片" else "编辑卡片", ::close, actions = {
        BarButton(MiuixIcons.Symbol.Ok, "保存") { submit() }
    }) {
        item("basic") {
            Group("卡片资料") {
                ArrowPreference(title = "读取系统 SIM 卡", summary = "自动填入系统允许读取的字段；其余字段可手动填写", onClick = {
                    if (granted(Manifest.permission.READ_PHONE_STATE) && granted(Manifest.permission.READ_PHONE_NUMBERS)) loadSlots()
                    else phone.launch(arrayOf(Manifest.permission.READ_PHONE_STATE, Manifest.permission.READ_PHONE_NUMBERS))
                })
                ArrowPreference(title = "运营商 Logo", summary = if (c.logo.isEmpty()) "自动匹配；未匹配时显示默认图标" else "从预设库更换", startAction = { Logo(c.logo) }, onClick = { ui.open(Route.Logos(c.iso, c.carrier)) })
                ArrowPreference(title = "从相册选择 Logo", onClick = { logo.launch(image) })
                if (c.logo.isNotEmpty()) ArrowPreference(title = "移除 Logo", onClick = { autoLogoData = null; edit { copy(logo = "") } })
                Choice("卡片类型", listOf(ESIM, PHYSICAL), if (c.type == ESIM) 0 else 1) { edit { copy(type = if (it == 0) ESIM else PHYSICAL) } }
            }
            Field("运营商", c.carrier, 80) { value ->
                edit { copy(carrier = value) }
            }
            Field("备注 · 可空", c.name, 60) { edit { copy(name = it) } }
            Field("国际区号，如 +86", c.dial, 6, type = KeyboardType.Phone) { v ->
                val zones = Dial.countries(v); edit { copy(dial = v, iso = if (iso in zones) iso else zones.singleOrNull().orEmpty()) }
            }
            val zones = Dial.countries(c.dial)
            if (zones.size > 1) Group {
                val options = listOf("") + zones
                Choice("国家或地区", options.map { if (it.isEmpty()) "未指定" else "${Dial.flag(it)}  ${Dial.country(it)}" }, options.indexOf(c.iso)) { edit { copy(iso = options[it]) } }
            } else if (zones.size == 1) Hint("${Dial.flag(zones[0])} ${Dial.country(zones[0])}")
            Field("手机号，不含区号", c.number, 32, type = KeyboardType.Phone) { edit { copy(number = it) } }
            Field("自定义 emoji，留空使用国旗", c.emoji, 64) { edit { copy(emoji = it) } }
            Field("ICCID", c.iccid, 32) { edit { copy(iccid = it) } }
            if (c.type == ESIM) Field("EID", c.eid, 40) { edit { copy(eid = it) } }
            Field("详细说明 · 可空", c.note, 4000, multiline = true) { edit { copy(note = it) } }
        }
        item("term") {
            Group("有效期与保号") {
                DateRow("持有日期", c.start) { edit { copy(start = it) } }
                SwitchPreference(checked = c.expiry != null, onCheckedChange = { on -> edit { copy(expiry = if (on) maxOf(start, Repo.today).plusMonths(1) else null) } }, title = "有到期日", summary = "关闭表示长期有效")
                if (c.expiry != null) DateRow("到期日期", c.expiry) { edit { copy(expiry = it) } }
                SwitchPreference(checked = draft.keepOn, onCheckedChange = { draft = draft.copy(keepOn = it) }, title = "需要定期保号", summary = "到期前要有通话、短信或消费的卡")
                if (c.expiry != null) Choice("到期提醒", Card.LEAD_LABELS, Card.LEADS.indexOf(c.lead)) {
                    edit { copy(keepLead = keepLead ?: lead, lead = Card.LEADS[it]) }
                }
                if (draft.keepOn) Choice("保号提醒", Card.LEAD_LABELS, Card.LEADS.indexOf(c.keepLead ?: c.lead)) {
                    edit { copy(keepLead = Card.LEADS[it]) }
                }
            }
            CycleField("续期周期", draft.renew) { draft = draft.copy(renew = it) }
            if (draft.keepOn) {
                CycleField("保号周期", draft.keep) { draft = draft.copy(keep = it) }
                Field("保号方式，如发短信、消费 1 元", c.keepMethod, 120) { edit { copy(keepMethod = it) } }
            }
        }
        item("cost") {
            Group("费用") {
                SwitchPreference(checked = c.auto, onCheckedChange = { edit { copy(auto = it) } }, title = "自动累计周期费用", summary = if (original == null) "关闭后不自动计入套餐扣费" else "修改后从明天开始的账期生效，保留已计费用")
            }
            Field("币种代码，如 CNY", c.currency, 3) { edit { copy(currency = it) } }
            Field("购卡费", c.initial, 14, type = KeyboardType.Decimal) { edit { copy(initial = it) } }
            Field("额外支出", c.extra, 14, type = KeyboardType.Decimal) { edit { copy(extra = it) } }
            Field("每期费用", draft.fee, 14, type = KeyboardType.Decimal) { draft = draft.copy(fee = it) }
            CycleField("计费周期", draft.bill) { draft = draft.copy(bill = it) }
            Hint("持有当天计入首期。如果购卡费已包含首期，请不要重复填写。")
        }
        if (c.type == ESIM) item("esim") {
            Group("eSIM 激活信息 · 选填") {
                ArrowPreference(title = "扫描二维码", onClick = { if (granted(Manifest.permission.CAMERA)) ui.open(Route.Scan) else camera.launch(Manifest.permission.CAMERA) })
                ArrowPreference(title = "从图片识别", onClick = { code.launch(image) })
                SwitchPreference(checked = reveal, onCheckedChange = { reveal = it }, title = "显示激活码和确认码", summary = "显示期间禁止截屏")
                SwitchPreference(checked = c.required, onCheckedChange = { edit { copy(required = it) } }, title = "激活需要确认码")
            }
            Field("SM-DP+ 地址", c.host, 253, type = KeyboardType.Uri) { edit { copy(host = it) } }
            Field("激活码 · Matching ID", c.token, 255, type = KeyboardType.Password, hidden = !reveal) { edit { copy(token = it) } }
            Field("SM-DP+ OID · 可空", c.oid, 128) { edit { copy(oid = it) } }
            Field("确认码，不写入二维码", c.confirmation, 64, type = KeyboardType.Password, hidden = !reveal) { edit { copy(confirmation = it) } }
            Hint("只管理资料，不会安装或激活 eSIM。")
        } else if (c.hasActivation || c.eid.isNotEmpty()) item("kept") { Hint("已填写的 EID 和激活信息会保留，改回 eSIM 后仍能查看。") }
        item("save") { TextButton("保存", { submit() }, Modifier.fillMaxWidth().padding(horizontal = 12.dp), colors = ButtonDefaults.textButtonColorsPrimary()) }
    }

    simUpdate?.let { next ->
        val updates = listOf(
            Triple("类型", c.type, next.type), Triple("运营商", c.carrier, next.carrier),
            Triple("号码", c.dial + c.number, next.dial + next.number),
            Triple("ICCID", c.iccid, next.iccid), Triple("EID", c.eid, next.eid),
            Triple("地区", c.iso, next.iso)
        ).filter { it.second != it.third }.joinToString("\n") { (label, from, to) ->
            "$label  ${from.ifBlank { "空" }} → ${to.ifBlank { "空" }}"
        }
        Confirm(true, "确认更新 SIM 资料？", "$updates\n未读到的字段保留原值，请核对是否为同一张卡。", "填入", { simUpdate = null }) { edit { next } }
    }
    Confirm(leave, "放弃编辑？", "本次修改不会保存。", "放弃", { leave = false }, ui::back)
    Confirm(askTwin, "ICCID 已存在", "“${twin?.title}”使用了相同的 ICCID，可能是同一张卡。", "仍然保存", { askTwin = false }) { submit(true) }
    Confirm(askReplace, "替换激活信息？", "原来的激活信息和确认码会被替换。", "替换", { askReplace = false }) { incoming?.let(::fill) }
    OverlayDialog(show = askTariff, title = "新资费从何时生效？", summary = "从下期生效不会改变过去的成本；更正全部历史会按新资费重算。", onDismissRequest = { askTariff = false }) {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            TextButton("从下期生效", { askTariff = false; price(false) }, Modifier.fillMaxWidth(), colors = ButtonDefaults.textButtonColorsPrimary())
            TextButton("更正全部历史", { askTariff = false; price(true) }, Modifier.fillMaxWidth())
            TextButton("取消", { askTariff = false }, Modifier.fillMaxWidth())
        }
    }
    OverlayDialog(show = askSlot, title = "选择要读取的卡", summary = "会更新能读到的资料，不会自动保存。", onDismissRequest = { askSlot = false }) {
        Column {
            slots.forEach { slot ->
                ArrowPreference(title = slot.label, onClick = {
                    askSlot = false
                    val r = runCatching { SimReader.read(context, slot, draft.card) }.getOrNull()
                    if (r == null) ui.toast("卡槽有变化或系统不允许读取，请重试")
                    else if (r.first == draft.card) ui.toast("没有可更新的资料")
                    else simUpdate = r.first
                })
            }
            TextButton("取消", { askSlot = false }, Modifier.fillMaxWidth().padding(top = 12.dp))
        }
    }
}

@Composable
private fun CycleField(title: String, value: CycleInput, onChange: (CycleInput) -> Unit) {
    Field("$title · 数量", value.count, 5, type = KeyboardType.Number) { onChange(value.copy(count = it)) }
    Group { Choice("$title · 单位", UNITS, value.unit) { onChange(value.copy(unit = it)) } }
}
