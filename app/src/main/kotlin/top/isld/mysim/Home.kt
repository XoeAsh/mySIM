package top.isld.mysim

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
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
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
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
import top.yukonga.miuix.kmp.icon.symbol.Filter
import top.yukonga.miuix.kmp.icon.symbol.GridView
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
                Icon(rememberSymbolPainter(MiuixIcons.Symbol.Add), tr("添加卡片"), tint = MiuixTheme.colorScheme.onPrimary)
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
        ) { when (it) { 0 -> HomePage(padding) { ui.open(Route.Costs) }; 1 -> ToolsPage(padding); else -> SettingsPage(padding) } }
    }
}

private val tabs get() = listOf(GlassNavigationItem(MiuixIcons.Symbol.HomeScreen.toImageVector(), tr("主页")), GlassNavigationItem(MiuixIcons.Symbol.GridView.toImageVector(), tr("工具")), GlassNavigationItem(MiuixIcons.Symbol.AppSettings.toImageVector(), tr("设置")))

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

private val filters get() = listOf(tr("全部"), tr("待办"), tr("已过期"), ESIM, typeName(PHYSICAL))

@Composable
private fun HomePage(padding: PaddingValues, onCost: () -> Unit) {
    val ui = LocalUi.current
    val activity = androidx.activity.compose.LocalActivity.current as MainActivity
    val filterSaver=remember {
        androidx.compose.runtime.saveable.Saver<HomeFilter,String>(
            save={ JSON.encodeToString(HomeFilter.serializer(),it) },
            restore={ JSON.decodeFromString(HomeFilter.serializer(),it) })
    }
    var custom by rememberSaveable(stateSaver=filterSaver) { mutableStateOf(HomeFilter()) }
    LaunchedEffect(Devices.book.managed) {
        if (!Devices.book.managed) custom = custom.copy(group="",device="",medium="",unbound=false)
    }
    var filtering by remember { mutableStateOf(false) }
    if (filtering) FilterSheet(custom,{ filtering=false }) { custom=it; filtering=false }
    var menu by remember { mutableStateOf<Card?>(null) }
    var query by rememberSaveable { mutableStateOf("") }
    var filter by rememberSaveable { mutableIntStateOf(0) }
    val cards = remember(Repo.cards) { Repo.cards.filter { it.archived == null } }; val today = Repo.today; val show = Settings.showNumbers && Protection.allowed("numbers")
    val numberSearch = Protection.allowed("numbers")
    val shown = remember(cards, today, query, filter, Language.option, Devices.book, custom, Options.value.sort, numberSearch) { cards.filter {
        custom.accept(it, Devices.book) &&
        ((if(numberSearch) it else it.copy(number="",dial="")).matches(query) || Devices.book.name(it).contains(query.trim(), true) ||
            Devices.book.carrier(it)?.label?.contains(query.trim(), true) == true) && when (filter) { 1 -> it.dueWithin(today, 30); 2 -> it.expired(today); 3 -> it.type == ESIM; 4 -> it.type == PHYSICAL; else -> true }
    }.sortedWith(homeOrder(Options.value.sort)) }

    menu?.let { target -> Repo.find(target.id)?.let { latest -> CardMenu(latest) { menu=null } } }

    ListPage(tr("我的卡包"), outer = padding, actions = { behavior ->
        // 展开时与大标题齐平，折叠时随标题移到顶栏一行
        val actionOffset = Modifier.offset { IntOffset(0, ((27.dp.toPx() + 24.sp.toPx()) * (1f - behavior.state.collapsedFraction)).roundToInt()) }
        BarButton(MiuixIcons.Symbol.Filter, tr("筛选与排序"), actionOffset, active = custom != HomeFilter() || filter != 0) { filtering=true }
        BarButton(
            if (show) MiuixIcons.Symbol.Show else MiuixIcons.Symbol.Hide, if (show) tr("隐藏号码") else tr("显示号码"),
            actionOffset,
        ) {
            if (!show && !Protection.allowed("numbers")) activity.verification.ask {
                Protection.passed = Protection.passed + "numbers"; Settings.showNumbers(true)
            } else Settings.showNumbers(!show)
        }
    }) {
        item("search") {
            val focus = LocalFocusManager.current
            InputField(query, { query = it }, { focus.clearFocus() }, false, {}, Modifier.fillMaxWidth().padding(horizontal = 12.dp).padding(bottom = 12.dp), label = tr("搜索号码、运营商、标签等"))
        }
        item("summary") {
            Group {
                Row(Modifier.fillMaxWidth().padding(top = 16.dp, bottom = 8.dp)) {
                    Metric(tr("持有"), cards.size) { query = ""; custom = HomeFilter(); filter = 0 }
                    Metric(tr("30 天内待办"), cards.count { it.dueWithin(today, 30) }) { query = ""; custom = HomeFilter(); filter = 1 }
                    Metric(tr("已过期"), cards.count { it.expired(today) }) { query = ""; custom = HomeFilter(); filter = 2 }
                }
                ArrowPreference(title = tr("持有成本"), onClick = onCost)
            }
            if (cards.any { it.isDemo }) Hint(tr("含预览示例，可在设置中移除"))
            Repo.problem?.let { Hint(it) }
        }
        if (cards.isEmpty()) {
            item("empty") { Group { ArrowPreference(title = tr("添加第一张卡"), summary = tr("也可以在 设置 → 备份与恢复 导入旧版备份"), onClick = { ui.open(Route.Edit("")) }) } }
            return@ListPage
        }
        item("filter") { TabRow(filters, filter, { filter = it }, Modifier.padding(horizontal = 12.dp).padding(bottom = 12.dp)) }
        if (shown.isEmpty()) item("none") { Hint(tr("没有符合条件的卡片")) }
        items(shown, key = { it.id }) { c ->
            MiuixCard(Modifier.animateItem().fillMaxWidth().padding(horizontal = 12.dp).padding(bottom = 12.dp), pressFeedbackType = PressFeedbackType.Sink, showIndication = true, onClick = { ui.open(Route.Detail(c.id)) }, onLongPress = { menu = c }) {
                BasicComponent(
                    title = (if (c.pinned) "↑ " else "") + c.listTitle(),
                    insideMargin = PaddingValues(start = 16.dp, top = 16.dp, end = 16.dp, bottom = 12.dp),
                    startAction = { Logo(c.logo) },
                    endActions = {
                        Text(c.homeStatus(today), style = MiuixTheme.textStyles.footnote1,
                            color = if (c.expired(today)) MiuixTheme.colorScheme.error else MiuixTheme.colorScheme.primary)
                    },
                )
                if (c.lowBalance || c.planExpiry?.let { it<=today.plusDays(7) }==true) {
                    Text(listOfNotNull(tr("余额不足").takeIf { c.lowBalance }, c.planExpiry?.takeIf { it <= today.plusDays(7) }?.let { tr("套餐到期 {0}",it) }).joinToString(" · "),
                        Modifier.padding(horizontal=16.dp).padding(bottom=6.dp),style=MiuixTheme.textStyles.footnote1,color=MiuixTheme.colorScheme.error)
                }
                val number = c.phone(show)
                val device = Devices.book.name(c)
                if (number.isNotEmpty() || device.isNotEmpty()) {
                    BoxWithConstraints(Modifier.fillMaxWidth().padding(horizontal = 16.dp).padding(bottom = 8.dp)) {
                        val deviceWidth = if (number.isEmpty()) maxWidth else maxWidth * 0.48f
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End,
                            verticalAlignment = Alignment.CenterVertically) {
                            if (number.isNotEmpty()) Text(number, Modifier.weight(1f),
                                style = MiuixTheme.textStyles.body1, color = MiuixTheme.colorScheme.onSurface)
                            if (device.isNotEmpty()) Text(device,
                                Modifier.widthIn(max = deviceWidth).padding(start = if (number.isEmpty()) 0.dp else 8.dp),
                                style = MiuixTheme.textStyles.footnote1, color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                                maxLines = 1, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.End)
                        }
                    }
                }
                Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp).padding(bottom = 16.dp), Arrangement.SpaceBetween) {
                    val style = MiuixTheme.textStyles.footnote1; val color = MiuixTheme.colorScheme.onSurfaceVariantSummary
                    Text(c.homeExpiry, Modifier.alignByBaseline(), style = style, color = color)
                    Text(tr("持有 {0} 天", c.held(today)), Modifier.alignByBaseline(), style = style, color = color)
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
