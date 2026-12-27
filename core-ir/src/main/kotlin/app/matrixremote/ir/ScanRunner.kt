package app.matrixremote.ir

import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withTimeoutOrNull

/**
 * يشغل [ScanEngine] بوقت حقيقي. يعمل داخل coroutine واحد، فإلغاؤه يوقف الإرسال بعد الإطار الجاري
 * على الأكثر. لا يعلن أي نجاح من نفسه: Found لا يأتي إلا من إجابات المستخدم.
 */
class ScanRunner(
    private val engine: ScanEngine,
    initial: ScanState,
    private val send: suspend (IrCode, Int?) -> Long,
    private val persist: suspend (ScanState) -> Unit,
    private val pauseMs: Long = PAUSE_MS,
) {
    private val events = Channel<ScanEvent>(Channel.UNLIMITED)
    private val _state = MutableStateFlow(initial)
    val state: StateFlow<ScanState> = _state.asStateFlow()

    private val _msPerCode = MutableStateFlow(DEFAULT_MS_PER_CODE)

    /** متوسط متحرك للزمن الفعلي بين بداية كودين على هذا الجهاز. */
    val msPerCode: StateFlow<Double> = _msPerCode.asStateFlow()

    fun submit(event: ScanEvent) {
        events.trySend(event)
    }

    suspend fun run() {
        var lastStart: Long? = null
        while (true) {
            val s = _state.value
            val pending = events.tryReceive().getOrNull()
            if (pending != null) {
                lastStart = null
                apply(engine.reduce(s, pending))
                continue
            }
            val code = engine.nextCode(s)
            when {
                code != null -> {
                    val next = try {
                        val start = send(code, s.carrierHz)
                        lastStart?.let { _msPerCode.value = _msPerCode.value * 0.9 + (start - it) * 0.1 }
                        lastStart = start
                        engine.onSent(s)
                    } catch (e: IrException) {
                        engine.onError(s, e.kind, e.message.orEmpty())
                    }
                    if (next.phase::class != s.phase::class) apply(next) else _state.value = next
                }
                s.phase == ScanPhase.BatchPause -> {
                    lastStart = null
                    val e = withTimeoutOrNull(pauseMs) { events.receive() }
                    apply(if (e != null) engine.reduce(s, e) else engine.onPauseElapsed(s))
                }
                else -> {
                    lastStart = null
                    apply(engine.reduce(s, events.receive()))
                }
            }
        }
    }

    private suspend fun apply(next: ScanState) {
        _state.value = next
        persist(engine.suspend(next))
    }

    /** الوقت المتبقي حتى [end] بالسرعة المقاسة، شاملًا الوقفات بين الدفعات. */
    fun remainingMs(end: Int): Long = estimateMs((end - _state.value.position).coerceAtLeast(0), _state.value.batchSize)

    fun estimateMs(codes: Int, batchSize: Int): Long =
        (codes * _msPerCode.value + codes.toDouble() / batchSize * pauseMs).toLong()

    companion object {
        const val DEFAULT_MS_PER_CODE = 110.0
        const val PAUSE_MS = 400L
    }
}
