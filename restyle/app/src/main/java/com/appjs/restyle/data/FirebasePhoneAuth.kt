package com.appjs.restyle.data

import android.app.Activity
import android.content.Context
import com.google.android.gms.tasks.Task
import com.google.firebase.FirebaseApp
import com.google.firebase.FirebaseException
import com.google.firebase.FirebaseOptions
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.PhoneAuthCredential
import com.google.firebase.auth.PhoneAuthOptions
import com.google.firebase.auth.PhoneAuthProvider
import kotlinx.coroutines.suspendCancellableCoroutine
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/**
 * Phone sign-in through Firebase Authentication, for apps whose `sign_in.phone_provider` is `firebase`.
 * Firebase sends the SMS and checks the code (or reads the SMS itself); the signed-in Firebase user's ID
 * token is then exchanged for an AppJs Studio session, and the app signs out of Firebase again.
 *
 * Firebase is set up in code rather than from google-services.json: [apiKey] and [appId] come from
 * local.properties (`firebase.apiKey`, `firebase.appId`), the project id from Studio (GET /v1/app), so
 * the token's audience always matches the project Studio checks it against.
 */
class FirebasePhoneAuth(private val context: Context, private val apiKey: String, private val appId: String) {
    /** This build has the Firebase app settings it needs. */
    val configured get() = apiKey.isNotBlank() && appId.isNotBlank()

    interface Listener {
        /** The SMS is on its way: verify the code the user types with [credential]. */
        fun onCodeSent(verificationId: String, resendToken: PhoneAuthProvider.ForceResendingToken)
        /** Verified without typing: instant verification, or Firebase read the SMS. */
        fun onVerified(credential: PhoneAuthCredential)
        fun onFailed(e: Exception)
    }

    private fun auth(projectId: String): FirebaseAuth {
        val app = FirebaseApp.getApps(context).firstOrNull { it.name == FirebaseApp.DEFAULT_APP_NAME }
            ?: FirebaseApp.initializeApp(
                context,
                FirebaseOptions.Builder().setApiKey(apiKey).setApplicationId(appId).setProjectId(projectId).build(),
            )
        return FirebaseAuth.getInstance(app)
    }

    /** Text a code to [phoneE164] ("+919876543210"). Pass [resendToken] to resend to the same number. */
    fun start(
        activity: Activity,
        projectId: String,
        phoneE164: String,
        resendToken: PhoneAuthProvider.ForceResendingToken?,
        listener: Listener,
    ) {
        val callbacks = object : PhoneAuthProvider.OnVerificationStateChangedCallbacks() {
            override fun onCodeSent(id: String, token: PhoneAuthProvider.ForceResendingToken) = listener.onCodeSent(id, token)
            override fun onVerificationCompleted(credential: PhoneAuthCredential) = listener.onVerified(credential)
            override fun onVerificationFailed(e: FirebaseException) = listener.onFailed(e)
        }
        val options = PhoneAuthOptions.newBuilder(auth(projectId))
            .setPhoneNumber(phoneE164)
            .setTimeout(60L, TimeUnit.SECONDS)
            .setActivity(activity)
            .setCallbacks(callbacks)
            .apply { resendToken?.let { setForceResendingToken(it) } }
            .build()
        PhoneAuthProvider.verifyPhoneNumber(options)
    }

    fun credential(verificationId: String, code: String): PhoneAuthCredential =
        PhoneAuthProvider.getCredential(verificationId, code)

    /**
     * Sign in to Firebase with [credential] and return the ID token for AppJs Studio. If this phone is
     * already signed in to Firebase as [phoneE164] (a retry after Studio failed), that sign-in is reused,
     * since a code works only once.
     */
    suspend fun idToken(projectId: String, phoneE164: String, credential: PhoneAuthCredential): String {
        val auth = auth(projectId)
        val user = auth.currentUser?.takeIf { it.phoneNumber == phoneE164 }
            ?: auth.signInWithCredential(credential).await().user
            ?: throw IllegalStateException("Firebase returned no user")
        return user.getIdToken(true).await().token ?: throw IllegalStateException("Firebase returned no token")
    }

    /** The app keeps its own session; Firebase's is only needed for the exchange. */
    fun signOut() {
        if (FirebaseApp.getApps(context).isNotEmpty()) FirebaseAuth.getInstance().signOut()
    }
}

private suspend fun <T> Task<T>.await(): T = suspendCancellableCoroutine { c ->
    addOnCompleteListener { t ->
        if (t.isSuccessful) c.resume(t.result)
        else c.resumeWithException(t.exception ?: IllegalStateException("Firebase task failed"))
    }
}
