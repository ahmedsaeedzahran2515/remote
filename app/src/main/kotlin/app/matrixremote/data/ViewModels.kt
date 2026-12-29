package app.matrixremote.data

import android.content.ContentResolver
import android.net.Uri
import android.net.wifi.WifiManager
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.matrixremote.ir.AcBrands
import app.matrixremote.ir.AcProtocol
import app.matrixremote.ir.AcSetup
import app.matrixremote.ir.AcState
import app.matrixremote.ir.Button
import app.matrixremote.ir.ButtonWizard
import app.matrixremote.ir.DeviceKind
import app.matrixremote.ir.ExtraCode
import app.matrixremote.ir.ImportError
import app.matrixremote.ir.ImportResult
import app.matrixremote.ir.Importers
import app.matrixremote.ir.IrCode
import app.matrixremote.ir.IrErrorKind
import app.matrixremote.ir.IrException
import app.matrixremote.ir.Profile
import app.matrixremote.ir.SavedChannel
import app.matrixremote.ir.Scene
import app.matrixremote.wifi.TvException
import app.matrixremote.ir.RemoteSet
import app.matrixremote.ir.ScanEngine
import app.matrixremote.ir.ScanEvent
import app.matrixremote.ir.ScanMode
import app.matrixremote.ir.ScanPhase
import app.matrixremote.ir.ScanRunner
import app.matrixremote.ir.ScanState
import app.matrixremote.ir.WizardState
import app.matrixremote.wifi.GmsClient
import app.matrixremote.wifi.GmsError
import app.matrixremote.wifi.GmsException
import app.matrixremote.wifi.GmsInfo
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.IOException
import java.util.UUID

/** نتيجة استيراد ملف واحد، تعرض للمستخدم كما هي. */
data class ImportReport(val fileName: String, val result: ImportResult)

/** ريموت معروض للتجربة قبل حفظه. */
sealed interface Candidate {
    /** ثابت بين الموبايلات، حتى تتجمع النتائج. */
    val id: String

    data class Remote(val set: RemoteSet) : Candidate { override val id get() = set.id }
    data class Ac(val protocol: AcProtocol) : Candidate { override val id get() = "ac:$protocol" }
}

/** البروفايلات والإعدادات والإرسال من شاشة الريموت. */
class AppViewModel(private val graph: AppGraph) : ViewModel() {
    val hasEmitter: Boolean = graph.transmitter.hasEmitter()
    val carrierRanges: List<IntRange>? get() = graph.transmitter.carrierRanges()
    val log get() = graph.log

    /** null حتى تُقرأ البيانات من القرص. */
    val data: StateFlow<AppData?> = graph.stores.app.data.stateIn(viewModelScope, SharingStarted.Eagerly, null)
    val codes: StateFlow<LoadedCodes?> get() = graph.codes
    val content: StateFlow<AppContent> get() = graph.content.content
    val hasServer: Boolean get() = graph.content.hasServer
    val contentCheckedAt: StateFlow<Long> = graph.content.state.map { it.checkedAt }.stateIn(viewModelScope, SharingStarted.Eagerly, 0L)
    fun syncContent() { viewModelScope.launch { graph.content.sync() } }
    val scan: StateFlow<ScanData?> = graph.stores.scan.data.stateIn(viewModelScope, SharingStarted.Eagerly, null)

    private val _error = MutableStateFlow<IrErrorKind?>(null)
    val error: StateFlow<IrErrorKind?> = _error.asStateFlow()

    private val _reports = MutableStateFlow<List<ImportReport>>(emptyList())
    val reports: StateFlow<List<ImportReport>> = _reports.asStateFlow()

    private var held: Job? = null

    fun clearError() { _error.value = null }
    fun clearReports() { _reports.value = emptyList() }

    fun update(block: (AppData) -> AppData) {
        viewModelScope.launch { graph.stores.app.updateData { block(it) } }
    }

    fun settings(block: (Settings) -> Settings) = update { it.copy(settings = block(it.settings)) }

    fun tap(code: IrCode, carrierHz: Int? = null) {
        viewModelScope.launch { guarded { graph.sender.send(code, carrierHz) } }
    }

