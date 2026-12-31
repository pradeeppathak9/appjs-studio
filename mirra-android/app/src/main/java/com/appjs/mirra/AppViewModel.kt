package com.appjs.mirra

import android.app.Activity
import android.app.Application
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.os.SystemClock
import android.os.Build
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.appjs.mirra.data.Account
import com.appjs.mirra.data.ApiClient
import com.appjs.mirra.data.ApiException
import com.appjs.mirra.data.ApiImageGenerator
import com.appjs.mirra.data.AppConfig
import com.appjs.mirra.data.CheckoutOutcome
import com.appjs.mirra.data.Covers
import com.appjs.mirra.data.Creation
import com.appjs.mirra.data.FirebasePhoneAuth
import com.appjs.mirra.data.GoogleAuth
import com.appjs.mirra.data.GoogleSignInResult
import com.appjs.mirra.data.ImageGenerator
import com.appjs.mirra.data.ImageUtils
import com.appjs.mirra.data.LocalStore
import com.appjs.mirra.data.MetaEvents
import com.appjs.mirra.data.OutputRatio
import com.appjs.mirra.data.PaymentOrder
import com.appjs.mirra.data.Plan
import com.appjs.mirra.data.PlayBilling
import com.appjs.mirra.data.PlayOffer
import com.appjs.mirra.data.PlayOutcome
import com.appjs.mirra.data.CashfreeCheckout
import com.appjs.mirra.data.QrPayment
import com.appjs.mirra.data.RazorpayCheckout
import com.appjs.mirra.data.RazorpayOrder
import com.appjs.mirra.data.TopUpOffer
import com.appjs.mirra.data.creditsLabel
import com.appjs.mirra.data.Unlimited
import com.appjs.mirra.data.UpiApp
import com.appjs.mirra.data.UpiApps
import com.appjs.mirra.data.ShareApp
import com.appjs.mirra.data.SignedIn
import com.appjs.mirra.data.StyleOption
import com.appjs.mirra.data.StylePreference
import com.appjs.mirra.data.StyleTemplate
import com.appjs.mirra.data.Templates
import com.android.billingclient.api.Purchase
import com.google.firebase.FirebaseNetworkException
import com.google.firebase.FirebaseTooManyRequestsException
import com.google.firebase.auth.FirebaseAuthException
import com.google.firebase.auth.FirebaseAuthInvalidCredentialsException
import com.google.firebase.auth.PhoneAuthCredential
import com.google.firebase.auth.PhoneAuthProvider
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.io.File
import java.io.IOException

/** App state. Accounts, credits, styles and plans come from AppJs Studio (app "restyle-ai"). */
class AppViewModel(app: Application) : AndroidViewModel(app) {
    private val store = LocalStore(app)
    private val api = ApiClient(BuildConfig.APPJS_BASE_URL, BuildConfig.APPJS_APP_KEY, store.deviceId) { store.token }
    private val googleAuth = GoogleAuth()
    private val meta = MetaEvents(app, store)
    private val firebase = FirebasePhoneAuth(app, BuildConfig.FIREBASE_API_KEY, BuildConfig.FIREBASE_APP_ID)
    private val generator: ImageGenerator = ApiImageGenerator(api)

    // --- Server config & session -------------------------------------------
    var config by mutableStateOf<AppConfig?>(null)
        private set
    /** The first try at loading [config] has finished (it may have failed). */
    var configLoaded by mutableStateOf(false)
        private set
    val googleEnabled get() = config?.let { it.googleEnabled && !it.googleClientId.isNullOrBlank() } ?: false
    /** Phone sign-in is on in AppJs Studio. */
    val phoneEnabled get() = config?.phoneEnabled == true
    val countryCode = "+91"
    var user by mutableStateOf(store.user.takeIf { store.token != null })
        private set
    val isLoggedIn get() = user != null
    /** Debug-only emulator preview: skips login so the UI flow can be inspected immediately. */
    val emulatorPreview: Boolean = BuildConfig.DEBUG && (
        Build.FINGERPRINT.contains("generic", ignoreCase = true) ||
            Build.FINGERPRINT.contains("emulator", ignoreCase = true) ||
            Build.MODEL.contains("Emulator", ignoreCase = true) ||
            Build.MODEL.contains("sdk_gphone", ignoreCase = true) ||
            Build.HARDWARE.contains("ranchu", ignoreCase = true) ||
            Build.HARDWARE.contains("goldfish", ignoreCase = true)
        )
    var debugPreviewGuest by mutableStateOf(false)
        private set
    val canEnterHome: Boolean get() = isLoggedIn || emulatorPreview || (BuildConfig.DEBUG && debugPreviewGuest)

    /** Phone number being typed on the phone-login path (10 digits). */
    var phone by mutableStateOf("")
        private set
    private var challengeId: String? = null
    /** Firebase phone sign-in: the code's verification id, the token to resend it, and the number it went to. */
    private var verificationId: String? = null
    private var resendToken: PhoneAuthProvider.ForceResendingToken? = null
    private var firebasePhone: String? = null
    /** Where to go once Firebase verifies the number, which can happen without the user typing a code. */
    private var onFirebaseSignedIn: (() -> Unit)? = null
    private var firebaseSigningIn = false
    var busy by mutableStateOf(false)
        private set
    var error by mutableStateOf<String?>(null)
        private set

    // --- Credits, plans, catalog -------------------------------------------
    var credits by mutableStateOf(0)
        private set
    private var planId by mutableStateOf<String?>(null)
    var planName by mutableStateOf<String?>(null)
        private set
    val plans = mutableStateListOf<Plan>()
    var onTrial by mutableStateOf(false)
        private set
    var trialUsed by mutableStateOf(false)
        private set
    /** ISO time the current subscription (or trial) ends. */
    var periodEnd by mutableStateOf<String?>(null)
        private set
    /** `manual`, `trial` or `razorpay` (a paid plan that renews on its own). */
    var subscriptionProvider by mutableStateOf<String?>(null)
        private set
    /** A paid plan that was cancelled: it ends at [periodEnd] and won't renew. */
    var cancelAtPeriodEnd by mutableStateOf(false)
        private set
    /** The unlimited plan the user is on, if any: creations it covers cost no coins, up to its limits. */
    var unlimited by mutableStateOf<Unlimited?>(null)
        private set
    /** [t] costs no coins on the user's plan. */
    fun covers(t: StyleTemplate): Boolean = unlimited?.let { !t.video || it.videos } ?: false

