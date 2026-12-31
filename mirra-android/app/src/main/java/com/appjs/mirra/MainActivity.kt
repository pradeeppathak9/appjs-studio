package com.appjs.mirra

import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.LifecycleStartEffect
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.NavType
import androidx.navigation.navArgument
import com.appjs.mirra.data.RazorpayCheckout
import com.appjs.mirra.data.StyleTemplate
import com.appjs.mirra.data.Templates
import com.appjs.mirra.ui.screens.SubscribeScreen
import com.appjs.mirra.ui.screens.LocalCovered
import com.appjs.mirra.ui.screens.findActivity
import com.appjs.mirra.ui.screens.HomeScreen
import com.appjs.mirra.ui.screens.HomeTab
import com.appjs.mirra.ui.screens.LoginScreen
import com.appjs.mirra.ui.screens.OtpScreen
import com.appjs.mirra.ui.screens.ProfileScreen
import com.appjs.mirra.ui.screens.ResultScreen
import com.appjs.mirra.ui.screens.SplashScreen
import com.appjs.mirra.ui.screens.TopUpScreen
import com.appjs.mirra.ui.screens.UploadScreen
import com.appjs.mirra.ui.theme.MirraTheme
import com.razorpay.PaymentData
import com.razorpay.PaymentResultWithDataListener

/** Razorpay Checkout reports to this Activity; the results go to [RazorpayCheckout]. */
class MainActivity : ComponentActivity(), PaymentResultWithDataListener {
    private val vm: AppViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.light(android.graphics.Color.TRANSPARENT, android.graphics.Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.light(android.graphics.Color.TRANSPARENT, android.graphics.Color.TRANSPARENT),
        )
        super.onCreate(savedInstanceState)
        handleShareIntent(intent)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) splashScreen.setOnExitAnimationListener { it.remove() }
        setContent { MirraTheme { MirraApp(vm) } }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleShareIntent(intent)
    }

    private fun handleShareIntent(intent: Intent?) {
        if (intent?.action != Intent.ACTION_SEND || intent.type?.startsWith("image/") != true) return
        val uri = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            intent.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java)
        } else {
            @Suppress("DEPRECATION")
            intent.getParcelableExtra(Intent.EXTRA_STREAM)
        }
        if (uri != null) vm.onSharedOutfitReceived(uri)
    }

    override fun onPause() {
        super.onPause()
        RazorpayCheckout.onHostPaused()
    }

    override fun onResume() {
        super.onResume()
        RazorpayCheckout.onHostResumed()
    }

    /** A UPI app opened by Razorpay's SDK returned (the SDK uses startActivityForResult itself). */
    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        @Suppress("DEPRECATION")
        super.onActivityResult(requestCode, resultCode, data)
        RazorpayCheckout.onActivityResult(requestCode, resultCode, data)
    }

    override fun onPaymentSuccess(paymentId: String?, data: PaymentData?) =
        RazorpayCheckout.deliver(com.appjs.mirra.data.CheckoutOutcome.Authorised)

    override fun onPaymentError(code: Int, response: String?, data: PaymentData?) =
        RazorpayCheckout.deliver(RazorpayCheckout.errorOutcome(code))
}

/** Between screens: the fade, short so Home is there as the plans come up, and the Subscribe screen's slide. */
private const val FADE_MS = 300
private const val SLIDE_MS = 450

private object Routes {
    const val Login = "login"
    const val Otp = "otp"
    const val Home = "home"
    const val Profile = "profile"
    const val Upload = "upload"
    const val Result = "result"
    const val Subscribe = "subscribe?for={for}&plan={plan}"
    const val TopUp = "topup?for={for}"
    fun topUp(forTemplateId: String? = null) = "topup" + (forTemplateId?.let { "?for=$it" } ?: "")
    fun subscribe(forTemplateId: String? = null, planSlug: String? = null) =
        "subscribe" + listOfNotNull(forTemplateId?.let { "for=$it" }, planSlug?.let { "plan=$it" })
            .joinToString("&").let { if (it.isEmpty()) "" else "?$it" }
}

