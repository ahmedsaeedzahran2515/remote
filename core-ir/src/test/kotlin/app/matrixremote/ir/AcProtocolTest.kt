package app.matrixremote.ir

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** البايتات المتوقعة مقروءة من تسجيلات ريموتات حقيقية في Flipper-IRDB، واسم الملف بجانبها. */
class AcProtocolTest {
    private fun hex(f: List<AcProtocol.Frame>) =
        f.filter { it.raw == null }.joinToString(" | ") { x -> x.bytes.joinToString(" ") { "%02X".format(it) } }

    private fun same(p: AcProtocol, s: AcState, turning: Boolean, expected: String) =
        assertEquals(expected, hex(p.frames(s, turning)), "$p $s")

    private val cool = AcState(on = true)
    private val off = AcState()
    private fun t(n: Int) = cool.copy(temp = n)
    private fun m(mode: AcMode, n: Int = 24, fan: AcFan = AcFan.AUTO) = AcState(true, mode, n, fan)
    private fun twice(s: String) = "$s | $s"

    @Test fun coolix() { // Ballu_R05-BGE, York_full_working, Windfree_Actest2
        val p = AcProtocol.COOLIX
        same(p, off, true, twice("B2 4D 7B 84 E0 1F"))
        same(p, t(17), true, twice("B2 4D BF 40 00 FF"))
        same(p, t(23), false, twice("B2 4D BF 40 50 AF"))
        same(p, m(AcMode.HEAT, 23), false, twice("B2 4D BF 40 5C A3"))
        same(p, m(AcMode.HEAT, 30), false, twice("B2 4D BF 40 BC 43"))
        same(p, m(AcMode.DRY, 23), false, twice("B2 4D 1F E0 54 AB"))
        same(p, m(AcMode.FAN), false, twice("B2 4D BF 40 E4 1B"))
        val auto = listOf("08 F7", "18 E7", "38 C7", "28 D7", "68 97", "78 87", "58 A7", "48 B7", "C8 37", "D8 27", "98 67", "88 77", "A8 57", "B8 47")
        auto.forEachIndexed { i, x -> same(p, m(AcMode.AUTO, 17 + i), false, twice("B2 4D 1F E0 $x")) }
        same(p, t(30).copy(fan = AcFan.HIGH), false, twice("B2 4D 3F C0 B0 4F"))
        same(p, t(21).copy(fan = AcFan.MED), false, twice("B2 4D 5F A0 60 9F"))
        same(p, t(21).copy(fan = AcFan.LOW), false, twice("B2 4D 9F 60 60 9F"))
    }

    @Test fun midea() { // Midea_AC_MAW05R1WBL وToshiba_RG57H4 وPioneerMiniSplit، ومجموع الفحص من الأوامر الثابتة
        val p = AcProtocol.MIDEA
        fun first(f: List<AcProtocol.Frame>) = hex(f.take(1))
        assertEquals("A2 01 FF FF FF 7C", first(swingFrames()))
        for ((s, b) in listOf(off to "A1 20", cool to "A1 A0", m(AcMode.HEAT) to "A1 A3", m(AcMode.DRY) to "A1 81", m(AcMode.AUTO) to "A1 82",
            m(AcMode.FAN) to "A1 A4", cool.copy(fan = AcFan.LOW) to "A1 88", m(AcMode.HEAT, 24, AcFan.LOW) to "A1 8B", m(AcMode.HEAT, 24, AcFan.MED) to "A1 93")) {
            val f = p.frames(s, false)
            assertTrue(hex(f).startsWith(b), hex(f))
            assertEquals(f[0].bytes.map { it xor 0xFF }, f[1].bytes)
        }
        assertEquals(0x4A, p.frames(t(27), false)[0].bytes[2])
    }

