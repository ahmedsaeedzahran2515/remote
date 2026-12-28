package app.matrixremote.ir

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

class BackupTest {
    private val ir = Profile("a", "TV", source = "x", confidence = "", buttons = mapOf(Button.POWER to IrCode.Nec(1, 2)), channels = listOf(SavedChannel("News", "13", true)))
    private val wifi = Profile("b", "Hall", source = "wifi", confidence = "", kind = DeviceKind.TV, tv = TvLink(TvType.LG, "192.168.1.9", "SECRET", "PIN"))
    private val scene = Scene("s", "Movie", listOf(SceneStep("a", Button.POWER), SceneStep(waitSec = 5), SceneStep("b", Button.HOME)))

    private fun restore(text: String) = assertIs<ImportResult.BackupSuccess>(Importers.import(text, "b.json")).backup

    @Test fun roundTripKeepsEverythingButPairingSecrets() {
        val text = Backup.export(listOf(ir, wifi), listOf(scene))
        assertTrue("SECRET" !in text && "PIN" !in text)
        val b = restore(text)
        assertEquals(listOf(ir, wifi.copy(tv = wifi.tv!!.unpaired())), b.profiles)
        assertEquals(listOf(scene), b.scenes)
    }

    @Test fun mergeGivesNewIdsAndSkipsWhatIsAlreadyThere() {
        var n = 0
        val b = restore(Backup.export(listOf(ir, wifi), listOf(scene)))
        val (added, scenes) = b.mergeInto(listOf(ir.copy(id = "mine"))) { "new${n++}" }
        assertEquals(listOf("new0"), added.map { it.id })
        assertEquals(listOf("mine", "", "new0"), scenes.single().steps.map { it.profileId })
    }

    @Test fun damagedContentIsDroppedOrRefused() {
        val empty = ir.copy(id = "c", buttons = emptyMap())
        val site = wifi.copy(id = "d", tv = TvLink(TvType.LG, "evil.example"))
        val bad = Scene("t", "x", listOf(SceneStep("c", Button.POWER), SceneStep(waitSec = 9999), SceneStep("a")))
        val b = restore(Backup.export(listOf(ir.copy(channels = listOf(SavedChannel("x", "12a"), SavedChannel("", "1"))), empty, site), listOf(scene, bad)))
        assertEquals(listOf("a"), b.profiles.map { it.id })
        assertEquals(emptyList(), b.profiles.single().channels)
        assertEquals(scene.steps.take(2), b.scenes.single().steps)
        assertIs<ImportResult.Failure>(Importers.import(Backup.export(listOf(site), emptyList()), "x"))
        assertIs<ImportResult.Failure>(Importers.import(Backup.export(listOf(ir, ir), emptyList()), "x"))
        assertIs<ImportResult.Failure>(Importers.import(Backup.export(listOf(ir), emptyList()).replace("\"version\":1", "\"version\":2").replace("\"version\": 1", "\"version\": 2"), "x"))
        assertIs<ImportResult.Failure>(Importers.import("{\"format\":\"remote-control-backup\"", "x"))
    }

    @Test fun channelTypesItsDigits() {
        assertEquals(listOf(Button.N1, Button.N0, Button.N5, Button.OK), SavedChannel("a", "105", true).buttons)
        assertNull(Scene("s", "only waiting", listOf(SceneStep(waitSec = 2))).cleaned(setOf("a")))
    }
}
