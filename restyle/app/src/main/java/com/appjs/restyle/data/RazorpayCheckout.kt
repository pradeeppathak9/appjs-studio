package com.appjs.restyle.data

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Handler
import android.os.Looper
import com.razorpay.Checkout
import kotlinx.coroutines.CompletableDeferred
import org.json.JSONObject

enum class CheckoutOutcome {
    /** Razorpay says the payer approved the mandate and the first payment. */
    Authorised,
    /** The payer closed Checkout. */
    Dismissed,
    /** Razorpay reported an error (declined, network, bad options). */
    Failed,
    /** We came back from Checkout without hearing from it (e.g. the activity was recreated). */
    Unknown,
}

/**
 * Razorpay's Android Checkout for a recurring order (APPS_API.md, "Buying a plan", step 2).
 * Razorpay reports to the Activity it was opened from, which must implement
 * `PaymentResultWithDataListener` and pass the calls to [deliver] (see MainActivity).
 * The outcome is only a hint: whether the plan started is always read back from Studio.
 */
object RazorpayCheckout {
    private val main = Handler(Looper.getMainLooper())
    private var waiting: CompletableDeferred<CheckoutOutcome>? = null
    private var leftForCheckout = false

    /** Warm up Checkout's web view so it opens faster. Safe to call more than once. */
    fun preload(context: Context) = Checkout.preload(context.applicationContext)

    /**
     * Whether an installed app answers `upi://pay`, which is how Razorpay's SDK finds UPI apps. With none,
     * a UPI Autopay order ends in "No appropriate payment method found". (The SDK's manifest declares the
     * package visibility this query needs.)
     */
    fun hasUpiApp(context: Context): Boolean =
        context.packageManager.queryIntentActivities(Intent(Intent.ACTION_VIEW, Uri.parse("upi://pay")), 0).isNotEmpty()

    /** Open Checkout over [activity] and wait until the payer finishes or closes it. */
    suspend fun open(activity: Activity, r: RazorpayOrder, description: String): CheckoutOutcome {
        waiting?.complete(CheckoutOutcome.Unknown)
        val result = CompletableDeferred<CheckoutOutcome>()
        waiting = result
        leftForCheckout = false
        val options = JSONObject()
            .put("order_id", r.orderId)
            .put("customer_id", r.customerId)
            .put("recurring", "1")
            .put("amount", r.amount)
            .put("currency", r.currency)
            // The heading on the checkout. Razorpay still names the account's business (APPJS Technologies) in the mandate text.
            .put("name", "Restyle AI")
            .put("description", description)
            .put(
                "prefill",
                JSONObject().apply {
                    r.name?.let { put("name", it) }
                    r.email?.let { put("email", it) }
                    r.phone?.let { put("contact", it) }
                    r.method?.let { put("method", it) }
                },
            )
            .put("theme", JSONObject().put("color", "#4F46E5"))
            .put("modal", JSONObject().put("confirm_close", true))
        try {
            Checkout().apply { setKeyID(r.keyId) }.open(activity, options)
        } catch (e: Exception) {
            android.util.Log.w("Restyle", "Razorpay Checkout didn't open", e)
            deliver(CheckoutOutcome.Failed)
        }
        return result.await()
    }

    /** From the Activity's `onPaymentSuccess` / `onPaymentError`. */
    fun deliver(outcome: CheckoutOutcome) {
        waiting?.complete(outcome)
        waiting = null
        leftForCheckout = false
    }

    fun errorOutcome(code: Int): CheckoutOutcome =
        if (code == Checkout.PAYMENT_CANCELED) CheckoutOutcome.Dismissed else CheckoutOutcome.Failed

    /** From the Activity's onPause: Checkout's own screen is now on top. */
    fun onHostPaused() {
        if (waiting != null) leftForCheckout = true
    }

    /**
     * From the Activity's onResume. Razorpay calls back before this; if it hasn't shortly after, the
     * result was lost, so stop waiting and let the caller ask Studio how the order went.
     */
    fun onHostResumed() {
        val pending = waiting ?: return
        if (!leftForCheckout) return
        main.postDelayed({
            if (waiting === pending) deliver(CheckoutOutcome.Unknown)
        }, 1_500)
    }
}
