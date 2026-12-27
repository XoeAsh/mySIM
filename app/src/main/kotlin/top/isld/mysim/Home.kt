package top.isld.mysim

import android.icu.lang.UCharacter
import android.icu.lang.UProperty
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.unit.dp
import androidx.activity.compose.BackHandler
import kotlin.math.roundToInt
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.pager.PagerState
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.pager.PagerDefaults
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.input.pointer.pointerInput
import top.yukonga.miuix.kmp.glass.GlassFloatingActionButton
import top.yukonga.miuix.kmp.glass.GlassNavigationBar
import top.yukonga.miuix.kmp.glass.GlassNavigationItem
import top.yukonga.miuix.kmp.symbol.rememberSymbolPainter
import top.yukonga.miuix.kmp.symbol.toImageVector
import top.yukonga.miuix.kmp.utils.PagerGestureNestedScrollConnection
import top.yukonga.miuix.kmp.utils.PagerNavigationSpringSpec
import top.yukonga.miuix.kmp.utils.pagerGestureOverride
import top.yukonga.miuix.kmp.blur.layerBackdrop
import top.yukonga.miuix.kmp.utils.springAnimateToPage
import top.yukonga.miuix.kmp.basic.BasicComponent
import top.yukonga.miuix.kmp.basic.Card as MiuixCard
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.NavigationBar
import top.yukonga.miuix.kmp.basic.NavigationBarItem
import top.yukonga.miuix.kmp.basic.InputField
import top.yukonga.miuix.kmp.basic.Scaffold
import top.yukonga.miuix.kmp.basic.TabRow
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.symbol.Add
import top.yukonga.miuix.kmp.icon.symbol.Hide
import top.yukonga.miuix.kmp.icon.symbol.Schedule
import top.yukonga.miuix.kmp.icon.symbol.HomeScreen
import top.yukonga.miuix.kmp.icon.symbol.AppSettings
import top.yukonga.miuix.kmp.icon.symbol.Show
import top.yukonga.miuix.kmp.preference.ArrowPreference
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.utils.PressFeedbackType

@Composable
fun MainPage() {
    val ui = LocalUi.current
    val pager = rememberPagerState { tabs.size }
    val scope = rememberCoroutineScope()
    val main = remember(pager, scope) { Tabs(pager, scope) }
    LaunchedEffect(pager.currentPage) { main.sync() }
    val backdrop = rememberBlurBackdrop()
    BackHandler(main.selected != 0) { main.go(0) }
    Scaffold(
        bottomBar = {
            if (Settings.theme.floating) {
                GlassNavigationBar(tabs, main.selected, main::go, backdrop, Modifier.pointerInput(Unit) { detectTapGestures { } }.padding(horizontal = 24.dp).widthIn(max = 400.dp))
            } else {
                NavigationBar {
                    tabs.forEachIndexed { index, tab ->
                        NavigationBarItem(main.selected == index, { main.go(index) }, tab.icon, tab.label.orEmpty())
                    }
                }
            }
        },
        floatingActionButton = {
            if (main.selected == 0) GlassFloatingActionButton(onClick = { ui.open(Route.Edit("")) }, backdrop = backdrop) {
                Icon(rememberSymbolPainter(MiuixIcons.Symbol.Add), "添加卡片", tint = MiuixTheme.colorScheme.onPrimary)
            }
        },
    ) { padding ->
        // 首帧之后预先加载其他页，切换时不再现场生成
        var ready by remember { mutableStateOf(false) }
        LaunchedEffect(Unit) { withFrameNanos { }; ready = true }
        val fling = PagerDefaults.flingBehavior(pager, snapAnimationSpec = PagerNavigationSpringSpec)
        HorizontalPager(
            pager, Modifier.pagerGestureOverride(pager, fling).then(if (backdrop != null) Modifier.layerBackdrop(backdrop) else Modifier),
            beyondViewportPageCount = if (ready) tabs.lastIndex else 0, userScrollEnabled = false, overscrollEffect = null,
            pageNestedScrollConnection = PagerGestureNestedScrollConnection, flingBehavior = fling,
        ) { when (it) { 0 -> HomePage(padding) { ui.open(Route.Costs) }; 1 -> SchedulePage(padding); else -> SettingsPage(padding) } }
    }
}

private val tabs = listOf(GlassNavigationItem(MiuixIcons.Symbol.HomeScreen.toImageVector(), "主页"), GlassNavigationItem(MiuixIcons.Symbol.Schedule.toImageVector(), "日程"), GlassNavigationItem(MiuixIcons.Symbol.AppSettings.toImageVector(), "设置"))

/** 底栏与分页同步；用 miuix 的弹簧动画切换，做法同官方示例的 MainPagerState。 */
private class Tabs(private val pager: PagerState, private val scope: CoroutineScope) {
    var selected by mutableIntStateOf(pager.currentPage)
        private set
    private var job: Job? = null

    fun go(page: Int) {
        if (page == selected) return
        job?.cancel(); selected = page
        job = scope.launch {
            val mine = coroutineContext.job
            try { pager.springAnimateToPage(page) } finally { if (job == mine) { job = null; selected = pager.currentPage } }
        }
    }

    fun sync() { if (job == null) selected = pager.currentPage }
}

