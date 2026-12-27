package app.matrixremote

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.lifecycle.Lifecycle
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.matrixremote.data.AppGraph
import app.matrixremote.ir.Button
import app.matrixremote.ir.FakeIrTransmitter
import app.matrixremote.ir.IrCode
import app.matrixremote.ir.Nec
import app.matrixremote.ir.VirtualReceiver
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.util.UUID
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** مسار المستخدم كاملًا على الشاشة الفعلية، بجهاز إرسال وهمي وريسيفر وهمي. */
@RunWith(AndroidJUnit4::class)
class AppFlowTest {
    @get:Rule val rule = createEmptyComposeRule()

    private val menu = IrCode.Nec(0x10EF, 0x70)
    private val receiver = VirtualReceiver(menu.address, menu.command)
    private val tx = FakeIrTransmitter(onTransmit = { receiver.receive(it) })
    private lateinit var graph: AppGraph
    private var scenario: ActivityScenario<MainActivity>? = null

    @Before fun setUp() {
        val app = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as MatrixApp
        graph = AppGraph(app, tx, "test-" + UUID.randomUUID())
        app.replaceGraph(graph)
    }

    @After fun tearDown() { scenario?.close() }

    private fun until(condition: () -> Boolean) = rule.waitUntil(10_000) {
        rule.waitForIdle()
        condition()
    }

    /** يترك التطبيق يعمل مدة حقيقية، حتى على Robolectric حيث الـ main looper لا يتحرك وحده. */
    private fun settle(ms: Long) {
        val end = System.nanoTime() + ms * 1_000_000
        while (System.nanoTime() < end) {
            rule.waitForIdle()
            Thread.sleep(10)
        }
    }

    private fun launch() { scenario = ActivityScenario.launch(MainActivity::class.java) }

    private fun exists(tag: String) = rule.onAllNodes(hasTestTag(tag)).fetchSemanticsNodes().isNotEmpty()
    private fun await(vararg tags: String): String {
        rule.waitUntil(20_000) { tags.any(::exists) }
        return tags.first(::exists)
    }
    private fun click(tag: String) {
        await(tag)
        rule.onAllNodes(hasTestTag(tag)).onFirst().performScrollTo().performClick()
        rule.waitForIdle()
    }
    private fun clickFixed(tag: String) {
        await(tag)
        rule.onNodeWithTag(tag).performClick()
        rule.waitForIdle()
    }

    private fun startStepScan() {
        launch()
        click("welcome_next")
        click("model_unknown")
        click("mode_step")
        click("scan_start")
    }

    /** مستخدم يجيب بصدق حتى يظهر الكود النهائي. */
    private fun answerUntilFound(onStep: (Int) -> Unit = {}) {
        var seen = 0
        repeat(40) { step ->
            val tag = await("found_continue", "ready", "no")
            onStep(step)
            when (tag) {
                "found_continue" -> return
                "ready" -> { seen = receiver.reactions; click("ready") }
                "no" -> {
                    val reacted = receiver.reactions > seen
                    seen = receiver.reactions
                    click(if (reacted) "responded" else "no")
                }
            }
        }
        error("not found after 40 steps")
    }

    @Test fun firstRunToSavedRemote() {
        startStepScan()
        answerUntilFound()
        click("found_continue")
        click("choose_astra_dvb2")
        clickFixed("save_profile")

        await("btn_MENU")
        val before = tx.sent.size
        click("btn_OK")
        until { tx.sent.size > before }
        assertEquals(IrCode.Nec(0x10EF, 0xA8), tx.sentCodes().last())

        // محفوظ فعلًا، والزر الناقص يفتح المعالج.
        val saved = runBlocking { graph.stores.app.data.first() }
        assertEquals(menu, saved.active!!.allButtons[Button.MENU])
        click("btn_MUTE")
        await("wizard_send")
        val n = tx.sent.size
        click("wizard_send")
        until { tx.sent.size > n }
        click("wizard_skip")
        click("wizard_target")
        await("btn_MUTE")
        until { runBlocking { Button.MUTE in graph.stores.app.data.first().active!!.allButtons } }
    }

