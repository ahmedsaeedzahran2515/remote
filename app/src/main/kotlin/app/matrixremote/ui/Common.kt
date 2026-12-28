package app.matrixremote.ui

import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.matrixremote.R
import app.matrixremote.ir.DeviceKind
import app.matrixremote.ir.Button as IrButton
import app.matrixremote.ir.IrErrorKind

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun Page(
    title: String,
    onBack: (() -> Unit)? = null,
    actions: @Composable RowScope.() -> Unit = {},
    bottomBar: @Composable () -> Unit = {},
    titleContent: (@Composable () -> Unit)? = null,
    /** عمود ثابت بجانب المحتوى على التابلت والشاشة العريضة. */
    side: (@Composable ColumnScope.() -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    Scaffold(
        topBar = {
            TopAppBar(
                title = { titleContent?.invoke() ?: Text(title, Modifier.semantics { heading() }, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                navigationIcon = {
                    if (onBack != null) {
                        IconButton(onBack, Modifier.testTag("back")) { Icon(painterResource(R.drawable.ic_back), stringResource(R.string.back)) }
                    }
                },
                actions = actions,
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.background, scrolledContainerColor = MaterialTheme.colorScheme.background,
                ),
            )
        },
        bottomBar = bottomBar,
    ) { pad ->
        Row(Modifier.padding(pad).fillMaxSize()) {
            if (side != null) Column(
                Modifier.width(300.dp).fillMaxHeight().verticalScroll(rememberScrollState()).padding(start = 16.dp, end = 8.dp, top = 4.dp, bottom = 28.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp), content = side,
            )
            Column(Modifier.weight(1f).fillMaxHeight().verticalScroll(rememberScrollState()), horizontalAlignment = Alignment.CenterHorizontally) {
                Column(
                    Modifier.widthIn(max = 520.dp).fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 28.dp),
                    verticalArrangement = Arrangement.spacedBy(14.dp),
                    content = content,
                )
            }
        }
    }
}

/** شاشة تتسع لعمودين: تابلت أو موبايل بالعرض. */
@Composable
fun isWide(): Boolean = with(LocalDensity.current) { LocalWindowInfo.current.containerSize.width.toDp() } >= 720.dp

@Composable
fun Block(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) = Surface(
    modifier.fillMaxWidth(), shape = MaterialTheme.shapes.large, color = MaterialTheme.colorScheme.surfaceContainer,
) { Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(10.dp), content = content) }

@Composable
fun Heading(text: String) =
    Text(text, Modifier.semantics { heading() }, style = MaterialTheme.typography.titleMedium)

