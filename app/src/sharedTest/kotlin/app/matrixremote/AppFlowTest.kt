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
import app.matrixremote.access.Access
import app.matrixremote.access.AccessApi
import app.matrixremote.data.AppGraph
import app.matrixremote.ir.AcFan
import app.matrixremote.ir.AcMode
import app.matrixremote.ir.AcProtocol
import app.matrixremote.ir.AcState
import app.matrixremote.ir.Button
import app.matrixremote.ir.DeviceKind
import app.matrixremote.ir.FakeIrTransmitter
import app.matrixremote.ir.IrCode
import app.matrixremote.ir.Nec
import app.matrixremote.ir.ScanPhase
import app.matrixremote.ir.ScanPlan
import app.matrixremote.ir.Profile
import app.matrixremote.ir.TvLink
import app.matrixremote.ir.TvType
import app.matrixremote.ir.VirtualReceiver
import app.matrixremote.ir.export
import app.matrixremote.ir.toSignal
import app.matrixremote.wifi.TvClient
import app.matrixremote.wifi.TvFound
import app.matrixremote.wifi.TvState
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.job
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
    private var receiver = VirtualReceiver(menu.address, menu.command)
    private val tx = FakeIrTransmitter(onTransmit = { receiver.receive(it) })
    private lateinit var graph: AppGraph
    private var scenario: ActivityScenario<MainActivity>? = null

    private lateinit var storeDir: String

    @Before fun setUp() = newGraph()

    private val shop = FakeStore()

    private fun newGraph(api: AccessApi? = null, content: FakeContentApi? = null, paid: Boolean = true) {
        val app = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as MatrixApp
        storeDir = "test-" + UUID.randomUUID()
        graph = AppGraph(app, tx, storeDir, api, shop, contentApi = content, paid = paid)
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

    /** من أول تشغيل أو من الرئيسية إلى موديلات ماتريكس. */
    private fun openMatrixModels(from: String = "welcome_next") {
        click(from)
        click("kind_RECEIVER")
        click("brand_Matrix")
    }

    private fun startStepScan() {
        launch()
        openMatrixModels()
        click("model_unknown")
        click("scan_advanced")
        click("mode_step")
        click("scan_start")
    }

    /** مستخدم يجيب بصدق حتى يظهر الكود النهائي. */
    private fun answerUntilFound(seenAtStart: Int = 0, onStep: (Int) -> Unit = {}) {
        var seen = seenAtStart
        repeat(40) { step ->
            val tag = await("found_continue", "ready", "no")
            onStep(step)
            when (tag) {
                "found_continue" -> return
                "ready" -> {
                    seen = receiver.reactions
                    click("ready")
                    until { !exists("ready") }
                }
                "no" -> {
                    val reacted = receiver.reactions > seen
                    seen = receiver.reactions
                    click(if (reacted) "responded" else "no")
                    until { !exists("no") }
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

    /** يحاكي قتل العملية: كل ما في الذاكرة يضيع، ولا يبقى إلا ما كُتب على القرص. */
    private fun killAndReopen() {
        scenario!!.close()
        val app = graph.context as MatrixApp
        runBlocking { graph.scope.coroutineContext.job.cancelAndJoin() }
        graph = AppGraph(app, tx, storeDir, null, shop)
        app.replaceGraph(graph)
        launch()
    }

    @Test fun everyS4ModelAndUnknownRunTheSameFullSearch() {
        val runs = mutableListOf<Pair<String, List<IrCode>>>()
        for (model in listOf(null, "S4", "S4+", "S4 V4", "S4 V5", "S4 V7")) {
            newGraph()
            tx.sent.clear()
            launch()
            openMatrixModels()
            if (model == null) click("model_unknown") else {
                click("model_$model")
                click("model_go")
            }
            click("scan_advanced")
            click("mode_step")
            click("scan_start")
            await("no")
            // بصمة الخطة تشمل كل كود بترتيبه في المستويات الستة.
            val state = runBlocking { graph.stores.scan.data.first { it.state?.phase == ScanPhase.Ready && it.state.fingerprint != "" }.state!! }
            assertEquals(model, runBlocking { graph.stores.app.data.first().model })
            assertEquals(ScanPlan.build(graph.codes.value!!.db).fingerprint, state.fingerprint)
            runs += state.fingerprint to tx.sentCodes()
            scenario!!.close()
        }
        assertEquals(1, runs.toSet().size, "$runs")
        assertEquals(16, runs[0].second.size)
    }

    @Test fun killedDuringScanContinuesAndFindsTheCode() {
        launch()
        openMatrixModels()
        click("model_unknown")
        click("scan_advanced")
        click("mode_step")
        // كود في الدفعة الثانية: الأولى بلا استجابة، والتطبيق انقفل قبل الرد على الثانية.
        val target = runBlocking { graph.codes.first { it != null }!!.plan.codeAt(20) as IrCode.Nec }
        receiver = VirtualReceiver(target.address, target.command)
        click("scan_start")
        await("no")
        assertEquals(0, receiver.reactions)
        click("no")
        until { receiver.reactions > 0 && tx.sent.size == 32 }
        await("no")
        killAndReopen()
        openMatrixModels("home_scan")
        click("model_unknown")
        val before = tx.sent.size
        click("scan_resume")
        until { tx.sent.size > before }
        // يكمل من أول الدفعة التي لم يُجب عنها، لا من أول البحث.
        assertEquals(tx.sentCodes()[16], tx.sentCodes()[before])
        answerUntilFound(seenAtStart = 1)
        rule.onNodeWithTag("found_continue").performScrollTo().assertIsDisplayed()
        val saved = runBlocking { graph.stores.scan.data.first { it.state?.phase is ScanPhase.Found }.state!! }
        assertEquals(ScanPhase.Found(target), saved.phase)
    }

    @Test fun wizardFillsMissingButtonAndItSurvivesReopening() {
        startStepScan()
        answerUntilFound()
        click("found_continue")
        click("choose_astra_dvb2")
        clickFixed("save_profile")
        await("btn_MUTE")
        assertTrue(Button.MUTE !in runBlocking { graph.stores.app.data.first().active!!.allButtons })
        click("btn_MUTE")
        click("wizard_send")
        until { tx.sent.isNotEmpty() && tx.sentCodes().last() != menu }
        val learned = tx.sentCodes().last()
        click("wizard_target")
        await("btn_MUTE")
        until { runBlocking { Button.MUTE in graph.stores.app.data.first().active!!.allButtons } }

        killAndReopen()
        await("btn_MUTE")
        val before = tx.sent.size
        click("btn_MUTE")
        until { tx.sent.size > before }
        assertEquals(learned, tx.sentCodes().last())
        assertEquals(0x10EF, (learned as IrCode.Nec).address)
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
        openMatrixModels()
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
        openMatrixModels("home_scan")
        click("model_unknown")
        await("scan_start")
        rule.onNodeWithTag("scan_start").assertIsNotEnabled()
        assertTrue(tx.sent.isEmpty())
    }

    @Test fun pastedCodesBecomeARemoteThatRepeatsVolume() {
        launch()
        click("skip")
        click("home_scan")
        click("open_import")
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

    private fun active() = runBlocking { graph.stores.app.data.first().active!! }

    @Test fun readyS4PlusRemoteWorksWithoutSearchAndCanBeEdited() {
        launch()
        openMatrixModels()
        click("model_S4+")
        click("model_ready")
        // نفس كود رفع الصوت على السهم اليمين.
        click("btn_RIGHT")
        until { tx.sent.size == 1 }
        assertEquals(IrCode.Nec(0x00FF, 0x1A), tx.sentCodes().last())
        assertEquals("S4+", runBlocking { graph.stores.app.data.first().model })

        // زر إضافي يتحط على زر ناقص، والضغط في وضع التعديل لا يرسل.
        val play = active().extras[5].code
        clickFixed("edit_start")
        click("extra_5")
        click("pick_PLAY")
        until { active().allButtons[Button.PLAY] == play }
        val up = active().allButtons.getValue(Button.UP)
        val chUp = active().allButtons.getValue(Button.CH_UP)
        click("btn_UP")
        click("edit_swap")
        click("pick_CH_UP")
        until { active().allButtons[Button.UP] == chUp && active().allButtons[Button.CH_UP] == up }
        click("btn_DOWN")
        click("edit_copy")
        click("pick_OK")
        until { active().allButtons[Button.DOWN] == active().allButtons[Button.OK] }
        click("btn_USB")
        await("edit_name")
        rule.onNodeWithTag("edit_name").performScrollTo().performTextInput("فلاشة")
        clickFixed("edit_save")
        until { active().names[Button.USB] == "فلاشة" }
        click("btn_MUTE")
        click("edit_clear")
        until { Button.MUTE !in active().allButtons }
        assertEquals(1, tx.sent.size)
        click("edit_done")

        killAndReopen()
        click("btn_PLAY")
        until { tx.sent.size == 2 }
        assertEquals(play, tx.sentCodes().last())
    }

    @Test fun arabicDoesNotMirrorTheKeypadAndEnglishWorks() {
        runBlocking {
            graph.stores.app.updateData {
                it.copy(settings = it.settings.copy(language = app.matrixremote.data.Language.AR), onboarded = true, profiles = listOf(app.matrixremote.ir.Profile("p", "p", null, "s", "", mapOf(Button.OK to menu))))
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

    @Test fun firstOpenWithoutInternetWaitsThenResultsAreSharedOnlyWithConsent() {
        val api = FakeApi { System.currentTimeMillis() }.apply { online = false }
        newGraph(api)
        launch()
        click("welcome_next")
        click("kind_TV")
        click("brand_BenQ")
        await("net_retry")
        assertTrue(tx.sent.isEmpty())
        api.online = true
        click("net_retry")
        // بدون موافقة لا يُرسل شيء.
        click("try_0")
        click("try_next")
        settle(300)
        assertTrue(api.results.isEmpty())
        click("share_results")
        until { runBlocking { graph.stores.app.data.first().settings.shareResults } }
        // تخطي ريموت من غير تجربته ليس نتيجة.
        click("try_next")
        settle(300)
        assertTrue(api.results.isEmpty())
        click("try_previous")
        click("try_0")
        click("try_next")
        until { api.results.size == 1 }
        click("try_0")
        click("try_works")
        until { api.results.size == 2 }
        assertTrue(api.results[0].startsWith("TV BenQ ") && api.results[0].endsWith(" false"), "${api.results}")
        assertTrue(api.results[1].endsWith(" true"))
    }

    @Test fun smartTvIsFoundPairedAndControlledWithoutInfrared() {
        tx.emitter = false
        val pressed = java.util.concurrent.CopyOnWriteArrayList<Button>()
        val links = java.util.concurrent.CopyOnWriteArrayList<TvLink>()
        val codes = kotlinx.coroutines.channels.Channel<String>(kotlinx.coroutines.channels.Channel.UNLIMITED)
        val app = graph.context as MatrixApp
        graph = AppGraph(
            app, tx, storeDir + "tv", null, shop, tvs = { kotlinx.coroutines.flow.flowOf(TvFound(TvType.ANDROID, "10.0.0.5", "Hall")) },
            tvFactory = { link, _ ->
                links += link
                object : TvClient {
                    override val keys = setOf(Button.OK, Button.HOME, Button.VOL_UP, Button.VOL_DOWN)
                    override suspend fun run(onState: (TvState) -> Unit, paired: (TvLink) -> Unit): Nothing {
                        if (link.token.isEmpty()) {
                            onState(TvState.EnterCode(false))
                            assertEquals("ab12cd", codes.receive())
                            paired(link.copy(token = "t", pin = "p"))
                        }
                        onState(TvState.Ready)
                        kotlinx.coroutines.awaitCancellation()
                    }
                    override suspend fun press(button: Button) { pressed += button }
                    override fun code(text: String) { codes.trySend(text) }
                }
            },
        )
        app.replaceGraph(graph)
        launch()
        click("skip")
        click("home_scan")
        click("kind_TV")
        click("tv_wifi")
        click("tv_search")
        click("tv_10.0.0.5")
        await("tv_code")
        rule.onNodeWithTag("tv_code").performScrollTo().performTextInput("AB12CD")
        click("tv_code_send")
        until { !exists("tv_code") }
        click("btn_HOME")
        until { pressed.toList() == listOf(Button.HOME) }
        until { active().tv == TvLink(TvType.ANDROID, "10.0.0.5", "t", "p") }
        assertTrue(tx.sent.isEmpty())
        // الخروج يقطع الاتصال، والرجوع يتصل بالسر المحفوظ بدون كود.
        val n = links.size
        scenario!!.moveToState(Lifecycle.State.CREATED)
        scenario!!.moveToState(Lifecycle.State.RESUMED)
        until { links.size > n && links.last().token == "t" }
        click("btn_OK")
        until { pressed.lastOrNull() == Button.OK }
        // سر الإقران لا يخرج في ملف المشاركة.
        assertTrue("\"t\"" !in active().export() && "10.0.0.5" in active().export())
    }

    @Test fun shortcutRunsItsStepsInOrderAndChannelsTypeTheirNumber() {
        val ready = graph.readyS4Plus()
        val ac = Profile("ac", "AC", null, "", "", kind = DeviceKind.AC, ac = app.matrixremote.ir.AcSetup(AcProtocol.GREE))
        runBlocking { graph.stores.app.updateData { it.copy(profiles = listOf(ready.copy(id = "r"), ac), activeId = "r", onboarded = true) } }
        launch()
        clickFixed("open_profiles")
        click("open_scenes")
        click("scene_new")
        rule.onNodeWithTag("scene_name").performScrollTo().performTextInput("Movie")
        click("step_POWER")
        click("step_wait_2")
        click("step_remove_1")
        click("step_from_ac")
        click("step_ac_true")
        click("scene_save")
        until { runBlocking { graph.stores.app.data.first().scenes.size == 1 } }
        clickFixed("back")
        clickFixed("back")
        val scene = runBlocking { graph.stores.app.data.first().scenes.single() }
        click("scene_${scene.id}")
        until { tx.sent.size == 2 }
        assertEquals(ready.allButtons[Button.POWER], tx.sentCodes().first())
        assertEquals(AcProtocol.GREE.encode(AcState(on = true), true).pattern.toList(), tx.sent.last().pattern.toList())

        click("channel_add")
        rule.onNodeWithTag("channel_name").performTextInput("News")
        rule.onNodeWithTag("channel_number").performTextInput("1a3")
        rule.onNodeWithTag("channel_save").performClick()
        click("channel_0")
        until { tx.sent.size == 4 }
        assertEquals(listOf(ready.allButtons[Button.N1], ready.allButtons[Button.N3]), tx.sent.drop(2).map { IrCode.Nec(app.matrixremote.ir.Nec.decode(it.pattern)!!) })

        // نقل كل شيء لموبايل فاضي، ثم استيراد نفس الملف مرة ثانية بلا تكرار.
        val file = runBlocking { graph.stores.app.data.first() }.let { app.matrixremote.ir.Backup.export(it.profiles, it.scenes) }
        scenario!!.close()
        newGraph()
        launch()
        click("skip")
        val vm = app.matrixremote.data.AppViewModel(graph)
        repeat(2) {
            vm.importText(file, "backup.json")
            until { vm.reports.value.isNotEmpty() }
            vm.clearReports()
        }
        val restored = runBlocking { graph.stores.app.data.first() }
        assertEquals(listOf(ready.name, "AC"), restored.profiles.map { it.name })
        assertEquals("News" to "13", restored.profiles[0].channels.single().let { it.name to it.number })
        assertEquals(listOf(restored.profiles[0].id, restored.profiles[1].id), restored.scenes.single().steps.map { it.profileId })
    }

    @Test fun airConditionerSendsItsWholeStateAndRemembersIt() {
        launch()
        click("welcome_next")
        click("kind_AC")
        click("brand_Gree")
        fun sent(protocol: AcProtocol, state: AcState, turning: Boolean) =
            assertEquals(protocol.encode(state, turning).pattern.toList(), tx.sent.last().pattern.toList())
        click("ac_try_0")
        until { tx.sent.size == 1 }
        sent(AcProtocol.GREE, AcState(on = true), true)
        click("try_works")
        await("ac_power")
        // ضغطتان سريعتان على الحرارة: ترسل النتيجة الأخيرة مرة واحدة.
        click("ac_up")
        click("ac_up")
        until { tx.sent.size == 2 }
        sent(AcProtocol.GREE, AcState(on = true, temp = 26), false)
        click("ac_mode_DRY")
        until { tx.sent.size == 3 }
        sent(AcProtocol.GREE, AcState(true, AcMode.DRY, 26), false)
        click("ac_power")
        until { tx.sent.size == 4 }
        sent(AcProtocol.GREE, AcState(false, AcMode.DRY, 26), true)
        // وهو مطفي: التعديل يُحفظ ولا يرسل، ويخرج مع التشغيل.
        click("ac_fan_HIGH")
        click("ac_swing")
        settle(600)
        assertEquals(4, tx.sent.size)

        killAndReopen()
        click("ac_power")
        until { tx.sent.size == 5 }
        sent(AcProtocol.GREE, AcState(true, AcMode.DRY, 26, AcFan.HIGH, swing = true), true)
    }

    /** جهاز غير الريسيفر: نجرب ريموتات الماركة واحدًا واحدًا، ونحفظ اللي اشتغل. */
    @Test fun expiredTrialStopsSendingKeepsRemotesAndSubscribingReopens() {
        val api = FakeApi { System.currentTimeMillis() }
        newGraph(api)
        launch()
        click("welcome_next")
        click("kind_TV")
        click("brand_Samsung")
        click("try_works")
        await("trial_left")

        api.trialEnds = System.currentTimeMillis() - 1
        runBlocking { graph.access.sync() }
        await("buy")
        assertTrue(!exists("btn_VOL_UP"))
        // الريموت المحفوظ يبقى ظاهرًا في القائمة.
        val id = runBlocking { graph.stores.app.data.first().profiles.single().id }
        click("pay_devices")
        await("device_$id")
        scenario!!.onActivity { it.onBackPressedDispatcher.onBackPressed() }

        val before = tx.sent.size
        click("plan_monthly")
        click("buy")
        until { graph.access.state.value is Access.Subscribed }
        assertEquals(listOf("monthly"), shop.bought)
        click("btn_VOL_UP")
        until { tx.sent.size > before }
    }

    @Test fun libraryRemoteIsTriedThenSaved() {
        launch()
        click("welcome_next")
        click("kind_TV")
        click("brand_Samsung")
        await("try_works")
        assertTrue(tx.sent.isEmpty())
        click("try_0")
        until { tx.sent.size == 1 }
        val sets = graph.library.sets(DeviceKind.TV, "Samsung")
        assertTrue(sets.size > 1)
        click("try_next")
        click("try_1")
        until { tx.sent.size == 2 }
        click("try_works")
        await("btn_VOL_UP")
        val p = active()
        assertEquals(DeviceKind.TV, p.kind)
        assertEquals(sets[1].entries.filter { it.button != null }.map { it.code }.toSet(), p.buttons.values.toSet())
        click("btn_VOL_UP")
        until { tx.sent.size == 3 }
        assertEquals(p.allButtons.getValue(Button.VOL_UP).toSignal().pattern.toList(), tx.sent.last().pattern.toList())

        // جهاز ثاني، والتنقل بينهما من الشاشة الرئيسية.
        clickFixed("open_profiles")
        click("add_device")
        click("kind_RECEIVER")
        click("brand_Matrix")
        click("model_S4+")
        click("model_ready")
        click("switch_${p.id}")
        until { active().id == p.id }
        killAndReopen()
        await("btn_VOL_UP")
        assertEquals(p.id, active().id)
    }

    @Test fun afterTheLastRemoteTheAutomaticSearchIsOffered() {
        launch()
        click("welcome_next")
        click("kind_PROJECTOR")
        val brand = graph.library.brands(DeviceKind.PROJECTOR).first()
        click("brand_$brand")
        repeat(graph.library.sets(DeviceKind.PROJECTOR, brand).size) { click("try_next") }
        assertTrue(!exists("try_works"))
        click("auto_search")
        click("scan_advanced")
        await("level_1")
        assertTrue(!exists("level_3"))
    }

    /** بحث لتلفزيون لا يمسح مكان بحث الريسيفر، ويرسل بروتوكولات غير NEC، وينتهي بريموت محفوظ. */
    @Test fun searchForAnotherKindKeepsItsOwnPlace() {
        startStepScan()
        await("no")
        click("no")
        await("no")
        click("pause_scan")
        await("scan_resume")
        val receiverPlace = runBlocking { graph.stores.scan.data.first { (it.state?.position ?: 0) > 0 }.state!!.position }

        fun back() { scenario!!.onActivity { it.onBackPressedDispatcher.onBackPressed() }; rule.waitForIdle() }
        back()
        click("home_scan")
        click("kind_TV")
        val sony = graph.library.sets(DeviceKind.TV, "Sony").first()
        val target = sony.deviceTestEntry { false }!!.code.toSignal().pattern.toList()
        var reactions = 0
        tx.onTransmit = { if (it.pattern.toList() == target) reactions++ }
        click("auto_search")
        click("scan_advanced")
        click("mode_step")
        click("scan_start")
        var seen = 0
        for (i in 0..60) {
            when (await("found_continue", "ready", "no")) {
                "found_continue" -> break
                "ready" -> {
                    seen = reactions
                    click("ready")
                    until { !exists("ready") }
                }
                "no" -> {
                    val reacted = reactions > seen
                    seen = reactions
                    click(if (reacted) "responded" else "no")
                    until { !exists("no") }
                }
            }
        }
        click("found_continue")
        click("choose_${sony.id}")
        clickFixed("save_profile")
        await("btn_MUTE")
        assertEquals(DeviceKind.TV, active().kind)
        assertEquals(sony.entries.filter { it.button != null }.map { it.code }.toSet(), active().buttons.values.toSet())

        openMatrixModels2()
        await("scan_resume")
        assertEquals(receiverPlace, runBlocking { graph.stores.scan.data.first().state!!.position })
    }

    private fun openMatrixModels2() {
        clickFixed("open_profiles")
        openMatrixModels("add_device")
        click("model_unknown")
    }

    /** كل ما ينشره صاحب التطبيق من اللوحة يظهر على الشاشة بلا تحديث للتطبيق. */
    @Test fun testBuildReadsTheDashboardButNeverLocks() {
        val content = FakeContentApi().apply { online = false }
        newGraph(api = FakeApi { error("must not be called") }, content = content, paid = false)
        assertTrue(!graph.access.enforced)
        assertEquals(app.matrixremote.access.Access.Open, graph.access.state.value)
        launch()
        click("skip")
        clickFixed("open_settings")
        click("content_sync")
        content.online = true
        click("content_sync")
        await("content_synced")
        assertTrue(runBlocking { graph.stores.access.data.first() }.server == null)
    }

    @Test fun dashboardContentReachesTheScreens() {
        val hiddenBrand = graph.library.brands(DeviceKind.TV).first { graph.library.sets(DeviceKind.TV, it).size == 1 }
        val hiddenRemote = graph.library.sets(DeviceKind.TV, hiddenBrand).single().id
        val content = FakeContentApi(
            """{"messages":[{"id":"n1","title":{"ar":"خبر","en":"News"},"body":{"ar":"نص","en":"Text"}}],"faq":[{"q":{"ar":"سؤال؟","en":"Question?"},"a":{"ar":"إجابة","en":"Answer"}}],
            "texts":{"add_title":{"ar":"اختار جهازك دلوقتي","en":"Pick it now"}},"hidden":["$hiddenRemote"],"popular":{"TV":["Hisense"]},"ac":[{"brand":"Nileko","protocols":["GREE"]}],"hiddenKinds":["OTHER"],"off":["wifiTv"]}""",
            """[{"kind":"TV","brand":"Hisense","model":"EN2","ir":"Filetype: IR signals file\nname: Mute\ntype: parsed\nprotocol: NEC\naddress: 04 00 00 00\ncommand: 08 00 00 00\n"}]""",
        )
        newGraph(content = content)
        runBlocking { graph.content.sync() }
        launch()
        click("welcome_next")
        await("kind_TV")
        assertTrue(!exists("kind_OTHER"))
        assertTrue(rule.onAllNodes(hasText("اختار جهازك دلوقتي")).fetchSemanticsNodes().size + rule.onAllNodes(hasText("Pick it now")).fetchSemanticsNodes().size == 1)
        click("kind_TV")
        await("brand_Hisense")
        assertTrue(!exists("tv_wifi"))
        assertEquals("Hisense", runBlocking { graph.brands(DeviceKind.TV) }.first())
        assertTrue(hiddenBrand !in runBlocking { graph.brands(DeviceKind.TV) })
        assertTrue("Nileko" in runBlocking { graph.brands(DeviceKind.AC) })
        click("brand_Hisense")
        click("try_0")
        until { tx.sent.isNotEmpty() }
        click("try_works")
        await("announcement")
        click("announcement_close")
        until { !exists("announcement") }
        assertTrue(runBlocking { graph.codesFor(DeviceKind.TV) }.db.remotes.any { "Hisense" in it.name })
    }
}
