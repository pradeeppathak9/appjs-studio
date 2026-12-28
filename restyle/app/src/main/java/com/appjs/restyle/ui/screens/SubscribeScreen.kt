package com.appjs.restyle.ui.screens

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.appjs.restyle.AppViewModel
import com.appjs.restyle.data.Plan
import com.appjs.restyle.data.StyleTemplate
import com.appjs.restyle.data.Templates
import com.appjs.restyle.data.creditsLabel
import com.appjs.restyle.ui.components.Pill
import com.appjs.restyle.ui.components.PrimaryButton
import com.appjs.restyle.ui.components.RoundButton
import com.appjs.restyle.ui.components.StyleCover
import com.appjs.restyle.ui.theme.RColors
import com.appjs.restyle.ui.theme.RIcons
import kotlinx.coroutines.delay

/** The screen has slid into place by now (MainActivity's SLIDE_MS). */
private const val SLIDE_IN_MS = 500L

/**
 * Shown when the user taps a style they can't afford (or asks for credits).
 * [forTemplate] is the style that sent them here, if any; [planSlug] the plan to start on. A UPI build pays from
 * here in one tap: the button opens the UPI app shown above it.
 */
@Composable
fun SubscribeScreen(
    vm: AppViewModel,
    forTemplate: StyleTemplate?,
    planSlug: String? = null,
    onClose: () -> Unit,
    onSubscribed: () -> Unit,
    onTopUp: (() -> Unit)? = null,
) {
    val context = LocalContext.current
    var selectedSlug by rememberSaveable { mutableStateOf(planSlug) }
    val selected: Plan? = vm.plans.firstOrNull { it.slug == selectedSlug }
        ?: vm.plans.firstOrNull { it.badge != null } ?: vm.plans.firstOrNull()
    val upgradeFromTrial = selected != null && vm.canUpgradeFromTrial
    val canBuy = vm.paymentsEnabled && (!vm.hasRenewingPlan || upgradeFromTrial)
    var pendingSkipTrial by rememberSaveable { mutableStateOf(false) }
    var pickingUpiApp by rememberSaveable { mutableStateOf(false) }
    // UPI build: pay in the app shown above the button; with none on the phone, say what can be done
    fun payByUpi(skipTrial: Boolean) {
        vm.clearNotice()
        vm.checkUpi()
        val app = vm.upiApp
        val activity = context.findActivity()
        when {
            selected == null || activity == null -> Unit
            app == null -> pickingUpiApp = true
            else -> vm.subscribe(activity, selected, app, skipTrial = skipTrial, onDone = onSubscribed)
        }
    }
    // Asked for on opening, the number is only filled in; asked for by the pay button, it goes on to pay
    var payAfterNumber by rememberSaveable { mutableStateOf(false) }
    val numberFocus = remember { FocusRequester() }
    val suggestNumber = rememberNumberHint(onNone = { runCatching { numberFocus.requestFocus() } }) { number ->
        vm.onPayerPhoneChange(number)
        if (payAfterNumber && vm.payerDetailsReady()) payByUpi(pendingSkipTrial)
    }
    fun beginCheckout(skipTrial: Boolean) {
        val activity = context.findActivity()
        if (selected == null || activity == null || vm.paying) return
        pendingSkipTrial = skipTrial
        if (vm.upiDirect) {
            when {
                vm.payerDetailsReady() -> payByUpi(skipTrial)
                vm.needPhone && vm.payerPhone.isEmpty() -> {
                    payAfterNumber = true
                    suggestNumber()
                }
            }
        } else {
            vm.subscribe(activity, selected, skipTrial = skipTrial, onDone = onSubscribed)
        }
    }
    LaunchedEffect(Unit) {
        vm.clearError()
        vm.clearNotice()
    }
    // The number is all that's left to fill in before paying: once the screen has slid up, offer the phone's own
    // numbers, or the keyboard when it has none
    val keyboard = LocalSoftwareKeyboardController.current
    var numberAsked by rememberSaveable { mutableStateOf(false) }
    val askNumber = canBuy && selected != null && vm.upiDirect && vm.needPhone && vm.payerPhone.isEmpty()
    LaunchedEffect(askNumber) {
        if (askNumber && !numberAsked) {
            delay(SLIDE_IN_MS)
            numberAsked = true
            payAfterNumber = false
            suggestNumber()
        }
    }

    // The keyboard pushes the plan's details up with it, so the prices stay in view right above the pay bar
    val scroll = rememberScrollState()
    val density = LocalDensity.current
    val ime = WindowInsets.ime
    LaunchedEffect(scroll, ime, density) {
        snapshotFlow { if (ime.getBottom(density) > 0) scroll.maxValue else null }
            .collect { if (it != null) scroll.scrollTo(it) }
    }

    val trial = selected != null && vm.paymentsEnabled && vm.startsTrial(selected) && !upgradeFromTrial
    Column(
        Modifier.fillMaxSize().background(RColors.Background).imePadding(),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(Modifier.weight(1f)) {
            Column(Modifier.fillMaxSize().verticalScroll(scroll), horizontalAlignment = Alignment.CenterHorizontally) {
                Box(Modifier.fillMaxWidth().height(220.dp)) { CoverStrip(forTemplate) }
                Column(Modifier.widthIn(max = 560.dp).fillMaxWidth().padding(start = 24.dp, end = 24.dp, top = 24.dp, bottom = 20.dp)) {
                    Text(
                        when {
                            upgradeFromTrial -> {
                                val n = imageCount(selected.creditsPerMonth, forTemplate)
                                if (n > 0) "Get $n images today" else "Unlock ${creditsLabel(selected.creditsPerMonth)} today"
                            }
                            trial -> "${selected.trialDays} days of Rangpix for ${selected.trialPrice}"
                            else -> "Get coins to create"
                        },
                        style = MaterialTheme.typography.displaySmall,
                    )
                    if (upgradeFromTrial || !trial || forTemplate != null) Text(
                        when {
                            upgradeFromTrial ->
                                "Out of trial coins? Start your full ${selected.title} plan right away. Your trial won't be charged separately."
                            forTemplate != null ->
                                "${forTemplate.name} uses ${creditsLabel(forTemplate.credits)} per image. " +
                                    "You have ${creditsLabel(vm.credits)}."
                            else ->
                                "You have ${creditsLabel(vm.credits)}. Subscribe to get fresh coins every month."
                        },
                        style = MaterialTheme.typography.bodyLarge,
                        color = RColors.Muted,
                        modifier = Modifier.padding(top = 8.dp),
                    )

                    Column(Modifier.padding(top = 20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        if (selected != null) Benefit(creditsBenefit(selected, trial, forTemplate))
                        Benefit("Any of the ${Templates.all.size} styles")
                        Benefit(if (trial) "Cancel a day before the trial ends and pay nothing more" else "Cancel anytime from your profile")
                    }

                    if (vm.plans.isEmpty()) {
                        Text("No plans are on offer right now.", fontSize = 14.sp, color = RColors.Muted, modifier = Modifier.padding(top = 20.dp))
                    }
                    // With one plan there is nothing to choose
                    if (vm.plans.size > 1) Column(
                        Modifier.padding(top = 20.dp).selectableGroup(),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        vm.plans.forEach { p -> PlanCard(p, selected = p == selected, onSelect = { selectedSlug = p.slug }) }
                    }
                    if (selected != null && (trial || upgradeFromTrial || vm.plans.size == 1)) {
                        PriceTable(selected, trial = trial, Modifier.padding(top = 20.dp))
                    }

                    if (canBuy && selected != null && vm.showPayDetails) {
                        PayDetails(vm, Modifier.padding(top = 24.dp))
                    }
                }
            }
            // Once text scrolls up there, the clock needs a plain background
            val coverGone = with(density) { scroll.value.toDp() } > 180.dp
            if (coverGone) Box(Modifier.fillMaxWidth().background(RColors.Background).statusBarsPadding())
            // Stays put: the keyboard opens by itself and scrolls the rest up
            RoundButton(
                RIcons.Close, "Close",
                onClick = {
                    keyboard?.hide()
                    onClose()
                },
                modifier = Modifier.align(Alignment.TopEnd).statusBarsPadding().padding(horizontal = 20.dp, vertical = 8.dp),
                onPhoto = true,
            )
        }

        Column(
            Modifier
                .fillMaxWidth()
                .background(RColors.Surface, RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp))
                .navigationBarsPadding()
                .wrapContentWidth()
                .widthIn(max = 560.dp)
                .padding(horizontal = 24.dp)
                .padding(top = 12.dp, bottom = 12.dp),
        ) {
            vm.notice?.let {
                Text(
                    it,
                    fontSize = 13.sp,
                    lineHeight = 19.sp,
                    color = RColors.Ink2,
                    textAlign = TextAlign.Center,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(bottom = 10.dp)
                        .background(RColors.BrandTint, RoundedCornerShape(14.dp))
                        .padding(horizontal = 16.dp, vertical = 12.dp),
                )
            }

            vm.error?.let {
                Text(
                    it,
                    fontSize = 13.sp,
                    lineHeight = 19.sp,
                    color = RColors.Error,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth().padding(bottom = 10.dp),
                )
            }
            if (vm.planName != null && !upgradeFromTrial) {
                Text(
                    if (vm.paymentsEnabled && vm.hasRenewingPlan) {
                        "You're on the ${vm.planName} plan. Manage it from your profile."
                    } else {
                        "You're on the ${vm.planName} plan."
                    },
                    fontSize = 12.sp,
                    color = RColors.Muted,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp),
                )
            }
            if (canBuy && selected != null && vm.upiDirect && vm.needPhone) {
                PayerFields(vm, numberFocus)
                Spacer(Modifier.height(12.dp))
            }
            if (!(vm.paymentsEnabled && vm.hasRenewingPlan && !upgradeFromTrial)) {
                if (canBuy && selected != null && vm.upiDirect) {
                    PayWithRow(vm.upiApp, enabled = !vm.paying, onChange = { pickingUpiApp = true })
                    Spacer(Modifier.height(8.dp))
                }
                PrimaryButton(
                    text = when {
                        !vm.paymentsEnabled -> "Coming soon"
                        selected == null -> "Subscribe"
                        upgradeFromTrial -> fullPlanAmount(selected, forTemplate)
                        trial -> trialPrimaryCta(selected, forTemplate)
                        else -> "Subscribe · ${selected.price}/${selected.period}"
                    },
                    onClick = { beginCheckout(skipTrial = upgradeFromTrial) },
                    enabled = selected != null && vm.paymentsEnabled,
                    loading = vm.paying,
                )
                if (selected != null && vm.paymentsEnabled && trial) {
                    Column(
                        Modifier
                            .fillMaxWidth()
                            .padding(top = 8.dp)
                            .clip(RoundedCornerShape(12.dp))
                            .clickable(enabled = !vm.paying, role = Role.Button) { beginCheckout(skipTrial = true) }
                            .padding(vertical = 6.dp, horizontal = 8.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(2.dp),
                    ) {
                        Text("Need more right away?", fontSize = 12.sp, color = RColors.Muted)
                        Text(
                            fullPlanAmount(selected, forTemplate),
                            fontSize = 13.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = RColors.Brand,
                            textAlign = TextAlign.Center,
                        )
                    }
                } else if (upgradeFromTrial && vm.topUpOffer != null && onTopUp != null) {
                    Text(
                        "Or buy a one-time coin top-up",
                        fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = RColors.Brand,
                        textAlign = TextAlign.Center,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 8.dp)
                            .clip(RoundedCornerShape(12.dp))
                            .clickable(enabled = !vm.paying, role = Role.Button, onClick = onTopUp)
                            .padding(vertical = 6.dp),
                    )
                }
                if (selected != null && vm.paymentsEnabled && trial && !vm.upiDirect) {
                    Text(
                        TrialText.note(selected),
                        fontSize = 12.sp,
                        lineHeight = 18.sp,
                        color = RColors.Muted,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                    )
                }
            }
            Text(
                if (vm.playEnabled) {
                    "Paid through Google Play. Renews automatically; cancel anytime from your profile."
                } else if (vm.upiDirect) {
                    "UPI Autopay. Cancel anytime from your UPI app or in Rangpix."
                } else {
                    "Paid plans are coming soon to the app."
                },
                fontSize = 12.sp,
                lineHeight = 18.sp,
                color = RColors.Muted,
                textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
            )
        }
    }

    if (pickingUpiApp && selected != null) {
        val qrSkip = pendingSkipTrial || upgradeFromTrial
        val terms = if (trial && !qrSkip) TrialText.note(selected) else "Renews every ${selected.period}. Cancel anytime from your profile."
        UpiPicker(
            apps = vm.upiApps,
            chosen = vm.upiApp,
            onChoose = { app ->
                pickingUpiApp = false
                vm.chooseUpiApp(app)
            },
            onQr = {
                pickingUpiApp = false
                context.findActivity()?.let { vm.subscribe(it, selected, qrTerms = terms, skipTrial = qrSkip, onDone = onSubscribed) }
            },
            onDismiss = { pickingUpiApp = false },
        )
    }
    QrSheet(vm)
}

