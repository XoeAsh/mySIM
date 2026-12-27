package top.isld.mysim

import android.content.Intent
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.LocalActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.core.view.WindowCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable
import top.yukonga.miuix.kmp.basic.Scaffold
import top.yukonga.miuix.kmp.basic.SnackbarHost
import top.yukonga.miuix.kmp.basic.SnackbarHostState
import top.yukonga.miuix.kmp.nav.core.NavBackStack
import top.yukonga.miuix.kmp.nav.core.NavDisplay
import top.yukonga.miuix.kmp.nav.core.NavKey
import top.yukonga.miuix.kmp.nav.core.rememberNavBackStack
import top.yukonga.miuix.kmp.theme.ColorSchemeMode
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.theme.ThemeController

const val EXTRA_CARD = "card"

@Serializable
sealed interface Route : NavKey {
    @Serializable data object Main : Route
    @Serializable data class Detail(val id: String) : Route
    @Serializable data class Records(val id: String) : Route
    /** [id] 为空表示新建。 */
    @Serializable data class Edit(val id: String) : Route
    @Serializable data object Scan : Route
    @Serializable data class Logos(val iso: String, val carrier: String, val defaultTarget: Boolean = false) : Route
    @Serializable data object Costs : Route
    @Serializable data object Archive : Route
    @Serializable data object Backup : Route
}

class Ui(private val stack: NavBackStack, private val scope: CoroutineScope, val snackbar: SnackbarHostState) {
    /** 扫码页的结果，由编辑页取走。 */
    var scanned by mutableStateOf<Activation?>(null)
    var pickedLogo by mutableStateOf<String?>(null)

    fun open(route: Route) { if (route !in stack) stack.add(route) }
    fun back() { if (stack.size > 1) stack.removeAt(stack.lastIndex) }
    fun home() { while (stack.size > 1) stack.removeAt(stack.lastIndex) }
    fun toast(text: String) { scope.launch { snackbar.newestSnackbarData()?.dismiss(); snackbar.showSnackbar(text) } }
}

val LocalUi = staticCompositionLocalOf<Ui> { error("no Ui") }

class MainActivity : ComponentActivity() {
    private var requested by mutableStateOf<String?>(null)
    private var secured = 0

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        if (savedInstanceState == null) requested = intent.getStringExtra(EXTRA_CARD)
        setContent { Root() }
    }

    override fun onNewIntent(intent: Intent) { super.onNewIntent(intent); requested = intent.getStringExtra(EXTRA_CARD) }
    override fun onStop() {
        if (Settings.hideOnLeave && Settings.showNumbers) Settings.showNumbers(false)
        super.onStop()
    }

    override fun onResume() { super.onResume(); Repo.refresh() }

    /** 多处同时要求禁止截屏时按计数处理。 */
    fun secure(on: Boolean) {
        secured += if (on) 1 else -1
        if (secured > 0) window.addFlags(WindowManager.LayoutParams.FLAG_SECURE) else window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
    }

    @Composable
    private fun Root() {
        val dark = when (Settings.mode) { 1 -> false; 2 -> true; else -> isSystemInDarkTheme() }
        SideEffect {
            WindowCompat.getInsetsController(window, window.decorView).apply { isAppearanceLightStatusBars = !dark; isAppearanceLightNavigationBars = !dark }
        }
        val scheme = if (Settings.monet) listOf(ColorSchemeMode.MonetSystem, ColorSchemeMode.MonetLight, ColorSchemeMode.MonetDark)
        else listOf(ColorSchemeMode.System, ColorSchemeMode.Light, ColorSchemeMode.Dark)
        val controller = remember(Settings.mode, Settings.monet) { ThemeController(scheme[Settings.mode]) }
        MiuixTheme(controller = controller) {
            val stack = rememberNavBackStack<Route>(Route.Main)
            val scope = rememberCoroutineScope()
            val ui = remember { Ui(stack, scope, SnackbarHostState()) }
            Secure(Settings.secure)
            if (!Repo.ready) return@MiuixTheme
            LaunchedEffect(requested) {
                val id = requested ?: return@LaunchedEffect
                requested = null
                if (stack.any { it is Route.Edit }) ui.toast("请先保存或放弃当前编辑")
                else if (Repo.find(id) != null) { ui.home(); ui.open(Route.Detail(id)) }
            }
            CompositionLocalProvider(LocalUi provides ui) {
                Scaffold(snackbarHost = { SnackbarHost(ui.snackbar) }) {
                    NavDisplay(backStack = stack, onBack = ui::back) {
                        entry<Route.Main> { MainPage() }
                        entry<Route.Detail> { DetailPage(it.id) }
                        entry<Route.Records> { RecordsPage(it.id) }
                        entry<Route.Edit> { EditPage(it.id) }
                        entry<Route.Scan> { ScanPage() }
                        entry<Route.Logos> { LogoPage(it.iso, it.carrier, it.defaultTarget) }
                        entry<Route.Costs> { CostPage() }
                        entry<Route.Archive> { ArchivePage() }
                        entry<Route.Backup> { BackupPage() }
                    }
                }
            }
        }
    }
}

/** 在 [on] 期间禁止截屏和录屏。 */
@Composable
fun Secure(on: Boolean) {
    val activity = LocalActivity.current as? MainActivity
    DisposableEffect(on) {
        if (on) activity?.secure(true)
        onDispose { if (on) activity?.secure(false) }
    }
}