    fun holdStart(code: IrCode) {
        held?.cancel()
        held = viewModelScope.launch { guarded { graph.sender.hold(code, data.value?.settings?.fullFrameRepeat == true) } }
    }

    fun holdEnd() {
        held?.cancel()
        held = null
    }

    private suspend fun guarded(block: suspend () -> Unit) = try {
        block()
    } catch (e: IrException) {
        _error.value = e.kind
    }

    fun addProfile(p: Profile) = update { it.copy(profiles = it.profiles + p, activeId = p.id, onboarded = true) }

    fun addReadyS4Plus() {
        viewModelScope.launch {
            val p = withContext(Dispatchers.IO) { graph.readyS4Plus() }.copy(id = newId())
            graph.stores.app.updateData { it.copy(profiles = it.profiles + p, activeId = p.id, onboarded = true, model = p.model) }
        }
    }

    fun changeProfile(id: String, block: (Profile) -> Profile) =
        update { d -> d.copy(profiles = d.profiles.map { if (it.id == id) block(it) else it }) }

    fun deleteProfile(id: String) = update { d ->
        val left = d.profiles.filter { it.id != id }
        val ids = left.map { it.id }.toSet()
        d.copy(profiles = left, scenes = d.scenes.mapNotNull { it.cleaned(ids) }, activeId = if (d.activeId == id) left.firstOrNull()?.id else d.activeId)
    }

    /** [kind] فارغ مع الملفات المستوردة: ملف بأزرار تنقل أو أرقام يُعرض كريموت كامل، وغيره كشبكة أزرار. */
    fun saveSetAsProfile(set: RemoteSet, name: String = set.name, kind: DeviceKind? = null) {
        val buttons = set.entries.mapNotNull { it.button }
        val k = kind ?: if (buttons.any { it == Button.OK || it == Button.MENU || it in Button.digits }) DeviceKind.RECEIVER else DeviceKind.OTHER
        addProfile(Profile.from(set, newId(), name, null, null, k))
    }

    // ---------- التكييف ----------

    private var acPending: Job? = null

    /** يغيّر حالة التكييف ويرسلها. الضغطات السريعة على الحرارة ترسل النتيجة الأخيرة فقط. */
    fun setAc(id: String, change: (AcState) -> AcState) {
        acPending?.cancel()
        acPending = viewModelScope.launch {
            val ac = updateAc(id, change) ?: return@launch
            if (!ac.state.on) return@launch
            delay(AC_SETTLE_MS)
            sendAc(ac.protocol, ac.state, turning = false)
        }
    }

    fun toggleAc(id: String) {
        acPending?.cancel()
        viewModelScope.launch { updateAc(id) { it.copy(on = !it.on) }?.let { sendAc(it.protocol, it.state, turning = true) } }
    }

    fun swingAc(id: String) {
        viewModelScope.launch {
            val ac = graph.stores.app.data.first().profiles.firstOrNull { it.id == id }?.ac ?: return@launch
            ac.protocol.swingPress(ac.state)?.let { s -> guarded { graph.sender.send(s, "${ac.protocol} swing") } }
        }
    }

    fun tryAc(protocol: AcProtocol, state: AcState) {
        viewModelScope.launch { sendAc(protocol, state, turning = true) }
    }

    fun saveAc(protocol: AcProtocol, name: String, on: Boolean) =
        addProfile(Profile(newId(), name, protocol.label, AC_SOURCE, "", kind = DeviceKind.AC, ac = AcSetup(protocol, AcState(on = on))))

    private suspend fun updateAc(id: String, change: (AcState) -> AcState): AcSetup? = graph.updateAc(id, change)?.second

    private suspend fun sendAc(protocol: AcProtocol, state: AcState, turning: Boolean) = guarded { graph.sendAc(protocol, state, turning) }

    // ---------- الاختصارات والقنوات ----------

    private var sequence: Job? = null
    private val _running = MutableStateFlow<String?>(null)

    /** الاختصار الذي يعمل الآن. */
    val running: StateFlow<String?> = _running.asStateFlow()
    private val _tvFailed = MutableStateFlow(false)
    val tvFailed: StateFlow<Boolean> = _tvFailed.asStateFlow()