    private fun swingFrames(): List<AcProtocol.Frame> {
        val bytes = decode(assertNotNull(AcProtocol.MIDEA.swingPress(cool)), 48, msb = true)
        return listOf(AcProtocol.Frame(bytes))
    }

    /** يقرأ أول إطار من التوقيتات نفسها، فيتأكد أن الإشارة المرسلة تحمل البايتات فعلًا. */
    private fun decode(s: IrSignal, bits: Int, msb: Boolean): List<Int> {
        val b = (0 until bits).map { s.pattern[3 + it * 2] > 1000 }
        return b.chunked(8).map { x -> (if (msb) x else x.reversed()).fold(0) { a, v -> a shl 1 or (if (v) 1 else 0) } }
    }

    @Test fun gree() { // Tornado_AC_Gree
        val p = AcProtocol.GREE
        fun g(a: String, b: String) = twice("$a 20 50 02 | $b")
        same(p, cool, true, g("09 08", "00 40 00 F0"))
        same(p, off, true, g("01 08", "00 40 00 70"))
        val sums = "7 8 9 A B C D E F 0 1 2 3 4 5".split(' ')
        sums.forEachIndexed { i, c -> same(p, t(16 + i), false, g("09 %02X".format(i), "00 40 00 ${c}0")) }
        same(p, m(AcMode.DRY), false, g("0A 08", "00 40 00 00"))
        same(p, m(AcMode.FAN), false, g("0B 08", "00 40 00 10"))
        same(p, m(AcMode.AUTO), false, g("08 08", "00 40 00 E0"))
        same(p, cool.copy(fan = AcFan.LOW), false, g("19 08", "00 40 00 F0"))
        same(p, cool.copy(fan = AcFan.HIGH), false, g("39 08", "00 40 00 F0"))
        same(p, cool.copy(swing = true), false, g("49 08", "01 40 00 F0"))
        assertEquals("0C 08", hex(p.frames(m(AcMode.HEAT), false)).take(5))
    }

    @Test fun sharp() { // Sharp_AH_X9VEW_AC
        val p = AcProtocol.SHARP
        val s = AcState(true, AcMode.COOL, 26, AcFan.MED)
        same(p, s, true, "AA 5A CF 10 CB 11 52 00 0F 80 00 E0 51")
        same(p, s.copy(on = false), true, "AA 5A CF 10 CB 21 52 00 0F 80 00 E0 61")
        for ((n, c) in listOf(16 to "91", 18 to "B1", 20 to "D1", 22 to "F1", 24 to "11", 26 to "31", 27 to "41", 28 to "51", 30 to "71")) {
            same(p, s.copy(temp = n), false, "AA 5A CF 10 C%X 31 52 00 0F 80 04 E0 $c".format(n - 15))
        }
    }

    @Test fun samsung() { // Samsung_Wind-Free وWindfree_Actest2 وSamsung_AR13TYHZCWKN
        val p = AcProtocol.SAMSUNG
        val on = "02 92 0F 00 00 00 F0"
        val power = "01 D2 0F 00 00 00 00"
        same(p, cool.copy(fan = AcFan.MED), true, "$on | $power | 01 D2 FE 71 80 19 F0")
        same(p, off.copy(fan = AcFan.MED), true, "02 B2 0F 00 00 00 C0 | $power | 01 F2 FE 71 80 19 C0")
        same(p, t(21).copy(fan = AcFan.HIGH), true, "$on | $power | 01 B2 FE 71 50 1B F0")
        same(p, t(21).copy(fan = AcFan.LOW), false, "$on | 01 C2 FE 71 50 15 F0")
        same(p, t(21), false, "$on | 01 D2 FE 71 50 11 F0")
        same(p, m(AcMode.AUTO), false, "$on | 01 E2 FE 71 80 81 F0")
        same(p, t(26).copy(swing = true), false, "$on | 01 F2 AE 71 A0 11 F0")
    }

