package top.isld.mysim

import androidx.compose.runtime.*
import java.net.HttpURLConnection
import java.net.URL
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import top.yukonga.miuix.kmp.preference.ArrowPreference

internal fun newerRelease(tag: String, current: String): Boolean {
    fun parts(s: String): List<Int> {
        require(Regex("""[vV]?\d+\.\d+\.\d+""").matches(s))
        return s.trimStart('v', 'V').split('.').map(String::toInt)
    }
    val comparison = parts(tag).zip(parts(current.substringBefore('-'))).firstOrNull { it.first != it.second }
    return comparison?.let { it.first > it.second } ?: ('-' in current)
}

internal fun latestRelease(): String {
    val conn = URL("https://github.com/XoeAsh/mySIM/releases/latest").openConnection() as HttpURLConnection
    try {
        conn.readTimeout = 10000
        conn.connectTimeout = 8000
        conn.instanceFollowRedirects = false
        conn.useCaches = false
        conn.setRequestProperty("User-Agent", "mySIM-Android")
        require(conn.responseCode in setOf(301,302,303,307,308))
        val prefix = "https://github.com/XoeAsh/mySIM/releases/tag/"
        val location = requireNotNull(conn.getHeaderField("Location"))
        require(location.startsWith(prefix, ignoreCase = true))
        return location.drop(prefix.length)
    } finally { conn.disconnect() }
}

@Composable
internal fun UpdateCheck(open: () -> Unit) {
    val scope = rememberCoroutineScope()
    var checking by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf("") }
    var found by remember { mutableStateOf("") }
    ArrowPreference(title = tr("检查更新"), enabled = !checking,
        summary = if (checking) tr("检查中…") else status.ifBlank { tr("仅点击时访问 GitHub，不发送卡片资料。") },
        onClick = {
            checking = true
            scope.launch {
                val result = withContext(Dispatchers.IO) { runCatching {
                    val tag = latestRelease()
                    tag to newerRelease(tag, BuildConfig.VERSION_NAME)
                } }
                checking = false
                status = result.fold({ (tag, newer) ->
                    if (newer) { found = tag; tr("发现新版本 {0}", tag) }
                    else tr("暂无更新，最新发布为 {0}", tag)
                }, { tr("检查失败，请稍后重试或查看发布页。") })
            }
        })
    if (status.isNotBlank()) ArrowPreference(title = tr("查看发布页"), onClick = open)
    Confirm(found.isNotEmpty(), tr("发现新版本 {0}", found), tr("前往 GitHub 查看更新说明和安装包。"),
        tr("查看发布页"), { found = "" }, open)
}
