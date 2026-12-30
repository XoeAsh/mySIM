package top.isld.mysim

import android.content.Context
import android.os.Build
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.Box
import androidx.compose.ui.Alignment
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import top.yukonga.miuix.kmp.basic.Text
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
    val localKey: String get() = Settings.prefs.getString("local_handset", null) ?: ("local:" + UUID.randomUUID()).also {
            Settings.prefs.edit().putString("local_handset", it).apply()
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
            require(id.length in 1..24 && cells[1].isNotBlank())
            val eid = cells.getOrNull(2).orEmpty().ifBlank { existing.bySlot[existing.byImei[id]?.key]?.eid.orEmpty() }
            require(eid.length <= 40)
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
private fun LinkedHint(key: String, medium: Boolean) {
    val names = Repo.cards.filter { it.archived == null && (if (medium) it.esimKey else it.deviceKey) == key }
        .joinToString("、") { it.listTitle() }
    Hint(if (names.isEmpty()) tr("暂无关联资料") else tr("关联资料有 {0}。如需编辑，请前往对应卡片。", names))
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
    var merging by remember(seed) { mutableStateOf(false) }
    var scanned by remember(seed) { mutableStateOf("") }
    var overwrite by remember(seed) { mutableStateOf<Slot?>(null) }
    var dragging by remember(seed) { mutableStateOf<String?>(null) }
    fun move(from: Int, to: Int): Boolean {
        if (from !in 0 until count || to !in 0 until count || from == to) return false
        slots.add(to, slots.removeAt(from))
        return true
    }
    fun fill(key: String) {
        val index = slots.indexOfFirst { it.key == key }
        if (index in 0 until count) slots[index] = slots[index].copy(imei = scanned)
        scanned = ""
        overwrite = null
    }
    var deleting by remember { mutableStateOf(false) }
    var reducing by remember { mutableStateOf(false) }
    val removedCount = seed.slots.count { old -> slots.take(count).none { it.key == old.key } }
    fun save(confirmed: Boolean) {
        val selected = slots.take(count)
        val ids = selected.map { it.imei }.filter { it.isNotEmpty() }
        when {
            name.isBlank() -> ui.toast(tr("请填写设备名"))
            ids.distinct().size != ids.size || ids.any { id ->
                book.byImei[id]?.let { book.owner[it.key]?.key != seed.key } == true
            } -> ui.toast(tr("此 IMEI 已保存，请编辑已有设备"))
            removedCount > 0 && existing && !confirmed -> reducing = true
            else -> ui.saveDevices(book.put(seed.copy(name = name.trim(), slots = selected, simZero = zero)), close)
        }
    }
    if (merging) {
        MergeSheet(seed) { merging = false; if (seed.key !in Devices.book.handsets) close() }
        return
    }
    Sheet(true, if (existing) tr("编辑设备") else tr("添加设备"), close) {
        Field(tr("设备名称"), name, 64) { name = it }
        Choice(tr("卡槽数量"), (1..8).map { it.toString() }, count - 1) { count = it + 1 }
        Choice(tr("卡槽编号"), listOf(tr("卡1、卡2…"), "SIM0、SIM1…"), if (zero) 1 else 0) { zero = it == 1 }
        if (count > 1) Hint(tr("拖动右侧手柄调整卡槽顺序，关联的卡片和载体一起移动。"))
        repeat(count) { i ->
            val slot = slots[i]
            key(slot.key) {
                val title = listOf(name.trim(), slotTitle(i, zero)).filter(String::isNotBlank).joinToString(" ")
                Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                    Field(title + " · " + tr("IMEI · 可空"), slot.imei, 24, Modifier.weight(1f), type = KeyboardType.Number) {
                        val index = slots.indexOfFirst { s -> s.key == slot.key }
                        if (index >= 0) slots[index] = slot.copy(imei = it.filterNot(Char::isWhitespace))
                    }
                    if (count > 1) Box(Modifier.size(52.dp).semantics {
                        customActions = listOf(
                            CustomAccessibilityAction(tr("上移")) { move(i, i - 1) },
                            CustomAccessibilityAction(tr("下移")) { move(i, i + 1) })
                    }.pointerInput(slot.key, count) {
                        var distance = 0f
                        val step = 86.dp.toPx()
                        detectVerticalDragGestures(
                            onDragStart = { distance = 0f; dragging = slot.key },
                            onDragEnd = { dragging = null }, onDragCancel = { dragging = null }
                        ) { change, dy ->
                            change.consume()
                            distance += dy
                            while (kotlin.math.abs(distance) >= step * 0.6f) {
                                val current = slots.indexOfFirst { it.key == slot.key }
                                val direction = if (distance > 0) 1 else -1
                                if (!move(current, current + direction)) { distance = 0f; break }
                                distance -= direction * step
                            }
                        }
                    }, contentAlignment = Alignment.Center) {
                        Text(if (dragging == slot.key) "↕" else "☰")
                    }
                }
                if (slot.imei.isNotBlank()) Hint(if (validImei(slot.imei) && validCheckDigit(slot.imei))
                    tr("校验通过") else tr("请检查 IMEI 的 15 位数字和校验位"))
                else androidx.compose.foundation.layout.Spacer(Modifier.size(12.dp))
                LinkedHint(slot.key, false)
            }
        }
        ImeiImport { scanned = it }
        if (existing && book.handsets.size > 1) {
            val changed = name.trim() != seed.name || zero != seed.simZero || slots.take(count) != seed.slots
            ArrowPreference(title = tr("合并到其他设备"), enabled = !changed && !Repo.writing,
                summary = if (changed) tr("请先保存本次编辑，再合并设备。") else null,
                onClick = { merging = true })
        }
        if (existing) TextButton(tr("删除设备"), { deleting = true }, Modifier.fillMaxWidth().padding(bottom = 12.dp))
        Buttons(tr("取消"), tr("保存"), close, !Repo.writing) { save(false) }
    }
    Sheet(scanned.isNotEmpty() && overwrite == null, tr("保存至哪个卡槽？"), { scanned = "" }) {
        Hint("IMEI $scanned")
        slots.take(count).forEachIndexed { i, slot ->
            ArrowPreference(title = slotTitle(i, zero), summary = slot.summary, onClick = {
                if (slot.imei.isNotEmpty() && slot.imei != scanned) overwrite = slot else fill(slot.key)
            })
        }
        TextButton(tr("取消"), { scanned = "" }, Modifier.fillMaxWidth())
    }
    overwrite?.let { slot ->
        Confirm(true, tr("替换已有 IMEI？"), "${slot.imei} → $scanned", tr("替换"), { overwrite = null }) {
            fill(slot.key)
        }
    }
    val warning = tr("将解除相关绑定并清除关联资料的卡槽和 IMEI，保留卡片和载体。")
    Confirm(deleting, tr("删除设备"), warning, tr("删除"), { deleting = false }) {
        ui.saveDevices(book.removeDevice(seed.key), close)
    }
    Confirm(reducing, tr("减少卡槽"), tr("将从末尾移除 {0} 个卡槽。", removedCount) + warning,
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
        LinkedHint(seed.key, true)
        if (target != seed.slotKey || eid != seed.eid || name != seed.name) {
            runCatching { book.put(seed.copy(eid=eid,name=name.trim(),slotKey=target)) }.getOrNull()?.let { proposed ->
                ImpactList(book,proposed)
            }
        }
        if (seed.key in book.carriers) TextButton(tr("删除载体"), { deleting = true }, Modifier.fillMaxWidth().padding(bottom = 12.dp))
        Buttons(tr("取消"), tr("保存"), close, !Repo.writing) {
            when {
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
    if (!Devices.book.managed) { LaunchedEffect(Unit) { ui.back() }; return }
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
    val warnings = importing.count { !validImei(it.imei) || !validCheckDigit(it.imei) ||
        (it.eid.isNotBlank() && !validEidChecksum(it.eid)) }
    val notice = if (warnings == 0) "" else "\n" + tr("有 {0} 行编号未通过校验，仍可导入。", warnings)
    val changes = if (importing.isEmpty()) emptyList() else runCatching { book.impact(book.merge(importing), Repo.cards) }.getOrDefault(emptyList())
    Confirm(importing.isNotEmpty(), tr("导入设备？"), tr("共 {0} 个卡槽，其中 {1} 个已有记录。同名行合并为一台设备。", importing.size, updated) + notice + changes.joinToString("\n",prefix="\n"), tr("导入"),
        { pending = emptyList() }) {
        if (Repo.writing) return@Confirm
        runCatching { Devices.book.merge(importing) }.onSuccess { ui.saveDevices(it) }
            .onFailure { ui.toast(tr("该 EID 已绑定其他 IMEI")) }
    }
}