    @Test fun lg() { // LG_LP1419IVSM وFriedrich_AKB73756214 وLG_AC_2
        same(AcProtocol.LG, off, true, "88 C0 05 10")
        same(AcProtocol.LG2, AcState(true, AcMode.COOL, 21, AcFan.HIGH), true, "88 00 64 A0")
        same(AcProtocol.LG, t(24), true, "88 00 95 E0")
        assertEquals(28 * 2 + 3, AcProtocol.LG.encode(cool, true).pattern.size)
    }

    @Test fun tcl() { // Shivaki_SSA18002 وTora_TS_16
        val p = AcProtocol.TCL
        val h = "23 CB 26 01 00 24"
        for ((i, c) in (0xCB downTo 0xC3).withIndex()) same(p, t(16 + i), false, "$h 03 %02X 00 00 00 00 80 %02X".format(15 - i, c))
        same(p, m(AcMode.HEAT, 22), false, "$h 01 09 00 00 00 00 80 C3")
        same(p, m(AcMode.AUTO), false, "$h 08 07 00 00 00 00 80 C8")
        same(p, m(AcMode.DRY), false, "$h 02 07 00 00 00 00 80 C2")
        same(p, m(AcMode.FAN, 24, AcFan.LOW), false, "$h 07 07 02 00 00 00 80 C9")
        same(p, m(AcMode.FAN, 24, AcFan.MED), false, "$h 07 07 03 00 00 00 80 CA")
        same(p, m(AcMode.FAN, 24, AcFan.HIGH), false, "$h 07 07 05 00 00 00 80 CC")
    }

    @Test fun haier() { // Haier_AC_AS18GD3HRA
        val p = AcProtocol.HAIER
        same(p, m(AcMode.HEAT, 24, AcFan.HIGH), true, "A6 82 00 00 40 20 00 80 00 00 00 00 05 0D")
        // الإطفاء مطابق للتسجيل كاملًا. التشغيل يختلف عنه في مكان الريشة فقط.
        same(p, AcState(false, AcMode.HEAT, 24, AcFan.HIGH), true, "A6 80 00 00 00 20 00 80 00 00 00 00 05 CB")
    }

    @Test fun hisense() { // Hisense_DG11J1-99
        val p = AcProtocol.HISENSE
        for (n in 16..30) {
            val x = (n - 16) shl 4 or 2
            same(p, t(n), false, "83 06 00 %02X 00 00 | 80 00 00 00 00 00 00 %02X | 00 02 00 00 08 00 0A".format(x, x xor 0x80))
        }
        same(p, m(AcMode.HEAT, 16), true, "83 06 04 00 00 00 | 80 00 00 00 00 00 00 84 | 00 01 00 00 08 00 09")
        same(p, m(AcMode.FAN, 23, AcFan.HIGH), false, "83 06 01 74 00 00 | 80 00 00 00 00 00 00 F5 | 00 02 00 00 08 00 0A")
        assertEquals(listOf(0x83, 0x06, 0x80, 0x82, 0x00, 0x00), decode(assertNotNull(p.swingPress(cool)), 48, msb = false))
    }

    @Test fun toshiba() { // Toshiba_RAS13SKV2E وToshiba_RASB10BKVG-E
        val p = AcProtocol.TOSHIBA
        val h = "F2 0D 03 FC 01"
        same(p, t(23), true, twice("$h 60 01 00 60"))
        same(p, AcState(temp = 23), true, twice("$h 60 07 00 66"))
        same(p, t(24), false, twice("$h 70 01 00 70"))
        same(p, t(24).copy(fan = AcFan.HIGH), false, twice("$h 70 C1 00 B0"))
        same(p, m(AcMode.DRY, 22), false, twice("$h 50 02 00 53"))
        assertEquals(listOf(0xF2, 0x0D, 0x01, 0xFE, 0x21, 0x04, 0x25), decode(assertNotNull(p.swingPress(cool)), 56, msb = true))
    }

