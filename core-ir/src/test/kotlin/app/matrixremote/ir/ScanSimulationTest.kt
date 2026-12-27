package app.matrixremote.ir

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.minutes

/** البحث كاملًا ضد ريسيفر وهمي يفك النمط المرسل، ومستخدم وهمي يرى رد فعله بتأخير. */
@OptIn(ExperimentalCoroutinesApi::class)
class ScanSimulationTest {
    private val plan = TestData.plan
    private val engine = ScanEngine(plan)

    private inner class Sim(val scope: TestScope, val rx: VirtualReceiver, start: ScanState) {
        val tx = FakeIrTransmitter(onTransmit = { rx.receive(it) })
        val sender = IrSender(tx, StandardTestDispatcher(scope.testScheduler), { scope.currentTime })
        var saved: String = ""
        val phases = mutableListOf<ScanPhase>()
        val runner = ScanRunner(engine, start, { c, hz -> sender.send(c, hz) }, { saved = Json.encodeToString(it) })

        fun CoroutineScope.runnerJob() = launch { runner.run() }

        /** يعيش مع البحث حتى نهايته. [reactionMs] تأخير يد المستخدم. */
        suspend fun play(reactionMs: Long = 600, onPhase: (ScanState) -> Boolean = { true }): ScanPhase {
            var seenAtStep = rx.reactions
            var handled = rx.reactions
            var stepSince = scope.currentTime
            var last: ScanPhase? = null
            while (true) {
                val s = runner.state.value
                val p = s.phase
                if (p != last) {
                    phases += p
                    last = p
                    stepSince = scope.currentTime
                    if (!onPhase(s)) return p
                }
                when (p) {
                    ScanPhase.Sending, ScanPhase.BatchPause -> if (rx.reactions > handled) {
                        delay(reactionMs)
                        handled = rx.reactions
                        runner.submit(ScanEvent.Responded)
                    }
                    ScanPhase.AskBatch -> {
                        delay(300)
                        runner.submit(if (rx.reactions > handled) ScanEvent.Responded else ScanEvent.NoResponse)
                        handled = rx.reactions
                    }
                    ScanPhase.NarrowReady -> {
                        seenAtStep = rx.reactions
                        runner.submit(ScanEvent.Continue)
                    }
                    ScanPhase.NarrowAsk -> {
                        delay(300)
                        runner.submit(if (rx.reactions > seenAtStep) ScanEvent.Responded else ScanEvent.NoResponse)
                        handled = rx.reactions
                    }
                    is ScanPhase.LevelGate, ScanPhase.PowerGate, ScanPhase.NotConfirmed, is ScanPhase.Failed -> {
                        if (rx.reactions > handled && p !is ScanPhase.Failed && p != ScanPhase.NotConfirmed) {
                            handled = rx.reactions
                            runner.submit(ScanEvent.Responded)
                        } else runner.submit(ScanEvent.Continue)
                    }
                    is ScanPhase.Found, ScanPhase.Exhausted -> return p
                    else -> Unit
                }
                delay(20)
                check(scope.currentTime - stepSince < 600_000) { "stuck in $p" }
            }
        }
    }

    private fun sim(
        rx: VirtualReceiver, mode: ScanMode, level: Int = 1, reactionMs: Long = 600,
        check: Sim.(ScanPhase) -> Unit,
    ) = runTest(timeout = 3.minutes) {
        val sim = Sim(this, rx, engine.initial(mode, level = level))
        val job = with(sim) { backgroundScope.runnerJob() }
        sim.runner.submit(ScanEvent.Start)
        val end = sim.play(reactionMs)
        job.cancel()
        sim.check(end)
    }

    private fun receiverFor(code: IrCode) = (code as IrCode.Nec).let { VirtualReceiver(it.address, it.command) }

    @Test fun `found in every level in both modes`() {
        for (level in plan.levels) for (mode in ScanMode.entries) {
            for (index in listOf(0, level.codes.size / 2, level.codes.size - 1)) {
                val target = level.codes[index]
                // المستوى 6 طويل، فنبدأ منه بدل إعادة ما قبله. الباقي يبدأ من المستوى 1.
                sim(receiverFor(target), mode, if (level.number == 6) 6 else 1) { end ->
                    assertEquals(ScanPhase.Found(target), end, "level ${level.number} index $index $mode")
                }
            }
        }
    }

