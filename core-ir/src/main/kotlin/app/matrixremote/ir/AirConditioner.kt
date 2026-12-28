package app.matrixremote.ir

import kotlinx.serialization.Serializable

@Serializable
enum class AcMode { AUTO, COOL, DRY, FAN, HEAT }

@Serializable
enum class AcFan { AUTO, LOW, MED, HIGH }

/** حالة التكييف كما يعرضها الريموت. ريموت التكييف يبعت الحالة كلها مع كل ضغطة، لا زرًا واحدًا. */
@Serializable
data class AcState(
    val on: Boolean = false,
    val mode: AcMode = AcMode.COOL,
    val temp: Int = 24,
    val fan: AcFan = AcFan.AUTO,
    val swing: Boolean = false,
)

/** تكييف محفوظ: البروتوكول وآخر حالة أُرسلت. */
@Serializable
data class AcSetup(val protocol: AcProtocol, val state: AcState = AcState())

enum class AcSwing {
    /** جزء من الحالة: يعمل ويقف بوضوح. */
    STATE,
    /** ضغطة مستقلة تعكس الوضع الحالي، ولا نعرف نتيجتها. */
    TOGGLE,
    NONE,
}

private fun reverse8(b: Int) = Integer.reverse(b) ushr 24 and 0xFF
private fun sum(b: List<Int>) = b.sum() and 0xFF
private fun xor(b: List<Int>) = b.fold(0) { a, x -> a xor x }

/**
 * بروتوكولات التكييف. الصيغ مستنتجة من تسجيلات لريموتات حقيقية ومختبرة عليها في AcProtocolTest.
 * [powerToggles]: زر التشغيل يعكس الحالة بدل ما يحددها.
 */
