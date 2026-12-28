package top.isld.mysim

import android.content.Context
import android.os.Build
import java.util.UUID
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

internal data class Device(
    val imei: String, val name: String, val eid: String = "",
    val key: String = imei.ifEmpty { "local:" + UUID.randomUUID() },
) {
    val label get() = name.ifBlank { tr("未命名设备") }
    override fun toString() = "Device(redacted)"

    // 原有记录只存 EID 和名称。第三行只用于补填了 IMEI 的本机设备。
    fun encode() = eid + "\n" + name + if (key != imei && (imei.isNotEmpty() || validImei(key))) "\n" + imei else ""
    companion object {
        fun decode(key: String, value: String): Device {
            val fields = value.split('\n', limit = 3)
            val imei = fields.getOrNull(2) ?: key.takeIf(::validImei).orEmpty()
            return Device(imei, fields.getOrElse(1) { "" }, fields.first(), key)
        }
    }
}

internal class DeviceBook(val entries: Map<String, Device> = emptyMap()) {
    val byImei = entries.values.filter { it.imei.isNotEmpty() }.associateBy { it.imei }
    private val byEid = entries.values.filter { it.eid.isNotBlank() }.associateBy { it.eid }
    init {
        require(entries.all { (key, d) ->
            val identified = validImei(d.imei) && (validImei(key) || key.startsWith("local:"))
            val local = d.imei.isEmpty() && (key.startsWith("local:") || validImei(key)) && d.name.isNotBlank()
            key == d.key && (identified || local) && d.name.length <= 64 && (d.eid.isEmpty() || validEid(d.eid))
        })
        require(byImei.size == entries.values.count { it.imei.isNotEmpty() })
        require(byEid.size == entries.values.count { it.eid.isNotEmpty() }) { tr("该 EID 已绑定其他 IMEI") }
    }
    fun bound(card: Card) = if (card.type == ESIM) byEid[card.eid.trim()] else null

    fun device(card: Card) = bound(card) ?: entries[card.deviceKey] ?: byImei[card.imei]
    fun resolve(card: Card): Card {
        val device = device(card) ?: return card
        return card.selectDevice(device)
    }
    fun name(card: Card) = device(card)?.label ?: if (validImei(card.imei)) tr("未命名设备") else ""
    fun keyFor(imei: String): String = byImei[imei]?.key
        ?: imei.takeIf { it.isNotEmpty() && it !in entries }
        ?: ("local:" + UUID.randomUUID())

    fun register(cards: List<Card>): DeviceBook {
        val missing = cards.asSequence().map { resolve(it).imei }.filter { validImei(it) && it !in byImei }
            .distinct().map { Device(it, "", key = keyFor(it)) }.toList()
        return if (missing.isEmpty()) this else merge(missing)
    }
    fun merge(add: List<Device>, remove: String? = null): DeviceBook {
        require(add.distinctBy { it.key }.size == add.size)
        val next = entries.toMutableMap()
        if (remove != null) next.remove(remove)
        for (device in add) {
            require(device.eid.isEmpty() || byEid[device.eid]?.key.let { it == null || it == device.key || it == remove }) {
                tr("该 EID 已绑定其他 IMEI")
            }
            next[device.key] = device
        }
        return DeviceBook(next)
    }

    fun source(eid: String) = byEid[eid]

    fun move(eid: String, target: String): DeviceBook {
        require(validEid(eid) && validImei(target))
        val dest = byImei.getValue(target)
        require(dest.eid.isEmpty() || dest.eid == eid)
        val source = byEid[eid]
        val next = entries.toMutableMap()
        if (source != null) next[source.key] = source.copy(eid = "")
        next[dest.key] = dest.copy(eid = eid)
        return DeviceBook(next)
    }

