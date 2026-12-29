package top.isld.mysim

import android.content.Context
import android.os.Build
import java.util.UUID
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonPrimitive
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import top.yukonga.miuix.kmp.basic.TextButton
import top.yukonga.miuix.kmp.preference.ArrowPreference

internal data class Device(
    val imei: String, val name: String, val eid: String = "",
    val key: String = imei.ifEmpty { "local:" + UUID.randomUUID() },
) {
    override fun toString() = "Device(redacted)"

    companion object {
        fun decode(key: String, value: String): Device {
            val fields = value.split('\n', limit = 3)
            val imei = fields.getOrNull(2) ?: key.takeIf(::validImei).orEmpty()
            return Device(imei, fields.getOrElse(1) { "" }, fields.first(), key)
        }
    }
}

private fun deviceModel(): String {
    val market = runCatching {
        val p = ProcessBuilder("/system/bin/getprop", "ro.product.marketname").start()
        try {
            if (p.waitFor(2, java.util.concurrent.TimeUnit.SECONDS)) p.inputStream.bufferedReader().use { it.readLine()?.trim() }
            else null
        } finally { if (p.isAlive) p.destroyForcibly() }
    }.getOrNull()
    return market?.takeIf { it.isNotBlank() } ?: if (Build.MODEL.startsWith(Build.MANUFACTURER, true))
        Build.MODEL else "${Build.MANUFACTURER} ${Build.MODEL}"
}

internal object Devices {
    val book get() = Repo.book
    val localKey: String by lazy {
        Settings.prefs.getString("local_handset", null) ?: ("local:" + UUID.randomUUID()).also {
            Settings.prefs.edit().putString("local_handset", it).apply()
        }
    }

    // 旧卡包没有 devices 时，从旧偏好迁移。
    fun legacy(c: Context, move: JsonObject?): DeviceBook {
        val prefs = c.getSharedPreferences("imei_devices", Context.MODE_PRIVATE)
        val rows = prefs.all.mapNotNull { (key, data) ->
            if (data !is String || (!validImei(key) && !key.startsWith("local:"))) null else Device.decode(key, data)
        }
        var result = DeviceBook().merge(rows, legacy = true)
        for ((key, name) in c.getSharedPreferences("eid_devices", Context.MODE_PRIVATE).all) {
            if (validEid(key) && name is String && key !in result.byEid)
                result = result.put(EsimCarrier(key, name.take(64)))
        }
        if (move != null && move.getValue("token").jsonPrimitive.content != prefs.getString("last_move", null)) {
            val id = move.getValue("imei").jsonPrimitive.content
            val eid = move.getValue("eid").jsonPrimitive.content
            val slot = result.byImei[id] ?: Slot(id)
            val e = result.byEid[eid] ?: EsimCarrier(eid)
            result = result.put(slot).put(e.copy(slotKey = slot.key))
        }
        return result
    }

    fun parse(text: String, existing: DeviceBook = DeviceBook()): List<Device> {
        require(text.length <= 128 * 1024)
        val rows = mutableListOf<Device>()
        text.removePrefix("\uFEFF").lineSequence().filter { it.isNotBlank() }.forEachIndexed { i, line ->
            val cells = line.trim().split(',', '，', '\t', limit = 3).map { it.trim().removeSurrounding("\"").trim() }
            if (i == 0 && cells.first().equals("imei", true)) return@forEachIndexed
            require(cells.size >= 2)
            val id = cells[0]
            require(validImei(id) && cells[1].isNotBlank())
            val eid = cells.getOrNull(2).orEmpty().ifBlank { existing.bySlot[existing.byImei[id]?.key]?.eid.orEmpty() }
            require(eid.isEmpty() || validEidChecksum(eid) || eid in existing.byEid)
            rows.add(Device(id, cells[1], eid, existing.keyFor(id)))
        }
        require(rows.isNotEmpty())
        existing.merge(rows)
        return rows
    }
}

private fun Ui.saveDevices(next: DeviceBook, done: () -> Unit = {}) {
    Repo.updateDevices(next) { ok ->
        if (ok) done() else toast(tr("保存失败，请检查资料与存储空间"))
    }
}

@Composable
private fun ImpactList(book:DeviceBook, proposed:DeviceBook) {
    val cards = Repo.cards
    val lines = remember(book,proposed,cards,Language.option) { book.impact(proposed,cards) }
    if (lines.isNotEmpty()) {
        Hint(tr("将更新以下 {0} 张卡片",lines.size))
        lines.forEach { Hint(it) }
    }
}

