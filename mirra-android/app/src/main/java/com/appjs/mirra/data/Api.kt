package com.appjs.mirra.data

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.MediaMetadataRetriever
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartBody
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.concurrent.TimeUnit

/**
 * The AppJs Studio API for this app (`/v1/app/...`, contract in appjs-studio/docs/APPS_API.md).
 * Every call carries the app key and this install's device id; once signed in, also the session.
 */
class ApiClient(
    private val baseUrl: String,
    private val appKey: String,
    private val deviceId: String,
    private val token: () -> String?,
) {
    private val http = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .writeTimeout(60, TimeUnit.SECONDS)
        .build()

    // ---- low level -----------------------------------------------------------------------------

    private fun request(path: String): Request.Builder {
        val b = Request.Builder()
            .url(baseUrl + path)
            .header("X-App-Key", appKey)
            .header("X-Device-Id", deviceId)
            .header("X-App-Features", FEATURES)
            .header("Accept", "application/json")
        val country = java.util.Locale.getDefault().country.uppercase()
        if (country.length == 2 && country.all { it in 'A'..'Z' }) {
            b.header("X-App-Country", country)
        }
        token()?.let { b.header("Authorization", "Bearer $it") }
        return b
    }

    private suspend fun send(req: Request): String = withContext(Dispatchers.IO) {
        if (appKey.isBlank()) throw ApiException(0, "no_app_key", "This build has no app key (appjs.appKey in local.properties).")
        http.newCall(req).execute().use { res ->
            val body = res.body?.string().orEmpty()
            if (!res.isSuccessful) throw ApiException.from(res.code, body)
            body
        }
    }

    private suspend fun get(path: String): String = send(request(path).get().build())

    private suspend fun postJson(path: String, json: JSONObject): String =
        send(request(path).post(json.toString().toRequestBody(JSON)).build())

    // ---- app & sign-in ---------------------------------------------------------------------------

    suspend fun config(): AppConfig {
        val o = JSONObject(get("/v1/app"))
        val signIn = o.getJSONObject("sign_in")
        return AppConfig(
            googleEnabled = signIn.optBoolean("google"),
            phoneEnabled = signIn.optBoolean("phone"),
            googleClientId = signIn.str("google_client_id"),
            phoneProvider = signIn.str("phone_provider"),
            firebaseProjectId = signIn.str("firebase_project_id"),
            requireLogin = o.optBoolean("require_login"),
            paymentProvider = o.optJSONObject("payments")?.str("provider") ?: "none",
            googlePlay = o.optJSONObject("payments")?.optBoolean("google_play") ?: false,
            topUp = o.optJSONObject("payments")?.optJSONObject("topup")?.let { t ->
                val step = t.getInt("step")
                TopUpOffer(
                    step = step,
                    max = t.getInt("max"),
                    creditPriceMinor = t.getInt("credit_price_minor"),
                    currency = t.optString("currency", "INR"),
                    min = t.optInt("min", step).coerceAtLeast(step),
                ).takeIf { it.step > 0 && it.max >= it.step && it.creditPriceMinor > 0 }
            },
            subscribePrompt = o.optJSONObject("subscribe_prompt")?.let {
                SubscribePrompt(
                    afterLogin = it.optBoolean("after_login"),
                    onOpen = it.optBoolean("on_open"),
                    reopenMinutes = it.optInt("reopen_minutes"),
                )
            } ?: SubscribePrompt(),
        )
    }

    /** Returns the challenge id to verify with. [phone] is 10 digits or +<country><number>. */
    suspend fun sendOtp(phone: String): String =
        JSONObject(postJson("/v1/app/auth/otp/send", JSONObject().put("phone", phone))).getString("challenge_id")

    suspend fun verifyOtp(challengeId: String, code: String): SignedIn =
        signedIn(postJson("/v1/app/auth/otp/verify", JSONObject().put("challenge_id", challengeId).put("code", code)))

    /** Exchange the ID token of a Firebase phone sign-in (apps whose phone provider is `firebase`). */
    suspend fun signInWithFirebase(idToken: String): SignedIn =
        signedIn(postJson("/v1/app/auth/firebase", JSONObject().put("id_token", idToken)))

    suspend fun signInWithGoogle(idToken: String): SignedIn =
        signedIn(postJson("/v1/app/auth/google", JSONObject().put("id_token", idToken)))

    suspend fun logout() {
        send(request("/v1/app/auth/logout").post(ByteArray(0).toRequestBody()).build())
    }

    suspend fun me(): Account = account(JSONObject(get("/v1/app/me")))

    /** Deletes the account (`DELETE /v1/app/me`): personal data goes, every session ends, credits are lost. */
    suspend fun deleteMe() {
        send(request("/v1/app/me").delete().build())
    }


    // ---- buying a plan (APPS_API.md, "Buying a plan") ----------------------------------------------

    /** Start a checkout for [planId]. Send [phone] only when the account lacks one. [replacePlan]: it takes the
     *  place of the paid plan the user is on (APPS_API.md, "Moving up"). */
    suspend fun checkout(
        planId: String,
        method: String,
        phone: String?,
        playExternalTransactionToken: String? = null,
        skipTrial: Boolean = false,
        replacePlan: Boolean = false,
    ): PaymentOrder {
        val body = JSONObject().put("plan_id", planId).put("method", method)
        phone?.let { body.put("phone", it) }
        playExternalTransactionToken?.let { body.put("play_external_transaction_token", it) }
        if (skipTrial) body.put("skip_trial", true)
        if (replacePlan) body.put("replace_plan", true)
        return PaymentOrder.fromApi(JSONObject(postJson("/v1/app/subscriptions", body)))
    }

    /** A Play purchase (APPS_API.md, "Buying a plan (Google Play)"): Studio verifies it with Google. */
    suspend fun googlePlayPurchase(purchaseToken: String): PaymentOrder = PaymentOrder.fromApi(
        JSONObject(postJson("/v1/app/subscriptions/google-play", JSONObject().put("purchase_token", purchaseToken))),
    )

    suspend fun order(id: String): PaymentOrder = PaymentOrder.fromApi(JSONObject(get("/v1/app/subscriptions/orders/$id")))

    /** The user's checkouts, newest first. */
    suspend fun orders(): List<PaymentOrder> {
        val arr = JSONArray(get("/v1/app/subscriptions/orders"))
        return (0 until arr.length()).map { i -> PaymentOrder.fromApi(arr.getJSONObject(i)) }
    }

    /** Stop renewal: the plan stays to the end of the paid period. Returns the updated account. */
    suspend fun cancelSubscription(): Account =
        account(JSONObject(postJson("/v1/app/subscriptions/current/cancel", JSONObject())))

    // ---- buying coins (APPS_API.md, "Buying coins") ------------------------------------------------

    /** Start a one-time purchase of [credits]. Send [phone] only when the account lacks one. */
    suspend fun buyCredits(credits: Int, phone: String?): TopUp {
        val body = JSONObject().put("credits", credits)
        phone?.let { body.put("phone", it) }
        return TopUp.fromApi(JSONObject(postJson("/v1/app/topups", body)))
    }

    suspend fun topUp(id: String): TopUp = TopUp.fromApi(JSONObject(get("/v1/app/topups/$id")))

    /** The user's latest top-up, if any. */
    suspend fun lastTopUp(): TopUp? =
        JSONArray(get("/v1/app/topups?limit=1")).optJSONObject(0)?.let(TopUp::fromApi)

    // ---- catalog ---------------------------------------------------------------------------------

    suspend fun templates(): List<StyleTemplate> {
        val arr = JSONObject(get("/v1/app/templates")).getJSONArray("templates")
        return (0 until arr.length()).map { i -> Templates.fromApi(arr.getJSONObject(i)) }
            .filter { it.slots.isNotEmpty() } // a style here always starts from a photo
    }

    /** Download a style cover or before photo ([StyleTemplate.coverUrl], [StyleTemplate.beforeUrl]); the route needs only the app key. */
    suspend fun cover(path: String): ByteArray = withContext(Dispatchers.IO) {
        http.newCall(request(path).header("Accept", "image/*").get().build()).execute().use { res ->
            if (!res.isSuccessful) throw ApiException.from(res.code, res.body?.string().orEmpty())
            res.body!!.bytes()
        }
    }

    suspend fun plans(): List<Plan> {
        val arr = JSONArray(get("/v1/app/plans"))
        return (0 until arr.length()).map { i -> Plan.fromApi(arr.getJSONObject(i)) }
    }

    // ---- generation ----------------------------------------------------------------------------

    /** Run [templateSlug] on [photos] (slot name to picture) with [options] (name to value), wait for the result and return it. Credits are charged by the
     *  server when the run is accepted (the new balance goes to [onCharged] right away), and refunded
     *  by it if the job fails. */
    suspend fun generate(
        templateSlug: String,
        photos: List<Pair<String, Bitmap>>,
        options: Map<String, String>,
        video: Boolean = false,
        aspectRatio: String? = null,
        onCharged: (credits: Int) -> Unit = {},
    ): Generated {
        val form = withContext(Dispatchers.Default) {
            MultipartBody.Builder().setType(MultipartBody.FORM).apply {
                photos.forEach { (slot, photo) ->
                    val jpeg = ByteArrayOutputStream().also { photo.compress(Bitmap.CompressFormat.JPEG, 90, it) }.toByteArray()
                    addFormDataPart(slot, "$slot.jpg", jpeg.toRequestBody("image/jpeg".toMediaType()))
                }
                if (options.isNotEmpty()) addFormDataPart("variables", JSONObject(options).toString())
                if (!video && !aspectRatio.isNullOrBlank()) addFormDataPart("aspect_ratio", aspectRatio)
            }.build()
        }
        var job = JSONObject(send(request("/v1/app/templates/$templateSlug/generations").post(form).build()))
        if (job.has("credits") && !job.isNull("credits")) onCharged(job.getInt("credits"))
        val id = job.getString("id")
        val started = System.currentTimeMillis()
        while (job.getString("status") != "succeeded") {
            if (job.getString("status") == "failed") {
                val err = job.optJSONObject("error")
                throw ApiException(200, err?.str("code") ?: "failed", err?.str("message") ?: "generation failed")
            }
            val waited = System.currentTimeMillis() - started
            // the server gives a video up to 15 minutes
            if (waited > (if (video) 16 else 5) * 60_000) throw ApiException(0, "timeout", "the result is taking too long")
            delay(if (waited < 30_000) 2_000 else 5_000)
            job = JSONObject(get("/v1/app/generations/$id"))
        }
        val asset = job.getJSONArray("assets").getJSONObject(0)
        val url = asset.getString("url")
        val type = asset.str("mime_type").orEmpty()
        if (type.startsWith("video/") || type == "image/gif") {
            val file = download(url, if (type == "image/gif") ".gif" else ".mp4")
            val media = Media(file, isVideo = type != "image/gif")
            val still = withContext(Dispatchers.IO) { if (media.isVideo) firstFrame(file) else BitmapFactory.decodeFile(file.path) }
            if (still == null) {
                file.delete()
                throw ApiException(0, "bad_image", "couldn't read the result")
            }
            return Generated(still, id, media)
        }
        val image = withContext(Dispatchers.IO) {
            http.newCall(request(url).get().build()).execute().use { res ->
                if (!res.isSuccessful) throw ApiException.from(res.code, res.body?.string().orEmpty())
                val bytes = res.body!!.bytes()
                BitmapFactory.decodeByteArray(bytes, 0, bytes.size) ?: throw ApiException(0, "bad_image", "couldn't read the result")
            }
        }
        return Generated(image, id)
    }

    /** The picture [jobId] made, as a GIF (APPS_API.md, "GIFs"), in a temporary file. The first request draws it, which takes a few seconds. */
    suspend fun gif(jobId: String): File = download("/v1/app/generations/$jobId/gif", ".gif")

    /** Recent succeeded generations for this user (newest first), for restoring My Creations after reinstall. */
    suspend fun generations(limit: Int = 30): List<RemoteCreation> {
        val arr = JSONArray(get("/v1/app/generations?limit=$limit"))
        return (0 until arr.length()).mapNotNull { i ->
            val o = arr.getJSONObject(i)
            if (o.optString("status") != "succeeded") return@mapNotNull null
            val assets = o.optJSONArray("assets") ?: return@mapNotNull null
            if (assets.length() == 0) return@mapNotNull null
            val asset = assets.getJSONObject(0)
            val url = asset.str("url") ?: return@mapNotNull null
            val slug = o.optJSONObject("template")?.str("slug") ?: return@mapNotNull null
            val createdMs = o.str("created_at")?.let { iso ->
                runCatching { java.time.OffsetDateTime.parse(iso).toInstant().toEpochMilli() }.getOrNull()
            } ?: System.currentTimeMillis()
            RemoteCreation(
                jobId = o.getString("id"),
                templateSlug = slug,
                assetUrl = url,
                mimeType = asset.str("mime_type").orEmpty(),
                createdAtMs = createdMs,
            )
        }
    }

    /** Downloads a generation asset's raw bytes (image, GIF or video). */
    suspend fun downloadAsset(path: String): ByteArray = withContext(Dispatchers.IO) {
        http.newCall(request(path).header("Accept", "*/*").get().build()).execute().use { res ->
            if (!res.isSuccessful) throw ApiException.from(res.code, res.body?.string().orEmpty())
            res.body!!.bytes()
        }
    }

    /** Saves [path] to a temporary file, for the caller to move or delete. */
    private suspend fun download(path: String, suffix: String): File = withContext(Dispatchers.IO) {
        http.newCall(request(path).header("Accept", "*/*").get().build()).execute().use { res ->
            if (!res.isSuccessful) throw ApiException.from(res.code, res.body?.string().orEmpty())
            val file = File.createTempFile("result", suffix) // in the app's cache folder
            try {
                file.outputStream().use { out -> res.body!!.byteStream().copyTo(out) }
            } catch (e: Exception) {
                file.delete()
                throw e
            }
            file
        }
    }

    private fun firstFrame(video: File): Bitmap? {
        val reader = MediaMetadataRetriever()
        return try {
            reader.setDataSource(video.path)
            reader.getFrameAtTime(0)
        } catch (_: RuntimeException) { // not a video it can read
            null
        } finally {
            reader.release()
        }
    }

    /** Report a generated image as harmful (Google Play's AI-Generated Content policy). [reason]: one of
     *  sexual, violent, hateful, illegal, other. Reporting the same job again replaces the report. */
    suspend fun reportGeneration(jobId: String, reason: String, note: String?) {
        val body = JSONObject().put("reason", reason)
        if (!note.isNullOrBlank()) body.put("note", note.trim().take(1000))
        postJson("/v1/app/generations/$jobId/report", body)
    }

    // ---- parsing ------------------------------------------------------------------------------------

    private fun signedIn(body: String): SignedIn {
        val o = JSONObject(body)
        return SignedIn(o.getString("token"), account(o.getJSONObject("user")), o.optBoolean("is_new"))
    }

    private fun account(u: JSONObject): Account {
        val sub = u.optJSONObject("subscription")
        return Account(
            user = User(
                id = u.getString("id"),
                name = u.str("name"),
                email = u.str("email"),
                phone = u.str("phone"),
                photoUrl = u.str("photo_url"),
            ),
            credits = u.optInt("credits"),
            planId = sub?.getJSONObject("plan")?.str("id"),
            planName = sub?.getJSONObject("plan")?.str("name"),
            onTrial = sub?.optBoolean("trial") ?: false,
            periodEnd = sub?.str("current_period_end"),
            trialUsed = u.optBoolean("trial_used"),
            provider = sub?.str("provider"),
            cancelAtPeriodEnd = sub?.optBoolean("cancel_at_period_end") ?: false,
            unlimited = u.optJSONObject("unlimited")?.let(Unlimited::fromApi),
        )
    }

    companion object {
        /** What this version can do beyond one photo in and an image out: a picker for each of a style's
         *  photos, playing a video, and selling weekly and unlimited plans. The server hides styles that need anything else (docs/APPS_API.md, "Kinds of template"). */
        private const val FEATURES = "inputs,video_output,unlimited_plans,cashfree"
        private val JSON = "application/json".toMediaType()
    }
}

