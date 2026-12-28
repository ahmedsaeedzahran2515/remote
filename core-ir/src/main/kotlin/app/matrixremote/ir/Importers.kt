package app.matrixremote.ir

import kotlinx.serialization.SerializationException

enum class ImportFormat { FLIPPER, PRONTO, LIRC, NEC_HEX, APP_JSON, MATRIX_JSON }

enum class ImportError { EMPTY, TOO_LARGE, UNKNOWN_FORMAT, CORRUPT, NO_USABLE_CODES, BAD_INVERSE }

/** [skipped] أسماء إشارات موجودة في الملف لكن بروتوكولها غير مدعوم أو بياناتها ناقصة. */
sealed interface ImportResult {
    data class Success(val format: ImportFormat, val sets: List<RemoteSet>, val skipped: List<String>) : ImportResult
    data class ProfileSuccess(val profile: Profile) : ImportResult
    data class BackupSuccess(val backup: Backup) : ImportResult
    data class Failure(val error: ImportError, val detail: String = "") : ImportResult
}

private class ImportFailure(val error: ImportError, detail: String = "") : Exception(detail)

object Importers {
    const val MAX_CHARS = 2_000_000
    const val MAX_CODES = 5_000
    private const val MAX_CHANNELS = 200
    private const val MAX_TIMINGS = 2_000
    const val SOURCE_IMPORTED = "مستورد من المستخدم"
    private const val CONFIDENCE = "غير محدد"

    /** لا يرمي استثناء مهما كان المحتوى. */
    fun import(text: String, fileName: String): ImportResult = try {
        when {
            text.length > MAX_CHARS -> throw ImportFailure(ImportError.TOO_LARGE)
            text.isBlank() -> throw ImportFailure(ImportError.EMPTY)
            else -> parse(text.removePrefix("\uFEFF").replace("\r\n", "\n").replace('\r', '\n'), fileName)
        }
    } catch (e: ImportFailure) {
        ImportResult.Failure(e.error, e.message.orEmpty())
    } catch (e: SerializationException) {
        ImportResult.Failure(ImportError.CORRUPT, e.message.orEmpty().lineSequence().first().take(200))
    } catch (e: IllegalArgumentException) {
        ImportResult.Failure(ImportError.CORRUPT, e.message.orEmpty().take(200))
    }

    private fun parse(text: String, fileName: String): ImportResult {
        val title = fileName.substringAfterLast('/').substringBeforeLast('.').ifBlank { "import" }.take(60)
        val head = text.trimStart()
        return when {
            head.startsWith("{") -> json(head)
            head.startsWith("Filetype: IR") -> result(ImportFormat.FLIPPER, title, flipper(text))
            Regex("(?m)^\\s*begin\\s+remote\\b").containsMatchIn(text) -> lirc(text, title)
            PRONTO_LINE.containsMatchIn(text) -> result(ImportFormat.PRONTO, title, pronto(text))
            HEX_LINE.containsMatchIn(text) -> result(ImportFormat.NEC_HEX, title, necHex(text))
            else -> throw ImportFailure(ImportError.UNKNOWN_FORMAT)
        }
    }

    private class Parsed(val codes: List<Pair<String, IrCode>>, val skipped: List<String>)

    private fun set(title: String, codes: List<Pair<String, IrCode>>): RemoteSet {
        if (codes.size > MAX_CODES) throw ImportFailure(ImportError.TOO_LARGE)
        return RemoteSet(
            "import_" + "%08x".format((title to codes).hashCode()), title, SOURCE_IMPORTED, "", CONFIDENCE,
            CodeDatabase.entriesOf(codes.distinct()),
        )
    }

    private fun result(format: ImportFormat, title: String, p: Parsed): ImportResult {
        if (p.codes.isEmpty()) throw ImportFailure(ImportError.NO_USABLE_CODES, p.skipped.take(5).joinToString())
        return ImportResult.Success(format, listOf(set(title, p.codes)), p.skipped)
    }