    // --- Buying a plan (Google Play, or Razorpay through AppJs Studio) ---------------------
    /** Plans are sold through Google Play Billing (Razorpay only through Play's choice screen). */
    val playEnabled get() = config?.googlePlay == true && !BuildConfig.UPI_DIRECT
    /** A build made with -PupiDirect=true, never on Play: plans are bought with UPI Autopay (Razorpay or Cashfree). */
    val upiDirect get() = BuildConfig.UPI_DIRECT && config?.paymentProvider in AUTOREV_GATEWAYS
    val isCashfree get() = config?.paymentProvider == "cashfree"
    private val playBilling by lazy { PlayBilling(getApplication()) }
    /** Play's offer for each plan sold on Play, by plan id (loaded with the plans). */
    private val playOffers = mutableStateMapOf<String, PlayOffer>()
    /**
     * The app sells plans only when Studio has Google Play on. Play's payments policy doesn't let a
     * Play app open its own checkout, so Razorpay runs only when picked on Play's choice screen.
     * With Play off, the app shows "coming soon". The paid trial (e.g. ₹49 for 7 days) is bought the
     * same way: Play's introductory offer, or Studio's trial price on a Razorpay checkout.
     * An [upiDirect] build isn't a Play app, so it opens Razorpay's checkout itself.
     */
    val paymentsEnabled get() = playEnabled || upiDirect
    /**
     * Coins on sale, to anyone signed in. Only in an [upiDirect] build, since on Play they would have to be
     * in-app products.
     */
    val topUpOffer: TopUpOffer? get() = config?.topUp?.takeIf { upiDirect }
    /** A paid plan that will renew: nothing to buy, cancel from the profile. */
    val hasRenewingPlan get() = subscriptionProvider in PAID && !cancelAtPeriodEnd
    /** On a paid Razorpay trial (UPI Autopay) and can jump straight to the full plan today. */
    val canUpgradeFromTrial: Boolean
        get() = upiDirect && onTrial && !cancelAtPeriodEnd && plans.isNotEmpty()
    /** Cheapest style's coin cost (or 1 before the catalog loads). */
    val minStyleCredits: Int get() = Templates.all.minOfOrNull { it.credits }?.coerceAtLeast(1) ?: 1
    /** Active full subscription (non-trial, non-cancelled). */
    val hasActiveSubscription: Boolean
        get() = hasPlan && !onTrial && !cancelAtPeriodEnd && subscriptionProvider != "trial"
    /**
     * On a paid plan with coins, and an unlimited one is on sale: it can be bought right away, and replaces the
     * current plan (APPS_API.md, "Moving up"). Not for a plan bought on Google Play, which Studio can't end.
     */
    val canUpgradeToUnlimited: Boolean
        get() = upiDirect && unlimited == null && hasActiveSubscription && subscriptionProvider != "google_play" &&
            plans.any { it.unlimited }
    /** Top-ups are offered only to active subscribers who have run out of coins. */
    val canTopUp: Boolean
        get() = unlimited == null && topUpOffer != null && hasActiveSubscription && credits < minStyleCredits
    /** Active subscriber short of coins for the open style on UploadScreen. */
    val canTopUpForTemplate: Boolean
        get() = topUpOffer != null && hasActiveSubscription && !canAfford
    /**
     * Razorpay's payment details (method, email, mobile) are asked for on the Subscribe screen. An
     * [upiDirect] build has no method to choose, so it shows only the email / mobile, above the button.
     */
    val showPayDetails get() = razorpayPicked
    /** The user picked alternative billing (Cashfree/Razorpay) on Play's choice screen. */
    private var razorpayPicked by mutableStateOf(false)
    /** External transaction token returned by Play User Choice Billing while collecting payer phone. */
    private var pendingPlayToken: String? = null
    /** "upi" (UPI Autopay) or "card". */
    var payMethod by mutableStateOf("upi")
    /** UPI apps on this phone: the payer picks one to pay in ([upiDirect]). */
    var upiApps by mutableStateOf<List<UpiApp>>(emptyList())
        private set

    /** Look for UPI apps again: one can be installed while Restyle is in the background. */
    fun checkUpi() {
        upiApps = UpiApps.find(getApplication())
    }

    private var upiChoice by mutableStateOf(store.upiApp)
    /** The app the pay button opens: the one last chosen, else the best known. Null when the phone has none. */
    val upiApp: UpiApp? get() = upiApps.firstOrNull { it.packageName == upiChoice } ?: upiApps.firstOrNull()

    fun chooseUpiApp(app: UpiApp) {
        upiChoice = app.packageName
        store.upiApp = app.packageName
    }
    /** The gateway needs a mobile number, which a Google account lacks. (A missing email is Studio's to fill in.) */
    val needPhone get() = user?.phone.isNullOrBlank()
    var payerPhone by mutableStateOf(store.payerPhone)
        private set
    /** A non-error outcome to show on the Subscribe screen ("Payment cancelled", "confirming"). */
    var notice by mutableStateOf<String?>(null)
        private set
    var paying by mutableStateOf(false)
        private set
    /** Title + subtitle for the on-screen payment progress bar while [paying] is true. */
    var payingStatus by mutableStateOf<Pair<String, String>?>(null)
        private set
    var cancelling by mutableStateOf(false)
        private set
    var cancelError by mutableStateOf<String?>(null)
        private set
    var deleting by mutableStateOf(false)
        private set
    var deleteError by mutableStateOf<String?>(null)
        private set

    // --- The Subscribe screen opening by itself --------------------------------------------
    /** The account has been loaded from the server this run (so "no plan" is real, not just unknown). */
    private var accountLoaded by mutableStateOf(false)
    private enum class Opening { SignIn, App }
    /** Why the Subscribe screen may open, until [settleOpening] has asked Studio's settings about it. */
    private var opening: Opening? = if (isLoggedIn) Opening.App else null
    /** How long the app was away, for [Opening.App]; a launch counts as forever. */
    private var awayMs = Long.MAX_VALUE
    /** When the app went to the background, and whether Home was showing; 0 while it's in front. */
    private var hiddenAt = 0L
    private var hiddenOnHome = false
    /** Back from the background: Studio's settings may have changed. */
    private var returned = false
    /** The Subscribe screen should open now, over Home. */
    var subscribeDue by mutableStateOf(false)
        private set

    /** The app went to the background. [onHome]: with nothing over Home, so a return may open Subscribe. */
    fun onHidden(onHome: Boolean) {
        hiddenAt = SystemClock.elapsedRealtime()
        hiddenOnHome = onHome
    }

    /** The app is in front again. [refresh] follows. */
    fun onShown() {
        if (hiddenAt == 0L) return
        val away = SystemClock.elapsedRealtime() - hiddenAt
        hiddenAt = 0L
        returned = true
        if (!isLoggedIn || !hiddenOnHome) return
        // Left again before the last opening was settled: that one still counts
        awayMs = if (opening == null) away else maxOf(awayMs, away)
        if (opening == null) opening = Opening.App
    }

    /**
     * With the account and Studio's settings just loaded: open the Subscribe screen if Studio says so
     * (App settings, Plans, Subscribe screen), for someone with no plan (an old free trial doesn't count)
     * when plans are on sale here.
     */
    private fun settleOpening() {
        val why = opening ?: return
        val prompt = config?.subscribePrompt ?: return
        if (!isLoggedIn || !accountLoaded || plans.isEmpty()) return
        opening = null
        val on = when (why) {
            Opening.SignIn -> prompt.afterLogin
            Opening.App -> prompt.onOpen && awayMs >= prompt.reopenMinutes * 60_000L
        }
        subscribeDue = on && paymentsEnabled && !paying && (planId == null || subscriptionProvider == "trial")
    }

    /** The Subscribe screen opened, or the user is already somewhere else. */
    fun subscribeShown() { subscribeDue = false }

    /** Buying [p] now starts its paid trial. */
    fun startsTrial(p: Plan): Boolean = !trialUsed && p.trialEnabled

