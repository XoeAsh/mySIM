package top.isld.mysim

import android.content.Intent
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.LocalActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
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
import top.yukonga.miuix.kmp.theme.MiuixTheme

const val EXTRA_CARD = "card"

@Serializable
sealed interface Route : NavKey {
    @Serializable data class Panel(val name: String, val key: String = "") : Route
    @Serializable data object Main : Route
    @Serializable data class Detail(val id: String) : Route
    @Serializable data class Records(val id: String) : Route
    /** [id] 为空表示新建。 */
    @Serializable data class Edit(val id: String) : Route
    @Serializable data object Scan : Route
    @Serializable data class Logos(val iso: String, val carrier: String) : Route
    @Serializable data object Theme : Route
    @Serializable data object About : Route
    @Serializable data class License(val thirdParty: Boolean) : Route
    @Serializable data object Costs : Route
    @Serializable data object Archive : Route
    @Serializable data object Backup : Route
    @Serializable data object Devices : Route
    @Serializable data class DeviceSettings(val key: String) : Route
    @Serializable data class Batch(val first: String) : Route
}

class Ui(private val stack: NavBackStack, private val scope: CoroutineScope, val snackbar: SnackbarHostState) {
    /** 扫码页的结果，由编辑页取走。 */
    var scanned by mutableStateOf<Activation?>(null)
    var toolActivation by mutableStateOf<Activation?>(null)
    var pickedLogo by mutableStateOf<String?>(null)
    internal var pendingExport: ExportRequest? = null

    fun open(route: Route) { if (route !in stack) stack.add(route) }
    fun back() {
        if (stack.lastOrNull() == Route.Backup) pendingExport = null
        if (stack.size > 1) stack.removeAt(stack.lastIndex)
    }
    fun home() { while (stack.size > 1) back() }
    fun toast(text: String) { scope.launch { snackbar.newestSnackbarData()?.dismiss(); snackbar.showSnackbar(text) } }
}

val LocalUi = staticCompositionLocalOf<Ui> { error("no Ui") }

class MainActivity : ComponentActivity() {
    private var requested by mutableStateOf<String?>(null)
    private var secured = 0
    internal val verification = Verification(this)

    override fun onStop() {
        super.onStop()
        if (!isChangingConfigurations) Protection.passed = emptySet()
    }

    override fun onDestroy() { verification.cancel(); super.onDestroy() }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        if (savedInstanceState == null) requested = intent.getStringExtra(EXTRA_CARD)
        setContent { Root() }
    }

    override fun onNewIntent(intent: Intent) { super.onNewIntent(intent); requested = intent.getStringExtra(EXTRA_CARD) }
    override fun onResume() { super.onResume(); Repo.refresh() }

    /** 多处同时要求禁止截屏时按计数处理。 */
    fun secure(on: Boolean) {
        secured += if (on) 1 else -1
        if (secured > 0) window.addFlags(WindowManager.LayoutParams.FLAG_SECURE) else window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
    }

    @Composable
    private fun Root() {
        val theme = Settings.theme
        val dark = theme.isDark()
        SideEffect {
            WindowCompat.getInsetsController(window, window.decorView).apply { isAppearanceLightStatusBars = !dark; isAppearanceLightNavigationBars = !dark }
        }
        val density = LocalDensity.current
        val scaled = remember(density, theme.scale) { Density(density.density * theme.scale / 100f, density.fontScale) }
        MiuixTheme(colors = theme.colors(dark)) {
            val stack = rememberNavBackStack<Route>(Route.Main)
            val scope = rememberCoroutineScope()
            val ui = remember { Ui(stack, scope, SnackbarHostState()) }
            Secure(Settings.secure || "app" in Protection.rules)
            if (!Repo.ready) return@MiuixTheme
            LaunchedEffect(requested) {
                val id = requested ?: return@LaunchedEffect
                requested = null
                if (stack.any { it is Route.Edit }) ui.toast(tr("请先保存或放弃当前编辑"))
                else if (Repo.find(id) != null) { ui.home(); ui.open(Route.Detail(id)) }
            }
            CompositionLocalProvider(LocalUi provides ui, LocalDensity provides scaled) {
                Scaffold(snackbarHost = { SnackbarHost(ui.snackbar) }) {
                    RequireAccess("app") {
                    NavDisplay(backStack = stack, onBack = ui::back) {
                        entry<Route.Panel> { WalletPanel(it) }
                        entry<Route.Main> { MainPage() }
                        entry<Route.Detail> { RequireAccess("numbers") { DetailPage(it.id) } }
                        entry<Route.Records> { RecordsPage(it.id) }
                        entry<Route.Edit> { RequireAccess("numbers", "activation") { EditPage(it.id) } }
                        entry<Route.Scan> { RequireAccess("activation") { ScanPage() } }
                        entry<Route.Logos> { LogoPage(it.iso, it.carrier) }
                        entry<Route.Theme> { ThemePage() }
                        entry<Route.About> { AboutPage() }
                        entry<Route.License> { LicensePage(it.thirdParty) }
                        entry<Route.Costs> { CostPage() }
                        entry<Route.Archive> { ArchivePage() }
                        entry<Route.Backup> { RequireAccess("export") { BackupPage() } }
                        entry<Route.Devices> { DevicesPage() }
                        entry<Route.DeviceSettings> { DevicesPage(it.key) }
                        entry<Route.Batch> { BatchPage(it.first) }
                    }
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