    // ---------- JSON ----------

    private fun json(text: String): ImportResult {
        if ("\"matrix_models\"" in text && "\"scan_order\"" in text) {
            val sets = MatrixFile.parse(text).remotes.map(CodeDatabase::toSet)
            if (sets.isEmpty()) throw ImportFailure(ImportError.NO_USABLE_CODES)
            return ImportResult.Success(ImportFormat.MATRIX_JSON, sets, emptyList())
        }
        if ("\"${Backup.FORMAT}\"" in text) return backup(Backup.parse(text))
        return ImportResult.ProfileSuccess(clean(parseProfileFile(text).profile))
    }

    private fun backup(b: Backup): ImportResult {
        if (b.profiles.size > Backup.MAX_ITEMS || b.scenes.size > Backup.MAX_ITEMS) throw ImportFailure(ImportError.TOO_LARGE)
        if (b.profiles.distinctBy { it.id }.size != b.profiles.size) throw ImportFailure(ImportError.CORRUPT)
        // جهاز مسح المستخدم كل أزراره لا يوقف رجوع الباقي.
        val profiles = b.profiles.filter { it.isUsable }.map(::clean)
        if (profiles.isEmpty()) throw ImportFailure(ImportError.NO_USABLE_CODES)
        val ids = profiles.map { it.id }.toSet()
        return ImportResult.BackupSuccess(b.copy(profiles = profiles, scenes = b.scenes.mapNotNull { it.cleaned(ids) }))
    }

    /** نفس الفحوصات لأي ريموت يدخل من ملف. */
    private fun clean(profile: Profile): Profile {
        val all = profile.buttons.values + profile.extras.map { it.code }
        if (!profile.isUsable) throw ImportFailure(ImportError.NO_USABLE_CODES)
        if (all.size > MAX_CODES) throw ImportFailure(ImportError.TOO_LARGE)
        all.forEach {
            when (it) {
                is IrCode.Nec -> if (!it.hasValidCommand) throw ImportFailure(ImportError.BAD_INVERSE, it.value.hex32())
                is IrCode.Coded -> if (!it.isValid) throw ImportFailure(ImportError.CORRUPT, it.describe().take(40))
                is IrCode.Raw -> if (!validRaw(it.carrierHz, it.timings)) throw ImportFailure(ImportError.CORRUPT)
            }
        }
        return profile.copy(
            name = profile.name.take(60).ifBlank { "import" }, address = profile.address?.and(0xFFFF), wizard = null,
            tv = profile.tv?.unpaired()?.takeIf { it.hasValidHost },
            ac = profile.ac?.let { it.copy(state = it.protocol.clamp(it.state)) },
            channels = profile.channels.map { it.copy(name = it.name.trim().take(SavedChannel.MAX_NAME)) }.filter { it.isValid }.take(MAX_CHANNELS),
            names = profile.names.mapValues { it.value.trim().take(Profile.MAX_NAME) }.filterValues { it.isNotEmpty() },
        )
    }

    private val Profile.isUsable get() = buttons.isNotEmpty() || extras.isNotEmpty() || ac != null || tv?.hasValidHost == true

    private fun validRaw(carrier: Int, t: List<Int>) =
        carrier in 10_000..1_000_000 && t.size in 3..MAX_TIMINGS && t.all { it > 0 } &&
            t.sumOf { it.toLong() } < MAX_SIGNAL_US

    // ---------- Flipper .ir ----------