@Composable
private fun HandsetEditor(seed: Handset, close: () -> Unit) {
    val ui = LocalUi.current
    val book = Devices.book
    val existing = seed.key in book.handsets
    var name by remember(seed) { mutableStateOf(if (existing || seed.name != tr("未命名设备")) seed.name else "") }
    var zero by remember(seed) { mutableStateOf(seed.simZero) }
    var count by remember(seed) { mutableIntStateOf(seed.slots.size) }
    val slots = remember(seed) { List(8) { seed.slots.getOrNull(it) ?: Slot() }.toMutableStateList() }
    var scanIndex by remember(seed) { mutableIntStateOf(0) }
    var deleting by remember { mutableStateOf(false) }
    var reducing by remember { mutableStateOf(false) }
    fun save(confirmed: Boolean) {
        val selected = slots.take(count)
        val ids = selected.map { it.imei }.filter { it.isNotEmpty() }
        when {
            name.isBlank() -> ui.toast(tr("请填写设备名"))
            ids.any { !validImei(it) } -> ui.toast(tr("IMEI 需为 15 位数字"))
            ids.distinct().size != ids.size || ids.any { id ->
                book.byImei[id]?.let { book.owner[it.key]?.key != seed.key } == true
            } -> ui.toast(tr("此 IMEI 已保存，请编辑已有设备"))
            count < seed.slots.size && existing && !confirmed -> reducing = true
            else -> ui.saveDevices(book.put(seed.copy(name = name.trim(), slots = selected, simZero = zero)), close)
        }
    }
    Sheet(true, if (existing) tr("编辑设备") else tr("添加设备"), close) {
        Field(tr("设备名称"), name, 64) { name = it }
        Choice(tr("卡槽数量"), (1..8).map { it.toString() }, count - 1) { count = it + 1 }
        Choice(tr("卡槽编号"), listOf(tr("卡1、卡2…"), "SIM0、SIM1…"), if (zero) 1 else 0) { zero = it == 1 }
        repeat(count) { i ->
            val slot = slots[i]
            val title = listOf(name.trim(), slotTitle(i, zero)).filter(String::isNotBlank).joinToString("·")
            Field(title + " · " + tr("IMEI · 可空"), slot.imei, 24, type = KeyboardType.Number) {
                slots[i] = slot.copy(imei = it.filterNot(Char::isWhitespace))
            }
        }
        val target = scanIndex.coerceAtMost(count - 1)
        if (count > 1) Choice(tr("识别到卡槽"), List(count) { slotTitle(it, zero) }, target) { scanIndex = it }
        ImeiImport { slots[target] = slots[target].copy(imei = it) }
        if (existing) TextButton(tr("删除设备"), { deleting = true }, Modifier.fillMaxWidth().padding(bottom = 12.dp))
        Buttons(tr("取消"), tr("保存"), close, !Repo.writing) { save(false) }
    }
    val warning = tr("将解除相关绑定并清除关联资料的卡槽和 IMEI，保留卡片和载体。")
    Confirm(deleting, tr("删除设备"), warning, tr("删除"), { deleting = false }) {
        ui.saveDevices(book.removeDevice(seed.key), close)
    }
    Confirm(reducing, tr("减少卡槽"), tr("将从末尾移除 {0} 个卡槽。", seed.slots.size - count) + warning,
        tr("保存"), { reducing = false }) { save(true) }
}

