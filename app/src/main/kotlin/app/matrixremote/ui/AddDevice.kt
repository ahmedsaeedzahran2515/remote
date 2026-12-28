package app.matrixremote.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.matrixremote.R
import app.matrixremote.data.AppViewModel
import app.matrixremote.data.Candidate
import app.matrixremote.ir.Button
import app.matrixremote.ir.CodeEntry
import app.matrixremote.ir.DeviceKind
import app.matrixremote.ir.RemoteSet

/** أول خطوة لإضافة جهاز: نوعه. */
@Composable
fun AddDeviceScreen(app: AppViewModel, onBack: () -> Unit, onKind: (DeviceKind) -> Unit, onImport: () -> Unit) =
    Page(stringResource(R.string.add_device), onBack) {
        Hero(stringResource(R.string.add_title))
        if (!app.hasEmitter) ErrorText(stringResource(R.string.err_no_emitter))
        val content by app.content.collectAsStateWithLifecycle()
        for (row in content.kinds.chunked(3)) Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(12.dp)) {
            for (k in row) Surface(
                { onKind(k) }, Modifier.weight(1f).testTag("kind_$k"), shape = MaterialTheme.shapes.large,
                color = MaterialTheme.colorScheme.surfaceContainer,
            ) {
                Column(
                    Modifier.heightIn(min = 124.dp).padding(horizontal = 6.dp, vertical = 16.dp),
                    Arrangement.spacedBy(10.dp, Alignment.CenterVertically), Alignment.CenterHorizontally,
                ) {
                    IconTile(k.icon(), size = 52.dp)
                    Text(k.title(), style = MaterialTheme.typography.titleSmall, textAlign = TextAlign.Center)
                }
            }
            repeat(3 - row.size) { Spacer(Modifier.weight(1f)) }
        }
        RowItem(stringResource(R.string.add_import), Modifier.testTag("open_import"), stringResource(R.string.add_import_body), R.drawable.ic_file, onClick = onImport)
    }

private const val MATRIX = "Matrix"

/** الماركات الموجودة في المكتبة، والبحث التلقائي لو الماركة مش فيها. */
@Composable
fun BrandScreen(
    app: AppViewModel, kind: DeviceKind, onBack: () -> Unit, onMatrix: () -> Unit, onBrand: (String) -> Unit, onSearch: () -> Unit, onWifi: () -> Unit,
) {
    val brands by produceState<List<String>?>(null, kind) { value = app.brands(kind) }
    var query by rememberSaveable { mutableStateOf("") }
    val content by app.content.collectAsStateWithLifecycle()
    Page(kind.title(), onBack) {
        if (content.wifiTv && (kind == DeviceKind.TV || kind == DeviceKind.STREAMING)) RowItem(
            stringResource(R.string.tv_wifi), Modifier.testTag("tv_wifi"), stringResource(R.string.tv_wifi_body), R.drawable.ic_wifi, onClick = onWifi,
        )
        RowItem(stringResource(R.string.auto_search), Modifier.testTag("auto_search"), stringResource(R.string.auto_search_body), R.drawable.ic_auto, onClick = onSearch)
        Hero(stringResource(R.string.brand_title))
        val all = brands
        if (all == null) {
            LinearProgressIndicator(Modifier.fillMaxWidth())
            return@Page
        }
        if (all.size > 8) OutlinedTextField(
            query, { query = it.take(40) }, Modifier.fillMaxWidth().testTag("brand_search"), singleLine = true, shape = MaterialTheme.shapes.medium,
            placeholder = { Text(stringResource(R.string.brand_search)) }, leadingIcon = { Icon(painterResource(R.drawable.ic_search), null) },
        )
        val q = query.trim()
        if (kind == DeviceKind.RECEIVER && MATRIX.contains(q, true)) {
            RowItem(MATRIX, Modifier.testTag("brand_$MATRIX"), stringResource(R.string.brand_matrix_body), onClick = onMatrix)
        }
        val shown = all.filter { it.contains(q, true) && !it.equals(MATRIX, true) }
        for (b in shown) RowItem(if (b == "Other") stringResource(R.string.brand_other) else b, Modifier.testTag("brand_$b")) { onBrand(b) }
        if (shown.isEmpty()) Note(stringResource(R.string.brand_none))
    }
}

/** أزرار التجربة: ما يسهل ملاحظة أثره أولًا، ثم أي أزرار مسماة. */
private fun testKeys(set: RemoteSet): List<CodeEntry> {
    val order = listOf(
        Button.POWER, Button.MUTE, Button.VOL_UP, Button.VOL_DOWN, Button.CH_UP, Button.CH_DOWN,
        Button.MENU, Button.OK, Button.SOURCE, Button.INFO, Button.UP, Button.DOWN,
    )
    val known = order.mapNotNull { b -> set.entries.firstOrNull { it.button == b } }
    return (known + set.entries.filter { it.button == null && it.label != null }).take(8)
}

