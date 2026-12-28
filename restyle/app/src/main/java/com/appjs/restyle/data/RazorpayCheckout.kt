package com.appjs.restyle.data

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.os.Handler
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import android.webkit.JavascriptInterface
import android.webkit.WebView
import com.razorpay.Checkout
import com.razorpay.PaymentData
import com.razorpay.PaymentResultWithDataListener
import com.razorpay.Razorpay
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.withTimeoutOrNull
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
    /** The chosen UPI app never opened, so nothing can have been approved: safe to try another way. */
    NotStarted,
}

/**
 * Razorpay's Android Checkout for a plan's recurring order, or for a one-time payment (an order with no
 * customer). See APPS_API.md, "Buying a plan" and "Buying coins".
 * Razorpay reports to the Activity it was opened from, which must implement
 * `PaymentResultWithDataListener` and pass the calls to [deliver] (see MainActivity).
 * The outcome is only a hint: whether the plan started is always read back from Studio.
 */
object RazorpayCheckout {
    private val main = Handler(Looper.getMainLooper())
    private var waiting: CompletableDeferred<CheckoutOutcome>? = null
    private var leftForCheckout = false
    /** Set while paying straight in a UPI app ([openUpiApp]) or by QR code ([upiLink]). */
    private var upi: Razorpay? = null
    private var upiPage: WebView? = null
    private var hostPaused = false
    /** Razorpay reported an error while the payer was still in the UPI app. */
    private var errorWhileAway = false
    private const val UPI_REQUEST_CODE = 99
    private var upiWarmed = false

    /** Warm up Checkout's web view so it opens faster. Safe to call more than once. */
    fun preload(context: Context) = Checkout.preload(context.applicationContext)

    /** Pre-initialize Android's Chromium WebView provider once per process so [openUpiApp] starts faster. */
    fun warmUpUpi(context: Context) {
        if (upiWarmed) return
        upiWarmed = true
        main.post {
            runCatching {
                WebView(context.applicationContext).destroy()
            }
        }
    }

