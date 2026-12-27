package app.matrixremote.ir

import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class CodeDatabaseTest {
    private val matrix = TestData.matrix

    @Test fun `attached file is read with its own structure`() {
        assertEquals(6, matrix.remotes.size)
        assertEquals(23, matrix.models.size)
        assertEquals(11, matrix.scanOrder.size)
        assertEquals(1, matrix.conflicts.size)
        assertEquals(listOf("Combo K5"), matrix.models.filter { it.isBluetooth }.map { it.model.substringAfter(": ") })
    }

    @Test fun `null buttons stay without a code`() {
        var nulls = 0
        for (r in matrix.remotes) {
            val set = CodeDatabase.toSet(r)
            for ((key, c) in r.buttons) {
                val b = assertNotNull(Button.fromKey(key), key)
                if (c == null) {
                    nulls++
                    assertNull(set.codeFor(b), "${r.id} $key")
                } else {
                    assertEquals(parseHex32(c.nec32Msb), (set.codeFor(b) as IrCode.Nec).value)
                }
            }
        }
        assertTrue(nulls > 0)
    }

    @Test fun `unlabelled codes never get a name`() {
        for (r in matrix.remotes) {
            val set = CodeDatabase.toSet(r)
            assertEquals(r.unlabelled.size, set.entries.count { it.label == null && it.button == null })
        }
    }

    @Test fun `raw captures in the file agree with the stated value`() {
        var checked = 0
        for (r in matrix.remotes) for (c in r.buttons.values.filterNotNull() + r.otherLabelled + r.unlabelled) {
            val raw = c.sourceCode?.jsonObject?.get("raw_us")?.jsonPrimitive?.content ?: continue
            assertEquals(parseHex32(c.nec32Msb), Nec.decode(raw.split(" ").map { it.toInt() }.toIntArray()), "${r.id} ${c.sourceLabel}")
            checked++
        }
        assertTrue(checked > 100, "$checked")
    }

    @Test fun `every code carries source and confidence`() {
        for (r in TestData.db.remotes) {
            assertTrue(r.source.startsWith("https://"), r.id)
            assertEquals("ضعيف", r.confidence, r.id)
            assertTrue(r.license.isNotBlank())
        }
    }

    @Test fun `only distributable licenses are bundled`() {
        assertTrue(TestData.satellite.remotes.all { it.license == "CC0-1.0" || it.license == "irdb" })
        assertTrue(TestData.satellite.remotes.none { "_Converted_" in it.source })
    }

    @Test fun `twenty distinct menu commands led by the attached file`() {
        val m = TestData.db.menuCommands
        assertEquals(20, m.distinct().size)
        assertTrue(m.take(4).containsAll(listOf(0x02, 0x08)))
    }

    @Test fun `power is recognised from any source`() {
        assertTrue(TestData.db.isPower(nec(0x020250AF)))
        assertTrue(TestData.db.isPower(nec(0x10EF50AF)))
        assertFalse(TestData.db.isPower(nec(0x020202FD)))
        for (l in listOf("KEY_POWER", "Power_off", "Standby", "On/Off", "PWR", "Power TV")) assertTrue(Button.looksLikePower(l), l)
        for (l in listOf("Menu", "Info", "Down", "Page Down")) assertFalse(Button.looksLikePower(l), l)
    }

    @Test fun `conflicting names are all kept`() {
        assertEquals(setOf("KEY_MUTE", "PAUSE"), TestData.db.labelsFor(nec(0x020230CF)).map { it.label }.toSet())
    }

    @Test fun `label mapping does not guess`() {
        assertEquals(Button.CH_UP, Button.fromLabel("CH+"))
        assertEquals(Button.CH_DOWN, Button.fromLabel("CH-"))
        assertEquals(Button.VOL_DOWN, Button.fromLabel("Vol_dn"))
        assertEquals(Button.N7, Button.fromLabel("KEY_7"))
        assertEquals(Button.EPG, Button.fromLabel("Guide"))
        assertNull(Button.fromLabel("Hilfe"))
        assertNull(Button.fromLabel("Unknown"))
        assertNull(Button.fromLabel(""))
    }

    @Test fun `matching sets share the found code then the address`() {
        val (exact, same) = TestData.db.matches(nec(0x020202FD))
        assertEquals(setOf("astra_dvb1", "eurostar_eb9700"), exact.map { it.id }.toSet())
        assertTrue(same.none { it in exact })
        val (e2, s2) = TestData.db.matches(IrCode.Nec(0x0202, 0x77))
        assertTrue(e2.isEmpty() && s2.map { it.id }.containsAll(listOf("astra_dvb1", "eurostar_eb9700")))
    }
}
