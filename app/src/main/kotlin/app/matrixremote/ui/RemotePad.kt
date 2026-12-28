package app.matrixremote.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.material3.Icon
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
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.PointerEventTimeoutCancellationException
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.painterResource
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
import androidx.compose.ui.unit.Dp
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
private val GAP = 10.dp

/** ما تحتاجه كل الأزرار. [hideMissing]: أجهزة لا يفيد فيها زر باهت، فلا يظهر أصلًا. */
private class Pad(
    val available: Set<Button>, val haptics: Boolean, val actions: PadActions, val names: Map<Button, String>, val hideMissing: Boolean,
) {
    fun has(vararg b: Button) = b.any { it in available }
    fun shows(vararg b: Button) = !hideMissing || has(*b)
}

/** لوحة الريموت. مثبتة LTR عمدًا: أماكن الأرقام والأسهم والصوت لا تنعكس مع العربية. */
@Composable
fun RemotePad(
    available: Set<Button>, haptics: Boolean, actions: PadActions, names: Map<Button, String> = emptyMap(), hideMissing: Boolean = false,
) {
    val pad = Pad(available, haptics, actions, names, hideMissing)
    val arrows = arrayOf(Button.UP, Button.DOWN, Button.LEFT, Button.RIGHT, Button.OK, Button.MENU, Button.INFO, Button.BACK, Button.EXIT)
    val colors = arrayOf(Button.RED, Button.GREEN, Button.YELLOW, Button.BLUE)
    val media = arrayOf(Button.REWIND, Button.PLAY, Button.PAUSE, Button.STOP, Button.FORWARD, Button.RECORD)
    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
        Column(verticalArrangement = Arrangement.spacedBy(18.dp)) {
            TopRow(pad)
            if (pad.shows(*arrows)) Navigation(pad)
            if (pad.shows(Button.VOL_UP, Button.VOL_DOWN, Button.CH_UP, Button.CH_DOWN, Button.EPG, Button.FAV)) Rockers(pad)
            if (pad.shows(*Button.digits.toTypedArray())) Digits(pad)
            if (pad.shows(*colors)) Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(GAP)) {
                val tints = listOf(Color(0xFFE5484D), Color(0xFF30A46C), Color(0xFFF5B83D), Color(0xFF3E7BFA))
                colors.forEachIndexed { i, b -> Key(pad, b, Modifier.weight(1f).height(38.dp), CircleShape, tint = tints[i], blank = true) }
            }
            if (pad.shows(*media)) Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(8.dp)) {
                for (b in media) Key(pad, b, Modifier.weight(1f).height(50.dp), RoundedCornerShape(16.dp), iconSize = 22.dp)
            }
        }
    }
}

@Composable
private fun TopRow(pad: Pad) = Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween, Alignment.CenterVertically) {
    val c = MaterialTheme.colorScheme
    val round = Modifier.size(62.dp)
    if (pad.shows(Button.POWER)) Key(pad, Button.POWER, round, CircleShape, tint = c.errorContainer, content = c.error, iconSize = 30.dp) else Spacer(round)
    // المصدر والرئيسية للتلفزيونات؛ لا يظهران لو لا كود لهما.
    if (pad.has(Button.SOURCE)) Key(pad, Button.SOURCE, round, CircleShape)
    if (pad.has(Button.HOME)) Key(pad, Button.HOME, round, CircleShape)
    if (pad.shows(Button.MUTE)) Key(pad, Button.MUTE, round, CircleShape) else Spacer(round)
}

/** قرص الأسهم وOK، والأزرار الأربعة في أركانه. */
@Composable
private fun Navigation(pad: Pad) = BoxWithConstraints(Modifier.fillMaxWidth(), Alignment.Center) {
    val disc = minOf(224.dp, maxWidth * 0.66f)
    val corner = Modifier.size(minOf(64.dp, maxWidth * 0.19f))
    Box(Modifier.fillMaxWidth().height(disc + 8.dp), Alignment.Center) {
        Box(Modifier.size(disc).clip(CircleShape).background(MaterialTheme.colorScheme.surfaceContainerHigh)) {
            val long = disc * 0.42f
            val short = disc * 0.29f
            val arrow = RoundedCornerShape(26.dp)
            Key(pad, Button.UP, Modifier.align(Alignment.TopCenter).size(long, short), arrow, tint = Color.Transparent, iconSize = 34.dp)
            Key(pad, Button.DOWN, Modifier.align(Alignment.BottomCenter).size(long, short), arrow, tint = Color.Transparent, iconSize = 34.dp)
            Key(pad, Button.LEFT, Modifier.align(Alignment.CenterStart).size(short, long), arrow, tint = Color.Transparent, iconSize = 34.dp)
            Key(pad, Button.RIGHT, Modifier.align(Alignment.CenterEnd).size(short, long), arrow, tint = Color.Transparent, iconSize = 34.dp)
            Key(
                pad, Button.OK, Modifier.align(Alignment.Center).size(disc * 0.38f), CircleShape,
                tint = MaterialTheme.colorScheme.primary, content = MaterialTheme.colorScheme.onPrimary, maxFont = 22,
            )
        }
        if (pad.shows(Button.MENU)) Key(pad, Button.MENU, corner.align(Alignment.TopStart), CircleShape, maxFont = 13)
        if (pad.shows(Button.INFO)) Key(pad, Button.INFO, corner.align(Alignment.TopEnd), CircleShape, maxFont = 13)
        if (pad.shows(Button.BACK)) Key(pad, Button.BACK, corner.align(Alignment.BottomStart), CircleShape, maxFont = 13)
        if (pad.shows(Button.EXIT)) Key(pad, Button.EXIT, corner.align(Alignment.BottomEnd), CircleShape, maxFont = 13)
    }
}

