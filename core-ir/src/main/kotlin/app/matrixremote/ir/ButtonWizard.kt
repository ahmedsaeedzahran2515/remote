package app.matrixremote.ir

import kotlinx.serialization.Serializable

@Serializable
data class WizardState(
    /** ترتيب بايتات الأوامر، ثابت بعد البدء حتى يعمل الإكمال والتراجع. */
    val commands: List<Int>,
    /** أول موضع لأوامر Power المعروفة. */
    val powerFrom: Int,
    val index: Int = 0,
    /** لكل أمر جُرّب: الزر الذي اختاره المستخدم. الأوامر المتخطاة غير موجودة هنا. */
    val assigned: Map<Int, Button> = emptyMap(),
    val powerApproved: Boolean = false,
    /** أمر نُقل إليه زر، والأمر الذي كان عليه الزر قبله. يستخدمه التراجع. */
    val movedFrom: Map<Int, Int> = emptyMap(),
) {
    val done: Boolean get() = index >= commands.size
    val needsPowerApproval: Boolean get() = !done && index >= powerFrom && !powerApproved
    val current: Int? get() = commands.getOrNull(index)
}

/** يجرب أوامر العنوان المكتشف واحدًا واحدًا. المستخدم وحده يقول ماذا فعل كل أمر. */
object ButtonWizard {

    fun start(db: CodeDatabase, address: Int, known: Collection<IrCode>): WizardState {
        val skip = known.filterIsInstance<IrCode.Nec>().filter { it.address == address }.map { it.command }.toSet()
        val entries = db.remotes.flatMap { it.entries }
        fun commands(filter: (CodeEntry) -> Boolean) = entries.filter(filter)
            .mapNotNull { e -> (e.code as? IrCode.Nec)?.takeIf { it.address == address }?.command }
        val order = (
            commands { it.label != null } + commands { it.label == null } + (0..255)
            ).distinct().filter { it !in skip }
        val (power, normal) = order.partition { it in db.powerCommands }
        return WizardState(normal + power, normal.size)
    }

    fun assign(s: WizardState, button: Button): WizardState {
        val cmd = s.current ?: return s
        // الزر الواحد له كود واحد: آخر اختيار يحل محل السابق.
        val before = s.assigned.entries.firstOrNull { it.value == button }?.key
        return s.copy(
            index = s.index + 1,
            assigned = s.assigned.filterValues { it != button } + (cmd to button),
            movedFrom = if (before != null) s.movedFrom + (cmd to before) else s.movedFrom,
        )
    }

    fun skip(s: WizardState): WizardState = if (s.done) s else s.copy(index = s.index + 1)

    fun undo(s: WizardState): WizardState {
        if (s.index == 0) return s
        val i = s.index - 1
        val cmd = s.commands[i]
        val button = s.assigned[cmd]
        val before = s.movedFrom[cmd]
        val restored = if (button != null && before != null) mapOf(before to button) else emptyMap()
        return s.copy(index = i, assigned = s.assigned - cmd + restored, movedFrom = s.movedFrom - cmd)
    }

    fun approvePower(s: WizardState): WizardState = s.copy(powerApproved = true)

    /** أزرار البروفايل بعد إضافة اختيارات المعالج فوق الأصلية. */
    fun apply(base: Map<Button, IrCode>, address: Int, s: WizardState): Map<Button, IrCode> =
        base + s.assigned.entries.associate { (cmd, b) -> b to IrCode.Nec(address, cmd) }
}