    private fun flipper(text: String): Parsed {
        // ملفات IR_Plus المحولة تخزن البايتين معكوسي الموضع وبتاتها MSB. نميزها بتعليق المحوّل.
        val irPlus = Regex("(?m)^#.*Autogenerated from ircodes/").containsMatchIn(text)
        val codes = mutableListOf<Pair<String, IrCode>>()
        val skipped = mutableListOf<String>()
        for (block in text.split(Regex("(?m)^name:")).drop(1)) {
            val name = block.lineSequence().first().trim().take(60)
            val kv = block.lineSequence().drop(1).filter { ':' in it && !it.startsWith("#") }
                .associate { it.substringBefore(':').trim() to it.substringAfter(':').trim() }
            val code = when (kv["type"]) {
                "raw" -> {
                    val hz = kv["frequency"]?.toIntOrNull()
                    val t = ints(kv["data"].orEmpty())
                    if (hz != null && t != null && validRaw(hz, t)) rawToCode(hz, t) else null
                }
                "parsed" -> flipperParsed(kv, irPlus)
                else -> null
            }
            if (code != null) codes += name to code else skipped += name
        }
        return Parsed(codes, skipped)
    }

    private fun flipperParsed(kv: Map<String, String>, irPlus: Boolean): IrCode? {
        val a = hexBytes(kv["address"]) ?: return null
        val c = hexBytes(kv["command"]) ?: return null
        if (kv["protocol"] !in setOf("NEC", "NECext")) return flipperCoded(kv["protocol"], a, c)
        val value = when {
            irPlus -> bytes(a[1], a[0], c[1], c[0])
            kv["protocol"] == "NEC" -> {
                val ra = Nec.reverse8(a[0])
                val rc = Nec.reverse8(c[0])
                bytes(ra, ra.inv(), rc, rc.inv())
            }
            else -> bytes(Nec.reverse8(a[0]), Nec.reverse8(a[1]), Nec.reverse8(c[0]), Nec.reverse8(c[1]))
        }
        return IrCode.Nec(value).takeIf { it.hasValidCommand }
            ?: IrCode.Coded(IrProtocol.NEC32, a[0] or (a[1] shl 8), c[0] or (c[1] shl 8)).takeIf { !irPlus }
    }

    private fun flipperCoded(name: String?, a: List<Int>, c: List<Int>): IrCode? {
        val protocol = when (name) {
            "SIRC" -> IrProtocol.SIRC12
            "Samsung32", "RC5", "RC5X", "RC6", "SIRC15", "SIRC20", "Kaseikyo", "NEC42", "Pioneer" -> IrProtocol.valueOf(name.uppercase())
            else -> return null
        }
        fun number(b: List<Int>) = b.take(4).foldIndexed(0) { i, v, x -> v or (x shl (8 * i)) }
        return IrCode.Coded(protocol, number(a), number(c)).takeIf { it.isValid }
    }

    /** هل في النص زر واحد على الأقل يمكن إرساله؟ */
    fun canRead(text: String): Boolean = flipper(text).codes.isNotEmpty()

    /** ملف Flipper واحد من مكتبة التطبيق. */
    internal fun flipperCodes(text: String): List<Pair<String, IrCode>> = flipper(text).codes

    private fun bytes(a: Int, b: Int, c: Int, d: Int) =
        (a and 0xFF shl 24) or (b and 0xFF shl 16) or (c and 0xFF shl 8) or (d and 0xFF)

    private fun hexBytes(s: String?): List<Int>? =
        s?.split(' ')?.filter { it.isNotEmpty() }?.map { it.toIntOrNull(16)?.takeIf { v -> v in 0..255 } ?: return null }
            // بعض الملفات تكتب بايتًا واحدًا بدل أربعة.
            ?.takeIf { it.size in 1..4 }?.let { it + List(4 - it.size) { 0 } }

    /** null لو فيه أي قيمة ليست رقمًا أو العدد أكبر من الحد. */
    private fun ints(s: String): List<Int>? {
        val parts = s.split(' ', '\t', '\n').filter { it.isNotEmpty() }
        if (parts.size > MAX_TIMINGS) return null
        return parts.map { it.toIntOrNull() ?: return null }
    }

    // ---------- Pronto ----------

