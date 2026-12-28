package app.matrixremote.ir

import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json

enum class TvType { SAMSUNG, LG, ANDROID }

/** [token] و[pin] سر الإقران مع هذا الموبايل، فلا يخرجان في ملف مشاركة أو نسخة احتياطية. */
@Serializable
data class TvLink(val type: TvType, val host: String, val token: String = "", val pin: String = "") {
    /** عنوان IPv4 صريح فقط، فملف مستورد لا يوجّه الاتصال لموقع. */
    val hasValidHost: Boolean get() = host.split('.').let { p -> p.size == 4 && p.all { it.length in 1..3 && it.all { c -> c in '0'..'9' } && it.toInt() <= 255 } }

    fun unpaired() = copy(token = "", pin = "")
}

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
    /** أسماء يكتبها المستخدم على الأزرار بدل الاسم الأصلي. */
    val names: Map<Button, String> = emptyMap(),
    /** البروفايلات الأقدم كلها ريسيفرات. */
    val kind: DeviceKind = DeviceKind.RECEIVER,
    /** تحكم التكييف الكامل، بجانب أي أزرار. */
    val ac: AcSetup? = null,
    /** تلفزيون سمارت على الواي فاي بدل الأشعة. */
    val tv: TvLink? = null,
    /** قنوات يحفظها المستخدم بالاسم. */
    val channels: List<SavedChannel> = emptyList(),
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

    /** يثبّت اختيارات المعالج داخل الأزرار قبل أي تعديل يدوي، حتى لا ترجع فوقه. */
    private fun settled(): Profile =
        copy(buttons = allButtons, wizard = wizard?.copy(assigned = emptyMap(), movedFrom = emptyMap()))

    /** يحط [code] على [button]. الكود القديم لا يضيع: لو لم يعد على أي زر يدخل الأزرار الإضافية باسم [oldName]. */
    fun assign(button: Button, code: IrCode, oldName: String): Profile {
        val p = settled()
        val old = p.buttons[button]
        if (old == code) return p
        return p.copy(buttons = p.buttons + (button to code), extras = p.extras.filter { it.code != code }).keep(old, oldName)
    }

    /** يبدّل مكان زرين، ومعهما الاسم المكتوب. يعمل أيضًا كنقل لو واحد منهما بلا كود. */
    fun swap(a: Button, b: Button): Profile {
        val p = settled()
        fun <T : Any> Map<Button, T>.swapped(): Map<Button, T> =
            (this - a - b) + listOfNotNull(this[b]?.let { a to it }, this[a]?.let { b to it })
        return p.copy(buttons = p.buttons.swapped(), names = p.names.swapped())
    }

    fun clear(button: Button, oldName: String): Profile {
        val p = settled()
        return p.copy(buttons = p.buttons - button).keep(p.buttons[button], oldName)
    }

    /** الاسم الفارغ يرجّع الاسم الأصلي. */
    fun rename(button: Button, name: String): Profile {
        val clean = name.trim().take(MAX_NAME)
        return copy(names = if (clean.isEmpty()) names - button else names + (button to clean))
    }

    private fun keep(old: IrCode?, name: String): Profile =
        if (old == null || old in buttons.values || extras.any { it.code == old }) this
        else copy(extras = listOf(ExtraCode(name, old)) + extras)

    /** نسخة تصلح لموبايل آخر: بلا موضع المعالج ولا أسرار الإقران. */
    fun portable(): Profile = copy(buttons = allButtons, wizard = null, tv = tv?.unpaired())

    companion object {
        const val MAX_NAME = 14

        fun from(set: RemoteSet, id: String, name: String, model: String?, address: Int?, kind: DeviceKind = DeviceKind.RECEIVER) = Profile(
            id = id, name = name, model = model, source = set.source, confidence = set.confidence,
            buttons = set.entries.filter { it.button != null }.associate { it.button!! to it.code },
            extras = set.entries.filter { it.button == null && it.label != null }.map { ExtraCode(it.label!!.replace('_', ' '), it.code) },
            address = address, kind = kind,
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
    prettyJson.encodeToString(ProfileFile(ProfileFile.FORMAT, ProfileFile.VERSION, portable()))

internal fun parseProfileFile(text: String): ProfileFile {
    val f = irJson.decodeFromString<ProfileFile>(text)
    if (f.format != ProfileFile.FORMAT || f.version != ProfileFile.VERSION) {
        throw SerializationException("unsupported profile format ${f.format.take(40)} v${f.version}")
    }
    return f
}