    fun clearTvFailed() { _tvFailed.value = false }

    /** ضغطة ثانية على نفس الاختصار توقفه. */
    fun runScene(scene: Scene) {
        val stop = _running.value == scene.id
        sequence?.cancel()
        if (stop) return
        sequence = viewModelScope.launch {
            _running.value = scene.id
            _tvFailed.value = false
            try {
                guarded { graph.runScene(scene) }
            } catch (_: TvException) {
                _tvFailed.value = true
            } finally {
                if (_running.value == scene.id) _running.value = null
            }
        }
    }

    fun saveScene(scene: Scene) = update { d ->
        val clean = scene.cleaned(d.profiles.map { it.id }.toSet()) ?: return@update d
        d.copy(scenes = if (d.scenes.any { it.id == clean.id }) d.scenes.map { if (it.id == clean.id) clean else it } else d.scenes + clean)
    }

    fun deleteScene(id: String) = update { d -> d.copy(scenes = d.scenes.filter { it.id != id }) }

    fun tune(p: Profile, channel: SavedChannel) {
        sequence?.cancel()
        sequence = viewModelScope.launch {
            guarded {
                for (b in channel.buttons) {
                    graph.press(p, b)
                    delay(AppGraph.STEP_GAP_MS)
                }
            }
        }
    }

    // ---------- المكتبة ----------

    val canShareResults: Boolean get() = graph.canShareResults
    fun shareResult(kind: DeviceKind, brand: String, c: Candidate, worked: Boolean) = graph.shareResult(kind, brand, c.id, worked)

    /** ما يُجرَّب لماركة: أنواع التكييف المعروفة لها، ثم ريموتات المكتبة، ثم باقي أنواع التكييف. */
    suspend fun candidates(kind: DeviceKind, brand: String): List<Candidate> {
        val sets = remotes(kind, brand).map(Candidate::Remote)
        if (kind != DeviceKind.AC) return sets
        val first = graph.content.current().acProtocols(brand)
        val ac = AcBrands.protocols(brand, first).map(Candidate::Ac)
        val known = AcBrands.knownCount(brand, first)
        return ac.take(known) + sets + ac.drop(known)
    }

    suspend fun brands(kind: DeviceKind): List<String> = withContext(Dispatchers.IO) { graph.brands(kind) }
    suspend fun remotes(kind: DeviceKind, brand: String): List<RemoteSet> = withContext(Dispatchers.IO) { graph.remotes(kind, brand) }

    // ---------- الاستيراد ----------

    fun importText(text: String, name: String) {
        viewModelScope.launch { absorb(listOf(withContext(Dispatchers.Default) { ImportReport(name, Importers.import(text, name)) })) }
    }

    fun importFiles(resolver: ContentResolver, uris: List<Uri>) {
        viewModelScope.launch {
            absorb(
                withContext(Dispatchers.IO) {
                    uris.take(MAX_FILES).map { uri ->
                        val name = displayName(resolver, uri)
                        ImportReport(name, readText(resolver, uri)?.let { Importers.import(it, name) } ?: ImportResult.Failure(ImportError.CORRUPT))
                    }
                },
            )
        }
    }

    private suspend fun absorb(reports: List<ImportReport>) {
        val sets = reports.mapNotNull { it.result as? ImportResult.Success }.flatMap { it.sets }
        // الأكواد المستوردة تدخل المستوى 2 من البحث أيضًا.
        if (sets.isNotEmpty()) {
            graph.stores.imports.updateData { old -> (old.filter { o -> sets.none { it.id == o.id } } + sets).takeLast(MAX_IMPORTED) }
        }
        for (r in reports) (r.result as? ImportResult.ProfileSuccess)?.let { addProfile(it.profile.copy(id = newId())) }
        for (r in reports) (r.result as? ImportResult.BackupSuccess)?.let { b ->
            graph.stores.app.updateData { d ->
                val (profiles, scenes) = b.backup.mergeInto(d.profiles, ::newId)
                d.copy(
                    profiles = d.profiles + profiles, activeId = d.activeId ?: profiles.firstOrNull()?.id, onboarded = true,
                    scenes = d.scenes + scenes.filter { s -> d.scenes.none { it.name == s.name && it.steps == s.steps } },
                )
            }
        }
        _reports.value = reports
    }

