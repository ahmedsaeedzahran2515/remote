package app.matrixremote

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.testTagsAsResourceId
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import app.matrixremote.data.AppGraph
import app.matrixremote.data.AppViewModel
import app.matrixremote.data.ScanViewModel
import app.matrixremote.data.WifiViewModel
import app.matrixremote.data.WizardViewModel
import app.matrixremote.ir.ScanPhase
import app.matrixremote.ui.AppTheme
import app.matrixremote.ui.ChooseSetScreen
import app.matrixremote.ui.DiagnosticsScreen
import app.matrixremote.ui.HelpScreen
import app.matrixremote.ui.ImportReports
import app.matrixremote.ui.ModelScreen
import app.matrixremote.ui.ProfilesScreen
import app.matrixremote.ui.RemoteScreen
import app.matrixremote.ui.ScanScreen
import app.matrixremote.ui.SettingsScreen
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
    const val MODEL = "model"
    const val SCAN = "scan"
    const val CHOOSE = "choose"
    const val PROFILES = "profiles"
    const val SETTINGS = "settings"
    const val DIAGNOSTICS = "diagnostics"
    const val HELP = "help"
    const val WIFI = "wifi"
    const val WIZARD = "wizard"
}

@Composable
private fun App(graph: AppGraph) {
    val app: AppViewModel = viewModel { AppViewModel(graph) }
    val scan: ScanViewModel = viewModel { ScanViewModel(graph) }
    val data by app.data.collectAsStateWithLifecycle()
    val d = data ?: return
    var path by rememberSaveable { mutableStateOf(if (d.onboarded) Route.HOME else Route.WELCOME) }
    val stack = path.split('/')

    fun go(route: String) { path = "$path/$route" }
    fun back() { path = path.substringBeforeLast('/') }
    fun home(then: String? = null) { path = listOfNotNull(Route.HOME, then).joinToString("/") }

    AppTheme(d.settings.language, d.settings.theme) {
        Surface(Modifier.semantics { testTagsAsResourceId = true }) {
            BackHandler(stack.size > 1) { back() }
            val backOrNull: (() -> Unit)? = if (stack.size > 1) ::back else null
            val route = stack.last()
            when (route.substringBefore('|')) {
                Route.WELCOME -> WelcomeScreen(
                    app,
                    onNext = { go(Route.MODEL) },
                    onSkip = { app.update { it.copy(onboarded = true) }; home() },
                )
                Route.MODEL -> ModelScreen(app, ::back, onHelp = { go(Route.HELP) }, onReady = { app.addReadyS4Plus(); home() }) { model ->
                    app.update { it.copy(model = model, onboarded = true) }
                    home(Route.SCAN)
                }
                Route.SCAN -> ScanScreen(scan, ::back, onHelp = { go(Route.HELP) }) { go(Route.CHOOSE) }
                Route.CHOOSE -> {
                    val ui by scan.ui.collectAsStateWithLifecycle()
                    val found = (ui?.state?.phase as? ScanPhase.Found)?.code
                    if (found != null) {
                        ChooseSetScreen(
                            app, found, ::back,
                            onSaved = { scan.finish(); home() },
                            onSavedToWizard = { id -> scan.finish(); home("${Route.WIZARD}|$id|") },
                        )
                    }
                }
                Route.PROFILES -> ProfilesScreen(
                    app, ::back, onOpen = { home() }, onScan = { go(Route.MODEL) },
                    onWizard = { go("${Route.WIZARD}|$it|") },
                )
                Route.SETTINGS -> SettingsScreen(
                    app, ::back, onDiagnostics = { go(Route.DIAGNOSTICS) }, onHelp = { go(Route.HELP) }, onWifi = { go(Route.WIFI) },
                )
                Route.DIAGNOSTICS -> DiagnosticsScreen(app, ::back)
                Route.HELP -> HelpScreen(app, ::back, onScan = { home(Route.SCAN) }, onDiagnostics = { go(Route.DIAGNOSTICS) }, onImport = { go(Route.PROFILES) })
                Route.WIFI -> {
                    val wifi: WifiViewModel = viewModel { WifiViewModel(graph) }
                    WifiScreen(wifi, app, ::back)
                }
                Route.WIZARD -> {
                    val (_, id, target) = route.split('|')
                    val vm: WizardViewModel = viewModel(key = "wizard-$id") { WizardViewModel(graph, id) }
                    WizardScreen(vm, app, target.ifEmpty { null }, ::back)
                }
                else -> RemoteScreen(
                    app, backOrNull,
                    onProfiles = { go(Route.PROFILES) }, onSettings = { go(Route.SETTINGS) },
                    onScan = { go(if (d.model == null) Route.MODEL else Route.SCAN) },
                    onWizard = { id, b -> go("${Route.WIZARD}|$id|${b.key}") },
                )
            }
            ImportReports(app)
        }
    }
}
