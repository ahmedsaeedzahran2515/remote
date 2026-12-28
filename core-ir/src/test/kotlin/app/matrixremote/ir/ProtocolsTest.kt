package app.matrixremote.ir

import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

/** التوقعات محسوبة يدويًا من وصف كل بروتوكول، لا من الكود المختبَر. */
class ProtocolsTest {
    private fun signal(p: IrProtocol, a: Int, c: Int, toggle: Boolean = false) = IrCode.Coded(p, a, c).toSignal(toggle = toggle)

    /** يفك إشارة بطول الفراغ: أطول من [limit] يساوي 1. يرجع البايتات، البت الأدنى أولًا. */
    private fun bytes(p: IntArray, limit: Int): List<Int> =
        p.drop(3).filterIndexed { i, _ -> i % 2 == 0 }.map { if (it > limit) 1 else 0 }
            .chunked(8).map { it.foldIndexed(0) { i, v, b -> v or (b shl i) } }

    @Test fun samsung() {
        val s = signal(IrProtocol.SAMSUNG32, 0x07, 0x02)
        assertEquals(38_000, s.carrierHz)
        assertEquals(listOf(4500, 4500, 550), s.pattern.take(3))
        assertEquals(67, s.pattern.size)
        assertEquals(listOf(0x07, 0x07, 0x02, 0xFD), bytes(s.pattern, 1000))
    }

    @Test fun kaseikyo() {
        // باناسونيك: شركة 0x2002 وparity صفر. الجهاز 0x80 والأمر 0x3D أشهر كود Power.
        val s = signal(IrProtocol.KASEIKYO, 0x2002 shl 8 or 0x80, 0x3D)
        assertEquals(99, s.pattern.size)
        assertEquals(listOf(0x02, 0x20, 0x80, 0xD0, 0x03, 0x80 xor 0xD0 xor 0x03), bytes(s.pattern, 860))
    }

    @Test fun sonySendsThreeFramesEvery45ms() {
        val s = signal(IrProtocol.SIRC12, 1, 0x15)
        val one = listOf(2400, 600, 1200, 600, 600, 600, 1200, 600, 600, 600, 1200, 600, 600, 600, 600, 600, 1200, 600, 600, 600, 600, 600, 600, 600, 600)
        assertEquals(40_000, s.carrierHz)
        assertEquals(one, s.pattern.take(25))
        assertEquals(45_000, s.pattern.take(26).sum())
        assertEquals(one, s.pattern.drop(26).take(25))
        assertEquals(77, s.pattern.size)
    }

    @Test fun rc5AndToggle() {
        // 11 0 00000 001100: عنوان 0 أمر 12 (Power).
        val h = 888
        assertEquals(
            listOf(h, h, 2 * h, h, h, h, h, h, h, h, h, h, h, h, h, h, h, 2 * h, h, h, 2 * h, h, h),
            signal(IrProtocol.RC5, 0, 12).pattern.toList(),
        )
        assertNotEquals(signal(IrProtocol.RC5, 0, 12).pattern.toList(), signal(IrProtocol.RC5, 0, 12, toggle = true).pattern.toList())
        assertEquals(36_000, signal(IrProtocol.RC5, 0, 12).carrierHz)
    }

    @Test fun rc6HeaderAndLength() {
        val p = signal(IrProtocol.RC6, 0, 12).pattern
        assertEquals(listOf(2666, 889, 444, 888), p.take(4))
        // بداية + 3 وضع + toggle مضاعف + 16 بت، ناقص الفراغ الأخير المحذوف لو وُجد.
        val body = p.drop(2).sum()
        assertTrue(body in listOf(444 * 44, 444 * 43), "$body")
    }

    @Test fun pioneerSendsTwoFrames() {
        val p = signal(IrProtocol.PIONEER, 0xAF, 0x36).pattern
        assertEquals(135, p.size)
        assertEquals(listOf(0xAF, 0x50, 0x36, 0xC9), bytes(p.copyOf(67), 1000))
    }

    @Test fun nec42() {
        assertEquals(3 + 42 * 2, signal(IrProtocol.NEC42, 0x7B, 0).pattern.size)
    }

    @Test fun outOfRangeValuesAreRejectedOnImport() {
        assertFalse(IrCode.Coded(IrProtocol.RC5, 32, 1).isValid)
        assertFalse(IrCode.Coded(IrProtocol.SAMSUNG32, 1, -1).isValid)
        val p = Profile("p", "p", null, "", "", mapOf(Button.OK to IrCode.Coded(IrProtocol.RC5, 1, 99)))
        assertEquals(ImportError.CORRUPT, (Importers.import(p.export(), "a.json") as ImportResult.Failure).error)
        val good = p.copy(buttons = mapOf(Button.OK to IrCode.Coded(IrProtocol.RC5, 1, 9)))
        assertEquals(good.buttons, (Importers.import(good.export(), "a.json") as ImportResult.ProfileSuccess).profile.buttons)
    }

    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    /** ضغطتان متتاليتان (مثل 1 ثم 1 في 11) لازم يختلف فيهما بت toggle. */
    @Test fun senderFlipsToggleBetweenPresses() = runTest {
        val tx = FakeIrTransmitter()
        val sender = IrSender(tx, StandardTestDispatcher(testScheduler), { currentTime })
        val code = IrCode.Coded(IrProtocol.RC5, 0, 1)
        repeat(3) { sender.send(code) }
        val p = tx.sent.map { it.pattern.toList() }
        assertNotEquals(p[0], p[1])
        assertEquals(p[0], p[2])
    }
}