    /** On a plan or trial, whether or not that plan is still on offer. */
    val hasPlan: Boolean get() = planId != null
    /** The user's current plan, when it's one of the plans on offer. */
    val plan: Plan? get() = plans.firstOrNull { it.id == planId }
    var catalogLoading by mutableStateOf(false)
        private set
    var catalogError by mutableStateOf<String?>(null)
        private set

    /** The signed-in account's creations (kept on this phone, per account). */
    val creations = mutableStateListOf<Creation>().apply { addAll(store.loadCreations(user?.id)) }
    private var syncingCreations = false

    // --- Mirra AI: Style preference, saved "My Model" photo, and Share-to-Try-On -----------
    var stylePreference by mutableStateOf(store.stylePreference)
        private set
    var onboardingDone by mutableStateOf(store.onboardingDone)
        private set
    var myModelPath by mutableStateOf(store.myModelPath)
        private set
    var myModelBitmap by mutableStateOf<Bitmap?>(null)
        private set
    /** An outfit screenshot shared into Mirra AI from Myntra, Ajio, Zara, Pinterest, or Gallery. */
    var pendingSharedOutfit by mutableStateOf<Uri?>(null)
        private set
    val tryOnTemplate: StyleTemplate? get() = Templates.tryOnHero

    // --- New-creation draft --------------------------------------------
    var templateId by mutableStateOf("")
        private set
    val template: StyleTemplate get() = Templates.byId(templateId) ?: Templates.first
    var ratio by mutableStateOf(OutputRatio.Portrait)
    /** The photos picked, by slot position (see [selectTemplate] for what a change of style keeps). */
    private val photos = mutableStateMapOf<Int, Bitmap>()
    /** Option values the person changed, by "style/option". */
    private val optionValues = mutableStateMapOf<String, String>()
    /** The creation the [photos] beyond the main one belong to. */
    private var photosFor: String? = null
    var generating by mutableStateOf(false)
        private set

    // --- Result being viewed -------------------------------------------
    var current by mutableStateOf<Creation?>(null)
        private set
    var currentOriginal by mutableStateOf<Bitmap?>(null)
        private set
    var currentResult by mutableStateOf<Bitmap?>(null)
        private set
    /** The result screen shows, saves and shares the GIF rather than the picture. */
    var showGif by mutableStateOf(false)
    var makingGif by mutableStateOf(false)
        private set

    private var loadingConfigAndPlans = false

    init {
        Covers.fetch = api::cover
        Covers.dir = File(app.cacheDir, "covers")
        if (emulatorPreview && !isLoggedIn) credits = 50
        viewModelScope.launch {
            myModelPath?.let { path -> myModelBitmap = store.loadBitmap(path) }
            ensureConfigAndPlans()
            if (canEnterHome) refresh()
        }
    }

    fun selectStylePreference(pref: StylePreference) {
        stylePreference = pref
        store.stylePreference = pref
    }

    fun completeOnboarding() {
        onboardingDone = true
        store.onboardingDone = true
    }

    fun enterDebugPreview() {
        if (!BuildConfig.DEBUG) return
        debugPreviewGuest = true
        if (!isLoggedIn && credits == 0) credits = 50
        refresh()
    }

    fun setMyModel(uri: Uri) {
        viewModelScope.launch {
            runCatching { ImageUtils.decode(getApplication(), uri) }
                .onSuccess { bmp ->
                    val path = store.saveMyModel(bmp)
                    myModelPath = path
                    myModelBitmap = bmp
                    error = null
                }
                .onFailure { error = "Couldn't save that model photo." }
        }
    }

    fun setMyModel(bitmap: Bitmap) {
        myModelBitmap = bitmap
        error = null
        viewModelScope.launch {
            runCatching { store.saveMyModel(bitmap) }
                .onSuccess { path -> myModelPath = path }
                .onFailure { error = "Couldn't save that model photo." }
        }
    }

    fun clearMyModel() {
        store.clearMyModel()
        myModelPath = null
        myModelBitmap = null
    }

    val modelStudioTemplate: StyleTemplate? get() = Templates.modelStudioTemplate

    fun onSharedOutfitReceived(uri: Uri) {
        pendingSharedOutfit = uri
    }

    fun consumeSharedOutfit(): Uri? = pendingSharedOutfit.also { pendingSharedOutfit = null }

    fun shareCompare(left: Creation, right: Creation, onIntent: (Intent) -> Unit) {
        viewModelScope.launch {
            store.exportCompareIntent(left, right)?.let(onIntent)
        }
    }

    /** Retry loading app config and plans whenever either is missing (e.g. cold start happened offline). */
    fun ensureBillingLoaded() {
        if (config != null && plans.isNotEmpty()) return
        if (loadingConfigAndPlans) return
        viewModelScope.launch { ensureConfigAndPlans() }
    }

    private suspend fun ensureConfigAndPlans() {
        if (loadingConfigAndPlans) return
        loadingConfigAndPlans = true
        try {
            val hadConfig = config != null
            if (config == null) {
                runCatching { api.config() }.onSuccess { config = it }
            }
            configLoaded = true
            val configJustLoaded = !hadConfig && config != null
            if (configJustLoaded && paymentsEnabled && config?.paymentProvider == "razorpay") {
                runCatching { RazorpayCheckout.preload(getApplication()) }
            }
            if (plans.isEmpty() || configJustLoaded) {
                loadPlans()
            }
            if (configJustLoaded && isLoggedIn && paymentsEnabled && config?.paymentProvider in AUTOREV_GATEWAYS) {
                checkPendingOrder()
            }
        } finally {
            loadingConfigAndPlans = false
        }
    }

    /** There's something to show on the first screen: the styles (or why there are none), or sign-in. */
    val firstScreenReady: Boolean
        get() = if (canEnterHome) Templates.all.isNotEmpty() || catalogError != null else configLoaded

    fun clearError() { error = null }

    // ---- session ---------------------------------------------------------------------------

    /** Reload the account (balance, plan) and the styles. Call on start and when the app resumes. */
    fun refresh() {
        viewModelScope.launch {
            if (returned && config != null && !paying) {
                returned = false
                runCatching { api.config() }.onSuccess { config = it }
                loadPlans()
            }
            if (config == null || plans.isEmpty()) ensureConfigAndPlans()
            if (!canEnterHome) return@launch
            if (isLoggedIn) {
                if (playEnabled) syncPlayPurchases()
                if (!paying) reportOrder()
                runCatching { api.me() }
                    .onSuccess {
                        apply(it)
                        settleOpening()
                    }
                    .onFailure(::handleBackground)
                loadTemplates()
                syncCreations()
            } else {
                // Emulator preview mode (debug build, signed out): load live catalog with X-App-Key.
                loadTemplates()
            }
        }
    }