@Composable
private fun Rockers(pad: Pad) = Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(GAP), Alignment.CenterVertically) {
    val volume = pad.shows(Button.VOL_UP, Button.VOL_DOWN)
    val channel = pad.shows(Button.CH_UP, Button.CH_DOWN)
    if (volume) Rocker(pad, stringResource(R.string.volume), Button.VOL_UP, Button.VOL_DOWN)
    val middle = listOf(Button.EPG, Button.FAV).filter { pad.shows(it) }
    if (middle.isNotEmpty()) Column(Modifier.weight(1f), Arrangement.spacedBy(GAP)) {
        for (b in middle) Key(pad, b, Modifier.fillMaxWidth().height(if (middle.size == 1) 72.dp else 79.dp), RoundedCornerShape(24.dp))
    } else if (volume && channel) Spacer(Modifier.weight(0.5f))
    if (channel) Rocker(pad, stringResource(R.string.channel), Button.CH_UP, Button.CH_DOWN)
}

@Composable
private fun RowScope.Rocker(pad: Pad, name: String, up: Button, down: Button) = Column(
    Modifier.weight(1f).clip(RoundedCornerShape(30.dp)).background(MaterialTheme.colorScheme.surfaceContainerHigh),
    horizontalAlignment = Alignment.CenterHorizontally,
) {
    val key = Modifier.fillMaxWidth().height(70.dp)
    Key(pad, up, key, RoundedCornerShape(30.dp), tint = Color.Transparent, iconSize = 30.dp, maxFont = 19)
    Text(
        name, Modifier.height(28.dp).clearAndSetSemantics { }, color = MaterialTheme.colorScheme.onSurfaceVariant,
        style = MaterialTheme.typography.labelLarge, maxLines = 1,
        autoSize = TextAutoSize.StepBased(minFontSize = 9.sp, maxFontSize = 14.sp),
    )
    Key(pad, down, key, RoundedCornerShape(30.dp), tint = Color.Transparent, iconSize = 30.dp, maxFont = 19)
}

@Composable
private fun Digits(pad: Pad) = Column(verticalArrangement = Arrangement.spacedBy(GAP)) {
    val shape = RoundedCornerShape(22.dp)
    @Composable
    fun RowScope.Cell(b: Button, font: Int = 24) = Key(pad, b, Modifier.weight(1f).height(56.dp), shape, maxFont = font)
    for (row in 0..2) Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(GAP)) {
        for (n in 1..3) Cell(Button.digits[row * 3 + n])
    }
    Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(GAP)) {
        if (pad.shows(Button.TV_RADIO)) Cell(Button.TV_RADIO, 16) else Spacer(Modifier.weight(1f))
        Cell(Button.N0)
        if (pad.shows(Button.USB)) Cell(Button.USB, 16) else Spacer(Modifier.weight(1f))
    }
}

@Composable
private fun Key(
    pad: Pad, button: Button, modifier: Modifier, shape: Shape, tint: Color? = null, content: Color? = null,
    iconSize: Dp = 26.dp, maxFont: Int = 16, blank: Boolean = false,
) = PadKey(
    button.title(), pad.names[button] ?: button.face(), "btn_${button.key}", button in pad.available, pad.haptics,
    repeats = button.repeats, onTap = { pad.actions.tap(button) }, onHold = { pad.actions.holdStart(button) }, onHoldEnd = pad.actions.holdEnd,
    onMissing = { pad.actions.missing(button) }, onEdit = pad.actions.edit?.let { edit -> { edit(button) } },
    modifier = modifier, shape = shape, tint = tint, contentColor = content, maxFont = maxFont,
    // الاسم الذي كتبه المستخدم أهم من الأيقونة.
    icon = if (button in pad.names) null else button.icon(), iconSize = iconSize, blank = blank && button !in pad.names,
    spoken = pad.names[button]?.let { "${button.title()}: $it" },
)

