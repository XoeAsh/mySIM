package top.isld.mysim

import android.content.Context
import android.content.SharedPreferences
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.fillMaxWidth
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

internal data class Device(val imei: String, val name: String, val eid: String = "") {
    override fun toString() = "Device(redacted)"
}

internal class DeviceBook(val entries: Map<String, Device> = emptyMap()) {
    private val byEid = entries.values.filter { it.eid.isNotBlank() }.associateBy { it.eid }
    init {
        require(entries.all { (key, d) -> key == d.imei && validImei(key) && d.name.isNotBlank() &&
            d.name.length <= 64 && (d.eid.isEmpty() || validEid(d.eid)) })
        require(byEid.size == entries.values.count { it.eid.isNotEmpty() }) { tr("该 EID 已绑定其他 IMEI") }
    }
    fun bound(card: Card) = if (card.type == ESIM) byEid[card.eid.trim()] else null
    fun effective(card: Card) = bound(card)?.imei ?: card.imei
    fun name(card: Card) = entries[effective(card)]?.name ?: tr("未知设备")
    fun resolve(card: Card) = bound(card)?.let { card.copy(imei = it.imei) } ?: card
    fun merge(add: List<Device>, remove: String? = null): DeviceBook {
        require(add.distinctBy { it.imei }.size == add.size)
        val next = entries.toMutableMap()
        if (remove != null) next.remove(remove)
        for (device in add) {
            require(device.eid.isEmpty() || byEid[device.eid]?.imei.let { it == null || it == device.imei || it == remove }) {
                tr("该 EID 已绑定其他 IMEI")
            }
            next[device.imei] = device
        }
        return DeviceBook(next)
    }
}

internal object Devices {
    private lateinit var prefs: SharedPreferences
    private lateinit var legacy: SharedPreferences
    var book by mutableStateOf(DeviceBook())
        private set
    var pending by mutableStateOf<Map<String, String>>(emptyMap())
        private set

    fun init(c: Context) {
        prefs = c.getSharedPreferences("imei_devices", Context.MODE_PRIVATE)
        legacy = c.getSharedPreferences("eid_devices", Context.MODE_PRIVATE)
        pending = legacy.all.mapNotNull { (key, label) ->
            if (validEid(key) && label is String) key to label else null
        }.toMap()
        val rows = prefs.all.mapNotNull { (key, data) ->
            if (data !is String || !validImei(key)) return@mapNotNull null
            key to Device(key, data.substringAfter('\n'), data.substringBefore('\n'))
        }.toMap()
        book = DeviceBook(rows)
    }

    fun save(next: DeviceBook) {
        val edit = prefs.edit()
        (book.entries.keys - next.entries.keys).forEach { edit.remove(it) }
        next.entries.forEach { (id, d) -> edit.putString(id, d.eid + "\n" + d.name) }
        edit.apply()
        book = next
        val migrated = next.entries.values.map { it.eid }.filter { it in pending }
        if (migrated.isNotEmpty()) {
            val old = legacy.edit()
            migrated.forEach { old.remove(it) }
            old.apply()
            pending = pending - migrated.toSet()
        }
    }

    fun parse(text: String, existing: DeviceBook = DeviceBook()): List<Device> {
        require(text.length <= 128 * 1024)
        val rows = mutableListOf<Device>()
        text.removePrefix("\uFEFF").lineSequence().filter { it.isNotBlank() }.forEachIndexed { i, line ->
            val cells = line.trim().split(',', '，', '\t', limit = 3).map { it.trim().removeSurrounding("\"").trim() }
            if (i == 0 && cells.first().equals("imei", true)) return@forEachIndexed
            require(cells.size >= 2)
            val id = cells[0]
            val eid = cells.getOrNull(2).orEmpty().ifBlank { existing.entries[id]?.eid.orEmpty() }
            rows.add(Device(id, cells[1], eid))
        }
        require(rows.isNotEmpty())
        existing.merge(rows)
        return rows
    }
}