/** عنوان كبير لبداية شاشة أو خطوة. */
@Composable
fun Hero(text: String, body: String? = null) = Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
    Text(text, Modifier.semantics { heading() }, style = MaterialTheme.typography.headlineSmall)
    if (body != null) Text(body, style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

@Composable
fun Note(text: String) = Text(text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)

@Composable
fun ErrorText(text: String, modifier: Modifier = Modifier) = Surface(
    modifier.fillMaxWidth(), shape = MaterialTheme.shapes.medium,
    color = MaterialTheme.colorScheme.errorContainer, contentColor = MaterialTheme.colorScheme.onErrorContainer,
) { Text(text, Modifier.padding(14.dp), style = MaterialTheme.typography.bodyMedium) }

@Composable
fun Primary(text: String, modifier: Modifier = Modifier, enabled: Boolean = true, tall: Boolean = false, onClick: () -> Unit) =
    Button(onClick, modifier.fillMaxWidth().heightIn(min = if (tall) 84.dp else 56.dp), enabled = enabled, shape = MaterialTheme.shapes.medium) {
        Text(text, style = if (tall) MaterialTheme.typography.headlineSmall else MaterialTheme.typography.titleMedium, textAlign = TextAlign.Center)
    }

@Composable
fun Secondary(text: String, modifier: Modifier = Modifier, enabled: Boolean = true, tall: Boolean = false, onClick: () -> Unit) =
    FilledTonalButton(
        onClick, modifier.fillMaxWidth().heightIn(min = if (tall) 68.dp else 52.dp), enabled = enabled, shape = MaterialTheme.shapes.medium,
        colors = ButtonDefaults.filledTonalButtonColors(
            containerColor = MaterialTheme.colorScheme.surfaceContainerHigh, contentColor = MaterialTheme.colorScheme.onSurface,
        ),
    ) { Text(text, style = MaterialTheme.typography.titleMedium, textAlign = TextAlign.Center) }

/** أيقونة في مربع مدوّر، لأول كل سطر في القوائم. */
@Composable
fun IconTile(@DrawableRes icon: Int, active: Boolean = false, size: Dp = 46.dp) = Surface(
    Modifier.size(size), shape = MaterialTheme.shapes.small,
    color = if (active) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceContainerHigh,
    contentColor = if (active) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurface,
) { Box(contentAlignment = Alignment.Center) { Icon(painterResource(icon), null, Modifier.size(size * 0.52f)) } }

/** سطر قابل للضغط: أيقونة وعنوان ووصف، ومؤشر أو محتوى في آخره. */
@Composable
fun RowItem(
    title: String, modifier: Modifier = Modifier, body: String? = null, @DrawableRes icon: Int? = null, active: Boolean = false,
    trailing: (@Composable () -> Unit)? = null, onClick: () -> Unit,
) = Surface(
    onClick, modifier.fillMaxWidth(), shape = MaterialTheme.shapes.large, color = MaterialTheme.colorScheme.surfaceContainer,
    border = if (active) BorderStroke(1.5.dp, MaterialTheme.colorScheme.primary) else null,
) {
    Row(Modifier.heightIn(min = 68.dp).padding(horizontal = 14.dp, vertical = 12.dp), Arrangement.spacedBy(14.dp), Alignment.CenterVertically) {
        if (icon != null) IconTile(icon, active)
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.titleMedium)
            if (body != null) Text(body, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        if (trailing != null) trailing() else Icon(painterResource(R.drawable.ic_next), null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@DrawableRes
fun DeviceKind.icon(): Int = when (this) {
    DeviceKind.RECEIVER -> R.drawable.ic_receiver
    DeviceKind.TV -> R.drawable.ic_tv
    DeviceKind.AC -> R.drawable.ic_ac
    DeviceKind.PROJECTOR -> R.drawable.ic_projector
    DeviceKind.SOUND -> R.drawable.ic_sound
    DeviceKind.FAN -> R.drawable.ic_fan
    DeviceKind.STREAMING -> R.drawable.ic_streaming
    DeviceKind.LIGHT -> R.drawable.ic_light
    DeviceKind.OTHER -> R.drawable.ic_other
}

@Composable
fun DeviceKind.title(): String = stringResource(
    when (this) {
        DeviceKind.RECEIVER -> R.string.kind_receiver
        DeviceKind.TV -> R.string.kind_tv
        DeviceKind.AC -> R.string.kind_ac
        DeviceKind.PROJECTOR -> R.string.kind_projector
        DeviceKind.SOUND -> R.string.kind_sound
        DeviceKind.FAN -> R.string.kind_fan
        DeviceKind.STREAMING -> R.string.kind_streaming
        DeviceKind.LIGHT -> R.string.kind_light
        DeviceKind.OTHER -> R.string.kind_other
    },
)

@StringRes
fun IrErrorKind.text(): Int = when (this) {
    IrErrorKind.NO_EMITTER -> R.string.err_no_emitter
    IrErrorKind.UNSUPPORTED_CARRIER -> R.string.err_carrier
    IrErrorKind.BAD_SIGNAL -> R.string.err_signal
    IrErrorKind.DEVICE_FAILURE -> R.string.err_device
}

/** ما يقرؤه TalkBack، وما يظهر في قوائم الاختيار. */
@Composable
fun IrButton.title(): String = when (this) {
    IrButton.POWER -> stringResource(R.string.btn_power)
    IrButton.MUTE -> stringResource(R.string.btn_mute)
    IrButton.OK -> "OK"
    IrButton.UP -> stringResource(R.string.btn_up)
    IrButton.DOWN -> stringResource(R.string.btn_down)
    IrButton.LEFT -> stringResource(R.string.btn_left)
    IrButton.RIGHT -> stringResource(R.string.btn_right)
    IrButton.MENU -> stringResource(R.string.btn_menu)
    IrButton.EXIT -> stringResource(R.string.btn_exit)
    IrButton.BACK -> stringResource(R.string.btn_back)
    IrButton.CH_UP -> stringResource(R.string.btn_ch_up)
    IrButton.CH_DOWN -> stringResource(R.string.btn_ch_down)
    IrButton.VOL_UP -> stringResource(R.string.btn_vol_up)
    IrButton.VOL_DOWN -> stringResource(R.string.btn_vol_down)
    IrButton.INFO -> stringResource(R.string.btn_info)
    IrButton.EPG -> stringResource(R.string.btn_epg)
    IrButton.TV_RADIO -> stringResource(R.string.btn_tv_radio)
    IrButton.FAV -> stringResource(R.string.btn_fav)
    IrButton.RED -> stringResource(R.string.btn_red)
    IrButton.GREEN -> stringResource(R.string.btn_green)
    IrButton.YELLOW -> stringResource(R.string.btn_yellow)
    IrButton.BLUE -> stringResource(R.string.btn_blue)
    IrButton.PLAY -> stringResource(R.string.btn_play)
    IrButton.PAUSE -> stringResource(R.string.btn_pause)
    IrButton.STOP -> stringResource(R.string.btn_stop)
    IrButton.REWIND -> stringResource(R.string.btn_rewind)
    IrButton.FORWARD -> stringResource(R.string.btn_forward)
    IrButton.RECORD -> stringResource(R.string.btn_record)
    IrButton.SOURCE -> stringResource(R.string.btn_source)
    IrButton.HOME -> stringResource(R.string.btn_home)
    else -> key
}

/** المكتوب على الزر نفسه لو بلا أيقونة، أقصر من الاسم الكامل. */
@Composable
fun IrButton.face(): String = when (this) {
    IrButton.EPG -> "EPG"
    IrButton.TV_RADIO -> "TV/R"
    else -> title()
}

@DrawableRes
fun IrButton.icon(): Int? = when (this) {
    IrButton.POWER -> R.drawable.ic_power
    IrButton.MUTE -> R.drawable.ic_mute
    IrButton.UP -> R.drawable.ic_up
    IrButton.DOWN -> R.drawable.ic_down
    IrButton.LEFT -> R.drawable.ic_left
    IrButton.RIGHT -> R.drawable.ic_right
    IrButton.CH_UP -> R.drawable.ic_up
    IrButton.CH_DOWN -> R.drawable.ic_down
    IrButton.VOL_UP -> R.drawable.ic_add
    IrButton.VOL_DOWN -> R.drawable.ic_minus
    IrButton.PLAY -> R.drawable.ic_play
    IrButton.PAUSE -> R.drawable.ic_pause
    IrButton.STOP -> R.drawable.ic_stop
    IrButton.REWIND -> R.drawable.ic_rewind
    IrButton.FORWARD -> R.drawable.ic_forward
    IrButton.RECORD -> R.drawable.ic_record
    IrButton.SOURCE -> R.drawable.ic_source
    IrButton.HOME -> R.drawable.ic_home
    else -> null
}

/** أسماء الأزرار في ملفات الأكواد إنجليزية. الشائع منها يُترجم، والباقي يظهر كما هو في مصدره. */
@StringRes
private fun knownLabel(raw: String): Int? = when (raw.uppercase(java.util.Locale.ROOT).filter { it != ' ' && it != '_' }) {
    "MODE" -> R.string.lbl_mode
    "SWING", "OSCILLATE", "OSCILLATION", "ROTATION", "OSC" -> R.string.lbl_swing
    "TIMER" -> R.string.lbl_timer
    "SLEEP" -> R.string.lbl_sleep
    "TEMPUP", "TEMP+" -> R.string.lbl_temp_up
    "TEMPDN", "TEMPDOWN", "TEMP-" -> R.string.lbl_temp_down
    "FANSPEED", "FAN" -> R.string.lbl_fan_speed
    "SPEED" -> R.string.lbl_speed
    "SPEEDUP", "FAN+" -> R.string.lbl_speed_up
    "SPEEDDN", "SPEEDDOWN", "FAN-" -> R.string.lbl_speed_down
    "AUTO", "AUTOMODE" -> R.string.lbl_auto
    "COOL" -> R.string.lbl_cool
    "HEAT" -> R.string.lbl_heat
    "DRY", "DH" -> R.string.lbl_dry
    "COOLHI" -> R.string.lbl_cool_hi
    "COOLLO" -> R.string.lbl_cool_lo
    "HEATHI" -> R.string.lbl_heat_hi
    "HEATLO" -> R.string.lbl_heat_lo
    "ON", "POWERON" -> R.string.lbl_on
    "OFF", "POWEROFF" -> R.string.lbl_off
    "BRIGHTNESSUP", "BRIGHTNESS+" -> R.string.lbl_bright_up
    "BRIGHTNESSDN", "BRIGHTNESSDOWN", "BRIGHTNESS-" -> R.string.lbl_bright_down
    "WHITE" -> R.string.lbl_white
    "ORANGE" -> R.string.lbl_orange
    "PINK" -> R.string.lbl_pink
    "PURPLE" -> R.string.lbl_purple
    "SUBTITLE", "SUBTITLES" -> R.string.lbl_subtitles
    "AUDIO" -> R.string.lbl_audio
    "SETTINGS", "SETUP" -> R.string.lbl_settings2
    "NEXT" -> R.string.lbl_next_track
    "PREV", "PREVIOUS" -> R.string.lbl_prev_track
    "ECO", "ECONOMY" -> R.string.lbl_eco
    else -> null
}

@Composable
fun labelText(raw: String): String = knownLabel(raw)?.let { stringResource(it) } ?: raw.replace('_', ' ')

/** ثقة المصادر في الملف مكتوبة بالعربي، فنترجم المعروف منها فقط. */
@Composable
fun confidenceText(raw: String): String = when (raw) {
    "ضعيف" -> stringResource(R.string.confidence_low)
    "", "غير محدد" -> stringResource(R.string.confidence_unknown)
    else -> raw
}

@Composable
fun durationText(ms: Long): String {
    val s = (ms / 1000).coerceAtLeast(1)
    return when {
        s < 90 -> stringResource(R.string.time_seconds, s.toString())
        s < 5400 -> stringResource(R.string.time_minutes, ((s + 30) / 60).toString())
        else -> stringResource(R.string.time_hours, "%.1f".format(java.util.Locale.ROOT, s / 3600.0))
    }
}
