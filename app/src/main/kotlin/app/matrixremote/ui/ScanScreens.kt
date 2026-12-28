package app.matrixremote.ui

import androidx.activity.compose.LocalActivity
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.matrixremote.R
import app.matrixremote.data.AppViewModel
import app.matrixremote.data.ScanUi
import app.matrixremote.data.ScanViewModel
import app.matrixremote.ir.Button
import app.matrixremote.ir.DeviceKind
import app.matrixremote.ir.IrCode
import app.matrixremote.ir.Nec
import app.matrixremote.ir.RemoteSet
import app.matrixremote.ir.ScanEvent
import app.matrixremote.ir.ScanMode
import app.matrixremote.ir.ScanPhase
import app.matrixremote.ir.ScanRunner
import app.matrixremote.ir.describe

@Composable
private fun levelName(n: Int, kind: DeviceKind) = stringResource(
    when (n) {
        1 -> R.string.level_1
        2 -> if (kind == DeviceKind.RECEIVER) R.string.level_2 else R.string.level_2_plain
        3 -> R.string.level_3
        4 -> R.string.level_4
        5 -> R.string.level_5
        else -> R.string.level_6
    },
)

private fun estimate(ui: ScanUi, codes: Int): Long =
    (codes * ui.msPerCode + codes.toDouble() / ui.state.batchSize * ScanRunner.PAUSE_MS).toLong()

@Composable
fun ScanScreen(vm: ScanViewModel, kind: DeviceKind, onBack: () -> Unit, onHelp: () -> Unit, onFound: (IrCode) -> Unit) {
    val ui by vm.ui.collectAsStateWithLifecycle()
    LaunchedEffect(kind) { vm.open(kind) }
    val activity = LocalActivity.current
    val view = LocalView.current

    // الخروج من الشاشة أو التطبيق يوقف الإرسال. تدوير الشاشة لا يوقفه.
    LifecycleEventEffect(Lifecycle.Event.ON_STOP) { if (activity?.isChangingConfigurations != true) vm.stop() }
    DisposableEffect(Unit) { onDispose { if (activity?.isChangingConfigurations != true) vm.stop() } }
    DisposableEffect(ui?.running) {
        view.keepScreenOn = ui?.running == true
        onDispose { view.keepScreenOn = false }
    }

    Page(stringResource(R.string.scan_title), onBack) {
        val s = ui?.takeIf { it.codes.kind == kind }
        if (s == null) {
            LinearProgressIndicator(Modifier.fillMaxWidth())
            Note(stringResource(R.string.loading_codes))
            return@Page
        }
        if (!vm.hasEmitter) {
            ErrorText(stringResource(R.string.err_no_emitter))
        }
        val found = (s.state.phase as? ScanPhase.Found)?.code
        when {
            found != null -> FoundBlock(found, onFound = { onFound(found) }, onReject = { vm.finish() })
            s.running -> Running(s, vm, onHelp)
            else -> Setup(s, vm, onHelp)
        }
    }
}

