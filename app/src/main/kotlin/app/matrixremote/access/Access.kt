package app.matrixremote.access

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.Serializable
import androidx.datastore.core.DataStore

/** رد السيرفر، كما في server/src/index.ts. */
@Serializable
data class SessionReply(
    val now: Long,
    val status: String,
    val accessUntil: Long,
    val supportCode: String,
    val minVersion: Int = 0,
    val supportEmail: String = "",
    val subscription: SubscriptionInfo? = null,
)

@Serializable
data class SubscriptionInfo(val basePlan: String = "", val expiresAt: Long = 0, val autoRenew: Boolean = false)

/** المحفوظ على الموبايل. [device] يمنع نسخة احتياطية من موبايل آخر من نقل حالته. */
@Serializable
data class AccessData(
    val device: String = "",
    /** أكبر وقت شافه التطبيق، فترجيع ساعة الموبايل لا يمد المدة. */
    val lastSeen: Long = 0,
    /** ساعة السيرفر ناقص ساعة الموبايل. */
    val clockSkew: Long = 0,
    val server: SessionReply? = null,
    val checkedAt: Long = 0,
    /** Google Play على الموبايل يقول إن الاشتراك موجود. تكفي لو السيرفر لا يرد. */
    val ownedInPlay: Boolean = false,
)

sealed interface Access {
    val canSend: Boolean

    /** نسخة بدون سيرفر، أو موبايل بلا IR: لا اشتراك أصلًا. */
    data object Open : Access { override val canSend = true }
    data class Trial(val leftMs: Long) : Access { override val canSend = true }
    data class Subscribed(val until: Long, val autoRenew: Boolean) : Access { override val canSend = true }
    data class Granted(val until: Long) : Access { override val canSend = true }
    data object Expired : Access { override val canSend = false }

    /** أول فتح: التجربة تبدأ من السيرفر، فمسح بيانات التطبيق لا يبدأ تجربة جديدة. مرة واحدة فقط. */
    data object NeedsInternet : Access { override val canSend = false }
    data object UpdateNeeded : Access { override val canSend = false }

    companion object {
        /** الاشتراك المتجدد قد يتجدد والموبايل بلا إنترنت، فلا نقفله فورًا. */
        const val RENEWAL_GRACE_MS = 3 * 24 * 3_600_000L

        fun time(d: AccessData, now: Long): Long = maxOf(now + d.clockSkew, d.lastSeen)

        fun of(d: AccessData, now: Long, version: Int): Access {
            val t = time(d, now)
            val s = d.server
            if (s != null && s.minVersion > version) return UpdateNeeded
            if (s?.status == "subscribed") {
                val renews = s.subscription?.autoRenew == true
                if (t < s.accessUntil + if (renews) RENEWAL_GRACE_MS else 0) return Subscribed(s.accessUntil, renews)
            }
            if (d.ownedInPlay) return Subscribed(0, true)
            if (s == null) return NeedsInternet
            val until = s.accessUntil
            return when {
                // المنتهي على السيرفر منتهي، حتى لو تاريخ اشتراك موقوف أو مسترد لسه جاي.
                s.status == "expired" || t >= until -> Expired
                s.status == "granted" -> Granted(until)
                else -> Trial(until - t)
            }
        }
    }
}

/** خطة اشتراك كما ترجعها Google Play، بالسعر والعملة الجاهزين للعرض. */
data class Plan(val id: String, val period: String, val price: String)

sealed interface Offers {
    data object Loading : Offers
    data class Ready(val plans: List<Plan>) : Offers

    /** المتجر غير متاح على الموبايل، أو المنتج لم يُنشأ بعد، أو لا يوجد إنترنت. */
    data object Unavailable : Offers
}

data class Owned(val token: String, val acknowledged: Boolean)

sealed interface BuyEvent {
    data class Bought(val purchase: Owned) : BuyEvent
    data object Pending : BuyEvent

    /** الحساب مشترك من قبل، من موبايل آخر مثلًا. */
    data object AlreadyOwned : BuyEvent
    data object Cancelled : BuyEvent
    data object Failed : BuyEvent
}

/** واجهة المتجر، حتى تعمل الاختبارات بمتجر وهمي. */
interface Store {
    val offers: StateFlow<Offers>
    val events: Flow<BuyEvent>
    suspend fun loadOffers()

    /** null لو المتجر لم يرد، وقائمة فارغة لو رد بأن لا شيء مملوك. */
    suspend fun owned(): List<Owned>?
    suspend fun acknowledge(token: String)
    fun buy(activity: android.app.Activity, plan: Plan, account: String)
}

sealed interface ApiResult {
    data class Ok(val reply: SessionReply) : ApiResult

    /** Google رفضت التوكن: شراء مزيف أو قديم. */
    data object InvalidPurchase : ApiResult
    data object Unreachable : ApiResult
}

interface AccessApi {
    suspend fun session(device: String, version: Int): ApiResult
    suspend fun purchase(device: String, version: Int, token: String): ApiResult

