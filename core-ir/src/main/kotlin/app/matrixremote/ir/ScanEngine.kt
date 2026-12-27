package app.matrixremote.ir

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

@Serializable
enum class ScanMode { FAST, STEP }

@Serializable
sealed interface ScanPhase {
    /** متوقف وجاهز للبدء أو الإكمال. */
    @Serializable @SerialName("ready") data object Ready : ScanPhase

    @Serializable @SerialName("sending") data object Sending : ScanPhase

    /** وقفة قصيرة بين الدفعات في الوضع السريع. */
    @Serializable @SerialName("pause") data object BatchPause : ScanPhase

    @Serializable @SerialName("ask") data object AskBatch : ScanPhase

    /** انتهى المستوى السابق والتالي يحتاج موافقة بعد التحذير. */
    @Serializable @SerialName("gate") data class LevelGate(val level: Int) : ScanPhase

    @Serializable @SerialName("powerGate") data object PowerGate : ScanPhase

    /** قبل كل اختبار تضييق: أغلق القائمة لو ظاهرة. */
    @Serializable @SerialName("narrowReady") data object NarrowReady : ScanPhase

    @Serializable @SerialName("narrowSending") data class NarrowSending(val sent: Int) : ScanPhase

    @Serializable @SerialName("narrowAsk") data object NarrowAsk : ScanPhase

    /** لم يتأكد أي كود. البحث يكمل من حيث كان. */
    @Serializable @SerialName("notConfirmed") data object NotConfirmed : ScanPhase

    @Serializable @SerialName("found") data class Found(val code: IrCode) : ScanPhase

    @Serializable @SerialName("exhausted") data object Exhausted : ScanPhase

    @Serializable @SerialName("failed")
    data class Failed(val kind: IrErrorKind, val detail: String, val resume: ScanPhase) : ScanPhase
}

@Serializable
data class Narrowing(
    val candidates: List<IrCode>,
    /** من الأوسع للأضيق: كل مجموعة قال المستخدم إن الجهاز استجاب لها. نرجع إليها لو إجابة لاحقة كانت غلط. */
    val trusted: List<List<IrCode>>,
    val windowStart: Int,
    val confirmations: Int = 0,
    val anyYes: Boolean = false,
    val recoveries: Int = 0,
    /** جُرّبت النافذة الموسعة، فلا توسيع بعدها. */
    val widened: Boolean = false,
    /** إعادة اختبار المجموعة كلها مرة واحدة قبل تقسيمها من جديد. */
    val wholeCheck: Boolean = false,
) {
    val confirming: Boolean get() = candidates.size == 1

    /** ما سيُرسل في الخطوة الحالية. */
    val test: List<IrCode>
        get() = if (wholeCheck || candidates.size == 1) candidates else candidates.take((candidates.size + 1) / 2)
}

/** حالة البحث كاملة. قابلة للحفظ بعد كل دفعة. */
@Serializable
data class ScanState(
    val fingerprint: String,
    val mode: ScanMode,
    val batchSize: Int = DEFAULT_BATCH,
    val carrierHz: Int? = null,
    val position: Int = 0,
    val batchStart: Int = 0,
    val previousBatchStart: Int = 0,
    val level: Int = 1,
    val approvedLevel: Int = ScanPlan.FIRST_RISKY_LEVEL - 1,
    val powerApproved: Boolean = false,
    val phase: ScanPhase = ScanPhase.Ready,
    val narrowing: Narrowing? = null,
) {
    companion object {
        const val DEFAULT_BATCH = 16
    }
}

sealed interface ScanEvent {
    data object Start : ScanEvent
    data object Responded : ScanEvent
    data object NoResponse : ScanEvent

    /** يوافق على البوابة أو يؤكد أن القائمة مغلقة أو يعيد المحاولة بعد خطأ. */
    data object Continue : ScanEvent
    data object CancelNarrowing : ScanEvent
    data class SetMode(val mode: ScanMode) : ScanEvent
}

/**
 * منطق البحث بلا وقت ولا إرسال: حالة + حدث = حالة. كل ما يخص التوقيت في [ScanRunner].
 */
class ScanEngine(val plan: ScanPlan) {

    fun initial(mode: ScanMode, carrierHz: Int? = null, level: Int = 1, batch: Int = ScanState.DEFAULT_BATCH): ScanState {
        val start = plan.levels[level - 1].start
        return ScanState(
            plan.fingerprint, mode, batch, carrierHz, start, start, start, level,
            approvedLevel = maxOf(level - 1, ScanPlan.FIRST_RISKY_LEVEL - 1),
        )
    }

