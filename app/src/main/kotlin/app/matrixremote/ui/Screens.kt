package app.matrixremote.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.matrixremote.BuildConfig
import app.matrixremote.R
import app.matrixremote.data.AppViewModel
import app.matrixremote.data.Language
import app.matrixremote.data.ScanData
import app.matrixremote.data.ThemeMode
import app.matrixremote.data.WifiUi
import app.matrixremote.data.WifiViewModel
import app.matrixremote.data.WizardViewModel
import app.matrixremote.ir.Button
import app.matrixremote.ir.ButtonWizard
import app.matrixremote.ir.ExtraCode
import app.matrixremote.ir.ImportError
import app.matrixremote.ir.ImportResult
import app.matrixremote.ir.IrCode
import app.matrixremote.ir.Profile
import app.matrixremote.ir.SentRecord
import app.matrixremote.ir.describe
import app.matrixremote.ir.export
import app.matrixremote.ir.hex8
import app.matrixremote.wifi.GmsError
import app.matrixremote.wifi.GmsProtocol
import kotlinx.coroutines.delay
import java.io.File
import java.io.IOException

// ---------- أول تشغيل ----------

@Composable
fun WelcomeScreen(app: AppViewModel, onNext: () -> Unit, onSkip: () -> Unit) = Page(stringResource(R.string.app_name)) {
    Block {
        Heading(stringResource(R.string.welcome_title))
        Note(stringResource(R.string.welcome_body))
    }
    Block {
        if (app.hasEmitter) {
            Heading(stringResource(R.string.ir_ok_title))
            Note(stringResource(R.string.ir_ok_body))
            Primary(stringResource(R.string.next), Modifier.testTag("welcome_next"), onClick = onNext)
        } else {
            Heading(stringResource(R.string.no_ir_title))
            Text(stringResource(R.string.no_ir_body), Modifier.testTag("no_ir"), color = MaterialTheme.colorScheme.error)
            Note(stringResource(R.string.no_ir_options))
        }
        Secondary(stringResource(if (app.hasEmitter) R.string.skip_setup else R.string.browse_without_ir), Modifier.testTag("skip"), onClick = onSkip)
    }
}

@Composable
fun ModelScreen(app: AppViewModel, onBack: () -> Unit, onHelp: () -> Unit, onReady: () -> Unit, onPick: (String?) -> Unit) {
    val codes by app.codes.collectAsStateWithLifecycle()
    var picked by rememberSaveable { mutableStateOf<String?>(null) }
    val models = codes?.db?.models.orEmpty()
    Page(stringResource(R.string.model_title), onBack) {
        Note(stringResource(R.string.model_body))
        Primary(stringResource(R.string.model_unknown), Modifier.testTag("model_unknown")) { onPick(null) }
        if (codes == null) LinearProgressIndicator(Modifier.fillMaxWidth())
        for (m in models) {
            // أسماء مثل "إضافي: GL5050" فيها كلمة من الملف وليست من اسم الجهاز.
            FilterChip(
                picked == m.model, { picked = m.model }, { Text(m.model.substringAfter(": "), Modifier.padding(vertical = 12.dp)) },
                Modifier.fillMaxWidth().testTag("model_${m.model}"),
            )
            if (picked == m.model) Block {
                m.board?.let { Note(stringResource(R.string.model_board, it)) }
                m.replacement?.let { Note(stringResource(R.string.model_replacement, it)) }
                val ready = m.model == "S4+"
                if (ready) {
                    Note(stringResource(R.string.model_ready_note))
                    Primary(stringResource(R.string.model_ready), Modifier.testTag("model_ready"), onClick = onReady)
                } else Note(stringResource(R.string.model_no_confirmed))
                if (m.isBluetooth) {
                    Text(stringResource(R.string.model_bluetooth), color = MaterialTheme.colorScheme.error)
                    Secondary(stringResource(R.string.next_steps), onClick = onHelp)
                }
                val pick = { onPick(m.model.substringAfter(": ")) }
                if (ready) Secondary(stringResource(R.string.model_search_anyway), Modifier.testTag("model_go"), onClick = pick)
                else Primary(stringResource(R.string.model_go), Modifier.testTag("model_go"), onClick = pick)
            }
        }
    }
}

