package app.matrixremote.ir

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement

internal val irJson = Json { ignoreUnknownKeys = true }

// ---------- بنية matrix_ir_codes.json كما هي ----------

@Serializable
data class MatrixCode(
    @SerialName("source_label") val sourceLabel: String,
    @SerialName("source_code") val sourceCode: JsonElement? = null,
    @SerialName("nec32_msb") val nec32Msb: String,
)

@Serializable
data class MatrixAddress(
    @SerialName("msb_first") val msbFirst: String,
    @SerialName("lsb_first_bytes") val lsbFirstBytes: List<String>,
    @SerialName("byte2_is_inverse") val byte2IsInverse: Boolean,
)

@Serializable
data class MatrixConfidence(
    @SerialName("for_source_device") val forSourceDevice: String,
    @SerialName("for_matrix") val forMatrix: String,
)

@Serializable
data class MatrixRemote(
    val id: String,
    val brand: String,
    val models: List<String>,
    val protocol: String,
    val frequency: Int,
    val address: MatrixAddress,
    val buttons: Map<String, MatrixCode?>,
    @SerialName("other_labelled_buttons") val otherLabelled: List<MatrixCode> = emptyList(),
    @SerialName("unlabelled_in_source") val unlabelled: List<MatrixCode> = emptyList(),
    val source: String,
    val confidence: MatrixConfidence,
    @SerialName("why_relevant") val whyRelevant: String? = null,
)

@Serializable
data class MatrixModel(
    val model: String,
    @SerialName("board_or_chip") val board: String? = null,
    @SerialName("replacement_remote") val replacement: String? = null,
    val sources: List<String> = emptyList(),
) {
    val isBluetooth: Boolean get() = replacement?.contains("بلوتوث") == true
}

@Serializable
data class ScanOrderEntry(
    val rank: Int,
    @SerialName("address_msb") val addressMsb: String,
    @SerialName("test_menu_code") val testMenuCode: String? = null,
    @SerialName("seen_in") val seenIn: String = "",
    val reason: String = "",
) {
    /** الحقل قد يحمل أكثر من كود: "0x00FF18E7 ثم 0x00FF08F7". */
    val codes: List<IrCode.Nec>
        get() = HEX32.findAll(testMenuCode.orEmpty()).map { IrCode.Nec(parseHex32(it.value)!!) }.toList()
    val address: Int get() = addressMsb.removePrefix("0x").toInt(16)
}

private val HEX32 = Regex("0x[0-9A-Fa-f]{8}\\b")

@Serializable
data class CodeConflict(@SerialName("nec32_msb") val nec32Msb: String, val labels: Map<String, String>)

/** بروتوكول G-MScreen. أرقام الأزرار للشبكة وليست أكواد IR. */
@Serializable
data class WifiSpec(
    @SerialName("discovery_udp") val discoveryUdp: Int,
    @SerialName("control_tcp") val controlTcp: Int,
    @SerialName("key_request") val keyRequest: Int,
    val keys: Map<String, Int>,
)

@Serializable
data class MatrixFile(
    @SerialName("schema_version") val schemaVersion: Int,
    val remotes: List<MatrixRemote>,
    @SerialName("matrix_models") val models: List<MatrixModel>,
    @SerialName("scan_order") val scanOrder: List<ScanOrderEntry>,
    val conflicts: List<CodeConflict> = emptyList(),
    val wifi: WifiSpec,
) {
    companion object {
        fun parse(text: String): MatrixFile = irJson.decodeFromString(text)
    }
}

// ---------- بنية satellite_db.json الناتجة من tools/build_db.py ----------

@Serializable
data class SatelliteCode(val label: String, @SerialName("nec32_msb") val nec32Msb: String)

@Serializable
data class SatelliteRemote(
    val id: String,
    val brand: String,
    val model: String,
    val source: String,
    val license: String,
    @SerialName("confidence_for_source_device") val confidenceForSourceDevice: String,
    @SerialName("confidence_for_matrix") val confidenceForMatrix: String,
    val codes: List<SatelliteCode>,
)

@Serializable
data class SatelliteSource(val name: String, val url: String, val commit: String, val license: String)

