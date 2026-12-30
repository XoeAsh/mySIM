package top.isld.mysim

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.DocumentsContract
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalContext
import java.time.LocalDateTime
import java.time.ZoneId
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Mutex
import top.yukonga.miuix.kmp.preference.ArrowPreference
import top.yukonga.miuix.kmp.preference.SwitchPreference

class ScheduledBackup : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val token = goAsync()
        AutoBackup.run(false) { token.finish() }
    }
}

internal fun nextBackup(now:LocalDateTime, period:Int):LocalDateTime = when(period) {
    1 -> now.plusDays(1)
    2 -> now.plusWeeks(1)
    3 -> now.plusMonths(1)
    else -> error("Unknown backup period")
}

internal object AutoBackup {
    private val lock = Mutex()
    private val scope = CoroutineScope(Dispatchers.Main.immediate + SupervisorJob())
    private val prefs get() = Settings.prefs
    var busy by mutableStateOf(false)
    var status by mutableStateOf("")
    var nextAt by mutableLongStateOf(0L)
        private set
    var lastSuccess by mutableStateOf("")
        private set
    private const val secret = "auto-secret"
    val directory get() = prefs.getString("auto-dir",null)
    fun resetAfterRestore() {
        lastSuccess = ""
        status = ""
        schedule(true)
    }
    fun interval() = prefs.getInt("auto-period",0)
    fun password(value: String) {
        prefs.edit().putString(secret,LocalSecrets.seal(secret,value)).apply()
        Settings.changed()
    }
    fun schedule(restart: Boolean = false, retry: Boolean = false) {
        if (lastSuccess.isBlank()) {
            val previous = prefs.getString("auto-status","").orEmpty()
            lastSuccess = prefs.getString("auto-success",null) ?: previous.takeIf {
                runCatching { LocalDateTime.parse(it) }.isSuccess
            }.orEmpty()
            if (lastSuccess.isNotBlank()) prefs.edit().putString("auto-success",lastSuccess).apply()
        }
        val c = Repo.context
        val am = c.getSystemService(AlarmManager::class.java)
        val pi = PendingIntent.getBroadcast(c,600,Intent(c,ScheduledBackup::class.java),PendingIntent.FLAG_IMMUTABLE)
        val period = interval()
        if (period == 0 || directory == null) {
            am.cancel(pi)
            nextAt = 0
            prefs.edit().remove("auto-next").apply()
            return
        }
        val now = LocalDateTime.now()
        val next = (if (retry) now.plusHours(1) else nextBackup(now,period))
            .atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
        val due = if (restart) next else prefs.getLong("auto-next",next)
        nextAt = due
        prefs.edit().putLong("auto-next",due).apply()
        am.set(AlarmManager.RTC,due,pi)
    }
    fun run(force: Boolean, done: (Boolean) -> Unit) {
        if (!lock.tryLock()) { done(false); return }
        busy = true
        scope.launch {
            var ok = false
            try {
                Repo.awaitReady()
                if (!force && (interval()==0 || !prefs.getBoolean("auto-dirty", true) && prefs.getBoolean("auto-changes",true))) { ok=true; return@launch }
                require(Repo.canSync && !Repo.writing)
                val data = currentTransfer(true)
                val rev = Repo.revision
                val tree = Uri.parse(requireNotNull(directory))
                val keep = prefs.getInt("auto-keep",5)
                val sealed = requireNotNull(prefs.getString(secret,null))
                val time = LocalDateTime.now().withNano(0).toString()
                withContext(Dispatchers.IO) {
                    val pass = LocalSecrets.read(secret,sealed)
                    val text = Backup.pack(data,pass)
                    val ctx = Repo.context
                    val cr = ctx.contentResolver
                    val base = DocumentsContract.buildDocumentUriUsingTree(tree,DocumentsContract.getTreeDocumentId(tree))
                    val uri = requireNotNull(DocumentsContract.createDocument(cr,base,"application/json",
                        "mySIM-${BuildConfig.BUILD_TYPE}-${time.replace(':','-')}.json"))
                    try {
                        requireNotNull(cr.openOutputStream(uri,"wt")).use { it.write(text.toByteArray()) }
                        val copy = Images.read(ctx,uri).decodeToString()
                        check(text==copy && Backup.unpack(copy,pass) == data)
                    } catch (ex: Exception) {
                        runCatching { DocumentsContract.deleteDocument(cr,uri) }
                        throw ex
                    }
                    // 只清理此次安装在指定目录主动生成且已校验的文件。
                    val key = "auto-created-$tree"
                    val list = (listOf(uri.toString()) + prefs.getString(key,"").orEmpty().lines()).filter { it.isNotBlank() }.distinct()
                    val failed = list.drop(keep).filterNot { runCatching { DocumentsContract.deleteDocument(cr,Uri.parse(it)) }.getOrDefault(false) }
                    prefs.edit().putString(key,(list.take(keep)+failed).joinToString("\n")).apply()
                }
                val changed = rev != Repo.revision || data.prefs != Options.snapshot() || directory != tree.toString() ||
                    prefs.getString(secret, null) != sealed
                prefs.edit().putBoolean("auto-dirty", changed).apply()
                Settings.backedUp("$time · " + tr("自动加密备份"), changed)
                lastSuccess = time
                prefs.edit().putString("auto-success",time).apply()
                status = time
                ok = true
            } catch (_: Exception) {
                status = tr("备份失败，请检查目录权限、空间和密码")
            } finally {
                if (status.isNotEmpty()) prefs.edit().putString("auto-status",status).apply()
                busy=false
                lock.unlock()
                runCatching { schedule(true,retry=!ok) }
                done(ok)
            }
        }
    }
}

