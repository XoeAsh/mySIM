package top.isld.mysim

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import top.yukonga.miuix.kmp.preference.ArrowPreference
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalDensity
import androidx.core.graphics.drawable.toBitmap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import top.yukonga.miuix.kmp.basic.BasicComponent
import top.yukonga.miuix.kmp.basic.ButtonDefaults
import top.yukonga.miuix.kmp.basic.TextButton
import top.yukonga.miuix.kmp.theme.MiuixTheme

internal data class ExternalTool(
    val name: String, val packageName: String, val github: String, val icon: Int, val description: String,
) {
    // 每次点击重新查询。用户从后台卸载或禁用工具时仍能访问对应的项目页。
    fun open(launch: (String) -> Boolean, browse: (String) -> Boolean): Boolean =
        launch(packageName) || browse(github)
}

internal val externalTools = listOf(
    ExternalTool("EasyEUICC", "im.angry.easyeuicc", "https://github.com/moon-cacke/OpenEUICC#readme", R.drawable.tool_easyeuicc,
        "在兼容的可插拔 eSIM 卡上下载和切换配置。"),
    ExternalTool("SIM Air", "com.simair.app", "https://github.com/ken-0819/SIM-Air", R.drawable.tool_sim_air,
        "按卡槽查看、修改或还原 SIM 国家码和运营商名称。"),
)

private fun Context.tryOpen(intent: Intent?): Boolean {
    if (intent == null) return false
    return runCatching { startActivity(intent) }.isSuccess
}

@Composable
fun ToolsPage(padding: PaddingValues) {
    var refresh by remember { mutableIntStateOf(0) }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { refresh++ }
    val context = LocalContext.current
    val ui = LocalUi.current
    var confirming by remember { mutableStateOf(false) }
    fun addWidget() {
        val requested = runCatching {
            val manager = AppWidgetManager.getInstance(context)
            val success = PendingIntent.getBroadcast(context, 0,
                Intent(context, ExpiryWidget::class.java).setAction(ExpiryWidget.PINNED), PendingIntent.FLAG_IMMUTABLE)
            manager.isRequestPinAppWidgetSupported &&
                manager.requestPinAppWidget(ComponentName(context, ExpiryWidget::class.java), null, success)
        }.getOrDefault(false)
        if (requested) ui.toast(tr("已向桌面发送添加请求")) else ui.toast(tr("请长按桌面空白处，在小组件列表中选择 mySIM"))
    }
    Confirm(confirming, tr("添加小组件"), tr("将按当前小组件设置添加到桌面，部分桌面会直接添加。"),
        tr("添加"), { confirming = false }, ::addWidget)
    ListPage(tr("工具"), outer = padding) {
        item {
            Group {
                ArrowPreference(title = tr("小组件设置"), onClick = { ui.open(Route.Panel("widgets")) })
                TextButton(tr("添加小组件"), { confirming = true },
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp),
                    colors = ButtonDefaults.textButtonColorsPrimary())
            }
        }
        item { Toolbox() }
        item {
            Group(tr("外部工具")) {
                externalTools.forEach { ToolEntry(it, refresh) }
            }
        }
    }
}

@Composable
private fun ToolEntry(tool: ExternalTool, refresh: Int) {
    val ui = LocalUi.current
    val context = LocalContext.current
    val pm = context.packageManager
    fun launchIntent() = runCatching { pm.getLaunchIntentForPackage(tool.packageName) }.getOrNull()
    val installed = remember(tool, refresh) { launchIntent() != null }
    val size = with(LocalDensity.current) { 42.dp.roundToPx() }
    // 读取系统合成后的自适应图标，包括本机安装的版本和图标蒙版。
    val localIcon by produceState<ImageBitmap?>(null, refresh, size) {
        value = withContext(Dispatchers.IO) {
            runCatching { pm.getApplicationIcon(tool.packageName).toBitmap(size, size).asImageBitmap() }.getOrNull()
        }
    }
    fun open() {
        val ok = tool.open({ context.tryOpen(launchIntent()) },
            { url -> context.tryOpen(Intent(Intent.ACTION_VIEW, Uri.parse(url))) })
        if (!ok) ui.toast(tr("无法打开工具或 GitHub 页面，请检查浏览器设置"))
    }
    BasicComponent(title = tool.name, summary = tr(tool.description), onClick = ::open,
        startAction = {
            val icon = Modifier.padding(end = 12.dp).size(42.dp)
            val image = localIcon
            if (image != null) Image(image, null, icon)
            else Image(painterResource(tool.icon), null, icon)
        },
        endActions = {
            TextButton(if (installed) tr("打开") else "GitHub", ::open,
                modifier = Modifier.padding(start = 8.dp), minWidth = 68.dp, minHeight = 36.dp,
                insideMargin = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                textStyle = MiuixTheme.textStyles.body2,
                colors = ButtonDefaults.textButtonColorsPrimary())
        })
}