    @Test fun rotationDuringScanKeepsGoing() {
        startStepScan()
        answerUntilFound { step ->
            if (step < 4) {
                scenario!!.recreate()
                rule.waitForIdle()
                await("found_continue", "ready", "no")
            }
        }
        rule.onNodeWithTag("found_continue").performScrollTo().assertIsDisplayed()
    }

    @Test fun leavingTheAppStopsSendingAndResumeWorks() {
        launch()
        click("welcome_next")
        click("model_unknown")
        click("scan_start")
        // بعد أول دفعة كاملة، لأن الدفعة المقطوعة تعاد من أولها.
        until { tx.sent.size >= 20 }
        scenario!!.moveToState(Lifecycle.State.CREATED)
        settle(300)
        val stopped = tx.sent.size
        settle(800)
        assertEquals(stopped, tx.sent.size)
        scenario!!.moveToState(Lifecycle.State.RESUMED)
        click("scan_resume")
        until { tx.sent.size > stopped }
    }

    @Test fun phoneWithoutInfrared() {
        tx.emitter = false
        launch()
        await("no_ir")
        assertTrue(!exists("welcome_next"))
        click("skip")
        click("home_scan")
        click("model_unknown")
        await("scan_start")
        rule.onNodeWithTag("scan_start").assertIsNotEnabled()
        assertTrue(tx.sent.isEmpty())
    }

    @Test fun pastedCodesBecomeARemoteThatRepeatsVolume() {
        launch()
        click("skip")
        clickFixed("open_profiles")
        await("paste")
        rule.onNodeWithTag("paste").performScrollTo().performTextInput("not a code")
        click("import_do")
        await("import_error")
        clickFixed("import_close")
        rule.onNodeWithTag("paste").performScrollTo().performTextInput("\nVOL+ 0x807FE817\nMENU 0x807F08F7\n")
        click("import_do")
        await("import_save")
        rule.onNodeWithTag("import_save").performClick()
        until { runBlocking { graph.stores.app.data.first().profiles.size == 1 } }
        scenario!!.onActivity { it.onBackPressedDispatcher.onBackPressed() }
        await("btn_VOL_UP")
        val before = tx.sent.size
        rule.onNodeWithTag("btn_VOL_UP").performScrollTo().performTouchInput { down(center) }
        rule.mainClock.advanceTimeBy(500)
        until { tx.sent.size >= before + 3 }
        rule.onNodeWithTag("btn_VOL_UP").performTouchInput { up() }
        val held = tx.sent.drop(before)
        assertEquals(IrCode.Nec(0x807F, 0xE8).value, Nec.decode(held[0].pattern))
        assertTrue(Nec.isRepeat(held[1].pattern))
        settle(200)
        val end = tx.sent.size
        settle(400)
        assertEquals(end, tx.sent.size)
    }

    @Test fun arabicDoesNotMirrorTheKeypadAndEnglishWorks() {
        runBlocking {
            graph.stores.app.updateData {
                it.copy(onboarded = true, profiles = listOf(app.matrixremote.ir.Profile("p", "p", null, "s", "", mapOf(Button.OK to menu))))
            }
        }
        launch()
        fun left(tag: String) = rule.onNodeWithTag(tag).fetchSemanticsNode().positionInRoot.x
        fun check() {
            await("btn_1")
            assertTrue(left("btn_1") < left("btn_2") && left("btn_2") < left("btn_3"))
            assertTrue(left("btn_LEFT") < left("btn_OK") && left("btn_OK") < left("btn_RIGHT"))
            assertTrue(left("btn_VOL_UP") < left("btn_CH_UP"))
        }
        check()
        clickFixed("open_settings")
        click("lang_en")
        until { rule.onAllNodes(hasText("Language")).fetchSemanticsNodes().isNotEmpty() }
        scenario!!.onActivity { it.onBackPressedDispatcher.onBackPressed() }
        check()
    }
}