// ---------- الريموت ----------

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun RemoteScreen(
    app: AppViewModel, onBack: (() -> Unit)?, onProfiles: () -> Unit, onSettings: () -> Unit,
    onScan: () -> Unit, onWizard: (String, Button) -> Unit,
) {
    val data by app.data.collectAsStateWithLifecycle()
    val error by app.error.collectAsStateWithLifecycle()
    val profile = data?.active
    LifecycleEventEffect(Lifecycle.Event.ON_STOP) { app.holdEnd() }
    Page(
        profile?.name ?: stringResource(R.string.app_name), onBack,
        actions = {
            IconButton(onProfiles, Modifier.testTag("open_profiles")) { Icon(painterResource(R.drawable.ic_list), stringResource(R.string.profiles)) }
            IconButton(onSettings, Modifier.testTag("open_settings")) { Icon(painterResource(R.drawable.ic_settings), stringResource(R.string.settings)) }
        },
    ) {
        if (!app.hasEmitter) Text(stringResource(R.string.err_no_emitter), color = MaterialTheme.colorScheme.error)
        error?.let {
            Block {
                Text(stringResource(it.text()), color = MaterialTheme.colorScheme.error)
                TextButton(app::clearError) { Text(stringResource(R.string.ok)) }
            }
        }
        if (profile == null) {
            Block {
                Heading(stringResource(R.string.no_profile_title))
                Note(stringResource(R.string.no_profile_body))
                Primary(stringResource(R.string.scan_start), Modifier.testTag("home_scan"), onClick = onScan)
                Secondary(stringResource(R.string.import_title), onClick = onProfiles)
            }
            return@Page
        }
        val buttons = profile.allButtons
        var editing by rememberSaveable { mutableStateOf(false) }
        var editKey by rememberSaveable { mutableStateOf<String?>(null) }
        var editExtra by rememberSaveable { mutableStateOf<Int?>(null) }
        if (editing) Block {
            Heading(stringResource(R.string.edit_title))
            Note(stringResource(R.string.edit_body))
            Primary(stringResource(R.string.edit_done), Modifier.testTag("edit_done")) { editing = false }
        }
        RemotePad(
            buttons.keys, data?.settings?.haptics != false,
            PadActions(
                tap = { b -> buttons[b]?.let { app.tap(it) } },
                holdStart = { b -> buttons[b]?.let { app.holdStart(it) } },
                holdEnd = app::holdEnd,
                missing = { b -> onWizard(profile.id, b) },
                edit = if (editing) { b -> editKey = b.key } else null,
            ),
            profile.names,
        )
        if (!editing) {
            Note(stringResource(R.string.missing_hint))
            Secondary(stringResource(R.string.edit_title), Modifier.testTag("edit_start")) { editing = true }
        }
        if (profile.extras.isNotEmpty()) Block {
            Heading(stringResource(R.string.extras))
            Note(stringResource(if (editing) R.string.extras_edit else R.string.extras_hint))
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                profile.extras.forEachIndexed { i, e ->
                    AssistChip({ if (editing) editExtra = i else app.tap(e.code) }, { Text(e.name) }, Modifier.testTag("extra_$i"))
                }
            }
        }
        editKey?.let { Button.fromKey(it) }?.let { b ->
            EditButtonDialog(app, profile, b, onSearch = { editKey = null; onWizard(profile.id, b) }) { editKey = null }
        }
        editExtra?.let { profile.extras.getOrNull(it) }?.let { e ->
            EditExtraDialog(app, profile, e) { editExtra = null }
        }
    }
}

// ---------- تعديل الأزرار ----------

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ButtonPicker(buttons: List<Button>, profile: Profile, onPick: (Button) -> Unit) =
    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        for (b in buttons) AssistChip(
            { onPick(b) }, { Text(profile.names[b]?.let { "${b.title()} ($it)" } ?: b.title()) }, Modifier.testTag("pick_${b.key}"),
        )
    }