/**
 * زر واحد. الضغطة العادية ترسل عند رفع الإصبع، حتى لا يرسل بدء التمرير كودًا بالغلط. أزرار التكرار
 * تبدأ الإرسال المستمر بعد [HOLD_AFTER_MS] وتقف عند رفع الإصبع.
 */
@Composable
fun PadKey(
    title: String, face: String, tag: String, enabled: Boolean, haptics: Boolean,
    repeats: Boolean, onTap: () -> Unit, onHold: () -> Unit, onHoldEnd: () -> Unit, onMissing: () -> Unit, onEdit: (() -> Unit)?,
    modifier: Modifier = Modifier, shape: Shape = RoundedCornerShape(20.dp), tint: Color? = null, contentColor: Color? = null,
    maxFont: Int = 16, icon: Int? = null, iconSize: Dp = 26.dp, blank: Boolean = false, spoken: String? = null,
    /** أيقونة وبجانبها الاسم. */
    withText: Boolean = false,
) {
    val haptic = LocalHapticFeedback.current
    val noCode = stringResource(R.string.no_code)
    val buzz by rememberUpdatedState({ if (haptics) haptic.performHapticFeedback(HapticFeedbackType.VirtualKey) })
    val click by rememberUpdatedState({
        buzz()
        when {
            onEdit != null -> onEdit()
            enabled -> onTap()
            else -> onMissing()
        }
    })
    val holds by rememberUpdatedState(enabled && repeats && onEdit == null)
    val holdStart by rememberUpdatedState(onHold)
    val holdEnd by rememberUpdatedState(onHoldEnd)
    var pressed by remember { mutableStateOf(false) }

    val colors = MaterialTheme.colorScheme
    val base = tint ?: colors.surfaceContainerHigh
    val content = contentColor ?: colors.onSurface
    Box(
        modifier
            .scale(if (pressed) 0.95f else 1f)
            .alpha(if (enabled) 1f else 0.34f)
            .clip(shape)
            .background(base)
            .background(if (pressed) content.copy(alpha = 0.16f) else Color.Transparent)
            .pointerInput(tag) {
                awaitEachGesture {
                    awaitFirstDown()
                    pressed = true
                    try {
                        val up = try {
                            if (holds) withTimeout(HOLD_AFTER_MS) { waitForUpOrCancellation() } else waitForUpOrCancellation()
                        } catch (_: PointerEventTimeoutCancellationException) {
                            buzz()
                            holdStart()
                            try {
                                do {
                                    val e = awaitPointerEvent()
                                    e.changes.forEach { it.consume() }
                                } while (e.changes.any { it.pressed })
                            } finally {
                                holdEnd()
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
                testTag = tag
                role = Role.Button
                contentDescription = spoken ?: title
                if (!enabled) stateDescription = noCode
                onClick { click(); true }
            },
        contentAlignment = Alignment.Center,
    ) {
        when {
            blank -> Unit
            icon != null && withText -> Row(Modifier.padding(horizontal = 10.dp), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
                Icon(painterResource(icon), null, Modifier.size(iconSize), tint = content)
                Face(face, content, maxFont)
            }
            icon != null -> Icon(painterResource(icon), null, Modifier.size(iconSize), tint = content)
            else -> Face(face, content, maxFont)
        }
    }
}

@Composable
private fun Face(face: String, content: Color, maxFont: Int) = Text(
    face, Modifier.padding(horizontal = 5.dp), color = content,
    style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center,
    // مع تكبير الخط تصغر الكلمة الطويلة لتناسب الزر بدل ما تتقسم.
    maxLines = 1, autoSize = TextAutoSize.StepBased(minFontSize = 4.sp, maxFontSize = maxFont.sp),
)

/** شبكة أزرار بأسمائها، لأجهزة أزرارها ليست أزرار الريموت المعتادة (تكييف أو مروحة). */
@Composable
fun KeyGrid(names: List<String>, haptics: Boolean, tag: String, icons: List<Int?> = emptyList(), onTap: (Int) -> Unit) =
    Column(verticalArrangement = Arrangement.spacedBy(GAP)) {
        names.indices.chunked(2).forEach { row ->
            Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(GAP)) {
                for (i in row) PadKey(
                    names[i], names[i], "${tag}_$i", enabled = true, haptics = haptics, repeats = false, onTap = { onTap(i) }, onHold = {}, onHoldEnd = {},
                    onMissing = {}, onEdit = null, modifier = Modifier.weight(1f).height(60.dp), icon = icons.getOrNull(i), withText = true,
                )
                if (row.size == 1) Spacer(Modifier.weight(1f))
            }
        }
    }
