package app.matrixremote.access

import android.app.Activity
import android.content.Context
import com.android.billingclient.api.AcknowledgePurchaseParams
import com.android.billingclient.api.BillingClient
import com.android.billingclient.api.BillingClient.BillingResponseCode
import com.android.billingclient.api.BillingClient.ProductType
import com.android.billingclient.api.BillingClientStateListener
import com.android.billingclient.api.BillingFlowParams
import com.android.billingclient.api.BillingResult
import com.android.billingclient.api.PendingPurchasesParams
import com.android.billingclient.api.ProductDetails
import com.android.billingclient.api.Purchase
import com.android.billingclient.api.QueryProductDetailsParams
import com.android.billingclient.api.QueryPurchasesParams
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull

/** الاشتراك عبر Google Play. الأسعار والعملة والدفع والإلغاء كلها عند Google. */
class PlayStore(context: Context) : Store {
    private val _offers = MutableStateFlow<Offers>(Offers.Loading)
    override val offers: StateFlow<Offers> = _offers
    private val _events = MutableSharedFlow<BuyEvent>(extraBufferCapacity = 8, onBufferOverflow = BufferOverflow.DROP_OLDEST)
    override val events: SharedFlow<BuyEvent> = _events

    private var product: ProductDetails? = null
    private val connecting = Mutex()

    private val client = BillingClient.newBuilder(context.applicationContext)
        .setListener { result, purchases -> onUpdate(result, purchases.orEmpty()) }
        .enablePendingPurchases(PendingPurchasesParams.newBuilder().enableOneTimeProducts().build())
        .enableAutoServiceReconnection()
        .build()

    private fun onUpdate(result: BillingResult, purchases: List<Purchase>) {
        val bought = purchases.firstOrNull { it.purchaseState == Purchase.PurchaseState.PURCHASED }
        _events.tryEmit(
            when {
                bought != null -> BuyEvent.Bought(bought.toOwned())
                purchases.any { it.purchaseState == Purchase.PurchaseState.PENDING } -> BuyEvent.Pending
                result.responseCode == BillingResponseCode.ITEM_ALREADY_OWNED -> BuyEvent.AlreadyOwned
                result.responseCode == BillingResponseCode.USER_CANCELED -> BuyEvent.Cancelled
                else -> BuyEvent.Failed
            },
        )
    }

    private fun Purchase.toOwned() = Owned(purchaseToken, isAcknowledged)

    private suspend fun connected(): Boolean = connecting.withLock {
        if (client.isReady) return@withLock true
        val done = CompletableDeferred<Boolean>()
        client.startConnection(object : BillingClientStateListener {
            override fun onBillingSetupFinished(result: BillingResult) { done.complete(result.responseCode == BillingResponseCode.OK) }
            override fun onBillingServiceDisconnected() { done.complete(false) }
        })
        withTimeoutOrNull(TIMEOUT_MS) { done.await() } == true
    }

    /** نداء Billing واحد. المكتبة قد ترد أكثر من مرة، وCompletableDeferred يتجاهل الزائد. */
    private suspend fun <T : Any> ask(call: (CompletableDeferred<T?>) -> Unit): T? {
        if (!connected()) return null
        val done = CompletableDeferred<T?>()
        call(done)
        return withTimeoutOrNull(TIMEOUT_MS) { done.await() }
    }

    override suspend fun loadOffers() {
        if (_offers.value !is Offers.Ready) _offers.value = Offers.Loading
        val wanted = QueryProductDetailsParams.Product.newBuilder().setProductId(PRODUCT).setProductType(ProductType.SUBS).build()
        val found = ask<ProductDetails> { done ->
            client.queryProductDetailsAsync(QueryProductDetailsParams.newBuilder().setProductList(listOf(wanted)).build()) { _, r ->
                done.complete(r.productDetailsList.firstOrNull())
            }
        }
        product = found
        val plans = found?.subscriptionOfferDetails.orEmpty().filter { it.offerId == null }.mapNotNull { o ->
            o.pricingPhases.pricingPhaseList.lastOrNull()?.let { it.priceAmountMicros to Plan(o.basePlanId, it.billingPeriod, it.formattedPrice) }
        }.sortedBy { it.first }.map { it.second }
        _offers.value = if (plans.isEmpty()) Offers.Unavailable else Offers.Ready(plans)
    }

    override suspend fun owned(): List<Owned>? = ask { done ->
        client.queryPurchasesAsync(QueryPurchasesParams.newBuilder().setProductType(ProductType.SUBS).build()) { result, list ->
            done.complete(
                if (result.responseCode != BillingResponseCode.OK) null
                else list.filter { it.purchaseState == Purchase.PurchaseState.PURCHASED }.sortedByDescending { it.purchaseTime }.map { it.toOwned() },
            )
        }
    }

    override suspend fun acknowledge(token: String) {
        ask<Unit> { done ->
            client.acknowledgePurchase(AcknowledgePurchaseParams.newBuilder().setPurchaseToken(token).build()) { done.complete(Unit) }
        }
    }

    override fun buy(activity: Activity, plan: Plan, account: String) {
        val p = product
        val offer = p?.subscriptionOfferDetails?.firstOrNull { it.basePlanId == plan.id && it.offerId == null }
        if (p == null || offer == null) {
            _events.tryEmit(BuyEvent.Failed)
            return
        }
        val item = BillingFlowParams.ProductDetailsParams.newBuilder().setProductDetails(p).setOfferToken(offer.offerToken).build()
        val result = client.launchBillingFlow(
            activity, BillingFlowParams.newBuilder().setProductDetailsParamsList(listOf(item)).setObfuscatedAccountId(account).build(),
        )
        if (result.responseCode != BillingResponseCode.OK) _events.tryEmit(BuyEvent.Failed)
    }

    companion object {
        /** نفس معرّف الاشتراك في Play Console. */
        const val PRODUCT = "premium"
        private const val TIMEOUT_MS = 15_000L
    }
}