data class AppConfig(
    val googleEnabled: Boolean,
    val phoneEnabled: Boolean,
    val googleClientId: String?,
    /** `msg91` (Studio texts and checks the code) or `firebase` (Firebase does); null when phone is off. */
    val phoneProvider: String? = null,
    /** The Firebase project the app's phone sign-in must use, when [phoneProvider] is `firebase`. */
    val firebaseProjectId: String? = null,
    val requireLogin: Boolean,
    /** `none`, `razorpay` or `phonepe`. Only Razorpay checkout is built so far. */
    val paymentProvider: String = "none",
    /** Sell plans through Google Play Billing (Razorpay only via Play's billing choice screen). */
    val googlePlay: Boolean = false,
    /** One-time coin top-ups for people on a plan; null when none are on sale. */
    val topUp: TopUpOffer? = null,
    val subscribePrompt: SubscribePrompt = SubscribePrompt(),
)

/** The signed-in user as the server knows them: profile, balance and current plan. */
data class Account(
    val user: User,
    val credits: Int,
    val planId: String?,
    val planName: String?,
    val onTrial: Boolean = false,
    val periodEnd: String? = null,
    val trialUsed: Boolean = false,
    /** How the subscription was given: `manual`, `trial`, `razorpay` or `google_play` (paid, renews). */
    val provider: String? = null,
    /** A paid plan that was cancelled: it ends at [periodEnd] and isn't charged again. */
    val cancelAtPeriodEnd: Boolean = false,
    /** Set while the user is on an unlimited plan (not during its trial). */
    val unlimited: Unlimited? = null,
)

