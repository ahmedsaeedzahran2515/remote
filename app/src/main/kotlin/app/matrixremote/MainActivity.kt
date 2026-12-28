package app.matrixremote

import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.testTagsAsResourceId
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import app.matrixremote.data.AppGraph
import app.matrixremote.data.AppViewModel
import app.matrixremote.data.ScanViewModel
import app.matrixremote.data.TvViewModel
import app.matrixremote.data.WifiViewModel
import app.matrixremote.data.WizardViewModel
import app.matrixremote.ir.DeviceKind
import app.matrixremote.ir.ScanPhase
import app.matrixremote.ui.AddDeviceScreen
import app.matrixremote.ui.AppTheme
import app.matrixremote.ui.BrandScreen
import app.matrixremote.ui.ChooseSetScreen
import app.matrixremote.ui.DiagnosticsScreen
import app.matrixremote.ui.HelpScreen
import app.matrixremote.ui.ImportReports
import app.matrixremote.ui.ImportScreen
import app.matrixremote.ui.LicensesScreen
import app.matrixremote.ui.ModelScreen
import app.matrixremote.ui.PaywallScreen
import app.matrixremote.ui.ProfilesScreen
import app.matrixremote.ui.RemoteScreen
import app.matrixremote.ui.ScanScreen
import app.matrixremote.ui.ScenesScreen
import app.matrixremote.ui.SettingsScreen
import app.matrixremote.ui.TryScreen
import app.matrixremote.ui.TvAddScreen
import app.matrixremote.ui.WelcomeScreen
import app.matrixremote.ui.WifiScreen
import app.matrixremote.ui.WizardScreen

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent { App((application as MatrixApp).graph) }
    }
}

/** المسارات نصوص بسيطة حتى تُحفظ مع تدوير الشاشة وإعادة إنشاء العملية. */
private object Route {
    const val HOME = "home"
    const val WELCOME = "welcome"
    const val ADD = "add"
    const val BRANDS = "brands"
    const val TRY = "try"
    const val IMPORT = "import"
    const val LICENSES = "licenses"
    const val MODEL = "model"
    const val SCAN = "scan"
    const val CHOOSE = "choose"
    const val PROFILES = "profiles"
    const val SETTINGS = "settings"
    const val DIAGNOSTICS = "diagnostics"
    const val HELP = "help"
    const val WIFI = "wifi"
    const val WIZARD = "wizard"
    const val TV = "tv"
    const val SCENES = "scenes"
    const val PAYWALL = "paywall"

    /** الشاشات التي ترسل أكوادًا. بعد انتهاء التجربة تظهر شاشة الاشتراك مكانها. */
    val sending = setOf(HOME, SCAN, CHOOSE, TRY, WIZARD)
}

