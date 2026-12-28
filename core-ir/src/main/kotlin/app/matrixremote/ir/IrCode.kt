package app.matrixremote.ir

import kotlinx.serialization.KSerializer
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.descriptors.PrimitiveKind
import kotlinx.serialization.descriptors.PrimitiveSerialDescriptor
import kotlinx.serialization.encoding.Decoder
import kotlinx.serialization.encoding.Encoder

/** إشارة جاهزة للإرسال: نبضات وفراغات متبادلة بالميكروثانية تبدأ بنبضة. */
class IrSignal(val carrierHz: Int, val pattern: IntArray) {
    val durationUs: Long get() = pattern.sumOf { it.toLong() }
}

/** كود محفوظ. المساواة على القيمة نفسها، وعليها يعتمد حذف المكرر. */
@Serializable
sealed interface IrCode {
    /** كود NEC بطول 32 بت، البت الأعلى يرسل أولًا كما هو في المصدر. */
    @Serializable
    @SerialName("nec")
    data class Nec(@Serializable(with = Hex32Serializer::class) val value: Int) : IrCode {
        constructor(address: Int, command: Int) :
            this((address and 0xFFFF shl 16) or (command and 0xFF shl 8) or (command.inv() and 0xFF))

        /** أول بايتين كما يرسلان (MSB). */
        val address: Int get() = value ushr 16
        val command: Int get() = value ushr 8 and 0xFF
        val hasValidCommand: Boolean get() = command xor (value and 0xFF) == 0xFF
    }

    /** كود ببروتوكول معروف غير NEC القياسي. */
    @Serializable
    @SerialName("proto")
    data class Coded(val protocol: IrProtocol, val address: Int, val command: Int) : IrCode {
        val isValid: Boolean get() = protocol.accepts(address, command)
    }

    /** توقيتات خام بأي تردد. */
    @Serializable
    @SerialName("raw")
    data class Raw(val carrierHz: Int, val timings: List<Int>) : IrCode
}

fun Int.hex32(): String = "0x%08X".format(this)
fun Int.hex16(): String = "0x%04X".format(this and 0xFFFF)
fun Int.hex8(): String = "0x%02X".format(this and 0xFF)

fun IrCode.describe(): String = when (this) {
    is IrCode.Nec -> value.hex32()
    is IrCode.Coded -> "$protocol %X:%X".format(address, command)
    is IrCode.Raw -> "raw ${timings.size} @ ${carrierHz}Hz #%08X".format(timings.hashCode())
}

/** يقرأ 0xAABBCCDD أو AABBCCDD. يرجع null لو النص ليس 32 بت بالضبط. */
fun parseHex32(text: String): Int? {
    val s = text.trim().removePrefix("0x").removePrefix("0X")
    if (s.length != 8 || !s.all { it in '0'..'9' || it in 'a'..'f' || it in 'A'..'F' }) return null
    return s.toLong(16).toInt()
}

object Hex32Serializer : KSerializer<Int> {
    override val descriptor = PrimitiveSerialDescriptor("Hex32", PrimitiveKind.STRING)
    override fun serialize(encoder: Encoder, value: Int) = encoder.encodeString(value.hex32())
    override fun deserialize(decoder: Decoder): Int {
        val s = decoder.decodeString()
        return parseHex32(s) ?: throw SerializationException("bad 32-bit hex: ${s.take(20)}")
    }
}