/** What Razorpay Checkout needs to open (public values only; autorev holds the secrets). */
data class RazorpayOrder(
    val keyId: String,
    val orderId: String,
    /** The payer the autopay mandate is for; null for a one-time payment, which sets up none. */
    val customerId: String?,
    val amount: Int,
    val currency: String,
    val name: String?,
    val email: String?,
    val phone: String?,
    val method: String?,
) {
    companion object {
        fun fromApi(r: JSONObject) = RazorpayOrder(
            keyId = r.getString("key_id"),
            orderId = r.getString("order_id"),
            customerId = r.str("customer_id"),
            amount = r.optInt("amount"),
            currency = r.optString("currency", "INR"),
            name = r.str("name"),
            email = r.str("email"),
            phone = r.str("phone"),
            method = r.str("method"),
        )
    }
}

/** A succeeded generation returned by `GET /v1/app/generations`. */
data class RemoteCreation(
    val jobId: String,
    val templateSlug: String,
    val assetUrl: String,
    val mimeType: String,
    val createdAtMs: Long,
)

/** Cashfree Subscription Checkout payload (from POST /v1/app/subscriptions when gateway=cashfree). */
data class CashfreeSubscriptionOrder(
    val environment: String,
    val subscriptionId: String,
    val subscriptionSessionId: String,
    val amount: Int,
    val currency: String,
    val name: String?,
    val email: String?,
    val phone: String?,
) {
    companion object {
        fun fromApi(c: JSONObject) = CashfreeSubscriptionOrder(
            environment = c.optString("environment", "SANDBOX"),
            subscriptionId = c.getString("subscription_id"),
            subscriptionSessionId = c.getString("subscription_session_id"),
            amount = c.optInt("amount"),
            currency = c.optString("currency", "INR"),
            name = c.str("name"),
            email = c.str("email"),
            phone = c.str("phone"),
        )
    }
}