    fun candidates(rows: List<SimDetails>, cards: List<Card>, model: String, legacy: Map<String, String>): List<Device> {
        val active = rows.filter { it.enabled && it.slot >= 0 && validImei(it.imei) }
        val system = active.map { it.imei to it.eid }
        val saved = cards.map { resolve(it).imei to if (it.type == ESIM) it.eid else "" }
        return (system + saved).filter { validImei(it.first) }.groupBy({ it.first }, { it.second }).map { (id, _) ->
            val known = byImei[id]
            val slot = active.filter { it.imei == id }.map { it.slot }.distinct().singleOrNull()
            val eid = known?.eid?.takeIf { it.isNotEmpty() }
                ?: active.filter { it.imei == id }.map { it.eid }.filter(::validEid).distinct().singleOrNull()
                    ?.takeIf { it !in byEid }.orEmpty()
            val name = known?.name.orEmpty().ifBlank { legacy[eid].orEmpty() }.ifBlank {
                if (slot == null) "" else tr("{0}（卡槽{1}）", model.take(48), slot + 1)
            }
            Device(id, name, eid, keyFor(id))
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
            if (data !is String || (!validImei(key) && !key.startsWith("local:"))) return@mapNotNull null
            key to Device.decode(key, data)
        }.toMap()
        book = DeviceBook(rows)
    }

    fun register(cards: List<Card>) {
        val next = book.register(cards)
        if (next !== book) persist(next, null)
    }

    fun save(next: DeviceBook) {
        val current = Repo.cards.map(book::resolve)
        persist(next, null)
        Repo.syncDeviceLinks(current)
    }

    // 卡包原子写入后再提交绑定。若进程在两次写入之间退出，下次启动重放一次。
    fun finishMove(move: EidMove) {
        if (prefs.getString("last_move", null) == move.token) return
        val dest = book.byImei[move.imei]
        if (dest != null && dest.eid.isNotEmpty() && dest.eid != move.eid) return
        val ready = if (dest == null) book.merge(listOf(Device(move.imei, "", key = book.keyFor(move.imei)))) else book
        persist(ready.move(move.eid, move.imei), move.token)
    }

    private fun persist(next: DeviceBook, token: String?) {
        val edit = prefs.edit()
        if (token != null) edit.putString("last_move", token)
        (book.entries.keys - next.entries.keys).forEach { edit.remove(it) }
        next.entries.forEach { (id, d) -> edit.putString(id, d.encode()) }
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
            require(validImei(id) && cells[1].isNotBlank())
            val eid = cells.getOrNull(2).orEmpty().ifBlank { existing.byImei[id]?.eid.orEmpty() }
            rows.add(Device(id, cells[1], eid, existing.keyFor(id)))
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
        Field(tr("IMEI · 可空"), id, 24, type = KeyboardType.Number) { id = it.filterNot(Char::isWhitespace) }
        ImeiImport { id = it }
        Field(tr("设备名"), name, 64) { name = it }
        Field(tr("绑定 EID · 可空"), eid, 40, type = KeyboardType.Number) { eid = it.filterNot(Char::isWhitespace) }
        Hint(tr("IMEI 可稍后补充。绑定 EID 后，可在卡片中选择对应的设备。"))
        if (existing) TextButton(tr("删除设备"), { remove = seed; close() }, Modifier.fillMaxWidth())
        Buttons(tr("取消"), tr("保存"), close) {
            if (Repo.writing) return@Buttons
            val book = Devices.book
            val old = seed?.key?.takeIf { existing }
            val row = if (old != null) Device(id, name.trim(), eid, old)
                else Device(id, name.trim(), eid, book.keyFor(id))
            when {
                id.isNotEmpty() && !validImei(id) -> ui.toast(tr("IMEI 需为 15 位数字"))
                id.isEmpty() && name.isBlank() -> ui.toast(tr("请填写设备名"))
                eid.isNotEmpty() && !validEid(eid) -> ui.toast(tr("EID 需为 32 位数字"))
                book.byImei[id]?.key?.let { it != old } == true -> ui.toast(tr("此 IMEI 已保存，请编辑已有设备"))
                else -> runCatching { book.merge(listOf(row), old) }.onFailure {
                    ui.toast(tr("该 EID 已绑定其他 IMEI"))
                }.onSuccess { Devices.save(it); saved(row); close() }
            }
        }
    }
    val deleting = remove
    Confirm(deleting != null, tr("删除设备？"), tr("仅移除设备名和绑定，卡片资料保持不变。"), tr("删除"), { remove = null }) {
        deleting?.takeUnless { Repo.writing }?.let { Devices.save(Devices.book.merge(emptyList(), it.key)) }
    }
}