enum class AcProtocol(
    /** أشهر ماركات تستخدمه، للعرض. */
    val label: String,
    val temps: IntRange,
    val swing: AcSwing = AcSwing.STATE,
    val powerToggles: Boolean = false,
) {
    COOLIX("Midea / Carrier R05", 17..30, AcSwing.TOGGLE),
    MIDEA("Midea / Carrier RG57", 17..30, AcSwing.TOGGLE),
    GREE("Gree", 16..30),
    SHARP("Sharp", 16..30, AcSwing.NONE),
    SAMSUNG("Samsung", 16..30),
    LG("LG", 16..30, AcSwing.TOGGLE),
    LG2("LG 2", 16..30, AcSwing.TOGGLE),
    TCL("TCL", 16..31),
    HAIER("Haier", 16..30),
    HISENSE("Hisense", 16..30, AcSwing.TOGGLE, powerToggles = true),
    TOSHIBA("Toshiba", 17..30, AcSwing.TOGGLE),
    ELECTRA("Electra / AUX", 16..32),
    DAIKIN("Daikin", 16..30),
    DAIKIN152("Daikin 2", 16..30),
    DAIKIN216("Daikin 3", 16..30),
    PANASONIC("Panasonic", 16..30),
    FUJITSU("Fujitsu", 16..30),
    MITSUBISHI("Mitsubishi Electric", 16..31),
    MITSUBISHI_HEAVY("Mitsubishi Heavy", 17..31, AcSwing.NONE),
    ;

    fun clamp(s: AcState): AcState = s.copy(temp = s.temp.coerceIn(temps))

    /** [turning]: الضغطة تغيّر التشغيل نفسه، وبعض الأنواع تحتاج إطارًا مختلفًا وقتها. */
    fun encode(state: AcState, turning: Boolean): IrSignal = signal(frames(clamp(state), turning))

    /** زر الريش للأنواع التي ريشها ضغطة مستقلة. */
    fun swingPress(state: AcState): IrSignal? = when (this) {
        COOLIX -> signal(coolix(0x6B, 0xE0))
        MIDEA -> signal(midea(0xA2, 0x01, 0xFF))
        LG, LG2 -> signal(listOf(lg(1, 0, 0, 0)))
        TOSHIBA -> signal(List(2) { Frame(listOf(0xF2, 0x0D, 0x01, 0xFE, 0x21, 0x04, 0x25), gapUs = 7450) })
        HISENSE -> signal(hisense(clamp(state), turning = false, swing = true))
        else -> null
    }

    /** إطار بيانات. [bits] فارغ يعني كل البايتات. [head] لا يتكرر في إطارات تكملة Gree وHisense. */
    internal class Frame(val bytes: List<Int>, val bits: Int = bytes.size * 8, val gapUs: Int = 0, val head: Boolean = true, val raw: IntArray? = null)

    internal fun frames(s: AcState, turning: Boolean): List<Frame> = when (this) {
        COOLIX -> when {
            !s.on -> coolix(0x7B, 0xE0)
            else -> {
                val fan = when {
                    s.mode == AcMode.AUTO || s.mode == AcMode.DRY -> 0x1F
                    else -> pick(s.fan, 0xBF, 0x9F, 0x5F, 0x3F)
                }
                val t = if (s.mode == AcMode.FAN) 0xE else COOLIX_TEMPS[s.temp - 17]
                coolix(fan, t shl 4 or mode(s, auto = 0x8, cool = 0x0, dry = 0x4, fan = 0x4, heat = 0xC))
            }
        }
        MIDEA -> {
            // 0x20: سرعة المروحة تلقائية وهي اختيار المستخدم، لا جزء من وضع التلقائي أو التجفيف.
            val free = s.mode != AcMode.AUTO && s.mode != AcMode.DRY
            val fan = if (!free) 0 else pick(s.fan, 0x20, 0x08, 0x10, 0x18)
            val t = if (s.mode == AcMode.FAN) 0x1E else s.temp - 17
            midea(0xA1, (if (s.on) 0x80 else 0) or fan or mode(s, auto = 2, cool = 0, dry = 1, fan = 4, heat = 3), 0x40 or t)
        }
        GREE -> {
            val b = mutableListOf(
                mode(s, auto = 0, cool = 1, dry = 2, fan = 3, heat = 4) or bit(s.on, 0x08) or (pick(s.fan, 0, 1, 2, 3) shl 4) or bit(s.swing, 0x40),
                s.temp - 16, 0x20, 0x50, if (s.swing) 0x01 else 0x00, 0x40, 0x00,
            )
            b += (b.take(4).sumOf { it and 0xF } + b.drop(4).sumOf { it ushr 4 } + 10 and 0xF) shl 4
            // بين النصفين ثلاثة بتات ثابتة: 010.
            val block = listOf(Frame(b.take(4) + 0x02, bits = 35, gapUs = 20_000), Frame(b.drop(4), gapUs = 40_000, head = false))
            block + block
        }
        SHARP -> {
            val fixed = s.mode == AcMode.AUTO || s.mode == AcMode.DRY
            val b = mutableListOf(
                0xAA, 0x5A, 0xCF, 0x10, if (fixed) 0x00 else 0xC0 or (s.temp - 15), if (!s.on) 0x21 else if (turning) 0x11 else 0x31,
                (if (fixed) 2 else pick(s.fan, 2, 3, 5, 7)) shl 4 or mode(s, auto = 0, cool = 2, dry = 3, fan = 0, heat = 1),
                0x00, 0x0F, 0x80, if (turning) 0x00 else 0x04, 0xE0, 0x01,
            )
            val x = xor(b)
            b[12] = ((x ushr 4) xor (x and 0xF)) shl 4 or 1
            listOf(Frame(b))
        }
        SAMSUNG -> {
            val fan = if (s.mode == AcMode.AUTO) 0 else pick(s.fan, 0, 2, 4, 5)
            val first = samsung(listOf(0x02, 0x02, 0x00, 0, 0, 0, bit(s.on, 0x30) or 0xC0))
            val state = samsung(
                listOf(
                    0x01, 0x02, if (s.swing) 0xA0 else 0xF0, 0x71, (s.temp - 16) shl 4,
                    mode(s, auto = 8, cool = 1, dry = 2, fan = 3, heat = 4) shl 4 or (fan shl 1) or 1, bit(s.on, 0x30) or 0xC0,
                ),
            )
            val power = Frame(listOf(0x01, 0xD2, 0x0F, 0, 0, 0, 0), gapUs = 2950)
            listOf(Frame(emptyList(), raw = intArrayOf(690, 17_844), head = false), first) + (if (turning) listOf(power) else emptyList()) + state
        }
        LG, LG2 -> listOf(
            if (!s.on) lg(0xC, 0, 0, 5)
            else lg(0, mode(s, auto = 3, cool = 0, dry = 1, fan = 2, heat = 4), s.temp - 15, pick(s.fan, 5, 0, 2, 4)),
        )
        TCL -> {
            val b = listOf(
                0x23, 0xCB, 0x26, 0x01, 0x00, if (s.on) 0x24 else 0x20, mode(s, auto = 8, cool = 3, dry = 2, fan = 7, heat = 1),
                31 - s.temp, pick(s.fan, 0, 2, 3, 5) or bit(s.swing, 0x38), 0, 0, 0, 0x80,
            )
            listOf(Frame(b + sum(b)))
        }
        HAIER -> {
            val b = listOf(
                0xA6, (s.temp - 16) shl 4 or (if (!s.on) 0x0 else if (s.swing) 0xC else 0x2), 0x00, 0x00, bit(s.on, 0x40),
                pick(s.fan, 0xA0, 0x60, 0x40, 0x20), 0x00, mode(s, auto = 0x00, cool = 0x20, dry = 0x40, fan = 0xC0, heat = 0x80),
                0, 0, 0, 0, if (turning) 0x05 else 0x01,
            )
            listOf(Frame(b + sum(b)))
        }
        HISENSE -> hisense(s, turning, swing = false)
        TOSHIBA -> {
            val m = if (!s.on) 7 else mode(s, auto = 0, cool = 1, dry = 2, fan = 4, heat = 3)
            val b = listOf(0xF2, 0x0D, 0x03, 0xFC, 0x01, (s.temp - 17) shl 4, pick(s.fan, 0x00, 0x40, 0x80, 0xC0) or m, 0x00)
            List(2) { Frame(b + xor(b), gapUs = 7450) }
        }
        ELECTRA -> {
            val fixed = s.mode == AcMode.AUTO || s.mode == AcMode.FAN
            val fan = if (s.mode == AcMode.FAN && s.fan == AcFan.AUTO) 0x40 else pick(s.fan, 0xA0, 0x60, 0x40, 0x20)
            val b = listOf(
                0xC3, (if (fixed) 0 else (s.temp - 8) shl 3) or (if (s.swing) 0 else 7), 0xE0, 0x00, fan, 0x00,
                mode(s, auto = 0x00, cool = 0x20, dry = 0x40, fan = 0xC0, heat = 0x80), 0x00, 0x00, bit(s.on, 0x20), 0x00, if (turning) 0x05 else 0x00,
            )
            listOf(Frame(b + sum(b)))
        }
        DAIKIN -> listOf(
            LEADER,
            daikin(listOf(0x00, 0xC5, 0x00, 0x00), 35_500), daikin(listOf(0x00, 0x42, 0x00, 0x00), 35_500),
            daikin(listOf(0x00, 0x00, 0x08 or daikinMode(s), daikinTemp(s), 0x00, daikinFan(s), 0x00, 0x00, 0x06, 0x60, 0x00, 0x00, 0xC1, 0x80, 0x00)),
        )
        DAIKIN152 -> listOf(
            LEADER,
            daikin(listOf(0x00, 0x00, daikinMode(s), daikinTemp(s), 0x00, daikinFan(s), 0, 0, 0, 0, 0x00, 0x00, 0xC5, if (s.on) 0x00 else 0x40, 0x00)),
        )
        DAIKIN216 -> listOf(
            daikin(listOf(0xF0, 0x00, 0x00, 0x00), 29_640),
            daikin(listOf(0x00, 0x00, daikinMode(s), daikinTemp(s), 0x00, daikinFan(s), 0, 0, 0, 0, 0x00, 0x00, 0xC0, 0x00, 0x00)),
        )
        PANASONIC -> {
            val b = listOf(
                0x02, 0x20, 0xE0, 0x04, 0x00, mode(s, auto = 0, cool = 3, dry = 2, fan = 6, heat = 4) shl 4 or 0x08 or bit(s.on, 0x01), s.temp * 2, 0x80,
                pick(s.fan, 0xA, 0x3, 0x5, 0x7) shl 4 or (if (s.swing) 0xF else 0x3), 0x00, 0x00, 0x0E, 0xE0, 0x00, 0x00, 0x81, 0x00, 0x00,
            )
            listOf(Frame(listOf(0x02, 0x20, 0xE0, 0x04, 0x00, 0x00, 0x00, 0x06), gapUs = 9_990), Frame(b + sum(b)))
        }
        FUJITSU -> {
            val head = listOf(0x14, 0x63, 0x00, 0x10, 0x10)
            if (!s.on) listOf(Frame(head + listOf(0x02, 0xFD)))
            else {
                val b = listOf(
                    0x30, (s.temp - 16) shl 4 or bit(turning, 0x01), mode(s, auto = 0, cool = 1, dry = 2, fan = 3, heat = 4),
                    pick(s.fan, 0, 3, 2, 1) or bit(s.swing, 0x10), 0, 0, 0, 0x20,
                )
                listOf(Frame(head + listOf(0xFE, 0x09) + b + (-b.sum() and 0xFF)))
            }
        }
        MITSUBISHI -> {
            val b = listOf(
                0x23, 0xCB, 0x26, 0x01, 0x00, bit(s.on, 0x20), mode(s, auto = 0x20, cool = 0x18, dry = 0x10, fan = 0x38, heat = 0x08), s.temp - 16,
                mode(s, auto = 0x30, cool = 0x36, dry = 0x32, fan = 0x30, heat = 0x30), pick(s.fan, 0x80, 1, 2, 3) or (if (s.swing) 0x78 else 0x40),
                0, 0, 0, 0, 0, 0, 0,
            )
            List(2) { Frame(b + sum(b), gapUs = 17_100) }
        }
        MITSUBISHI_HEAVY -> {
            val values = listOf(
                mode(s, auto = 0, cool = 1, dry = 2, fan = 3, heat = 4) or bit(s.on, 0x08), s.temp - 17, pick(s.fan, 0, 1, 2, 4), 0x20, 0x24, 0x00,
            )
            listOf(Frame(listOf(0x52, 0xAE, 0xC3, 0x1A, 0xE5) + values.flatMap { listOf(it.inv() and 0xFF, it) } + listOf(0x7E, 0x81)))
        }
    }

    private class Timing(val headMark: Int, val headSpace: Int, val mark: Int, val zero: Int, val one: Int, val msb: Boolean = false)

    private val timing: Timing
        get() = when (this) {
            COOLIX, MIDEA -> Timing(4420, 4380, 560, 530, 1600, msb = true)
            GREE -> Timing(9000, 4500, 620, 540, 1640)
            SHARP -> Timing(3800, 1900, 470, 490, 1400)
            SAMSUNG -> Timing(3060, 8880, 550, 450, 1440)
            LG -> Timing(8500, 4200, 540, 540, 1560, msb = true)
            LG2 -> Timing(3200, 9650, 580, 430, 1490, msb = true)
            TCL -> Timing(3110, 1560, 510, 340, 1060)
            HAIER -> Timing(3030, 4470, 540, 560, 1670, msb = true)
            HISENSE -> Timing(9000, 4500, 540, 560, 1690)
            TOSHIBA -> Timing(4400, 4400, 540, 540, 1620, msb = true)
            ELECTRA -> Timing(9000, 4500, 560, 640, 1720)
            DAIKIN, DAIKIN152, DAIKIN216 -> Timing(3500, 1710, 440, 430, 1290)
            PANASONIC -> Timing(3500, 1730, 440, 430, 1290)
            FUJITSU -> Timing(3300, 1640, 410, 415, 1235)
            MITSUBISHI -> Timing(3450, 1740, 440, 425, 1280)
            MITSUBISHI_HEAVY -> Timing(3200, 1590, 385, 405, 1205)
        }

    private fun signal(frames: List<Frame>): IrSignal {
        val t = timing
        val out = ArrayList<Int>(600)
        frames.forEachIndexed { n, f ->
            if (f.raw != null) {
                f.raw.forEach { out += it }
                return@forEachIndexed
            }
            if (this == HAIER) { out += 3030; out += 3100 }
            if (f.head) { out += t.headMark; out += t.headSpace }
            for (i in 0 until f.bits) {
                val b = f.bytes[i / 8]
                val one = b ushr (if (t.msb) 7 - i % 8 else i % 8) and 1 == 1
                out += t.mark
                out += if (one) t.one else t.zero
            }
            out += t.mark
            if (n < frames.lastIndex) out += f.gapUs
        }
        return IrSignal(38_000, out.toIntArray())
    }

    private fun samsung(b: List<Int>): Frame {
        // عدد الآحاد في كل ما عدا خانتي الفحص، معكوسًا.
        val c = b.sumOf { Integer.bitCount(it) }.inv() and 0xFF
        return Frame(listOf(b[0], b[1] or (c and 0xF shl 4), b[2] or (c ushr 4)) + b.drop(3), gapUs = 2950)
    }

    private fun hisense(s: AcState, turning: Boolean, swing: Boolean): List<Frame> {
        val a = listOf(
            0x83, 0x06, pick(s.fan, 0, 3, 2, 1) or bit(turning, 0x04) or bit(swing, 0x80),
            (s.temp - 16) shl 4 or mode(s, auto = 1, cool = 2, dry = 3, fan = 4, heat = 0), 0x00, 0x00,
        )
        val b = listOf(0x80, 0x00, bit(swing, 0x40), 0, 0, 0, 0)
        val c = listOf(0x00, if (swing) 0x07 else if (turning) 0x01 else 0x02, 0x00, 0x00, 0x08, 0x00)
        return listOf(Frame(a, gapUs = 8_000), Frame(b + xor(a.drop(2) + b), gapUs = 8_000, head = false), Frame(c + xor(c), head = false))
    }

    private companion object {
        val COOLIX_TEMPS = listOf(0x0, 0x1, 0x3, 0x2, 0x6, 0x7, 0x5, 0x4, 0xC, 0xD, 0x9, 0x8, 0xA, 0xB)

        /** خمس بتات صفر قبل إطارات Daikin. */
        val LEADER = Frame(emptyList(), raw = intArrayOf(440, 430, 440, 430, 440, 430, 440, 430, 440, 430, 440, 25_000), head = false)

        fun bit(on: Boolean, v: Int) = if (on) v else 0
        fun pick(f: AcFan, auto: Int, low: Int, med: Int, high: Int) =
            when (f) { AcFan.AUTO -> auto; AcFan.LOW -> low; AcFan.MED -> med; AcFan.HIGH -> high }
        fun mode(s: AcState, auto: Int, cool: Int, dry: Int, fan: Int, heat: Int) =
            when (s.mode) { AcMode.AUTO -> auto; AcMode.COOL -> cool; AcMode.DRY -> dry; AcMode.FAN -> fan; AcMode.HEAT -> heat }

        fun coolix(b: Int, c: Int): List<Frame> {
            val f = Frame(listOf(0xB2, 0x4D, b, b.inv() and 0xFF, c, c.inv() and 0xFF), gapUs = 5200)
            return listOf(f, f)
        }

        /** الإطار ثم معكوسه. مجموع الفحص على البايتات معكوسة البتات. */
        fun midea(a: Int, b: Int, t: Int): List<Frame> {
            val d = listOf(a, b, t, 0xFF, 0xFF)
            val f = d + reverse8(-d.sumOf(::reverse8) and 0xFF)
            return listOf(Frame(f, gapUs = 5160), Frame(f.map { it.inv() and 0xFF }))
        }

        /** 28 بت: 88 ثم أربع خانات ثم مجموعها. */
        fun lg(a: Int, b: Int, c: Int, d: Int): Frame =
            Frame(listOf(0x88, a shl 4 or b, c shl 4 or d, (a + b + c + d and 0xF) shl 4), bits = 28)

        fun daikin(body: List<Int>, gapUs: Int = 0): Frame {
            val b = listOf(0x11, 0xDA, 0x27) + body
            return Frame(b + sum(b), gapUs = gapUs)
        }
        fun daikinMode(s: AcState) = mode(s, auto = 0, cool = 3, dry = 2, fan = 6, heat = 4) shl 4 or bit(s.on, 0x01)
        fun daikinTemp(s: AcState) = if (s.mode == AcMode.DRY) 0xC0 else s.temp * 2
        fun daikinFan(s: AcState) = pick(s.fan, 0xA, 0x3, 0x5, 0x7) shl 4 or bit(s.swing, 0x0F)
    }
}

