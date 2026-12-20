package com.appjs.restyle.data

import android.app.Activity
import android.content.Context
import com.android.billingclient.api.BillingClient
import com.android.billingclient.api.BillingClient.BillingResponseCode
import com.android.billingclient.api.BillingClientStateListener
import com.android.billingclient.api.BillingFlowParams
import com.android.billingclient.api.BillingResult
import com.android.billingclient.api.PendingPurchasesParams
import com.android.billingclient.api.ProductDetails
import com.android.billingclient.api.Purchase
import com.android.billingclient.api.PurchasesUpdatedListener
import com.android.billingclient.api.QueryProductDetailsParams
import com.android.billingclient.api.QueryPurchasesParams
import com.android.billingclient.api.UserChoiceBillingListener
import com.android.billingclient.api.queryProductDetails
import com.android.billingclient.api.queryPurchasesAsync
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlin.coroutines.resume
import kotlinx.coroutines.suspendCancellableCoroutine

/** How a Play purchase flow ended (APPS_API.md, "Buying a plan (Google Play)"). */
sealed interface PlayOutcome {
    /** Play took the payment (or holds it as pending): send each token to Studio. */
    data class Purchased(val purchases: List<Purchase>) : PlayOutcome
    /** The user picked Razorpay on Play's billing choice screen: pay with it, reporting this token. */
    data class ChoseRazorpay(val externalTransactionToken: String) : PlayOutcome
    data object Cancelled : PlayOutcome
    data class Failed(val code: Int, val message: String) : PlayOutcome
}

/** A plan as sold on Play: the product, the offer to buy and the price Play shows. */
/**
 * Play's offers for a plan: the plain base plan, and its introductory offer (the plan's paid trial, e.g.
 * ₹49 for 1 week) when Play Console has one. Play decides eligibility for the trial offer too.
 */
data class PlayOffer(
    val details: ProductDetails,
    val offerToken: String,
    val price: String,
    val trialToken: String? = null,
    val trialPrice: String? = null,
)

/**
 * Google Play Billing with user choice billing. In India Play shows its billing choice screen, and a
 * Razorpay pick comes back as [PlayOutcome.ChoseRazorpay]; elsewhere Play bills on its own. Whether a
 * plan started is always decided by Studio, which reads the purchase from Google.
 */
class PlayBilling(context: Context) {
    private var waiting: CompletableDeferred<PlayOutcome>? = null
    private val connecting = Mutex()

    private val purchasesListener = PurchasesUpdatedListener { result, purchases ->
        val outcome = when (result.responseCode) {
            BillingResponseCode.OK -> PlayOutcome.Purchased(purchases.orEmpty())
            BillingResponseCode.USER_CANCELED -> PlayOutcome.Cancelled
            // e.g. a purchase interrupted earlier: the launch-time sync sends it to Studio
            BillingResponseCode.ITEM_ALREADY_OWNED -> PlayOutcome.Purchased(purchases.orEmpty())
            else -> PlayOutcome.Failed(result.responseCode, result.debugMessage)
        }
        deliver(outcome)
    }

    private val choiceListener = UserChoiceBillingListener { details ->
        deliver(PlayOutcome.ChoseRazorpay(details.externalTransactionToken))
    }

    private val client: BillingClient = BillingClient.newBuilder(context.applicationContext)
        .setListener(purchasesListener)
        .enablePendingPurchases(PendingPurchasesParams.newBuilder().enableOneTimeProducts().build())
        .enableUserChoiceBilling(choiceListener)
        .build()

    private fun deliver(outcome: PlayOutcome) {
        waiting?.complete(outcome)
        waiting = null
    }

    /** Connect to Play (once; again after a disconnect). False when Play Billing isn't available. */
    suspend fun connect(): Boolean = connecting.withLock {
        if (client.isReady) return true
        suspendCancellableCoroutine { cont ->
            client.startConnection(object : BillingClientStateListener {
                override fun onBillingSetupFinished(result: BillingResult) {
                    if (cont.isActive) cont.resume(result.responseCode == BillingResponseCode.OK)
                }

                override fun onBillingServiceDisconnected() {
                    if (cont.isActive) cont.resume(false)
                }
            })
        }
    }

