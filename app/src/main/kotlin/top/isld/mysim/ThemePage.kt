package top.isld.mysim

import android.content.SharedPreferences
import android.os.Build
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.res.colorResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import kotlin.math.roundToInt
import top.yukonga.miuix.kmp.basic.NumberPicker
import top.yukonga.miuix.kmp.basic.Slider
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.overlay.OverlayDialog
import top.yukonga.miuix.kmp.preference.ArrowPreference
import top.yukonga.miuix.kmp.preference.SwitchPreference
import top.yukonga.miuix.kmp.squircle.squircleBorder
import top.yukonga.miuix.kmp.squircle.squircleClip
import top.yukonga.miuix.kmp.theme.ColorSchemeMode
import top.yukonga.miuix.kmp.theme.Colors
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.theme.ThemeColorSpec
import top.yukonga.miuix.kmp.theme.ThemeController
import top.yukonga.miuix.kmp.theme.ThemePaletteStyle

private val accents get() = linkedMapOf(
    tr("默认") to 0, tr("红色") to 0xffe53935.toInt(), tr("粉色") to 0xffec407a.toInt(),
    tr("紫色") to 0xff9c27b0.toInt(), tr("深紫") to 0xff673ab7.toInt(), tr("靛蓝") to 0xff3f51b5.toInt(),
    tr("蓝色") to 0xff3482ff.toInt(), tr("青色") to 0xff00bcd4.toInt(), tr("青绿") to 0xff009688.toInt(),
    tr("绿色") to 0xff43a047.toInt(), tr("黄色") to 0xffffd600.toInt(), tr("琥珀") to 0xffffa000.toInt(),
    tr("橙色") to 0xfff57c00.toInt(), tr("棕色") to 0xff795548.toInt(), tr("蓝灰") to 0xff607d8b.toInt(),
    tr("樱花") to 0xffffa3bc.toInt(),
)

data class ThemeOptions(
    val mode: Int = 0,
    val monet: Boolean = false,
    val accent: Int = 0,
    val palette: ThemePaletteStyle = ThemePaletteStyle.TonalSpot,
    val spec: ThemeColorSpec = ThemeColorSpec.Spec2021,
    val pureBlack: Boolean = false,
    val blur: Boolean = true,
    val scale: Int = 100,
    val floating: Boolean = true,
) {
    val summary get() = listOf(tr("跟随系统"), tr("浅色"), tr("深色"))[mode] + if (monet) " · Monet" else ""

    @Composable
    fun isDark() = if (mode == 0) isSystemInDarkTheme() else mode == 2

    // 主界面和两张预览卡共用调色逻辑，切换主题时无需重建 Activity。
    @Composable
    fun colors(dark: Boolean): Colors {
        val seed = when {
            !monet -> null
            accent != 0 -> Color(accent)
            Build.VERSION.SDK_INT >= 31 -> colorResource(android.R.color.system_accent1_500)
            else -> colorResource(R.color.brand)
        }
        val controller = remember(dark, seed, palette, spec) {
            ThemeController(
                colorSchemeMode = when {
                    seed != null -> if (dark) ColorSchemeMode.MonetDark else ColorSchemeMode.MonetLight
                    dark -> ColorSchemeMode.Dark
                    else -> ColorSchemeMode.Light
                },
                keyColor = seed, paletteStyle = palette, colorSpec = spec, isDark = dark,
            )
        }
        val base = controller.currentColors()
        return if (dark && monet && pureBlack) remember(base) {
            base.copy(background = Color.Black, surface = Color.Black)
        } else base
    }

    fun save(prefs: SharedPreferences) {
        prefs.edit().putInt("mode", mode).putBoolean("monet", monet).putInt("accent", accent)
            .putString("palette", palette.name).putString("spec", spec.name)
            .putBoolean("pureBlack", pureBlack).putBoolean("blur", blur)
            .putInt("scale", scale).putBoolean("floating", floating).apply()
    }

    companion object {
        fun read(prefs: SharedPreferences) = ThemeOptions(
            mode = prefs.getInt("mode", 0).coerceIn(0, 2),
            monet = prefs.getBoolean("monet", false),
            accent = prefs.getInt("accent", 0).takeIf { it in accents.values } ?: 0,
            palette = ThemePaletteStyle.entries.find { it.name == prefs.getString("palette", null) } ?: ThemePaletteStyle.TonalSpot,
            spec = ThemeColorSpec.entries.find { it.name == prefs.getString("spec", null) } ?: ThemeColorSpec.Spec2021,
            pureBlack = prefs.getBoolean("pureBlack", false),
            blur = prefs.getBoolean("blur", true),
            scale = prefs.getInt("scale", 100).coerceIn(80, 110),
            floating = prefs.getBoolean("floating", true),
        )
    }
}