object AcBrands {
    /** الترتيب من الأكثر انتشارًا في السوق المصري. يحدد ترتيب التجربة فقط. */
    private val popular = AcProtocol.entries.toList()

    /** الأنواع المعروفة لكل ماركة، وبعدها الباقي: نفس الماركة تغيّر المصنع من موديل للتاني. */
    private val known = mapOf(
        "Carrier" to listOf(AcProtocol.COOLIX, AcProtocol.MIDEA),
        "Midea" to listOf(AcProtocol.COOLIX, AcProtocol.MIDEA),
        "Sharp" to listOf(AcProtocol.SHARP), "Gree" to listOf(AcProtocol.GREE), "Tornado" to listOf(AcProtocol.GREE),
        "LG" to listOf(AcProtocol.LG, AcProtocol.LG2, AcProtocol.TCL), "Samsung" to listOf(AcProtocol.SAMSUNG), "Haier" to listOf(AcProtocol.HAIER),
        "Electrolux" to listOf(AcProtocol.HAIER), "TCL" to listOf(AcProtocol.TCL), "Hisense" to listOf(AcProtocol.HISENSE),
        "Toshiba" to listOf(AcProtocol.TOSHIBA, AcProtocol.MIDEA), "Electra" to listOf(AcProtocol.ELECTRA), "AUX" to listOf(AcProtocol.ELECTRA),
        "Daikin" to listOf(AcProtocol.DAIKIN, AcProtocol.DAIKIN152, AcProtocol.DAIKIN216), "Panasonic" to listOf(AcProtocol.PANASONIC),
        "Fujitsu" to listOf(AcProtocol.FUJITSU), "Mitsubishi Electric" to listOf(AcProtocol.MITSUBISHI),
        "Mitsubishi Heavy" to listOf(AcProtocol.MITSUBISHI_HEAVY), "York" to listOf(AcProtocol.COOLIX, AcProtocol.GREE),
        "Pioneer" to listOf(AcProtocol.MIDEA), "Beko" to listOf(AcProtocol.COOLIX), "Ariston" to listOf(AcProtocol.MIDEA),
        "Unionaire" to emptyList(), "Fresh" to emptyList(), "White Whale" to emptyList(), "Zanussi" to emptyList(), "Bosch" to emptyList(),
    )

    val brands: List<String> get() = known.keys.toList()

    /** [first] اختيارات السيرفر لهذه الماركة، تسبق المعروف هنا. */
    fun protocols(brand: String?, first: List<AcProtocol> = emptyList()): List<AcProtocol> =
        (first + known.entries.firstOrNull { it.key.equals(brand, true) }?.value.orEmpty() + popular).distinct()

    /** كم نوع من أول القائمة معروف لهذه الماركة. */
    fun knownCount(brand: String, first: List<AcProtocol> = emptyList()): Int =
        (first + known.entries.firstOrNull { it.key.equals(brand, true) }?.value.orEmpty()).distinct().size
}