    /** Play's offer for each plan that names a Play product and base plan, by plan id. */
    suspend fun offers(plans: List<Plan>): Map<String, PlayOffer> {
        val sold = plans.filter { it.playProductId != null && it.playBasePlanId != null }
        if (sold.isEmpty() || !connect()) return emptyMap()
        val params = QueryProductDetailsParams.newBuilder()
            .setProductList(
                sold.map { it.playProductId!! }.distinct().map { id ->
                    QueryProductDetailsParams.Product.newBuilder()
                        .setProductId(id)
                        .setProductType(BillingClient.ProductType.SUBS)
                        .build()
                },
            )
            .build()
        val result = client.queryProductDetails(params)
        if (result.billingResult.responseCode != BillingResponseCode.OK) return emptyMap()
        val details = result.productDetailsList.orEmpty().associateBy { it.productId }
        return sold.mapNotNull { p ->
            val d = details[p.playProductId] ?: return@mapNotNull null
            val ofPlan = d.subscriptionOfferDetails.orEmpty().filter { it.basePlanId == p.playBasePlanId }
            val offer = ofPlan.minByOrNull { if (it.offerId == null) 0 else 1 } ?: return@mapNotNull null
            val price = offer.pricingPhases.pricingPhaseList.lastOrNull()?.formattedPrice ?: p.price
            // the introductory offer: a first phase priced below the base plan, then the base price
            val trial = ofPlan.firstOrNull { it.offerId != null && it.pricingPhases.pricingPhaseList.size > 1 }
            p.id to PlayOffer(
                d,
                offer.offerToken,
                price,
                trialToken = trial?.offerToken,
                trialPrice = trial?.pricingPhases?.pricingPhaseList?.firstOrNull()?.formattedPrice,
            )
        }.toMap()
    }

    /** Open Play's purchase flow over [activity] (with the trial offer when [trial]) and wait for how it ends. */
    suspend fun buy(activity: Activity, offer: PlayOffer, accountId: String, trial: Boolean = false): PlayOutcome {
        if (!connect()) return PlayOutcome.Failed(BillingResponseCode.BILLING_UNAVAILABLE, "not connected")
        waiting?.complete(PlayOutcome.Cancelled)
        val result = CompletableDeferred<PlayOutcome>()
        waiting = result
        val params = BillingFlowParams.newBuilder()
            .setProductDetailsParamsList(
                listOf(
                    BillingFlowParams.ProductDetailsParams.newBuilder()
                        .setProductDetails(offer.details)
                        .setOfferToken(if (trial) offer.trialToken ?: offer.offerToken else offer.offerToken)
                        .build(),
                ),
            )
            .setObfuscatedAccountId(accountId)
            .build()
        val launched = client.launchBillingFlow(activity, params)
        if (launched.responseCode != BillingResponseCode.OK) {
            deliver(PlayOutcome.Failed(launched.responseCode, launched.debugMessage))
        }
        return result.await()
    }

    /** Paid subscriptions Studio may not have heard about yet (not acknowledged). */
    suspend fun unacknowledged(): List<Purchase> {
        if (!connect()) return emptyList()
        val result = client.queryPurchasesAsync(
            QueryPurchasesParams.newBuilder().setProductType(BillingClient.ProductType.SUBS).build(),
        )
        if (result.billingResult.responseCode != BillingResponseCode.OK) return emptyList()
        return result.purchasesList.filter {
            it.purchaseState == Purchase.PurchaseState.PURCHASED && !it.isAcknowledged
        }
    }

    companion object {
        /** Play's own page for managing the subscription (cancel, change payment method). */
        fun manageUrl(packageName: String, productId: String?): String =
            "https://play.google.com/store/account/subscriptions?package=$packageName" +
                (productId?.let { "&sku=$it" } ?: "")
    }
}
