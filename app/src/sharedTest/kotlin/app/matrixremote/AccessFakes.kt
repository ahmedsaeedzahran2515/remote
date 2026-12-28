package app.matrixremote

import android.app.Activity
import app.matrixremote.access.AccessApi
import app.matrixremote.access.ApiResult
import app.matrixremote.access.BuyEvent
import app.matrixremote.access.Offers
import app.matrixremote.access.Owned
import app.matrixremote.access.Plan
import app.matrixremote.access.SessionReply
import app.matrixremote.access.Store
import app.matrixremote.access.SubscriptionInfo
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow

const val HOUR = 3_600_000L

class FakeStore(var has: List<Owned>? = emptyList(), plans: List<Plan> = listOf(Plan("monthly", "P1M", "EGP 49.99"), Plan("yearly", "P1Y", "EGP 399.99"))) : Store {
    override val offers = MutableStateFlow<Offers>(if (plans.isEmpty()) Offers.Unavailable else Offers.Ready(plans))
    override val events = MutableSharedFlow<BuyEvent>(extraBufferCapacity = 4)
    val acknowledged = mutableListOf<String>()
    val bought = mutableListOf<String>()
    override suspend fun loadOffers() = Unit
    override suspend fun owned() = has
    override suspend fun acknowledge(token: String) { acknowledged += token }
    override fun buy(activity: Activity, plan: Plan, account: String) {
        bought += plan.id
        has = listOf(Owned("token", false))
        events.tryEmit(BuyEvent.Bought(has!!.first()))
    }
}

/** سيرفر وهمي بنفس قواعد السيرفر الحقيقي: التجربة من أول تسجيل، والتوكن الصحيح يفتح شهرًا. */
class FakeApi(val clock: () -> Long) : AccessApi {
    var online = true
    var trialEnds: Long? = null
    var minVersion = 0
    var validTokens = setOf("token")
    var subscribedUntil: Long? = null
    val calls = mutableListOf<String>()
    val results = java.util.concurrent.CopyOnWriteArrayList<String>()
    override suspend fun feedback(kind: String, brand: String, remote: String, worked: Boolean) { results += "$kind $brand $remote $worked" }

    private fun reply(): SessionReply {
        val now = clock()
        val ends = trialEnds ?: (now + 24 * HOUR).also { trialEnds = it }
        val sub = subscribedUntil?.takeIf { it > now }
        return SessionReply(now, if (sub != null) "subscribed" else if (now < ends) "trial" else "expired", sub ?: ends, "ABCD-2345", minVersion, "", sub?.let { SubscriptionInfo("monthly", it, true) })
    }

    override suspend fun session(device: String, version: Int): ApiResult {
        calls += "session"
        return if (online) ApiResult.Ok(reply()) else ApiResult.Unreachable
    }

    override suspend fun purchase(device: String, version: Int, token: String): ApiResult {
        calls += "purchase"
        if (!online) return ApiResult.Unreachable
        if (token !in validTokens) return ApiResult.InvalidPurchase
        subscribedUntil = clock() + 30 * 24 * HOUR
        return ApiResult.Ok(reply())
    }
}

/** سيرفر محتوى بنفس قواعد السيرفر الحقيقي: 204 لو لا جديد. */
class FakeContentApi(var content: String = "{}", var remotes: String = "[]") : app.matrixremote.data.ContentApi {
    var version = 1
    var revision = 1
    var online = true
    var libraryOnline = true
    val calls = java.util.concurrent.CopyOnWriteArrayList<String>()
    override suspend fun get(path: String, have: String): app.matrixremote.data.Fetched {
        calls += "$path $have"
        return when {
            !online || path == "library" && !libraryOnline -> app.matrixremote.data.Fetched.Failed
            path == "content" && have == "$version.$revision" || path == "library" && have == "$revision" -> app.matrixremote.data.Fetched.Same
            path == "content" -> app.matrixremote.data.Fetched.New("""{"version":$version,"library":$revision,"content":$content}""")
            else -> app.matrixremote.data.Fetched.New("""{"revision":$revision,"remotes":$remotes}""")
        }
    }
}