@Composable
private fun FoundBlock(code: IrCode, onFound: () -> Unit, onReject: () -> Unit) = Block {
    Heading(stringResource(R.string.found_title))
    Text(code.describe(), style = MaterialTheme.typography.titleLarge)
    Note(stringResource(R.string.found_body))
    Primary(stringResource(R.string.found_continue), Modifier.testTag("found_continue"), onClick = onFound)
    Secondary(stringResource(R.string.found_restart), onClick = onReject)
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Setup(ui: ScanUi, vm: ScanViewModel, onHelp: () -> Unit) {
    val s = ui.state
    var mode by rememberSaveable { mutableStateOf(s.mode) }
    var level by rememberSaveable { mutableIntStateOf(1) }
    var carrier by rememberSaveable { mutableIntStateOf(Nec.CARRIER_HZ) }
    var advanced by rememberSaveable { mutableStateOf(false) }
    val started = s.position > 0 || s.narrowing != null

    if (started) Block {
        Heading(stringResource(R.string.scan_resume_title))
        Note(stringResource(R.string.scan_position, s.position.toString(), ui.codes.plan.size.toString()))
        Primary(stringResource(R.string.scan_resume), Modifier.testTag("scan_resume"), vm.hasEmitter) { vm.resume() }
    }
    Block {
        Heading(stringResource(R.string.scan_how_title))
        Note(stringResource(if (ui.codes.kind.hasMenu) R.string.scan_how_body else R.string.scan_how_body_plain))
    }
    val start = stringResource(if (started) R.string.scan_start_over else R.string.scan_start)
    Primary(start, Modifier.testTag("scan_start"), vm.hasEmitter) {
        vm.startFresh(level, mode, carrier.takeIf { it != Nec.CARRIER_HZ })
    }
    RowItem(
        stringResource(R.string.scan_advanced), Modifier.testTag("scan_advanced"), stringResource(R.string.scan_advanced_body), R.drawable.ic_settings,
        trailing = { Icon(painterResource(if (advanced) R.drawable.ic_up else R.drawable.ic_expand), null) },
    ) { advanced = !advanced }
    if (advanced) {
        Block {
            Heading(stringResource(R.string.scan_mode))
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(mode == ScanMode.FAST, { mode = ScanMode.FAST }, { Text(stringResource(R.string.mode_fast)) })
                FilterChip(mode == ScanMode.STEP, { mode = ScanMode.STEP }, { Text(stringResource(R.string.mode_step)) }, Modifier.testTag("mode_step"))
            }
            Note(stringResource(if (mode == ScanMode.FAST) R.string.mode_fast_body else R.string.mode_step_body))
            Heading(stringResource(R.string.scan_carrier))
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                for (hz in listOf(36_000, 38_000, 40_000)) {
                    FilterChip(carrier == hz, { carrier = hz }, { Text("\u200E${hz / 1000} kHz") })
                }
            }
        }
        Block {
            Heading(stringResource(R.string.scan_levels))
            for (l in ui.codes.plan.levels) if (l.codes.isNotEmpty()) {
                FilterChip(
                    level == l.number, { level = l.number }, modifier = Modifier.fillMaxWidth().testTag("level_${l.number}"),
                    label = {
                        Column(Modifier.padding(vertical = 8.dp)) {
                            Text("${l.number}. ${levelName(l.number, ui.codes.kind)}", style = MaterialTheme.typography.titleSmall)
                            Text(
                                stringResource(R.string.level_size, l.codes.size.toString(), durationText(estimate(ui, l.codes.size))),
                                style = MaterialTheme.typography.bodySmall,
                            )
                        }
                    },
                )
            }
        }
    }
    Secondary(stringResource(R.string.scan_not_working), onClick = onHelp)
}