    /** Pull recent succeeded generations from Studio so reinstalling doesn't wipe My Creations. */
    private fun syncCreations() {
        val uid = user?.id ?: return
        if (syncingCreations) return
        syncingCreations = true
        viewModelScope.launch {
            try {
                val remote = runCatching { api.generations(30) }.getOrNull() ?: return@launch
                val localIds = creations.mapNotNull { it.jobId }.toSet()
                val missing = remote.filter { it.jobId !in localIds }.take(20)
                if (missing.isEmpty()) return@launch
                val added = mutableListOf<Creation>()
                for (r in missing) {
                    if (user?.id != uid) return@launch
                    val bytes = runCatching { api.downloadAsset(r.assetUrl) }.getOrNull() ?: continue
                    store.addSyncedCreation(bytes, r.mimeType, r.jobId, r.templateSlug, r.createdAtMs, uid)?.let(added::add)
                }
                if (added.isNotEmpty() && user?.id == uid) {
                    val merged = (creations + added).distinctBy { it.jobId ?: it.id }.sortedByDescending { it.createdAt }
                    creations.clear()
                    creations.addAll(merged)
                }
            } finally {
                syncingCreations = false
            }
        }
    }

    private suspend fun loadTemplates() {
        catalogLoading = Templates.all.isEmpty()
        runCatching { api.templates() }
            .onSuccess {
                Templates.all = it
                catalogError = null
                if (Templates.byId(templateId) == null) templateId = Templates.first.id
                val pictures = it.mapNotNull { t -> t.coverUrl } + it.mapNotNull { t -> t.coverGifUrl } + it.mapNotNull { t -> t.beforeUrl }
                viewModelScope.launch { Covers.prefetch(pictures) }
            }
            .onFailure {
                handleBackground(it)
                catalogError = messageFor(it)
            }
        catalogLoading = false
    }

    private suspend fun loadPlans() {
        val loaded = runCatching { api.plans() }.getOrNull() ?: return
        if (playEnabled) {
            val offers = runCatching { playBilling.offers(loaded) }.getOrDefault(emptyMap())
            playOffers.clear()
            playOffers.putAll(offers)
            plans.clear()
            // Play's price is what the user pays here. Play leaves the trial offer out for a Google account
            // that already used it: then the plan is sold (and shown) at its full price.
            plans.addAll(
                loaded.map { p ->
                    offers[p.id]?.let {
                        p.copy(
                            price = it.price,
                            trialEnabled = p.trialEnabled && it.trialToken != null,
                            trialPrice = it.trialPrice ?: p.trialPrice,
                        )
                    } ?: p
                },
            )
        } else {
            plans.clear()
            plans.addAll(loaded)
        }
    }

    private fun apply(a: Account) {
        user = a.user
        store.user = a.user
        credits = a.credits
        planId = a.planId
        planName = a.planName
        onTrial = a.onTrial
        trialUsed = a.trialUsed
        periodEnd = a.periodEnd
        subscriptionProvider = a.provider
        cancelAtPeriodEnd = a.cancelAtPeriodEnd
        unlimited = a.unlimited
        accountLoaded = true
    }

    private suspend fun signedIn(s: SignedIn, onSignedIn: () -> Unit) {
        store.token = s.token
        if (s.isNew) meta.signedUp()
        apply(s.account)
        creations.clear()
        creations.addAll(store.loadCreations(s.account.user.id))
        onSignedIn()
        opening = Opening.SignIn
        settleOpening()
        loadTemplates()
    }

    /** A 401 while signed in: the session ended (expired, blocked, signed out elsewhere). */
    private fun handleBackground(e: Throwable) {
        if (e is ApiException && e.status == 401 && store.token != null) endSession()
    }

    private fun endSession() {
        store.clearSession()
        firebase.signOut()
        user = null
        creations.clear()
        current = null
        currentOriginal = null
        currentResult = null
        credits = 0
        planId = null
        planName = null
        onTrial = false
        trialUsed = false
        periodEnd = null
        subscriptionProvider = null
        cancelAtPeriodEnd = false
        unlimited = null
        opening = null
        subscribeDue = false
        payerPhone = ""
        razorpayPicked = false
        pendingPlayToken = null
        notice = null
        accountLoaded = false
        photos.clear()
        optionValues.clear()
        Templates.all = emptyList()
    }

    // ---- phone sign-in -------------------------------------------------------------------------

    fun onPhoneChange(input: String) {
        phone = input.filter { it.isDigit() }.take(10)
        error = null
    }

    val formattedPhone: String get() = formatPhone(phone)

    fun formatPhone(p: String) = if (p.length > 5) p.substring(0, 5) + " " + p.substring(5) else p

    /** "+919876543210" -> "98765 43210" for display next to [countryCode]. */
    fun displayPhone(e164: String): String = formatPhone(e164.removePrefix(countryCode))

    /** Phone codes come from Firebase rather than Studio (set per app in AppJs Studio). */
    private val usesFirebase get() = config?.phoneProvider == "firebase"

    /**
     * Text a code to [phone]. [onSent] opens the code screen; [onSignedIn] runs if Firebase verifies the
     * number by itself (it can read the SMS). [context] must be the Activity (Firebase may show a check).
     */
    fun sendOtp(context: Context, onSent: () -> Unit, onSignedIn: () -> Unit) {
        if (phone.length != 10 || busy) return
        if (usesFirebase) return sendFirebaseOtp(context, onSent, onSignedIn)
        viewModelScope.launch {
            busy = true
            error = null
            runCatching { api.sendOtp(phone) }
                .onSuccess { challengeId = it; onSent() }
                .onFailure { error = messageFor(it) }
            busy = false
        }
    }

    fun verifyOtp(code: String, onVerified: () -> Unit) {
        if (usesFirebase) {
            val id = verificationId ?: return
            if (busy) return
            onFirebaseSignedIn = onVerified
            return finishFirebase(firebase.credential(id, code))
        }
        val id = challengeId ?: return
        if (busy) return
        viewModelScope.launch {
            busy = true
            error = null
            runCatching { api.verifyOtp(id, code) }
                .onSuccess { signedIn(it, onVerified) }
                .onFailure { error = messageFor(it) }
            busy = false
        }
    }

    private fun sendFirebaseOtp(context: Context, onSent: () -> Unit, onSignedIn: () -> Unit) {
        val projectId = config?.firebaseProjectId
        val activity = context as? Activity
        if (!firebase.configured || projectId.isNullOrBlank() || activity == null) {
            error = "Phone sign-in isn't set up in this version of the app." +
                if (googleEnabled) " Continue with Google instead." else ""
            return
        }
        val number = countryCode + phone
        val resend = resendToken.takeIf { firebasePhone == number }
        busy = true
        error = null
        onFirebaseSignedIn = onSignedIn
        firebase.start(activity, projectId, number, resend, object : FirebasePhoneAuth.Listener {
            override fun onCodeSent(verificationId: String, resendToken: PhoneAuthProvider.ForceResendingToken) {
                this@AppViewModel.verificationId = verificationId
                this@AppViewModel.resendToken = resendToken
                firebasePhone = number
                busy = false
                onSent()
            }

            override fun onVerified(credential: PhoneAuthCredential) {
                firebasePhone = number
                busy = false
                finishFirebase(credential)
            }

            override fun onFailed(e: Exception) {
                busy = false
                error = messageFor(e)
            }
        })
    }

