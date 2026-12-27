package app.matrixremote.ir

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.currentTime
import kotlinx.serialization.json.Json

/** بحث حقيقي بوقت وهمي: ريسيفر يفك النمط المرسل، ومستخدم يرى رد فعله بتأخير. */
@OptIn(ExperimentalCoroutinesApi::class)
internal class ScanSim(engine: ScanEngine, val scope: TestScope, val rx: VirtualReceiver, start: ScanState) {
    /** عدد الأكواد والوقت عند أول استجابة من الريسيفر. */
    var firstReactionCount: Int? = null
    var firstReactionMs: Long? = null
    val tx: FakeIrTransmitter = FakeIrTransmitter()

    init {
        tx.onTransmit = {
            rx.receive(it)
            if (rx.reactions > 0 && firstReactionCount == null) {
                firstReactionCount = tx.sent.size
                firstReactionMs = scope.currentTime
            }
        }
    }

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
