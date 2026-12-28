package app.matrixremote.ui

import androidx.annotation.DrawableRes
import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.matrixremote.R
import app.matrixremote.data.AppViewModel
import app.matrixremote.ir.AcFan
import app.matrixremote.ir.AcMode
import app.matrixremote.ir.AcSetup
import app.matrixremote.ir.AcState
import app.matrixremote.ir.AcSwing

@DrawableRes
fun AcMode.icon(): Int = when (this) {
    AcMode.AUTO -> R.drawable.ic_auto_mode
    AcMode.COOL -> R.drawable.ic_ac
    AcMode.DRY -> R.drawable.ic_dry
    AcMode.FAN -> R.drawable.ic_fan
    AcMode.HEAT -> R.drawable.ic_heat
}

@Composable
fun AcMode.title(): String = stringResource(
    when (this) {
        AcMode.AUTO -> R.string.ac_mode_auto
        AcMode.COOL -> R.string.ac_mode_cool
        AcMode.DRY -> R.string.ac_mode_dry
        AcMode.FAN -> R.string.ac_mode_fan
        AcMode.HEAT -> R.string.ac_mode_heat
    },
)

@Composable
private fun AcFan.title(): String = stringResource(
    when (this) {
        AcFan.AUTO -> R.string.ac_mode_auto
        AcFan.LOW -> R.string.ac_fan_low
        AcFan.MED -> R.string.ac_fan_med
        AcFan.HIGH -> R.string.ac_fan_high
    },
)

@Composable
private fun buzz(haptics: Boolean): () -> Unit {
    val haptic = LocalHapticFeedback.current
    return { if (haptics) haptic.performHapticFeedback(HapticFeedbackType.VirtualKey) }
}

/** ريموت التكييف الكامل. الأرقام والأسهم لا تنعكس مع العربية. */
@Composable
fun AcPanel(app: AppViewModel, id: String, ac: AcSetup, haptics: Boolean) {
    val s = ac.state
    val p = ac.protocol
    val buzz = buzz(haptics)
    val change = { f: (AcState) -> AcState ->
        buzz()
        app.setAc(id, f)
    }
    val c = MaterialTheme.colorScheme
    // التجفيف والمروحة لا حرارة لهما على أغلب التكييفات.
    val hasTemp = s.mode != AcMode.FAN && s.mode != AcMode.DRY
    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
        Block {
            Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween, Alignment.CenterVertically) {
                RoundKey(R.drawable.ic_minus, stringResource(R.string.ac_cooler), "ac_down", hasTemp && s.temp > p.temps.first) { change { it.copy(temp = it.temp - 1) } }
                val spoken = stringResource(R.string.ac_temp, s.temp.toString())
                val status = if (s.on) s.mode.title() else stringResource(R.string.ac_state_off)
                Column(
                    Modifier.weight(1f).testTag("ac_temp").clearAndSetSemantics {
                        contentDescription = if (hasTemp) "$spoken، $status" else status
                        liveRegion = LiveRegionMode.Polite
                    }.alpha(if (s.on) 1f else 0.45f),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    if (hasTemp) Text("${s.temp}°", fontWeight = FontWeight.SemiBold, maxLines = 1, autoSize = TextAutoSize.StepBased(minFontSize = 28.sp, maxFontSize = 76.sp))
                    else Icon(painterResource(s.mode.icon()), null, Modifier.padding(vertical = 10.dp).size(64.dp))
                    Text(status, style = MaterialTheme.typography.titleMedium, color = if (s.on) c.primary else c.onSurfaceVariant)
                }
                RoundKey(R.drawable.ic_add, stringResource(R.string.ac_warmer), "ac_up", hasTemp && s.temp < p.temps.last) { change { it.copy(temp = it.temp + 1) } }
            }
        }
    }
    Surface(
        {
            buzz()
            app.toggleAc(id)
        },
        Modifier.fillMaxWidth().testTag("ac_power"), shape = MaterialTheme.shapes.large,
        color = if (s.on) c.surfaceContainerHigh else c.primary, contentColor = if (s.on) c.error else c.onPrimary,
    ) {
        Row(Modifier.heightIn(min = 64.dp).padding(14.dp), Arrangement.spacedBy(12.dp, Alignment.CenterHorizontally), Alignment.CenterVertically) {
            Icon(painterResource(R.drawable.ic_power), null)
            Text(stringResource(if (s.on) R.string.ac_off else R.string.ac_on), style = MaterialTheme.typography.titleLarge)
        }
    }
    if (!s.on) Note(stringResource(R.string.ac_off_hint))
    Heading(stringResource(R.string.ac_mode))
    Row(Modifier.fillMaxWidth().selectableGroup(), Arrangement.spacedBy(8.dp)) {
        for (m in AcMode.entries) Pick(m.icon(), m.title(), s.mode == m, "ac_mode_$m") { change { it.copy(mode = m) } }
    }
    Heading(stringResource(R.string.ac_fan))
    Row(Modifier.fillMaxWidth().selectableGroup(), Arrangement.spacedBy(8.dp)) {
        for (f in AcFan.entries) Pick(null, f.title(), s.fan == f, "ac_fan_$f") { change { it.copy(fan = f) } }
    }
    if (p.swing != AcSwing.NONE) RowItem(
        stringResource(R.string.ac_swing), Modifier.testTag("ac_swing"), icon = R.drawable.ic_swing, active = p.swing == AcSwing.STATE && s.swing,
        trailing = { if (p.swing == AcSwing.STATE) androidx.compose.material3.Switch(s.swing, null) },
    ) {
        if (p.swing == AcSwing.STATE) change { it.copy(swing = !it.swing) } else {
            buzz()
            app.swingAc(id)
        }
    }
    if (p.powerToggles) Note(stringResource(R.string.ac_power_toggles))
    Note(stringResource(R.string.ac_one_way))
}

