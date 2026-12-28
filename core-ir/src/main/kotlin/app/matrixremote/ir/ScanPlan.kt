package app.matrixremote.ir

/** [powerTail]: أول موضع لأوامر Power المعروفة داخل المستوى 6، أو null. المواضع مطلقة داخل الخطة. */
class ScanLevel(val number: Int, val start: Int, val codes: List<IrCode>, val powerTail: Int? = null) {
    val end: Int get() = start + codes.size
}

/**
 * قائمة مرتبة بكل ما سيُرسل. كل كود يظهر مرة واحدة في الخطة كلها، فالمستوى الأعلى يحذف ما سبق
 * تجربته، والعدد المعروض للمستخدم هو العدد الفعلي بعد الحذف.
 */
class ScanPlan(val levels: List<ScanLevel>) {
    val size: Int = levels.last().end

    /** يتغير لو تغيرت القاعدة، فلا نكمل بحثًا قديمًا من موضع خاطئ. */
    val fingerprint: String = levels.fold(17L) { h, l ->
        l.codes.fold(h * 31 + l.number) { a, c -> a * 1_000_003 + c.hashCode() }
    }.toString(16)

    fun codeAt(position: Int): IrCode = levelAt(position).let { it.codes[position - it.start] }

    /** المستوى الذي يحتوي الموضع. الموضع الأخير بعد النهاية يتبع آخر مستوى. */
    fun levelAt(position: Int): ScanLevel = levels.firstOrNull { position < it.end } ?: levels.last()

    fun codes(from: Int, to: Int): List<IrCode> = (from until to).map(::codeAt)

    companion object {
        const val FIRST_RISKY_LEVEL = 4

        /**
         * خطة نوع غير الريسيفر: 1 ريموتات المكتبة، 2 المستورد. التلفزيون يكمل بنفس المسح المنظم
         * للريسيفر، أما الأجهزة بلا قائمة فلا معنى لإرسال MENU لها.
         */
        fun buildFor(kind: DeviceKind, db: CodeDatabase, library: List<RemoteSet>, imported: List<RemoteSet>): ScanPlan {
            require(kind != DeviceKind.RECEIVER)
            return build(db, kind.hasMenu, library.mapNotNull { it.deviceTestEntry(db::isPower)?.code }, imported.mapNotNull { it.deviceTestEntry(db::isPower)?.code })
        }

        fun build(db: CodeDatabase): ScanPlan = build(db, true, null, null)

        private fun build(db: CodeDatabase, sweep: Boolean, first: List<IrCode>?, second: List<IrCode>?): ScanPlan {
            val menu = db.menuCommands
            val seen = HashSet<IrCode>()
            val levels = mutableListOf<ScanLevel>()

            fun add(codes: Sequence<IrCode>, allowPower: Boolean = false): List<IrCode> =
                codes.filter { (allowPower || !db.isPower(it)) && seen.add(it) }.toList()

            fun level(codes: List<IrCode>, tail: List<IrCode> = emptyList()) {
                val start = levels.lastOrNull()?.end ?: 0
                levels += ScanLevel(
                    levels.size + 1, start, codes + tail,
                    if (tail.isEmpty()) null else start + codes.size,
                )
            }

            // 1: أكواد الملف الصريحة، ثم أوامر MENU الشائعة لعناوينه التي لم يذكر لها كودًا.
            val order = db.matrix.scanOrder.sortedBy { it.rank }
            // المجرّب على جهاز فعلي: أكثر من زر، لأن زر القائمة نفسه قد يكون مستنتجًا.
            val verified = db.verified.flatMap { r ->
                listOf(Button.MENU, Button.OK, Button.INFO, Button.N2).mapNotNull(r::codeFor)
            }
            level(
                if (first != null) add(first.asSequence()) else add(
                    verified.asSequence() + order.asSequence().flatMap { it.codes } +
                        order.asSequence().filter { it.testMenuCode == null }
                            .flatMap { e -> menu.map { IrCode.Nec(e.address, it) } },
                ),
            )

            // 2: كود اختبار واحد حقيقي لكل ريموت في القاعدة.
            level(add((second ?: db.remotes.mapNotNull { it.testEntry(db::isPower)?.code }).asSequence()))
            if (!sweep) return ScanPlan(levels)

            // 3: تنويعات العناوين المعروفة.
            val variants = db.knownAddresses.flatMap(::addressVariants).distinct()
            level(add(menu.asSequence().flatMap { c -> variants.map { IrCode.Nec(it, c) } }))

            // 4 و5: العناوين المعروفة أولًا ثم الباقي بالترتيب.
            val firstBytes = (db.knownAddresses.flatMap { listOf(it ushr 8, Nec.reverse8(it ushr 8)) } + (0..255))
                .distinct()
            val inverse = firstBytes.map { it shl 8 or (it.inv() and 0xFF) }
            level(add(inverse.asSequence().flatMap { a -> menu.map { IrCode.Nec(a, it) } }))
            level(add(firstBytes.asSequence().flatMap { b -> menu.map { IrCode.Nec(b shl 8 or b, it) } }))

            // 6: باقي أوامر A,~A، وكل ما عُرف أنه Power في آخر القائمة خلف تنبيه منفصل.
            val normal = (0..255).filter { it !in db.powerCommands }
            val main = add(inverse.asSequence().flatMap { a -> normal.map { IrCode.Nec(a, it) } })
            val tail = add(inverse.asSequence().flatMap { a -> (0..255).map { IrCode.Nec(a, it) } }, allowPower = true) +
                // ما أُجّل من المستويات السابقة لأن مصدرًا سماه Power، وعنوانه ليس A,~A.
                add(menu.asSequence().flatMap { c -> (variants + firstBytes.map { it shl 8 or it }).map { IrCode.Nec(it, c) } }, allowPower = true)
            level(main, tail)
            return ScanPlan(levels)
        }

        /** تبديل البايتين، وقلب بتات كل بايت، والمكرر بدل المعكوس والعكس. */
        fun addressVariants(address: Int): List<Int> {
            val bases = listOf(address, Nec.reverseEachByte16(address))
            return bases.flatMap { a ->
                val hi = a ushr 8 and 0xFF
                val lo = a and 0xFF
                listOf(
                    a, Nec.swap16(a),
                    hi shl 8 or (hi.inv() and 0xFF), hi shl 8 or hi,
                    lo shl 8 or (lo.inv() and 0xFF), lo shl 8 or lo,
                )
            }.distinct()
        }
    }
}