@Composable
private fun PlanCard(plan: Plan, selected: Boolean, onSelect: () -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(20.dp))
            .background(if (selected) RColors.BrandTint else RColors.Surface)
            .border(if (selected) 2.dp else 1.dp, if (selected) RColors.Brand else RColors.Border, RoundedCornerShape(20.dp))
            .selectable(selected = selected, role = Role.RadioButton, onClick = onSelect)
            .padding(16.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        // Radio indicator
        Box(
            Modifier
                .size(22.dp)
                .border(2.dp, if (selected) RColors.Brand else RColors.BorderStrong, CircleShape)
                .padding(5.dp)
                .background(if (selected) RColors.Brand else Color.Transparent, CircleShape),
        )
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(plan.title, fontSize = 17.sp, fontWeight = FontWeight.Bold)
                plan.badge?.let { Pill(it, RColors.Brand, RColors.OnBrand, height = 22.dp, fontSize = 11) }
            }
            Text(plan.note, fontSize = 13.sp, color = RColors.Muted)
        }
        Column(horizontalAlignment = Alignment.End) {
            Text(plan.price, fontSize = 18.sp, fontWeight = FontWeight.Bold)
            Text("/${plan.period}", fontSize = 12.sp, color = RColors.Muted)
        }
    }
}

private fun imagePrice(forTemplate: StyleTemplate?): Int =
    forTemplate?.takeIf { !it.video }?.credits ?: Templates.all.filter { !it.video }.maxOfOrNull { it.credits } ?: 0

