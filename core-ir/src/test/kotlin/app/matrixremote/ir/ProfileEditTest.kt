package app.matrixremote.ir

import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ProfileEditTest {
    private val a = nec(0x00FF906F)
    private val b = nec(0x00FFA05F)
    private val c = nec(0x00FF807F)
    private val p = Profile("p", "p", null, "s", "", mapOf(Button.UP to a, Button.CH_UP to b), listOf(ExtraCode("x", c)))

    @Test fun assignTakesTheExtraAndKeepsTheOldCode() {
        val r = p.assign(Button.UP, c, "old")
        assertEquals(c, r.buttons[Button.UP])
        assertEquals(listOf(ExtraCode("old", a)), r.extras)
    }

    @Test fun oldCodeStillOnAnotherButtonIsNotDuplicated() {
        val r = p.assign(Button.UP, b, "old").assign(Button.UP, c, "old2")
        assertEquals(b, r.buttons[Button.CH_UP])
        assertEquals(listOf(ExtraCode("old", a)), r.extras)
    }

    @Test fun swapMovesCodesAndNamesAndWorksWithAnEmptyButton() {
        val r = p.rename(Button.CH_UP, "+10").swap(Button.UP, Button.CH_UP)
        assertEquals(mapOf(Button.UP to b, Button.CH_UP to a), r.buttons)
        assertEquals(mapOf(Button.UP to "+10"), r.names)
        val moved = p.swap(Button.UP, Button.PLAY)
        assertEquals(a, moved.buttons[Button.PLAY])
        assertFalse(Button.UP in moved.buttons)
        assertEquals(p.buttons, p.swap(Button.UP, Button.UP).buttons)
    }

    @Test fun clearKeepsTheCodeInExtras() {
        val r = p.clear(Button.UP, "old")
        assertFalse(Button.UP in r.buttons)
        assertTrue(ExtraCode("old", a) in r.extras)
        assertEquals(p.extras, p.clear(Button.PLAY, "old").extras)
    }

    @Test fun manualEditWinsOverTheWizardAndWizardKeepsItsPlace() {
        val w = ButtonWizard.assign(WizardState(listOf(0x10, 0x20), 2), Button.MUTE)
        val r = p.copy(address = 0x00FF, wizard = w).assign(Button.MUTE, c, "old")
        assertEquals(c, r.allButtons[Button.MUTE])
        assertTrue(r.extras.any { it.code == IrCode.Nec(0x00FF, 0x10) })
        assertEquals(1, r.wizard!!.index)
    }

    @Test fun namesAreTrimmedSurviveExportAndCanBeReset() {
        val r = p.rename(Button.UP, "  اسم طويل جدا جدا جدا ")
        assertEquals(Profile.MAX_NAME, r.names.getValue(Button.UP).length)
        val back = (Importers.import(r.export(), "a.json") as ImportResult.ProfileSuccess).profile
        assertEquals(r.names, back.names)
        assertTrue(r.rename(Button.UP, " ").names.isEmpty())
    }

    /** الريموت الجاهز: ما جرّبه صاحب الجهاز ثابت، ولا كود مكرر بين الأزرار الإضافية. */
    @Test fun readyS4PlusRemote() {
        val text = File(System.getProperty("assets.dir"), "s4plus_remote.json").readText()
        val r = (Importers.import(text, "s4plus_remote.json") as ImportResult.ProfileSuccess).profile
        val all = r.buttons.values + r.extras.map { it.code }
        assertTrue(all.all { (it as IrCode.Nec).address == 0x00FF })
        val digits = listOf(0x60, 0x90, 0xA0, 0x80, 0xA8, 0x88, 0xB0, 0x98, 0xB8, 0x78)
        assertEquals(digits, Button.digits.map { (r.buttons.getValue(it) as IrCode.Nec).command })
        assertEquals(r.buttons[Button.VOL_UP], r.buttons[Button.RIGHT])
        assertEquals(r.buttons[Button.VOL_DOWN], r.buttons[Button.LEFT])
        assertEquals(nec(0x00FF42BD), r.buttons[Button.CH_UP])
        assertEquals(nec(0x00FF629D), r.buttons[Button.CH_DOWN])
        assertEquals("+10", r.names[Button.CH_UP])
        assertEquals(r.extras.size, r.extras.map { it.code }.toSet().size)
        assertTrue(r.extras.none { it.code in r.buttons.values })
        // أي كود معروف كإطفاء في جهاز آخر يكون آخر واحد.
        val power = r.extras.indices.filter { TestData.db.isPower(r.extras[it].code) }
        assertTrue(power.all { it >= r.extras.size - power.size })
        val missing = setOf(Button.PLAY, Button.STOP, Button.REWIND, Button.FORWARD, Button.RECORD, Button.SOURCE, Button.HOME)
        assertEquals(missing, Button.entries.toSet() - r.buttons.keys)
    }
}
