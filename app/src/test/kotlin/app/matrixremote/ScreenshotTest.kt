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

    private fun shoot(name: String, settings: Settings, ready: Boolean = false, api: FakeApi? = null, content: FakeContentApi? = null, steps: () -> Unit = {}) {
        val app = ApplicationProvider.getApplicationContext<MatrixApp>()
        val graph = AppGraph(app, FakeIrTransmitter(), "shot-" + UUID.randomUUID(), api, FakeStore(), contentApi = content)
        runBlocking {
            graph.content.sync()
            val set = graph.codes.filterNotNull().first().db.remotes.first()
            graph.stores.app.updateData {
                if (ready) AppData(settings, listOf(graph.readyS4Plus()), null, true)
                else AppData(settings, listOf(Profile.from(set, "a", if (settings.language == Language.AR) "ريموت الصالة" else "Living room", null, 0x0202)), "a", true)
            }
        }
        app.replaceGraph(graph)
        ActivityScenario.launch(MainActivity::class.java).use { s ->
            wait(if (api?.trialEnds == 1L) "buy" else "btn_OK")
            steps()
            rule.waitForIdle()
            save(s, name)
        }
    }

    private fun save(s: ActivityScenario<MainActivity>, name: String) = s.onActivity { a ->
        val v = a.window.decorView
        val b = Bitmap.createBitmap(v.width, v.height, Bitmap.Config.ARGB_8888)
        v.draw(android.graphics.Canvas(b))
        val f = File("build/screenshots/$name.png").apply { parentFile!!.mkdirs() }
        f.outputStream().use { assertTrue(b.compress(Bitmap.CompressFormat.PNG, 100, it)) }
        assertTrue(v.visibility == View.VISIBLE && f.length() > 5_000)
    }

    private fun wait(tag: String) = rule.waitUntil(20_000) { rule.onAllNodes(hasTestTag(tag)).fetchSemanticsNodes().isNotEmpty() }

    private fun open(vararg tags: String) = tags.forEach {
        rule.waitUntil(20_000) { rule.onAllNodes(hasTestTag(it)).fetchSemanticsNodes().isNotEmpty() }
        rule.onNodeWithTag(it).apply { if (it != "edit_start" && it != "open_settings" && it != "open_profiles") performScrollTo() }.performClick()
        rule.waitForIdle()
    }

    @Test @Config(qualifiers = "w400dp-h1500dp-xhdpi")
    fun remoteArabicLight() = shoot("remote_ar_light", Settings(Language.AR, theme = ThemeMode.LIGHT))

    @Test @Config(qualifiers = "w400dp-h1500dp-xhdpi")
    fun remoteEnglishDark() = shoot("remote_en_dark", Settings(Language.EN, ThemeMode.DARK))

    @Test @Config(qualifiers = "w400dp-h1900dp-xhdpi")
    fun readyRemote() = shoot("ready_s4plus", Settings(Language.AR, theme = ThemeMode.DARK), ready = true)

    @Test @Config(qualifiers = "w400dp-h1900dp-xhdpi")
    fun editing() = shoot("editing", Settings(Language.AR, theme = ThemeMode.DARK), ready = true) { open("edit_start") }

    @Test @Config(qualifiers = "w320dp-h480dp-hdpi")
    fun smallScreenLargeFont() {
        RuntimeEnvironment.setFontScale(1.8f)
        shoot("remote_small_large_font", Settings(Language.AR))
    }

    @Test @Config(qualifiers = "w400dp-h1600dp-xhdpi")
    fun scanSetup() = shoot("scan_setup", Settings(Language.AR, theme = ThemeMode.LIGHT)) { open("open_profiles", "add_device", "kind_RECEIVER", "brand_Matrix", "model_unknown") }

    @Test @Config(qualifiers = "w400dp-h800dp-xhdpi")
    fun scanRunning() = shoot("scan_running", Settings(Language.AR, theme = ThemeMode.LIGHT)) { open("open_profiles", "add_device", "kind_RECEIVER", "brand_Matrix", "model_unknown", "scan_start") }

    @Test @Config(qualifiers = "w400dp-h1000dp-xhdpi")
    fun wizard() = shoot("wizard", Settings(Language.AR, theme = ThemeMode.LIGHT)) {
        open("btn_PLAY")
        rule.waitUntil(20_000) { rule.onAllNodes(hasTestTag("wizard_send")).fetchSemanticsNodes().isNotEmpty() }
    }

    private val dark = Settings(Language.AR, ThemeMode.DARK)
    private val light = Settings(Language.AR, ThemeMode.LIGHT)

    @Test @Config(qualifiers = "w400dp-h860dp-xhdpi")
    fun addDevice() = shoot("add_device", dark) { open("open_profiles", "add_device") }

    @Test @Config(qualifiers = "w400dp-h860dp-xhdpi")
    fun brands() = shoot("brands", light) { open("open_profiles", "add_device", "kind_TV"); wait("brand_LG") }

    @Test @Config(qualifiers = "w400dp-h860dp-xhdpi")
    fun tryRemote() = shoot("try_remote", dark) { open("open_profiles", "add_device", "kind_TV", "brand_Samsung"); wait("try_works") }

    @Test @Config(qualifiers = "w400dp-h900dp-xhdpi")
    fun tvRemote() = shoot("tv_remote", dark) { open("open_profiles", "add_device", "kind_TV", "brand_Samsung", "try_works"); wait("btn_SOURCE") }

    @Test @Config(qualifiers = "w400dp-h900dp-xhdpi")
    fun acRemote() = shoot("ac_remote", light) { open("open_profiles", "add_device", "kind_AC", "brand_Toshiba", "ac_try_0", "try_works"); wait("ac_power") }

    @Test @Config(qualifiers = "w900dp-h1200dp-hdpi")
    fun tablet() = shoot("tablet", dark) { open("open_profiles", "add_device", "kind_TV", "brand_Samsung", "try_works"); wait("side_a") }

    @Test @Config(qualifiers = "w840dp-h400dp-hdpi")
    fun phoneSideways() = shoot("landscape", light) { open("open_profiles", "add_device", "kind_TV", "brand_Samsung", "try_works"); wait("side_a") }

    @Test @Config(qualifiers = "w400dp-h1100dp-xhdpi")
    fun sceneEditor() = shoot("scene_editor", light) { open("open_profiles", "open_scenes", "scene_new", "step_OK", "step_wait_5", "step_MENU") }

    @Test @Config(qualifiers = "w400dp-h1000dp-xhdpi")
    fun wifiTvAdd() = shoot("tv_add", dark) { open("open_profiles", "add_device", "kind_TV", "tv_wifi"); wait("tv_search") }

    @Test @Config(qualifiers = "w400dp-h1000dp-xhdpi")
    fun devicesAndBackup() = shoot("devices_backup", light) { open("open_profiles"); wait("backup_save") }

    @Test @Config(qualifiers = "w400dp-h900dp-xhdpi")
    fun acTry() = shoot("ac_try", dark) { open("open_profiles", "add_device", "kind_AC", "brand_Sharp"); wait("ac_try_0") }

    @Test @Config(qualifiers = "w320dp-h900dp-hdpi")
    fun acSmallLargeFont() {
        RuntimeEnvironment.setFontScale(1.6f)
        shoot("ac_small", dark) { open("open_profiles", "add_device", "kind_AC", "brand_Gree", "try_works"); wait("ac_power") }
    }

    @Test @Config(qualifiers = "w400dp-h860dp-xhdpi")
    fun devices() = shoot("devices", dark) { open("open_profiles", "add_device", "kind_AC", "brand_Toshiba", "try_works", "open_profiles") }

    @Test @Config(qualifiers = "w400dp-h1300dp-xhdpi")
    fun settings() = shoot("settings", light) { open("open_settings") }

    @Test @Config(qualifiers = "w400dp-h1000dp-xhdpi")
    fun paywallExpired() = shoot("paywall_expired", dark, api = FakeApi { System.currentTimeMillis() }.apply { trialEnds = 1 })

    @Test @Config(qualifiers = "w400dp-h1000dp-xhdpi")
    fun paywallEnglish() = shoot("paywall_en", Settings(Language.EN, theme = ThemeMode.LIGHT), api = FakeApi { System.currentTimeMillis() }) { open("trial_left"); wait("buy") }

    @Test @Config(qualifiers = "w400dp-h1300dp-xhdpi")
    fun settingsWithTrial() = shoot("settings_trial", light, api = FakeApi { System.currentTimeMillis() }) { open("open_settings") }

    @Test @Config(qualifiers = "w400dp-h860dp-xhdpi")
    fun welcome() {
        val app = ApplicationProvider.getApplicationContext<MatrixApp>()
        val graph = AppGraph(app, FakeIrTransmitter(), "shot-" + UUID.randomUUID(), null, FakeStore())
        runBlocking { graph.stores.app.updateData { AppData(dark) } }
        app.replaceGraph(graph)
        ActivityScenario.launch(MainActivity::class.java).use { s ->
            wait("welcome_next")
            save(s, "welcome")
        }
    }

    /** صور المتجر والموقع، من التطبيق نفسه: 1079x2100. */
    private fun store(lang: Language) {
        val id = lang.name.lowercase()
        val night = Settings(lang, ThemeMode.DARK)
        val day = Settings(lang, ThemeMode.LIGHT)
        shoot("store_${id}_1_remote", night) { open("open_profiles", "add_device", "kind_TV", "brand_Samsung", "try_works"); wait("btn_SOURCE") }
        shoot("store_${id}_2_add", day) { open("open_profiles", "add_device") }
        shoot("store_${id}_3_try", night) { open("open_profiles", "add_device", "kind_TV", "brand_Samsung"); wait("try_works") }
        shoot("store_${id}_4_devices", day) {
            for ((kind, brand) in listOf("TV" to "LG", "AC" to "Toshiba", "SOUND" to "Sony")) {
                open("open_profiles", "add_device", "kind_$kind", "brand_$brand", "try_works")
                wait("open_settings")
            }
            open("open_profiles")
        }
        shoot("store_${id}_5_search", night) { open("open_profiles", "add_device", "kind_TV", "auto_search", "scan_start"); wait("responded") }
    }

    @Test @Config(qualifiers = "w411dp-h800dp-420dpi")
    fun storeArabic() = store(Language.AR)

    @Test @Config(qualifiers = "w411dp-h800dp-420dpi")
    fun storeEnglish() = store(Language.EN)

    private val news = """{"messages":[{"id":"n","title":{"ar":"ريموتات جديدة وصلت","en":"New remotes"},"body":{"ar":"ضفنا تلفزيونات Hisense وTCL. افتح إضافة جهاز وجرّبها.","en":"We added Hisense and TCL TVs."},"button":{"ar":"اعرف أكتر","en":"Learn more"},"url":"https://example.com"}],"links":[{"title":{"ar":"واتساب الدعم","en":"WhatsApp"},"url":"https://wa.me/1"}],"faq":[{"q":{"ar":"بيشتغل من كام متر؟","en":"Range?"},"a":{"ar":"حوالي 5 متر، ومن غير حاجة في النص.","en":"5 m"}}]}"""

    @Test @Config(qualifiers = "w400dp-h860dp-xhdpi")
    fun announcement() = shoot("announcement", light, content = FakeContentApi(news))

    @Test @Config(qualifiers = "w400dp-h1500dp-xhdpi")
    fun serverLinks() = shoot("server_links", light, content = FakeContentApi(news)) { open("open_settings") }
}