@Composable
internal fun DevicePicker(card: Card, select: (Device?) -> Unit) {
    var show by remember { mutableStateOf(false) }
    var editing by remember { mutableStateOf<Device?>(null) }
    val book = Devices.book
    val bound = book.bound(card)
    val ui = LocalUi.current
    val eid = if (card.type == ESIM) card.eid else ""
    val name = book.name(card)
    Group {
        if (book.device(card) != null) ImeiLink(card)
        ArrowPreference(title = tr("从设备库选择"), summary = name.ifBlank { null }, onClick = { show = true })
    }
    if (validImei(card.imei) && card.imei !in book.byImei) Hint(tr("保存卡片时将添加「未命名设备」，可在设备管理中改名。"))
    Sheet(show, tr("选择设备"), { show = false }) {
        val choices = if (bound == null) book.entries.values else listOf(bound)
        choices.forEach { device ->
            ArrowPreference(title = device.label, summary = if (device.imei.isBlank()) tr("未填写 IMEI") else "IMEI ····${device.imei.takeLast(4)}", onClick = {
                select(device); show = false
            })
        }
        if (bound == null && book.device(card) != null) {
            ArrowPreference(title = tr("取消设备关联"), onClick = { select(null); show = false })
        }
        if (bound != null) Hint(tr("此 EID 已绑定设备，换设备请使用迁移 EID。"))
        if (bound == null && card.imei !in book.byImei) ArrowPreference(title = tr("添加设备"), onClick = {
            show = false
            editing = Device(card.imei, Devices.pending[eid].orEmpty())
        })
        TextButton(tr("管理设备"), { show = false; ui.open(Route.Devices) }, Modifier.fillMaxWidth())
    }
    DeviceEditor(editing, false, { editing = null }, select)
}

@Composable
internal fun ImeiLink(card: Card) {
    val ui = LocalUi.current
    val book = Devices.book
    val device = book.device(card)
    if (device != null || validImei(card.imei)) {
        ArrowPreference(title = "IMEI", summary = book.resolve(card).imei.ifEmpty { tr("未填写") },
            onClick = { ui.open(if (device == null) Route.Devices else Route.DeviceSettings(device.key)) })
    }
}

@Composable
fun DevicesPage(focusKey: String = "") {
    val ui = LocalUi.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val book = Devices.book
    var editing by remember(focusKey) { mutableStateOf(book.entries[focusKey]) }
    var existing by remember(focusKey) { mutableStateOf(editing != null) }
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
    ListPage(tr("设备管理"), ui::back) {
        item {
            Group {
                ArrowPreference(title = tr("添加设备"), onClick = { edit(Device("", "")) })
                ImeiImport { imei ->
                    val known = Devices.book.byImei[imei]
                    edit(known ?: Device(imei, ""), known != null)
                }
                MigrateEid()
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
                        candidates = Devices.book.candidates(system.getOrDefault(emptyList()), Repo.cards, model, Devices.pending)
                        loading = false
                        if (candidates.isEmpty()) ui.toast(tr("未读到 IMEI，可手动添加"))
                    }
                }, summary = if (Settings.rootSim) tr("从卡包和系统 SIM 卡读取并去重") else tr("从已保存的卡片提取并去重"))
                ArrowPreference(title = tr("导入设备列表"), summary = tr("CSV 或 TXT，每行填写 IMEI,设备名,可选 EID"),
                    onClick = { file.launch(arrayOf("*/*")) })
            }
            Hint(tr("设备库仅保存在本机。每个 IMEI 可绑定一个 EID。"))
        }
        items(book.entries.values.toList(), key = { it.key }) { device ->
            Group {
                ArrowPreference(title = device.label,
                    summary = (if (device.imei.isEmpty()) tr("未填写 IMEI") else "IMEI ${device.imei}") + if (device.eid.isEmpty()) "" else "\nEID ····${device.eid.takeLast(6)}",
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
                if (device.eid.isEmpty()) device.label else "EID ····${device.eid.takeLast(6)}"
            }, onClick = { candidates = emptyList(); edit(device, device.imei in book.byImei) })
        }
    }
    DeviceEditor(editing, existing, { editing = null }) {}
    val importing = pending
    val updated = importing.count { it.imei in book.byImei }
    Confirm(importing.isNotEmpty(), tr("导入设备？"), tr("共 {0} 台，其中 {1} 台已有记录。", importing.size, updated), tr("导入"),
        { pending = emptyList() }) {
        if (Repo.writing) return@Confirm
        runCatching { Devices.book.merge(importing) }.onSuccess(Devices::save)
            .onFailure { ui.toast(tr("该 EID 已绑定其他 IMEI")) }
    }
}