@Composable
private fun DeviceEditor(seed: Device?, existing: Boolean, close: () -> Unit, saved: (Device) -> Unit) {
    var id by remember(seed) { mutableStateOf(seed?.imei.orEmpty()) }
    var name by remember(seed) { mutableStateOf(seed?.name.orEmpty()) }
    var eid by remember(seed) { mutableStateOf(seed?.eid.orEmpty()) }
    var remove by remember { mutableStateOf<Device?>(null) }
    val ui = LocalUi.current
    Sheet(seed != null, tr("设备资料"), close) {
        Field("IMEI", id, 24, type = KeyboardType.Number) { id = it.filterNot(Char::isWhitespace) }
        Field(tr("设备名"), name, 64) { name = it }
        Field(tr("绑定 EID · 可空"), eid, 40, type = KeyboardType.Number) { eid = it.filterNot(Char::isWhitespace) }
        Hint(tr("绑定后，相同 EID 的 eSIM 将自动使用该 IMEI。清空 EID 可解除绑定。"))
        if (existing) TextButton(tr("删除设备"), { remove = seed; close() }, Modifier.fillMaxWidth())
        Buttons(tr("取消"), tr("保存"), close) {
            val book = Devices.book
            val old = seed?.imei?.takeIf { existing }
            val row = Device(id, name.trim(), eid)
            when {
                !validImei(id) -> ui.toast(tr("IMEI 需为 15 位数字"))
                name.isBlank() -> ui.toast(tr("请填写设备名"))
                eid.isNotEmpty() && !validEid(eid) -> ui.toast(tr("EID 需为 32 位数字"))
                id != old && id in book.entries -> ui.toast(tr("此 IMEI 已保存，请编辑已有设备"))
                else -> runCatching { book.merge(listOf(row), old) }.onFailure {
                    ui.toast(tr("该 EID 已绑定其他 IMEI"))
                }.onSuccess { Devices.save(it); saved(row); close() }
            }
        }
    }
    val deleting = remove
    Confirm(deleting != null, tr("删除设备？"), tr("仅移除设备名和绑定，卡片资料保持不变。"), tr("删除"), { remove = null }) {
        deleting?.let { Devices.save(Devices.book.merge(emptyList(), it.imei)) }
    }
}

@Composable
internal fun DevicePicker(card: Card, select: (Device) -> Unit) {
    var show by remember { mutableStateOf(false) }
    var editing by remember { mutableStateOf<Device?>(null) }
    val book = Devices.book
    val bound = book.bound(card)
    val ui = LocalUi.current
    val eid = if (card.type == ESIM) card.eid else ""
    Group {
        if (bound != null) Info("IMEI", bound.imei)
        ArrowPreference(title = book.name(card), summary = if (bound != null) tr("已按 EID 绑定 · 管理设备")
            else tr("从设备库选择"), onClick = { if (bound == null) show = true else ui.open(Route.Devices) })
    }
    Sheet(show, tr("IMEI 设备库"), { show = false }) {
        book.entries.values.forEach { device ->
            ArrowPreference(title = device.name, summary = "IMEI ····${device.imei.takeLast(4)}", onClick = {
                select(device); show = false
            })
        }
        ArrowPreference(title = tr("添加设备"), onClick = {
            show = false
            editing = Device(card.imei, Devices.pending[eid].orEmpty(), eid.takeIf(::validEid).orEmpty())
        })
        TextButton(tr("管理设备"), { show = false; ui.open(Route.Devices) }, Modifier.fillMaxWidth())
    }
    DeviceEditor(editing, false, { editing = null }, select)
}