    private val PRONTO_LINE = Regex("(?m)(^|[\\s:=,])0000( +[0-9A-Fa-f]{4}){5,}")
    private val PRONTO_ROW = Regex("^(.*?)[\\s:=,]*\\b(0000(?: +[0-9A-Fa-f]{4}){5,})\\s*$")

    private fun pronto(text: String): Parsed {
        val codes = mutableListOf<Pair<String, IrCode>>()
        val skipped = mutableListOf<String>()
        for (line in text.lineSequence().map { it.trim() }) {
            if (line.isEmpty() || line.startsWith("#")) continue
            val m = PRONTO_ROW.find(line)
            if (m == null) {
                skipped += line.take(30)
                continue
            }
            val name = m.groupValues[1].trim(' ', '\t', ':', '=', ',', '"').ifEmpty { "code ${codes.size + 1}" }.take(60)
            val w = m.groupValues[2].split(Regex(" +")).map { it.toInt(16) }
            val once = w[2]
            val repeat = w[3]
            val pairs = if (once > 0) once else repeat
            if (w[1] == 0 || pairs == 0 || w.size != 4 + 2 * (once + repeat)) {
                skipped += name
                continue
            }
            val periodUs = w[1] * 0.241246
            val t = w.subList(4, 4 + 2 * pairs).map { (it * periodUs).toInt() }
            val hz = (1_000_000 / periodUs).toInt()
            if (validRaw(hz, t)) codes += name to rawToCode(hz, t) else skipped += name
        }
        return Parsed(codes, skipped)
    }

    // ---------- NEC hex ----------

    private val HEX_LINE = Regex("(?m)(^|[\\s:=,])(0[xX])?[0-9A-Fa-f]{8}\\s*$")
    private val HEX_ROW = Regex("^(.*?)[\\s:=,]*((?:0[xX])?[0-9A-Fa-f]{8})$")

    private fun necHex(text: String): Parsed {
        val codes = mutableListOf<Pair<String, IrCode>>()
        val skipped = mutableListOf<String>()
        for (line in text.lineSequence().map { it.trim() }) {
            if (line.isEmpty() || line.startsWith("#")) continue
            val m = HEX_ROW.find(line)
            val value = m?.let { parseHex32(it.groupValues[2]) }
            if (m == null || value == null) {
                skipped += line.take(30)
                continue
            }
            val code = IrCode.Nec(value)
            if (!code.hasValidCommand) throw ImportFailure(ImportError.BAD_INVERSE, value.hex32())
            codes += m.groupValues[1].trim(' ', '\t', ':', '=', ',', '"').ifEmpty { value.hex32() }.take(60) to code
        }
        return Parsed(codes, skipped)
    }

    // ---------- LIRC ----------

    private fun lirc(text: String, title: String): ImportResult {
        val sets = mutableListOf<RemoteSet>()
        val skipped = mutableListOf<String>()
        val blocks = text.split(Regex("(?m)^\\s*begin\\s+remote\\b.*$")).drop(1)
        for ((i, block) in blocks.withIndex()) {
            val end = Regex("(?m)^\\s*end\\s+remote\\b").find(block)
                ?: throw ImportFailure(ImportError.CORRUPT, "end remote")
            val body = block.substring(0, end.range.first).lines().map { it.substringBefore('#').trim() }.filter { it.isNotEmpty() }
            val name = body.firstNotNullOfOrNull { l -> l.split(WS, 2).takeIf { it[0] == "name" }?.getOrNull(1) }
                ?: if (blocks.size == 1) title else "$title ${i + 1}"
            val p = lircRemote(body)
            skipped += p.skipped
            if (p.codes.isNotEmpty()) sets += set(name.take(60), p.codes)
        }
        if (sets.isEmpty()) throw ImportFailure(ImportError.NO_USABLE_CODES, skipped.take(5).joinToString())
        return ImportResult.Success(ImportFormat.LIRC, sets, skipped)
    }