/** Cashfree One-Time Checkout payload (from POST /v1/app/topups when gateway=cashfree). */
data class CashfreePaymentOrder(
    val environment: String,
    val orderId: String,
    val paymentSessionId: String,
    val amount: Int,
    val currency: String,
    val name: String?,
    val email: String?,
    val phone: String?,
) {
    companion object {
        fun fromApi(c: JSONObject) = CashfreePaymentOrder(
            environment = c.optString("environment", "SANDBOX"),
            orderId = c.getString("order_id"),
            paymentSessionId = c.getString("payment_session_id"),
            amount = c.optInt("amount"),
            currency = c.optString("currency", "INR"),
            name = c.str("name"),
            email = c.str("email"),
            phone = c.str("phone"),
        )
    }
}

/** A one-time purchase of coins. `status`: `pending`, `paid`, `failed` or `cancelled`. */
data class TopUp(
    val id: String,
    val status: String,
    val credits: Int,
    val error: String?,
    val razorpay: RazorpayOrder?,
    val cashfree: CashfreePaymentOrder? = null,
) {
    companion object {
        fun fromApi(o: JSONObject) = TopUp(
            id = o.getString("id"),
            status = o.getString("status"),
            credits = o.getInt("credits"),
            error = o.str("error"),
            razorpay = o.optJSONObject("razorpay")?.let(RazorpayOrder::fromApi),
            cashfree = o.optJSONObject("cashfree")?.let(CashfreePaymentOrder::fromApi),
        )
    }
}

