package com.appjs.restyle.data

import android.content.Context
import android.content.Intent
import android.net.Uri
import com.razorpay.ApplicationDetails
import com.razorpay.BaseRazorpay
import com.razorpay.RzpUpiSupportedAppsCallback

/** A UPI app on this phone. [ready]: it takes UPI Autopay requests now; otherwise it must be opened and set up first. */
data class UpiApp(val label: String, val packageName: String, val ready: Boolean)

/** The UPI apps to offer when paying: at most [MAX], ready ones first, then best known first. */
object UpiApps {
    private const val MAX = 3

    /**
     * Listed by package name (declared in the manifest's `<queries>`) even when not ready: an app without
     * a linked bank account doesn't answer `upi://mandate`, so Razorpay's SDK can't see it.
     */
    private val known = listOf(
        "com.phonepe.app" to "PhonePe",
        "com.google.android.apps.nbu.paisa.user" to "Google Pay",
        "net.one97.paytm" to "Paytm",
        "in.org.npci.upiapp" to "BHIM",
    )

    fun find(context: Context): List<UpiApp> {
        val autopay = autopayApps(context)
        val names = known.toMap()
        val common = known.mapNotNull { (pkg, label) ->
            val ready = autopay.any { it.packageName == pkg }
            if (ready || context.packageManager.getLaunchIntentForPackage(pkg) != null) UpiApp(label, pkg, ready) else null
        }
        val others = autopay.filter { it.packageName !in names }
            .map { UpiApp(it.appName ?: it.packageName, it.packageName, ready = true) }
        return (common + others).sortedByDescending { it.ready }.take(MAX)
    }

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

    fun open(context: Context, app: UpiApp) {
        val intent = context.packageManager.getLaunchIntentForPackage(app.packageName) ?: return
        runCatching { context.startActivity(intent) }
    }

    /** For a phone with none of them: look for one on the Play Store. */
    fun findOne(context: Context) {
        runCatching {
            context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://play.google.com/store/search?q=upi&c=apps")))
        }
    }
}