    /** Sign in to Firebase with [credential], then trade its ID token for a Studio session. */
    private fun finishFirebase(credential: PhoneAuthCredential) {
        val projectId = config?.firebaseProjectId ?: return
        val number = firebasePhone ?: return
        // Firebase can read the SMS while the user is typing it: sign in once.
        if (firebaseSigningIn || isLoggedIn) return
        firebaseSigningIn = true
        viewModelScope.launch {
            busy = true
            error = null
            runCatching { api.signInWithFirebase(firebase.idToken(projectId, number, credential)) }
                .onSuccess {
                    firebase.signOut()
                    verificationId = null
                    resendToken = null
                    firebasePhone = null
                    val next = onFirebaseSignedIn ?: {}
                    onFirebaseSignedIn = null
                    signedIn(it, next)
                }
                .onFailure { error = messageFor(it) }
            busy = false
            firebaseSigningIn = false
        }
    }

    // ---- Google sign-in ------------------------------------------------------------------------

    /** [activityContext] must be the Activity: the Google account picker shows over it. */
    fun signInWithGoogle(activityContext: Context, onSignedIn: () -> Unit) {
        val clientId = config?.googleClientId
        if (busy || clientId.isNullOrBlank()) return
        viewModelScope.launch {
            busy = true
            error = null
            when (val r = googleAuth.signIn(activityContext, clientId)) {
                is GoogleSignInResult.Success ->
                    runCatching { api.signInWithGoogle(r.idToken) }
                        .onSuccess { signedIn(it, onSignedIn) }
                        .onFailure { error = messageFor(it) }
                GoogleSignInResult.Cancelled -> Unit
                is GoogleSignInResult.Failed -> error = r.message
            }
            busy = false
        }
    }

    fun logout(context: Context) {
        viewModelScope.launch {
            runCatching { api.logout() }
            googleAuth.signOut(context)
            endSession()
            phone = ""
            error = null
        }
    }

    /** Deletes the account on the server (required by Play), then signs out and clears this device's
     *  creations. Studio revokes a renewing plan before it deletes the account. */
    fun deleteAccount(context: Context, onDeleted: () -> Unit) {
        if (deleting) return
        viewModelScope.launch {
            deleting = true
            deleteError = null
            runCatching { api.deleteMe() }.onSuccess {
                googleAuth.signOut(context)
                user?.id?.let { store.clearCreations(it) }
                creations.clear()
                endSession()
                phone = ""
                error = null
                onDeleted()
            }.onFailure { deleteError = messageFor(it) }
            deleting = false
        }
    }

    // ---- creating ------------------------------------------------------------------------------

    fun selectTemplate(id: String) {
        val old = template
        templateId = id
        val new = template
        if (new.id != old.id) {
            val kept = new.slots.indices.mapNotNull { i ->
                val from = if (i == new.mainSlot) old.mainSlot else old.slots.indexOfFirst { it.name == new.slots[i].name }
                photos[from].takeIf { i == new.mainSlot || from != old.mainSlot }?.let { i to it }
            }
            photos.clear()
            photos.putAll(kept)
        }
        // Auto-attach the user's saved "My Model" photo to the main slot for true 1-tap try-on
        // (skip for Studio Model creator so the user uploads a fresh selfie/portrait cleanly).
        if (!new.modelStudio && new.mainSlot !in photos) {
            myModelBitmap?.let { photos[new.mainSlot] = it }
        }
    }

    fun photo(slot: Int): Bitmap? = photos[slot]

    /** Every photo the style can't do without is there (and at least one). */
    val photosReady: Boolean
        get() = template.slots.let { slots ->
            slots.indices.any { it in photos } && slots.indices.all { it in photos || !slots[it].required }
        }

    fun option(o: StyleOption): String = optionValues["${template.id}/${o.name}"] ?: o.initial

    fun setOption(o: StyleOption, value: String) { optionValues["${template.id}/${o.name}"] = value.take(o.maxLength) }

    fun loadPhoto(uri: Uri, slot: Int) {
        viewModelScope.launch {
            runCatching { ImageUtils.decode(getApplication(), uri) }
                .onSuccess { bmp ->
                    photos[slot] = bmp
                    error = null
                    // Save the user's first base portrait automatically as "My Model" for future 1-tap try-ons.
                    if (slot == template.mainSlot && myModelBitmap == null && !template.modelStudio) {
                        val path = store.saveMyModel(bmp)
                        myModelPath = path
                        myModelBitmap = bmp
                    }
                }
                .onFailure { error = "Couldn't open that photo." }
        }
    }

    fun clearPhoto(slot: Int) { photos.remove(slot) }

    fun clearPhotos() { photos.clear() }

    fun newCameraUri(): Uri = store.newCameraUri()

    val canAfford get() = covers(template) || credits >= template.credits

    fun generate(onDone: () -> Unit) {
        if (generating || !canAfford || !photosReady) return
        val t = template
        val sent = t.slots.mapIndexedNotNull { i, slot -> photos[i]?.let { slot.name to it } }
        val main = photos[t.mainSlot] ?: sent.first().second
        val options = t.options.associate { it.name to option(it) }
        val r = if (t.video) OutputRatio.Story else ratio // a video follows the photo's own shape
        viewModelScope.launch {
            generating = true
            error = null
            runCatching {
                // the server charged the run: show its new balance now, not after the image is ready
                val generated = generator.generate(sent, t, r, options) { left -> credits = left }
                val result = generated.image
                val original = main
                val c = store.addCreation(original, result, generated.jobId, t, r, user?.id, generated.media)
                creations.add(0, c)
                current = c
                showGif = c.gifPath != null
                photosFor = c.id
                currentOriginal = original
                currentResult = result
            }.onSuccess { onDone() }
                .onFailure {
                    handleBackground(it)
                    error = messageFor(it)
                }
            // the server charged (or refunded) the credits: show its balance
            runCatching { api.me() }.onSuccess(::apply)
            generating = false
        }
    }

    /** Report the open creation's image as harmful, for the app's admins to review (Google Play's
     *  AI-Generated Content policy). [onDone] gets whether the report was sent. */
    fun reportCurrent(reason: String, note: String, onDone: (Boolean) -> Unit) {
        val jobId = current?.jobId ?: return onDone(false)
        viewModelScope.launch {
            runCatching { api.reportGeneration(jobId, reason, note) }
                .onSuccess { onDone(true) }
                .onFailure { handleBackground(it); onDone(false) }
        }
    }

    fun openCreation(c: Creation) {
        current = c
        showGif = c.gifPath != null
        currentOriginal = null
        currentResult = null
        viewModelScope.launch {
            currentResult = store.loadBitmap(c.resultPath)
            currentOriginal = store.loadBitmap(c.originalPath)
        }
    }

    /** Whether the open creation can be turned into a GIF: Studio decides, style by style. */
    val canMakeGif: Boolean
        get() = current?.let { it.gifPath == null && it.videoPath == null && it.jobId != null && Templates.byId(it.templateId)?.gif == true } ?: false

    /** Gets the open creation's GIF from Studio, free of coins, and shows it. */
    fun makeGif(onFailed: () -> Unit) {
        val c = current ?: return
        val jobId = c.jobId ?: return
        if (makingGif) return
        makingGif = true
        viewModelScope.launch {
            runCatching { store.addGif(c, api.gif(jobId)) }
                .onSuccess { made ->
                    val i = creations.indexOfFirst { it.id == made.id }
                    if (i >= 0) creations[i] = made
                    if (current?.id == made.id) {
                        current = made
                        showGif = true
                    }
                }
                .onFailure { handleBackground(it); onFailed() }
            makingGif = false
        }
    }

