package app.matrixremote.ir

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class ScanPlanTest {
    private val db = TestData.db
    private val plan = TestData.plan
    private fun upTo(level: Int) = plan.levels.take(level).flatMap { it.codes }.toSet()
    private val inverse = (0..255).map { it shl 8 or (it.inv() and 0xFF) }

    @Test fun `six contiguous non-empty levels without a single repeated code`() {
        assertEquals((1..6).toList(), plan.levels.map { it.number })
        assertEquals(0, plan.levels.first().start)
        plan.levels.zipWithNext().forEach { (a, b) -> assertEquals(a.end, b.start) }
        plan.levels.forEach { assertTrue(it.codes.isNotEmpty(), "level ${it.number}") }
        val all = plan.levels.flatMap { it.codes }
        assertEquals(all.size, all.toSet().size)
        assertEquals(plan.size, all.size)
        println("levels: " + plan.levels.map { it.codes.size })
    }

    @Test fun `level 1 has every explicit code and tries addresses that have none, under a minute`() {
        val l1 = plan.levels[0].codes
        val explicit = db.matrix.scanOrder.flatMap { it.codes }
        assertEquals(6, explicit.size)
        assertEquals(explicit, l1.take(6))
        for (e in db.matrix.scanOrder) assertTrue(l1.any { (it as IrCode.Nec).address == e.address }, e.addressMsb)
        assertTrue(l1.size * 110 < 60_000, "${l1.size}")
    }

    @Test fun `level 2 leaves no remote untested`() {
        val covered = upTo(2)
        for (r in db.remotes) assertTrue(assertNotNull(r.testEntry(db::isPower), r.id).code in covered, r.id)
    }

    @Test fun `level 3 covers all address variants`() {
        val covered = upTo(3)
        for (a in db.knownAddresses) for (v in ScanPlan.addressVariants(a)) for (c in db.menuCommands) {
            val code = IrCode.Nec(v, c)
            assertTrue(code in covered || db.isPower(code), code.describe())
        }
        assertEquals(setOf(0x807F, 0x7F80, 0x8080, 0x7F7F, 0x01FE, 0xFE01, 0x0101, 0xFEFE), ScanPlan.addressVariants(0x807F).toSet())
    }

    @Test fun `levels 4 and 5 cover 5120 codes each once earlier levels are counted`() {
        fun check(level: Int, addresses: List<Int>) {
            val grid = addresses.flatMap { a -> db.menuCommands.map { IrCode.Nec(a, it) } }
            assertEquals(5120, grid.toSet().size)
            val power = grid.count { db.isPower(it) }
            val before = grid.count { it in upTo(level - 1) }
            assertTrue(grid.all { it in upTo(level) || db.isPower(it) })
            assertEquals(5120 - before - power, plan.levels[level - 1].codes.size)
        }
        check(4, inverse)
        check(5, (0..255).map { it shl 8 or it })
    }

    @Test fun `level 6 completes all 65536 inverse-address codes`() {
        val covered = upTo(6)
        for (a in inverse) for (c in 0..255) assertTrue(IrCode.Nec(a, c) in covered)
    }

    @Test fun `no power code in levels 1 to 5 and known power commands come last in 6`() {
        assertTrue(db.powerCodes.isNotEmpty())
        assertTrue(upTo(5).none { it in db.powerCodes })
        val l6 = plan.levels[5]
        val tail = assertNotNull(l6.powerTail) - l6.start
        assertTrue(l6.codes.take(tail).none { (it as IrCode.Nec).command in db.powerCommands })
        assertTrue(l6.codes.drop(tail).all { (it as IrCode.Nec).command in db.powerCommands })
    }

    @Test fun `no menu candidate is dropped, power-named ones wait for the last gate`() {
        val covered = upTo(6)
        val grid = (inverse + (0..255).map { it shl 8 or it } + db.knownAddresses.flatMap(ScanPlan::addressVariants))
            .flatMap { a -> db.menuCommands.map { IrCode.Nec(a, it) } }
        assertEquals(emptyList(), grid.filter { it !in covered }.map { it.describe() })

        // ملف مستورد يسمي كود MENU محتملًا Power: يتأجل للآخر ولا يضيع.
        val named = IrCode.Nec(0x3535, db.menuCommands.first())
        val extra = RemoteSet("x", "x", "u", "", "", CodeDatabase.entriesOf(listOf("Power" to named)))
        val p2 = ScanPlan.build(CodeDatabase(TestData.matrix, TestData.satellite, listOf(extra)))
        val at = p2.codes(0, p2.size).indexOf(named)
        assertTrue(at >= p2.levels[5].powerTail!!, "$at")
    }

    @Test fun `plan is stable, and changes when the user imports a remote`() {
        assertEquals(plan.fingerprint, ScanPlan.build(db).fingerprint)
        val extra = RemoteSet("x", "x", "u", "", "", CodeDatabase.entriesOf(listOf("Menu" to nec(0x123408F7))))
        val p2 = ScanPlan.build(CodeDatabase(TestData.matrix, TestData.satellite, listOf(extra)))
        assertNotEquals(plan.fingerprint, p2.fingerprint)
        assertTrue(nec(0x123408F7) in p2.levels[1].codes)
    }

    @Test fun `a remote whose menu is called power elsewhere falls back to another button`() {
        val set = RemoteSet("x", "x", "u", "", "", CodeDatabase.entriesOf(listOf("Menu" to nec(0x020250AF), "Info" to nec(0x0202AA55))))
        assertEquals(nec(0x0202AA55), set.testEntry(db::isPower)?.code)
    }
}
