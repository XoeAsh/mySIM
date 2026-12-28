package top.isld.mysim

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.graphics.drawable.toBitmap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import top.yukonga.miuix.kmp.basic.MiuixScrollBehavior
import top.yukonga.miuix.kmp.basic.Scaffold
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.blur.layerBackdrop
import top.yukonga.miuix.kmp.glass.GlassCard
import top.yukonga.miuix.kmp.glass.GlassTopAppBar
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.symbol.ChevronBackward
import top.yukonga.miuix.kmp.preference.ArrowPreference
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.utils.overScrollVertical
import top.yukonga.miuix.kmp.utils.scrollEndHaptic

private const val PROJECT = "https://github.com/XoeAsh/mySIM"

@Composable
fun AboutPage() {
    val ui = LocalUi.current
    val uri = LocalUriHandler.current
    fun open(path: String) {
        runCatching { uri.openUri(PROJECT + path) }.onFailure { ui.toast(tr("无法打开链接，请检查浏览器设置")) }
    }
    val state = rememberLazyListState()
    val behavior = MiuixScrollBehavior()
    val backdrop = rememberBlurBackdrop()
    val accent = MiuixTheme.colorScheme.primary
    val resources = LocalResources.current
    val icon = remember(resources) { resources.getDrawable(R.mipmap.logo, null).toBitmap(320, 320).asImageBitmap() }
    fun progress(): Float {
        if (state.firstVisibleItemIndex > 0) return 1f
        val height = state.layoutInfo.visibleItemsInfo.firstOrNull()?.size ?: return 0f
        return (state.firstVisibleItemScrollOffset.toFloat() / height.coerceAtLeast(1)).coerceIn(0f, 1f)
    }

    Scaffold(topBar = {
        GlassTopAppBar(title = tr("关于"), expandable = false, scrollBehavior = behavior, backdrop = backdrop,
            progressiveBlur = true, titleAlpha = { ((progress() - .4f) * 4).coerceIn(0f, 1f) },
            backgroundAlpha = { progress() },
            navigationIcon = { BarButton(MiuixIcons.Symbol.ChevronBackward, tr("返回"), onClick = ui::back) })
    }) { inner ->
        val background = if (backdrop != null) Modifier.layerBackdrop(backdrop) else Modifier
        LazyColumn(state = state, contentPadding = inner, overscrollEffect = null,
            modifier = background.fillMaxSize().scrollEndHaptic()
                .overScrollVertical(onOffsetChanged = { behavior.state.overscrollOffset = it })
                .nestedScroll(behavior.nestedScrollConnection)
                .drawBehind {
                    val alpha = 1f - progress()
                    drawRect(Brush.radialGradient(listOf(accent.copy(alpha = .23f * alpha), Color.Transparent),
                        center = Offset(size.width * .18f, size.height * .18f), radius = size.width * .89f))
                    drawRect(Brush.radialGradient(listOf(Color(0xFF54C9C2).copy(alpha = .18f * alpha), Color.Transparent),
                        center = Offset(size.width * .91f, size.height * .35f), radius = size.width * .86f))
                }) {
            item {
                Column(Modifier.fillMaxWidth().padding(top = 84.dp, bottom = 88.dp).graphicsLayer {
                    val fade = (progress() * 1.7f).coerceAtMost(1f)
                    alpha = 1f - fade
                    scaleX = 1f - .08f * fade
                    scaleY = scaleX
                }, horizontalAlignment = Alignment.CenterHorizontally) {
                    Image(icon, null, Modifier.size(88.dp))
                    Text("mySIM", Modifier.padding(top = 12.dp, bottom = 5.dp), fontWeight = FontWeight.Bold,
                        fontSize = 35.sp, color = MiuixTheme.colorScheme.onBackground)
                    Text("v${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})", fontSize = 14.sp,
                        color = MiuixTheme.colorScheme.onSurfaceVariantSummary)
                }
            }
            item {
                Column(Modifier.fillParentMaxHeight().padding(horizontal = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    GlassCard(Modifier.fillMaxWidth()) {
                        ValuePreference(tr("查看源代码"), "GitHub") { open("") }
                        ArrowPreference(title = tr("使用指南"), onClick = { open("/blob/main/docs/guide.md") })
                        ArrowPreference(title = tr("反馈问题"), onClick = { open("/issues") })
                    }
                    GlassCard(Modifier.fillMaxWidth()) {
                        ValuePreference(tr("项目许可"), "GPL-3.0") { ui.open(Route.License(false)) }
                        ArrowPreference(title = tr("第三方许可"), onClick = { ui.open(Route.License(true)) })
                    }
                    Text("© 2026 XoeAsh", Modifier.padding(top = 8.dp), style = MiuixTheme.textStyles.footnote1,
                        color = MiuixTheme.colorScheme.onSurfaceVariantSummary)
                }
            }
        }
    }
}

@Composable
fun LicensePage(thirdParty: Boolean) {
    val ui = LocalUi.current
    val assets = LocalContext.current.assets
    val file = if (thirdParty) "LICENSE-miuix.txt" else "LICENSE"
    val paragraphs by produceState<List<String>>(emptyList(), file) {
        value = withContext(Dispatchers.IO) {
            assets.open(file).bufferedReader().use { it.readText() }.split("\n\n").map { it.trim() }.filter { it.isNotEmpty() }
        }
    }
    ListPage(if (thirdParty) tr("第三方许可") else tr("项目许可"), ui::back) {
        item {
            Group {
                if (thirdParty) {
                    Info("Apache-2.0", "miuix · AndroidX · ZXing · kotlinx.serialization · libphonenumber")
                    Info("miuix", "© compose-miuix-ui contributors")
                } else Info("mySIM · GPL-3.0", "© 2026 XoeAsh")
            }
        }
        items(paragraphs) { text ->
            SelectionContainer {
                Text(text, Modifier.fillMaxWidth().padding(horizontal = 24.dp).padding(bottom = 14.dp),
                    style = MiuixTheme.textStyles.body2, color = MiuixTheme.colorScheme.onBackground)
            }
        }
    }
}