/** يعرض ريموتات الماركة واحدًا واحدًا: جرّب، وبعدها احفظ أو انتقل للي بعده. */
@Composable
fun TryScreen(app: AppViewModel, kind: DeviceKind, brand: String, onBack: () -> Unit, onSaved: () -> Unit, onSearch: () -> Unit, onImport: () -> Unit) {
    val sets by produceState<List<Candidate>?>(null, kind, brand) { value = app.candidates(kind, brand) }
    val data by app.data.collectAsStateWithLifecycle()
    val error by app.error.collectAsStateWithLifecycle()
    var index by rememberSaveable { mutableIntStateOf(0) }
    val name = if (brand == "Other") kind.title() else stringResource(R.string.device_name, brand, kind.title())
    Page(name, onBack) {
        val all = sets
        if (all == null) {
            LinearProgressIndicator(Modifier.fillMaxWidth())
            return@Page
        }
        if (!app.hasEmitter) ErrorText(stringResource(R.string.err_no_emitter))
        val set = all.getOrNull(index)
        if (set == null) {
            Hero(stringResource(R.string.try_done_title), stringResource(R.string.try_done_body))
            Primary(stringResource(R.string.auto_search), Modifier.testTag("auto_search"), onClick = onSearch)
            Secondary(stringResource(R.string.import_title), onClick = onImport)
        } else {
            LinearProgressIndicator({ (index + 1f) / all.size }, Modifier.fillMaxWidth())
            Hero(stringResource(R.string.try_progress, (index + 1).toString(), all.size.toString()), stringResource(if (set is Candidate.Ac) R.string.ac_try_body else R.string.try_body))
            error?.let { ErrorText(stringResource(it.text())) }
            val haptics = data?.settings?.haptics != false
            // آخر ضغطة تجربة للتكييف، فتبدأ شاشته بنفس الحالة.
            var acOn by rememberSaveable(index) { mutableStateOf(false) }
            // "مش شغال" من غير ولا ضغطة ليست نتيجة.
            var tried by rememberSaveable(index) { mutableStateOf(false) }
            Block {
                when (set) {
                    is Candidate.Remote -> {
                        Note(set.set.name)
                        val keys = testKeys(set.set)
                        KeyGrid(keys.map { it.button?.title() ?: labelText(it.label!!) }, haptics, "try", keys.map { it.button?.icon() }) {
                            app.clearError()
                            tried = true
                            app.tap(keys[it].code)
                        }
                    }
                    is Candidate.Ac -> {
                        Note(set.protocol.label)
                        AcTry(haptics) { s ->
                            app.clearError()
                            acOn = s.on
                            tried = true
                            app.tryAc(set.protocol, s)
                        }
                    }
                }
            }
            Primary(stringResource(R.string.try_works), Modifier.testTag("try_works")) {
                if (tried) app.shareResult(kind, brand, set, true)
                when (set) {
                    is Candidate.Remote -> app.saveSetAsProfile(set.set, name, kind)
                    is Candidate.Ac -> app.saveAc(set.protocol, name, acOn)
                }
                onSaved()
            }
            Secondary(stringResource(R.string.try_next), Modifier.testTag("try_next")) {
                if (tried) app.shareResult(kind, brand, set, false)
                index++
            }
            if (app.canShareResults) Block {
                Toggle(stringResource(R.string.share_results), stringResource(R.string.share_results_body), data?.settings?.shareResults == true, "share_results") { v ->
                    app.settings { it.copy(shareResults = v) }
                }
            }
        }
        if (index > 0) Secondary(stringResource(R.string.try_previous), Modifier.testTag("try_previous")) { index-- }
    }
}

@Composable
fun ImportScreen(app: AppViewModel, onBack: () -> Unit) {
    val context = LocalContext.current
    var pasted by rememberSaveable { mutableStateOf("") }
    val open = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        if (uris.isNotEmpty()) app.importFiles(context.contentResolver, uris)
    }
    Page(stringResource(R.string.import_title), onBack) {
        Note(stringResource(R.string.import_body))
        Primary(stringResource(R.string.import_file)) { open.launch(arrayOf("*/*")) }
        Block {
            OutlinedTextField(
                pasted, { pasted = it }, Modifier.fillMaxWidth().heightIn(min = 120.dp, max = 240.dp).testTag("paste"),
                label = { Text(stringResource(R.string.import_paste)) }, placeholder = { Text("MENU 0x020202FD") }, shape = MaterialTheme.shapes.medium,
                textStyle = MaterialTheme.typography.bodyMedium.copy(fontFamily = FontFamily.Monospace, textDirection = TextDirection.Ltr),
            )
            val name = stringResource(R.string.pasted_name)
            Secondary(stringResource(R.string.import_do), Modifier.testTag("import_do"), enabled = pasted.isNotBlank()) { app.importText(pasted, name) }
        }
    }
}
