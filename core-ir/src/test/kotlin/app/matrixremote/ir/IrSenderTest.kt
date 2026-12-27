package app.matrixremote.ir

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class IrSenderTest {
    private val code = nec(0x807F08F7)
    private val starts = mutableListOf<Pair<Long, IrSignal>>()
    private fun TestScope.sender(tx: FakeIrTransmitter = FakeIrTransmitter()): IrSender {
        tx.onTransmit = { starts += currentTime to it }
        return IrSender(tx, StandardTestDispatcher(testScheduler), { currentTime })
    }

    @Test fun `concurrent sends never overlap`() = runTest {
        val s = sender()
        repeat(5) { launch { s.send(code) } }
        advanceUntilIdle()
        assertEquals(5, starts.size)
        starts.zipWithNext().forEach { (a, b) -> assertTrue(b.first - a.first >= a.second.durationUs / 1000) }
    }

    @Test fun `hold sends one frame then nec repeats every 108ms`() = runTest {
        val s = sender()
        val job = launch { s.hold(code, fullFrames = false) }
        delay(1000)
        job.cancelAndJoin()
        val n = starts.size
        delay(1000)
        assertEquals(n, starts.size)
        assertEquals(code.value, Nec.decode(starts[0].second.pattern))
        starts.drop(1).forEach { assertContentEquals(Nec.repeatPattern(), it.second.pattern) }
        starts.zipWithNext().forEach { (a, b) -> assertEquals(108, b.first - a.first) }
        assertTrue(n in 9..10)
    }

    @Test fun `hold can resend the full frame`() = runTest {
        val s = sender()
        val job = launch { s.hold(code, fullFrames = true) }
        delay(500)
        job.cancelAndJoin()
        assertTrue(starts.size >= 4 && starts.all { Nec.decode(it.second.pattern) == code.value })
    }

    @Test fun `an instant tap still sends its frame`() = runTest {
        val s = sender()
        val job = launch { s.hold(code, fullFrames = false) }
        testScheduler.runCurrent()
        job.cancelAndJoin()
        assertEquals(1, starts.size)
    }

    @Test fun `raw signals work at any supported carrier`() = runTest {
        val s = sender()
        s.send(IrCode.Raw(56_000, listOf(500, 500, 500)))
        assertEquals(56_000, starts.single().second.carrierHz)
    }

    @Test fun `errors are classified and the queue survives them`() = runTest {
        val tx = FakeIrTransmitter()
        val s = sender(tx)
        suspend fun kind(c: IrCode) = assertFailsWith<IrException> { s.send(c) }.kind
        assertEquals(IrErrorKind.UNSUPPORTED_CARRIER, kind(IrCode.Raw(455_000, listOf(10, 10, 10))))
        assertEquals(IrErrorKind.BAD_SIGNAL, kind(IrCode.Raw(38_000, listOf(10, 0, 10))))
        assertEquals(IrErrorKind.BAD_SIGNAL, kind(IrCode.Raw(38_000, List(3) { 900_000 })))
        tx.failAt = 1
        assertEquals(IrErrorKind.DEVICE_FAILURE, kind(code))
        s.send(code)
        tx.emitter = false
        assertEquals(IrErrorKind.NO_EMITTER, kind(code))
    }
}
