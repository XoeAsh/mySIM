package top.isld.mysim

import android.content.Context
import android.content.SharedPreferences
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Column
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

object Devices {
    private lateinit var prefs: SharedPreferences
    var names by mutableStateOf<Map<String, String>>(emptyMap())
        private set

    fun init(c: Context) {
        prefs = c.getSharedPreferences("eid_devices", Context.MODE_PRIVATE)
        names = prefs.all.mapNotNull { (id, label) -> (label as? String)?.let { id to it } }.toMap()
    }

    fun save(add: Map<String, String>, remove: String? = null) {
        val edit = prefs.edit()
        if (remove != null) edit.remove(remove)
        add.forEach { (id, label) -> edit.putString(id, label) }
        edit.apply()
        names = (names - listOfNotNull(remove).toSet()) + add
    }

    fun valid(id: String) = id.matches(Regex("[0-9]{32}"))
    fun parse(text: String): Map<String, String> {
        require(text.length <= 128 * 1024)
        val rows = linkedMapOf<String, String>()
        text.removePrefix("\uFEFF").lineSequence().filter { it.isNotBlank() }.forEachIndexed { i, line ->
            val cells = line.trim().split(',', '，', '\t', limit = 2).map { it.trim().removeSurrounding("\"").trim() }
            if (i == 0 && cells.first().equals("eid", true)) return@forEachIndexed
            require(cells.size == 2 && valid(cells.first()) && cells.last().length in 1..64 && cells.first() !in rows)
            rows[cells.first()] = cells.last()
        }
        require(rows.isNotEmpty())
        return rows
    }
}

@Composable
fun DevicePicker(eid: String, select: (String) -> Unit) {
    var show by remember { mutableStateOf(false) }
    val devices = Devices.names
    val ui = LocalUi.current
    Group {
        ArrowPreference(title = tr("从设备库选择"), summary = devices[eid.trim()] ?: tr("选择已保存的 EID"),
            onClick = { show = true })
    }
    Sheet(show, tr("EID 设备库"), { show = false }) {
        devices.forEach { (id, name) ->
            ArrowPreference(title = name, summary = "EID ····${id.takeLast(6)}", onClick = { select(id); show = false })
        }
        TextButton(tr("管理设备"), { show = false; ui.open(Route.Devices) }, Modifier.fillMaxWidth())
    }
}

@Composable
fun DevicesPage() {
    val ui = LocalUi.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var editing by remember { mutableStateOf<String?>(null) }
    var id by remember { mutableStateOf("") }
    var name by remember { mutableStateOf("") }
    var remove by remember { mutableStateOf<String?>(null) }
    var pending by remember { mutableStateOf<Map<String, String>>(emptyMap()) }
    var choose by remember { mutableStateOf(false) }
    var candidates by remember { mutableStateOf(emptyList<String>()) }
    val devices = Devices.names
    fun edit(key: String, existing: Boolean = false) {
        id = key
        name = devices[key].orEmpty()
        editing = if (existing) key else ""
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
                    Devices.parse(text)
                }.getOrNull()
            }
            if (rows == null) ui.toast(tr("请检查文件，每行填写 32 位 EID 和设备名，用逗号分隔，EID 不能重复"))
            else pending = rows
        }
    }
    ListPage(tr("EID 设备库"), ui::back) {
        item {
            Group {
                ArrowPreference(title = tr("添加设备"), onClick = { edit("") })
                ArrowPreference(title = tr("从卡片导入 EID"), onClick = {
                    scope.launch {
                        val ids = Repo.cards.map { it.eid }
                        val system = if (Settings.rootSim) withContext(Dispatchers.IO) {
                            runCatching { RootSimReader.read(context).map { it.eid } }
                        } else Result.success(emptyList())
                        system.exceptionOrNull()?.let {
                            if ((it as? RootSimReader.Failure)?.denied == true) Settings.rootSim(false)
                            ui.toast(it.message ?: tr("读取失败"))
                        }
                        candidates = (ids + system.getOrDefault(emptyList())).filter(Devices::valid).distinct().filterNot(devices::containsKey)
                        if (candidates.isEmpty()) ui.toast(tr("没有可新增的 EID")) else choose = true
                    }
                }, summary = if (Settings.rootSim) tr("从卡包和系统 SIM 卡读取并去重") else tr("从已保存的卡片提取并去重"))
                ArrowPreference(title = tr("导入设备列表"), summary = tr("CSV 或 TXT，每行填写 EID,设备名"), onClick = { file.launch(arrayOf("*/*")) })
            }
            Hint(tr("设备名保存在本机。修改名称会同时更新关联卡片的显示，删除设备不会清除卡片中的 EID。"))
        }
        items(devices.keys.toList(), key = { it }) { key ->
            Group { ArrowPreference(title = devices.getValue(key), summary = key, onClick = { edit(key, true) }) }
        }
    }
    Sheet(choose, tr("选择 EID"), { choose = false }) {
        candidates.forEach { key -> ArrowPreference(title = key, onClick = { choose = false; edit(key) }) }
    }
    Sheet(editing != null, tr("设备资料"), { editing = null }) {
        Field("EID", id, 40, type = KeyboardType.Number) { id = it.filterNot(Char::isWhitespace) }
        Field(tr("设备名"), name, 64) { name = it }
        if (!editing.isNullOrBlank()) TextButton(tr("删除设备"), { remove = editing; editing = null }, Modifier.fillMaxWidth())
        Buttons(tr("取消"), tr("保存"), { editing = null }) {
            when {
                !Devices.valid(id) -> ui.toast(tr("EID 需为 32 位数字"))
                name.isBlank() -> ui.toast(tr("请填写设备名"))
                id != editing && id in devices -> ui.toast(tr("此 EID 已保存，请编辑已有设备"))
                else -> { Devices.save(mapOf(id to name.trim()), editing?.takeIf { it.isNotBlank() }); editing = null }
            }
        }
    }
    val deleting = remove
    Confirm(deleting != null, tr("删除设备？"), tr("仅删除设备名，关联卡片保持不变。"), tr("删除"), { remove = null }) {
        deleting?.let { Devices.save(emptyMap(), it) }
    }
    val importing = pending
    val updated = importing.keys.count { it in devices }
    Confirm(importing.isNotEmpty(), tr("导入设备？"), tr("共 {0} 台，其中 {1} 台的名称将被更新。", importing.size, updated), tr("导入"),
        { pending = emptyMap() }) { Devices.save(importing) }
}