    /** Open Checkout over [activity] and wait until the payer finishes or closes it. */
    suspend fun open(activity: Activity, r: RazorpayOrder, description: String): CheckoutOutcome {
        waiting?.complete(CheckoutOutcome.Unknown)
        val result = CompletableDeferred<CheckoutOutcome>()
        waiting = result
        leftForCheckout = false
        val options = JSONObject()
            .put("order_id", r.orderId)
            .apply { r.customerId?.let { put("customer_id", it).put("recurring", "1") } }
            .put("amount", r.amount)
            .put("currency", r.currency)
            // The heading on the checkout. Razorpay still names the account's business (APPJS Technologies) in the mandate text.
            .put("name", "Rangpix")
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

    /**
     * Send the order's UPI Autopay (or one-time payment) request straight to the UPI app [app], with no Razorpay screen,
     * and wait until the payer comes back. Razorpay's custom UI SDK works through a web page, which stays
     * behind the app's own screen. The Activity must pass [onActivityResult] on.
     */
    suspend fun openUpiApp(activity: Activity, r: RazorpayOrder, app: UpiApp): CheckoutOutcome {
        waiting?.complete(CheckoutOutcome.Unknown)
        closeUpi()
        errorWhileAway = false
        val result = CompletableDeferred<CheckoutOutcome>()
        waiting = result
        leftForCheckout = false
        val payload = upiPayload(r).put("upi_app_package_name", app.packageName)
        val listener = object : PaymentResultWithDataListener {
            override fun onPaymentSuccess(paymentId: String?, data: PaymentData?) = finish(CheckoutOutcome.Authorised)

            override fun onPaymentError(code: Int, response: String?, data: PaymentData?) {
                android.util.Log.w("Restyle", "UPI app payment ended with code $code")
                // While the payer is still in the UPI app this can't be final: wait until they're back.
                if (leftForCheckout && hostPaused) {
                    errorWhileAway = true
                    return
                }
                finish(if (leftForCheckout) errorOutcome(code) else CheckoutOutcome.NotStarted)
            }

            private fun finish(outcome: CheckoutOutcome) {
                if (waiting === result) deliver(outcome)
            }
        }
        try {
            startUpi(activity, r.keyId, payload, listener) { url ->
                if (waiting !== result) return@startUpi
                val intent = url?.let { UpiApps.payIntent(activity, app, it) }
                try {
                    if (intent == null) throw IllegalStateException("no link opens ${app.packageName}")
                    @Suppress("DEPRECATION")
                    activity.startActivityForResult(intent, UPI_REQUEST_CODE)
                } catch (e: Exception) {
                    android.util.Log.w("Restyle", "couldn't open ${app.packageName}: ${e.javaClass.simpleName}")
                    deliver(CheckoutOutcome.NotStarted)
                }
            }
        } catch (e: Exception) {
            android.util.Log.w("Restyle", "Razorpay couldn't start the UPI payment", e)
            deliver(CheckoutOutcome.NotStarted)
        }
        main.postDelayed({
            if (waiting === result && !leftForCheckout) deliver(CheckoutOutcome.NotStarted)
        }, 30_000)
        return try {
            result.await()
        } finally {
            closeUpi()
        }
    }

    /**
     * The order's own `upi://` link (autopay or one-time payment), to show as a QR code for a UPI app on another
     * phone; null when Razorpay gives none. Nothing here says when it's paid: ask Studio. Razorpay's page stays
     * open behind the app until [closeUpi], so call that once the code is gone. Another call for the same order
     * gives a fresh link.
     */
    suspend fun upiLink(activity: Activity, r: RazorpayOrder): String? {
        waiting?.complete(CheckoutOutcome.Unknown)
        waiting = null
        closeUpi()
        val link = CompletableDeferred<String?>()
        val listener = object : PaymentResultWithDataListener {
            override fun onPaymentSuccess(paymentId: String?, data: PaymentData?) = Unit

            override fun onPaymentError(code: Int, response: String?, data: PaymentData?) {
                android.util.Log.w("Restyle", "UPI link ended with code $code")
                link.complete(null)
            }
        }
        try {
            startUpi(activity, r.keyId, upiPayload(r), listener) { url ->
                link.complete(url?.takeIf { it.startsWith("upi://") })
            }
        } catch (e: Exception) {
            android.util.Log.w("Restyle", "Razorpay couldn't make a UPI link", e)
            link.complete(null)
        }
        return withTimeoutOrNull(30_000) { link.await() }
    }

    private fun upiPayload(r: RazorpayOrder) = JSONObject()
        .put("order_id", r.orderId)
        .apply { r.customerId?.let { put("customer_id", it).put("recurring", "1") } }
        .put("amount", r.amount)
        .put("currency", r.currency)
        .put("method", "upi")
        .put("_[flow]", "intent")
        .apply {
            r.email?.let { put("email", it) }
            r.phone?.let { put("contact", it) }
        }

    /** Submit [payload] on a web page behind the app's own screen; [onLink] gets the UPI link, on the main thread. */
    private fun startUpi(
        activity: Activity,
        keyId: String,
        payload: JSONObject,
        listener: PaymentResultWithDataListener,
        onLink: (String?) -> Unit,
    ) {
        val page = WebView(activity).apply {
            isFocusable = false
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
        }
        activity.findViewById<ViewGroup>(android.R.id.content).addView(page, 0)
        upiPage = page
        upi = Razorpay(activity, keyId).apply {
            setWebView(page)
            // Takes the place of the SDK's own bridge, added by setWebView
            page.addJavascriptInterface(UpiBridge(this) { url -> activity.runOnUiThread { onLink(url) } }, "CheckoutBridge")
            submit(payload, listener)
        }
    }

    /**
     * What Razorpay's payment page calls. Everything goes on to the SDK except opening the UPI app: the SDK
     * knows only `upi://mandate`, which an app with no linked bank account doesn't take ([UpiApps.payIntent]).
     */
    internal class UpiBridge(private val sdk: Razorpay, private val onLink: (String?) -> Unit) {
        @JavascriptInterface
        fun setPaymentID(id: String?) = sdk.setPaymentID(id)

        @JavascriptInterface
        fun oncomplete(result: String?) = sdk.oncomplete(result)

        @JavascriptInterface
        fun callNativeIntent(url: String?) = onLink(url)
    }

    /** From the Activity's onActivityResult: the UPI app returned. The SDK then asks Razorpay how it went. */
    fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        if (requestCode == UPI_REQUEST_CODE) upi?.onActivityResult(requestCode, resultCode, data)
    }

    /** Closes the page behind [openUpiApp] or [upiLink]. */
    fun closeUpi() {
        upi = null
        upiPage?.let { page ->
            page.stopLoading()
            (page.parent as? ViewGroup)?.removeView(page)
            page.destroy()
        }
        upiPage = null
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
        hostPaused = true
        if (waiting != null) leftForCheckout = true
    }

    /**
     * From the Activity's onResume. Razorpay calls back before this; if it hasn't shortly after, the
     * result was lost, so stop waiting and let the caller ask Studio how the order went. After a UPI app
     * the SDK first has to ask Razorpay, which takes longer.
     */
    fun onHostResumed() {
        hostPaused = false
        val pending = waiting ?: return
        if (!leftForCheckout) return
        main.postDelayed({
            if (waiting === pending) deliver(CheckoutOutcome.Unknown)
        }, if (upi != null && !errorWhileAway) 12_000 else 1_500)
    }
}
