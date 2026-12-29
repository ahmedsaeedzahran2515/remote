package app.matrixremote.data

import android.content.Context
import android.os.Build
import android.os.SystemClock
import app.matrixremote.BuildConfig
import app.matrixremote.access.AccessApi
import app.matrixremote.access.AccessManager
import app.matrixremote.access.HttpAccessApi
import app.matrixremote.access.PlayStore
import app.matrixremote.access.Store
import app.matrixremote.access.deviceId
import app.matrixremote.ir.AcBrands
import app.matrixremote.ir.AcProtocol
import app.matrixremote.ir.AcSetup
import app.matrixremote.ir.AcState
import app.matrixremote.ir.Button
import app.matrixremote.ir.CodeDatabase
import app.matrixremote.ir.CodeEntry
import app.matrixremote.ir.DeviceKind
import app.matrixremote.ir.DeviceLibrary
import app.matrixremote.ir.ImportResult
import app.matrixremote.ir.Importers
import app.matrixremote.ir.IrSender
import app.matrixremote.ir.IrTransmitter
import app.matrixremote.ir.MatrixFile
import app.matrixremote.ir.Profile
import app.matrixremote.ir.RemoteSet
import app.matrixremote.ir.SatelliteFile
import app.matrixremote.ir.ScanPlan
import app.matrixremote.ir.Scene
import app.matrixremote.ir.SentRecord
import app.matrixremote.ir.TvLink
import app.matrixremote.ir.TvType
import app.matrixremote.wifi.TvClient
import app.matrixremote.wifi.TvError
import app.matrixremote.wifi.TvException
import app.matrixremote.wifi.TvFound
import app.matrixremote.wifi.TvIdentity
import app.matrixremote.wifi.TvState
import app.matrixremote.wifi.discoverTvs
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/** قاعدة أكواد وخطة بحث لنوع جهاز واحد. */
class LoadedCodes(val kind: DeviceKind, val db: CodeDatabase, val plan: ScanPlan)

/**
 * null: التطبيق يعمل بلا سيرفر، فلا تجربة ولا اشتراك ولا محتوى جديد.
 * مكتبة TLS في أندرويد 7.0 ترفض شهادة workers.dev (مُجرَّب على emulator)، ولو طلبنا السيرفر هناك يظل التطبيق مقفولًا للأبد.
 */
fun serverBase(base: String = BuildConfig.API_BASE, sdk: Int = Build.VERSION.SDK_INT): String? = base.takeIf { it.isNotEmpty() && sdk > Build.VERSION_CODES.N }