    /**
     * يجهز حالة محفوظة للإكمال: الإرسال المقطوع يعاد من بداية دفعته، والتضييق من بداية خطوته.
     * لو القاعدة تغيرت نبدأ المستوى نفسه من أوله.
     */
    fun restore(saved: ScanState): ScanState {
        val s = suspend(saved)
        if (s.fingerprint == plan.fingerprint) return s
        val start = plan.levels[saved.level.coerceIn(1, plan.levels.size) - 1].start
        val phase = s.phase
        val keep = phase is ScanPhase.Found || phase == ScanPhase.NarrowReady
        return s.copy(
            fingerprint = plan.fingerprint, position = start, batchStart = start, previousBatchStart = start,
            phase = if (keep) phase else ScanPhase.Ready,
            narrowing = if (keep) s.narrowing?.copy(widened = true) else null,
        )
    }

    /** إيقاف مؤقت من أي نقطة. */
    fun suspend(s: ScanState): ScanState = when (val p = s.phase) {
        // دفعة لم يرد عليها المستخدم تعاد كاملة حتى لا يضيع منها شيء.
        ScanPhase.Sending, ScanPhase.BatchPause, ScanPhase.AskBatch ->
            s.copy(phase = ScanPhase.Ready, position = s.batchStart)
        is ScanPhase.NarrowSending, ScanPhase.NarrowAsk -> s.copy(phase = ScanPhase.NarrowReady)
        is ScanPhase.Failed -> suspend(s.copy(phase = p.resume))
        else -> s
    }

    /** الكود التالي المطلوب إرساله في الحالة الحالية، أو null لو لا إرسال. */
    fun nextCode(s: ScanState): IrCode? = when (val p = s.phase) {
        ScanPhase.Sending -> plan.codeAt(s.position)
        is ScanPhase.NarrowSending -> s.narrowing!!.test[p.sent]
        else -> null
    }

    fun onSent(s: ScanState): ScanState = when (val p = s.phase) {
        ScanPhase.Sending -> {
            val next = s.copy(position = s.position + 1)
            if (next.position < batchEnd(s)) next else endBatch(next)
        }
        is ScanPhase.NarrowSending ->
            if (p.sent + 1 < s.narrowing!!.test.size) s.copy(phase = ScanPhase.NarrowSending(p.sent + 1))
            else s.copy(phase = ScanPhase.NarrowAsk)
        else -> s
    }

    fun onError(s: ScanState, kind: IrErrorKind, detail: String): ScanState =
        s.copy(phase = ScanPhase.Failed(kind, detail, s.phase))

    fun onPauseElapsed(s: ScanState): ScanState = if (s.phase == ScanPhase.BatchPause) advance(s) else s

    fun batchEnd(s: ScanState): Int {
        val level = plan.levelAt(s.batchStart)
        val tail = level.powerTail?.takeIf { s.batchStart < it }
        return minOf(s.batchStart + s.batchSize, level.end, tail ?: Int.MAX_VALUE)
    }

    fun reduce(s: ScanState, e: ScanEvent): ScanState = when (e) {
        ScanEvent.Start -> if (s.phase == ScanPhase.Ready) advance(s) else s
        is ScanEvent.SetMode -> when {
            e.mode == ScanMode.STEP && s.phase == ScanPhase.BatchPause -> s.copy(mode = e.mode, phase = ScanPhase.AskBatch)
            e.mode == ScanMode.FAST && s.phase == ScanPhase.AskBatch -> s.copy(mode = e.mode, phase = ScanPhase.BatchPause)
            else -> s.copy(mode = e.mode)
        }
        ScanEvent.Continue -> onContinue(s)
        ScanEvent.Responded -> onResponded(s)
        ScanEvent.NoResponse -> onNoResponse(s)
        ScanEvent.CancelNarrowing -> if (s.narrowing != null && s.phase !is ScanPhase.Found) giveUp(s) else s
    }

    // ---------- المسح ----------

    private fun endBatch(s: ScanState): ScanState =
        s.copy(phase = if (s.mode == ScanMode.STEP) ScanPhase.AskBatch else ScanPhase.BatchPause)