@Composable
private fun EditButtonDialog(app: AppViewModel, profile: Profile, button: Button, onSearch: () -> Unit, onClose: () -> Unit) {
    val code = profile.allButtons[button]
    val old = stringResource(R.string.edit_old_name, button.title())
    // null: القائمة الرئيسية. swap أو copy: اختيار الزر التاني.
    var step by rememberSaveable(button) { mutableStateOf<String?>(null) }
    var name by rememberSaveable(button) { mutableStateOf(profile.names[button].orEmpty()) }
    fun change(block: (Profile) -> Profile) {
        app.changeProfile(profile.id, block)
        onClose()
    }
    AlertDialog(
        onClose,
        confirmButton = {
            if (step == null) TextButton({ change { it.rename(button, name) } }, Modifier.testTag("edit_save")) { Text(stringResource(R.string.save)) }
        },
        dismissButton = { TextButton({ if (step == null) onClose() else step = null }) { Text(stringResource(if (step == null) R.string.cancel else R.string.back)) } },
        title = { Text(button.title()) },
        text = {
            Column(Modifier.heightIn(max = 460.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                when (step) {
                    "swap" -> {
                        Note(stringResource(R.string.edit_swap_pick))
                        ButtonPicker(Button.entries.filter { it != button }, profile) { b -> change { it.swap(button, b) } }
                    }
                    "copy" -> {
                        Note(stringResource(R.string.edit_copy_pick))
                        ButtonPicker(profile.allButtons.keys.filter { it != button }.sorted(), profile) { b ->
                            profile.allButtons[b]?.let { c -> change { it.assign(button, c, old) } }
                        }
                    }
                    else -> {
                        Note(code?.describe() ?: stringResource(R.string.no_code))
                        if (code != null) Secondary(stringResource(R.string.edit_try), Modifier.testTag("edit_try"), app.hasEmitter) { app.tap(code) }
                        Secondary(stringResource(R.string.edit_swap), Modifier.testTag("edit_swap")) { step = "swap" }
                        Secondary(stringResource(R.string.edit_copy), Modifier.testTag("edit_copy")) { step = "copy" }
                        Secondary(stringResource(R.string.edit_search), onClick = onSearch)
                        if (code != null) Secondary(stringResource(R.string.edit_clear), Modifier.testTag("edit_clear")) { change { it.clear(button, old) } }
                        OutlinedTextField(
                            name, { name = it.take(Profile.MAX_NAME) }, Modifier.fillMaxWidth().testTag("edit_name"),
                            label = { Text(stringResource(R.string.edit_name)) }, singleLine = true,
                        )
                    }
                }
            }
        },
    )
}

@Composable
private fun EditExtraDialog(app: AppViewModel, profile: Profile, extra: ExtraCode, onClose: () -> Unit) {
    val titles = Button.entries.associateWith { stringResource(R.string.edit_old_name, it.title()) }
    AlertDialog(
        onClose,
        confirmButton = { TextButton(onClose) { Text(stringResource(R.string.cancel)) } },
        title = { Text(extra.name) },
        text = {
            Column(Modifier.heightIn(max = 460.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Secondary(stringResource(R.string.edit_try), enabled = app.hasEmitter) { app.tap(extra.code) }
                Note(stringResource(R.string.edit_extra_pick))
                ButtonPicker(Button.entries, profile) { b ->
                    app.changeProfile(profile.id) { it.assign(b, extra.code, titles.getValue(b)) }
                    onClose()
                }
            }
        },
    )
}

// ---------- معالج الأزرار ----------

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun WizardScreen(vm: WizardViewModel, app: AppViewModel, target: String?, onBack: () -> Unit) {
    val profile by vm.profile.collectAsStateWithLifecycle()
    val codes by vm.codes.collectAsStateWithLifecycle()
    val error by vm.error.collectAsStateWithLifecycle()
    var picking by rememberSaveable { mutableStateOf(false) }
    val wanted = target?.let { Button.fromKey(it) }

    Page(stringResource(R.string.wizard_title), onBack) {
        val p = profile ?: return@Page
        val address = p.wizardAddress
        if (address == null) {
            Block { Text(stringResource(R.string.wizard_unavailable)) }
            return@Page
        }
        val w = p.wizard
        if (w == null) {
            LinearProgressIndicator(Modifier.fillMaxWidth())
            return@Page
        }
        wanted?.let { Note(stringResource(R.string.wizard_target, it.title())) }
        LinearProgressIndicator({ if (w.commands.isEmpty()) 1f else w.index.toFloat() / w.commands.size }, Modifier.fillMaxWidth())
        Note(stringResource(R.string.wizard_progress, w.index.toString(), w.commands.size.toString(), w.assigned.size.toString()))
        error?.let { Text(stringResource(it.text()), color = MaterialTheme.colorScheme.error) }
        if (!app.hasEmitter) Text(stringResource(R.string.err_no_emitter), color = MaterialTheme.colorScheme.error)

        val command = w.current
        when {
            command == null -> Block {
                Heading(stringResource(R.string.wizard_done))
                Primary(stringResource(R.string.back_to_remote), onClick = onBack)
                Secondary(stringResource(R.string.wizard_restart)) { vm.restart() }
            }
            w.needsPowerApproval -> Block {
                Heading(stringResource(R.string.power_gate_title))
                Text(stringResource(R.string.wizard_power_warning), color = MaterialTheme.colorScheme.error)
                Primary(stringResource(R.string.gate_continue)) { vm.step(ButtonWizard::approvePower) }
            }
            else -> {
                val code = IrCode.Nec(address, command)
                val labels = codes?.db?.labelsFor(code).orEmpty()
                Block {
                    Heading(stringResource(R.string.wizard_command, command.hex8()))
                    Text(code.describe(), style = MaterialTheme.typography.bodySmall)
                    Note(
                        if (labels.isEmpty()) stringResource(R.string.wizard_unknown)
                        else stringResource(R.string.wizard_hint, labels.joinToString("، ") { "${it.label} (${it.source})" }),
                    )
                    Primary(stringResource(R.string.wizard_send), Modifier.testTag("wizard_send"), app.hasEmitter, tall = true) { vm.send() }
                }
                Block {
                    Heading(stringResource(R.string.wizard_question))
                    wanted?.takeIf { it !in w.assigned.values }?.let { b ->
                        Primary(stringResource(R.string.wizard_is, b.title()), Modifier.testTag("wizard_target")) {
                            vm.step { ButtonWizard.assign(it, b) }
                            onBack()
                        }
                    }
                    val hinted = labels.firstNotNullOfOrNull { Button.fromLabel(it.label) }?.takeIf { it != wanted }
                    if (hinted != null) Secondary(stringResource(R.string.wizard_is, hinted.title())) { vm.step { ButtonWizard.assign(it, hinted) } }
                    Secondary(stringResource(R.string.wizard_pick), Modifier.testTag("wizard_pick")) { picking = true }
                    Secondary(stringResource(R.string.wizard_nothing), Modifier.testTag("wizard_skip")) { vm.step(ButtonWizard::skip) }
                }
            }
        }
        Secondary(stringResource(R.string.wizard_undo), Modifier.testTag("wizard_undo"), enabled = w.index > 0) { vm.step(ButtonWizard::undo) }
        Note(stringResource(R.string.wizard_saved))
    }
    if (picking) AlertDialog(
        { picking = false },
        confirmButton = { TextButton({ picking = false }) { Text(stringResource(R.string.cancel)) } },
        title = { Text(stringResource(R.string.wizard_pick)) },
        text = {
            Column(Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState())) {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    for (b in Button.entries) AssistChip(
                        { picking = false; vm.step { ButtonWizard.assign(it, b) } }, { Text(b.title()) }, Modifier.testTag("pick_${b.key}"),
                    )
                }
            }
        },
    )
}

