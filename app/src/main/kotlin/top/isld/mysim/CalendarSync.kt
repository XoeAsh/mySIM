package top.isld.mysim

import android.Manifest.permission.READ_CALENDAR
import android.Manifest.permission.WRITE_CALENDAR
import android.content.ContentProviderOperation
import android.content.ContentValues
import android.content.Context
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.provider.CalendarContract
import android.provider.CalendarContract.Calendars
import android.provider.CalendarContract.Events
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import kotlinx.coroutines.*
import java.util.UUID
import top.yukonga.miuix.kmp.basic.TextButton
import top.yukonga.miuix.kmp.preference.ArrowPreference

internal data class ExpiryEvent(val card: String, val title: String, val start: Long) {
    val end get() = start + 86400000L
}

internal fun expiryEvents(cards: List<Card>) = cards.mapNotNull { c ->
    val day = c.expiry ?: return@mapNotNull null
    if (c.archived != null || !c.calendarSync || c.isDemo) return@mapNotNull null
    ExpiryEvent(c.id, tr("{0} · 到期", c.title), day.toEpochDay() * 86400000L)
}

internal data class CalendarTarget(val id: Long, val label: String)

internal object CalendarSync {
    private lateinit var app: Context
    private lateinit var prefs: SharedPreferences
    private lateinit var prefix: String
    private val worker = CoroutineScope(SupervisorJob() + Dispatchers.IO.limitedParallelism(1))
    private var generation = 0
    var id by mutableStateOf<Long?>(null); private set
    var label by mutableStateOf(""); private set
    var error by mutableStateOf(false); private set
    var busy by mutableStateOf(false); private set

    fun init(c: Context) {
        app = c.applicationContext
        prefs = app.getSharedPreferences("expiry_calendar", Context.MODE_PRIVATE)
        val owner = prefs.getString("owner", null) ?: UUID.randomUUID().toString().also {
            prefs.edit().putString("owner", it).apply()
        }
        prefix = "mysim://expiry/$owner/"
        id = prefs.getLong("calendar", -1L).takeIf { it >= 0 }
        label = prefs.getString("label", "").orEmpty()
    }

    fun permitted() = listOf(READ_CALENDAR, WRITE_CALENDAR).all {
        app.checkSelfPermission(it) == PackageManager.PERMISSION_GRANTED
    }

    fun calendars(): List<CalendarTarget> {
        return checkNotNull(app.contentResolver.query(Calendars.CONTENT_URI,
            arrayOf(Calendars._ID, Calendars.CALENDAR_DISPLAY_NAME, Calendars.ACCOUNT_NAME),
            "${Calendars.CALENDAR_ACCESS_LEVEL} >= ? AND ${Calendars.VISIBLE}=1",
            arrayOf(Calendars.CAL_ACCESS_EDITOR.toString()), null)).use { cursor ->
            buildList {
                while (cursor.moveToNext()) {
                    val name = cursor.getString(1) ?: cursor.getString(2) ?: tr("日历")
                    add(CalendarTarget(cursor.getLong(0), name))
                }
            }
        }
    }

    fun choose(target: CalendarTarget?) {
        id = target?.id
        label = target?.label.orEmpty()
        prefs.edit().putLong("calendar", id ?: -1L).putString("label", label)
            .putBoolean("cleanup", target == null).apply()
        refresh(Repo.cards)
    }

    fun refresh(cards: List<Card>) {
        val target = id
        if (target == null && !prefs.getBoolean("cleanup", false)) return
        val token = ++generation
        if (!permitted()) { error = true; busy = false; return }
        busy = true
        val wanted = if (target == null) emptyList() else expiryEvents(cards)
        worker.launch {
            val ok = runCatching { reconcile(target, wanted) }.isSuccess
            withContext(Dispatchers.Main) {
                if (token == generation) {
                    if (ok && target == null) prefs.edit().remove("cleanup").apply()
                    error = !ok
                    busy = false
                }
            }
        }
    }

