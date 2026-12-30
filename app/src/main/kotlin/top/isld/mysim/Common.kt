package top.isld.mysim

import android.icu.lang.UCharacter
import android.icu.lang.UProperty
import androidx.compose.foundation.Image
import top.yukonga.miuix.kmp.overlay.OverlayBottomSheet
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import top.yukonga.miuix.kmp.basic.ScrollBehavior
import top.yukonga.miuix.kmp.blur.rememberLayerBackdrop
import top.yukonga.miuix.kmp.glass.GlassIconButton
import top.yukonga.miuix.kmp.glass.GlassTopAppBar
import top.yukonga.miuix.kmp.symbol.VariableSymbol
import top.yukonga.miuix.kmp.symbol.rememberSymbolPainter
import top.yukonga.miuix.kmp.material.isRuntimeShaderSupported
import top.yukonga.miuix.kmp.utils.overScrollVertical
import top.yukonga.miuix.kmp.blur.LayerBackdrop
import top.yukonga.miuix.kmp.blur.layerBackdrop
import top.yukonga.miuix.kmp.squircle.squircleClip
import java.time.LocalDate
import java.time.YearMonth
import top.yukonga.miuix.kmp.basic.BasicComponent
import top.yukonga.miuix.kmp.basic.ButtonDefaults
import top.yukonga.miuix.kmp.basic.Card as MiuixCard
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.MiuixScrollBehavior
import top.yukonga.miuix.kmp.basic.NumberPicker
import top.yukonga.miuix.kmp.basic.Scaffold
import top.yukonga.miuix.kmp.basic.SmallTitle
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.TextButton
import top.yukonga.miuix.kmp.basic.TextField
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.symbol.ChevronBackward
import androidx.compose.foundation.background
import androidx.compose.ui.draw.scale
import androidx.compose.ui.res.colorResource
import androidx.compose.ui.res.painterResource
import top.yukonga.miuix.kmp.overlay.OverlayDialog
import top.yukonga.miuix.kmp.preference.ArrowPreference
import top.yukonga.miuix.kmp.preference.OverlayDropdownPreference
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.utils.scrollEndHaptic

/** 供玻璃组件取样的背景层；Android 13 以下为空，组件会自行退回不透明样式。 */
@Composable
fun rememberBlurBackdrop(): LayerBackdrop? = if (Settings.theme.blur && isRuntimeShaderSupported()) rememberLayerBackdrop(backgroundColor = MiuixTheme.colorScheme.surface) else null

/** 顶栏按钮：放在 GlassTopAppBar 里，滚动后由 miuix 自动变为液态玻璃。 */
@Composable
fun BarButton(icon: VariableSymbol, label: String, modifier: Modifier = Modifier, active: Boolean = false, onClick: () -> Unit) =
    GlassIconButton(onClick, modifier) { Icon(rememberSymbolPainter(icon), label, tint = if (active) MiuixTheme.colorScheme.primary else MiuixTheme.colorScheme.onBackground) }

/** miuix 标准页面：可折叠大标题 + 磨砂渐变顶栏 + 回弹列表。[gap] 是标题与首个组件的间距，首个组件是小标题时不需要。 */
@Composable
fun ListPage(
    title: String,
    onBack: (() -> Unit)? = null,
    outer: PaddingValues = PaddingValues(),
    gap: Dp = 12.dp,
    bottom: @Composable () -> Unit = {},
    actions: @Composable RowScope.(ScrollBehavior) -> Unit = {},
    content: LazyListScope.() -> Unit,
) {
    val behavior = MiuixScrollBehavior()
    val backdrop = rememberBlurBackdrop()
    Scaffold(bottomBar = bottom, topBar = {
        GlassTopAppBar(
            title = title, scrollBehavior = behavior, backdrop = backdrop, progressiveBlur = true, actions = { actions(behavior) },
            navigationIcon = { if (onBack != null) BarButton(MiuixIcons.Symbol.ChevronBackward, tr("返回"), onClick = onBack) },
        )
    }) { inner -> Box(if (backdrop != null) Modifier.layerBackdrop(backdrop) else Modifier) {
        LazyColumn(
            modifier = Modifier.imePadding().scrollEndHaptic().overScrollVertical(onOffsetChanged = { behavior.state.overscrollOffset = it }).nestedScroll(behavior.nestedScrollConnection).fillMaxHeight(),
            contentPadding = PaddingValues(top = inner.calculateTopPadding() + gap, bottom = maxOf(inner.calculateBottomPadding(), outer.calculateBottomPadding()) + 12.dp),
            overscrollEffect = null,
            content = content,
        )
    } }
}

private val block = Modifier.fillMaxWidth().padding(horizontal = 12.dp).padding(bottom = 12.dp)

@Composable
fun Group(title: String? = null, content: @Composable ColumnScope.() -> Unit) {
    if (title != null) SmallTitle(title)
    MiuixCard(modifier = block, content = content)
}

@Composable
fun Hint(text: String) = Text(
    text, Modifier.padding(horizontal = 28.dp).padding(bottom = 12.dp),
    style = MiuixTheme.textStyles.footnote1, color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
)

@Composable
fun Info(name: String, value: String?) { if (!value.isNullOrBlank()) BasicComponent(title = name, summary = value) }

private fun String.containsWideCharacter() = codePoints().anyMatch { code ->
    when (UCharacter.getIntPropertyValue(code, UProperty.EAST_ASIAN_WIDTH)) {
        UCharacter.EastAsianWidth.WIDE, UCharacter.EastAsianWidth.FULLWIDTH -> true
        else -> false
    }
}

