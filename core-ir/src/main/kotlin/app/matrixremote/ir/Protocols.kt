package app.matrixremote.ir

/**
 * بروتوكولات غير NEC القياسي. كل ترميز مكتوب من مواصفاته ومختبر على أمثلة معروفة.
 * [frames]: أقل عدد إطارات يعتبره الجهاز ضغطة واحدة. [periodUs]: من بداية إطار لبداية التالي.
 */
enum class IrProtocol(val carrierHz: Int, val addressBits: Int, val commandBits: Int, val frames: Int = 1, val periodUs: Int = 0) {
    /** إطار NEC بأي 4 بايت، حتى لو الأمر غير متبوع بمعكوسه. البايت الأدنى والبت الأدنى أولًا. */
    NEC32(38_000, 16, 16),
    NEC42(38_000, 13, 8),
    SAMSUNG32(38_000, 8, 8),
    RC5(36_000, 5, 6),
    /** RC5 ببت بداية ثانٍ صفر، أي الأوامر من 64 إلى 127. */
    RC5X(36_000, 5, 6),
    RC6(36_000, 8, 8),
    SIRC12(40_000, 5, 7, frames = 3, periodUs = 45_000),
    SIRC15(40_000, 8, 7, frames = 3, periodUs = 45_000),
    SIRC20(40_000, 13, 7, frames = 3, periodUs = 45_000),
    KASEIKYO(37_000, 26, 10),
    PIONEER(40_000, 8, 8, frames = 2, periodUs = 92_000),
    ;

    fun accepts(address: Int, command: Int): Boolean =
        address ushr addressBits == 0 && command ushr commandBits == 0

    /** [toggle] بت يتغير مع كل ضغطة جديدة في RC5 وRC6، وبدونه تُفهم الضغطتان كضغطة واحدة طويلة. */
    fun encode(address: Int, command: Int, toggle: Boolean): IrSignal {
        val a = address
        val c = command
        val frame = when (this) {
            NEC32 -> pulses(9000, 4500, 560, 560, 560, 1690, lsb(a, 16) + lsb(c, 16), stop = true)
            NEC42 -> pulses(
                9000, 4500, 560, 560, 560, 1690,
                lsb(a, 13) + lsb(a.inv(), 13) + lsb(c, 8) + lsb(c.inv(), 8), stop = true,
            )
            SAMSUNG32 -> pulses(4500, 4500, 550, 550, 550, 1650, lsb(a, 8) + lsb(a, 8) + lsb(c, 8) + lsb(c.inv(), 8), stop = true)
            PIONEER -> pulses(8500, 4225, 500, 500, 500, 1500, lsb(a, 8) + lsb(a.inv(), 8) + lsb(c, 8) + lsb(c.inv(), 8), stop = true)
            SIRC12, SIRC15, SIRC20 -> pulses(2400, 600, 600, 600, 1200, 600, lsb(c, 7) + lsb(a, addressBits), stop = false)
            KASEIKYO -> pulses(3456, 1728, 432, 432, 432, 1296, kaseikyo(a, c), stop = true)
            RC5, RC5X -> manchester(
                intArrayOf(), listOf(true, this == RC5, toggle) + msb(a, 5) + msb(c, 6), 888, markFirst = false,
            )
            RC6 -> manchester(
                intArrayOf(2666, 889), listOf(true, false, false, false, toggle) + msb(a, 8) + msb(c, 8), 444, markFirst = true, doubleBit = 4,
            )
        }
        if (frames == 1) return IrSignal(carrierHz, frame)
        val gap = periodUs - frame.sum()
        var all = frame
        repeat(frames - 1) { all = all + gap + frame }
        return IrSignal(carrierHz, all)
    }

    companion object {
        private fun lsb(v: Int, n: Int) = List(n) { v ushr it and 1 == 1 }
        private fun msb(v: Int, n: Int) = lsb(v, n).reversed()

        private fun pulses(
            headMark: Int, headSpace: Int, zeroMark: Int, zeroSpace: Int, oneMark: Int, oneSpace: Int, bits: List<Boolean>, stop: Boolean,
        ): IntArray {
            val t = ArrayList<Int>(bits.size * 2 + 3)
            t += headMark
            t += headSpace
            for (b in bits) {
                t += if (b) oneMark else zeroMark
                t += if (b) oneSpace else zeroSpace
            }
            // الإشارة تنتهي بنبضة دائمًا: نبضة ختام، أو بدون فراغ آخر بت.
            if (stop) t += zeroMark else t.removeAt(t.lastIndex)
            return t.toIntArray()
        }

        /** [markFirst]: البت 1 نبضة ثم فراغ (RC6)، وإلا فراغ ثم نبضة (RC5). */
        private fun manchester(header: IntArray, bits: List<Boolean>, half: Int, markFirst: Boolean, doubleBit: Int = -1): IntArray {
            val t = header.toMutableList()
            var level = t.size % 2 == 0 // ما بعد الفراغ نبضة
            var started = t.isNotEmpty()
            fun add(mark: Boolean, us: Int) {
                when {
                    !started && !mark -> return // فراغ قبل أول نبضة لا يُرسل
                    !started || mark == level && t.size == header.size -> t += us
                    (t.size % 2 == 1) == mark -> t[t.lastIndex] += us
                    else -> t += us
                }
                started = true
                level = mark
            }
            bits.forEachIndexed { i, b ->
                val us = if (i == doubleBit) half * 2 else half
                add(b == markFirst, us)
                add(b != markFirst, us)
            }
            if (t.size % 2 == 0) t.removeAt(t.lastIndex)
            return t.toIntArray()
        }

        /** العنوان: رقم الجهاز (2) ثم الشركة (16) ثم genre1 وgenre2 (4 و4). */
        private fun kaseikyo(a: Int, c: Int): List<Boolean> {
            val id = a ushr 24 and 3
            val vendor = a ushr 8 and 0xFFFF
            val v = (vendor and 0xFF) xor (vendor ushr 8)
            val b2 = (v and 0xF xor (v ushr 4)) or (a ushr 4 and 0xF shl 4)
            val b3 = (a and 0xF) or (c and 0xF shl 4)
            val b4 = (id shl 6) or (c ushr 4)
            return lsb(vendor, 16) + lsb(b2, 8) + lsb(b3, 8) + lsb(b4, 8) + lsb(b2 xor b3 xor b4, 8)
        }
    }
}
