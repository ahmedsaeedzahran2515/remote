package app.matrixremote.ir

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

interface IrTransmitter {
    fun hasEmitter(): Boolean

    /** مدى الترددات المدعومة بالهرتز، أو null لو الجهاز لا يذكرها. */
    fun carrierRanges(): List<IntRange>?

    /** يرسل فورًا على الـ thread الحالي. قد يرمي أي استثناء من الجهاز. */
    fun transmit(signal: IrSignal)
}

enum class IrErrorKind { NO_EMITTER, UNSUPPORTED_CARRIER, BAD_SIGNAL, DEVICE_FAILURE }

class IrException(val kind: IrErrorKind, detail: String, cause: Throwable? = null) : Exception(detail, cause)

/** أندرويد يرفض أي إشارة مدتها ثانيتان أو أكثر. */
const val MAX_SIGNAL_US = 2_000_000L

data class SentRecord(val atMs: Long, val description: String, val carrierHz: Int, val error: String?)

/**
 * الطابور الوحيد للإرسال. يمنع تداخل إشارتين، ويحافظ على مسافة بين بدايات الإطارات حتى لو
 * رجعت transmit() قبل انتهاء الإرسال كما تفعل بعض الموبايلات.
 */
class IrSender(
    private val transmitter: IrTransmitter,
    private val dispatcher: CoroutineDispatcher,
    private val nowMs: () -> Long,
    private val onSent: (SentRecord) -> Unit = {},
) {
    private val lock = Mutex()
    private var readyAt = Long.MIN_VALUE
    private var toggle = false

    @Synchronized private fun nextToggle(): Boolean = toggle.also { toggle = !it }

    /** يرجع وقت بداية الإرسال. */
    suspend fun send(code: IrCode, carrierOverride: Int? = null): Long =
        sendSignal(code.toSignal(carrierOverride, nextToggle()), code.describe())

    /** إشارة جاهزة، مثل حالة التكييف. */
    suspend fun send(signal: IrSignal, description: String): Long = sendSignal(signal, description)

    /**
     * ضغط مطوّل: إطار كامل ثم تكرار كل 108ms من بداية الإطار السابق حتى إلغاء الـ coroutine.
     * [fullFrames] يعيد الإطار كاملًا بدل كود التكرار القصير. الإشارات الخام تعاد كاملة دائمًا.
     */
    suspend fun hold(code: IrCode, fullFrames: Boolean) {
        // الضغطة السريعة جدًا لازم تخرج إطارها الأول كاملًا.
        val signal = code.toSignal(toggle = nextToggle())
        var start = withContext(NonCancellable) { sendSignal(signal, code.describe()) }
        val full = fullFrames || code !is IrCode.Nec
        val next = if (full) signal else IrSignal(signal.carrierHz, Nec.repeatPattern())
        val period = maxOf(Nec.FRAME_PERIOD_MS, signal.durationUs / 1000 + MIN_GAP_MS)
        while (true) {
            delay((start + period - nowMs()).coerceAtLeast(1))
            start = sendSignal(next, if (full) code.describe() else "repeat")
        }
    }

    private suspend fun sendSignal(signal: IrSignal, description: String): Long = lock.withLock {
        withContext(dispatcher) {
            val wait = if (readyAt == Long.MIN_VALUE) 0 else readyAt - nowMs()
            if (wait > 0) delay(wait)
            currentCoroutineContext().ensureActive()
            val start = nowMs()
            val error = runCatching {
                check(signal)
                try {
                    transmitter.transmit(signal)
                } catch (e: IrException) {
                    throw e
                } catch (e: Exception) {
                    throw IrException(IrErrorKind.DEVICE_FAILURE, e.toString(), e)
                }
            }.exceptionOrNull()
            readyAt = start + signal.durationUs / 1000 + MIN_GAP_MS
            onSent(SentRecord(start, description, signal.carrierHz, error?.message))
            if (error != null) throw error
            start
        }
    }

    private fun check(signal: IrSignal) {
        if (!transmitter.hasEmitter()) throw IrException(IrErrorKind.NO_EMITTER, "no IR emitter")
        if (signal.pattern.isEmpty() || signal.pattern.any { it <= 0 } || signal.durationUs >= MAX_SIGNAL_US) {
            throw IrException(IrErrorKind.BAD_SIGNAL, "bad pattern: ${signal.pattern.size} entries")
        }
        val ranges = transmitter.carrierRanges()
        if (!ranges.isNullOrEmpty() && ranges.none { signal.carrierHz in it }) {
            throw IrException(IrErrorKind.UNSUPPORTED_CARRIER, "${signal.carrierHz}Hz not in $ranges")
        }
    }

    companion object {
        /** إطار NEC حوالي 67ms، فالمجموع حوالي 110ms للكود. */
        const val MIN_GAP_MS = 40L
    }
}