@Serializable
data class SatelliteFile(
    @SerialName("schema_version") val schemaVersion: Int,
    val sources: List<SatelliteSource>,
    @SerialName("menu_command_rank") val menuCommandRank: List<String>,
    val remotes: List<SatelliteRemote>,
) {
    companion object {
        fun parse(text: String): SatelliteFile = irJson.decodeFromString(text)
    }
}

// ---------- النموذج الموحد ----------

/** [label] null يعني أن المصدر لم يسمِّ الزر. [button] null يعني أن الاسم ليس من أزرار التطبيق. */
@Serializable
data class CodeEntry(val label: String?, val button: Button?, val code: IrCode)

/** مجموعة أكواد ريموت واحد بمصدرها ودرجة ثقتها. */
@Serializable
data class RemoteSet(
    val id: String,
    val name: String,
    val source: String,
    val license: String,
    val confidence: String,
    val entries: List<CodeEntry>,
) {
    fun codeFor(button: Button): IrCode? = entries.firstOrNull { it.button == button }?.code

    /** أول زر آمن متاح للاختبار. لا يرجع Power أبدًا. */
    fun testEntry(isPower: (IrCode) -> Boolean): CodeEntry? = testEntry(Button.scanTestOrder, isPower)

    fun testEntry(order: List<Button>, isPower: (IrCode) -> Boolean): CodeEntry? = order.firstNotNullOfOrNull { b ->
        entries.firstOrNull { it.button == b && !isPower(it.code) }
    }

    /** لجهاز بلا قائمة (مروحة أو تكييف): أي زر مسمى ليس Power. */
    fun deviceTestEntry(isPower: (IrCode) -> Boolean): CodeEntry? = testEntry(Button.deviceTestOrder, isPower)
        ?: entries.firstOrNull {
            // لا نشغّل تسخينًا بدون قصد من المستخدم.
            it.label != null && !isPower(it.code) && !Button.looksLikePower(it.label) && !it.label.contains("heat", ignoreCase = true)
        }
}

data class LabelledSource(val label: String, val source: String)

