package top.isld.mysim

import android.app.Application
import android.content.Context
import android.content.SharedPreferences
import android.util.AtomicFile
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.LocalDate
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject

class App : Application() {
    override fun onCreate() { super.onCreate(); Settings.init(this); CalendarSync.init(this); Repo.init(this) }
}

/** 全部卡片保存在应用私有目录的一个 JSON 文件里，整体原子写入。主线程提交快照，后台按顺序写入。 */
object Repo {
    private lateinit var app: Application
    private lateinit var file: AtomicFile
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    var writing by mutableStateOf(false)
        private set
    private var readOnly = false
    private val loaded = kotlinx.coroutines.CompletableDeferred<Unit>()
    fun refreshWhenReady(widgetsOnly: Boolean = false, done: () -> Unit) {
        scope.launch {
            try {
                loaded.await()
                if (widgetsOnly) updateWidgets() else refresh()
            } finally { done() }
        }
    }
    var ready by mutableStateOf(false)
        private set
    val damagedCount get() = broken.size
    /** 无法识别的记录原样保留并写回，不丢数据。 */
    private var broken: List<JsonElement> = emptyList()

    internal var book by mutableStateOf(DeviceBook())
        private set
    var cards by mutableStateOf(emptyList<Card>())
        private set
    var today: LocalDate by mutableStateOf(LocalDate.now())
        private set
    var problem by mutableStateOf<String?>(null)
        private set

    fun init(context: Application) {
        app = context
        file = AtomicFile(File(app.filesDir, "wallet.json"))
        scope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching { RootSimReader.clear(app) }
                runCatching { load() }
            }
            result.onSuccess { (good, bad, devices) ->
                Settings.migrateLead(good)
                book = devices
                cards = good
                broken = bad
                if (bad.isNotEmpty()) problem = tr("有 {0} 条记录无法读取，原始数据已保留", bad.size)
            }.onFailure {
                readOnly = true
                problem = tr("无法读取数据文件，已停止写入以保护原件。请保留应用数据。")
            }
            ready = true
            loaded.complete(Unit)
            refresh()
        }
    }

    private fun load(): Triple<List<Card>, List<JsonElement>, DeviceBook> {
        if (!file.baseFile.exists() && !File(file.baseFile.path + ".bak").exists()) {
            val demo = if (BuildConfig.BUILD_TYPE == "preview") {
                val prefs = app.getSharedPreferences("demo", 0)
                val date = prefs.getLong("day", LocalDate.now().toEpochDay())
                prefs.edit().putLong("day", date).apply()
                demoCards(LocalDate.ofEpochDay(date))
            } else emptyList()
            return Triple(demo, emptyList(), Devices.legacy(app, null))
        }
        val good = mutableListOf<Card>()
        val bad = mutableListOf<JsonElement>()
        val ids = mutableSetOf<String>()
        val root = JSON.parseToJsonElement(file.readFully().decodeToString()).jsonObject
        val version = root["version"].toString().toInt()
        require(version in 3..Backup.VERSION)
        for (item in root["cards"]!!.jsonArray) {
            runCatching {
                val card = Backup.decodeCard(item.jsonObject, version)
                Backup.check(card)
                require(ids.add(card.id))
                card
            }.onSuccess(good::add).onFailure { bad += item }
        }
        val stored = root["devices"]
        if (stored != null) {
            val devices = JSON.decodeFromJsonElement(DeviceBook.serializer(), stored)
            return Triple(good.map(devices::resolve), bad, devices)
        }
        val devices = Devices.legacy(app, root["eidMove"]?.jsonObject).register(good)
        return Triple(good.map(devices::imported), bad, devices)
    }

    fun refresh() {
        today = LocalDate.now()
        updateWidgets()
        if (ready && !readOnly) {
            Reminder.refresh(app)
            if (broken.isEmpty()) CalendarSync.refresh(cards)
        }
    }
    internal fun updateWidgets() {
        if (!ready) return
        try {
            ExpiryWidget.refresh(app, cards, LocalDate.now())
        } catch (e: RuntimeException) {
            // 桌面服务故障不能中断卡片保存、通知和日历同步。
            android.util.Log.w("ExpiryWidget", "Update failed: ${e.javaClass.simpleName}")
        }
    }
    val canSync get() = ready && !readOnly && broken.isEmpty()
    fun find(id: String) = cards.firstOrNull { it.id == id }

    fun save(card: Card, done: (Boolean) -> Unit) = saveWithDevices(card, book, done)

    internal fun saveWithDevices(card: Card, devices: DeviceBook, done: (Boolean) -> Unit) {
        val next = if (find(card.id) == null) cards + card else cards.map { if (it.id == card.id) card else it }
        write(next, done, devices)
    }
    fun remove(id: String, done: (Boolean) -> Unit) = write(cards.filter { it.id != id }, done)
    fun add(list: List<Card>, done: (Boolean) -> Unit) {
        val devices = book.register(list)
        write(cards + list.map(devices::imported), done, devices)
    }
    fun batch(ids: Set<String>, archive: Boolean, done: (Boolean) -> Unit) {
        if (ids.isEmpty() || cards.count { it.id in ids && it.archived == null } != ids.size) { done(false); return }
        write(batchChanges(cards, ids, archive, today), done)
    }
    fun removeDemo(done: (Boolean) -> Unit) = write(cards.filterNot { it.isDemo }, done)

    internal fun updateDevices(devices: DeviceBook, done: (Boolean) -> Unit) {
        if (!canSync) { done(false); return }
        val updated = cards.map { c ->
            when {
                c.archived != null -> c.detachDevice()
                c.esimKey in book.carriers && c.esimKey !in devices.carriers ->
                    if (c.type == ESIM) c.selectCarrier(null) else c.copy(eid = "", esimKey = "")
                c.deviceKey in book.slots && c.deviceKey !in devices.slots -> c.selectSlot(null)
                else -> c
            }
        }
        write(updated, done, devices)
    }

    private fun write(requested: List<Card>, done: (Boolean) -> Unit, devices: DeviceBook = book) {
        if (writing || readOnly || !ready) { done(false); return }
        val next = requested.map(devices::resolve)
        writing = true
        scope.launch {
            val saved = withContext(Dispatchers.IO) {
                runCatching {
                    next.forEach(Backup::check)
                    require(next.distinctBy { it.id }.size == next.size)
                    val root = mutableMapOf<String, JsonElement>(
                        "format" to JsonPrimitive("mySIM"), "version" to JsonPrimitive(Backup.versionFor(next)),
                        "cards" to JsonArray(next.map { JSON.encodeToJsonElement(Card.serializer(), it) } + broken),
                    )
                    root["devices"] = JSON.encodeToJsonElement(DeviceBook.serializer(), devices)
                    val bytes = JsonObject(root).toString().toByteArray()
                    val out = file.startWrite()
                    try { out.write(bytes); file.finishWrite(out) }
                    catch (e: Exception) { file.failWrite(out); throw e }
                }.isSuccess
            }
            writing = false
            if (saved) {
                book = devices
                cards = next
                Settings.changed()
                refresh()
            }
            done(saved)
        }
    }
}