@Composable
private fun Running(ui: ScanUi, vm: ScanViewModel, onHelp: () -> Unit) {
    val s = ui.state
    val level = ui.codes.plan.levelAt(s.position.coerceAtMost(ui.codes.plan.size - 1))
    val narrowing = s.narrowing

    Block {
        if (narrowing == null) {
            Heading("${level.number}. ${levelName(level.number, ui.codes.kind)}")
            LinearProgressIndicator({ (s.position - level.start).toFloat() / level.codes.size }, Modifier.fillMaxWidth())
            Note(
                stringResource(
                    R.string.scan_progress, (s.position - level.start).toString(), level.codes.size.toString(),
                    durationText(estimate(ui, level.end - s.position)),
                ),
            )
        } else {
            Heading(stringResource(if (narrowing.confirming) R.string.confirm_title else R.string.narrow_title))
            Note(
                if (narrowing.confirming) {
                    stringResource(R.string.confirm_progress, narrowing.confirmations.toString(), "2")
                } else {
                    stringResource(R.string.narrow_progress, narrowing.candidates.size.toString())
                },
            )
        }
    }

    when (val p = s.phase) {
        ScanPhase.Sending, ScanPhase.BatchPause -> {
            Primary(stringResource(R.string.responded), Modifier.testTag("responded"), tall = true) { vm.submit(ScanEvent.Responded) }
            Note(stringResource(R.string.responded_hint))
            val next = if (s.mode == ScanMode.FAST) ScanMode.STEP else ScanMode.FAST
            Secondary(stringResource(if (next == ScanMode.STEP) R.string.switch_step else R.string.switch_fast)) { vm.submit(ScanEvent.SetMode(next)) }
        }
        ScanPhase.AskBatch, ScanPhase.NarrowAsk -> Ask(vm)
        ScanPhase.NarrowReady -> Block {
            Text(stringResource(if (ui.codes.kind.hasMenu) R.string.close_menu else R.string.close_menu_plain), style = MaterialTheme.typography.titleMedium)
            Primary(stringResource(R.string.close_menu_done), Modifier.testTag("ready"), tall = true) { vm.submit(ScanEvent.Continue) }
        }
        is ScanPhase.NarrowSending -> {
            Note(stringResource(R.string.narrow_sending))
            Primary(stringResource(R.string.responded), tall = true) { vm.submit(ScanEvent.Responded) }
        }
        is ScanPhase.LevelGate -> Block {
            val l = ui.codes.plan.levels[p.level - 1]
            Heading(stringResource(R.string.gate_title, p.level.toString()))
            Text(levelName(p.level, ui.codes.kind))
            Note(stringResource(R.string.level_size, l.codes.size.toString(), durationText(estimate(ui, l.codes.size))))
            Text(stringResource(R.string.risk_warning), color = MaterialTheme.colorScheme.error)
            Primary(stringResource(R.string.gate_continue), Modifier.testTag("gate_continue")) { vm.submit(ScanEvent.Continue) }
            Secondary(stringResource(R.string.responded)) { vm.submit(ScanEvent.Responded) }
            Secondary(stringResource(R.string.scan_not_working), onClick = onHelp)
        }
        ScanPhase.PowerGate -> Block {
            Heading(stringResource(R.string.power_gate_title))
            Text(stringResource(R.string.power_gate_body), color = MaterialTheme.colorScheme.error)
            Primary(stringResource(R.string.gate_continue)) { vm.submit(ScanEvent.Continue) }
            Secondary(stringResource(R.string.responded)) { vm.submit(ScanEvent.Responded) }
            Secondary(stringResource(R.string.scan_not_working), onClick = onHelp)
        }
        ScanPhase.NotConfirmed -> Block {
            Heading(stringResource(R.string.not_confirmed_title))
            Note(stringResource(R.string.not_confirmed_body))
            Primary(stringResource(R.string.scan_resume), Modifier.testTag("not_confirmed_continue")) { vm.submit(ScanEvent.Continue) }
        }
        ScanPhase.Exhausted -> Block {
            Heading(stringResource(R.string.exhausted_title))
            Note(stringResource(R.string.exhausted_body))
            Primary(stringResource(R.string.next_steps), onClick = onHelp)
            Secondary(stringResource(R.string.responded)) { vm.submit(ScanEvent.Responded) }
        }
        is ScanPhase.Failed -> Block {
            Heading(stringResource(R.string.send_failed))
            Text(stringResource(p.kind.text()), color = MaterialTheme.colorScheme.error)
            Note(p.detail.take(200))
            Primary(stringResource(R.string.retry), Modifier.testTag("retry")) { vm.submit(ScanEvent.Continue) }
        }
        ScanPhase.Ready, is ScanPhase.Found -> Unit
    }
    if (narrowing != null) Secondary(stringResource(R.string.cancel_narrowing)) { vm.submit(ScanEvent.CancelNarrowing) }
    Secondary(stringResource(R.string.pause_scan), Modifier.testTag("pause_scan")) { vm.stop() }
}

@Composable
private fun Ask(vm: ScanViewModel) = Block {
    Text(
        stringResource(R.string.ask_question), Modifier.semantics { liveRegion = LiveRegionMode.Polite },
        style = MaterialTheme.typography.headlineSmall,
    )
    Primary(stringResource(R.string.responded), Modifier.testTag("responded"), tall = true) { vm.submit(ScanEvent.Responded) }
    Secondary(stringResource(R.string.no), Modifier.testTag("no"), tall = true) { vm.submit(ScanEvent.NoResponse) }
}

