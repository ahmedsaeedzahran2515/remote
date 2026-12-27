package app.matrixremote

import android.graphics.Bitmap
import android.view.View
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import app.matrixremote.data.AppData
import app.matrixremote.data.AppGraph
import app.matrixremote.data.Language
import app.matrixremote.data.Settings
import app.matrixremote.data.ThemeMode
import app.matrixremote.ir.FakeIrTransmitter
import app.matrixremote.ir.Profile
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.File
import java.util.UUID
import kotlin.test.assertTrue

/** يرسم الشاشات في build/screenshots للمراجعة، ويتأكد أنها تُرسم على شاشة صغيرة وخط كبير. */
@RunWith(RobolectricTestRunner::class)
class ScreenshotTest {
    @get:Rule val rule = createEmptyComposeRule()

    private fun shoot(name: String, settings: Settings, ready: Boolean = false, steps: () -> Unit = {}) {
        val app = ApplicationProvider.getApplicationContext<MatrixApp>()
        val graph = AppGraph(app, FakeIrTransmitter(), "shot-" + UUID.randomUUID())
        runBlocking {
            val set = graph.codes.filterNotNull().first().db.remotes.first()
            graph.stores.app.updateData {
                if (ready) AppData(settings, listOf(graph.readyS4Plus()), null, true)
                else AppData(settings, listOf(Profile.from(set, "a", if (settings.language == Language.AR) "ريموت الصالة" else "Living room", null, 0x0202)), "a", true)
            }
        }
        app.replaceGraph(graph)
        ActivityScenario.launch(MainActivity::class.java).use { s ->
            rule.waitUntil(20_000) { rule.onAllNodes(hasTestTag("btn_OK")).fetchSemanticsNodes().isNotEmpty() }
            steps()
            rule.waitForIdle()
            s.onActivity { a ->
                val v = a.window.decorView
                val b = Bitmap.createBitmap(v.width, v.height, Bitmap.Config.ARGB_8888)
                v.draw(android.graphics.Canvas(b))
                val f = File("build/screenshots/$name.png").apply { parentFile!!.mkdirs() }
                f.outputStream().use { assertTrue(b.compress(Bitmap.CompressFormat.PNG, 100, it)) }
                assertTrue(v.visibility == View.VISIBLE && f.length() > 5_000)
            }
        }
    }

    private fun open(vararg tags: String) = tags.forEach {
        rule.waitUntil(20_000) { rule.onAllNodes(hasTestTag(it)).fetchSemanticsNodes().isNotEmpty() }
        rule.onNodeWithTag(it).apply { if (!it.startsWith("open_") || it == "open_diagnostics") performScrollTo() }.performClick()
        rule.waitForIdle()
    }

    @Test @Config(qualifiers = "w400dp-h1500dp-xhdpi")
    fun remoteArabicLight() = shoot("remote_ar_light", Settings(theme = ThemeMode.LIGHT))

    @Test @Config(qualifiers = "w400dp-h1500dp-xhdpi")
    fun remoteEnglishDark() = shoot("remote_en_dark", Settings(Language.EN, ThemeMode.DARK))

    @Test @Config(qualifiers = "w400dp-h1900dp-xhdpi")
    fun readyRemote() = shoot("ready_s4plus", Settings(theme = ThemeMode.DARK), ready = true)

    @Test @Config(qualifiers = "w400dp-h1900dp-xhdpi")
    fun editing() = shoot("editing", Settings(theme = ThemeMode.DARK), ready = true) { open("edit_start") }

    @Test @Config(qualifiers = "w320dp-h480dp-hdpi")
    fun smallScreenLargeFont() {
        RuntimeEnvironment.setFontScale(1.8f)
        shoot("remote_small_large_font", Settings())
    }

    @Test @Config(qualifiers = "w400dp-h1600dp-xhdpi")
    fun scanSetup() = shoot("scan_setup", Settings(theme = ThemeMode.LIGHT)) { open("open_profiles", "new_scan", "model_unknown") }

    @Test @Config(qualifiers = "w400dp-h800dp-xhdpi")
    fun scanRunning() = shoot("scan_running", Settings(theme = ThemeMode.LIGHT)) { open("open_profiles", "new_scan", "model_unknown", "scan_start") }

    @Test @Config(qualifiers = "w400dp-h1000dp-xhdpi")
    fun wizard() = shoot("wizard", Settings(theme = ThemeMode.LIGHT)) {
        open("btn_MUTE")
        rule.waitUntil(20_000) { rule.onAllNodes(hasTestTag("wizard_send")).fetchSemanticsNodes().isNotEmpty() }
    }
}