// ---------- البروفايلات والاستيراد ----------

@Composable
fun ProfilesScreen(app: AppViewModel, onBack: () -> Unit, onOpen: () -> Unit, onScan: () -> Unit, onWizard: (String) -> Unit) {
    val data by app.data.collectAsStateWithLifecycle()
    val context = LocalContext.current
    var pasted by rememberSaveable { mutableStateOf("") }
    var deleting by rememberSaveable { mutableStateOf<String?>(null) }
    var renaming by rememberSaveable { mutableStateOf<String?>(null) }
    val open = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        if (uris.isNotEmpty()) app.importFiles(context.contentResolver, uris)
    }
    Page(stringResource(R.string.profiles), onBack) {
        for (p in data?.profiles.orEmpty()) Block {
            Heading(p.name)
            Note(
                stringResource(R.string.profile_info, p.allButtons.size.toString(), p.source) + "\n" +
                    stringResource(R.string.confidence, confidenceText(p.confidence)),
            )
            Primary(stringResource(R.string.open_remote)) { app.update { it.copy(activeId = p.id) }; onOpen() }
            Secondary(stringResource(R.string.wizard_title)) { onWizard(p.id) }
            val failed = stringResource(R.string.share_failed)
            Secondary(stringResource(R.string.share)) { shareProfile(context, p, failed) }
            Row {
                TextButton({ renaming = p.id }) { Text(stringResource(R.string.rename)) }
                TextButton({ deleting = p.id }) { Text(stringResource(R.string.delete), color = MaterialTheme.colorScheme.error) }
            }
        }
        Primary(stringResource(R.string.new_scan), Modifier.testTag("new_scan"), onClick = onScan)
        Block {
            Heading(stringResource(R.string.import_title))
            Note(stringResource(R.string.import_body))
            Secondary(stringResource(R.string.import_file)) { open.launch(arrayOf("*/*")) }
            OutlinedTextField(
                pasted, { pasted = it }, Modifier.fillMaxWidth().heightIn(max = 200.dp).testTag("paste"),
                label = { Text(stringResource(R.string.import_paste)) }, placeholder = { Text("MENU 0x020202FD") },
                textStyle = MaterialTheme.typography.bodyMedium.copy(fontFamily = FontFamily.Monospace, textDirection = TextDirection.Ltr),
            )
            val name = stringResource(R.string.pasted_name)
            Secondary(stringResource(R.string.import_do), Modifier.testTag("import_do"), enabled = pasted.isNotBlank()) {
                app.importText(pasted, name)
            }
        }
    }
    deleting?.let { id ->
        AlertDialog(
            { deleting = null },
            confirmButton = { TextButton({ app.deleteProfile(id); deleting = null }) { Text(stringResource(R.string.delete)) } },
            dismissButton = { TextButton({ deleting = null }) { Text(stringResource(R.string.cancel)) } },
            text = { Text(stringResource(R.string.delete_confirm, data?.profiles?.firstOrNull { it.id == id }?.name.orEmpty())) },
        )
    }
    renaming?.let { id ->
        var name by rememberSaveable(id) { mutableStateOf(data?.profiles?.firstOrNull { it.id == id }?.name.orEmpty()) }
        AlertDialog(
            { renaming = null },
            confirmButton = {
                TextButton({ app.changeProfile(id) { it.copy(name = name.trim().take(60)) }; renaming = null }, enabled = name.isNotBlank()) {
                    Text(stringResource(R.string.save))
                }
            },
            dismissButton = { TextButton({ renaming = null }) { Text(stringResource(R.string.cancel)) } },
            text = { OutlinedTextField(name, { name = it }, label = { Text(stringResource(R.string.profile_name)) }, singleLine = true) },
        )
    }
}