@Composable
private fun CarrierEditor(seed: EsimCarrier, close: () -> Unit) {
    val ui = LocalUi.current
    val book = Devices.book
    var eid by remember(seed) { mutableStateOf(seed.eid) }
    var name by remember(seed) { mutableStateOf(seed.name) }
    var target by remember(seed) { mutableStateOf(seed.slotKey) }
    var deleting by remember { mutableStateOf(false) }
    val slots = book.slots.values.toList()
    val displaced = book.bySlot[target]?.takeIf { it.key != seed.key }
    Sheet(true, tr("eSIM 载体"), close) {
        Field(tr("eSIM 载体名称"), name, 64) { name = it }
        Field(tr("EID · 可空"), eid, 40, type = KeyboardType.Number) { eid = it.filterNot(Char::isWhitespace) }
        if (eid.isNotBlank()) Hint(if (validEidChecksum(eid)) tr("校验通过") else tr("请检查 EID 的 32 位数字和校验位"))
        Choice(tr("绑定卡槽"), listOf(tr("未绑定")) + slots.map(book::short), slots.indexOfFirst { it.key == target } + 1) {
            target = slots.getOrNull(it - 1)?.key.orEmpty()
        }
        if (displaced != null) Hint(tr("解除「{0}」与卡槽「{1}」的绑定", displaced.short, book.short(book.slots.getValue(target))))
        Hint(tr("更改绑定只会更新未归档的 eSIM 资料。"))
        LinkedCards(seed.key,close)
        if (target != seed.slotKey || eid != seed.eid || name != seed.name) {
            runCatching { book.put(seed.copy(eid=eid,name=name.trim(),slotKey=target)) }.getOrNull()?.let { proposed ->
                ImpactList(book,proposed)
            }
        }
        if (seed.key in book.carriers) TextButton(tr("删除载体"), { deleting = true }, Modifier.fillMaxWidth().padding(bottom = 12.dp))
        Buttons(tr("取消"), tr("保存"), close, !Repo.writing) {
            when {
                eid.isNotEmpty() && eid != seed.eid && !validEidChecksum(eid) -> ui.toast(tr("请检查 EID 的 32 位数字和校验位"))
                eid.isEmpty() && name.isBlank() -> ui.toast(tr("请填写 eSIM 载体名称"))
                book.byEid[eid]?.key?.let { it != seed.key } == true -> ui.toast(tr("此 EID 已保存，请编辑已有载体"))
                else -> ui.saveDevices(book.put(seed.copy(eid = eid, name = name.trim(), slotKey = target)), close)
            }
        }
    }
    Confirm(deleting, tr("删除载体"), tr("将清除关联资料的载体、EID 和卡槽关联，保留卡片和设备卡槽。") + book.impact(book.removeCarrier(seed.key),Repo.cards).joinToString("\n",prefix="\n"),
        tr("删除"), { deleting = false }) { ui.saveDevices(book.removeCarrier(seed.key), close) }
}

@Composable
internal fun DevicePicker(card: Card, book: DeviceBook, select: (Card) -> Unit) {
    val ui = LocalUi.current
    var show by remember { mutableStateOf(false) }
    val esim = card.type == ESIM
    val carrier = book.carrier(card)
    val slot = book.device(card)
    Group {
        if (esim) {
            ValuePreference(tr("eSIM 载体"), carrier?.label ?: tr("未选择"), onClick = { show = true })
            ValuePreference(tr("设备卡槽"), slot?.let(book::label) ?: tr("未绑定"), onClick = {
                ui.open(carrier?.key?.takeIf { it in Devices.book.carriers }?.let { Route.DeviceSettings(it) } ?: Route.Devices)
            })
        } else ValuePreference(tr("设备卡槽"), slot?.let(book::label) ?: tr("未选择"), onClick = { show = true })
    }
    Sheet(show, if (esim) tr("eSIM 载体") else tr("设备卡槽"), { show = false }) {
        val saved = Devices.book
        if (esim) saved.carriers.values.forEach { e ->
            ArrowPreference(title = e.label, summary = e.summary + "\n" + (saved.slots[e.slotKey]?.let(saved::short) ?: tr("未绑定")),
                onClick = { select(card.selectCarrier(e)); show = false })
        } else saved.slots.values.forEach { s ->
            ArrowPreference(title = saved.label(s), summary = s.summary, onClick = { select(card.selectSlot(s)); show = false })
        }
        if (carrier != null || slot != null || (esim && card.eid.isNotEmpty()))
            ArrowPreference(title = tr("取消设备关联"), onClick = {
                select(if (esim) card.selectCarrier(null) else card.selectSlot(null))
                show = false
            })
        TextButton(tr("管理设备"), { show = false; ui.open(Route.Devices) }, Modifier.fillMaxWidth())
    }
}