    @Test fun `not found anywhere ends as exhausted after every code once`() =
        sim(VirtualReceiver(0x1234, 0x99), ScanMode.FAST) { end ->
            assertEquals(ScanPhase.Exhausted, end)
            assertEquals(plan.levels.flatMap { it.codes }, tx.sentCodes())
            assertEquals(listOf(4, 5, 6), phases.filterIsInstance<ScanPhase.LevelGate>().map { it.level })
            assertEquals(1, phases.count { it == ScanPhase.PowerGate })
        }

    @Test fun `power is never sent before the last gate`() =
        sim(VirtualReceiver(0x1234, 0x99), ScanMode.FAST) {
            val firstPower = tx.sentCodes().indexOfFirst { it in TestData.db.powerCodes }
            assertTrue(firstPower >= plan.levels[5].powerTail!!, "$firstPower")
        }

    @Test fun `late user is still found`() {
        for (delayMs in listOf(0L, 1500, 2500, 5000)) for (index in listOf(0, 15, 16, 37, 100)) {
            sim(receiverFor(plan.codeAt(index)), ScanMode.FAST, reactionMs = delayMs) { end ->
                assertEquals(ScanPhase.Found(plan.codeAt(index)), end, "delay $delayMs index $index")
            }
        }
    }

    @Test fun `accidental press resumes without losing or claiming anything`() = runTest(timeout = 3.minutes) {
        val target = plan.codeAt(90)
        val sim = Sim(this, receiverFor(target), engine.initial(ScanMode.FAST))
        val job = with(sim) { backgroundScope.runnerJob() }
        sim.runner.submit(ScanEvent.Start)
        delay(3000)
        sim.runner.submit(ScanEvent.Responded)
        assertEquals(ScanPhase.Found(target), sim.play())
        assertTrue(ScanPhase.NotConfirmed in sim.phases)
        job.cancel()
    }

    @Test fun `one wrong answer while narrowing is recovered`() {
        // نعكس كل إجابة على حدة والمطلوب أن يصل دائمًا للكود الصحيح.
        for (index in 0 until 32) for (wrong in 0 until 7) {
            val target = plan.codeAt(index)
            var s = engine.initial(ScanMode.STEP).copy(
                position = 32, batchStart = 16, previousBatchStart = 0, phase = ScanPhase.AskBatch,
            )
            s = engine.reduce(s, ScanEvent.Responded)
            var step = 0
            while (step < 60) {
                if (s.phase is ScanPhase.Found || s.phase == ScanPhase.NotConfirmed) break
                s = engine.reduce(s, ScanEvent.Continue)
                val truth = target in s.narrowing!!.test
                while (s.phase is ScanPhase.NarrowSending) s = engine.onSent(s)
                val answer = if (step == wrong) !truth else truth
                s = engine.reduce(s, if (answer) ScanEvent.Responded else ScanEvent.NoResponse)
                step++
            }
            val foundTarget = s.phase == ScanPhase.Found(target)
            assertTrue(foundTarget, "index $index wrong $wrong must recover")
        }
    }

    @Test fun `failed confirmation never reports success`() {
        var s = engine.initial(ScanMode.STEP).copy(
            phase = ScanPhase.NarrowReady,
            narrowing = Narrowing(listOf(plan.codeAt(0)), listOf(plan.codes(0, 2), plan.codes(0, 1)), 0, anyYes = true),
        )
        fun step(e: ScanEvent) {
            s = engine.reduce(s, ScanEvent.Continue)
            while (s.phase is ScanPhase.NarrowSending) s = engine.onSent(s)
            s = engine.reduce(s, e)
        }
        step(ScanEvent.Responded)
        assertEquals(1, s.narrowing?.confirmations)
        step(ScanEvent.NoResponse)
        assertEquals(ScanPhase.NarrowReady, s.phase)
        assertEquals(2, s.narrowing?.candidates?.size)
        assertEquals(0, s.narrowing?.confirmations)
    }