    /** "Try another style" from the result screen: reuse the original photo (or the generated Studio Model). */
    fun restyleCurrent(templateId: String? = null) {
        val c = current ?: return
        val fromModelStudio = Templates.byId(c.templateId)?.modelStudio == true
        if (c.id != photosFor) photos.clear() // the others were for another creation
        selectTemplate(templateId ?: c.templateId)
        ratio = c.ratio
        val base = if (fromModelStudio && templateId != null && templateId != c.templateId) {
            currentResult ?: currentOriginal
        } else {
            currentOriginal
        }
        base?.let { photos[template.mainSlot] = it }
    }

    fun saveCurrent(onResult: (Boolean) -> Unit) {
        val c = current ?: return
        viewModelScope.launch { onResult(store.saveToGallery(c, showGif)) }
    }

    fun shareIntent(app: ShareApp? = null): Intent? = current?.let { store.shareIntent(it, showGif, app) }

    // ---- plans ---------------------------------------------------------------------------------

    fun clearNotice() { notice = null }

    fun onPayerPhoneChange(v: String) { payerPhone = v.filter { it.isDigit() }.take(10); error = null }

    /**
     * Buy [p]. With Google Play on (APPS_API.md, "Buying a plan (Google Play)"), Play's purchase flow
     * runs and Studio verifies the purchase; a Razorpay pick on Play's choice screen goes to
     * [payWithRazorpay] with Play's token. With Play off, nothing is sold in the app (Play's payments
     * policy). An [upiDirect] build pays in [upiApp], which the payer picked, or by QR code with [qrTerms]
     * under it. [onDone] runs once the plan is active.
     */
    fun subscribe(
        activity: Activity,
        p: Plan,
        upiApp: UpiApp? = null,
        qrTerms: String? = null,
        skipTrial: Boolean = false,
        onDone: () -> Unit,
    ) {
        if (!paymentsEnabled) {
            error = "The ${p.title} plan isn't on sale in the app yet. It's coming soon."
            refresh()
            return
        }
        if (paying) return
        error = null
        notice = null
        if (upiDirect) {
            viewModelScope.launch {
                paying = true
                try {
                    payWithRazorpay(activity, p, onDone, playToken = null, upiApp = upiApp, qrTerms = qrTerms, skipTrial = skipTrial)
                } finally {
                    paying = false
                    payingStatus = null
                }
            }
            return
        }
        if (playEnabled) {
            if (razorpayPicked && pendingPlayToken != null) {
                viewModelScope.launch {
                    paying = true
                    try {
                        payWithRazorpay(activity, p, onDone, pendingPlayToken, skipTrial = skipTrial)
                    } catch (e: Exception) {
                        if (e is kotlinx.coroutines.CancellationException) throw e
                        handleBackground(e)
                        error = messageFor(e)
                    } finally {
                        paying = false
                    }
                }
                return
            }
            val offer = playOffers[p.id]
            val accountId = user?.id
            if (offer == null || accountId == null) {
                error = "The ${p.title} plan isn't available on Google Play right now. Try again later."
                viewModelScope.launch { loadPlans() }
                return
            }
            viewModelScope.launch {
                paying = true
                try {
                    when (val outcome = playBilling.buy(activity, offer, accountId, trial = startsTrial(p) && !skipTrial)) {
                        is PlayOutcome.Purchased -> sendPlayPurchases(outcome.purchases, p, onDone)
                        is PlayOutcome.ChoseRazorpay -> {
                            razorpayPicked = true
                            pendingPlayToken = outcome.externalTransactionToken
                            payWithRazorpay(activity, p, onDone, outcome.externalTransactionToken, skipTrial = skipTrial)
                        }
                        PlayOutcome.Cancelled -> notice = "Payment cancelled. Nothing was charged."
                        is PlayOutcome.Failed -> {
                            android.util.Log.w("Restyle", "Play purchase failed: ${outcome.code} ${outcome.message}")
                            error = "Google Play couldn't take the payment. Try again."
                        }
                    }
                } catch (e: Exception) {
                    if (e is kotlinx.coroutines.CancellationException) throw e
                    handleBackground(e)
                    error = messageFor(e)
                } finally {
                    paying = false
                }
            }
        }
    }

    /** Whether Razorpay has the mobile number it needs; if not, [error] says what to enter. */
    fun payerDetailsReady(): Boolean {
        val next = if (upiDirect) "then tap the button again." else "then tap Subscribe again."
        error = if (needPhone && !MOBILE.matches(payerPhone)) "Enter your 10-digit mobile number, $next" else null
        return error == null
    }

    /**
     * Pay for [p] through Razorpay: straight in [upiApp] when the payer picked one, otherwise (or if that
     * app couldn't be opened) in Razorpay Checkout; or by QR code, with [qrTerms] under it. [playToken] when the user picked Razorpay on Play's
     * choice screen.
     */
    private suspend fun payWithRazorpay(
        activity: Activity,
        p: Plan,
        onDone: () -> Unit,
        playToken: String?,
        upiApp: UpiApp? = null,
        qrTerms: String? = null,
        skipTrial: Boolean = false,
    ) {
        if (!payerDetailsReady()) return
        if (needPhone) store.payerPhone = payerPhone
        payingStatus = (if (upiApp != null) "Opening ${upiApp.label}…" else "Starting payment…") to "Setting up UPI Autopay securely"
        try {
            val order = api.checkout(
                p.id,
                payMethod,
                phone = payerPhone.takeIf { needPhone },
                playExternalTransactionToken = playToken,
                skipTrial = skipTrial,
                replacePlan = p.unlimited && canUpgradeToUnlimited,
            )
            meta.checkoutStarted(order)
            var outcome = CheckoutOutcome.NotStarted
            val latest = if (order.cashfree != null) {
                payingStatus = null
                outcome = CashfreeCheckout.openSubscription(activity, order.cashfree)
                payingStatus = "Confirming payment…" to "Checking with your bank"
                pollWhile(waitFor(outcome), { it.status == "pending" }) { api.order(order.id) }
            } else {
                val rzp = order.razorpay ?: throw IllegalStateException("no checkout details on order ${order.id}")
                if (upiApp != null) {
                    payingStatus = "Opening ${upiApp.label}…" to "Approve the autopay there, then return here"
                    outcome = RazorpayCheckout.openUpiApp(activity, rzp, upiApp)
                }
                // Even a closed or failed Checkout is checked: the mandate may have gone through anyway.
                if (qrTerms != null) {
                    payingStatus = null
                    outcome = CheckoutOutcome.Unknown
                    val code = QrPayment(Plan.formatPrice(rzp.amount, rzp.currency), qrTerms, autopay = true)
                    payByQr(activity, rzp, code, { it.status == "pending" }) { api.order(order.id) }
                } else {
                    if (outcome == CheckoutOutcome.NotStarted) {
                        payingStatus = null
                        outcome = RazorpayCheckout.open(activity, rzp, "Drapix · ${p.title} plan")
                    }
                    payingStatus = "Confirming payment…" to "Checking with your bank"
                    pollWhile(waitFor(outcome), { it.status == "pending" }) { api.order(order.id) }
                }
            }
            meta.settled(latest)
            when {
                latest.status == "active" -> {
                    razorpayPicked = false
                    pendingPlayToken = null
                    runCatching { api.me() }.onSuccess(::apply)
                    notice = onPlanNotice(p)
                    onDone()
                }
                latest.status == "failed" -> error = latest.error?.replaceFirstChar { it.uppercase() }
                    ?: "The payment didn't go through."
                upiApp != null && outcome != CheckoutOutcome.Authorised ->
                    notice = "Autopay isn't set up yet. Tap the button to try again. " +
                        "If you did approve it, your plan appears here in a minute."
                outcome == CheckoutOutcome.Authorised ->
                    notice = "We're confirming your payment. Your plan and coins appear here in a minute."
                outcome == CheckoutOutcome.Unknown ->
                    notice = "If you paid, we're confirming it; your plan appears in a minute. Otherwise nothing was charged."
                outcome == CheckoutOutcome.Failed -> error = "The payment didn't go through. Nothing was charged."
                else -> notice = "Payment cancelled. Nothing was charged."
            }
        } catch (e: Exception) {
            if (e is kotlinx.coroutines.CancellationException) throw e
            notice = null
            handleBackground(e)
            error = if (e is IllegalStateException) "The payment couldn't be started. Try again." else messageFor(e)
        }
    }