private fun shareProfile(context: Context, p: Profile, failed: String) {
    val safe = p.name.map { if (it.isLetterOrDigit()) it else '_' }.joinToString("").take(40)
    shareText(context, "remote_$safe.json", "application/json", p.export(), failed)
}

private fun shareText(context: Context, fileName: String, type: String, text: String, failed: String) {
    try {
        val file = File(File(context.cacheDir, "share").apply { mkdirs() }, fileName)
        file.writeText(text)
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.files", file)
        val send = Intent(Intent.ACTION_SEND).setType(type).putExtra(Intent.EXTRA_STREAM, uri)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        send.clipData = ClipData.newRawUri(fileName, uri)
        context.startActivity(Intent.createChooser(send, fileName))
    } catch (_: IOException) {
        android.widget.Toast.makeText(context, failed, android.widget.Toast.LENGTH_LONG).show()
    }
}

/** نتيجة آخر استيراد فوق أي شاشة. */
@Composable
fun ImportReports(app: AppViewModel) {
    val reports by app.reports.collectAsStateWithLifecycle()
    if (reports.isEmpty()) return
    AlertDialog(
        app::clearReports,
        confirmButton = { TextButton(app::clearReports, Modifier.testTag("import_close")) { Text(stringResource(R.string.ok)) } },
        title = { Text(stringResource(R.string.import_result)) },
        text = {
            Column(Modifier.heightIn(max = 460.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                for (r in reports) {
                    Text(r.fileName, style = MaterialTheme.typography.titleSmall)
                    when (val res = r.result) {
                        is ImportResult.Failure -> Text(
                            stringResource(res.error.text()) + if (res.detail.isBlank()) "" else "\n${res.detail}",
                            Modifier.testTag("import_error"), color = MaterialTheme.colorScheme.error,
                        )
                        is ImportResult.ProfileSuccess -> Text(stringResource(R.string.import_profile_ok, res.profile.name))
                        is ImportResult.Success -> {
                            for (set in res.sets) {
                                Text(stringResource(R.string.import_set_ok, set.name, set.entries.size.toString()))
                                Secondary(stringResource(R.string.import_save_remote), Modifier.testTag("import_save")) {
                                    app.saveSetAsProfile(set)
                                    app.clearReports()
                                }
                            }
                            Note(stringResource(R.string.import_in_search))
                            if (res.skipped.isNotEmpty()) {
                                Note(stringResource(R.string.import_skipped, res.skipped.size.toString(), res.skipped.take(8).joinToString("، ")))
                            }
                        }
                    }
                }
            }
        },
    )
}

private fun ImportError.text(): Int = when (this) {
    ImportError.EMPTY -> R.string.imp_empty
    ImportError.TOO_LARGE -> R.string.imp_large
    ImportError.UNKNOWN_FORMAT -> R.string.imp_unknown
    ImportError.CORRUPT -> R.string.imp_corrupt
    ImportError.NO_USABLE_CODES -> R.string.imp_none
    ImportError.BAD_INVERSE -> R.string.imp_inverse
}

// ---------- الإعدادات ----------

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SettingsScreen(app: AppViewModel, onBack: () -> Unit, onDiagnostics: () -> Unit, onHelp: () -> Unit, onWifi: () -> Unit) {
    val data by app.data.collectAsStateWithLifecycle()
    val s = data?.settings ?: return
    Page(stringResource(R.string.settings), onBack) {
        Block {
            Heading(stringResource(R.string.language))
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(s.language == Language.AR, { app.settings { it.copy(language = Language.AR) } }, { Text("العربية") })
                FilterChip(s.language == Language.EN, { app.settings { it.copy(language = Language.EN) } }, { Text("English") }, Modifier.testTag("lang_en"))
            }
            Heading(stringResource(R.string.theme))
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                for ((mode, label) in listOf(ThemeMode.SYSTEM to R.string.theme_system, ThemeMode.LIGHT to R.string.theme_light, ThemeMode.DARK to R.string.theme_dark)) {
                    FilterChip(s.theme == mode, { app.settings { it.copy(theme = mode) } }, { Text(stringResource(label)) })
                }
            }
        }
        Block {
            Toggle(stringResource(R.string.haptics), null, s.haptics) { v -> app.settings { it.copy(haptics = v) } }
            Toggle(stringResource(R.string.full_repeat), stringResource(R.string.full_repeat_body), s.fullFrameRepeat) { v ->
                app.settings { it.copy(fullFrameRepeat = v) }
            }
        }
        Secondary(stringResource(R.string.diagnostics), Modifier.testTag("open_diagnostics"), onClick = onDiagnostics)
        Secondary(stringResource(R.string.help_title), onClick = onHelp)
        Block {
            Toggle(stringResource(R.string.wifi_toggle), stringResource(R.string.wifi_body), s.wifiExperimental) { v ->
                app.settings { it.copy(wifiExperimental = v) }
            }
            if (s.wifiExperimental) Secondary(stringResource(R.string.wifi_open), onClick = onWifi)
        }
        Note(
            stringResource(R.string.about, BuildConfig.VERSION_NAME) +
                if (BuildConfig.TEST_SIGNED) "\n" + stringResource(R.string.test_build) else "",
        )
    }
}

