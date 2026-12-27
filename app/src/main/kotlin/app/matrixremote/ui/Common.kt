package app.matrixremote.ui

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.IconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import app.matrixremote.R
import app.matrixremote.ir.Button as IrButton
import app.matrixremote.ir.IrErrorKind

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun Page(
    title: String,
    onBack: (() -> Unit)? = null,
    actions: @Composable androidx.compose.foundation.layout.RowScope.() -> Unit = {},
    bottomBar: @Composable () -> Unit = {},
    content: @Composable ColumnScope.() -> Unit,
) {
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(title, Modifier.semantics { heading() }) },
                navigationIcon = {
                    if (onBack != null) {
                        IconButton(onBack) { Icon(painterResource(R.drawable.ic_back), stringResource(R.string.back)) }
                    }
                },
                actions = actions,
            )
        },
        bottomBar = bottomBar,
    ) { pad ->
        Column(
            Modifier.padding(pad).fillMaxSize().verticalScroll(rememberScrollState()),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Column(
                Modifier.widthIn(max = 560.dp).fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
                content = content,
            )
        }
    }
}

@Composable
fun Block(content: @Composable ColumnScope.() -> Unit) = Card(
    Modifier.fillMaxWidth(),
    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
) { Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp), content = content) }

@Composable
fun Heading(text: String) =
    Text(text, Modifier.semantics { heading() }, style = MaterialTheme.typography.titleMedium)

@Composable
fun Note(text: String) = Text(text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)

@Composable
fun Primary(text: String, modifier: Modifier = Modifier, enabled: Boolean = true, tall: Boolean = false, onClick: () -> Unit) =
    Button(onClick, modifier.fillMaxWidth().heightIn(min = if (tall) 88.dp else 56.dp), enabled = enabled) {
        Text(text, style = if (tall) MaterialTheme.typography.headlineSmall else MaterialTheme.typography.titleMedium, textAlign = TextAlign.Center)
    }

@Composable
fun Secondary(text: String, modifier: Modifier = Modifier, enabled: Boolean = true, tall: Boolean = false, onClick: () -> Unit) =
    OutlinedButton(
        onClick, modifier.fillMaxWidth().heightIn(min = if (tall) 72.dp else 52.dp), enabled = enabled,
        colors = ButtonDefaults.outlinedButtonColors(),
    ) { Text(text, style = MaterialTheme.typography.titleMedium, textAlign = TextAlign.Center) }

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
    else -> key
}

/** المكتوب على الزر نفسه، أقصر من الاسم الكامل. */
@Composable
fun IrButton.face(): String = when (this) {
    IrButton.UP -> "▲"
    IrButton.DOWN -> "▼"
    IrButton.LEFT -> "◀"
    IrButton.RIGHT -> "▶"
    IrButton.CH_UP, IrButton.VOL_UP -> "+"
    IrButton.CH_DOWN, IrButton.VOL_DOWN -> "−"
    IrButton.RED, IrButton.GREEN, IrButton.YELLOW, IrButton.BLUE -> ""
    IrButton.EPG -> "EPG"
    IrButton.TV_RADIO -> "TV/R"
    else -> title()
}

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
