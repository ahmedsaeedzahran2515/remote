package app.matrixremote.ir

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.minutes

/** مراجعة مستقلة لحالة عائلة S4. تطبع أرقامها في تقرير الاختبار. */
@OptIn(ExperimentalCoroutinesApi::class)
class S4AuditTest {
    private val db = TestData.db
    private val plan = TestData.plan
    private val engine = ScanEngine(plan)

    private fun out(line: String) = println("AUDIT $line")

    /** النمط المتوقع من نص الـ hex مباشرة، بدون استخدام كود Nec. */
    private fun patternFromText(hex: String): List<Int> =
        listOf(9000, 4500) + hex.removePrefix("0x").flatMap { d ->
            d.digitToInt(16).toString(2).padStart(4, '0').flatMap { listOf(560, if (it == '1') 1690 else 560) }
        } + 560

    // ---------- الموديلات ----------

    @Test fun `the whole S4 family is listed`() {
        val names = db.models.map { it.model }
        for (m in listOf("S4", "S4+", "S4 V4", "S4 V5", "S4 V7")) assertTrue(m in names, "$m missing from $names")
        assertEquals(names.size, names.toSet().size)
        assertTrue(db.models.containsAll(TestData.matrix.models))
        out("models: " + names.filter { it.startsWith("S4") })
    }

    // ---------- الأكواد ----------

    @Test fun `every code equals the attached file, bit for bit, at 38 kHz`() = runTest {
        val inFile = Regex("\"nec32_msb\"\\s*:\\s*\"(0x[0-9A-Fa-f]{8})\"").findAll(TestData.matrixText).map { it.groupValues[1] }.toList()
        val inApp = TestData.matrix.remotes.flatMap { CodeDatabase.toSet(it).entries }.map { "0x%08X".format((it.code as IrCode.Nec).value) }
        val conflicts = TestData.matrix.conflicts.map { it.nec32Msb }
        assertEquals(inFile.sorted(), (inApp + conflicts).sorted())

        val tx = FakeIrTransmitter()
        val sender = IrSender(tx, StandardTestDispatcher(testScheduler), { currentTime })
        val all = (inFile + TestData.matrix.scanOrder.flatMap { it.codes }.map { "0x%08X".format(it.value) }).distinct()
        for (hex in all) {
            sender.send(IrCode.Nec(parseHex32(hex)!!))
            val s = tx.sent.last()
            assertEquals(38_000, s.carrierHz, hex)
            assertEquals(patternFromText(hex), s.pattern.toList(), hex)
        }
        out("codes compared with file: ${inFile.size} entries, ${all.size} distinct, all equal")
        for (hex in listOf("0x020202FD", "0x807F08F7", "0x10EF708F")) {
            assertTrue(hex in all)
            sender.send(IrCode.Nec(parseHex32(hex)!!))
            out("$hex ${tx.sent.last().carrierHz}Hz ${tx.sent.last().pattern.size}: ${tx.sent.last().pattern.joinToString(" ")}")
        }
    }

    /** دليل على ترتيب البتات من خارج التطبيق: التسجيل الخام في الملف نفسه، من ريموت حقيقي. */
    @Test fun `sent frames match the raw captures stored in the file`() {
        var compared = 0
        for (r in TestData.matrix.remotes) for (c in r.buttons.values.filterNotNull() + r.otherLabelled + r.unlabelled) {
            val raw = c.sourceCode?.let { runCatching { it.jsonObject["raw_us"]?.jsonPrimitive?.content }.getOrNull() } ?: continue
            val captured = raw.split(" ").map(String::toInt).take(Nec.FRAME_LENGTH)
            val sent = IrCode.Nec(parseHex32(c.nec32Msb)!!).toSignal().pattern
            for (i in sent.indices) assertTrue(abs(sent[i] - captured[i]) <= maxOf(200, sent[i] / 10), "${c.nec32Msb} at $i: ${sent[i]} vs ${captured[i]}")
            compared++
        }
        assertTrue(compared > 50, "$compared")
        out("raw captures compared: $compared, all match")
    }

    // ---------- المحاكاة ----------

    private class Case(val name: String, val address: Int, val command: Int, val level: Int?)

    @Test fun `seven S4 cases from the first code to the end`() {
        val rare = (0..255).last { it !in db.menuCommands && it !in db.powerCommands }
        val top = db.menuCommands[db.menuCommands.size / 2]
        val cases = listOf(
            Case("A Astra DVB1", 0x0202, 0x02, 1),
            Case("B Astra DVB2", 0x10EF, 0x70, 1),
            Case("C Truman TM150", 0x807F, 0x08, 1),
            Case("D unknown A,~A", 0x35CA, top, 4),
            Case("E unknown A,A", 0x3535, top, 5),
            Case("F A,~A rare MENU", 0x35CA, rare, 6),
            Case("G never responds", 0x1234, 0x99, null),
        )
        assertTrue(listOf(0x35CA, 0x3535).none { it in db.knownAddresses.flatMap(ScanPlan::addressVariants) })
        for (c in cases) for (mode in ScanMode.entries) runTest(timeout = 3.minutes) {
            val sim = ScanSim(engine, this, VirtualReceiver(c.address, c.command), engine.initial(mode))
            val job = with(sim) { backgroundScope.runnerJob() }
            sim.runner.submit(ScanEvent.Start)
            val end = sim.play()
            job.cancel()
            val sent = sim.firstReactionCount
            if (c.level == null) {
                assertEquals(ScanPhase.Exhausted, end)
                assertEquals(plan.size, sim.tx.sent.size)
                out("${c.name} $mode: NOT FOUND, ${sim.tx.sent.size} codes, ${"%.1f".format(currentTime / 60_000.0)} min")
            } else {
                val code = IrCode.Nec(c.address, c.command)
                assertEquals(ScanPhase.Found(code), end, c.name)
                assertEquals(c.level, plan.levelAt(sent!! - 1).number, c.name)
                out(
                    "${c.name} ${code.describe()} $mode: FOUND level ${c.level}, first reaction at code $sent, " +
                        "${"%.1f".format(sim.firstReactionMs!! / 60_000.0)} min, confirmed at ${"%.1f".format(currentTime / 60_000.0)} min",
                )
            }
        }
        out("level ends: " + plan.levels.map { it.end })
    }