@Composable
fun MirraApp(vm: AppViewModel = viewModel()) {
    val nav = rememberNavController()
    var homeTab by rememberSaveable { mutableStateOf(HomeTab.TryOn) }
    var splash by rememberSaveable { mutableStateOf(true) }

    // Open Try Any Outfit automatically when the user shares a garment screenshot from Myntra/Zara/Pinterest.
    val sharedOutfit = vm.pendingSharedOutfit
    val tryOnHero = vm.tryOnTemplate
    LaunchedEffect(sharedOutfit, tryOnHero, vm.canEnterHome) {
        if (sharedOutfit != null && tryOnHero != null && vm.canEnterHome) {
            val uri = vm.consumeSharedOutfit() ?: return@LaunchedEffect
            vm.clearPhotos()
            vm.selectTemplate(tryOnHero.id)
            if (tryOnHero.slots.size >= 2) vm.loadPhoto(uri, 1) else vm.loadPhoto(uri, 0)
            nav.navigate(Routes.Upload) { launchSingleTop = true }
        }
    }

    fun NavHostController.toHome() = navigate(Routes.Home) {
        popUpTo(Routes.Home) { inclusive = true }
        launchSingleTop = true
    }

    /** Short of coins: subscribers who can move up to an unlimited plan see it (with a way to Top-Up); other active subscribers out of coins see Top-Up; active subscribers with coins see Profile; everyone else sees Subscribe. */
    fun getCoins(forTemplateId: String? = null) {
        val short = if (forTemplateId != null) !vm.canAfford else vm.credits < vm.minStyleCredits
        val target = when {
            short && vm.canUpgradeToUnlimited -> Routes.subscribe(forTemplateId)
            forTemplateId != null && vm.canTopUpForTemplate -> Routes.topUp(forTemplateId)
            forTemplateId == null && vm.canTopUp -> Routes.topUp()
            vm.hasActiveSubscription -> Routes.Profile
            else -> Routes.subscribe(forTemplateId)
        }
        nav.navigate(target)
    }

    /** Coins or a plan were bought: on to the style that needed them, if there is enough now. */
    fun afterBuying(forTemplate: StyleTemplate?) {
        if (forTemplate != null && (vm.covers(forTemplate) || vm.credits >= forTemplate.credits)) {
            vm.selectTemplate(forTemplate.id)
            nav.navigate(Routes.Upload) { popUpTo(Routes.Home) }
        } else {
            nav.popBackStack()
        }
    }

    // Counts as opening the app again; a rotation doesn't
    val activity = LocalContext.current.findActivity()
    LifecycleStartEffect(Unit) {
        vm.onShown()
        onStopOrDispose {
            if (activity?.isChangingConfigurations != true) vm.onHidden(nav.currentDestination?.route == Routes.Home)
        }
    }
    // Balance, plan and styles can change on the server (e.g. an admin gives a plan): reload on resume.
    LifecycleResumeEffect(Unit) {
        vm.refresh()
        // Known before a screen that pays slides in, so its bar doesn't change height on the way
        if (BuildConfig.UPI_DIRECT) vm.checkUpi()
        onPauseOrDispose { }
    }
    // The session ended (expired, blocked, signed out elsewhere): back to sign-in.
    LaunchedEffect(vm.canEnterHome) {
        val route = nav.currentDestination?.route
        if (!vm.canEnterHome && route != null && route != Routes.Login && route != Routes.Otp) {
            nav.navigate(Routes.Login) { popUpTo(0) { inclusive = true } }
        }
    }

    // After sign-in, on launch and on return, when Studio has it on: the Subscribe screen opens over Home, and
    // only there, so it never covers a photo being picked. Closing it leads back to Home.
    val route = nav.currentBackStackEntryAsState().value?.destination?.route
    LaunchedEffect(vm.subscribeDue, route, splash) {
        if (!vm.subscribeDue || splash) return@LaunchedEffect
        when (route) {
            null, Routes.Login, Routes.Otp -> Unit // on the way to Home
            Routes.Home -> {
                vm.subscribeShown()
                // An outfit shared into the app opens the try-on instead
                if (sharedOutfit == null) nav.navigate(Routes.subscribe()) { launchSingleTop = true }
            }
            else -> vm.subscribeShown()
        }
    }

    // Screens fade into each other, except Subscribe: it slides up over the one below and back down
    NavHost(
        nav,
        startDestination = if (vm.canEnterHome) Routes.Home else Routes.Login,
        enterTransition = { fadeIn(tween(FADE_MS)) },
        exitTransition = {
            if (targetState.destination.route == Routes.Subscribe) ExitTransition.KeepUntilTransitionsFinished else fadeOut(tween(FADE_MS))
        },
        popEnterTransition = {
            if (initialState.destination.route == Routes.Subscribe) EnterTransition.None else fadeIn(tween(FADE_MS))
        },
        popExitTransition = { fadeOut(tween(FADE_MS)) },
    ) {
        composable(Routes.Login) {
            LoginScreen(
                vm,
                onSignedIn = {
                    homeTab = HomeTab.TryOn
                    nav.navigate(Routes.Home) { popUpTo(Routes.Login) { inclusive = true } }
                },
                onOtpSent = { nav.navigate(Routes.Otp) },
            )
        }
        composable(Routes.Otp) {
            OtpScreen(
                vm,
                onBack = { nav.popBackStack() },
                onVerified = {
                    homeTab = HomeTab.TryOn
                    nav.navigate(Routes.Home) { popUpTo(Routes.Login) { inclusive = true } }
                },
            )
        }
        composable(Routes.Home) {
            CompositionLocalProvider(LocalCovered provides vm::covers) {
                HomeScreen(
                    vm,
                    tab = homeTab,
                    onTabChange = { homeTab = it },
                    onPickTemplate = {
                        vm.clearPhotos()
                        vm.selectTemplate(it.id)
                        // The upload screen shows the balance and offers coins if it's short, so a style
                        // never opens straight onto the paywall (e.g. before the balance has loaded).
                        nav.navigate(Routes.Upload)
                    },
                    onGetCredits = { getCoins() },
                    onOpenProfile = { nav.navigate(Routes.Profile) },
                    onOpenCreation = {
                        vm.openCreation(it)
                        nav.navigate(Routes.Result)
                    },
                )
            }
        }
        composable(Routes.Profile) {
            ProfileScreen(
                vm,
                onBack = { nav.popBackStack() },
                onTopUp = { nav.navigate(Routes.topUp()) },
                onSubscribe = { nav.navigate(Routes.subscribe()) },
                onCreations = {
                    homeTab = HomeTab.Wardrobe
                    nav.popBackStack()
                },
                onPickTemplate = {
                    vm.clearPhotos()
                    vm.selectTemplate(it.id)
                    nav.navigate(Routes.Upload)
                },
                onLogout = {
                    nav.navigate(Routes.Login) { popUpTo(0) { inclusive = true } }
                },
            )
        }
        composable(
            Routes.Subscribe,
            arguments = listOf(
                navArgument("for") { type = NavType.StringType; nullable = true; defaultValue = null },
                navArgument("plan") { type = NavType.StringType; nullable = true; defaultValue = null },
            ),
            enterTransition = { slideInVertically(tween(SLIDE_MS)) { it } },
            popExitTransition = { slideOutVertically(tween(SLIDE_MS)) { it } },
        ) { entry ->
            val forTemplate = Templates.byId(entry.arguments?.getString("for"))
            SubscribeScreen(
                vm,
                forTemplate = forTemplate,
                planSlug = entry.arguments?.getString("plan"),
                onClose = { nav.popBackStack() },
                onSubscribed = { afterBuying(forTemplate) },
                onTopUp = { nav.navigate(Routes.topUp(forTemplate?.id)) { popUpTo(Routes.Subscribe) { inclusive = true } } },
            )
        }
        composable(
            Routes.TopUp,
            arguments = listOf(navArgument("for") { type = NavType.StringType; nullable = true; defaultValue = null }),
        ) { entry ->
            val forTemplate = Templates.byId(entry.arguments?.getString("for"))
            TopUpScreen(
                vm,
                forTemplate,
                onClose = { nav.popBackStack() },
                onBought = { afterBuying(forTemplate) },
            )
        }
        composable(Routes.Upload) {
            UploadScreen(
                vm,
                onBack = { if (!nav.popBackStack()) nav.toHome() },
                onGetCredits = { getCoins(vm.templateId) },
                onGenerated = {
                    nav.navigate(Routes.Result) { popUpTo(Routes.Home) }
                },
            )
        }
        composable(Routes.Result) {
            ResultScreen(
                vm,
                onClose = { if (!nav.popBackStack(Routes.Home, inclusive = false)) nav.toHome() },
                onRegenerate = {
                    vm.restyleCurrent()
                    nav.navigate(Routes.Upload) { popUpTo(Routes.Home) }
                },
                onTryStyle = { id ->
                    vm.restyleCurrent(id)
                    nav.navigate(Routes.Upload) { popUpTo(Routes.Home) }
                },
            )
        }
    }

    if (splash) SplashScreen(ready = vm.firstScreenReady, onDone = { splash = false })
}
