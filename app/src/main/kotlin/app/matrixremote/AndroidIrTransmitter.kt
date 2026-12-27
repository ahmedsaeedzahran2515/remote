package app.matrixremote

import android.content.Context
import android.hardware.ConsumerIrManager
import app.matrixremote.ir.IrErrorKind
import app.matrixremote.ir.IrException
import app.matrixremote.ir.IrSignal
import app.matrixremote.ir.IrTransmitter

class AndroidIrTransmitter(context: Context) : IrTransmitter {
    private val manager = context.getSystemService(Context.CONSUMER_IR_SERVICE) as? ConsumerIrManager

    override fun hasEmitter(): Boolean = runCatching { manager?.hasIrEmitter() == true }.getOrDefault(false)

    // بعض الأجهزة ترمي استثناء هنا أو ترجع قائمة فارغة، فنعتبر الترددات غير معروفة.
    private val ranges: List<IntRange>? by lazy {
        runCatching { manager?.carrierFrequencies?.map { it.minFrequency..it.maxFrequency } }
            .getOrNull()?.takeIf { it.isNotEmpty() }
    }

    override fun carrierRanges(): List<IntRange>? = ranges

    override fun transmit(signal: IrSignal) {
        val m = manager ?: throw IrException(IrErrorKind.NO_EMITTER, "no ConsumerIrManager")
        m.transmit(signal.carrierHz, signal.pattern)
    }
}