    @Test fun electra() { // Subtropic_in-07HN1
        val p = AcProtocol.ELECTRA
        same(p, AcState(temp = 23), true, "C3 7F E0 00 A0 00 20 00 00 00 00 05 E7")
        same(p, t(23), false, "C3 7F E0 00 A0 00 20 00 00 20 00 00 02")
        assertEquals("C3 47 E0 00 A0 00 20", hex(p.frames(t(16), false)).take(20))
        assertEquals("C3 07 E0 00 40 00 C0", hex(p.frames(m(AcMode.FAN), false)).take(20))
        assertEquals("C3 07 E0 00 A0 00 00", hex(p.frames(m(AcMode.AUTO), false)).take(20))
    }

    @Test fun daikin() {
        // Daikin_AC_unknownModel
        val slow = AcFan.LOW
        val d = "11 DA 27"
        same(AcProtocol.DAIKIN216, AcState(true, AcMode.COOL, 25, slow), true, "$d F0 00 00 00 02 | $d 00 00 31 32 00 30 00 00 00 00 00 00 C0 00 00 65")
        same(AcProtocol.DAIKIN216, AcState(true, AcMode.AUTO, 25), true, "$d F0 00 00 00 02 | $d 00 00 01 32 00 A0 00 00 00 00 00 00 C0 00 00 A5")
        same(AcProtocol.DAIKIN216, AcState(false, AcMode.AUTO, 22, slow), true, "$d F0 00 00 00 02 | $d 00 00 00 2C 00 30 00 00 00 00 00 00 C0 00 00 2E")
        // Daikin_ARC480A41
        same(AcProtocol.DAIKIN152, AcState(true, AcMode.COOL, 24, slow), true, "$d 00 00 31 30 00 30 00 00 00 00 00 00 C5 00 00 68")
        same(AcProtocol.DAIKIN152, AcState(false, AcMode.AUTO, 25, slow), true, "$d 00 00 00 32 00 30 00 00 00 00 00 00 C5 40 00 79")
        same(AcProtocol.DAIKIN152, AcState(true, AcMode.DRY, 24), true, "$d 00 00 21 C0 00 A0 00 00 00 00 00 00 C5 00 00 58")
        // Daikin_FTXS25KVMA
        val f = hex(AcProtocol.DAIKIN.frames(AcState(true, AcMode.AUTO, 18), true)).split(" | ")
        assertEquals("$d 00 C5 00 00 D7", f[0])
        assertEquals("$d 00 00 09 24 00 A0 00 00 06 60 00 00 C1 80 00 86", f[2])
        val swing = hex(AcProtocol.DAIKIN.frames(AcState(true, AcMode.AUTO, 18, slow, swing = true), true)).split(" | ")
        assertEquals("$d 00 00 09 24 00 3F 00 00 06 60 00 00 C1 80 00 25", swing[2])
    }

    @Test fun panasonic() { // Panasonic_CS-E9HKR
        val p = AcProtocol.PANASONIC
        val h = "02 20 E0 04 00 00 00 06 | 02 20 E0 04 00"
        val tail = "80 AF 00 00 0E E0 00 00 81 00 00"
        same(p, t(30).copy(swing = true), false, "$h 39 3C $tail 19")
        same(p, m(AcMode.HEAT, 30).copy(swing = true), false, "$h 49 3C $tail 29")
        same(p, m(AcMode.HEAT, 16).copy(swing = true), false, "$h 49 20 $tail 0D")
        same(p, m(AcMode.HEAT, 16).copy(on = false, swing = true), true, "$h 48 20 $tail 0C")
    }