private fun imageCount(credits: Int, forTemplate: StyleTemplate?): Int {
    val p = imagePrice(forTemplate)
    return if (p > 0) credits / p else 0
}

private fun shortPeriod(period: String) = if (period == "month") "mo" else period

private fun trialPrimaryCta(p: Plan, forTemplate: StyleTemplate?): String {
    val n = imageCount(p.trialCredits, forTemplate)
    return if (n > 0) "Try $n ${if (n == 1) "image" else "images"} for ${p.trialPrice}" else TrialText.label(p)
}

private fun fullPlanAmount(p: Plan, forTemplate: StyleTemplate?): String {
    val n = imageCount(p.creditsPerMonth, forTemplate)
    val per = shortPeriod(p.period)
    return if (n > 0) "Get $n ${if (n == 1) "image" else "images"} today — ${p.price}/$per"
    else "Get ${creditsLabel(p.creditsPerMonth)} today — ${p.price}/$per"
}

/** Four covers side by side, the style that sent the user here first. */
@Composable
internal fun CoverStrip(first: StyleTemplate?) {
    val styles = (listOfNotNull(first) + Templates.all).distinctBy { it.id }.filter { it.coverUrl != null }.take(4)
    Row(Modifier.fillMaxSize(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        styles.forEach { t ->
            Box(Modifier.weight(1f).fillMaxHeight().background(t.color)) { StyleCover(t, Modifier.fillMaxSize()) }
        }
    }
}

/** "50 coins, enough for 3 images": counted at the price of [forTemplate], else of the dearest style. */
private fun creditsBenefit(p: Plan, trial: Boolean, forTemplate: StyleTemplate?): String {
    val credits = if (trial) p.trialCredits else p.creditsPerMonth
    val price = forTemplate?.credits ?: Templates.all.maxOfOrNull { it.credits } ?: 0
    val images = if (price > 0) credits / price else 0
    return creditsLabel(credits) + (if (trial) "" else " every month") +
        when (images) { 0 -> ""; 1 -> ", enough for 1 image"; else -> ", enough for $images images" }
}

/** What is charged now and what follows. */
@Composable
private fun PriceTable(p: Plan, trial: Boolean, modifier: Modifier = Modifier) {
    @Composable
    fun Line(label: String, price: String, strong: Boolean) = Row(
        Modifier.fillMaxWidth().padding(vertical = 14.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        val weight = if (strong) FontWeight.SemiBold else FontWeight.Normal
        Text(label, fontSize = 15.sp, fontWeight = weight, color = if (strong) RColors.Ink else RColors.Muted, modifier = Modifier.weight(1f))
        Text(price, fontSize = 15.sp, fontWeight = weight, color = if (strong) RColors.Brand else RColors.Muted)
    }
    Column(modifier.fillMaxWidth().background(RColors.Surface, RoundedCornerShape(20.dp)).padding(horizontal = 18.dp)) {
        if (trial) {
            Line("Today", p.trialPrice, strong = true)
            Box(Modifier.fillMaxWidth().height(1.dp).background(RColors.Border))
            Line("After ${p.trialDays} days, ${creditsLabel(p.creditsPerMonth)} a month", "${p.price}/${p.period}", strong = false)
        } else {
            Line("${p.title} plan", "${p.price}/${p.period}", strong = true)
        }
    }
}

@Composable
private fun Benefit(text: String) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Icon(RIcons.Check, null, tint = RColors.Brand, modifier = Modifier.size(20.dp))
        Text(text, fontSize = 15.sp, lineHeight = 20.sp)
    }
}

