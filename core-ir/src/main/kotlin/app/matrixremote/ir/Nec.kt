package app.matrixremote.ir

/** ترميز NEC وفكه. لا يقلب البتات أبدًا: قيمة 32 بت تخرج من البت الأعلى إلى الأدنى. */
object Nec {
    const val CARRIER_HZ = 38_000
    const val HEADER_MARK = 9000
    const val HEADER_SPACE = 4500
    const val BIT_MARK = 560
    const val ZERO_SPACE = 560
    const val ONE_SPACE = 1690
    const val REPEAT_SPACE = 2250
    const val FRAME_LENGTH = 67

    /** من بداية الإطار إلى بداية الإطار التالي. */
    const val FRAME_PERIOD_MS = 108L

    fun encode(value: Int): IntArray {
        val out = IntArray(FRAME_LENGTH)
        out[0] = HEADER_MARK
        out[1] = HEADER_SPACE
        for (i in 0 until 32) {
            out[2 + 2 * i] = BIT_MARK
            out[3 + 2 * i] = if (value ushr (31 - i) and 1 == 1) ONE_SPACE else ZERO_SPACE
        }
        out[66] = BIT_MARK
        return out
    }

    fun repeatPattern(): IntArray = intArrayOf(HEADER_MARK, REPEAT_SPACE, BIT_MARK)

    fun isRepeat(p: IntArray): Boolean =
        p.size >= 3 && p[0] in 7500..10500 && p[1] in 1700..2800 && p[2] in 300..900

    /** يفك أول إطار، بسماحية تكفي للتوقيتات الملتقطة. null لو ليس NEC أو الأمر غير متبوع بمعكوسه. */
    fun decode(p: IntArray): Int? {
        if (p.size < FRAME_LENGTH || p[0] !in 7500..10500 || p[1] !in 3700..5300) return null
        var v = 0
        for (i in 0 until 32) {
            if (p[2 + 2 * i] !in 300..900) return null
            val bit = when (p[3 + 2 * i]) {
                in 300..900 -> 0
                in 1250..2100 -> 1
                else -> return null
            }
            v = v shl 1 or bit
        }
        if (p[66] !in 300..900) return null
        return v.takeIf { IrCode.Nec(it).hasValidCommand }
    }

    fun reverse8(b: Int): Int = Integer.reverse(b and 0xFF) ushr 24
    fun reverseEachByte16(a: Int): Int = reverse8(a ushr 8) shl 8 or reverse8(a)
    fun swap16(a: Int): Int = (a and 0xFF shl 8) or (a ushr 8 and 0xFF)
}

/** [carrierOverride] يستخدم عند إعادة البحث بتردد مختلف. */
fun IrCode.toSignal(carrierOverride: Int? = null, toggle: Boolean = false): IrSignal = when (this) {
    is IrCode.Nec -> IrSignal(carrierOverride ?: Nec.CARRIER_HZ, Nec.encode(value))
    // تردد البروتوكول جزء من تعريفه، فإعادة البحث بتردد آخر لا تغيره.
    is IrCode.Coded -> protocol.encode(address, command, toggle)
    is IrCode.Raw -> IrSignal(carrierOverride ?: carrierHz, timings.toIntArray())
}

/** يحول التوقيتات إلى NEC لو كانت NEC فعلًا، وإلا يتركها خامًا. */
fun rawToCode(carrierHz: Int, timings: List<Int>): IrCode =
    Nec.decode(timings.toIntArray())?.let { IrCode.Nec(it) } ?: IrCode.Raw(carrierHz, timings)