internal fun Card.listTitle(): String {
    if (name.isEmpty() || carrier.isEmpty() || carrier.containsWideCharacter() || name.containsWideCharacter()) return title
    return "$carrier ($name)"
}

// 使用启动图标的原始图层，统一裁切，避免依赖厂商提供的自适应图标蒙版。
@Composable
internal fun AppIcon(size: Dp, modifier: Modifier = Modifier, description: String? = null) {
    Box(modifier.size(size).squircleClip(size * .23f).background(colorResource(R.color.brand))) {
        Image(painterResource(R.drawable.logo_front), description, Modifier.matchParentSize().scale(1.5f))
    }
}

@Composable
fun Logo(data: String) {
    val image = remember(data) { Images.logo(data)?.asImageBitmap() }
    val icon = Modifier.padding(end = 4.dp)
    if (image == null) AppIcon(36.dp, icon, tr("运营商 Logo"))
    else Image(image, tr("运营商 Logo"), icon.size(36.dp).squircleClip(8.dp))
}

@Composable
fun Field(
    label: String, value: String, limit: Int, modifier: Modifier = block,
    type: KeyboardType = KeyboardType.Text, hidden: Boolean = false, multiline: Boolean = false,
    horizontalInset: Dp = 16.dp, onChange: (String) -> Unit,
) = TextField(
    value = value, onValueChange = { if (it.length <= limit) onChange(it) }, label = label, modifier = modifier,
    insideMargin = DpSize(horizontalInset, 16.dp), singleLine = !multiline, keyboardOptions = KeyboardOptions(keyboardType = type),
    visualTransformation = if (hidden) PasswordVisualTransformation() else VisualTransformation.None,
)

@Composable
internal fun ValuePreference(title: String, value: String, onClick: () -> Unit) =
    ArrowPreference(title = title, onClick = onClick, endActions = {
        Text(value, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MiuixTheme.textStyles.body2,
            color = MiuixTheme.colorScheme.onSurfaceVariantActions)
    })

@Composable
fun Choice(title: String, items: List<String>, index: Int, enabled: Boolean = true, summary: String? = null, onSelect: (Int) -> Unit) =
    OverlayDropdownPreference(items = items, selectedIndex = index.coerceIn(items.indices), title = title, summary = summary, enabled = enabled, onSelectedIndexChange = onSelect)

@Composable
fun Buttons(left: String, right: String, onLeft: () -> Unit, enabled: Boolean = true, onRight: () -> Unit) =
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        TextButton(left, onLeft, Modifier.weight(1f))
        TextButton(right, onRight, Modifier.weight(1f), enabled = enabled, colors = ButtonDefaults.textButtonColorsPrimary())
    }

@Composable
fun Sheet(show: Boolean, title: String, onDismiss: () -> Unit, content: @Composable () -> Unit) =
    OverlayBottomSheet(show = show, title = title, onDismissRequest = onDismiss) {
        Column(Modifier.imePadding().scrollEndHaptic().overScrollVertical().verticalScroll(rememberScrollState(), overscrollEffect = null).padding(bottom = 16.dp)) { content() }
    }

val sheetField = Modifier.fillMaxWidth().padding(bottom = 12.dp)

@Composable
fun Confirm(show: Boolean, title: String, message: String, yes: String, onDismiss: () -> Unit, onYes: () -> Unit) =
    OverlayDialog(show = show, title = title, summary = message, onDismissRequest = onDismiss) {
        Buttons(tr("取消"), yes, onDismiss) { onDismiss(); onYes() }
    }

/** 用 miuix NumberPicker 组成的日期选择。 */
@Composable
fun DateDialog(show: Boolean, title: String, initial: LocalDate, onDismiss: () -> Unit, onPick: (LocalDate) -> Unit) =
    OverlayDialog(show = show, title = title, onDismissRequest = onDismiss) {
        var y by remember(initial) { mutableIntStateOf(initial.year) }
        var m by remember(initial) { mutableIntStateOf(initial.monthValue) }
        var d by remember(initial) { mutableIntStateOf(initial.dayOfMonth) }
        val end = YearMonth.of(y, m).lengthOfMonth()
        val day = minOf(d, end)
        Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
            Row(Modifier.fillMaxWidth()) {
                NumberPicker(y, { y = it }, Modifier.weight(1.4f), range = minOf(2000, initial.year)..maxOf(2099, initial.year), label = { tr("{0}年", it) })
                NumberPicker(m, { m = it }, Modifier.weight(1f), range = 1..12, label = { tr("{0}月", it) }, wrapAround = true)
                NumberPicker(day, { d = it }, Modifier.weight(1f), range = 1..end, label = { tr("{0}日", it) }, wrapAround = true)
            }
            Buttons(tr("取消"), tr("确定"), onDismiss) { onDismiss(); onPick(LocalDate.of(y, m, day)) }
        }
    }

@Composable
fun DateRow(title: String, value: LocalDate, onPick: (LocalDate) -> Unit) {
    var show by remember { mutableStateOf(false) }
    ArrowPreference(title = title, endActions = {
        Text(value.toString(), style = MiuixTheme.textStyles.body2, color = MiuixTheme.colorScheme.onSurfaceVariantActions)
    }, onClick = { show = true }, holdDownState = show)
    DateDialog(show, title, value, { show = false }, onPick)
}
