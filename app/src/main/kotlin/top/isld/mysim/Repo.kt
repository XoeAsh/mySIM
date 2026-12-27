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
    override fun onCreate() { super.onCreate(); Settings.init(this); Repo.init(this) }
}

/** 全部卡片保存在应用私有目录的一个 JSON 文件里，整体原子写入。主线程提交快照，后台按顺序写入。 */
object Repo {
    private lateinit var app: Context
    private lateinit var file: AtomicFile
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    var writing by mutableStateOf(false)
        private set
    private var readOnly = false
    private val loaded = kotlinx.coroutines.CompletableDeferred<Unit>()
    fun refreshWhenReady(done: () -> Unit) {
        scope.launch { try { loaded.await(); refresh() } finally { done() } }
    }
    var ready by mutableStateOf(false)
        private set
    val damagedCount get() = broken.size
    /** 无法识别的记录原样保留并写回，不丢数据。 */
    private var broken: List<JsonElement> = emptyList()

    var cards by mutableStateOf(emptyList<Card>())
        private set
    var today: LocalDate by mutableStateOf(LocalDate.now())
        private set
    var problem by mutableStateOf<String?>(null)
        private set

    fun init(context: Context) {
        app = context.applicationContext
        file = AtomicFile(File(app.filesDir, "wallet.json"))
        scope.launch {
            val result = withContext(Dispatchers.IO) { runCatching { load() } }
            result.onSuccess { (good, bad) ->
                cards = good
                broken = bad
                if (bad.isNotEmpty()) problem = "有 ${bad.size} 条记录无法读取，原始数据已保留"
            }.onFailure {
                readOnly = true
                problem = "无法读取数据文件，已停止写入以保护原件。请保留应用数据。"
            }
            ready = true
            loaded.complete(Unit)
            refresh()
        }
    }

    private fun load(): Pair<List<Card>, List<JsonElement>> {
        if (!file.baseFile.exists() && !File(file.baseFile.path + ".bak").exists()) {
            val demo = if (BuildConfig.BUILD_TYPE == "preview") {
                val prefs = app.getSharedPreferences("demo", 0)
                val date = prefs.getLong("day", LocalDate.now().toEpochDay())
                prefs.edit().putLong("day", date).apply()
                demoCards(LocalDate.ofEpochDay(date))
            } else emptyList()
            return demo to emptyList()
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
        return good to bad
    }

    fun refresh() { today = LocalDate.now(); if (ready && !readOnly) Reminder.refresh(app) }
    fun find(id: String) = cards.firstOrNull { it.id == id }

    fun save(card: Card, done: (Boolean) -> Unit) {
        val next = if (find(card.id) == null) cards + card else cards.map { if (it.id == card.id) card else it }
        write(next, done)
    }
    fun remove(id: String, done: (Boolean) -> Unit) = write(cards.filter { it.id != id }, done)
    fun add(list: List<Card>, done: (Boolean) -> Unit) = write(cards + list, done)
    fun removeDemo(done: (Boolean) -> Unit) = write(cards.filterNot { it.isDemo }, done)

    private fun write(next: List<Card>, done: (Boolean) -> Unit) {
        if (writing || readOnly || !ready) { done(false); return }
        writing = true
        scope.launch {
            val saved = withContext(Dispatchers.IO) {
                runCatching {
                    next.forEach(Backup::check)
                    require(next.distinctBy { it.id }.size == next.size)
                    val root = JsonObject(mapOf(
                        "format" to JsonPrimitive("mySIM"), "version" to JsonPrimitive(Backup.versionFor(next)),
                        "cards" to JsonArray(next.map { JSON.encodeToJsonElement(Card.serializer(), it) } + broken),
                    ))
                    val bytes = root.toString().toByteArray()
                    val out = file.startWrite()
                    try { out.write(bytes); file.finishWrite(out) }
                    catch (e: Exception) { file.failWrite(out); throw e }
                }.isSuccess
            }
            writing = false
            if (saved) {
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
    var mode by mutableIntStateOf(0); private set
    var monet by mutableStateOf(false); private set
    var showNumbers by mutableStateOf(false); private set
    var backup by mutableStateOf(""); private set
    var dirty by mutableStateOf(false); private set
    var hideOnLeave by mutableStateOf(true); private set
    var hour by mutableIntStateOf(9); private set
    var secure by mutableStateOf(false); private set
    var defaultLogo by mutableStateOf(""); private set

    fun init(context: Context) {
        prefs = context.getSharedPreferences("settings", 0)
        backup = prefs.getString("lastBackup", "").orEmpty()
        dirty = prefs.getBoolean("changed", false)
        hideOnLeave = prefs.getBoolean("hide", true)
        hour = prefs.getInt("hour", 9).coerceIn(0, 23)
        mode = prefs.getInt("mode", 0).coerceIn(0, 2)
        monet = prefs.getBoolean("monet", false); showNumbers = prefs.getBoolean("numbers", false); secure = prefs.getBoolean("secure", false)
        defaultLogo = prefs.getString("defaultLogo", "").orEmpty()
    }
    fun changed() { dirty = true; prefs.edit().putBoolean("changed", true).apply() }
    fun backedUp(value: String, modified: Boolean) {
        backup = value; dirty = modified
        prefs.edit().putString("lastBackup", value).putBoolean("changed", modified).apply()
    }
    fun hideOnLeave(v: Boolean) { hideOnLeave = v; prefs.edit().putBoolean("hide", v).apply() }
    fun hour(v: Int) { hour = v; prefs.edit().putInt("hour", v).apply(); Repo.refresh() }
    fun mode(v: Int) { mode = v; prefs.edit().putInt("mode", v).apply() }
    fun monet(v: Boolean) { monet = v; prefs.edit().putBoolean("monet", v).apply() }
    fun showNumbers(v: Boolean) { showNumbers = v; prefs.edit().putBoolean("numbers", v).apply() }
    fun secure(v: Boolean) { secure = v; prefs.edit().putBoolean("secure", v).apply() }
    fun defaultLogo(v: String) { defaultLogo = v; prefs.edit().putString("defaultLogo", v).apply() }
}