@Composable
fun DevicesPage(focusKey: String = "") {
    val ui = LocalUi.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val book = Devices.book
    var editing by remember(focusKey) { mutableStateOf(book.owner[focusKey] ?: book.handsets[focusKey]) }
    var carrier by remember(focusKey) { mutableStateOf(book.carriers[focusKey]) }
    var loading by remember { mutableStateOf(false) }
    var candidates by remember { mutableStateOf(emptyList<Handset>()) }
    var pending by remember { mutableStateOf(emptyList<Device>()) }
    val file = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) scope.launch {
            val rows = withContext(Dispatchers.IO) {
                runCatching {
                    val text = context.contentResolver.openInputStream(uri)!!.bufferedReader().use { reader ->
                        val chars = CharArray(131073)
                        var at = 0
                        while (at < chars.size) {
                            val n = reader.read(chars, at, chars.size - at)
                            if (n < 0) break
                            at += n
                        }
                        chars.concatToString(0, at)
                    }
                    Devices.parse(text, book)
                }.getOrNull()
            }
            if (rows == null) ui.toast(tr("请检查 IMEI、设备名和可选 EID，不能重复或与已有绑定冲突"))
            else pending = rows
        }
    }
    ListPage(tr("设备管理"), ui::back) {
        item {
            Group { ArrowPreference(title=tr("设备与卡片总览"), onClick={ui.open(Route.Panel("tree"))}) }
            Group(tr("设备卡槽")) {
                ArrowPreference(title = tr("添加设备"), onClick = { editing = Handset(tr("未命名设备")) })
            }
        }
        items(book.handsets.values.toList(), key = { it.key }) { phone ->
            Group {
                ArrowPreference(title = phone.name, summary = phone.slots.joinToString("\n") {
                    phone.label(it) + " · " + it.summary
                }, onClick = { editing = phone })
            }
        }
        item {
            Group(tr("eSIM 载体")) {
                ArrowPreference(title = tr("添加载体"), onClick = { carrier = EsimCarrier() })
            }
        }
        items(book.carriers.values.toList(), key = { it.key }) { e ->
            Group {
                ArrowPreference(title = e.label, summary = e.summary + "\n" + (book.slots[e.slotKey]?.let(book::short) ?: tr("未绑定")),
                    onClick = { carrier = e })
            }
        }
        item {
            Group(tr("导入")) {
                ImeiImport { imei -> editing = book.owner[book.byImei[imei]?.key] ?: Handset(tr("未命名设备"), listOf(Slot(imei))) }
                ArrowPreference(title = tr("从卡片导入设备"), enabled = !loading, onClick = {
                    loading = true
                    scope.launch {
                        val system = if (Settings.rootSim) withContext(Dispatchers.IO) {
                            runCatching { SimReader.readRoot(context) }
                        } else Result.success(emptyList())
                        system.exceptionOrNull()?.let {
                            if ((it as? RootSimReader.Failure)?.denied == true) Settings.rootSim(false)
                            ui.toast(it.message ?: tr("读取失败"))
                        }
                        val model = if (system.getOrNull().isNullOrEmpty()) "" else withContext(Dispatchers.IO) { deviceModel() }
                        candidates = Devices.book.candidates(system.getOrDefault(emptyList()), Repo.cards, model)
                        loading = false
                        if (candidates.isEmpty()) ui.toast(tr("未读到 IMEI，可手动添加"))
                    }
                }, summary = if (Settings.rootSim) tr("从卡包和系统 SIM 卡读取并去重") else tr("从已保存的卡片提取并去重"))
                ArrowPreference(title = tr("导入设备列表"), summary = tr("CSV 或 TXT，每行填写 IMEI,设备名,可选 EID"),
                    onClick = { file.launch(arrayOf("*/*")) })
            }
            Hint(tr("设备库包含在完整备份中。每个 IMEI 可绑定一个 EID。"))
        }
    }
    Sheet(candidates.isNotEmpty(), tr("选择设备"), { candidates = emptyList() }) {
        candidates.forEach { phone ->
            ArrowPreference(title = phone.name, summary = phone.slots.joinToString("\n") { phone.label(it) + " · " + it.summary },
                onClick = { candidates = emptyList(); editing = phone })
        }
    }
    editing?.let { HandsetEditor(it) { editing = null } }
    carrier?.let { CarrierEditor(it) { carrier = null } }
    val importing = pending
    val updated = importing.count { it.imei in book.byImei }
    val changes = if (importing.isEmpty()) emptyList() else runCatching { book.impact(book.merge(importing), Repo.cards) }.getOrDefault(emptyList())
    Confirm(importing.isNotEmpty(), tr("导入设备？"), tr("共 {0} 个卡槽，其中 {1} 个已有记录。同名行合并为一台设备。", importing.size, updated) + changes.joinToString("\n",prefix="\n"), tr("导入"),
        { pending = emptyList() }) {
        if (Repo.writing) return@Confirm
        runCatching { Devices.book.merge(importing) }.onSuccess { ui.saveDevices(it) }
            .onFailure { ui.toast(tr("该 EID 已绑定其他 IMEI")) }
    }
}