class CodeDatabase(
    val matrix: MatrixFile,
    val satellite: SatelliteFile,
    imported: List<RemoteSet> = emptyList(),
    /** ريموتات اتجربت على جهاز فعلي. تأتي أول البحث. */
    val verified: List<RemoteSet> = emptyList(),
    /** ليست null لنوع غير الريسيفر: ريموتات هذا النوع بدل ريموتات الستالايت. */
    private val device: List<RemoteSet>? = null,
) {
    /**
     * موديلات الملف، ومعها S4+ الذي لم يذكره الملف. اختيار الموديل للعرض والتقرير فقط ولا يغير البحث.
     */
    val models: List<MatrixModel> = matrix.models.flatMap { m ->
        if (m.model == "S4" && matrix.models.none { it.model == "S4+" }) listOf(m, MatrixModel("S4+")) else listOf(m)
    }

    /** المجرّب أولًا، ثم مجموعات الملف المرفق، ثم المستورد من المستخدم، ثم باقي القاعدة. */
    val remotes: List<RemoteSet> = if (device != null) device + imported else verified + matrix.remotes.map(::toSet) + imported + satellite.remotes.map(::toSet)

    private val labels: Map<IrCode, List<LabelledSource>> = buildMap<IrCode, MutableList<LabelledSource>> {
        for (r in remotes) for (e in r.entries) {
            if (e.label != null) getOrPut(e.code) { mutableListOf() } += LabelledSource(e.label, r.name)
        }
        if (device == null) for (c in matrix.conflicts) for ((source, label) in c.labels) {
            if (label.equals("Unknown", ignoreCase = true)) continue
            val list = getOrPut(IrCode.Nec(parseHex32(c.nec32Msb)!!)) { mutableListOf() }
            if (list.none { it.source.startsWith(source) || source.startsWith(it.source) }) {
                list += LabelledSource(label, source)
            }
        }
    }

    /** كل كود سماه أي مصدر Power. */
    val powerCodes: Set<IrCode> = labels.filterValues { l -> l.any { Button.looksLikePower(it.label) } }.keys

    /** بايتات الأوامر التي سماها أي مصدر Power، بغض النظر عن العنوان. */
    val powerCommands: Set<Int> = powerCodes.filterIsInstance<IrCode.Nec>().map { it.command }.toSet()

    val knownAddresses: List<Int> = (
        verified.mapNotNull { r -> (r.entries.firstOrNull()?.code as? IrCode.Nec)?.address } +
            (if (device == null) matrix.scanOrder.map { it.address } else emptyList()) +
            remotes.flatMap { r -> r.entries.mapNotNull { (it.code as? IrCode.Nec)?.address } }
        ).distinct()

    /** أشهر أوامر MENU: من الملف المرفق أولًا لأنه الأقرب لماتريكس، ثم ترتيب باقي القاعدة. */
    val menuCommands: List<Int> = run {
        val own = if (device != null) device.mapNotNull { (it.codeFor(Button.MENU) as? IrCode.Nec)?.command } else matrix.scanOrder.filter { it.testMenuCode != null }.flatMap { it.codes }.map { it.command } +
            matrix.remotes.mapNotNull { (toSet(it).codeFor(Button.MENU) as? IrCode.Nec)?.command }
        val byCount = own.groupingBy { it }.eachCount().entries.sortedByDescending { it.value }.map { it.key }
        (byCount + satellite.menuCommandRank.map { it.removePrefix("0x").toInt(16) })
            .distinct().take(MENU_COMMAND_COUNT)
    }

    fun labelsFor(code: IrCode): List<LabelledSource> = labels[code].orEmpty()
    fun isPower(code: IrCode): Boolean = code in powerCodes

    /** المجموعات التي لها نفس الكود المكتشف، ثم التي تشاركه العنوان فقط. */
    fun matches(found: IrCode): Pair<List<RemoteSet>, List<RemoteSet>> {
        val exact = remotes.filter { r -> r.entries.any { it.code == found && it.label != null } }
        val address = (found as? IrCode.Nec)?.address
        val sameAddress = remotes.filter { r ->
            r !in exact && address != null && r.entries.any { (it.code as? IrCode.Nec)?.address == address }
        }
        return exact to sameAddress
    }

    companion object {
        const val MENU_COMMAND_COUNT = 20

        private fun nec(hex: String): IrCode.Nec =
            IrCode.Nec(requireNotNull(parseHex32(hex)) { "bad code $hex" }).also {
                require(it.hasValidCommand) { "command not followed by its inverse: $hex" }
            }

        private fun unknown(label: String) = label.isBlank() || label.equals("Unknown", ignoreCase = true)

        fun toSet(r: MatrixRemote): RemoteSet {
            val main = r.buttons.mapNotNull { (key, c) ->
                c?.let { CodeEntry(it.sourceLabel, Button.fromKey(key), nec(it.nec32Msb)) }
            }
            // الاسم المكتوب في other_labelled لا يطابق زرًا أساسيًا، فنعرضه كما هو بدون زر.
            val other = r.otherLabelled.map { CodeEntry(it.sourceLabel, null, nec(it.nec32Msb)) }
            val unlabelled = r.unlabelled.map { CodeEntry(null, null, nec(it.nec32Msb)) }
            return RemoteSet(
                r.id, "${r.brand} ${r.models.joinToString()}", r.source, "مرفق من صاحب التطبيق",
                r.confidence.forMatrix, main + other + unlabelled,
            )
        }

        fun toSet(r: SatelliteRemote) = RemoteSet(
            r.id, r.model.takeIf { it.contains(r.brand, ignoreCase = true) } ?: "${r.brand} ${r.model}",
            r.source, r.license, r.confidenceForMatrix,
            entriesOf(r.codes.map { it.label to nec(it.nec32Msb) }),
        )

        /** يربط كل زر بأول كود يحمل اسمه؛ التكرار يبقى باسمه دون زر. */
        fun entriesOf(codes: List<Pair<String, IrCode>>): List<CodeEntry> {
            val used = mutableSetOf<Button>()
            return codes.map { (label, code) ->
                if (unknown(label)) {
                    CodeEntry(null, null, code)
                } else {
                    CodeEntry(label, Button.fromLabel(label)?.takeIf { used.add(it) }, code)
                }
            }
        }
    }
}
