package app.matrixremote.ui

import android.Manifest
import android.annotation.SuppressLint
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextDirection
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleStartEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.matrixremote.R
import app.matrixremote.data.TvViewModel
import app.matrixremote.ir.TvLink
import app.matrixremote.ir.TvType
import app.matrixremote.wifi.TvError
import app.matrixremote.wifi.TvFound
import app.matrixremote.wifi.TvState

private fun TvType.brand() = when (this) {
    TvType.SAMSUNG -> "Samsung"
    TvType.LG -> "LG webOS"
    TvType.ANDROID -> "Android TV / Google TV"
}

/** أندرويد 17 يطلب إذنًا قبل أي اتصال بجهاز على الشبكة المحلية. */
@Composable
fun rememberLocalNetwork(onResult: (Boolean) -> Unit): () -> Unit {
    val context = LocalContext.current
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission(), onResult)
    return {
        @SuppressLint("InlinedApi") val p = Manifest.permission.ACCESS_LOCAL_NETWORK
        if (Build.VERSION.SDK_INT < LOCAL_NETWORK_API || context.checkSelfPermission(p) == PackageManager.PERMISSION_GRANTED) onResult(true) else ask.launch(p)
    }
}

const val LOCAL_NETWORK_API = 37

@Composable
fun TvAddScreen(vm: TvViewModel, onBack: () -> Unit, onAdded: () -> Unit) {
    val found by vm.found.collectAsStateWithLifecycle()
    val searching by vm.searching.collectAsStateWithLifecycle()
    var denied by rememberSaveable { mutableStateOf(false) }
    var searched by rememberSaveable { mutableStateOf(false) }
    var host by rememberSaveable { mutableStateOf("") }
    var type by rememberSaveable { mutableStateOf(TvType.SAMSUNG) }
    var pending by rememberSaveable { mutableStateOf("") }
    fun add(t: TvFound) {
        vm.add(t)
        onAdded()
    }
    val permitted = rememberLocalNetwork { ok ->
        denied = !ok
        if (ok && pending.isEmpty()) {
            searched = true
            vm.search()
        } else if (ok) add(TvFound(type, pending, type.brand()))
    }
    DisposableEffect(Unit) { onDispose { vm.stopSearch() } }
    Page(stringResource(R.string.tv_wifi), onBack) {
        Hero(stringResource(R.string.tv_find_title), stringResource(R.string.tv_find_body))
        if (denied) ErrorText(stringResource(R.string.tv_permission))
        Primary(stringResource(if (searching) R.string.tv_searching else R.string.tv_search), Modifier.testTag("tv_search"), enabled = !searching) {
            pending = ""
            permitted()
        }
        if (searching) LinearProgressIndicator(Modifier.fillMaxWidth())
        for (t in found) RowItem(t.name, Modifier.testTag("tv_${t.host}"), "${t.type.brand()} · \u2068${t.host}\u2069", R.drawable.ic_tv) { add(t) }
        if (searched && !searching && found.isEmpty()) Note(stringResource(R.string.tv_none))
        Block {
            Heading(stringResource(R.string.tv_manual))
            Choice(listOf(TvType.SAMSUNG to "Samsung", TvType.LG to "LG", TvType.ANDROID to "Android TV"), type, "tv_type") { type = it }
            OutlinedTextField(
                host, { v -> host = v.filter { it.isDigit() || it == '.' }.take(15) }, Modifier.fillMaxWidth().testTag("tv_host"),
                label = { Text(stringResource(R.string.wifi_ip)) }, singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                textStyle = MaterialTheme.typography.bodyLarge.copy(textDirection = TextDirection.Ltr), shape = MaterialTheme.shapes.medium,
            )
            Secondary(stringResource(R.string.tv_add), Modifier.testTag("tv_add"), enabled = validIp(host)) {
                pending = host
                permitted()
            }
        }
    }
}

internal fun validIp(s: String) = s.split('.').let { p -> p.size == 4 && p.all { (it.toIntOrNull() ?: 256) in 0..255 } }

/** ريموت الواي فاي. الاتصال هنا حقيقي وفي الاتجاهين، فنعرض حالته. */
@Composable
fun TvPanel(vm: TvViewModel, id: String, link: TvLink, haptics: Boolean) {
    val state by vm.state.collectAsStateWithLifecycle()
    val keys by vm.keys.collectAsStateWithLifecycle()
    var denied by rememberSaveable { mutableStateOf(false) }
    val permitted = rememberLocalNetwork { ok ->
        denied = !ok
        if (ok) vm.connect(id)
    }
    LifecycleStartEffect(id, link.host) {
        if (!denied) permitted()
        onStopOrDispose { vm.disconnect() }
    }
    if (denied) {
        ErrorText(stringResource(R.string.tv_permission))
        Secondary(stringResource(R.string.retry), onClick = permitted)
        return
    }
    when (val s = state) {
        TvState.Ready -> Note(stringResource(R.string.tv_ready))
        TvState.Connecting -> {
            Note(stringResource(R.string.tv_connecting))
            LinearProgressIndicator(Modifier.fillMaxWidth())
        }
        TvState.Approve -> Block(Modifier.testTag("tv_approve")) {
            Heading(stringResource(R.string.tv_approve_title))
            Note(stringResource(R.string.tv_approve_body))
            LinearProgressIndicator(Modifier.fillMaxWidth())
        }
        is TvState.EnterCode -> Block {
            var code by rememberSaveable { mutableStateOf("") }
            Heading(stringResource(R.string.tv_code_title))
            if (s.wrong) ErrorText(stringResource(R.string.tv_code_wrong))
            OutlinedTextField(
                code, { v -> code = v.filter { it.digitToIntOrNull(16) != null }.uppercase().take(6) }, Modifier.fillMaxWidth().testTag("tv_code"),
                label = { Text(stringResource(R.string.tv_code)) }, singleLine = true, shape = MaterialTheme.shapes.medium,
                keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Characters, keyboardType = KeyboardType.Password, autoCorrectEnabled = false),
                textStyle = MaterialTheme.typography.headlineSmall.copy(textDirection = TextDirection.Ltr),
            )
            Primary(stringResource(R.string.tv_code_send), Modifier.testTag("tv_code_send"), enabled = code.length == 6) { vm.code(code) }
        }
        is TvState.Failed -> {
            ErrorText(
                stringResource(
                    when (s.error) {
                        TvError.UNREACHABLE -> R.string.tv_unreachable
                        TvError.DENIED -> R.string.tv_refused
                        TvError.CERTIFICATE -> R.string.tv_changed
                        TvError.LOST -> R.string.tv_lost
                    },
                ),
                Modifier.testTag("tv_error"),
            )
            Primary(stringResource(R.string.tv_reconnect), Modifier.testTag("tv_retry")) { vm.connect(id) }
            if (s.error == TvError.CERTIFICATE || s.error == TvError.DENIED) Secondary(stringResource(R.string.tv_pair_again), Modifier.testTag("tv_pair_again")) { vm.pairAgain(id) }
        }
    }
    RemotePad(
        if (state == TvState.Ready) keys else emptySet(), haptics,
        PadActions(tap = vm::press, holdStart = vm::holdStart, holdEnd = vm::holdEnd, missing = {}), hideMissing = state == TvState.Ready,
    )
}
