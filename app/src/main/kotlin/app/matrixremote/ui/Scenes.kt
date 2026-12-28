package app.matrixremote.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.matrixremote.R
import app.matrixremote.data.AppViewModel
import app.matrixremote.ir.Button
import app.matrixremote.ir.Profile
import app.matrixremote.ir.SavedChannel
import app.matrixremote.ir.Scene
import app.matrixremote.ir.SceneStep
import app.matrixremote.wifi.TvClient
import app.matrixremote.wifi.TvIdentity
import kotlinx.serialization.json.Json

/** الاختصارات فوق الريموت: ضغطة تشغّل، وضغطة ثانية توقف. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SceneRow(app: AppViewModel, scenes: List<Scene>) {
    if (scenes.isEmpty()) return
    val running by app.running.collectAsStateWithLifecycle()
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        for (s in scenes) FilterChip(
            running == s.id, { app.runScene(s) }, { Text(s.name) }, Modifier.testTag("scene_${s.id}"),
            leadingIcon = { Icon(painterResource(if (running == s.id) R.drawable.ic_stop else R.drawable.ic_macro), null, Modifier.size(18.dp)) },
        )
    }
}

@Composable
private fun SceneStep.title(profiles: List<Profile>): String {
    val wait = waitSec
    if (wait != null) return stringResource(R.string.scene_wait, wait.toString())
    val p = profiles.firstOrNull { it.id == profileId }
    val on = acOn
    val what = if (on != null) stringResource(if (on) R.string.scene_ac_on else R.string.scene_ac_off) else button?.let { p?.names?.get(it) ?: it.title() }.orEmpty()
    return stringResource(R.string.scene_step, p?.name.orEmpty(), what)
}

@Composable
fun ScenesScreen(app: AppViewModel, onBack: () -> Unit) {
    val data by app.data.collectAsStateWithLifecycle()
    // النص يُحفظ مع تدوير الشاشة.
    var draft by rememberSaveable { mutableStateOf<String?>(null) }
    val editing = draft?.let { Json.decodeFromString<Scene>(it) }
    val profiles = data?.profiles.orEmpty()
    val scenes = data?.scenes.orEmpty()
    fun edit(s: Scene?) { draft = s?.let { Json.encodeToString(it) } }
    androidx.activity.compose.BackHandler(editing != null) { edit(null) }
    if (editing != null) {
        SceneEditor(app, editing, profiles, saved = scenes.any { it.id == editing.id }, onChange = ::edit)
        return
    }
    Page(stringResource(R.string.scenes), onBack) {
        if (scenes.isEmpty()) Note(stringResource(R.string.scenes_empty))
        for (s in scenes) RowItem(s.name, Modifier.testTag("scene_edit_${s.id}"), s.steps.map { it.title(profiles) }.joinToString(" ← "), R.drawable.ic_macro) { edit(s) }
        Primary(stringResource(R.string.scene_new), Modifier.testTag("scene_new")) { edit(Scene(AppViewModel.newId(), "")) }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SceneEditor(app: AppViewModel, scene: Scene, profiles: List<Profile>, saved: Boolean, onChange: (Scene?) -> Unit) = Page(
    stringResource(R.string.scene_new).takeIf { !saved } ?: scene.name, { onChange(null) },
) {
    fun add(s: SceneStep) = onChange(scene.copy(steps = (scene.steps + s).take(Scene.MAX_STEPS)))
    OutlinedTextField(
        scene.name, { onChange(scene.copy(name = it.take(Scene.MAX_NAME))) }, Modifier.fillMaxWidth().testTag("scene_name"),
        label = { Text(stringResource(R.string.scene_name)) }, singleLine = true, shape = MaterialTheme.shapes.medium,
    )
    Block {
        Heading(stringResource(R.string.scene_steps))
        if (scene.steps.isEmpty()) Note(stringResource(R.string.scene_no_steps))
        scene.steps.forEachIndexed { i, s ->
            Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
                Text("${i + 1}. ${s.title(profiles)}", Modifier.weight(1f))
                IconButton({ onChange(scene.copy(steps = scene.steps.filterIndexed { n, _ -> n != i })) }, Modifier.testTag("step_remove_$i")) {
                    Icon(painterResource(R.drawable.ic_delete), stringResource(R.string.scene_remove, (i + 1).toString()))
                }
            }
        }
        Note(stringResource(R.string.scene_note))
    }
    Primary(
        stringResource(R.string.save), Modifier.testTag("scene_save"),
        enabled = scene.cleaned(profiles.map { it.id }.toSet()) != null,
    ) {
        app.saveScene(scene)
        onChange(null)
    }
    if (scene.steps.size < Scene.MAX_STEPS) Block {
        var from by rememberSaveable { mutableStateOf(profiles.firstOrNull()?.id) }
        Heading(stringResource(R.string.scene_add))
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            for (p in profiles) FilterChip(
                p.id == from, { from = p.id }, { Text(p.name) }, Modifier.testTag("step_from_${p.id}"),
                leadingIcon = { Icon(painterResource(p.kind.icon()), null, Modifier.size(18.dp)) },
            )
        }
        profiles.firstOrNull { it.id == from }?.let { p ->
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                if (p.ac != null) for (on in listOf(true, false)) AssistChip(
                    { add(SceneStep(p.id, acOn = on)) }, { Text(stringResource(if (on) R.string.scene_ac_on else R.string.scene_ac_off)) }, Modifier.testTag("step_ac_$on"),
                )
                // أزرار التلفزيون معروفة من نوعه بدون اتصال.
                val buttons = p.tv?.let { TvClient.of(it, TvIdentity()).keys } ?: p.allButtons.keys
                for (b in buttons.sorted()) AssistChip({ add(SceneStep(p.id, b)) }, { Text(p.names[b] ?: b.title()) }, Modifier.testTag("step_${b.key}"))
            }
        }
        Note(stringResource(R.string.scene_wait_body))
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            for (n in listOf(2, 5, 10)) AssistChip({ add(SceneStep(waitSec = n)) }, { Text(stringResource(R.string.scene_wait, n.toString())) }, Modifier.testTag("step_wait_$n"))
        }
    }
    if (saved) TextButton({ app.deleteScene(scene.id); onChange(null) }, Modifier.testTag("scene_delete")) {
        Text(stringResource(R.string.delete), color = MaterialTheme.colorScheme.error)
    }
}

/** قنوات بالاسم. في وضع التعديل الضغط يفتح التعديل بدل الإرسال. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun Channels(app: AppViewModel, profile: Profile, editing: Boolean) = Block {
    var open by rememberSaveable(profile.id) { mutableStateOf<Int?>(null) }
    val buttons = profile.allButtons
    Heading(stringResource(R.string.channels))
    if (profile.channels.isEmpty()) Note(stringResource(R.string.channels_hint))
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        profile.channels.forEachIndexed { i, c ->
            AssistChip(
                { if (editing) open = i else app.tune(profile, c) }, { Text("${c.name} · ${c.number}") }, Modifier.testTag("channel_$i"),
                enabled = editing || c.buttons.all { it in buttons },
                leadingIcon = { Icon(painterResource(if (editing) R.drawable.ic_edit else R.drawable.ic_tv), null, Modifier.size(18.dp)) },
            )
        }
        AssistChip({ open = NEW }, { Text(stringResource(R.string.channel_add)) }, Modifier.testTag("channel_add"), leadingIcon = { Icon(painterResource(R.drawable.ic_add), null, Modifier.size(18.dp)) })
    }
    open?.let { i ->
        ChannelDialog(profile.channels.getOrNull(i), canOk = Button.OK in buttons, onClose = { open = null }) { new ->
            app.changeProfile(profile.id) { p ->
                p.copy(
                    channels = when {
                        i == NEW -> p.channels + listOfNotNull(new)
                        new == null -> p.channels.filterIndexed { n, _ -> n != i }
                        else -> p.channels.mapIndexed { n, c -> if (n == i) new else c }
                    },
                )
            }
            open = null
        }
    }
}

private const val NEW = -1

/** [onDone] بـ null يعني الحذف. */
@Composable
private fun ChannelDialog(old: SavedChannel?, canOk: Boolean, onClose: () -> Unit, onDone: (SavedChannel?) -> Unit) {
    var name by rememberSaveable { mutableStateOf(old?.name.orEmpty()) }
    var number by rememberSaveable { mutableStateOf(old?.number.orEmpty()) }
    var ok by rememberSaveable { mutableStateOf(old?.ok == true) }
    val made = SavedChannel(name.trim(), number, ok && canOk)
    AlertDialog(
        onClose,
        confirmButton = { TextButton({ onDone(made) }, Modifier.testTag("channel_save"), enabled = made.isValid) { Text(stringResource(R.string.save)) } },
        dismissButton = {
            if (old != null) TextButton({ onDone(null) }, Modifier.testTag("channel_delete")) { Text(stringResource(R.string.delete), color = MaterialTheme.colorScheme.error) }
            TextButton(onClose) { Text(stringResource(R.string.cancel)) }
        },
        title = { Text(stringResource(R.string.channel_add).takeIf { old == null } ?: old!!.name) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(name, { name = it.take(SavedChannel.MAX_NAME) }, Modifier.fillMaxWidth().testTag("channel_name"), label = { Text(stringResource(R.string.channel_name)) }, singleLine = true)
                OutlinedTextField(
                    number, { v -> number = v.mapNotNull { it.digitToIntOrNull() }.joinToString("").take(SavedChannel.MAX_DIGITS) },
                    Modifier.fillMaxWidth().testTag("channel_number"), label = { Text(stringResource(R.string.channel_number)) }, singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                )
                if (canOk) Toggle(stringResource(R.string.channel_ok), stringResource(R.string.channel_ok_body), ok, "channel_ok") { ok = it }
            }
        },
    )
}
