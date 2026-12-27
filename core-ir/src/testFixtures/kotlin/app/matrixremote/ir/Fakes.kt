package app.matrixremote.ir

/** جهاز إرسال وهمي يسجل كل إشارة ويمررها لريسيفر وهمي. */
class FakeIrTransmitter(
    var emitter: Boolean = true,
    var ranges: List<IntRange>? = listOf(30_000..60_000),
    var onTransmit: (IrSignal) -> Unit = {},
) : IrTransmitter {
    val sent = java.util.Collections.synchronizedList(mutableListOf<IrSignal>())

    /** يرمي هذا الاستثناء عند الإرسال رقم [failAt] (يبدأ من 1) مرة واحدة. */
    @Volatile var failAt: Int = -1
    private var count = 0

    override fun hasEmitter() = emitter
    override fun carrierRanges() = ranges
    override fun transmit(signal: IrSignal) {
        count++
        if (count == failAt) throw IllegalStateException("simulated HAL failure")
        sent += signal
        onTransmit(signal)
    }

    fun sentCodes(): List<IrCode> = synchronized(sent) { sent.map { rawToCode(it.carrierHz, it.pattern.toList()) } }
}

/** ريسيفر وهمي: يفك النمط نفسه، ويستجيب لعنوان وأمر محددين وتردد محدد فقط. */
class VirtualReceiver(
    private val address: Int,
    private val command: Int,
    private val carrierHz: Int = 38_000,
    /** أوامر أخرى يظهر لها رد فعل، كما في جهاز حقيقي. */
    private val otherCommands: Set<Int> = emptySet(),
) {
    @Volatile var reactions = 0
        private set

    fun receive(signal: IrSignal) {
        if (signal.carrierHz != carrierHz) return
        val code = Nec.decode(signal.pattern)?.let { IrCode.Nec(it) } ?: return
        if (code.address == address && (code.command == command || code.command in otherCommands)) reactions++
    }
}