    /** نتيجة تجربة ريموت، بلا أي معرّف للجهاز. تُرسل بموافقة المستخدم فقط. */
    suspend fun feedback(kind: String, brand: String, remote: String, worked: Boolean)
}

/** رسالة قصيرة لشاشة الاشتراك. */
enum class BuyNotice { PENDING, FAILED, NOTHING_TO_RESTORE, OFFLINE }

class AccessManager(
    private val data: DataStore<AccessData>,
    private val api: AccessApi?,
    val store: Store,
    private val device: String,
    private val version: Int,
    hasEmitter: Boolean,
    private val scope: CoroutineScope,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    /** بلا سيرفر أو بلا IR لا يوجد ما يُباع: لا تجربة ولا اتصال بالإنترنت. */
    val enforced = api != null && hasEmitter

    private val ticks = flow {
        while (true) {
            emit(Unit)
            delay(TICK_MS)
        }
    }

    /** null حتى تُقرأ الحالة من القرص. */
    val state: StateFlow<Access?> =
        if (!enforced) MutableStateFlow(Access.Open)
        else combine(data.data, ticks) { d, _ -> if (d.device == device) Access.of(d, clock(), version) else null }
            .distinctUntilChanged().stateIn(scope, SharingStarted.Eagerly, null)

    val support: StateFlow<SessionReply?> = data.data.map { d -> d.server.takeIf { d.device == device } }.stateIn(scope, SharingStarted.Eagerly, null)

    private val _notice = MutableStateFlow<BuyNotice?>(null)
    val notice: StateFlow<BuyNotice?> = _notice
    private val _busy = MutableStateFlow(false)
    val busy: StateFlow<Boolean> = _busy
    private val lock = Mutex()

    init {
        if (enforced) {
            scope.launch { begin() }
            scope.launch {
                store.events.collect { e ->
                    when (e) {
                        is BuyEvent.Bought -> { _notice.value = null; sync(e.purchase) }
                        BuyEvent.AlreadyOwned -> restore()
                        BuyEvent.Pending -> _notice.value = BuyNotice.PENDING
                        BuyEvent.Failed -> _notice.value = BuyNotice.FAILED
                        BuyEvent.Cancelled -> _notice.value = null
                    }
                }
            }
        }
    }

    private suspend fun begin() {
        data.updateData { d ->
            val now = clock()
            if (d.device == device) d.copy(lastSeen = maxOf(d.lastSeen, now + d.clockSkew)) else AccessData(device, lastSeen = now)
        }
    }

    fun clearNotice() { _notice.value = null }

    /** مع كل فتح للتطبيق. يتصل بالسيرفر فقط لو مر وقت، أو لو الحالة قد تتغير. */
    fun onOpen() {
        if (!enforced) return
        scope.launch {
            begin()
            val d = data.data.first()
            val fresh = clock() - d.checkedAt in 0 until CHECK_EVERY_MS
            if (d.server == null || !fresh || !Access.of(d, clock(), version).canSend) sync()
        }
    }

    fun restore() {
        scope.launch {
            _notice.value = null
            val before = data.data.first().checkedAt
            sync()
            val d = data.data.first()
            if (!Access.of(d, clock(), version).canSend) {
                _notice.value = if (d.checkedAt == before) BuyNotice.OFFLINE else BuyNotice.NOTHING_TO_RESTORE
            }
        }
    }

    /** يسأل Google Play على الموبايل ثم السيرفر. فشل أي منهما لا يمسح ما نعرفه. */
    suspend fun sync(bought: Owned? = null) = lock.withLock {
        val server = api ?: return@withLock
        _busy.value = true
        try {
            begin()
            // شراء تم دلوقتي ولسه مظهرش في رد المتجر لا يضيع.
            val owned = store.owned().let { all -> if (all.isNullOrEmpty() && bought != null) listOf(bought) else all }
            if (owned != null) data.updateData { it.copy(ownedInPlay = owned.isNotEmpty()) }
            var result = if (owned.isNullOrEmpty()) null else server.purchase(device, version, owned.first().token)
            if (result == ApiResult.InvalidPurchase) data.updateData { it.copy(ownedInPlay = false) }
            // Google ترجع الفلوس لو الشراء لم يُؤكد خلال 3 أيام. السيرفر يؤكده، وهنا الاحتياطي.
            if (result == ApiResult.Unreachable) owned.orEmpty().filter { !it.acknowledged }.forEach { store.acknowledge(it.token) }
            if (result == null || result == ApiResult.InvalidPurchase) result = server.session(device, version)
            if (result is ApiResult.Ok) {
                val r = result.reply
                val now = clock()
                data.updateData { it.copy(server = r, clockSkew = r.now - now, lastSeen = r.now, checkedAt = now) }
            }
        } finally {
            _busy.value = false
        }
    }

    fun buy(activity: android.app.Activity, plan: Plan) {
        _notice.value = null
        store.buy(activity, plan, device)
    }

    private companion object {
        const val TICK_MS = 20_000L
        const val CHECK_EVERY_MS = 6 * 3_600_000L
    }
}