@Composable
private fun RoundKey(@DrawableRes icon: Int, title: String, tag: String, enabled: Boolean, onClick: () -> Unit) = Surface(
    onClick, Modifier.size(76.dp).alpha(if (enabled) 1f else 0.34f).testTag(tag), enabled = enabled, shape = CircleShape, color = MaterialTheme.colorScheme.surfaceContainerHigh,
) { Icon(painterResource(icon), title, Modifier.padding(22.dp)) }

@Composable
private fun RowScope.Pick(@DrawableRes icon: Int?, title: String, selected: Boolean, tag: String, onClick: () -> Unit) {
    val c = MaterialTheme.colorScheme
    val back by animateColorAsState(if (selected) c.primary else c.surfaceContainer, label = "pick")
    Surface(
        Modifier.weight(1f).clip(MaterialTheme.shapes.medium).selectable(selected, role = Role.RadioButton, onClick = onClick).testTag(tag),
        shape = MaterialTheme.shapes.medium, color = back, contentColor = if (selected) c.onPrimary else c.onSurface,
    ) {
        Column(Modifier.heightIn(min = 56.dp).padding(horizontal = 4.dp, vertical = 10.dp), Arrangement.spacedBy(6.dp, Alignment.CenterVertically), Alignment.CenterHorizontally) {
            if (icon != null) Icon(painterResource(icon), null)
            Text(title, style = MaterialTheme.typography.labelLarge, maxLines = 1, autoSize = TextAutoSize.StepBased(minFontSize = 8.sp, maxFontSize = 14.sp))
        }
    }
}

/** تجربة نوع تكييف: تشغيل تبريد ثم إطفاء. لا يُجرَّب وضع التدفئة أبدًا. */
@Composable
fun AcTry(haptics: Boolean, onSend: (AcState) -> Unit) {
    val states = listOf(AcState(on = true), AcState(on = false))
    KeyGrid(
        listOf(stringResource(R.string.ac_on_at, "24°"), stringResource(R.string.ac_off)), haptics, "ac_try", listOf(R.drawable.ic_ac, R.drawable.ic_power),
    ) { onSend(states[it]) }
}