    /** الجهاز الحقيقي يتفاعل مع أزرار كثيرة على نفس العنوان، لا مع MENU فقط. */
    @Test fun `a receiver that reacts to all its commands still ends on one of them`() {
        for (address in listOf(0x0202, 0x10EF, 0x807F, 0x35CA, 0x3535)) for (mode in ScanMode.entries) runTest(timeout = 3.minutes) {
            val sim = ScanSim(engine, this, VirtualReceiver(address, 0, otherCommands = (0..255).toSet()), engine.initial(mode))
            val job = with(sim) { backgroundScope.runnerJob() }
            sim.runner.submit(ScanEvent.Start)
            val end = sim.play()
            job.cancel()
            assertTrue(end is ScanPhase.Found && (end.code as IrCode.Nec).address == address, "%04X $mode $end".format(address))
        }
    }

    // ---------- أخطاء المستخدم ----------

    @Test fun `how late the user can press`() {
        val results = listOf(0L, 1_000, 2_000, 5_000, 8_000, 30_000).associateWith { late ->
            (0 until 16).count { offset ->
                var ok = false
                runTest(timeout = 3.minutes) {
                    val target = plan.codeAt(400 + offset) as IrCode.Nec
                    val sim = ScanSim(engine, this, VirtualReceiver(target.address, target.command), engine.initial(ScanMode.FAST, level = 3))
                    val job = with(sim) { backgroundScope.runnerJob() }
                    sim.runner.submit(ScanEvent.Start)
                    var gaveUp = false
                    val end = sim.play(late) { s ->
                        if (s.phase == ScanPhase.NotConfirmed) gaveUp = true
                        !gaveUp
                    }
                    job.cancel()
                    ok = end == ScanPhase.Found(target)
                    // حتى لو فات الكود، لا يعلن التطبيق نجاحًا كاذبًا.
                    assertTrue(ok || end == ScanPhase.NotConfirmed, "$end")
                }
                ok
            }
        }
        out("late press, found out of 16: $results")
        for (ms in listOf(0L, 1_000, 2_000, 5_000, 8_000)) assertEquals(16, results[ms], "$ms ms")
    }

    @Test fun `accidental presses in every level never confirm anything`() {
        for (level in plan.levels) runTest(timeout = 3.minutes) {
            val sim = ScanSim(engine, this, VirtualReceiver(0x1234, 0x99), engine.initial(ScanMode.FAST, level = level.number))
            val job = with(sim) { backgroundScope.runnerJob() }
            sim.runner.submit(ScanEvent.Start)
            // المراحل 4 إلى 6 تبدأ بطلب موافقة، والضغطة بالغلط تأتي أثناء الإرسال نفسه.
            if (level.number >= ScanPlan.FIRST_RISKY_LEVEL) sim.runner.submit(ScanEvent.Continue)
            delay(200)
            assertEquals(ScanPhase.Sending, sim.runner.state.value.phase)
            sim.runner.submit(ScanEvent.Responded)
            var retries = 0
            val end = sim.play { s ->
                assertFalse(s.phase is ScanPhase.Found)
                if (s.phase == ScanPhase.NotConfirmed) retries++
                !(retries > 0 && s.phase == ScanPhase.Sending)
            }
            assertEquals(ScanPhase.Sending, end, "level ${level.number} ${sim.phases.take(12)}")
            job.cancel()
        }
    }

    // ---------- ما لا يغطيه البحث ----------

    @Test fun `coverage limits are exactly what the README says`() {
        val all = plan.levels.flatMap { it.codes }.map { it as IrCode.Nec }.toSet()
        val addresses = all.map { it.address }.toSet()
        val full = addresses.filter { a -> (0..255).all { IrCode.Nec(a, it) in all } }
        assertEquals((0..255).map { it shl 8 or (it.inv() and 0xFF) }.toSet(), full.toSet())
        out("addresses tried: ${addresses.size} of 65536; with all 256 commands: ${full.size}; only top MENU commands: ${addresses.size - full.size}")
        out("menu commands: " + db.menuCommands.joinToString(" ") { "%02X".format(it) })
        // القراءة القياسية لملفات Flipper بدل التصحيح المستخدم في الملف المرفق.
        for (hex in listOf(0xFE01EF10, 0xFF00E718, 0xFF00F708)) {
            val i = plan.codes(0, plan.size).indexOf(nec(hex))
            out("alternative reading %08X: level %d, code %d".format(hex, plan.levelAt(i).number, i + 1))
            assertTrue(i >= 0)
        }
    }
}