@Composable
internal fun RequireBackupAccess(content: @Composable () -> Unit) {
    val activity = androidx.activity.compose.LocalActivity.current as MainActivity
    val missing = listOf("activation","numbers").filterNot(Protection::allowed)
    val state = androidx.compose.runtime.saveable.rememberSaveableStateHolder()
    if (missing.isEmpty()) state.SaveableStateProvider("auto") { content() }
    else Group {
        ArrowPreference(title=tr("自动加密备份"),summary=tr("验证身份"),onClick={
            activity.verification.ask { Protection.passed = Protection.passed + missing }
        })
    }
}

@Composable
internal fun AutoBackupSettings() {
    val context=LocalContext.current
    val ui=LocalUi.current
    val prefs = Settings.prefs
    var dir by remember { mutableStateOf(AutoBackup.directory) }
    var period by remember { mutableIntStateOf(AutoBackup.interval()) }
    var keep by remember { mutableIntStateOf(prefs.getInt("auto-keep",5)) }
    var changes by remember { mutableStateOf(prefs.getBoolean("auto-changes",true)) }
    var pass by remember { mutableStateOf(false) }
    var configured by remember { mutableStateOf(prefs.contains("auto-secret")) }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri!=null) runCatching {
            context.contentResolver.takePersistableUriPermission(uri,Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
            if (dir != uri.toString()) {
                AutoBackup.status = ""
                prefs.edit().remove("auto-status").apply()
            }
            prefs.edit().putString("auto-dir",uri.toString()).apply()
            dir=uri.toString()
            Settings.changed()
            AutoBackup.schedule(true)
        }.onFailure { ui.toast(tr("无法访问目录")) }
    }
    Group(tr("自动加密备份")) {
        ArrowPreference(title=tr("备份目录"),summary=dir?.let { Uri.parse(it).lastPathSegment } ?: tr("未选择"),
            onClick={ picker.launch(null) })
        ArrowPreference(title=tr("自动备份密码"),summary=if (configured) tr("已配置") else tr("未设置"),onClick={pass=true})
        Choice(tr("备份频率"),listOf(tr("关闭"),tr("每天"),tr("每周"),tr("每月")),period,enabled=dir!=null && configured) {
            period=it; prefs.edit().putInt("auto-period",it).apply(); Settings.changed(); AutoBackup.schedule(true)
        }
        val counts=listOf(3,5,10,20)
        Choice(tr("保留份数"),counts.map(Int::toString),counts.indexOf(keep)) {
            keep=counts[it]; prefs.edit().putInt("auto-keep",keep).apply(); Settings.changed()
        }
        SwitchPreference(checked=changes,onCheckedChange={ changes=it; prefs.edit().putBoolean("auto-changes",it).apply(); Settings.changed() },title=tr("仅在资料变更后备份"))
        Info(tr("上次自动备份成功"),AutoBackup.lastSuccess.replace('T',' ').ifBlank { tr("暂无") })
        if (period!=0 && AutoBackup.nextAt>0L) {
            val next=java.time.Instant.ofEpochMilli(AutoBackup.nextAt).atZone(ZoneId.systemDefault())
            Info(tr("下次计划检查"),next.format(java.time.format.DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm")))
        }
        ArrowPreference(title=tr("立即备份"),enabled=dir!=null && configured && !AutoBackup.busy,
            summary=if (AutoBackup.busy) tr("处理中…") else AutoBackup.status.ifBlank { prefs.getString("auto-status","").orEmpty() }
                .takeUnless { it == AutoBackup.lastSuccess },
            onClick={ AutoBackup.run(true) { ui.toast(if(it) tr("备份已校验") else tr("备份失败")) } })
    }
    Hint(tr("自动备份包含激活资料。密码由本机密钥加密保存，换机恢复仍需原密码。系统省电可能延后执行。"))
    PasswordDialog(pass,tr("自动备份密码"),true,{pass=false},auto=true) {
        runCatching { AutoBackup.password(it); configured=true; Settings.changed() }.onFailure { ui.toast(tr("保存失败")) }
    }
}