@Composable
fun DevicesPage() {
    val ui = LocalUi.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val book = Devices.book
    var editing by remember { mutableStateOf<Device?>(null) }
    var existing by remember { mutableStateOf(false) }
    var loading by remember { mutableStateOf(false) }
    var candidates by remember { mutableStateOf(emptyList<Device>()) }
    var pending by remember { mutableStateOf(emptyList<Device>()) }
    fun edit(device: Device, saved: Boolean = false) {
        existing = saved
        editing = device
    }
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
    ListPage(tr("IMEI 设备库"), ui::back) {
        item {
            Group {
                ArrowPreference(title = tr("添加设备"), onClick = { edit(Device("", "")) })
                ArrowPreference(title = tr("从卡片导入设备"), enabled = !loading, onClick = {
                    loading = true
                    scope.launch {
                        val system = if (Settings.rootSim) withContext(Dispatchers.IO) {
                            runCatching { SimReader.readRoot(context).map { it.imei to it.eid } }
                        } else Result.success(emptyList())
                        system.exceptionOrNull()?.let {
                            if ((it as? RootSimReader.Failure)?.denied == true) Settings.rootSim(false)
                            ui.toast(it.message ?: tr("读取失败"))
                        }
                        val saved = Repo.cards.map { book.effective(it) to if (it.type == ESIM) it.eid else "" }
                        candidates = (system.getOrDefault(emptyList()) + saved)
                            .filter { validImei(it.first) }.groupBy({ it.first }, { it.second }).map { (id, ids) ->
                                val known = book.entries[id]
                                val eid = known?.eid?.takeIf { it.isNotBlank() }
                                    ?: ids.filter(::validEid).distinct().singleOrNull().orEmpty()
                                Device(id, known?.name ?: Devices.pending[eid].orEmpty(), eid)
                            }
                        loading = false
                        if (candidates.isEmpty()) ui.toast(tr("未读到 IMEI，可手动添加"))
                    }
                }, summary = if (Settings.rootSim) tr("从卡包和系统 SIM 卡读取并去重") else tr("从已保存的卡片提取并去重"))
                ArrowPreference(title = tr("导入设备列表"), summary = tr("CSV 或 TXT，每行填写 IMEI,设备名,可选 EID"),
                    onClick = { file.launch(arrayOf("*/*")) })
            }
            Hint(tr("设备库仅保存在本机。每个 IMEI 可绑定一个 EID。"))
        }
        items(book.entries.values.toList(), key = { it.imei }) { device ->
            Group {
                ArrowPreference(title = device.name,
                    summary = "IMEI ${device.imei}" + if (device.eid.isEmpty()) "" else "\nEID ····${device.eid.takeLast(6)}",
                    onClick = { edit(device, true) })
            }
        }
        items(Devices.pending.keys.toList(), key = { it }) { eid ->
            val name = Devices.pending[eid].orEmpty()
            Group { ArrowPreference(title = name, summary = tr("待补充 IMEI · EID 尾号 {0}", eid.takeLast(6)),
                onClick = { edit(Device("", name, eid)) }) }
        }
    }
    Sheet(candidates.isNotEmpty(), tr("选择设备"), { candidates = emptyList() }) {
        candidates.forEach { device ->
            ArrowPreference(title = "IMEI ${device.imei}", summary = device.name.ifBlank {
                if (device.eid.isEmpty()) tr("未知设备") else "EID ····${device.eid.takeLast(6)}"
            }, onClick = { candidates = emptyList(); edit(device, device.imei in book.entries) })
        }
    }
    DeviceEditor(editing, existing, { editing = null }) {}
    val importing = pending
    val updated = importing.count { it.imei in book.entries }
    Confirm(importing.isNotEmpty(), tr("导入设备？"), tr("共 {0} 台，其中 {1} 台已有记录。", importing.size, updated), tr("导入"),
        { pending = emptyList() }) {
        runCatching { Devices.book.merge(importing) }.onSuccess(Devices::save)
            .onFailure { ui.toast(tr("该 EID 已绑定其他 IMEI")) }
    }
}