    /** 只处理当前安装创建的事件。先核对目标日历，避免权限变化时误删。 */
    private fun reconcile(target: Long?, desired: List<ExpiryEvent>) {
        if (target != null) check(calendars().any { it.id == target })
        val resolver = app.contentResolver
        val pending = desired.associateBy { prefix + it.card }.toMutableMap()
        val operations = arrayListOf<ContentProviderOperation>()
        val fields = arrayOf(Events._ID, Events.CUSTOM_APP_URI, Events.CALENDAR_ID, Events.TITLE,
            Events.DTSTART, Events.DTEND, Events.ALL_DAY)
        val where = "${Events.CUSTOM_APP_PACKAGE}=? AND ${Events.DELETED}=0"
        checkNotNull(resolver.query(Events.CONTENT_URI, fields, where, arrayOf(app.packageName), null)).use { c ->
            while (c.moveToNext()) {
                val key = c.getString(1)?.takeIf { it.startsWith(prefix) } ?: continue
                val event = if (c.getLong(2) == target) pending.remove(key) else null
                val own = "${Events._ID}=? AND ${Events.CUSTOM_APP_PACKAGE}=? AND ${Events.CUSTOM_APP_URI}=?"
                val args = arrayOf(c.getLong(0).toString(), app.packageName, key)
                if (event == null) {
                    operations += ContentProviderOperation.newDelete(Events.CONTENT_URI).withSelection(own, args).build()
                } else if (event.title != c.getString(3) || event.start != c.getLong(4) ||
                    event.end != c.getLong(5) || c.getInt(6) != 1) {
                    operations += ContentProviderOperation.newUpdate(Events.CONTENT_URI).withSelection(own, args)
                        .withValues(values(event)).build()
                }
            }
        }
        pending.forEach { (key, event) ->
            operations += ContentProviderOperation.newInsert(Events.CONTENT_URI)
                .withValues(values(event)).withValue(Events.CALENDAR_ID, target)
                .withValue(Events.CUSTOM_APP_PACKAGE, app.packageName)
                .withValue(Events.CUSTOM_APP_URI, key).build()
        }
        operations.chunked(80).forEach { resolver.applyBatch(CalendarContract.AUTHORITY, ArrayList(it)) }
    }

    private fun values(event: ExpiryEvent) = ContentValues().apply {
        put(Events.TITLE, event.title)
        put(Events.DTSTART, event.start)
        put(Events.DTEND, event.end)
        put(Events.EVENT_TIMEZONE, "UTC")
        put(Events.ALL_DAY, 1)
    }
}

@Composable
fun CalendarSetting() {
    val ui = LocalUi.current
    val scope = rememberCoroutineScope()
    var choose by remember { mutableStateOf(false) }
    var targets by remember { mutableStateOf(emptyList<CalendarTarget>()) }
    fun show() {
        if (!Repo.canSync) { ui.toast(tr("请先检查卡片数据再同步")); return }
        scope.launch {
            targets = withContext(Dispatchers.IO) { runCatching { CalendarSync.calendars() }.getOrDefault(emptyList()) }
            choose = true
        }
    }
    val permissions = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        if (CalendarSync.permitted()) show() else ui.toast(tr("未获得日历权限"))
    }
    ArrowPreference(title = tr("到期同步到系统日历"), summary = when {
        CalendarSync.busy -> tr("同步中…")
        CalendarSync.error -> tr("同步失败，请检查日历权限或重新选择")
        CalendarSync.id != null -> CalendarSync.label
        else -> tr("关闭")
    }, onClick = {
        if (CalendarSync.permitted()) show() else permissions.launch(arrayOf(READ_CALENDAR, WRITE_CALENDAR))
    })
    Sheet(choose, tr("选择系统日历"), { choose = false }) {
        Hint(tr("选定后将卡片标题和到期日写为全天事件。所选日历可能同步到云端。可在编辑页排除单张卡片，预览示例不参与同步。"))
        if (targets.isEmpty()) Hint(tr("没有可写入的日历"))
        targets.forEach { cal ->
            ArrowPreference(title = cal.label, summary = if (cal.id == CalendarSync.id) tr("已选择，点按重新同步") else null,
                onClick = { choose = false; CalendarSync.choose(cal) })
        }
        if (CalendarSync.id != null || CalendarSync.error) {
            TextButton(tr("关闭并清理本应用写入的事件"), { choose = false; CalendarSync.choose(null) }, Modifier.fillMaxWidth())
        }
    }
}
