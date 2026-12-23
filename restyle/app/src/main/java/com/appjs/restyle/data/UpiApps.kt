package com.appjs.restyle.data

import android.content.Context
import android.content.Intent
import android.net.Uri

/** A UPI app the payer can open to link a bank account. */
data class UpiApp(val label: String, val packageName: String)

/**
 * The common UPI apps. One that is installed but not set up doesn't answer `upi://pay`
 * ([RazorpayCheckout.hasUpiApp]), so it is found by package name (declared in the manifest's `<queries>`).
 */
object UpiApps {
    private val known = listOf(
        UpiApp("PhonePe", "com.phonepe.app"),
        UpiApp("Google Pay", "com.google.android.apps.nbu.paisa.user"),
        UpiApp("Paytm", "net.one97.paytm"),
        UpiApp("BHIM", "in.org.npci.upiapp"),
    )

    fun installed(context: Context): List<UpiApp> =
        known.filter { context.packageManager.getLaunchIntentForPackage(it.packageName) != null }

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
