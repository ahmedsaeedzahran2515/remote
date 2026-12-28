package app.matrixremote.ir

import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException

/** قناة بالاسم: تُرسل أرقامها واحدًا واحدًا. */
@Serializable
data class SavedChannel(val name: String, val number: String, val ok: Boolean = false) {
    val isValid: Boolean get() = name.isNotBlank() && number.length in 1..MAX_DIGITS && number.all { it in '0'..'9' }
    val buttons: List<Button> get() = number.map { Button.digits[it - '0'] } + listOfNotNull(Button.OK.takeIf { ok })

    companion object {
        const val MAX_DIGITS = 5
        const val MAX_NAME = 20
    }
}

/** خطوة واحدة: زر على جهاز، أو تشغيل وإطفاء تكييف ([acOn])، أو انتظار الجهاز يفتح ([waitSec]). */
@Serializable
data class SceneStep(val profileId: String = "", val button: Button? = null, val acOn: Boolean? = null, val waitSec: Int? = null) {
    /** خطوة واحدة المعنى، وجهازها موجود. */
    fun isValid(profileIds: Set<String>): Boolean =
        if (waitSec != null) waitSec in 1..MAX_WAIT_SEC && button == null && acOn == null
        else profileId in profileIds && (button != null) != (acOn != null)

    companion object {
        const val MAX_WAIT_SEC = 30
    }
}

/** اختصار بضغطة واحدة: أكثر من أمر بالترتيب. */
@Serializable
data class Scene(val id: String, val name: String, val steps: List<SceneStep> = emptyList()) {
    /** null لو لم يبقَ فيه شيء ينفع. */
    fun cleaned(profileIds: Set<String>): Scene? =
        copy(name = name.trim().take(MAX_NAME), steps = steps.filter { it.isValid(profileIds) }.take(MAX_STEPS))
            .takeIf { s -> s.name.isNotEmpty() && s.steps.any { it.waitSec == null } }

    companion object {
        const val MAX_STEPS = 12
        const val MAX_NAME = 30
    }
}

/** كل الأجهزة والاختصارات في ملف واحد، للنقل لموبايل آخر. */
@Serializable
data class Backup(val format: String, val version: Int, val profiles: List<Profile>, val scenes: List<Scene> = emptyList()) {
    /** يضيف محتوى النسخة لما على الموبايل بأرقام جديدة. الجهاز المطابق تمامًا لا يتكرر. */
    fun mergeInto(current: List<Profile>, newId: () -> String): Pair<List<Profile>, List<Scene>> {
        val ids = mutableMapOf<String, String>()
        val all = current.toMutableList()
        for (p in profiles) {
            val same = all.firstOrNull { it.portable().copy(id = "") == p.portable().copy(id = "") }
            val target = same ?: p.copy(id = newId()).also { all += it }
            ids[p.id] = target.id
        }
        return all.drop(current.size) to scenes.map { s ->
            s.copy(id = newId(), steps = s.steps.map { it.copy(profileId = ids[it.profileId].orEmpty()) })
        }
    }

    companion object {
        fun export(profiles: List<Profile>, scenes: List<Scene>): String =
            irJson.encodeToString(Backup(FORMAT, VERSION, profiles.map { it.portable() }, scenes))

        const val FORMAT = "remote-control-backup"
        const val VERSION = 1
        const val MAX_ITEMS = 500

        internal fun parse(text: String): Backup {
            val b = irJson.decodeFromString<Backup>(text)
            if (b.format != FORMAT || b.version != VERSION) throw SerializationException("unsupported backup format ${b.format.take(40)} v${b.version}")
            return b
        }
    }
}
