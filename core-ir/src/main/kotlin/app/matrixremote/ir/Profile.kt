package app.matrixremote.ir

import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json

@Serializable
data class ExtraCode(val name: String, val code: IrCode)

/** ريموت محفوظ. [wizard] يحفظ تقدم معالج الأزرار ليُستكمل لاحقًا. */
@Serializable
data class Profile(
    val id: String,
    val name: String,
    val model: String? = null,
    val source: String,
    val confidence: String,
    val buttons: Map<Button, IrCode> = emptyMap(),
    val extras: List<ExtraCode> = emptyList(),
    /** العنوان الذي استجاب له الجهاز، لو NEC. */
    val address: Int? = null,
    val wizard: WizardState? = null,
) {
    /** عنوان المعالج: المكتشف، أو عنوان أغلب الأزرار في بروفايل مستورد. */
    val wizardAddress: Int?
        get() = address ?: buttons.values.filterIsInstance<IrCode.Nec>()
            .groupingBy { it.address }.eachCount().maxByOrNull { it.value }?.key

    /** الأزرار الفعلية: الأصلية وفوقها اختيارات المعالج. */
    val allButtons: Map<Button, IrCode>
        get() {
            val w = wizard ?: return buttons
            return ButtonWizard.apply(buttons, wizardAddress ?: return buttons, w)
        }

    companion object {
        fun from(set: RemoteSet, id: String, name: String, model: String?, address: Int?) = Profile(
            id = id, name = name, model = model, source = set.source, confidence = set.confidence,
            buttons = set.entries.filter { it.button != null }.associate { it.button!! to it.code },
            extras = set.entries.filter { it.button == null && it.label != null }.map { ExtraCode(it.label!!, it.code) },
            address = address,
        )
    }
}

@Serializable
data class ProfileFile(val format: String, val version: Int, val profile: Profile) {
    companion object {
        const val FORMAT = "matrix-remote-profile"
        const val VERSION = 1
    }
}

private val prettyJson = Json { prettyPrint = true }

/** نتيجة المعالج تدخل في الأزرار، أما موضع التقدم فلا يصدَّر. */
fun Profile.export(): String =
    prettyJson.encodeToString(ProfileFile(ProfileFile.FORMAT, ProfileFile.VERSION, copy(buttons = allButtons, wizard = null)))

internal fun parseProfileFile(text: String): ProfileFile {
    val f = irJson.decodeFromString<ProfileFile>(text)
    if (f.format != ProfileFile.FORMAT || f.version != ProfileFile.VERSION) {
        throw SerializationException("unsupported profile format ${f.format.take(40)} v${f.version}")
    }
    return f
}
