package app.matrixremote.ir

import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class DeviceLibraryTest {
    private val library = DeviceLibrary.parse(File(System.getProperty("assets.dir"), "device_library.json").readText())

    @Test fun everyRemoteIsReadableAndSendable() {
        for (kind in library.kinds()) for (set in library.sets(kind)) {
            assertTrue(set.entries.isNotEmpty(), "$kind ${set.name}")
            for (e in set.entries) {
                val s = e.code.toSignal()
                assertTrue(s.pattern.all { it > 0 } && s.pattern.size % 2 == 1 || e.code is IrCode.Raw, "${set.name} ${e.label}")
                assertTrue(s.durationUs < MAX_SIGNAL_US, "${set.name} ${e.label}")
            }
        }
        assertTrue(library.size > 150, "${library.size}")
        val ids = library.kinds().flatMap(library::sets).map { it.id }
        assertEquals(ids.size, ids.toSet().size)
    }

    @Test fun brandsAreGroupedPerKind() {
        assertTrue(library.brands(DeviceKind.TV).containsAll(listOf("LG", "Samsung", "Sony", "Toshiba")))
        assertTrue(library.sets(DeviceKind.TV, "Samsung").all { "Samsung" in it.name })
        assertEquals(DeviceKind.entries.toSet(), library.kinds())
    }

    private fun plan(kind: DeviceKind, imported: List<RemoteSet> = emptyList()): Pair<CodeDatabase, ScanPlan> {
        val sets = library.sets(kind)
        val db = CodeDatabase(TestData.matrix, TestData.satellite, imported, device = sets)
        return db to ScanPlan.buildFor(kind, db, sets, imported)
    }

    /** في كل نوع: البحث يبدأ بريموتات المكتبة، ولا يرسل كود إطفاء معروفًا قبل البوابة الأخيرة. */
    @Test fun scanPlansPerKind() {
        for (kind in DeviceKind.entries - DeviceKind.RECEIVER) {
            val (db, plan) = plan(kind)
            assertEquals(if (kind == DeviceKind.TV) 6 else 2, plan.levels.size, "$kind")
            assertTrue(plan.levels[0].codes.size >= library.sets(kind).size / 3, "$kind ${plan.levels[0].codes.size}")
            val safe = plan.levels.flatMap { l -> l.codes.take((l.powerTail ?: l.end) - l.start) }
            assertTrue(safe.none(db::isPower), "$kind")
            assertEquals(plan.size, plan.levels.flatMap { it.codes }.toSet().size)
        }
    }

    /** لكل ريموت في المكتبة: لو جهازه موجود، البحث يصل لكوده في المرحلة الأولى ويقترح ريموته كاملًا. */
    @Test fun searchFindsEveryLibraryRemoteThatHasASafeButton() {
        for (kind in DeviceKind.entries - DeviceKind.RECEIVER) {
            val (db, plan) = plan(kind)
            for (set in library.sets(kind)) {
                val e = set.deviceTestEntry(db::isPower) ?: continue
                assertTrue(e.code in plan.levels[0].codes, "$kind ${set.name}")
                assertTrue(set in db.matches(e.code).first, "$kind ${set.name}")
            }
        }
    }

    @Test fun emptyImportedLevelDoesNotStopTheScan() {
        val (_, plan) = plan(DeviceKind.FAN)
        val engine = ScanEngine(plan)
        var s = engine.reduce(engine.initial(ScanMode.FAST), ScanEvent.Start)
        repeat(plan.size * 3) {
            s = if (engine.nextCode(s) != null) engine.onSent(s) else engine.onPauseElapsed(s)
        }
        assertEquals(ScanPhase.Exhausted, s.phase)
        // بدء المرحلة 2 الفارغة ينتهي فورًا بدل أن يعلق.
        assertEquals(ScanPhase.Exhausted, engine.reduce(engine.initial(ScanMode.FAST, level = 2), ScanEvent.Start).phase)
    }

    @Test fun powerOnlyRemoteHasNoAutomaticTest() {
        val set = RemoteSet("x", "x", "", "", "", CodeDatabase.entriesOf(listOf("Power" to nec(0x00FF10EF), "On_off" to nec(0x00FF30CF))))
        assertNull(set.deviceTestEntry { false })
    }
}