    @Test fun fujitsu() { // Fujitsu_AC_ASU18RLF
        val p = AcProtocol.FUJITSU
        val h = "14 63 00 10 10"
        same(p, off, true, "$h 02 FD")
        same(p, t(18), false, "$h FE 09 30 20 01 00 00 00 00 20 8F")
        same(p, t(30), false, "$h FE 09 30 E0 01 00 00 00 00 20 CF")
        same(p, m(AcMode.DRY, 22), false, "$h FE 09 30 60 02 00 00 00 00 20 4E")
        same(p, m(AcMode.HEAT, 16), false, "$h FE 09 30 00 04 00 00 00 00 20 AC")
        same(p, m(AcMode.FAN, 21), true, "$h FE 09 30 51 03 00 00 00 00 20 5C")
    }

    @Test fun mitsubishi() {
        // mitsubishi-MSY-GE10VA: نفس الحالة بمروحة 3 وريشة ثابتة وساعة 76.
        val b = AcProtocol.MITSUBISHI.frames(AcState(true, AcMode.COOL, 27, AcFan.HIGH), true)[0].bytes
        assertEquals("23 CB 26 01 00 20 18 0B 36", b.take(9).joinToString(" ") { "%02X".format(it) })
        assertEquals(b.dropLast(1).sum() and 0xFF, b.last())
        // Mitsubishi_SRK35ZS-W
        val h = "52 AE C3 1A E5"
        same(AcProtocol.MITSUBISHI_HEAVY, AcState(true, AcMode.COOL, 25, AcFan.HIGH), true, "$h F6 09 F7 08 FB 04 DF 20 DB 24 FF 00 7E 81")
        same(AcProtocol.MITSUBISHI_HEAVY, AcState(false, AcMode.COOL, 25, AcFan.HIGH), true, "$h FE 01 F7 08 FB 04 DF 20 DB 24 FF 00 7E 81")
        same(AcProtocol.MITSUBISHI_HEAVY, AcState(true, AcMode.HEAT, 25), false, "$h F3 0C F7 08 FF 00 DF 20 DB 24 FF 00 7E 81")
    }

    @Test fun everyStateIsASendableSignal() {
        for (p in AcProtocol.entries) for (mode in AcMode.entries) for (fan in AcFan.entries) for (temp in listOf(1, 16, 24, 99)) {
            for (on in listOf(true, false)) for (swing in listOf(true, false)) {
                val s = AcState(on, mode, temp, fan, swing)
                for (f in p.frames(p.clamp(s), on)) assertTrue(f.bytes.all { it in 0..255 }, "$p $s")
                val x = p.encode(s, on)
                assertTrue(x.pattern.size % 2 == 1 && x.pattern.all { it > 0 } && x.durationUs < MAX_SIGNAL_US, "$p $s ${x.durationUs}")
            }
        }
    }

    @Test fun savedAirConditionerSurvivesExportAndImport() {
        val p = Profile("a", "AC", source = "ac", confidence = "", kind = DeviceKind.AC, ac = AcSetup(AcProtocol.SHARP, AcState(true, AcMode.AUTO, 26, AcFan.LOW)))
        val back = Importers.import(p.export(), "x.json") as ImportResult.ProfileSuccess
        assertEquals(p, back.profile)
        // درجة خارج المدى في ملف معدَّل باليد ترجع لأقرب درجة مسموحة.
        val odd = Importers.import(p.export().replace("26", "99"), "x.json") as ImportResult.ProfileSuccess
        assertEquals(30, odd.profile.ac!!.state.temp)
    }

    @Test fun swingButtonMatchesTheKind() {
        for (p in AcProtocol.entries) if (p.swing == AcSwing.TOGGLE) assertNotNull(p.swingPress(cool)) else assertNull(p.swingPress(cool))
    }

    @Test fun brandsOnlyOrderTheList() {
        for (b in AcBrands.brands + "x") assertEquals(AcProtocol.entries.toSet(), AcBrands.protocols(b).toSet())
        assertEquals(AcProtocol.SHARP, AcBrands.protocols("sharp").first())
        assertEquals(0, AcBrands.knownCount("Unionaire"))
    }
}
