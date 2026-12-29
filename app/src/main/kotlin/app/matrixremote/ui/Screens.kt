package app.matrixremote.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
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
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.matrixremote.BuildConfig
import app.matrixremote.R
import app.matrixremote.access.Access
import app.matrixremote.access.AccessManager
import app.matrixremote.data.ContentManager
import app.matrixremote.data.AppViewModel
import app.matrixremote.data.TvViewModel
import app.matrixremote.data.Language
import app.matrixremote.data.ScanData
import app.matrixremote.data.ThemeMode
import app.matrixremote.data.WifiUi
import app.matrixremote.data.WifiViewModel
import app.matrixremote.data.WizardViewModel
import app.matrixremote.ir.Backup
import app.matrixremote.ir.Button
import app.matrixremote.ir.ButtonWizard
import app.matrixremote.ir.DeviceKind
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
import java.io.File
import java.io.IOException
import kotlinx.coroutines.delay

// ---------- أول تشغيل ----------

@Composable
fun WelcomeScreen(app: AppViewModel, onNext: () -> Unit, onSkip: () -> Unit) = Page(stringResource(R.string.app_name)) {
    Row(Modifier.fillMaxWidth().padding(vertical = 12.dp), Arrangement.SpaceEvenly) {
        for (k in listOf(DeviceKind.TV, DeviceKind.RECEIVER, DeviceKind.AC, DeviceKind.PROJECTOR)) IconTile(k.icon(), size = 60.dp)
    }
    Text(stringResource(R.string.welcome_title), Modifier.semantics { heading() }, style = MaterialTheme.typography.headlineMedium)
    Text(stringResource(R.string.welcome_body), style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
    Block {
        if (app.hasEmitter) {
            Heading(stringResource(R.string.ir_ok_title))
            Note(stringResource(R.string.ir_ok_body))
        } else {
            Heading(stringResource(R.string.no_ir_title))
            Text(stringResource(R.string.no_ir_body), Modifier.testTag("no_ir"), color = MaterialTheme.colorScheme.error)
            Note(stringResource(R.string.no_ir_options))
        }
    }
    if (app.hasEmitter) Primary(stringResource(R.string.welcome_next), Modifier.testTag("welcome_next"), onClick = onNext)
    Secondary(stringResource(if (app.hasEmitter) R.string.skip_setup else R.string.browse_without_ir), Modifier.testTag("skip"), onClick = onSkip)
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

/** اسم الجهاز الحالي، والضغط عليه يفتح قائمة الأجهزة. */
@Composable
private fun DeviceTitle(p: Profile, onClick: () -> Unit) = Row(
    Modifier.testTag("open_profiles").clip(MaterialTheme.shapes.small)
        .clickable(onClickLabel = stringResource(R.string.profiles), role = Role.Button, onClick = onClick).heightIn(min = 48.dp).padding(end = 8.dp),
    Arrangement.spacedBy(8.dp), Alignment.CenterVertically,
) {
    Icon(painterResource(p.kind.icon()), null, tint = MaterialTheme.colorScheme.primary)
    Text(p.name, Modifier.weight(1f, fill = false).semantics { heading() }, maxLines = 1, overflow = TextOverflow.Ellipsis)
    Icon(painterResource(R.drawable.ic_expand), null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
}

/** لمبة الريموت: تنور مع كل إرسال فعلي. تقول "اتبعت" فقط، لأن الأشعة اتجاه واحد ولا نعرف هل الجهاز استلم. */
@Composable
private fun SendLed(app: AppViewModel) {
    val log by app.log.collectAsStateWithLifecycle()
    val last = log.lastOrNull()
    var lit by remember { mutableStateOf(false) }
    var first by remember { mutableStateOf(true) }
    LaunchedEffect(last) {
        if (!first && last != null && last.error == null) {
            lit = true
            delay(220)
        }
        first = false
        lit = false
    }
    val color by animateColorAsState(if (lit) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceContainerHighest, label = "led")
    Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(10.dp, Alignment.CenterHorizontally), Alignment.CenterVertically) {
        Box(Modifier.size(width = 34.dp, height = 6.dp).background(color, CircleShape))
        Text(stringResource(R.string.ready_to_send), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun RemoteScreen(
    app: AppViewModel, tv: TvViewModel, access: AccessManager, content: ContentManager, onBack: (() -> Unit)?, onPaywall: () -> Unit, onProfiles: () -> Unit, onSettings: () -> Unit,
    onAdd: () -> Unit, onWizard: (String, Button) -> Unit,
) {
    val data by app.data.collectAsStateWithLifecycle()
    val error by app.error.collectAsStateWithLifecycle()
    val profile = data?.active
    var editing by rememberSaveable(profile?.id) { mutableStateOf(false) }
    LifecycleEventEffect(Lifecycle.Event.ON_STOP) { app.holdEnd() }
    val profiles = data?.profiles.orEmpty()
    val wide = isWide() && profiles.size > 1 && !editing
    Page(
        stringResource(R.string.app_name), onBack,
        titleContent = profile?.let { p -> { DeviceTitle(p, onProfiles) } },
        side = if (!wide) null else ({
            for (p in profiles) RowItem(p.name, Modifier.testTag("side_${p.id}"), p.kind.title(), p.kind.icon(), active = p.id == profile?.id, trailing = {}) {
                app.update { it.copy(activeId = p.id) }
            }
        }),
        actions = {
            if (profile != null && ((profile.ac == null && profile.tv == null) || profile.allButtons.isNotEmpty() || profile.extras.isNotEmpty())) IconButton({ editing = !editing }, Modifier.testTag("edit_start")) {
                Icon(
                    painterResource(if (editing) R.drawable.ic_check else R.drawable.ic_edit), stringResource(if (editing) R.string.edit_done else R.string.edit_title),
                    tint = if (editing) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            IconButton(onSettings, Modifier.testTag("open_settings")) {
                Icon(painterResource(R.drawable.ic_settings), stringResource(R.string.settings), tint = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        },
    ) {
        if (!editing) data?.let { AnnouncementCard(content, access, it.settings.language) }
        if (!app.hasEmitter && profile?.tv == null) ErrorText(stringResource(R.string.err_no_emitter))
        error?.let {
            ErrorText(stringResource(it.text()))
            TextButton(app::clearError) { Text(stringResource(R.string.ok)) }
        }
        if (profile == null) {
            Hero(stringResource(R.string.no_profile_title), stringResource(R.string.no_profile_body))
            Primary(stringResource(R.string.add_device), Modifier.testTag("home_scan"), onClick = onAdd)
            return@Page
        }
        val haptics = data?.settings?.haptics != false
        val tvFailed by app.tvFailed.collectAsStateWithLifecycle()
        if (tvFailed) {
            ErrorText(stringResource(R.string.scene_tv_failed))
            TextButton(app::clearTvFailed) { Text(stringResource(R.string.ok)) }
        }
        if (!editing) SceneRow(app, data?.scenes.orEmpty())
        if (profiles.size > 1 && !editing && !wide) Row(
            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), Arrangement.spacedBy(8.dp),
        ) {
            for (p in profiles) FilterChip(
                p.id == profile.id, { app.update { it.copy(activeId = p.id) } }, { Text(p.name) }, Modifier.testTag("switch_${p.id}"),
                leadingIcon = { Icon(painterResource(p.kind.icon()), null, Modifier.size(18.dp)) },
            )
        }
        val buttons = profile.allButtons
        var editKey by rememberSaveable { mutableStateOf<String?>(null) }
        var editExtra by rememberSaveable { mutableStateOf<Int?>(null) }
        if (editing) Block {
            Heading(stringResource(R.string.edit_title))
            Note(stringResource(R.string.edit_body))
            Primary(stringResource(R.string.edit_done), Modifier.testTag("edit_done")) { editing = false }
        } else if (profile.tv == null) SendLed(app)
        if (!editing) profile.tv?.let { TvPanel(tv, profile.id, it, haptics) }
        if (!editing) profile.ac?.let { AcPanel(app, profile.id, it, haptics) }
        // خارج الريسيفر نعرض الأزرار الموجودة فقط، ففي وضع التعديل يظهر الباقي.
        val hideMissing = profile.kind != DeviceKind.RECEIVER && !editing
        if (buttons.isNotEmpty() || !hideMissing) RemotePad(
            buttons.keys, haptics,
            PadActions(
                tap = { b -> buttons[b]?.let { app.tap(it) } },
                holdStart = { b -> buttons[b]?.let { app.holdStart(it) } },
                holdEnd = app::holdEnd,
                missing = { b -> onWizard(profile.id, b) },
                edit = if (editing) { b -> editKey = b.key } else null,
            ),
            profile.names, hideMissing,
        )
        if (!hideMissing && !editing && Button.entries.any { it !in buttons }) Note(stringResource(R.string.missing_hint))
        if (profile.extras.isNotEmpty()) {
            val press = { i: Int -> if (editing) editExtra = i else app.tap(profile.extras[i].code) }
            if (profile.kind == DeviceKind.RECEIVER) Block {
                Heading(stringResource(R.string.extras))
                Note(stringResource(if (editing) R.string.extras_edit else R.string.extras_hint))
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    profile.extras.forEachIndexed { i, e -> AssistChip({ press(i) }, { Text(labelText(e.name)) }, Modifier.testTag("extra_$i")) }
                }
            } else {
                if (editing) Note(stringResource(R.string.extras_edit))
                KeyGrid(profile.extras.map { labelText(it.name) }, haptics, "extra", onTap = press)
            }
        }
        if (profile.tv == null && Button.digits.any { it in buttons }) Channels(app, profile, editing)
        val pass by access.state.collectAsStateWithLifecycle()
        (pass as? Access.Trial)?.let {
            TextButton(onPaywall, Modifier.align(Alignment.CenterHorizontally).testTag("trial_left")) { Text(accessText(it, data!!.settings.language)) }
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
fun ProfilesScreen(app: AppViewModel, onBack: () -> Unit, onOpen: () -> Unit, onAdd: () -> Unit, onScenes: () -> Unit, onImport: () -> Unit, onWizard: (String) -> Unit) {
    val data by app.data.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val failed = stringResource(R.string.share_failed)
    var deleting by rememberSaveable { mutableStateOf<String?>(null) }
    var renaming by rememberSaveable { mutableStateOf<String?>(null) }
    var menu by rememberSaveable { mutableStateOf<String?>(null) }
    Page(stringResource(R.string.profiles), onBack) {
        val profiles = data?.profiles.orEmpty()
        if (profiles.isEmpty()) Note(stringResource(R.string.devices_empty))
        for (p in profiles) RowItem(
            p.name, Modifier.testTag("device_${p.id}"),
            if (p.tv != null) stringResource(R.string.tv_info, p.tv!!.host) else p.ac?.let { stringResource(R.string.ac_info, it.protocol.label) }
                ?: stringResource(R.string.profile_info, p.kind.title(), p.allButtons.size.plus(p.extras.size).toString()),
            p.kind.icon(), active = p.id == data?.active?.id,
            trailing = {
                Box {
                    IconButton({ menu = p.id }, Modifier.testTag("more_${p.id}")) { Icon(painterResource(R.drawable.ic_more), stringResource(R.string.more, p.name)) }
                    DropdownMenu(menu == p.id, { menu = null }) {
                        @Composable
                        fun Item(text: Int, icon: Int, action: () -> Unit) = DropdownMenuItem(
                            { Text(stringResource(text)) }, { menu = null; action() }, leadingIcon = { Icon(painterResource(icon), null) },
                        )
                        Item(R.string.rename, R.drawable.ic_edit) { renaming = p.id }
                        Item(R.string.share, R.drawable.ic_share) { shareProfile(context, p, failed) }
                        if (p.wizardAddress != null) Item(R.string.wizard_title, R.drawable.ic_auto) { onWizard(p.id) }
                        Item(R.string.delete, R.drawable.ic_delete) { deleting = p.id }
                    }
                }
            },
        ) {
            app.update { it.copy(activeId = p.id) }
            onOpen()
        }
        Primary(stringResource(R.string.add_device), Modifier.testTag("add_device"), onClick = onAdd)
        if (profiles.isNotEmpty()) RowItem(
            stringResource(R.string.scenes), Modifier.testTag("open_scenes"), stringResource(R.string.scenes_body), R.drawable.ic_macro, onClick = onScenes,
        )
        Block {
            Heading(stringResource(R.string.backup_title))
            Note(stringResource(R.string.backup_body))
            if (profiles.isNotEmpty()) Secondary(stringResource(R.string.backup_save), Modifier.testTag("backup_save")) {
                shareText(context, "remote_backup.json", "application/json", Backup.export(profiles, data!!.scenes), failed)
            }
            Secondary(stringResource(R.string.backup_restore), Modifier.testTag("backup_restore"), onClick = onImport)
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
fun ImportReports(app: AppViewModel, onSaved: () -> Unit) {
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
                        is ImportResult.BackupSuccess ->
                            Text(stringResource(R.string.import_backup_ok, res.backup.profiles.size.toString(), res.backup.scenes.size.toString()), Modifier.testTag("backup_ok"))
                        is ImportResult.Success -> {
                            for (set in res.sets) {
                                Text(stringResource(R.string.import_set_ok, set.name, set.entries.size.toString()))
                                Secondary(stringResource(R.string.import_save_remote), Modifier.testTag("import_save")) {
                                    app.saveSetAsProfile(set)
                                    app.clearReports()
                                    onSaved()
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

@Composable
fun SettingsScreen(app: AppViewModel, access: AccessManager, onBack: () -> Unit, onPaywall: () -> Unit, onDiagnostics: () -> Unit, onHelp: () -> Unit, onWifi: () -> Unit, onLicenses: () -> Unit) {
    val data by app.data.collectAsStateWithLifecycle()
    val s = data?.settings ?: return
    val pass by access.state.collectAsStateWithLifecycle()
    val support by access.support.collectAsStateWithLifecycle()
    val context = LocalContext.current
    Page(stringResource(R.string.settings), onBack) {
        // نسخة بلا سيرفر: لا اشتراك. النسخة التجريبية تعرض شكل الشاشة فقط.
        if (access.enforced || BuildConfig.TEST_SIGNED) pass?.let {
            RowItem(stringResource(R.string.subscription), Modifier.testTag("open_paywall"), accessText(it, s.language), R.drawable.ic_check, active = it.canSend && access.enforced, onClick = onPaywall)
        }
        Label(stringResource(R.string.settings_look))
        Block {
            Heading(stringResource(R.string.language))
            Choice(listOf(Language.AR to "العربية", Language.EN to "English"), s.language, "lang") { l -> app.settings { it.copy(language = l) } }
            Heading(stringResource(R.string.theme))
            Choice(
                listOf(ThemeMode.SYSTEM to stringResource(R.string.theme_system), ThemeMode.LIGHT to stringResource(R.string.theme_light), ThemeMode.DARK to stringResource(R.string.theme_dark)),
                s.theme, "theme",
            ) { t -> app.settings { it.copy(theme = t) } }
        }
        Label(stringResource(R.string.settings_control))
        Block {
            Toggle(stringResource(R.string.haptics), null, s.haptics) { v -> app.settings { it.copy(haptics = v) } }
            if (app.canShareResults) Toggle(stringResource(R.string.share_results), stringResource(R.string.share_results_body), s.shareResults) { v ->
                app.settings { it.copy(shareResults = v) }
            }
            Toggle(stringResource(R.string.full_repeat), stringResource(R.string.full_repeat_body), s.fullFrameRepeat) { v ->
                app.settings { it.copy(fullFrameRepeat = v) }
            }
            // وضع الريسيفر على الواي فاي لم يُجرَّب على جهاز حقيقي، فلا يظهر في نسخة المتجر.
            if (BuildConfig.TEST_SIGNED) Toggle(stringResource(R.string.wifi_toggle), stringResource(R.string.wifi_body), s.wifiExperimental) { v ->
                app.settings { it.copy(wifiExperimental = v) }
            }
        }
        if (BuildConfig.TEST_SIGNED && s.wifiExperimental) RowItem(stringResource(R.string.wifi_open), icon = R.drawable.ic_wifi, onClick = onWifi)
        Label(stringResource(R.string.settings_support))
        RowItem(stringResource(R.string.help_row), body = stringResource(R.string.help_row_body), icon = R.drawable.ic_help, onClick = onHelp)
        RowItem(stringResource(R.string.diagnostics), Modifier.testTag("open_diagnostics"), stringResource(R.string.diagnostics_body), R.drawable.ic_bug, onClick = onDiagnostics)
        val content by app.content.collectAsStateWithLifecycle()
        for (l in content.links) if (l.url.startsWith("https://")) RowItem(l.title.of(s.language), icon = R.drawable.ic_help) { openLink(context, l.url) }
        Label(stringResource(R.string.settings_about))
        RowItem(stringResource(R.string.licenses), Modifier.testTag("open_licenses"), icon = R.drawable.ic_info, onClick = onLicenses)
        if (BuildConfig.API_BASE.isNotEmpty()) {
            RowItem(stringResource(R.string.privacy), icon = R.drawable.ic_info) { openLink(context, sitePage("privacy", s.language)) }
            RowItem(stringResource(R.string.terms), icon = R.drawable.ic_file) { openLink(context, sitePage("terms", s.language)) }
        }
        support?.let { r ->
            SelectionContainer {
                Column {
                    Note(stringResource(R.string.support_code, r.supportCode))
                    if (r.supportEmail.isNotEmpty()) Note(r.supportEmail)
                }
            }
        }
        // للتجربة: يجيب الجديد من اللوحة فورًا بدل انتظار الموعد.
        if (BuildConfig.TEST_SIGNED && app.hasServer) {
            val at by app.contentCheckedAt.collectAsStateWithLifecycle()
            RowItem(
                stringResource(R.string.content_sync), Modifier.testTag(if (at > 0) "content_synced" else "content_sync"),
                if (at > 0) stringResource(R.string.content_synced, dateTime(at, s.language))
                else stringResource(R.string.content_never),
                R.drawable.ic_info, onClick = app::syncContent,
            )
        }
        Note(
            stringResource(R.string.about, BuildConfig.VERSION_NAME) +
                if (BuildConfig.TEST_SIGNED) "\n" + stringResource(R.string.test_build) else "",
        )
    }
}

@Composable
private fun Label(text: String) = Text(
    text, Modifier.padding(start = 6.dp, top = 8.dp).semantics { heading() }, style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary,
)

/** اختيار واحد من قيم قليلة. */
@Composable
fun <T> Choice(options: List<Pair<T, String>>, value: T, tag: String, onPick: (T) -> Unit) = Row(
    Modifier.fillMaxWidth().clip(MaterialTheme.shapes.medium).background(MaterialTheme.colorScheme.surfaceContainerHigh).padding(4.dp).selectableGroup(),
    Arrangement.spacedBy(4.dp),
) {
    for ((v, label) in options) Box(
        Modifier.weight(1f).clip(MaterialTheme.shapes.small)
            .background(if (v == value) MaterialTheme.colorScheme.primary else Color.Transparent)
            .selectable(v == value, role = Role.RadioButton) { onPick(v) }
            .heightIn(min = 48.dp).padding(horizontal = 6.dp, vertical = 8.dp).testTag("${tag}_${v.toString().lowercase(java.util.Locale.ROOT)}"),
        Alignment.Center,
    ) {
        Text(
            label, style = MaterialTheme.typography.titleSmall, textAlign = TextAlign.Center,
            color = if (v == value) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurface,
        )
    }
}

@Composable
fun LicensesScreen(onBack: () -> Unit) = Page(stringResource(R.string.licenses), onBack) {
    val context = LocalContext.current
    val text = remember { context.assets.open("licenses.txt").bufferedReader().use { it.readText() } }
    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
        SelectionContainer { Text(text, style = MaterialTheme.typography.bodySmall.copy(textDirection = TextDirection.Ltr)) }
    }
}

@Composable
fun Toggle(title: String, body: String?, value: Boolean, tag: String = "", onChange: (Boolean) -> Unit) = Row(
    Modifier.testTag(tag).fillMaxWidth().heightIn(min = 48.dp).toggleable(value, role = Role.Switch, onValueChange = onChange),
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
fun diagnosticsReport(hasEmitter: Boolean, ranges: List<IntRange>?, model: String?, scan: ScanData?, log: List<SentRecord>, planSize: Int?, kind: DeviceKind? = null): String =
    buildString {
        val state = scan?.stateOf(kind ?: DeviceKind.RECEIVER)
        appendLine("Remote Control ${BuildConfig.VERSION_NAME} (${BuildConfig.BUILD_TYPE})")
        appendLine("phone: ${Build.MANUFACTURER} ${Build.MODEL}, Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})")
        appendLine("ir emitter: $hasEmitter")
        appendLine("carriers: ${ranges?.joinToString { "${it.first}-${it.last}Hz" } ?: "not reported"}")
        appendLine("model: ${model ?: "unknown"}")
        appendLine("scan: kind ${kind ?: "?"}, position ${state?.position ?: 0} of ${planSize ?: "?"}, level ${state?.level ?: 1}, ${"%.0f".format(java.util.Locale.ROOT, scan?.msPerCode ?: 0.0)}ms/code")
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
    return diagnosticsReport(app.hasEmitter, app.carrierRanges, data?.model, scan, log, codes?.plan?.size, codes?.kind)
}

@Composable
fun DiagnosticsScreen(app: AppViewModel, onBack: () -> Unit) = Page(stringResource(R.string.diagnostics), onBack) {
    val text = report(app)
    val context = LocalContext.current
    val failed = stringResource(R.string.share_failed)
    Primary(stringResource(R.string.copy_report), Modifier.testTag("copy_report")) {
        context.getSystemService(ClipboardManager::class.java)?.setPrimaryClip(ClipData.newPlainText("Remote Control", text))
    }
    Secondary(stringResource(R.string.share_report)) { shareText(context, "remote_control_report.txt", "text/plain", text, failed) }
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
        val data by app.data.collectAsStateWithLifecycle()
        val content by app.content.collectAsStateWithLifecycle()
        val language = data?.settings?.language ?: return@Page
        for (f in content.faq) Block {
            Heading(f.q.of(language))
            Note(f.a.of(language))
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