    private val WS = Regex("\\s+")

    private fun lircNumber(s: String): Long? =
        if (s.startsWith("0x", ignoreCase = true)) s.drop(2).toULongOrNull(16)?.toLong() else s.toLongOrNull()

    private fun lircRemote(body: List<String>): Parsed {
        val params = mutableMapOf<String, List<String>>()
        val coded = mutableListOf<Pair<String, List<Long>>>()
        val raw = mutableListOf<Pair<String, MutableList<Int>>>()
        val skipped = mutableListOf<String>()
        var section = ""
        for (line in body) {
            val f = line.split(WS)
            when {
                f[0] == "begin" -> section = f.getOrElse(1) { "" }
                f[0] == "end" -> section = ""
                section == "codes" -> {
                    val v = f.drop(1).map { lircNumber(it) }
                    if (v.isEmpty() || null in v) skipped += f[0].take(60) else coded += f[0].take(60) to v.filterNotNull()
                }
                section == "raw_codes" -> when {
                    f[0] == "name" -> raw += f.drop(1).joinToString(" ").take(60) to mutableListOf()
                    raw.isEmpty() -> throw ImportFailure(ImportError.CORRUPT, "raw_codes")
                    else -> raw.last().second += ints(line) ?: throw ImportFailure(ImportError.CORRUPT, raw.last().first)
                }
                else -> params[f[0]] = f.drop(1)
            }
        }
        val hz = params["frequency"]?.firstOrNull()?.toIntOrNull()?.takeIf { it > 0 } ?: Nec.CARRIER_HZ
        val codes = mutableListOf<Pair<String, IrCode>>()
        for ((name, t) in raw) {
            if (validRaw(hz, t)) codes += name to rawToCode(hz, t) else skipped += name
        }
        val flags = params["flags"].orEmpty().flatMap { it.split('|') }
        val encoder = if (coded.isEmpty()) null else spaceEncoder(params, flags)
        for ((name, v) in coded) {
            val t = encoder?.invoke(v)
            if (t != null && validRaw(hz, t)) codes += name to rawToCode(hz, t) else skipped += name
        }
        return Parsed(codes, skipped)
    }

    /** SPACE_ENC فقط؛ RC5 وRC6 وغيرها ترجع null وتظهر في قائمة غير المدعوم. */
    private fun spaceEncoder(params: Map<String, List<String>>, flags: List<String>): ((List<Long>) -> List<Int>?)? {
        fun pair(k: String) = params[k]?.mapNotNull { it.toIntOrNull() }?.takeIf { it.size == 2 }
        fun num(k: String) = params[k]?.firstOrNull()?.let { lircNumber(it) }
        val one = pair("one") ?: return null
        val zero = pair("zero") ?: return null
        val bits = num("bits")?.toInt()?.takeIf { it in 1..64 } ?: return null
        if ("SPACE_ENC" !in flags) return null
        val preBits = num("pre_data_bits")?.toInt() ?: 0
        val postBits = num("post_data_bits")?.toInt() ?: 0
        if (preBits !in 0..64 || postBits !in 0..64) return null
        val reverse = "REVERSE" in flags
        return { values ->
            val t = mutableListOf<Int>()
            fun emit(v: Long, n: Int) {
                for (i in 0 until n) {
                    val bit = if (reverse) v ushr i and 1 else v ushr (n - 1 - i) and 1
                    t += if (bit == 1L) one else zero
                }
            }
            pair("header")?.let { t += it }
            emit(num("pre_data") ?: 0, preBits)
            pair("pre")?.let { t += it }
            emit(values.first(), bits)
            pair("post")?.let { t += it }
            emit(num("post_data") ?: 0, postBits)
            num("ptrail")?.toInt()?.takeIf { it > 0 }?.let { t += it }
            if (values.size == 1) t else null
        }
    }
}
