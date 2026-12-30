package top.isld.mysim

import android.app.Application
import android.content.Context
import android.content.SharedPreferences
import android.util.AtomicFile
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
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
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject

class App : Application() {
    override fun onCreate() { super.onCreate(); Settings.init(this); CalendarSync.init(this); Repo.init(this) }
}

/** 主线程提交快照，后台逐次写入 SQLite。旧版本的 JSON 仅用于首次迁移。 */
object Repo {
    private lateinit var app: Application
    private lateinit var file: AtomicFile
    internal val context get() = app
    private lateinit var store: WalletStore
    internal var library by mutableStateOf(Library())
        private set
    var revision by mutableLongStateOf(0L)
        private set
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    var writing by mutableStateOf(false)
        private set
    private var readOnly = false
    private val loaded = kotlinx.coroutines.CompletableDeferred<Unit>()
    suspend fun awaitReady() = loaded.await()
    fun refreshWhenReady(widgetsOnly: Boolean = false, ids: IntArray? = null, done: () -> Unit) {
        scope.launch {
            try {
                loaded.await()
                if (widgetsOnly) updateWidgets(ids) else refresh()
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
        store = WalletStore(app)
        file = AtomicFile(File(app.filesDir, "wallet.json"))
        scope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching { RootSimReader.clear(app) }
                runCatching {
                    store.load() ?: load().let { (cards, bad, devices) ->
                        val state = WalletState(cards, devices, damaged = bad)
                        if (bad.isEmpty() && file.baseFile.exists()) store.commit(state, emptyList())
                        state
                    }
                }
            }
            result.onSuccess { (good, devices, data, bad) ->
                library = data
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
            runCatching { AutoBackup.schedule() }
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
            val devices = decodeBook(stored)
            return Triple(good.map(devices::resolve), bad, devices)
        }
        val devices = Devices.legacy(app, root["eidMove"]?.jsonObject).register(good)
        return Triple(good.map(devices::imported), bad, devices)
    }

    private var lastWidgetState: List<Any>? = null
    fun refresh() {
        today = LocalDate.now()
        val display = app.resources.configuration
        val state = listOf(revision, today, Language.locale, display.uiMode, display.densityDpi)
        if (ready && lastWidgetState != state) {
            updateWidgets()
            lastWidgetState = state
        }
        if (canSync && !writing && library.fresh(today) != library) saveLibrary(library.fresh(today)) {}
        if (ready && !readOnly) {
            Reminder.refresh(app)
            if (broken.isEmpty()) CalendarSync.refresh(cards)
        }
    }
    internal fun updateWidgets(ids: IntArray? = null) {
        if (!ready) return
        try {
            ExpiryWidget.refresh(app, cards, LocalDate.now(), ids)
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
    fun remove(id: String, done: (Boolean) -> Unit) = discard(setOf(id), done)
    private fun discard(ids: Set<String>, done: (Boolean) -> Unit) {
        val removed = if (!library.recycle) emptyList() else cards.filter { it.id in ids }.map { Removed(it, today) }
        write(cards.filterNot { it.id in ids }, done, data = library.copy(trash = library.trash.filterNot { it.card.id in ids } + removed))
    }
    internal fun saveLibrary(data: Library, done: (Boolean) -> Unit) = write(cards, done, data = data)
    internal fun restoreRemoved(item: Removed, done: (Boolean) -> Unit) {
        if (item !in library.trash || find(item.card.id) != null) { done(false); return }
        val card = item.card
        val recovered = book.recoverDeleted(card, today)
        write(cards + recovered, done, data = library.copy(trash = library.trash - item))
    }
    internal fun replace(state: WalletState, preferences: Preferences? = null, portable: Portable? = null, done: (Boolean) -> Unit) {
        if (!canSync) { done(false); return }
        write(state.cards, done, state.devices, state.library, stamp = false, preferences = preferences, portable = portable)
    }
    internal fun snapshot() = WalletState(cards, book, library.fresh(today))
    fun add(list: List<Card>, done: (Boolean) -> Unit) {
        val devices = book.register(list)
        write(cards + list.map(devices::imported), done, devices)
    }
    fun batch(ids: Set<String>, archive: Boolean, done: (Boolean) -> Unit) {
        if (ids.isEmpty() || cards.count { it.id in ids && it.archived == null } != ids.size) { done(false); return }
        if (archive) write(batchChanges(cards, ids, true, today), done) else discard(ids, done)
    }
    fun removeDemo(done: (Boolean) -> Unit) = write(cards.filterNot { it.isDemo }, done)

    internal fun applyDeviceMode(plan: ModePlan, done: (Boolean) -> Unit) {
        if (!canSync || plan.initial != snapshot()) { done(false); return }
        write(plan.state.cards, done, plan.state.devices, plan.state.library, stamp = false)
    }

    internal fun mergeDevices(original: DeviceBook, plan: DeviceMerge, done: (Boolean) -> Unit) {
        if (!canSync || book != original) { done(false); return }
        write(cards.map(plan::relink), done, plan.book)
    }

    internal fun updateDevices(devices: DeviceBook, done: (Boolean) -> Unit) {
        if (!canSync) { done(false); return }
        val updated = cards.map { book.relink(it, devices) }
        write(updated, done, devices)
    }

    private fun write(requested: List<Card>, done: (Boolean) -> Unit, devices: DeviceBook = book,
                      data: Library = library, stamp: Boolean = true, preferences: Preferences? = null, portable: Portable? = null) {
        if (writing || readOnly || !ready) { done(false); return }
        val old = cards
        val index = old.associateBy { it.id }
        val now = System.currentTimeMillis()
        val next = requested.map { input ->
            val c = devices.resolve(input)
            if (stamp && c != index[c.id]) c.copy(modified = now) else c
        }
        val fresh = data.fresh(today)
        writing = true
        scope.launch {
            val saved = withContext(Dispatchers.IO) {
                runCatching {
                    next.forEach(Backup::check)
                    require(next.distinctBy { it.id }.size == next.size)
                    fresh.check()
                    val state = WalletState(next, devices, fresh, broken)
                    val editor = portable?.prepare(state, Settings.prefs)
                    store.commit(state, old)
                    editor?.apply()
                }.isSuccess
            }
            writing = false
            if (saved) {
                book = devices
                cards = next
                val remaining = (next + fresh.trash.map { it.card }).map { it.id }.toSet()
                val deleted = (old + library.trash.map { it.card }).filter { it.id !in remaining }
                if (deleted.isNotEmpty()) Settings.prefs.edit().apply { deleted.forEach { remove("codes." + it.id) } }.apply()
                library = fresh
                revision++
                Settings.changed()
                if (portable != null) {
                    Protection.passed = emptySet()
                    runCatching { AutoBackup.resetAfterRestore() }
                }
                if (preferences != null) Options.restore(preferences)
                refresh()
            }
            done(saved)
        }
    }
}

object Settings {
    internal lateinit var prefs: SharedPreferences
        private set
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
        Options.init(prefs)
        Protection.init()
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
        changed()
        Repo.refresh()
    }
    fun theme(value: ThemeOptions) {
        if (theme == value) return
        theme = value
        value.save(prefs)
        changed()
    }
    fun changed() { dirty = true; prefs.edit().putBoolean("changed", true).putBoolean("auto-dirty", true).apply() }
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
        changed()
        Repo.refresh()
    }
    fun hour(v: Int) { hour = v; prefs.edit().putInt("hour", v).apply(); changed(); Repo.refresh() }
    fun showNumbers(v: Boolean) { changed(); showNumbers = v; prefs.edit().putBoolean("numbers", v).apply(); Repo.updateWidgets() }
    fun rootSim(v: Boolean) { changed(); rootSim = v; prefs.edit().putBoolean("rootSimDb", v).apply() }
    fun secure(v: Boolean) { changed(); secure = v; prefs.edit().putBoolean("secure", v).apply(); Repo.updateWidgets() }
}
