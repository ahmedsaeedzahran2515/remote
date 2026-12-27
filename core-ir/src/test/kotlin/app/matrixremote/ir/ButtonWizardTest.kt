package app.matrixremote.ir

import kotlinx.serialization.json.Json
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class ButtonWizardTest {
    private val db = TestData.db
    private val menu = nec(0x020202FD)
    private val start = ButtonWizard.start(db, 0x0202, listOf(menu))

    @Test fun `each command once, known one skipped`() {
        assertEquals(255, start.commands.size)
        assertEquals((0..255).toSet() - 0x02, start.commands.toSet())
        assertEquals(256, ButtonWizard.start(db, 0x1234, emptyList()).commands.size)
    }

    @Test fun `labelled then unlabelled then the rest, power last`() {
        fun set(labelled: Boolean) = db.remotes.flatMap { it.entries }.filter { (it.label != null) == labelled }
            .map { it.code }.filterIsInstance<IrCode.Nec>().filter { it.address == 0x0202 }.map { it.command }.toSet()
        val usable = start.commands.take(start.powerFrom)
        val labelled = set(true) - 0x02 - db.powerCommands
        val unlabelled = set(false) - set(true) - 0x02 - db.powerCommands
        assertEquals(labelled, usable.take(labelled.size).toSet())
        assertEquals(unlabelled, usable.drop(labelled.size).take(unlabelled.size).toSet())
        assertTrue(usable.none { it in db.powerCommands })
        assertTrue(0x50 in start.commands.drop(start.powerFrom))
    }

    @Test fun `assign skip undo and resume`() {
        var s = ButtonWizard.assign(start, Button.OK)
        s = ButtonWizard.skip(s)
        s = ButtonWizard.assign(s, Button.UP)
        assertEquals(2, s.assigned.size)
        s = Json.decodeFromString(Json.encodeToString(s))
        s = ButtonWizard.undo(s)
        assertEquals(2, s.index)
        assertEquals(setOf(Button.OK), s.assigned.values.toSet())
        s = ButtonWizard.assign(s, Button.OK)
        assertEquals(mapOf(start.commands[2] to Button.OK), s.assigned)
        val b = ButtonWizard.apply(mapOf(Button.MENU to menu), 0x0202, s)
        assertEquals(IrCode.Nec(0x0202, start.commands[2]), b[Button.OK])
        assertEquals(menu, b[Button.MENU])
        assertEquals(start, ButtonWizard.undo(start))
    }

    @Test fun `power needs approval and the end is safe`() {
        var s = start.copy(index = start.powerFrom)
        assertTrue(s.needsPowerApproval)
        s = ButtonWizard.approvePower(s)
        assertTrue(!s.needsPowerApproval)
        repeat(300) { s = ButtonWizard.skip(s) }
        assertTrue(s.done)
        assertEquals(s, ButtonWizard.assign(s, Button.OK))
    }

    @Test fun `undo gives a moved button back to its earlier command`() {
        val first = ButtonWizard.assign(start, Button.MUTE)
        val moved = ButtonWizard.assign(first, Button.MUTE)
        assertEquals(mapOf(start.commands[1] to Button.MUTE), moved.assigned)
        assertEquals(first.assigned, ButtonWizard.undo(moved).assigned)
        assertEquals(emptyMap(), ButtonWizard.undo(ButtonWizard.undo(moved)).assigned)
    }
}