    /** After Play's purchase flow: Studio verifies each purchase with Google and starts the plan. */
    private suspend fun sendPlayPurchases(purchases: List<Purchase>, p: Plan, onDone: () -> Unit) {
        if (purchases.any { it.purchaseState == Purchase.PurchaseState.PENDING }) {
            notice = "Google Play is waiting for your payment. Your plan starts as soon as it's confirmed."
        }
        for (purchase in purchases.filter { it.purchaseState == Purchase.PurchaseState.PURCHASED }) {
            val order = api.googlePlayPurchase(purchase.purchaseToken)
            when (order.status) {
                "active" -> {
                    runCatching { api.me() }.onSuccess(::apply)
                    notice = onPlanNotice(p)
                    onDone()
                }
                "failed" -> error = order.error?.replaceFirstChar { it.uppercase() } ?: "The purchase didn't go through."
                else -> notice = "Google Play is confirming your payment. Your plan appears here in a minute."
            }
        }
    }

    /** On launch and resume: purchases Play took that Studio may have missed (app closed mid-way). */
    private suspend fun syncPlayPurchases() {
        val missed = runCatching { playBilling.unacknowledged() }.getOrDefault(emptyList())
        for (purchase in missed) {
            runCatching { api.googlePlayPurchase(purchase.purchaseToken) }
                .onFailure { android.util.Log.w("Restyle", "couldn't send a Play purchase to Studio", it) }
        }
    }

    /** Play subscriptions are managed (cancelled) on Play's own page; null for other plans. */
    fun manageOnPlayUrl(): String? =
        if (subscriptionProvider == "google_play") {
            PlayBilling.manageUrl(BuildConfig.APPLICATION_ID, plan?.playProductId)
        } else {
            null
        }

    /**
     * Buy [credits] coins with a one-time UPI payment: in [upiApp], or in Razorpay Checkout when there is none
     * or it couldn't be opened; or by QR code, with [qrTerms] under it. [onDone] runs once they're in the balance.
     */
    fun topUp(activity: Activity, credits: Int, upiApp: UpiApp?, qrTerms: String? = null, onDone: () -> Unit) {
        if (paying || topUpOffer == null) return
        error = null
        notice = null
        if (!payerDetailsReady()) return
        if (needPhone) store.payerPhone = payerPhone
        viewModelScope.launch {
            paying = true
            payingStatus = (if (upiApp != null) "Opening ${upiApp.label}…" else "Starting payment…") to "Connecting to UPI securely"
            try {
                val topUp = api.buyCredits(credits, payerPhone.takeIf { needPhone })
                var outcome = CheckoutOutcome.NotStarted
                val latest = if (topUp.cashfree != null) {
                    payingStatus = null
                    outcome = CashfreeCheckout.openPayment(activity, topUp.cashfree)
                    payingStatus = "Confirming payment…" to "Adding coins to your balance"
                    pollWhile(waitFor(outcome), { it.status == "pending" }) { api.topUp(topUp.id) }
                } else {
                    val rzp = topUp.razorpay ?: throw IllegalStateException("no checkout details on top-up ${topUp.id}")
                    if (upiApp != null) {
                        payingStatus = "Opening ${upiApp.label}…" to "Complete payment there, then return here"
                        outcome = RazorpayCheckout.openUpiApp(activity, rzp, upiApp)
                    }
                    // Even a closed or failed Checkout is checked: the payment may have gone through anyway.
                    if (qrTerms != null) {
                        payingStatus = null
                        outcome = CheckoutOutcome.Unknown
                        val code = QrPayment(Plan.formatPrice(rzp.amount, rzp.currency), qrTerms, autopay = false)
                        payByQr(activity, rzp, code, { it.status == "pending" }) { api.topUp(topUp.id) }
                    } else {
                        if (outcome == CheckoutOutcome.NotStarted) {
                            payingStatus = null
                            outcome = RazorpayCheckout.open(activity, rzp, "Drapix · ${creditsLabel(credits)}")
                        }
                        payingStatus = "Confirming payment…" to "Adding coins to your balance"
                        pollWhile(waitFor(outcome), { it.status == "pending" }) { api.topUp(topUp.id) }
                    }
                }
                when {
                    latest.status == "paid" -> {
                        runCatching { api.me() }.onSuccess(::apply)
                        notice = "${creditsLabel(credits)} added. You have ${creditsLabel(this@AppViewModel.credits)}."
                        onDone()
                    }
                    latest.status == "failed" -> error = "The payment didn't go through."
                    outcome == CheckoutOutcome.Authorised ->
                        notice = "We're confirming your payment. Your coins appear here in a minute."
                    outcome == CheckoutOutcome.Dismissed && upiApp == null -> notice = "Payment cancelled. Nothing was charged."
                    outcome == CheckoutOutcome.Failed && upiApp == null ->
                        error = "The payment didn't go through. Nothing was charged."
                    else -> notice = "The payment isn't confirmed. If you paid, your coins appear here in a minute. " +
                        "Otherwise nothing was charged."
                }
            } catch (e: Exception) {
                if (e is kotlinx.coroutines.CancellationException) throw e
                notice = null
                handleBackground(e)
                error = if (e is IllegalStateException) "The payment couldn't be started. Try again." else messageFor(e)
            } finally {
                paying = false
                payingStatus = null
            }
        }
    }

    /** The payment on screen as a QR code, if any. */
    var qr by mutableStateOf<QrPayment?>(null)
        private set
    /** Set by [newQr]: the code is to be replaced. */
    private var qrWanted: Activity? = null

    /** Stop showing the QR code. A payment already made still counts. */
    fun closeQr() { qr = null }