/** بعد استجابة الريسيفر: تجربة المجموعات القريبة واختيار الأفضل، ثم الحفظ باسم. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ChooseSetScreen(app: AppViewModel, kind: DeviceKind, found: IrCode, onBack: () -> Unit, onSaved: () -> Unit, onSavedToWizard: (String) -> Unit) {
    val codes by app.codes.collectAsStateWithLifecycle()
    val data by app.data.collectAsStateWithLifecycle()
    val db = codes?.takeIf { it.kind == kind }?.db ?: return
    val (exact, sameAddress) = db.matches(found)
    var saving by rememberSaveable { mutableStateOf<String?>(null) }
    val extraName = stringResource(R.string.found_code_name)
    val haptics = data?.settings?.haptics != false

    Page(stringResource(R.string.choose_title), onBack) {
        Note(stringResource(if (exact.isEmpty() && sameAddress.isEmpty()) R.string.choose_none else R.string.choose_body))
        for (set in exact + sameAddress) {
            Block {
                Heading(set.name)
                Note(
                    stringResource(if (set in exact) R.string.match_exact else R.string.match_address) + "\n" +
                        stringResource(R.string.confidence, confidenceText(set.confidence)),
                )
                TestKeys(set, haptics) { app.tap(it) }
                Primary(stringResource(R.string.choose_this), Modifier.testTag("choose_${set.id}")) { saving = set.id }
            }
        }
        Block {
            Heading(stringResource(R.string.choose_empty_title))
            Note(stringResource(R.string.choose_empty_body))
            Secondary(stringResource(R.string.choose_empty), Modifier.testTag("choose_empty")) { saving = "" }
        }
    }
    saving?.let { id ->
        val set = (exact + sameAddress).firstOrNull { it.id == id }
        val known = set?.entries?.firstOrNull { it.code == found }?.button
        SaveDialog(data?.model.takeIf { kind == DeviceKind.RECEIVER } ?: kind.title(), askButton = known == null && kind.hasMenu, onDismiss = { saving = null }) { name, button ->
            val p = ScanViewModel.profileFor(set, found, known ?: button, name, data?.model.takeIf { kind == DeviceKind.RECEIVER }, extraName, kind)
            app.addProfile(p)
            saving = null
            if (set == null) onSavedToWizard(p.id) else onSaved()
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun TestKeys(set: RemoteSet, haptics: Boolean, send: (IrCode) -> Unit) {
    val haptic = LocalHapticFeedback.current
    val order = listOf(
        Button.OK, Button.UP, Button.DOWN, Button.LEFT, Button.RIGHT, Button.VOL_UP, Button.VOL_DOWN,
        Button.CH_UP, Button.CH_DOWN, Button.N1, Button.N2, Button.MENU, Button.EXIT,
    )
    val keys = order.mapNotNull { b -> set.codeFor(b)?.let { b.title() to it } } +
        set.entries.filter { it.button == null && it.label != null }.take(6).map { labelText(it.label!!) to it.code }
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        for ((title, code) in keys) Surface(
            onClick = {
                if (haptics) haptic.performHapticFeedback(HapticFeedbackType.VirtualKey)
                send(code)
            },
            shape = MaterialTheme.shapes.medium, color = MaterialTheme.colorScheme.surfaceContainerHigh,
        ) { Text(title, Modifier.padding(horizontal = 14.dp, vertical = 14.dp)) }
    }
}

@Composable
private fun SaveDialog(model: String, askButton: Boolean, onDismiss: () -> Unit, onSave: (String, Button?) -> Unit) {
    val default = stringResource(R.string.default_profile_name, model)
    var name by rememberSaveable { mutableStateOf(default) }
    var button by rememberSaveable { mutableStateOf<Button?>(Button.MENU) }
    AlertDialog(
        onDismiss,
        confirmButton = {
            TextButton({ onSave(name.trim().take(60), if (askButton) button else null) }, Modifier.testTag("save_profile"), enabled = name.isNotBlank()) {
                Text(stringResource(R.string.save))
            }
        },
        dismissButton = { TextButton(onDismiss) { Text(stringResource(R.string.cancel)) } },
        title = { Text(stringResource(R.string.save_title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(name, { name = it }, label = { Text(stringResource(R.string.profile_name)) }, singleLine = true)
                if (askButton) {
                    Text(stringResource(R.string.what_did_it_do))
                    for (b in listOf(Button.MENU, Button.INFO, Button.EPG, null)) {
                        FilterChip(button == b, { button = b }, { Text(b?.title() ?: stringResource(R.string.something_else)) })
                    }
                }
            }
        },
    )
}