@Composable
private fun Toggle(title: String, body: String?, value: Boolean, onChange: (Boolean) -> Unit) = Row(
    Modifier.fillMaxWidth().heightIn(min = 48.dp).toggleable(value, role = Role.Switch, onValueChange = onChange),
    Arrangement.spacedBy(12.dp), Alignment.CenterVertically,
) {
    Column(Modifier.weight(1f)) {
        Text(title, style = MaterialTheme.typography.titleMedium)
        if (body != null) Note(body)
    }
    Switch(value, null)
}

// ---------- التشخيص والمساعدة ----------

/** تقرير تقني ثابت بالإنجليزية حتى يسهل نسخه وفهمه في أي بلاغ. لا يحوي بيانات شخصية. */
fun diagnosticsReport(hasEmitter: Boolean, ranges: List<IntRange>?, model: String?, scan: ScanData?, log: List<SentRecord>, planSize: Int?): String =
    buildString {
        appendLine("Matrix Remote ${BuildConfig.VERSION_NAME} (${BuildConfig.BUILD_TYPE})")
        appendLine("phone: ${Build.MANUFACTURER} ${Build.MODEL}, Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})")
        appendLine("ir emitter: $hasEmitter")
        appendLine("carriers: ${ranges?.joinToString { "${it.first}-${it.last}Hz" } ?: "not reported"}")
        appendLine("receiver model: ${model ?: "unknown"}")
        appendLine("scan: position ${scan?.state?.position ?: 0} of ${planSize ?: "?"}, level ${scan?.state?.level ?: 1}, ${"%.0f".format(java.util.Locale.ROOT, scan?.msPerCode ?: 0.0)}ms/code")
        for (h in scan?.history.orEmpty()) appendLine("  previous: ${h.outcome} at ${h.position} (level ${h.level}, ${h.carrierHz}Hz)")
        appendLine("last sent (oldest first):")
        for (r in log) appendLine("  ${r.atMs} ${r.description} ${r.carrierHz}Hz${r.error?.let { " ERROR $it" }.orEmpty()}")
    }