    /** يحدد ما بعد الموضع الحالي: إرسال أو بوابة أو نهاية. */
    private fun advance(s: ScanState): ScanState {
        if (s.position >= plan.size) return s.copy(phase = ScanPhase.Exhausted)
        val level = plan.levelAt(s.position)
        return when {
            level.number > s.approvedLevel -> s.copy(phase = ScanPhase.LevelGate(level.number))
            level.powerTail != null && s.position >= level.powerTail && !s.powerApproved ->
                s.copy(phase = ScanPhase.PowerGate)
            else -> s.copy(
                phase = ScanPhase.Sending,
                level = level.number,
                previousBatchStart = if (s.position == s.batchStart) s.previousBatchStart else s.batchStart,
                batchStart = s.position,
            )
        }
    }

    private fun onContinue(s: ScanState): ScanState = when (val p = s.phase) {
        is ScanPhase.LevelGate -> advance(s.copy(approvedLevel = p.level))
        ScanPhase.PowerGate -> advance(s.copy(powerApproved = true))
        ScanPhase.NarrowReady -> s.copy(phase = ScanPhase.NarrowSending(0))
        ScanPhase.NotConfirmed -> advance(s)
        is ScanPhase.Failed -> s.copy(phase = p.resume)
        else -> s
    }

    private fun onResponded(s: ScanState): ScanState = when (s.phase) {
        ScanPhase.Sending, ScanPhase.BatchPause, ScanPhase.AskBatch, ScanPhase.Exhausted,
        ScanPhase.PowerGate, is ScanPhase.LevelGate,
        -> {
            // الدفعة الحالية والسابقة، لأن رد فعل المستخدم متأخر.
            val from = s.previousBatchStart
            if (from == s.position) s
            else s.copy(
                phase = ScanPhase.NarrowReady,
                narrowing = plan.codes(from, s.position).let { Narrowing(it, listOf(it), from) },
            )
        }
        is ScanPhase.NarrowSending, ScanPhase.NarrowAsk -> answerYes(s, s.narrowing!!)
        else -> s
    }

    private fun onNoResponse(s: ScanState): ScanState = when (s.phase) {
        ScanPhase.AskBatch -> advance(s)
        ScanPhase.NarrowAsk -> answerNo(s, s.narrowing!!)
        else -> s
    }

    // ---------- التضييق ----------

    private fun answerYes(s: ScanState, n: Narrowing): ScanState = when {
        n.confirming && n.confirmations + 1 >= CONFIRMATIONS -> s.copy(phase = ScanPhase.Found(n.candidates.single()))
        n.confirming -> narrow(s, n.copy(confirmations = n.confirmations + 1, anyYes = true, wholeCheck = false))
        n.wholeCheck -> narrow(s, n.copy(wholeCheck = false, anyYes = true))
        else -> narrow(s, n.copy(candidates = n.test, trusted = n.trusted + listOf(n.test), anyYes = true))
    }

    private fun answerNo(s: ScanState, n: Narrowing): ScanState = when {
        !n.confirming && !n.wholeCheck -> narrow(s, n.copy(candidates = n.candidates.drop(n.test.size)))
        // لم يستجب شيء منذ الضغطة: ضغطة بالغلط، أو متأخرة جدًا، أو إجابة فاتت. نختبر نافذة أوسع مرة واحدة.
        !n.anyYes -> widen(s, n)
        n.recoveries >= MAX_RECOVERIES -> giveUp(s)
        else -> {
            // فشل كود واحد: نرجع لآخر مجموعة استجابت. فشلت المجموعة نفسها: نرجع للتي قبلها.
            val failed = n.wholeCheck || n.trusted.last() == n.candidates
            val trusted = if (failed) n.trusted.dropLast(1) else n.trusted
            if (trusted.isEmpty()) widen(s, n)
            else narrow(
                s,
                n.copy(
                    candidates = trusted.last(), trusted = trusted, wholeCheck = true,
                    confirmations = 0, recoveries = n.recoveries + 1,
                ),
            )
        }
    }

    private fun widen(s: ScanState, n: Narrowing): ScanState {
        if (n.widened) return giveUp(s)
        val from = maxOf(0, n.windowStart - WIDEN_BATCHES * s.batchSize)
        val wide = if (n.windowStart <= s.position) plan.codes(from, s.position) else n.trusted.first()
        return narrow(s, Narrowing(wide, listOf(wide), from, widened = true, wholeCheck = true))
    }

    private fun narrow(s: ScanState, n: Narrowing) = s.copy(phase = ScanPhase.NarrowReady, narrowing = n)

    private fun giveUp(s: ScanState) = s.copy(
        phase = ScanPhase.NotConfirmed, narrowing = null, batchStart = s.position, previousBatchStart = s.position,
    )

    companion object {
        const val CONFIRMATIONS = 2
        const val MAX_RECOVERIES = 6
        const val WIDEN_BATCHES = 4
    }
}