    private fun displayName(resolver: ContentResolver, uri: Uri): String = runCatching {
        resolver.query(uri, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME), null, null, null)?.use {
            if (it.moveToFirst()) it.getString(0) else null
        }
    }.getOrNull() ?: uri.lastPathSegment ?: "file"

    /** يقرأ حتى الحد الأقصى فقط، فالملف الضخم لا يملأ الذاكرة. */
    private fun readText(resolver: ContentResolver, uri: Uri): String? = try {
        resolver.openInputStream(uri)?.use { stream ->
            val buffer = CharArray(8192)
            val out = StringBuilder()
            val reader = stream.reader()
            while (out.length <= Importers.MAX_CHARS) {
                val n = reader.read(buffer)
                if (n < 0) break
                out.appendRange(buffer, 0, n)
            }
            out.toString()
        }
    } catch (_: IOException) {
        null
    } catch (_: SecurityException) {
        null
    }

    companion object {
        private const val AC_SETTLE_MS = 350L
        private const val AC_SOURCE = "ac"
        private const val MAX_FILES = 50
        private const val MAX_IMPORTED = 300
        fun newId(): String = UUID.randomUUID().toString()
    }
}

data class ScanUi(val state: ScanState, val codes: LoadedCodes, val running: Boolean, val msPerCode: Double)

class ScanViewModel(private val graph: AppGraph) : ViewModel() {
    val hasEmitter: Boolean = graph.transmitter.hasEmitter()
    private val runner = MutableStateFlow<ScanRunner?>(null)

    /** مكان البحث ومعه نوع الجهاز الذي يخصه. */
    private val idle = MutableStateFlow<Pair<DeviceKind, ScanState>?>(null)
    private val places = mutableMapOf<DeviceKind, ScanState>()
    private val speed = MutableStateFlow(ScanRunner.DEFAULT_MS_PER_CODE)
    private var job: Job? = null

    @OptIn(ExperimentalCoroutinesApi::class)
    val ui: StateFlow<ScanUi?> = runner.flatMapLatest { r ->
        if (r == null) combine(idle, graph.codes, speed) { s, c, ms -> if (s != null && s.first == c?.kind) ScanUi(s.second, c, false, ms) else null }
        else combine(r.state, graph.codes, r.msPerCode) { s, c, ms -> c?.let { ScanUi(s, it, true, ms) } }
    }.stateIn(viewModelScope, SharingStarted.Eagerly, null)

    init {
        viewModelScope.launch {
            val saved = graph.stores.scan.data.first()
            speed.value = saved.msPerCode
            // تتغير الخطة مع نوع الجهاز أو مع استيراد أكواد جديدة، فنعيد ضبط الحالة عليها.
            graph.codes.filterNotNull().collect { codes ->
                if (runner.value == null) {
                    val engine = ScanEngine(codes.plan)
                    setPlace(codes.kind, (places[codes.kind] ?: saved.stateOf(codes.kind))?.let(engine::restore) ?: engine.initial(ScanMode.FAST))
                }
            }
        }
    }

    private fun setPlace(kind: DeviceKind, s: ScanState) {
        places[kind] = s
        idle.value = kind to s
    }

    /** ينقل البحث لنوع جهاز آخر. مكان البحث في كل نوع محفوظ لوحده. */
    fun open(kind: DeviceKind) {
        if (graph.scanKind.value == kind) return
        stop()
        graph.scanKind.value = kind
    }

    /** يبدأ بحثًا جديدًا من [level]. */
    fun startFresh(level: Int, mode: ScanMode, carrierHz: Int?) {
        val codes = graph.codes.value ?: return
        stop()
        val old = places[codes.kind]
        if (old != null && old.position > 0) remember(old, codes, "stopped")
        launchWith(codes, ScanEngine(codes.plan).initial(mode, carrierHz, level))
    }

    fun resume() {
        val codes = graph.codes.value ?: return
        val s = places[codes.kind] ?: return
        if (job?.isActive == true) return
        launchWith(codes, ScanEngine(codes.plan).restore(s))
    }