class AppGraph(
    val context: Context, val transmitter: IrTransmitter, storeDir: String = "datastore",
    private val api: AccessApi? = serverBase()?.let(::HttpAccessApi),
    store: Store = PlayStore(context), clock: () -> Long = System::currentTimeMillis,
    val tvs: (Context) -> Flow<TvFound> = ::discoverTvs,
    private val tvFactory: (TvLink, TvIdentity) -> TvClient = TvClient::of,
    contentApi: ContentApi? = serverBase()?.let(::HttpContentApi),
    /** النسخة التجريبية مفتوحة: تأخذ المحتوى من السيرفر، ولا تبدأ تجربة ولا تسجل الجهاز. */
    paid: Boolean = true,
) {
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    val stores = Stores(context, scope, storeDir)
    val access = AccessManager(stores.access, api.takeIf { paid }, store, deviceId(context), BuildConfig.VERSION_CODE, transmitter.hasEmitter(), scope, clock)

    val content = ContentManager(stores.content, stores.library, contentApi, scope, BuildConfig.VERSION_CODE, clock)

    /** المفتاح يُنشأ عند أول تلفزيون أندرويد فقط، لأن إنشاءه بطيء. */
    suspend fun tvClient(link: TvLink): TvClient {
        val identity = if (link.type != TvType.ANDROID) TvIdentity() else withContext(Dispatchers.Default) {
            stores.tvIdentity.updateData { if (it.isEmpty) TvIdentity.create() else it }
        }
        return tvFactory(link, identity)
    }

    fun saveTv(id: String, link: TvLink) {
        scope.launch { stores.app.updateData { d -> d.copy(profiles = d.profiles.map { if (it.id == id && it.tv != null) it.copy(tv = link) else it }) } }
    }

    val canShareResults: Boolean get() = api != null && content.content.value.shareResults

    /** لا يرسل شيئًا إلا لو المستخدم وافق من الإعدادات أو شاشة التجربة. */
    fun shareResult(kind: DeviceKind, brand: String, remote: String, worked: Boolean) {
        val server = api ?: return
        scope.launch { if (stores.app.data.first().settings.shareResults) server.feedback(kind.name, brand, remote, worked) }
    }

    // ---------- أوامر من أي مكان: الشاشة، الاختصارات، الـ widget ----------

    /** يغيّر حالة التكييف المحفوظة ويرجع القديمة والجديدة. لا يُلغى، حتى لا تضيع ضغطة من ضغطتين متتاليتين. */
    suspend fun updateAc(id: String, change: (AcState) -> AcState): Pair<AcSetup, AcSetup>? = withContext(NonCancellable) {
        var old: AcSetup? = null
        val new = stores.app.updateData { d ->
            d.copy(profiles = d.profiles.map { p ->
                val ac = p.ac
                if (p.id != id || ac == null) p else p.copy(ac = ac.copy(state = ac.protocol.clamp(change(ac.state)))).also { old = ac }
            })
        }.profiles.firstOrNull { it.id == id }?.ac
        old?.let { o -> new?.let { o to it } }
    }

    suspend fun sendAc(protocol: AcProtocol, state: AcState, turning: Boolean) = sender.send(protocol.encode(state, turning), "$protocol $state")

    suspend fun press(p: Profile, button: Button) {
        val tv = p.tv
        if (tv != null) pressTv(p.id, tv, button) else p.allButtons[button]?.let { sender.send(it) }
    }

    /** اتصال قصير لزر واحد، لتلفزيون سبق إقرانه. لا يطلب إقرانًا من الخلفية. */
    private suspend fun pressTv(id: String, link: TvLink, button: Button) {
        if (link.token.isEmpty()) throw TvException(TvError.DENIED)
        val client = tvClient(link)
        withTimeoutOrNull(TV_PRESS_MS) {
            coroutineScope {
                val ready = CompletableDeferred<Unit>()
                val connection = launch {
                    try {
                        client.run({ s ->
                            when (s) {
                                TvState.Ready -> ready.complete(Unit)
                                TvState.Approve, is TvState.EnterCode -> ready.completeExceptionally(TvException(TvError.DENIED))
                                else -> Unit
                            }
                        }) { if (it != link) saveTv(id, it) }
                    } catch (e: TvException) {
                        ready.completeExceptionally(e)
                    }
                }
                try {
                    ready.await()
                    client.press(button)
                    // إغلاق الاتصال فورًا قد يسبق وصول الأمر.
                    delay(TV_FLUSH_MS)
                } finally {
                    connection.cancel()
                }
            }
        } ?: throw TvException(TvError.UNREACHABLE)
    }

    suspend fun runScene(scene: Scene) {
        for (s in scene.steps) {
            val profile = stores.app.data.first().profiles.firstOrNull { it.id == s.profileId }
            val wait = s.waitSec
            when {
                wait != null -> delay(wait * 1000L)
                profile == null -> continue
                s.acOn != null -> updateAc(profile.id) { it.copy(on = s.acOn!!) }?.let { (old, new) ->
                    // نوع زره يعكس الحالة: لو هو عليها أصلًا، الإرسال هيقلبها.
                    sendAc(new.protocol, new.state, turning = !new.protocol.powerToggles || old.state.on != new.state.on)
                }
                else -> press(profile, s.button ?: continue)
            }
            delay(STEP_GAP_MS)
        }
    }

    private val _log = MutableStateFlow<List<SentRecord>>(emptyList())

    /** آخر ما أُرسل، للتشخيص فقط. يبقى في الذاكرة. */
    val log: StateFlow<List<SentRecord>> = _log.asStateFlow()

    val sender = IrSender(
        transmitter,
        Dispatchers.IO.limitedParallelism(1),
        SystemClock::elapsedRealtime,
        onSent = { r -> _log.update { (it + r).takeLast(LOG_SIZE) } },
    )

    private val bundled by lazy {
        MatrixFile.parse(asset("matrix_ir_codes.json")) to SatelliteFile.parse(asset("satellite_db.json"))
    }

    val matrix: MatrixFile by lazy { bundled.first }

    /** تُقرأ عند أول استخدام، بعيدًا عن الـ main thread. */
    val library: DeviceLibrary by lazy { DeviceLibrary.parse(asset("device_library.json")) }

    private var merged: Pair<List<Any>, DeviceLibrary>? = null

    /** المكتبة المضمّنة ومعها ما أضافه السيرفر أو أخفاه. */
    suspend fun devices(): DeviceLibrary {
        val hidden = content.current().hidden
        val server = content.remotes()
        return synchronized(this) {
            val key = listOf(hidden, server.revision)
            merged?.takeIf { it.first == key }?.second
                ?: library.with(server.remotes.mapNotNull { it.toLibrary() }, hidden).also { merged = key to it }
        }
    }

    private val s4Plus by lazy {
        val p = readyS4Plus()
        RemoteSet("s4plus", p.name, p.source, "", "", p.buttons.map { (b, c) -> CodeEntry(b.key, b, c) })
    }

    /** نوع الجهاز الذي يخصه البحث الحالي. */
    val scanKind = MutableStateFlow(DeviceKind.RECEIVER)

    /** null حتى يكتمل التحميل. يعاد بناؤه عند استيراد أكواد جديدة. */
    val codes: StateFlow<LoadedCodes?> = combine(stores.imports.data, scanKind) { imported, kind -> load(kind, imported) }
        .stateIn(scope, SharingStarted.Eagerly, null)

    private suspend fun load(kind: DeviceKind, own: List<RemoteSet>): LoadedCodes {
        val devices = devices()
        if (kind == DeviceKind.RECEIVER) {
            val imported = own + content.remotes().remotes.mapNotNull { r -> r.toLibrary()?.takeIf { it.kind == kind } }.map(devices::setOf)
            val db = CodeDatabase(bundled.first, bundled.second, imported, verified = listOf(s4Plus))
            return LoadedCodes(kind, db, ScanPlan.build(db))
        }
        val sets = devices.sets(kind)
        val db = CodeDatabase(bundled.first, bundled.second, own, device = sets)
        return LoadedCodes(kind, db, ScanPlan.buildFor(kind, db, sets, own))
    }

    /** قاعدة نوع معين حتى لو البحث الحالي لنوع آخر. */
    suspend fun codesFor(kind: DeviceKind): LoadedCodes =
        codes.filterNotNull().first().takeIf { it.kind == kind } ?: withContext(Dispatchers.Default) { load(kind, stores.imports.data.first()) }

    /** ماركات نوع معين. الريسيفر يجمع المكتبة مع ملف ماتريكس. */
    suspend fun brands(kind: DeviceKind): List<String> {
        val c = content.current()
        val own = when (kind) {
            DeviceKind.RECEIVER -> matrix.remotes.map { it.brand }
            DeviceKind.AC -> AcBrands.brands + c.ac.map { it.brand }
            else -> emptyList()
        }
        return c.sorted(kind, (own + devices().brands(kind)).distinctBy { it.lowercase() }.sortedWith(compareBy({ it == "Other" }, { it.lowercase() })))
    }

    suspend fun remotes(kind: DeviceKind, brand: String): List<RemoteSet> {
        val own = if (kind == DeviceKind.RECEIVER) matrix.remotes.filter { it.brand.equals(brand, true) }.map(CodeDatabase::toSet) else emptyList()
        val devices = devices()
        return own + devices.brands(kind).filter { it.equals(brand, true) }.flatMap { devices.sets(kind, it) }
    }

    /** الريموت الجاهز لـ S4+. يُقرأ بنفس كود الاستيراد وفحوصاته. */
    fun readyS4Plus(): Profile =
        (Importers.import(asset("s4plus_remote.json"), "s4plus_remote.json") as ImportResult.ProfileSuccess).profile

    private fun asset(name: String) = context.assets.open(name).bufferedReader().use { it.readText() }

    companion object {
        /** بين أمرين متتاليين، حتى يلحق الجهاز. */
        const val STEP_GAP_MS = 300L

        const val LOG_SIZE = 50
        const val TV_PRESS_MS = 8_000L
        const val TV_FLUSH_MS = 150L
    }
}
