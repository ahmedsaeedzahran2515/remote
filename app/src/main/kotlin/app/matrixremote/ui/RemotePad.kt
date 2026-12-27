package app.matrixremote.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.PointerEventTimeoutCancellationException
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.semantics.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.matrixremote.R
import app.matrixremote.ir.Button

class PadActions(
    val tap: (Button) -> Unit,
    val holdStart: (Button) -> Unit = {},
    val holdEnd: () -> Unit = {},
    val missing: (Button) -> Unit,
    /** في وضع التعديل: كل ضغطة تفتح تعديل الزر، ولا شيء يُرسل. */
    val edit: ((Button) -> Unit)? = null,
)

private const val HOLD_AFTER_MS = 300L

/** لوحة الريموت. مثبتة LTR عمدًا: أماكن الأرقام والأسهم والصوت لا تنعكس مع العربية. */
@Composable
fun RemotePad(available: Set<Button>, haptics: Boolean, actions: PadActions, names: Map<Button, String> = emptyMap()) {
    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            @Composable
            fun RowScope.Key(b: Button, weight: Float = 1f, tint: Color? = null, height: Int = 56) =
                PadKey(b, b in available, haptics, actions, Modifier.weight(weight).heightIn(min = height.dp), tint, names[b])

            Line {
                Key(Button.POWER, tint = MaterialTheme.colorScheme.error)
                Key(Button.TV_RADIO)
                Key(Button.MUTE)
            }
            Line {
                Key(Button.MENU)
                Key(Button.UP, height = 64)
                Key(Button.INFO)
            }
            Line {
                Key(Button.LEFT, height = 72)
                Key(Button.OK, height = 72, tint = MaterialTheme.colorScheme.primary)
                Key(Button.RIGHT, height = 72)
            }
            Line {
                Key(Button.BACK)
                Key(Button.DOWN, height = 64)
                Key(Button.EXIT)
            }
            Line {
                Rocker(stringResource(R.string.volume), Button.VOL_UP, Button.VOL_DOWN, available, haptics, actions, names)
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Line { Key(Button.EPG, height = 64) }
                    Line { Key(Button.FAV, height = 64) }
                }
                Rocker(stringResource(R.string.channel), Button.CH_UP, Button.CH_DOWN, available, haptics, actions, names)
            }
            for (row in 0..2) Line { for (n in 1..3) Key(Button.digits[row * 3 + n]) }
            Line {
                Spacer(Modifier.weight(1f))
                Key(Button.N0)
                Spacer(Modifier.weight(1f))
            }
            Line {
                Key(Button.RED, tint = Color(0xFFC62828), height = 48)
                Key(Button.GREEN, tint = Color(0xFF2E7D32), height = 48)
                Key(Button.YELLOW, tint = Color(0xFFF9A825), height = 48)
                Key(Button.BLUE, tint = Color(0xFF1565C0), height = 48)
            }
            Line {
                Key(Button.REWIND)
                Key(Button.PLAY)
                Key(Button.PAUSE)
                Key(Button.FORWARD)
            }
            Line {
                Key(Button.USB)
                Key(Button.STOP)
                Key(Button.RECORD)
            }
        }
    }
}

@Composable
private fun Line(content: @Composable RowScope.() -> Unit) = Row(
    Modifier.fillMaxWidth(), Arrangement.spacedBy(10.dp), Alignment.CenterVertically, content,
)

@Composable
private fun RowScope.Rocker(
    name: String, up: Button, down: Button, available: Set<Button>, haptics: Boolean, actions: PadActions, names: Map<Button, String>,
) =
    Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
        PadKey(up, up in available, haptics, actions, Modifier.fillMaxWidth().heightIn(min = 56.dp), label = names[up])
        Text(name, Modifier.padding(vertical = 2.dp).clearAndSetSemantics { }, style = MaterialTheme.typography.labelLarge)
        PadKey(down, down in available, haptics, actions, Modifier.fillMaxWidth().heightIn(min = 56.dp), label = names[down])
    }

/**
 * الضغطة العادية ترسل عند رفع الإصبع، حتى لا يرسل بدء التمرير كودًا بالغلط. أزرار التكرار تبدأ
 * الإرسال المستمر بعد [HOLD_AFTER_MS] وتقف عند رفع الإصبع.
 */
@Composable
fun PadKey(
    button: Button, enabled: Boolean, haptics: Boolean, actions: PadActions,
    modifier: Modifier = Modifier, tint: Color? = null, label: String? = null,
) {
    val haptic = LocalHapticFeedback.current
    val name = label?.let { "${button.title()}: $it" } ?: button.title()
    val noCode = stringResource(R.string.no_code)
    val act by rememberUpdatedState(actions)
    val on by rememberUpdatedState(enabled)
    val buzz by rememberUpdatedState({ if (haptics) haptic.performHapticFeedback(HapticFeedbackType.VirtualKey) })
    var pressed by remember { mutableStateOf(false) }

    fun click() {
        buzz()
        val edit = act.edit
        when {
            edit != null -> edit(button)
            on -> act.tap(button)
            else -> act.missing(button)
        }
    }

    val base = tint ?: MaterialTheme.colorScheme.surfaceContainerHigh
    val content = when {
        tint == null -> MaterialTheme.colorScheme.onSurface
        tint == MaterialTheme.colorScheme.primary -> MaterialTheme.colorScheme.onPrimary
        else -> MaterialTheme.colorScheme.surface
    }
    Box(
        modifier
            .alpha(if (enabled) 1f else 0.38f)
            .clip(RoundedCornerShape(18.dp))
            .background(if (pressed) MaterialTheme.colorScheme.secondary else base)
            .pointerInput(button) {
                awaitEachGesture {
                    awaitFirstDown()
                    pressed = true
                    try {
                        val up = try {
                            if (on && button.repeats && act.edit == null) withTimeout(HOLD_AFTER_MS) { waitForUpOrCancellation() }
                            else waitForUpOrCancellation()
                        } catch (_: PointerEventTimeoutCancellationException) {
                            buzz()
                            act.holdStart(button)
                            try {
                                do {
                                    val e = awaitPointerEvent()
                                    e.changes.forEach { it.consume() }
                                } while (e.changes.any { it.pressed })
                            } finally {
                                act.holdEnd()
                            }
                            null
                        }
                        if (up != null) {
                            up.consume()
                            click()
                        }
                    } finally {
                        pressed = false
                    }
                }
            }
            .clearAndSetSemantics {
                testTag = "btn_${button.key}"
                role = Role.Button
                contentDescription = name
                if (!enabled) stateDescription = noCode
                onClick { click(); true }
            },
        contentAlignment = Alignment.Center,
    ) {
        Text(
            label ?: button.face(), Modifier.padding(horizontal = 4.dp, vertical = 10.dp), color = content,
            style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center,
            // مع تكبير الخط تصغر الكلمة الطويلة لتناسب الزر بدل ما تتقسم.
            maxLines = 1, autoSize = TextAutoSize.StepBased(minFontSize = 9.sp, maxFontSize = 16.sp),
        )
    }
}