private fun String.containsWideCharacter() = codePoints().anyMatch { code ->
    when (UCharacter.getIntPropertyValue(code, UProperty.EAST_ASIAN_WIDTH)) {
        UCharacter.EastAsianWidth.WIDE, UCharacter.EastAsianWidth.FULLWIDTH -> true
        else -> false
    }
}

private fun Card.homeTitle(): String {
    if (name.isEmpty() || carrier.isEmpty() || carrier.containsWideCharacter() || name.containsWideCharacter()) return title
    return "$carrier($name)"
}

private val filters = listOf("全部", "待办", "已过期", ESIM, PHYSICAL)

@Composable
private fun HomePage(padding: PaddingValues, onCost: () -> Unit) {
    val ui = LocalUi.current
    var query by rememberSaveable { mutableStateOf("") }
    var filter by rememberSaveable { mutableIntStateOf(0) }
    val cards = remember(Repo.cards) { Repo.cards.filter { it.archived == null } }; val today = Repo.today; val show = Settings.showNumbers
    val shown = remember(cards, today, query, filter) { cards.filter {
        it.matches(query) && when (filter) { 1 -> it.dueWithin(today, 30); 2 -> it.expired(today); 3, 4 -> it.type == filters[filter]; else -> true }
    }.sortedBy { it.order(today) } }

    ListPage("我的卡包", outer = padding, actions = { behavior ->
        // 展开时与大标题齐平，折叠时随标题移到顶栏一行
        BarButton(
            if (show) MiuixIcons.Symbol.Show else MiuixIcons.Symbol.Hide, if (show) "隐藏号码" else "显示号码",
            Modifier.offset { IntOffset(0, ((27.dp.toPx() + 24.sp.toPx()) * (1f - behavior.state.collapsedFraction)).roundToInt()) },
        ) { Settings.showNumbers(!show) }
    }) {
        item("search") {
            val focus = LocalFocusManager.current
            InputField(query, { query = it }, { focus.clearFocus() }, false, {}, Modifier.fillMaxWidth().padding(horizontal = 12.dp).padding(bottom = 12.dp), label = "搜索运营商、号码、套餐或备注")
        }
        item("summary") {
            Group {
                Row(Modifier.fillMaxWidth().padding(top = 16.dp, bottom = 8.dp)) {
                    Metric("持有", cards.size) { query = ""; filter = 0 }
                    Metric("30 天内待办", cards.count { it.dueWithin(today, 30) }) { query = ""; filter = 1 }
                    Metric("已过期", cards.count { it.expired(today) }) { query = ""; filter = 2 }
                }
                ArrowPreference(title = "持有成本", onClick = onCost)
            }
            if (cards.any { it.isDemo }) Hint("含预览示例，可在设置中移除")
            Repo.problem?.let { Hint(it) }
        }
        if (cards.isEmpty()) {
            item("empty") { Group { ArrowPreference(title = "添加第一张卡", summary = "也可以在 设置 → 备份与恢复 导入旧版备份", onClick = { ui.open(Route.Edit("")) }) } }
            return@ListPage
        }
        item("filter") { TabRow(filters, filter, { filter = it }, Modifier.padding(horizontal = 12.dp).padding(bottom = 12.dp)) }
        if (shown.isEmpty()) item("none") { Hint("没有符合条件的卡片") }
        items(shown, key = { it.id }) { c ->
            MiuixCard(Modifier.animateItem().fillMaxWidth().padding(horizontal = 12.dp).padding(bottom = 12.dp), pressFeedbackType = PressFeedbackType.Sink, showIndication = true, onClick = { ui.open(Route.Detail(c.id)) }) {
                BasicComponent(title = remember(c.carrier, c.name) { c.homeTitle() }, startAction = { Logo(c.logo) }, endActions = {
                    val urgent = c.expired(today)
                    Text(c.status(today), style = MiuixTheme.textStyles.footnote1, color = if (urgent) MiuixTheme.colorScheme.error else MiuixTheme.colorScheme.primary)
                })
                c.phone(show).ifEmpty { null }?.let {
                    Text(it, Modifier.padding(horizontal = 16.dp).padding(bottom = 8.dp), style = MiuixTheme.textStyles.body1, color = MiuixTheme.colorScheme.onSurface)
                }
                Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp).padding(bottom = 16.dp), Arrangement.SpaceBetween) {
                    val style = MiuixTheme.textStyles.footnote1; val color = MiuixTheme.colorScheme.onSurfaceVariantSummary
                    Text("${c.type} · " + (c.due?.let { "${it.date} ${it.label}" } ?: "未设到期日"), style = style, color = color)
                    Text("持有 ${c.held(today)} 天", style = style, color = color)
                }
            }
        }
        item("space") { Column(Modifier.padding(bottom = 72.dp)) {} }
    }
}

@Composable
private fun RowScope.Metric(label: String, count: Int, onClick: () -> Unit) = Column(Modifier.weight(1f).clickable(onClick = onClick), horizontalAlignment = Alignment.CenterHorizontally) {
    Text("$count", style = MiuixTheme.textStyles.title2, color = MiuixTheme.colorScheme.primary)
    Text(label, style = MiuixTheme.textStyles.footnote1, color = MiuixTheme.colorScheme.onSurfaceVariantSummary)
}