/** One checkout attempt. `status`: `pending`, `active`, `failed` or `cancelled`. */
data class PaymentOrder(
    val id: String,
    val status: String,
    val planName: String?,
    val error: String?,
    val razorpay: RazorpayOrder?,
    val cashfree: CashfreeSubscriptionOrder? = null,
    /** What this checkout charges now (the trial price for a trial), in paise. */
    val amountMinor: Int = 0,
    val currency: String = "INR",
    /** Set when this checkout starts the paid trial. */
    val trialDays: Int? = null,
) {
    companion object {
        fun fromApi(o: JSONObject) = PaymentOrder(
            id = o.getString("id"),
            status = o.getString("status"),
            planName = o.optJSONObject("plan")?.str("name"),
            error = o.str("error"),
            razorpay = o.optJSONObject("razorpay")?.let(RazorpayOrder::fromApi),
            cashfree = o.optJSONObject("cashfree")?.let(CashfreeSubscriptionOrder::fromApi),
            amountMinor = o.optInt("amount_minor"),
            currency = o.optString("currency", "INR"),
            trialDays = o.optInt("trial_days").takeIf { it > 0 },
        )
    }
}

data class SignedIn(val token: String, val account: Account, val isNew: Boolean)

/** An error from the API (`{"error": {"code", "message", "details"}}`), or a network/client failure
 *  (status 0). Jobs that fail after being accepted use their job error code. */
class ApiException(
    val status: Int,
    val code: String,
    override val message: String,
    val details: JSONArray? = null,
) : Exception(message) {
    fun detailInt(key: String): Int? =
        details?.optJSONObject(0)?.takeIf { it.has(key) }?.optInt(key)

    companion object {
        fun from(status: Int, body: String): ApiException = runCatching {
            val e = JSONObject(body).getJSONObject("error")
            ApiException(status, e.optString("code", "error"), e.optString("message", "request failed"), e.optJSONArray("details"))
        }.getOrElse { ApiException(status, "http_$status", "request failed ($status)") }
    }
}

internal fun JSONObject.str(key: String): String? = if (!has(key) || isNull(key)) null else optString(key).ifEmpty { null }