    /** Replace a code that ran out. */
    fun newQr(activity: Activity) { qrWanted = activity }

    /**
     * Show [code] as a QR code for the order [r] until [fetch] says it's no longer [pending] or the payer closes
     * it. A replaced code is for the same order. Returns the last state seen.
     */
    private suspend fun <T> payByQr(
        activity: Activity,
        r: RazorpayOrder,
        code: QrPayment,
        pending: (T) -> Boolean,
        fetch: suspend () -> T,
    ): T {
        var on: Activity? = activity
        var shownAt = 0L
        var askedAt = 0L
        qrWanted = null
        qr = code
        try {
            while (qr != null) {
                on?.let {
                    on = null
                    qr = code
                    val link = coroutineScope {
                        val making = async { RazorpayCheckout.upiLink(it, r) }
                        while (making.isActive && qr != null) delay(100)
                        if (qr == null) making.cancel()
                        if (qr == null) null else making.await()
                    }
                    if (qr != null) {
                        if (link == null) {
                            // The code before this one may have been paid
                            runCatching { fetch() }.getOrNull()?.let { latest -> if (!pending(latest)) return latest }
                            throw IllegalStateException("no UPI link for ${r.orderId}")
                        }
                        qr = code.copy(link = link)
                    }
                    shownAt = System.currentTimeMillis()
                    askedAt = shownAt
                }
                delay(500)
                val now = System.currentTimeMillis()
                // Also asked about once it ran out: a payment made just before can arrive late
                if (now - askedAt >= QR_POLL_MS) {
                    askedAt = now
                    runCatching { fetch() }.getOrNull()?.let { if (!pending(it)) return it }
                }
                if (now - shownAt >= QR_VALID_MS) qr = qr?.copy(expired = true)
                on = qrWanted
                qrWanted = null
            }
            return fetch()
        } finally {
            qr = null
            RazorpayCheckout.closeUpi()
        }
    }

    /** How long to wait for the server to confirm a payment, given what Checkout said. */
    private fun waitFor(outcome: CheckoutOutcome): Long = when (outcome) {
        CheckoutOutcome.Authorised -> 60_000L
        CheckoutOutcome.Unknown -> 15_000L
        else -> 0L
    }

    /** [fetch] every [everyMs] while the result is [pending], for up to [timeoutMs]; returns the last one seen. */
    private suspend fun <T> pollWhile(timeoutMs: Long, pending: (T) -> Boolean, everyMs: Long = 2_500, fetch: suspend () -> T): T {
        val until = System.currentTimeMillis() + timeoutMs
        var latest = fetch()
        while (pending(latest) && System.currentTimeMillis() < until) {
            delay(everyMs)
            latest = runCatching { fetch() }.getOrDefault(latest)
        }
        return latest
    }

    /** On launch: a checkout left pending last time is asked about once (Studio checks autorev). */
    private suspend fun checkPendingOrder() {
        val topUp = runCatching { api.lastTopUp() }.getOrNull()?.takeIf { it.status == "pending" }
        if (topUp != null && runCatching { api.topUp(topUp.id) }.getOrNull()?.status == "paid") {
            runCatching { api.me() }.onSuccess(::apply)
        }
        val pending = runCatching { api.orders() }.getOrNull()?.firstOrNull()?.takeIf { it.status == "pending" } ?: return
        val latest = runCatching { api.order(pending.id) }.getOrNull() ?: return
        if (latest.status == "active") runCatching { api.me() }.onSuccess(::apply)
    }

    /** A checkout can go through after the app stopped watching it (closed, or confirmed late): tell Meta then. */
    private suspend fun reportOrder() {
        val id = store.unreportedOrder ?: return
        runCatching { api.order(id) }.onSuccess(meta::settled)
    }

    /** Stop a paid plan renewing; it stays until the end of the paid period. */
    fun cancelSubscription() {
        if (cancelling) return
        viewModelScope.launch {
            cancelling = true
            cancelError = null
            runCatching { api.cancelSubscription() }
                .onSuccess(::apply)
                .onFailure {
                    handleBackground(it)
                    cancelError = messageFor(it)
                }
            cancelling = false
        }
    }

    private fun onPlanNotice(p: Plan): String = "You're on the ${p.title} plan. " + when (val u = unlimited) {
        null -> "You have ${creditsLabel(credits)}."
        else -> u.limits?.let { "$it, no coins needed." } ?: "Create as much as you like, no coins needed."
    }

    private companion object {
        val AUTOREV_GATEWAYS = setOf("razorpay", "cashfree")
        val PAID = setOf("razorpay", "cashfree", "google_play")
        /** How often a payment shown as a QR code is asked about. */
        const val QR_POLL_MS = 5_000L
        /** How long Razorpay's UPI links work by default. */
        const val QR_VALID_MS = 10 * 60_000L
        val MOBILE = Regex("^[6-9]\\d{9}$")
    }

    // ---- errors ---------------------------------------------------------------------------------

    private fun messageFor(e: Throwable): String {
        android.util.Log.w("Restyle", "API call failed", e)
        return userMessage(e)
    }

    private fun userMessage(e: Throwable): String = when {
        e is IOException || e is FirebaseNetworkException -> "Can't reach the server. Check your connection and try again."
        e is FirebaseAuthInvalidCredentialsException -> when (e.errorCode) {
            "ERROR_INVALID_PHONE_NUMBER" -> "Check the mobile number and try again."
            "ERROR_SESSION_EXPIRED" -> "This code has expired. Tap Resend code."
            else -> "That code didn't work."
        }
        e is FirebaseTooManyRequestsException -> "Too many tries from this phone. Try again later."
        e is FirebaseAuthException || e is com.google.firebase.FirebaseException ->
            "We couldn't verify your number. Try again."
        e !is ApiException -> "Something went wrong. Try again."
        e.code == "otp_invalid" -> "That code didn't work." +
            (e.detailInt("attempts_left")?.let { " $it ${if (it == 1) "try" else "tries"} left." } ?: "")
        e.code == "otp_expired" -> "This code has expired. Tap Resend code."
        e.code == "invalid_token" -> "We couldn't verify your sign-in. Try again."
        e.code == "trial_used" -> "You've already used your free trial."
        e.code == "insufficient_credits" -> "You need more coins for this style."
        e.code == "app_update_required" -> "Update Drapix on Google Play to use this style."
        e.code == "content_policy" -> "This photo can't be styled. Try a different one. Your coins were refunded."
        e.code == "provider_unavailable" && e.status == 503 ->
            "This style isn't available right now. Your coins weren't used."
        e.status == 200 -> "The image couldn't be made (${e.code}). Your coins were refunded."
        e.code == "unauthenticated" && store.token != null -> "Your session ended. Sign in again."
        e.code == "account_blocked" -> "This account is blocked. Contact support."
        e.code == "app_disabled" -> "Drapix is under maintenance. Try again later."
        e.code == "payments_unavailable" -> "Payments aren't available right now. Try again later."
        e.code == "payment_gateway_error" -> "The payment service isn't responding. Try again in a moment."
        e.code == "invalid_purchase" -> "Google Play doesn't recognise this purchase. Contact support."
        else -> e.message.replaceFirstChar { it.uppercase() }
    }
}
