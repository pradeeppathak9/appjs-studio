package com.appjs.restyle.data

import android.content.Context
import android.content.Intent
import android.net.Uri
import com.razorpay.ApplicationDetails
import com.razorpay.BaseRazorpay
import com.razorpay.RzpUpiSupportedAppsCallback

/** A UPI app on this phone. */
data class UpiApp(val label: String, val packageName: String)

/** The UPI apps to offer when paying: at most [MAX], best known first. */
object UpiApps {
    private const val MAX = 3
    private const val MANDATE = "upi://mandate"
    private const val PAY = "upi://pay"

    /** [mandateLink]: the app's own address for an autopay request, used in place of [MANDATE]. */
    private class Known(val packageName: String, val label: String, val mandateLink: String?)

    /**
     * An app without a linked bank account switches off `upi://mandate` but still takes its own link and
     * walks the payer through linking one. (The packages are declared in the manifest's `<queries>`.)
     */
    private val known = listOf(
        Known("com.phonepe.app", "PhonePe", "phonepe://mandate"),
        Known("com.google.android.apps.nbu.paisa.user", "Google Pay", "gpay://upi/mandate"),
        Known("net.one97.paytm", "Paytm", "paytmmp://mandate"),
        Known("in.org.npci.upiapp", "BHIM", null),
    )

    fun find(context: Context): List<UpiApp> {
        val autopay = autopayApps(context)
        val common = known.filter { k ->
            autopay.any { it.packageName == k.packageName } || k.mandateLink != null && opens(context, link(k.mandateLink, k.packageName))
        }.map { UpiApp(it.label, it.packageName) }
        val others = autopay.filter { a -> known.none { it.packageName == a.packageName } }
            .map { UpiApp(it.appName ?: it.packageName, it.packageName) }
        return (common + others).take(MAX)
    }

    /**
     * What opens [app] on the request [url] from Razorpay: `upi://mandate` where the app takes it,
     * else the same request on the app's own link. A one-time payment (`upi://pay`) works the same way: each
     * app's own link for it ends in `pay` in place of `mandate`. Null when [url] is neither or nothing opens it.
     */
    fun payIntent(context: Context, app: UpiApp, url: String): Intent? {
        val base = listOf(MANDATE, PAY).firstOrNull { url.startsWith("$it?") } ?: return null
        val own = known.firstOrNull { it.packageName == app.packageName }?.mandateLink
            ?.let { if (base == PAY) it.removeSuffix("mandate") + "pay" else it }
        return listOfNotNull(url, own?.let { it + url.removePrefix(base) })
            .map { link(it, app.packageName) }
            .firstOrNull { opens(context, it) }
    }

    private fun link(url: String, packageName: String) =
        Intent(Intent.ACTION_VIEW, Uri.parse(url)).setPackage(packageName)

    private fun opens(context: Context, intent: Intent) = intent.resolveActivity(context.packageManager) != null

    /** Apps that answer `upi://mandate`, as Razorpay's SDK sees them. It calls back before returning. */
    private fun autopayApps(context: Context): List<ApplicationDetails> {
        var found: List<ApplicationDetails> = emptyList()
        runCatching {
            BaseRazorpay.getAppsWhichSupportAutoPayIntent(
                context,
                object : RzpUpiSupportedAppsCallback {
                    override fun onReceiveUpiSupportedApps(apps: MutableList<ApplicationDetails>?) {
                        found = apps.orEmpty().filter { it.packageName != null }.distinctBy { it.packageName }
                    }
                },
            )
        }.onFailure { android.util.Log.w("Restyle", "couldn't list UPI apps", it) }
        return found
    }

    /** For a phone with none of them: look for one on the Play Store. */
    fun findOne(context: Context) {
        runCatching {
            context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://play.google.com/store/search?q=upi&c=apps")))
        }
    }
}