@Composable
private fun App(graph: AppGraph) {
    val app: AppViewModel = viewModel { AppViewModel(graph) }
    val scan: ScanViewModel = viewModel { ScanViewModel(graph) }
    val tv: TvViewModel = viewModel { TvViewModel(graph) }
    val data by app.data.collectAsStateWithLifecycle()
    val d = data ?: return
    val access by graph.access.state.collectAsStateWithLifecycle()
    LifecycleEventEffect(Lifecycle.Event.ON_START) { graph.access.onOpen(); graph.content.onOpen() }
    val content by app.content.collectAsStateWithLifecycle()
    val blocked = !(access ?: return).canSend
    var path by rememberSaveable { mutableStateOf(if (d.onboarded) Route.HOME else Route.WELCOME) }
    val stack = path.split('/')

    fun go(route: String) { path = "$path/$route" }
    fun back() { path = path.substringBeforeLast('/') }
    fun home(then: String? = null) { path = listOfNotNull(Route.HOME, then).joinToString("/") }
    fun search(kind: DeviceKind) {
        app.update { it.copy(onboarded = true) }
        go("${Route.SCAN}|$kind")
    }

    AppTheme(d.settings.language, d.settings.theme, content.texts) {
        Surface(Modifier.semantics { testTagsAsResourceId = true }) {
            BackHandler(stack.size > 1) { back() }
            val backOrNull: (() -> Unit)? = if (stack.size > 1) ::back else null
            val route = stack.last()
            // route شكله "اسم|نوع الجهاز|قيمة". اسم الماركة مشفّر لأنه قد يحوي "/".
            val args = route.split('|')
            val kind = args.getOrNull(1)?.let { a -> DeviceKind.entries.firstOrNull { it.name == a } } ?: DeviceKind.RECEIVER
            when (if (blocked && args[0] in Route.sending) Route.PAYWALL else args[0]) {
                Route.PAYWALL -> PaywallScreen(
                    graph.access, graph.content, d.settings.language, backOrNull, onDevices = { go(Route.PROFILES) }, onSettings = { go(Route.SETTINGS) },
                )
                Route.ADD -> AddDeviceScreen(app, ::back, onKind = { go("${Route.BRANDS}|$it") }, onImport = { go(Route.IMPORT) })
                Route.BRANDS -> BrandScreen(
                    app, kind, ::back, onMatrix = { go(Route.MODEL) }, onBrand = { go("${Route.TRY}|$kind|${Uri.encode(it)}") },
                    // التكييف له أنواع محدودة، وتجربتها كلها أسرع من البحث في الأكواد الخام.
                    onSearch = { if (kind == DeviceKind.AC) go("${Route.TRY}|$kind|Other") else search(kind) },
                    onWifi = { go(Route.TV) },
                )
                Route.TRY -> TryScreen(
                    app, kind, Uri.decode(args[2]), ::back, onSaved = { home() }, onSearch = { search(kind) }, onImport = { go(Route.IMPORT) },
                )
                Route.IMPORT -> ImportScreen(app, ::back)
                Route.LICENSES -> LicensesScreen(::back)
                Route.WELCOME -> WelcomeScreen(
                    app,
                    onNext = { go(Route.ADD) },
                    onSkip = { app.update { it.copy(onboarded = true) }; home() },
                )
                Route.MODEL -> ModelScreen(app, ::back, onHelp = { go(Route.HELP) }, onReady = { app.addReadyS4Plus(); home() }) { model ->
                    app.update { it.copy(model = model, onboarded = true) }
                    home("${Route.SCAN}|${DeviceKind.RECEIVER}")
                }
                Route.SCAN -> ScanScreen(scan, kind, ::back, onHelp = { go(Route.HELP) }) { go("${Route.CHOOSE}|$kind") }
                Route.CHOOSE -> {
                    val ui by scan.ui.collectAsStateWithLifecycle()
                    LaunchedEffect(kind) { scan.open(kind) }
                    val found = (ui?.takeIf { it.codes.kind == kind }?.state?.phase as? ScanPhase.Found)?.code
                    if (found != null) {
                        ChooseSetScreen(
                            app, kind, found, ::back,
                            onSaved = { scan.finish(); home() },
                            onSavedToWizard = { id -> scan.finish(); home("${Route.WIZARD}|$id|") },
                        )
                    }
                }
                Route.PROFILES -> ProfilesScreen(
                    app, ::back, onOpen = { home() }, onAdd = { go(Route.ADD) }, onScenes = { go(Route.SCENES) }, onImport = { go(Route.IMPORT) },
                    onWizard = { go("${Route.WIZARD}|$it|") },
                )
                Route.SETTINGS -> SettingsScreen(
                    app, graph.access, ::back, onPaywall = { go(Route.PAYWALL) }, onDiagnostics = { go(Route.DIAGNOSTICS) }, onHelp = { go(Route.HELP) }, onWifi = { go(Route.WIFI) },
                    onLicenses = { go(Route.LICENSES) },
                )
                Route.DIAGNOSTICS -> DiagnosticsScreen(app, ::back)
                Route.HELP -> HelpScreen(app, ::back, onScan = { home(Route.ADD) }, onDiagnostics = { go(Route.DIAGNOSTICS) }, onImport = { go(Route.IMPORT) })
                Route.WIFI -> {
                    val wifi: WifiViewModel = viewModel { WifiViewModel(graph) }
                    WifiScreen(wifi, app, ::back)
                }
                Route.SCENES -> ScenesScreen(app, ::back)
                Route.TV -> TvAddScreen(tv, ::back) { home() }
                Route.WIZARD -> {
                    val (_, id, target) = args
                    val vm: WizardViewModel = viewModel(key = "wizard-$id") { WizardViewModel(graph, id) }
                    WizardScreen(vm, app, target.ifEmpty { null }, ::back)
                }
                else -> RemoteScreen(
                    app, tv, graph.access, graph.content, backOrNull, onPaywall = { go(Route.PAYWALL) },
                    onProfiles = { go(Route.PROFILES) }, onSettings = { go(Route.SETTINGS) },
                    onAdd = { go(Route.ADD) },
                    onWizard = { id, b -> go("${Route.WIZARD}|$id|${b.key}") },
                )
            }
            ImportReports(app) { home() }
        }
    }
}
