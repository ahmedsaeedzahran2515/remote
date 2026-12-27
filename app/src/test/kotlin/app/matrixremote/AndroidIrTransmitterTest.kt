package app.matrixremote

import android.content.Context
import android.content.pm.PackageManager
import android.hardware.ConsumerIrManager
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.matrixremote.ir.IrCode
import app.matrixremote.ir.IrSender
import app.matrixremote.ir.parseHex32
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements
import kotlin.test.assertEquals

/** آخر نقطة قبل الـ hardware: ما يصل فعلًا إلى ConsumerIrManager.transmit. */
@Implements(ConsumerIrManager::class)
class RecordingConsumerIr {
    /** الأصلي يطلب خدمة النظام، وهي غير موجودة في Robolectric. */
    @Suppress("FunctionName", "UnusedParameter")
    @Implementation fun __constructor__(context: Context) = Unit
    @Implementation fun hasIrEmitter() = true
    @Implementation fun getCarrierFrequencies(): Array<ConsumerIrManager.CarrierFrequencyRange>? = null
    @Implementation fun transmit(carrierFrequency: Int, pattern: IntArray) { calls += carrierFrequency to pattern.toList() }

    companion object { val calls = mutableListOf<Pair<Int, List<Int>>>() }
}

@RunWith(AndroidJUnit4::class)
@Config(shadows = [RecordingConsumerIr::class])
class AndroidIrTransmitterTest {
    @Test fun androidReceivesTheExactPatternAt38kHz() = runBlocking {
        RecordingConsumerIr.calls.clear()
        shadowOf(ApplicationProvider.getApplicationContext<MatrixApp>().packageManager)
            .setSystemFeature(PackageManager.FEATURE_CONSUMER_IR, true)
        val sender = IrSender(AndroidIrTransmitter(ApplicationProvider.getApplicationContext()), Dispatchers.IO, System::currentTimeMillis)
        val codes = listOf("0x020202FD", "0x807F08F7", "0x10EF708F")
        for (c in codes) sender.send(IrCode.Nec(parseHex32(c)!!))
        assertEquals(3, RecordingConsumerIr.calls.size)
        for ((hex, call) in codes.zip(RecordingConsumerIr.calls)) {
            val bits = hex.drop(2).flatMap { it.digitToInt(16).toString(2).padStart(4, '0').toList() }
            assertEquals(38_000, call.first)
            assertEquals(listOf(9000, 4500) + bits.flatMap { listOf(560, if (it == '1') 1690 else 560) } + 560, call.second)
            println("AUDIT ConsumerIrManager.transmit(${call.first}, ${call.second.joinToString(",")}) <- $hex")
        }
    }
}