object Settings {
    private lateinit var prefs: SharedPreferences
    var theme by mutableStateOf(ThemeOptions()); private set
    var showNumbers by mutableStateOf(false); private set
    var backup by mutableStateOf(""); private set
    var dirty by mutableStateOf(false); private set
    var lead by mutableIntStateOf(Milestone.DEFAULT_LEAD); private set
    var hour by mutableIntStateOf(9); private set
    var rootSim by mutableStateOf(false); private set
    var secure by mutableStateOf(false); private set

    fun init(context: Context) {
        prefs = context.getSharedPreferences("settings", 0)
        Language.option = prefs.getInt("language", 0).coerceIn(0, 3)
        backup = prefs.getString("lastBackup", "").orEmpty()
        dirty = prefs.getBoolean("changed", false)
        hour = prefs.getInt("hour", 9).coerceIn(0, 23)
        theme = ThemeOptions.read(prefs)
        showNumbers = prefs.getBoolean("numbers", false)
        rootSim = prefs.getBoolean("rootSimDb", false)
        secure = prefs.getBoolean("secure", false)
    }
    fun language(value: Int) {
        Language.option = value
        prefs.edit().putInt("language", value).apply()
        Repo.refresh()
    }
    fun theme(value: ThemeOptions) {
        if (theme == value) return
        theme = value
        value.save(prefs)
    }
    fun changed() { dirty = true; prefs.edit().putBoolean("changed", true).apply() }
    fun backedUp(value: String, modified: Boolean) {
        backup = value; dirty = modified
        prefs.edit().putString("lastBackup", value).putBoolean("changed", modified).apply()
    }
    fun migrateLead(cards: List<Card>) {
        val stored = prefs.getInt("lead", Int.MIN_VALUE)
        lead = if (stored in Milestone.leads) stored else Milestone.initialLead(cards).also {
            prefs.edit().putInt("lead", it).apply()
        }
    }
    fun lead(v: Int) {
        require(v in Milestone.leads)
        lead = v
        prefs.edit().putInt("lead", v).apply()
        Repo.refresh()
    }
    fun hour(v: Int) { hour = v; prefs.edit().putInt("hour", v).apply(); Repo.refresh() }
    fun showNumbers(v: Boolean) { showNumbers = v; prefs.edit().putBoolean("numbers", v).apply(); Repo.updateWidgets() }
    fun rootSim(v: Boolean) { rootSim = v; prefs.edit().putBoolean("rootSimDb", v).apply() }
    fun secure(v: Boolean) { secure = v; prefs.edit().putBoolean("secure", v).apply(); Repo.updateWidgets() }
}
