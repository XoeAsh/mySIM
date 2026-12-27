package top.isld.mysim

import android.content.res.AssetManager
import android.graphics.BitmapFactory
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import java.util.Base64
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import top.yukonga.miuix.kmp.basic.InputField
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.squircle.squircleClip
import top.yukonga.miuix.kmp.theme.MiuixTheme

private fun AssetManager.logoBytes(item: LogoPreset) =
    open("operator_logos/${item.file}").use { it.readBytes() }

fun AssetManager.encodedLogo(item: LogoPreset) =
    runCatching { Base64.getEncoder().encodeToString(logoBytes(item)) }.getOrNull()

@Composable
fun rememberLogoIndex(assets: AssetManager) = produceState<List<LogoPreset>?>(null, assets) {
    value = withContext(Dispatchers.IO) {
        assets.open("operator_logos.tsv").bufferedReader().useLines { LogoIndex.read(it) }
    }
}

@Composable
fun LogoPage(iso: String, carrier: String, defaultTarget: Boolean = false) {
    val ui = LocalUi.current
    val assets = LocalContext.current.assets
    val scope = rememberCoroutineScope()
    var query by rememberSaveable { mutableStateOf("") }
    var picking by remember { mutableStateOf(false) }
    val index by rememberLogoIndex(assets)
    val matches = remember(index, query, iso, carrier) { LogoIndex.search(index.orEmpty(), query, iso, carrier) }
    val rows = remember(matches) { matches.chunked(4) }
    fun pick(item: LogoPreset) {
        if (picking) return
        picking = true
        scope.launch {
            val data = withContext(Dispatchers.IO) {
                assets.encodedLogo(item)
            }
            if (data.isNullOrEmpty()) {
                picking = false
                ui.toast("图标读取失败")
            } else {
                if (defaultTarget) Settings.defaultLogo(data) else ui.pickedLogo = data
                ui.back()
            }
        }
    }
    ListPage("运营商 Logo", ui::back) {
        item("search") {
            val focus = LocalFocusManager.current
            InputField(query, { query = it }, { focus.clearFocus() }, false, {},
                Modifier.fillMaxWidth().padding(horizontal = 12.dp).padding(bottom = 12.dp),
                label = "搜索运营商、国家或地区")
            Hint(when {
                index == null -> "正在加载预设…"
                matches.isEmpty() -> "未找到图标，试试其他名称或从相册选择"
                else -> if (defaultTarget) "${matches.size} 个图标 · 选择后设为默认图标" else "${matches.size} 个图标 · 选择后仅替换 Logo"
            })
        }
        items(rows, key = { it.first().file }) { row ->
            Row(Modifier.fillMaxWidth().padding(horizontal = 10.dp).padding(bottom = 8.dp)) {
                row.forEach { item ->
                    Column(Modifier.weight(1f).squircleClip(14.dp).clickable { pick(item) }.padding(4.dp),
                        horizontalAlignment = Alignment.CenterHorizontally) {
                        val icon by produceState<androidx.compose.ui.graphics.ImageBitmap?>(null, item.file) {
                            value = withContext(Dispatchers.IO) {
                                val bytes = assets.logoBytes(item)
                                BitmapFactory.decodeByteArray(bytes, 0, bytes.size)?.asImageBitmap()
                            }
                        }
                        val size = Modifier.size(52.dp).squircleClip(12.dp)
                        icon?.let { Image(it, null, size) } ?: Spacer(size)
                        Text(item.name, Modifier.fillMaxWidth().padding(top = 6.dp), style = MiuixTheme.textStyles.footnote1,
                            textAlign = TextAlign.Center, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        Text(item.regionLabel, Modifier.fillMaxWidth(), style = MiuixTheme.textStyles.footnote1,
                            color = MiuixTheme.colorScheme.onSurfaceVariantSummary, textAlign = TextAlign.Center, maxLines = 1,
                            overflow = TextOverflow.Ellipsis)
                    }
                }
                if (row.size < 4) Spacer(Modifier.weight((4 - row.size).toFloat()))
            }
        }
    }
}