@Composable
private fun report(app: AppViewModel): String {
    val data by app.data.collectAsStateWithLifecycle()
    val scan by app.scan.collectAsStateWithLifecycle()
    val log by app.log.collectAsStateWithLifecycle()
    val codes by app.codes.collectAsStateWithLifecycle()
    return diagnosticsReport(app.hasEmitter, app.carrierRanges, data?.model, scan, log, codes?.plan?.size)
}

@Composable
fun DiagnosticsScreen(app: AppViewModel, onBack: () -> Unit) = Page(stringResource(R.string.diagnostics), onBack) {
    val text = report(app)
    val context = LocalContext.current
    val failed = stringResource(R.string.share_failed)
    Primary(stringResource(R.string.copy_report), Modifier.testTag("copy_report")) {
        context.getSystemService(ClipboardManager::class.java)?.setPrimaryClip(ClipData.newPlainText("Matrix Remote", text))
    }
    Secondary(stringResource(R.string.share_report)) { shareText(context, "matrix_remote_report.txt", "text/plain", text, failed) }
    Block {
        SelectionContainer {
            Text(
                text, Modifier.testTag("report"),
                style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace, textDirection = TextDirection.Ltr),
            )
        }
    }
}

/** نبضات طويلة ليست NEC ولا أي بروتوكول ريموت: تظهر في الكاميرا ولا تعني شيئًا لأي جهاز. */
private val cameraTest = IrCode.Raw(38_000, List(19) { 20_000 })

@Composable
fun HelpScreen(app: AppViewModel, onBack: () -> Unit, onScan: () -> Unit, onDiagnostics: () -> Unit, onImport: () -> Unit) {
    var testing by rememberSaveable { mutableStateOf(false) }
    val error by app.error.collectAsStateWithLifecycle()
    LifecycleEventEffect(Lifecycle.Event.ON_STOP) { testing = false }
    LaunchedEffect(testing) {
        while (testing) {
            app.tap(cameraTest)
            delay(500)
        }
    }
    LaunchedEffect(error) { if (error != null) testing = false }
    Page(stringResource(R.string.help_title), onBack) {
        Note(stringResource(R.string.help_intro))
        Block {
            Heading(stringResource(R.string.help_1_title))
            Note(stringResource(R.string.help_1_body))
            error?.let { Text(stringResource(it.text()), color = MaterialTheme.colorScheme.error) }
            Primary(stringResource(if (testing) R.string.help_1_stop else R.string.help_1_start), Modifier.testTag("camera_test"), app.hasEmitter) {
                app.clearError()
                testing = !testing
            }
        }
        Block {
            Heading(stringResource(R.string.help_2_title))
            Note(stringResource(R.string.help_2_body))
            Secondary(stringResource(R.string.help_2_action), onClick = onScan)
        }
        Block {
            Heading(stringResource(R.string.help_3_title))
            Note(stringResource(R.string.help_3_body))
            SelectionContainer {
                Text(SKETCH, style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace, textDirection = TextDirection.Ltr))
            }
            Note(stringResource(R.string.help_3_after))
            Secondary(stringResource(R.string.import_title), onClick = onImport)
        }
        Block {
            Heading(stringResource(R.string.help_4_title))
            Note(stringResource(R.string.help_4_body))
            Secondary(stringResource(R.string.diagnostics), onClick = onDiagnostics)
        }
        Block {
            Heading(stringResource(R.string.help_5_title))
            Note(stringResource(R.string.help_5_body))
        }
    }
}

/**
 * يطبع كل زر بصيغة 0xAABBCCDD من البت الأعلى، وهي نفس صيغة الاستيراد اليدوي. مكتبة IRremote
 * تخزن أول بت وصل في أدنى موضع، لذلك نقلب الـ 32 بت.
 */