/** UPI Autopay or card, plus the mobile Razorpay needs when the account has none. */
@Composable
private fun PayDetails(vm: AppViewModel, modifier: Modifier = Modifier) {
    Column(modifier, verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(
            Modifier
                .fillMaxWidth()
                .background(RColors.Surface, RoundedCornerShape(14.dp))
                .padding(4.dp)
                .selectableGroup(),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            listOf("upi" to "UPI Autopay", "card" to "Card").forEach { (method, label) ->
                val on = vm.payMethod == method
                Box(
                    Modifier
                        .weight(1f)
                        .clip(RoundedCornerShape(10.dp))
                        .background(if (on) RColors.Selected else Color.Transparent)
                        .selectable(selected = on, role = Role.RadioButton, onClick = { vm.payMethod = method })
                        .padding(vertical = 10.dp),
                    contentAlignment = Alignment.Center,
                ) { Text(label, fontWeight = FontWeight.SemiBold, fontSize = 15.sp) }
            }
        }
        PayerFields(vm)
    }
}

/** The mobile number Razorpay needs when the account has none. */
@Composable
internal fun PayerFields(vm: AppViewModel, numberFocus: FocusRequester? = null) {
    val focus = LocalFocusManager.current
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        if (vm.needPhone) {
            PayerField(
                value = vm.payerPhone,
                onValueChange = {
                    val before = vm.payerPhone.length
                    vm.onPayerPhoneChange(it)
                    // All ten digits are in: put the keyboard away, the pay button is next
                    if (before < 10 && vm.payerPhone.length == 10) focus.clearFocus()
                },
                placeholder = "10-digit mobile number",
                label = "Mobile number",
                keyboardType = KeyboardType.Phone,
                prefix = vm.countryCode,
                focusRequester = numberFocus,
            )
        }
    }
}