    @Test fun `stop and resume from the saved state after the process dies`() = runTest(timeout = 3.minutes) {
        val target = plan.levels[2].codes[200]
        val rx = receiverFor(target)
        val first = Sim(this, rx, engine.initial(ScanMode.FAST))
        val job = with(first) { backgroundScope.runnerJob() }
        first.runner.submit(ScanEvent.Start)
        delay(10_000)
        job.cancel()
        val sentAtStop = first.tx.sent.size
        delay(5_000)
        assertEquals(sentAtStop, first.tx.sent.size, "إرسال بعد الإيقاف")

        val restored = engine.restore(Json.decodeFromString<ScanState>(first.saved))
        assertEquals(ScanPhase.Ready, restored.phase)
        assertTrue(restored.position in (sentAtStop - 32)..sentAtStop, "${restored.position} vs $sentAtStop")
        val second = Sim(this, rx, restored)
        val job2 = with(second) { backgroundScope.runnerJob() }
        second.runner.submit(ScanEvent.Start)
        assertEquals(ScanPhase.Found(target), second.play())
        val sent = (first.tx.sentCodes() + second.tx.sentCodes()).toSet()
        assertTrue(plan.codes(0, plan.levels[2].start + 200).all { it in sent }, "كود ضاع عند الإكمال")
        job2.cancel()
    }

    @Test fun `resume in the middle of narrowing`() = runTest(timeout = 3.minutes) {
        val target = plan.codeAt(20)
        val rx = receiverFor(target)
        val first = Sim(this, rx, engine.initial(ScanMode.STEP))
        val job = with(first) { backgroundScope.runnerJob() }
        first.runner.submit(ScanEvent.Start)
        first.play { s -> (s.narrowing?.candidates?.size ?: 99) > 8 }
        job.cancel()
        val restored = engine.restore(Json.decodeFromString<ScanState>(first.saved))
        assertEquals(ScanPhase.NarrowReady, restored.phase)
        val second = Sim(this, rx, restored)
        val job2 = with(second) { backgroundScope.runnerJob() }
        assertEquals(ScanPhase.Found(target), second.play())
        job2.cancel()
    }

    @Test fun `saved state from an older database restarts the same level`() {
        val s = engine.initial(ScanMode.FAST, level = 5).copy(fingerprint = "old", position = plan.levels[4].start + 700, level = 5)
        val r = engine.restore(s)
        assertEquals(plan.levels[4].start, r.position)
        assertEquals(plan.fingerprint, r.fingerprint)
    }

    @Test fun `device failure pauses, keeps the position and can be retried`() = runTest(timeout = 3.minutes) {
        val target = plan.codeAt(40)
        val sim = Sim(this, receiverFor(target), engine.initial(ScanMode.FAST))
        sim.tx.failAt = 10
        val job = with(sim) { backgroundScope.runnerJob() }
        sim.runner.submit(ScanEvent.Start)
        assertEquals(ScanPhase.Found(target), sim.play())
        val failed = assertIs<ScanPhase.Failed>(sim.phases.first { it is ScanPhase.Failed })
        assertEquals(IrErrorKind.DEVICE_FAILURE, failed.kind)
        assertEquals(plan.codes(0, 30), sim.tx.sentCodes().take(30))
        job.cancel()
    }

    @Test fun `other carrier reaches a receiver that needs it`() = runTest(timeout = 3.minutes) {
        val c = plan.codeAt(5) as IrCode.Nec
        val sim = Sim(this, VirtualReceiver(c.address, c.command, 40_000), engine.initial(ScanMode.FAST, carrierHz = 40_000))
        val job = with(sim) { backgroundScope.runnerJob() }
        sim.runner.submit(ScanEvent.Start)
        assertEquals(ScanPhase.Found(c), sim.play())
        job.cancel()
    }

    @Test fun `measured speed drives the estimate`() = runTest(timeout = 3.minutes) {
        val sim = Sim(this, VirtualReceiver(0x1234, 0x99), engine.initial(ScanMode.FAST))
        sim.tx.onTransmit = { }
        val slow = ScanRunner(engine, engine.initial(ScanMode.FAST), { c, hz -> sim.sender.send(c, hz).also { delay(400) } }, {})
        val job = backgroundScope.launch { slow.run() }
        slow.submit(ScanEvent.Start)
        delay(60_000)
        assertTrue(slow.msPerCode.value > 350, "${slow.msPerCode.value}")
        assertTrue(slow.remainingMs(plan.levels[0].end + 1000) > 1000 * 350)
        try { job.cancel() } catch (_: CancellationException) { }
    }
}