    private fun launchWith(codes: LoadedCodes, state: ScanState) {
        val r = ScanRunner(
            ScanEngine(codes.plan), state,
            send = { c, hz -> graph.sender.send(c, hz) },
            persist = { s ->
                graph.stores.scan.updateData { it.with(codes.kind, s).copy(msPerCode = runner.value?.msPerCode?.value ?: it.msPerCode) }
                if (s.phase == ScanPhase.Exhausted) remember(s, codes, "exhausted")
                if (s.phase is ScanPhase.Found) remember(s, codes, "found")
            },
        )
        runner.value = r
        job = viewModelScope.launch { r.run() }
        r.submit(ScanEvent.Start)
    }

    fun submit(e: ScanEvent) {
        runner.value?.submit(e)
    }

    /** يوقف الإرسال فورًا ويحفظ الموضع. آمن لو لا يوجد بحث. */
    fun stop() {
        val r = runner.value ?: return
        job?.cancel()
        job = null
        val codes = graph.codes.value ?: return
        val s = ScanEngine(codes.plan).suspend(r.state.value)
        speed.value = r.msPerCode.value
        setPlace(codes.kind, s)
        runner.value = null
        // scope التطبيق حتى يكتمل الحفظ لو أُغلقت الشاشة.
        graph.scope.launch { graph.stores.scan.updateData { it.with(codes.kind, s).copy(msPerCode = speed.value) } }
    }

    private fun remember(s: ScanState, codes: LoadedCodes, outcome: String) {
        val entry = ScanSummary(
            System.currentTimeMillis(), s.carrierHz ?: app.matrixremote.ir.Nec.CARRIER_HZ,
            codes.plan.levelAt(s.position).number, s.position, outcome,
        )
        graph.scope.launch {
            graph.stores.scan.updateData { d ->
                val last = d.history.lastOrNull()
                if (last?.outcome == outcome && last.position == s.position && last.carrierHz == entry.carrierHz) d
                else d.copy(history = (d.history + entry).takeLast(20))
            }
        }
    }

    /** بعد حفظ بروفايل: البحث انتهى، والبحث التالي يبدأ من أول. */
    fun finish() {
        stop()
        val codes = graph.codes.value ?: return
        val s = ScanEngine(codes.plan).initial(ScanMode.FAST)
        setPlace(codes.kind, s)
        graph.scope.launch { graph.stores.scan.updateData { it.with(codes.kind, s) } }
    }

    override fun onCleared() = stop()

    companion object {
        /** بروفايل من مجموعة اختارها المستخدم، أو بروفايل فيه الكود المكتشف فقط. */
        fun profileFor(set: RemoteSet?, found: IrCode, foundButton: Button?, name: String, model: String?, extraName: String, kind: DeviceKind): Profile {
            val address = (found as? IrCode.Nec)?.address
            val base = if (set != null) {
                Profile.from(set, AppViewModel.newId(), name, model, address, kind)
            } else {
                Profile(AppViewModel.newId(), name, model, extraName, "", address = address, kind = kind)
            }
            val known = base.buttons.values + base.extras.map { it.code }
            return when {
                foundButton != null -> base.copy(buttons = base.buttons + (foundButton to found))
                found in known -> base
                else -> base.copy(extras = base.extras + ExtraCode(extraName, found))
            }
        }
    }
}

/** معالج الأزرار فوق بروفايل محفوظ. كل خطوة تُحفظ فورًا. */
class WizardViewModel(private val graph: AppGraph, private val profileId: String) : ViewModel() {
    val profile: StateFlow<Profile?> = combine(graph.stores.app.data, flowOf(profileId)) { d, id -> d.profiles.firstOrNull { it.id == id } }
        .stateIn(viewModelScope, SharingStarted.Eagerly, null)
    private val _codes = MutableStateFlow<LoadedCodes?>(null)
    val codes: StateFlow<LoadedCodes?> = _codes.asStateFlow()

    private val _error = MutableStateFlow<IrErrorKind?>(null)
    val error: StateFlow<IrErrorKind?> = _error.asStateFlow()

