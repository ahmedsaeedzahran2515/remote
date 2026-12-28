package app.matrixremote.data

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.matrixremote.ir.Button
import app.matrixremote.ir.DeviceKind
import app.matrixremote.ir.Profile
import app.matrixremote.ir.TvLink
import app.matrixremote.wifi.TvClient
import app.matrixremote.wifi.TvError
import app.matrixremote.wifi.TvException
import app.matrixremote.wifi.TvFound
import app.matrixremote.wifi.TvState
import app.matrixremote.wifi.discoverTvs
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/** تلفزيون واحد على الواي فاي. الاتصال مفتوح فقط والشاشة ظاهرة. */
class TvViewModel(private val graph: AppGraph) : ViewModel() {
    private val _state = MutableStateFlow<TvState>(TvState.Connecting)
    val state: StateFlow<TvState> = _state.asStateFlow()
    private val _keys = MutableStateFlow<Set<Button>>(emptySet())
    val keys: StateFlow<Set<Button>> = _keys.asStateFlow()

    private val _found = MutableStateFlow<List<TvFound>>(emptyList())
    val found: StateFlow<List<TvFound>> = _found.asStateFlow()
    private val _searching = MutableStateFlow(false)
    val searching: StateFlow<Boolean> = _searching.asStateFlow()

    private var client: TvClient? = null
    private var job: Job? = null
    private var held: Job? = null
    private var search: Job? = null

    fun search() {
        search?.cancel()
        _found.value = emptyList()
        search = viewModelScope.launch {
            _searching.value = true
            try {
                withTimeoutOrNull(SEARCH_MS) { graph.tvs(graph.context).collect { t -> _found.update { l -> l.filter { it.host != t.host || it.type != t.type } + t } } }
            } finally {
                _searching.value = false
            }
        }
    }

    fun stopSearch() { search?.cancel() }

    fun add(t: TvFound) {
        stopSearch()
        viewModelScope.launch {
            val p = Profile(AppViewModel.newId(), t.name, source = "wifi", confidence = "", kind = DeviceKind.TV, tv = TvLink(t.type, t.host))
            graph.stores.app.updateData { it.copy(profiles = it.profiles + p, activeId = p.id, onboarded = true) }
        }
    }

    fun connect(id: String) {
        disconnect()
        _state.value = TvState.Connecting
        job = viewModelScope.launch {
            var drops = 0
            while (true) {
                val link = graph.stores.app.data.first().profiles.firstOrNull { it.id == id }?.tv ?: return@launch
                val c = graph.tvClient(link)
                client = c
                _keys.value = c.keys
                var wasReady = false
                val error = try {
                    c.run({ if (it == TvState.Ready) { wasReady = true; drops = 0 }; _state.value = it }) { new ->
                        if (new != link) graph.saveTv(id, new)
                    }
                } catch (e: TvException) {
                    e.error
                } catch (_: SecurityException) {
                    TvError.UNREACHABLE
                }
                // شبكة الواي فاي تقطع لحظات. نعيد الاتصال بهدوء مرتين قبل ما نزعج المستخدم.
                if (error != TvError.LOST || (!wasReady && drops == 0) || ++drops > 2) {
                    _state.value = TvState.Failed(error)
                    return@launch
                }
                _state.value = TvState.Connecting
                delay(700)
            }
        }
    }

    fun disconnect() {
        holdEnd()
        job?.cancel()
        client = null
    }

    fun code(text: String) { client?.code(text.trim().lowercase()) }

    /** ينسى الإقران القديم ويبدأ من جديد، بعد ضغطة صريحة. */
    fun pairAgain(id: String) {
        viewModelScope.launch {
            graph.stores.app.updateData { d -> d.copy(profiles = d.profiles.map { if (it.id == id) it.copy(tv = it.tv?.unpaired()) else it }) }
            connect(id)
        }
    }

    fun press(b: Button) {
        val c = client ?: return
        // فشل الإرسال يعني انقطاعًا، وconnect يلاحظه من ناحيته ويعيد الاتصال.
        viewModelScope.launch { try { c.press(b) } catch (_: TvException) { } }
    }

    fun holdStart(b: Button) {
        held?.cancel()
        held = viewModelScope.launch {
            while (true) {
                press(b)
                delay(REPEAT_MS)
            }
        }
    }

    fun holdEnd() { held?.cancel() }

    private companion object {
        const val SEARCH_MS = 12_000L
        const val REPEAT_MS = 180L
    }
}
