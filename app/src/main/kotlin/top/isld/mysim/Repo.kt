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
import java.time.LocalDate
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject

class App : Application() {
    override fun onCreate() { super.onCreate(); Repo.init(this); Settings.init(this) }
}

/** 全部卡片保存在应用私有目录的一个 JSON 文件里，整体原子写入。仅在主线程读写。 */
object Repo {
    private lateinit var app: Context
    private lateinit var file: AtomicFile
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
        if (!file.baseFile.exists()) return
        try {
            val good = mutableListOf<Card>(); val bad = mutableListOf<JsonElement>()
            for (item in JSON.parseToJsonElement(file.readFully().decodeToString()).jsonObject["cards"]!!.jsonArray) {
                runCatching { JSON.decodeFromJsonElement(Card.serializer(), item).also(Backup::check) }.onSuccess(good::add).onFailure { bad += item }
            }
            cards = good; broken = bad
            if (bad.isNotEmpty()) problem = "有 ${bad.size} 条记录无法读取，原始数据已保留"
        } catch (_: Exception) {
            val copy = File(app.filesDir, "wallet-damaged-${System.currentTimeMillis()}.json")
            file.baseFile.copyTo(copy)
            problem = "数据文件损坏，原文件已另存为 ${copy.name}"
        }
    }

    fun refresh() { today = LocalDate.now(); Reminder.refresh(app) }
    fun find(id: String) = cards.firstOrNull { it.id == id }

    fun save(card: Card): Boolean {
        val next = if (find(card.id) == null) cards + card else cards.map { if (it.id == card.id) card else it }
        return runCatching { Backup.check(card) }.isSuccess && write(next)
    }
    fun remove(id: String): Boolean = write(cards.filter { it.id != id }).also { if (it) Reminder.forget(app, id) }
    fun add(list: List<Card>): Boolean = write(cards + list)

    private fun write(next: List<Card>): Boolean {
        val root = JsonObject(mapOf(
            "format" to JsonPrimitive("mySIM"), "version" to JsonPrimitive(3),
            "cards" to JsonArray(next.map { JSON.encodeToJsonElement(Card.serializer(), it) } + broken),
        ))
        val out = runCatching { file.startWrite() }.getOrNull() ?: return false
        try { out.write(root.toString().toByteArray()); file.finishWrite(out) } catch (_: Exception) { file.failWrite(out); return false }
        cards = next
        refresh()
        return true
    }
}

object Settings {
    private lateinit var prefs: SharedPreferences
    var mode by mutableIntStateOf(0); private set
    var monet by mutableStateOf(false); private set
    var showNumbers by mutableStateOf(false); private set
    var secure by mutableStateOf(false); private set

    fun init(context: Context) {
        prefs = context.getSharedPreferences("settings", 0)
        mode = prefs.getInt("mode", 0).coerceIn(0, 2)
        monet = prefs.getBoolean("monet", false); showNumbers = prefs.getBoolean("numbers", false); secure = prefs.getBoolean("secure", false)
    }
    fun mode(v: Int) { mode = v; prefs.edit().putInt("mode", v).apply() }
    fun monet(v: Boolean) { monet = v; prefs.edit().putBoolean("monet", v).apply() }
    fun showNumbers(v: Boolean) { showNumbers = v; prefs.edit().putBoolean("numbers", v).apply() }
    fun secure(v: Boolean) { secure = v; prefs.edit().putBoolean("secure", v).apply() }
}