private val SKETCH = """
    // IRremote 4.x, OUT -> pin 2
    #include <IRremote.hpp>
    void setup() {
      Serial.begin(115200);
      IrReceiver.begin(2);
    }
    void loop() {
      if (!IrReceiver.decode()) return;
      auto &d = IrReceiver.decodedIRData;
      if (d.numberOfBits == 32 &&
          !(d.flags & IRDATA_FLAGS_IS_REPEAT)) {
        uint32_t v = d.decodedRawData, m = 0;
        for (int i = 0; i < 32; i++)
          if (v >> i & 1) m |= 1UL << (31 - i);
        char s[24];
        sprintf(s, "KEY 0x%08lX", (unsigned long)m);
        Serial.println(s);
      }
      IrReceiver.resume();
    }
""".trimIndent()

// ---------- الواي فاي التجريبي ----------

private const val LOCAL_NETWORK_API = 37

@Composable
fun WifiScreen(vm: WifiViewModel, app: AppViewModel, onBack: () -> Unit) {
    val ui by vm.ui.collectAsStateWithLifecycle()
    val found by vm.found.collectAsStateWithLifecycle()
    val codes by app.codes.collectAsStateWithLifecycle()
    val data by app.data.collectAsStateWithLifecycle()
    val context = LocalContext.current
    var host by rememberSaveable { mutableStateOf("") }
    var denied by rememberSaveable { mutableStateOf(false) }
    var pending by rememberSaveable { mutableStateOf("") }

    fun act(target: String) = if (target.isEmpty()) vm.search() else vm.connect(target)
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
        denied = !ok
        if (ok) act(pending)
    }
    fun start(target: String) {
        pending = target
        if (Build.VERSION.SDK_INT >= LOCAL_NETWORK_API &&
            context.checkSelfPermission(android.Manifest.permission.ACCESS_LOCAL_NETWORK) != android.content.pm.PackageManager.PERMISSION_GRANTED
        ) permission.launch(android.Manifest.permission.ACCESS_LOCAL_NETWORK) else act(target)
    }
    LifecycleEventEffect(Lifecycle.Event.ON_STOP) { vm.stop() }
    DisposableEffect(Unit) { onDispose { vm.stop() } }

    Page(stringResource(R.string.wifi_open), onBack) {
        Note(stringResource(R.string.wifi_body))
        if (denied) Text(stringResource(R.string.wifi_denied), color = MaterialTheme.colorScheme.error)
        when (val u = ui) {
            is WifiUi.Connected -> {
                Heading(stringResource(R.string.wifi_connected, u.info.model.ifBlank { u.host }))
                val keys = codes?.db?.matrix?.wifi?.let { GmsProtocol.keys(it, u.info.platform).keys }.orEmpty()
                RemotePad(keys, data?.settings?.haptics != false, PadActions(tap = vm::press, holdStart = vm::press, missing = {}))
                Secondary(stringResource(R.string.wifi_disconnect)) { vm.stop() }
            }
            else -> {
                if (u is WifiUi.Failed) Text(
                    stringResource(
                        when (u.error) {
                            GmsError.UNREACHABLE -> R.string.wifi_unreachable
                            GmsError.NOT_GMS -> R.string.wifi_not_gms
                            GmsError.FULL -> R.string.wifi_full
                            GmsError.LOST -> R.string.wifi_lost
                        },
                    ),
                    color = MaterialTheme.colorScheme.error,
                )
                val busy = u is WifiUi.Searching || u is WifiUi.Connecting
                if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
                Primary(stringResource(if (u is WifiUi.Searching) R.string.wifi_searching else R.string.wifi_search), enabled = !busy) { start("") }
                for ((ip, info) in found) Secondary("${info.model.ifBlank { "?" }} — $ip") { start(ip) }
                OutlinedTextField(
                    host, { v -> host = v.filter { it.isDigit() || it == '.' }.take(15) }, Modifier.fillMaxWidth(),
                    label = { Text(stringResource(R.string.wifi_ip)) }, singleLine = true,
                    textStyle = MaterialTheme.typography.bodyLarge.copy(textDirection = TextDirection.Ltr),
                )
                Secondary(stringResource(R.string.wifi_connect), enabled = !busy && host.count { it == '.' } == 3) { start(host) }
            }
        }
    }
}