    init {
        viewModelScope.launch {
            val loaded = graph.codesFor(profile.filterNotNull().first().kind)
            _codes.value = loaded
            val db = loaded.db
            edit { p ->
                val address = p.wizardAddress
                if (p.wizard != null || address == null) p
                else p.copy(address = address, wizard = ButtonWizard.start(db, address, p.buttons.values + p.extras.map { it.code }))
            }
        }
    }

    fun send() {
        val p = profile.value ?: return
        val w = p.wizard ?: return
        val address = p.wizardAddress ?: return
        val command = w.current ?: return
        if (w.needsPowerApproval) return
        viewModelScope.launch {
            try {
                graph.sender.send(IrCode.Nec(address, command))
                _error.value = null
            } catch (e: IrException) {
                _error.value = e.kind
            }
        }
    }

    fun step(block: (WizardState) -> WizardState) {
        viewModelScope.launch { edit { p -> p.copy(wizard = p.wizard?.let(block)) } }
    }

    /** يعيد القائمة من أولها مع الاحتفاظ بما تم تسميته. */
    fun restart() {
        viewModelScope.launch {
            val db = codes.filterNotNull().first().db
            edit { p ->
                val address = p.wizardAddress ?: return@edit p
                val buttons = p.allButtons
                p.copy(buttons = buttons, wizard = ButtonWizard.start(db, address, buttons.values + p.extras.map { it.code }))
            }
        }
    }

    private suspend fun edit(block: (Profile) -> Profile) {
        graph.stores.app.updateData { d -> d.copy(profiles = d.profiles.map { if (it.id == profileId) block(it) else it }) }
    }
}

sealed interface WifiUi {
    data object Idle : WifiUi
    data object Searching : WifiUi
    data class Connecting(val host: String) : WifiUi
    data class Connected(val host: String, val info: GmsInfo) : WifiUi
    data class Failed(val error: GmsError) : WifiUi
}

class WifiViewModel(private val graph: AppGraph) : ViewModel() {
    private val _ui = MutableStateFlow<WifiUi>(WifiUi.Idle)
    val ui: StateFlow<WifiUi> = _ui.asStateFlow()
    private val _found = MutableStateFlow<Map<String, GmsInfo>>(emptyMap())
    val found: StateFlow<Map<String, GmsInfo>> = _found.asStateFlow()
    private var client: GmsClient? = null
    private var job: Job? = null

    fun search() = run(WifiUi.Searching) {
        _found.value = emptyMap()
        val spec = withContext(Dispatchers.IO) { graph.matrix.wifi }
        val wifi = graph.context.applicationContext.getSystemService(android.content.Context.WIFI_SERVICE) as? WifiManager
        val lock = wifi?.createMulticastLock("matrix-remote-discovery")
        try {
            lock?.acquire()
            GmsClient.discover(spec.discoveryUdp, 15_000) { host, info -> _found.update { it + (host to info) } }
        } finally {
            if (lock?.isHeld == true) lock.release()
        }
        _ui.value = WifiUi.Idle
    }

    fun connect(host: String) = run(WifiUi.Connecting(host)) {
        val spec = withContext(Dispatchers.IO) { graph.matrix.wifi }
        val c = GmsClient(spec)
        client = c
        c.run(host) { _ui.value = WifiUi.Connected(host, it) }
    }

    fun press(button: Button) {
        viewModelScope.launch {
            try {
                client?.press(button)
            } catch (e: GmsException) {
                stop()
                _ui.value = WifiUi.Failed(e.error)
            }
        }
    }

    fun stop() {
        job?.cancel()
        client = null
        _ui.value = WifiUi.Idle
    }

    private fun run(start: WifiUi, block: suspend () -> Unit) {
        job?.cancel()
        _ui.value = start
        job = viewModelScope.launch {
            try {
                block()
            } catch (e: CancellationException) {
                throw e
            } catch (e: GmsException) {
                _ui.value = WifiUi.Failed(e.error)
            } catch (_: IOException) {
                _ui.value = WifiUi.Failed(GmsError.UNREACHABLE)
            } catch (_: SecurityException) {
                _ui.value = WifiUi.Failed(GmsError.UNREACHABLE)
            }
        }
    }
}