@Composable
private fun PayerField(
    value: String,
    onValueChange: (String) -> Unit,
    placeholder: String,
    label: String,
    keyboardType: KeyboardType,
    prefix: String? = null,
    focusRequester: FocusRequester? = null,
) {
    Row(
        Modifier
            .fillMaxWidth()
            .height(52.dp)
            .border(1.dp, RColors.Border, RoundedCornerShape(14.dp))
            .padding(1.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        prefix?.let {
            Box(
                Modifier
                    .fillMaxHeight()
                    .background(RColors.Surface, RoundedCornerShape(topStart = 13.dp, bottomStart = 13.dp))
                    .padding(horizontal = 14.dp),
                contentAlignment = Alignment.Center,
            ) { Text(it, fontSize = 16.sp, fontWeight = FontWeight.SemiBold) }
            Box(Modifier.width(1.dp).fillMaxHeight().background(RColors.Border))
        }
        BasicTextField(
            value = value,
            onValueChange = onValueChange,
            singleLine = true,
            textStyle = MaterialTheme.typography.bodyLarge.copy(fontSize = 16.sp, color = RColors.Ink),
            cursorBrush = SolidColor(RColors.Brand),
            keyboardOptions = KeyboardOptions(keyboardType = keyboardType, imeAction = ImeAction.Done),
            modifier = Modifier
                .weight(1f)
                .padding(horizontal = 14.dp)
                .then(if (focusRequester != null) Modifier.focusRequester(focusRequester) else Modifier)
                .semantics { contentDescription = label },
            decorationBox = { inner ->
                Box(contentAlignment = Alignment.CenterStart) {
                    if (value.isEmpty()) Text(placeholder, fontSize = 16.sp, color = RColors.Muted)
                    inner()
                }
            },
        )
    }
}

/** The Activity behind a Compose context: Razorpay Checkout opens over it. */
internal fun Context.findActivity(): Activity? {
    var c: Context? = this
    while (c is ContextWrapper) {
        if (c is Activity) return c
        c = c.baseContext
    }
    return null
}