@Composable
fun ThemePage() {
    val ui = LocalUi.current
    val theme = Settings.theme
    val dark = theme.isDark()
    val wide = LocalWindowInfo.current.containerSize.width >= with(LocalDensity.current) { 600.dp.roundToPx() }
    ListPage(tr("主题设置"), ui::back, gap = 8.dp) {
        item {
            Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp).padding(bottom = 12.dp).selectableGroup(),
                horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                for (night in listOf(false, true)) {
                    ModePreview(night, night == dark, wide, Modifier.weight(1f)) {
                        Settings.theme(theme.copy(mode = if (night) 2 else 1))
                    }
                }
            }
        }
        item {
            Group {
                SwitchPreference(title = tr("跟随系统"), checked = theme.mode == 0, onCheckedChange = { follow ->
                    Settings.theme(theme.copy(mode = if (follow) 0 else if (dark) 2 else 1))
                })
                SwitchPreference(title = tr("启用 Monet 颜色"), checked = theme.monet,
                    onCheckedChange = { Settings.theme(theme.copy(monet = it)) })
                AnimatedVisibility(visible = theme.monet) {
                    Column {
                        val seeds = accents.values.toList()
                        Choice(tr("强调色"), accents.keys.toList(), seeds.indexOf(theme.accent)) {
                            Settings.theme(theme.copy(accent = seeds[it]))
                        }
                        val palettes = ThemePaletteStyle.entries
                        Choice(tr("色彩风格"), palettes.map { it.name }, theme.palette.ordinal) {
                            Settings.theme(theme.copy(palette = palettes[it]))
                        }
                        val specs = ThemeColorSpec.entries
                        Choice(tr("色彩标准"), specs.map { it.name.removePrefix("Spec") }, theme.spec.ordinal) {
                            Settings.theme(theme.copy(spec = specs[it]))
                        }
                        SwitchPreference(title = tr("纯黑背景"), summary = tr("深色模式下使用纯黑背景"),
                            checked = theme.pureBlack, onCheckedChange = { Settings.theme(theme.copy(pureBlack = it)) })
                    }
                }
            }
        }
        item {
            Group(tr("界面")) {
                if (Build.VERSION.SDK_INT >= 33) SwitchPreference(title = tr("模糊"), summary = tr("启用顶栏和底栏的模糊效果"),
                    checked = theme.blur, onCheckedChange = { Settings.theme(theme.copy(blur = it)) })
                ScalePreference(theme.scale) { Settings.theme(theme.copy(scale = it)) }
            }
            Group(tr("导航")) {
                Choice(tr("底栏样式"), listOf(tr("标准"), tr("悬浮")), if (theme.floating) 1 else 0) {
                    Settings.theme(theme.copy(floating = it == 1))
                }
            }
        }
    }
}

@Composable
private fun ScalePreference(percent: Int, setScale: (Int) -> Unit) {
    var value by remember(percent) { mutableFloatStateOf(percent / 100f) }
    var dialog by remember { mutableStateOf(false) }
    ArrowPreference(title = tr("界面缩放"), summary = tr("调整全局显示比例"),
        endActions = {
            Text("${(value * 100).roundToInt()}%", color = MiuixTheme.colorScheme.onSurfaceVariantActions,
                style = MiuixTheme.textStyles.body2)
        },
        onClick = { dialog = true }, holdDownState = dialog,
        bottomAction = {
            Slider(value = value, onValueChange = { value = it }, valueRange = 0.8f..1.1f,
                onValueChangeFinished = { setScale((value * 100).roundToInt()) },
                showKeyPoints = true, keyPoints = listOf(0.8f, 0.9f, 1f, 1.1f), magnetThreshold = 0.01f)
        })
    OverlayDialog(show = dialog, title = tr("界面缩放"), onDismissRequest = { dialog = false }) {
        var picked by remember(percent) { mutableIntStateOf(percent) }
        Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
            NumberPicker(picked, { picked = it }, Modifier.fillMaxWidth(), range = 80..110, label = { "$it%" })
            Buttons(tr("取消"), tr("确定"), { dialog = false }) { dialog = false; setScale(picked) }
        }
    }
}

@Composable
private fun ModePreview(dark: Boolean, selected: Boolean, wide: Boolean, modifier: Modifier, onClick: () -> Unit) {
    val accent = MiuixTheme.colorScheme.primary
    val theme = Settings.theme
    val colors = if (theme.monet) theme.colors(dark) else null
    val gradient = remember { Brush.verticalGradient(listOf(Color(0xff406eff), Color(0xff55b9fa))) }
    Column(modifier.squircleClip(26.dp).selectable(selected = selected, role = Role.RadioButton, onClick = onClick)) {
        Canvas(Modifier.fillMaxWidth().squircleBorder(3.dp, if (selected) accent else Color.Transparent, 26.dp)
            .padding(6.dp).aspectRatio(if (wide) 2f else 1f).squircleClip(20.dp)) {
            if (colors == null) drawRect(gradient) else drawRect(colors.background)
            val w = size.width * if (wide) 0.76f else 0.86f
            val h = size.height * 0.26f
            val x = (size.width - w) / 2
            repeat(2) { row ->
                val y = size.height * (0.215f + 0.31f * row)
                val panel = when {
                    colors == null -> (if (dark) Color.Black else Color.White).copy(alpha = 0.22f)
                    row == 0 -> colors.secondaryContainerVariant
                    else -> colors.surfaceContainer
                }
                val ink = when {
                    colors == null -> if (dark) Color.White.copy(alpha = 0.4f) else Color(0x992452ab)
                    row == 0 -> colors.onSecondaryContainerVariant
                    else -> colors.onSurfaceContainer
                }
                drawRoundRect(panel, Offset(x, y), Size(w, h), CornerRadius(h / 4))
                repeat(2) { line ->
                    drawRoundRect(ink, Offset(x + 0.11f * w, y + h * (0.3f + line * 0.27f)),
                        Size(w * if (line == 0) 0.78f else 0.54f, h * 0.13f), CornerRadius(h * 0.065f))
                }
            }
        }
        Text(if (dark) tr("深色") else tr("浅色"), Modifier.fillMaxWidth().padding(top = 8.dp, bottom = 6.dp),
            style = MiuixTheme.textStyles.body2, fontWeight = FontWeight.Medium, textAlign = TextAlign.Center,
            color = if (selected) accent else MiuixTheme.colorScheme.onSurfaceSecondary)
    }
}
