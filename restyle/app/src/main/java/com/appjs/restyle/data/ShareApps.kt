package com.appjs.restyle.data

import android.content.Context
import android.content.Intent

/** An app on this phone that takes a shared picture. */
data class ShareApp(val label: String, val packageName: String)

/** The apps the Result screen shares to in one tap: those on this phone, in this order. */
object ShareApps {
    /** The packages are also declared in the manifest's `<queries>`, or Android hides them from us. */
    private val known = listOf(
        ShareApp("WhatsApp", "com.whatsapp"),
        ShareApp("Instagram", "com.instagram.android"),
        ShareApp("Snapchat", "com.snapchat.android"),
        ShareApp("Facebook", "com.facebook.katana"),
        ShareApp("Telegram", "org.telegram.messenger"),
        ShareApp("WA Business", "com.whatsapp.w4b"),
    )

    fun find(context: Context): List<ShareApp> = known.filter {
        Intent(Intent.ACTION_SEND).setType("image/jpeg").setPackage(it.packageName)
            .resolveActivity(context.packageManager) != null
    }
}
