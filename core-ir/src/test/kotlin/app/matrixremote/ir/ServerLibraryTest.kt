package app.matrixremote.ir

import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertSame

class ServerLibraryTest {
    private fun fixture(name: String) = File(System.getProperty("assets.dir"), "../../../../server/test/fixtures/$name").readText()

    /** السيرفر يحوّل ريموت مُصدَّرًا من التطبيق إلى profile.ir، والتطبيق يقرأ منه نفس الأكواد بالضبط. */
    @Test fun serverConversionKeepsEveryCode() {
        val exported = assertIs<ImportResult.ProfileSuccess>(Importers.import(fixture("profile.json"), "x")).profile
        val served = CodeDatabase.entriesOf(Importers.flipperCodes(fixture("profile.ir")))
        assertEquals(exported.buttons, served.filter { it.button != null }.associate { it.button!! to it.code })
        assertEquals(exported.extras.map { it.name to it.code }, served.filter { it.button == null }.map { it.label to it.code })
        assertEquals(IrProtocol.entries.toSet(), exported.buttons.values.filterIsInstance<IrCode.Coded>().map { it.protocol }.toSet())
    }

    @Test fun addedReplacesSameModelAndHiddenDisappears() {
        val ir = fixture("profile.ir")
        val a = LibraryRemote(DeviceKind.TV, "LG", "A", "old", ir)
        val b = LibraryRemote(DeviceKind.TV, "LG", "B", "old", ir)
        val base = DeviceLibrary(listOf(a, b))
        assertSame(base, base.with(emptyList(), emptySet()))
        val new = base.with(listOf(a.copy(source = ""), LibraryRemote(DeviceKind.TV, "Hisense", "C", "", ir)), setOf(b.id))
        assertEquals(listOf("Hisense", "LG"), new.brands(DeviceKind.TV))
        assertEquals(listOf(""), new.sets(DeviceKind.TV, "LG").map { it.source })
        assertFalse(Importers.canRead("hello"))
    }

    @Test fun serverChoiceOfAcTypesComesFirst() {
        val first = listOf(AcProtocol.MIDEA, AcProtocol.GREE)
        assertEquals(first, AcBrands.protocols("Fresh", first).take(2))
        assertEquals(AcProtocol.entries.size, AcBrands.protocols("Fresh", first).size)
        assertEquals(2, AcBrands.knownCount("Fresh", first))
    }
}
