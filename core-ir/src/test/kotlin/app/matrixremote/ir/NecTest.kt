package app.matrixremote.ir

import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class NecTest {
    private fun lsb(v: Int) = listOf(v ushr 24, v ushr 16, v ushr 8).map { Nec.reverse8(it) }

    @Test fun `reference values`() {
        assertEquals(listOf(0x01, 0xFE, 0x10), lsb(nec(0x807F08F7).value))
        assertEquals(listOf(0x40, 0x40, 0x40), lsb(nec(0x020202FD).value))
        assertEquals(listOf(0x08, 0xF7, 0x0E), lsb(nec(0x10EF708F).value))
    }

    @Test fun `exact timings are sent msb first without reversal`() {
        val p = Nec.encode(nec(0x807F08F7).value)
        assertEquals(67, p.size)
        assertEquals(listOf(9000, 4500, 560, 1690, 560, 560), p.take(6))
        val bits = (0 until 32).map { if (p[3 + 2 * it] == 1690) '1' else '0' }.joinToString("")
        assertEquals("10000000011111110000100011110111", bits)
        assertEquals(560, p.last())
        assertContentEquals(intArrayOf(9000, 2250, 560), Nec.repeatPattern())
    }

    @Test fun `every code in the database round trips`() {
        val codes = TestData.db.remotes.flatMap { it.entries }.map { it.code }.filterIsInstance<IrCode.Nec>()
        assertTrue(codes.size > 350, "${codes.size}")
        for (c in codes) {
            val s = c.toSignal()
            assertEquals(38_000, s.carrierHz)
            assertEquals(67, s.pattern.size)
            assertTrue(s.pattern.all { it > 0 })
            assertEquals(c.value, Nec.decode(s.pattern))
            assertTrue(c.hasValidCommand, c.describe())
        }
    }

    @Test fun `second byte is never corrected`() {
        for (v in listOf(0x807F08F7, 0x020202FD, 0x205D08F7)) {
            assertEquals(v.toInt(), Nec.decode(Nec.encode(v.toInt())))
        }
    }

    @Test fun `decoder rejects damaged frames`() {
        val good = Nec.encode(nec(0x807F08F7).value)
        assertNull(Nec.decode(good.copyOf(40)))
        assertNull(Nec.decode(good.copyOf().also { it[0] = 4500 }))
        assertNull(Nec.decode(good.copyOf().also { it[3] = 1000 }))
        assertNull(Nec.decode(Nec.encode(0x807F0808L.toInt())))
        assertNull(Nec.decode(intArrayOf()))
    }

    @Test fun `carrier override and hex parsing`() {
        assertEquals(40_000, nec(0x807F08F7).toSignal(40_000).carrierHz)
        assertEquals(nec(0x807F08F7).value, parseHex32("807f08f7"))
        assertNull(parseHex32("0x807F08F"))
        assertNull(parseHex32("0x807F08FG"))
    }
}
