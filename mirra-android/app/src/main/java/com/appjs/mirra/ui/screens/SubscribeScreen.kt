package com.appjs.mirra.ui.screens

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
import com.appjs.mirra.AppViewModel
import com.appjs.mirra.data.Plan
import com.appjs.mirra.data.StyleTemplate
import com.appjs.mirra.data.Templates
import com.appjs.mirra.data.creditsLabel
import com.appjs.mirra.ui.components.Pill
import com.appjs.mirra.ui.components.PrimaryButton
import com.appjs.mirra.ui.components.RoundButton
import com.appjs.mirra.ui.components.StyleCover
import com.appjs.mirra.ui.theme.MColors
import com.appjs.mirra.ui.theme.RIcons

/**
 * Shown when the user taps a style they can't afford (or asks for credits), when a subscriber can move up to an
 * unlimited plan, and by itself after sign-in or on opening the app when Studio has that on.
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
    onTopUp: () -> Unit,
) {
    val context = LocalContext.current
    var selectedSlug by rememberSaveable { mutableStateOf(planSlug) }
    // A subscriber can only move up: to an unlimited plan, which takes the place of theirs
    val goUnlimited = vm.canUpgradeToUnlimited
    val plans = if (goUnlimited) vm.plans.filter { it.unlimited } else vm.plans
    val selected: Plan? = plans.firstOrNull { it.slug == selectedSlug }
        ?: plans.firstOrNull { it.badge != null } ?: plans.firstOrNull()
    val upgradeFromTrial = selected != null && vm.canUpgradeFromTrial
    val upgrading = upgradeFromTrial || goUnlimited
    val canBuy = vm.paymentsEnabled && (!vm.hasRenewingPlan || upgrading)
    var pendingSkipTrial by rememberSaveable { mutableStateOf(false) }
    var pickingUpiApp by rememberSaveable { mutableStateOf(false) }
    // UPI build: pay in the app shown above the button; with none on the phone, say what can be done
    fun payByUpi(skipTrial: Boolean) {
        vm.clearNotice()
        val activity = context.findActivity()
        if (selected == null || activity == null) return
        if (vm.isCashfree) {
            vm.subscribe(activity, selected, upiApp = null, skipTrial = skipTrial, onDone = onSubscribed)
            return
        }
        vm.checkUpi()
        val app = vm.upiApp
        when {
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
        vm.ensureBillingLoaded()
        if (vm.upiDirect && !vm.isCashfree) com.appjs.mirra.data.RazorpayCheckout.warmUpUpi(context)
    }
    val keyboard = LocalSoftwareKeyboardController.current

    // The keyboard pushes the plan's details up with it, so the prices stay in view right above the pay bar
    val scroll = rememberScrollState()
    val density = LocalDensity.current
    val ime = WindowInsets.ime
    LaunchedEffect(scroll, ime, density) {
        snapshotFlow { if (ime.getBottom(density) > 0) scroll.maxValue else null }
            .collect { if (it != null) scroll.scrollTo(it) }
    }

    val trial = selected != null && vm.paymentsEnabled && vm.startsTrial(selected) && !upgrading
    Box(Modifier.fillMaxSize()) {
    Column(
        Modifier.fillMaxSize().background(MColors.Background).imePadding(),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(Modifier.weight(1f)) {
            Column(Modifier.fillMaxSize().verticalScroll(scroll), horizontalAlignment = Alignment.CenterHorizontally) {
                Box(Modifier.fillMaxWidth().height(220.dp)) { CoverStrip(forTemplate) }
                Column(Modifier.widthIn(max = 560.dp).fillMaxWidth().padding(start = 24.dp, end = 24.dp, top = 24.dp, bottom = 20.dp)) {
                    Text(
                        when {
                            upgrading && selected?.unlimited == true -> "Go unlimited today"
                            upgradeFromTrial -> {
                                val n = imageCount(selected.creditsPerMonth, forTemplate)
                                if (n > 0) "Get $n images today" else "Unlock ${creditsLabel(selected.creditsPerMonth)} today"
                            }
                            trial -> "${selected.trialDays} days of Drapix for ${selected.trialPrice}"
                            selected?.unlimited == true -> "Create without counting coins"
                            else -> "Get coins to create"
                        },
                        style = MaterialTheme.typography.displaySmall,
                    )
                    if (upgrading || !trial || forTemplate != null) Text(
                        when {
                            goUnlimited ->
                                "The ${selected?.title} plan replaces your ${vm.planName} plan as soon as you pay. Your coins stay."
                            upgradeFromTrial ->
                                "Out of trial coins? Start your full ${selected.title} plan right away. Your trial won't be charged separately."
                            forTemplate != null ->
                                "${forTemplate.name} uses ${creditsLabel(forTemplate.credits)} per image. " +
                                    "You have ${creditsLabel(vm.credits)}."
                            selected?.unlimited == true ->
                                "You have ${creditsLabel(vm.credits)}. On this plan your creations don't use them."
                            else ->
                                "You have ${creditsLabel(vm.credits)}. Subscribe to get fresh coins every ${selected?.creditPeriod ?: "month"}."
                        },
                        style = MaterialTheme.typography.bodyLarge,
                        color = MColors.Muted,
                        modifier = Modifier.padding(top = 8.dp),
                    )

                    Column(Modifier.padding(top = 20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        if (selected != null && selected.unlimited) {
                            if (trial) Benefit("${creditsBenefit(selected, trial, forTemplate)} in the trial")
                            Benefit(unlimitedBenefit(selected, afterTrial = trial))
                        }
                        if (selected != null && (!selected.unlimited || !trial && selected.creditsPerMonth > 0)) {
                            Benefit(creditsBenefit(selected, trial, forTemplate))
                        }
                        if (selected != null && selected.unlimited && !selected.unlimitedVideos && Templates.all.any { it.video }) {
                            Benefit("Videos still use coins")
                        }
                        Benefit("Any of the ${Templates.all.size} styles")
                        Benefit(if (trial) "Cancel a day before the trial ends and pay nothing more" else "Cancel anytime from your profile")
                    }

                    if (plans.isEmpty()) {
                        Text("No plans are on offer right now.", fontSize = 14.sp, color = MColors.Muted, modifier = Modifier.padding(top = 20.dp))
                    }
                    // With one plan there is nothing to choose
                    if (plans.size > 1) Column(
                        Modifier.padding(top = 20.dp).selectableGroup(),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        plans.forEach { p -> PlanCard(p, selected = p == selected, onSelect = { selectedSlug = p.slug }) }
                    }
                    if (selected != null && (trial || upgrading || plans.size == 1)) {
                        PriceTable(selected, trial = trial, Modifier.padding(top = 20.dp))
                    }

                    if (canBuy && selected != null && vm.showPayDetails) {
                        PayDetails(vm, Modifier.padding(top = 24.dp))
                    }
                }
            }
            // Once text scrolls up there, the clock needs a plain background; over the cover, shade it
            val coverGone = with(density) { scroll.value.toDp() } > 180.dp
            if (coverGone) {
                Box(Modifier.fillMaxWidth().background(MColors.Background).statusBarsPadding())
            } else {
                StatusBarShade()
            }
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
                .background(MColors.Surface, RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp))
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
                    color = MColors.Ink2,
                    textAlign = TextAlign.Center,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(bottom = 10.dp)
                        .background(MColors.BrandTint, RoundedCornerShape(14.dp))
                        .padding(horizontal = 16.dp, vertical = 12.dp),
                )
            }

            vm.error?.let {
                Text(
                    it,
                    fontSize = 13.sp,
                    lineHeight = 19.sp,
                    color = MColors.Error,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth().padding(bottom = 10.dp),
                )
            }
            if (vm.planName != null && !upgrading && !(vm.cancelAtPeriodEnd && vm.credits < vm.minStyleCredits)) {
                Text(
                    when {
                        vm.cancelAtPeriodEnd ->
                            "Your ${if (vm.onTrial) "trial" else "${vm.planName} plan"} ends on ${longDate(vm.periodEnd)}."
                        vm.paymentsEnabled && vm.hasRenewingPlan ->
                            "You're on the ${vm.planName} plan. Manage it from your profile."
                        else -> "You're on the ${vm.planName} plan."
                    },
                    fontSize = 12.sp,
                    color = MColors.Muted,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp),
                )
            }
            if (canBuy && selected != null && vm.upiDirect && vm.needPhone) {
                PayerFields(vm, numberFocus)
                Spacer(Modifier.height(12.dp))
            }
            if (!(vm.paymentsEnabled && vm.hasRenewingPlan && !upgrading)) {
                if (canBuy && selected != null && vm.upiDirect && !vm.isCashfree) {
                    PayWithRow(vm.upiApp, enabled = !vm.paying, onChange = { pickingUpiApp = true })
                    Spacer(Modifier.height(8.dp))
                }
                PrimaryButton(
                    text = when {
                        !vm.paymentsEnabled -> "Coming soon"
                        selected == null -> "Subscribe"
                        upgrading -> fullPlanAmount(selected, forTemplate)
                        trial -> trialPrimaryCta(selected, forTemplate)
                        else -> "Subscribe · ${selected.price}/${selected.period}"
                    },
                    onClick = { beginCheckout(skipTrial = upgrading) },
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
                        Text("Need more right away?", fontSize = 12.sp, color = MColors.Muted)
                        Text(
                            fullPlanAmount(selected, forTemplate),
                            fontSize = 13.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = MColors.Brand,
                            textAlign = TextAlign.Center,
                        )
                    }
                }
                if (goUnlimited && (vm.canTopUp || forTemplate != null && vm.canTopUpForTemplate)) {
                    Text(
                        "Or top up coins",
                        fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = MColors.Brand,
                        textAlign = TextAlign.Center,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 8.dp)
                            .clip(RoundedCornerShape(12.dp))
                            .clickable(enabled = !vm.paying, role = Role.Button, onClick = onTopUp)
                            .padding(vertical = 10.dp),
                    )
                }
                if (selected != null && vm.paymentsEnabled && trial && !vm.upiDirect) {
                    Text(
                        TrialText.note(selected),
                        fontSize = 12.sp,
                        lineHeight = 18.sp,
                        color = MColors.Muted,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                    )
                }
            }
            Text(
                if (vm.playEnabled) {
                    "Paid through Google Play. Renews automatically; cancel anytime from your profile."
                } else if (vm.upiDirect) {
                    "UPI Autopay. Cancel anytime from your UPI app or in Drapix."
                } else {
                    "Paid plans are coming soon to the app."
                },
                fontSize = 12.sp,
                lineHeight = 18.sp,
                color = MColors.Muted,
                textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
            )
        }
    }

    if (pickingUpiApp && selected != null) {
        val qrSkip = pendingSkipTrial || upgrading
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
    val status = vm.payingStatus
    if (vm.paying && vm.qr == null && status != null) {
        PayingOverlay(status.first, status.second)
    }
    }
}

@Composable
private fun PlanCard(plan: Plan, selected: Boolean, onSelect: () -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(20.dp))
            .background(if (selected) MColors.BrandTint else MColors.Surface)
            .border(if (selected) 2.dp else 1.dp, if (selected) MColors.Brand else MColors.Border, RoundedCornerShape(20.dp))
            .selectable(selected = selected, role = Role.RadioButton, onClick = onSelect)
            .padding(16.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        // Radio indicator
        Box(
            Modifier
                .size(22.dp)
                .border(2.dp, if (selected) MColors.Brand else MColors.BorderStrong, CircleShape)
                .padding(5.dp)
                .background(if (selected) MColors.Brand else Color.Transparent, CircleShape),
        )
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(plan.title, fontSize = 17.sp, fontWeight = FontWeight.Bold)
                plan.badge?.let { Pill(it, MColors.Brand, MColors.OnBrand, height = 22.dp, fontSize = 11) }
            }
            if (plan.note.isNotBlank()) Text(plan.note, fontSize = 13.sp, color = MColors.Muted)
            if (plan.unlimited) Text(plan.limits ?: "No limit", fontSize = 13.sp, color = MColors.Muted)
        }
        Column(horizontalAlignment = Alignment.End) {
            Text(plan.price, fontSize = 18.sp, fontWeight = FontWeight.Bold)
            Text("/${plan.period}", fontSize = 12.sp, color = MColors.Muted)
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
    val per = shortPeriod(p.period)
    if (p.unlimited) return "Go unlimited today — ${p.price}/$per"
    val n = imageCount(p.creditsPerMonth, forTemplate)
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
    return creditsLabel(credits) + (if (trial) "" else " every ${p.creditPeriod}") +
        when (images) { 0 -> ""; 1 -> ", enough for 1 image"; else -> ", enough for $images images" }
}

/** "Unlimited images: up to 5 every 3 hours and 10 a day": the limits are always said with it. */
private fun unlimitedBenefit(p: Plan, afterTrial: Boolean): String =
    (if (afterTrial) "Then unlimited " else "Unlimited ") + (if (p.unlimitedVideos) "creations" else "images") +
        (p.limits?.let { ": ${it.replaceFirstChar(Char::lowercase)}" } ?: "")

/** The paid trial's wording. */
private object TrialText {
    fun label(p: Plan) = "Start trial · ${p.trialPrice} for ${p.trialDays} days"
    fun note(p: Plan) =
        "Then ${p.price}/${p.period}. Cancel at least a day before the trial ends and you won't be charged again."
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
        Text(label, fontSize = 15.sp, fontWeight = weight, color = if (strong) MColors.Ink else MColors.Muted, modifier = Modifier.weight(1f))
        Text(price, fontSize = 15.sp, fontWeight = weight, color = if (strong) MColors.Brand else MColors.Muted)
    }
    Column(modifier.fillMaxWidth().background(MColors.Surface, RoundedCornerShape(20.dp)).padding(horizontal = 18.dp)) {
        if (trial) {
            Line("Today", p.trialPrice, strong = true)
            Box(Modifier.fillMaxWidth().height(1.dp).background(MColors.Border))
            Line("After ${p.trialDays} days, " + if (p.unlimited) "unlimited" else "${creditsLabel(p.creditsPerMonth)} a ${p.creditPeriod}", "${p.price}/${p.period}", strong = false)
        } else {
            Line("${p.title} plan", "${p.price}/${p.period}", strong = true)
        }
    }
}

@Composable
private fun Benefit(text: String) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Icon(RIcons.Check, null, tint = MColors.Brand, modifier = Modifier.size(20.dp))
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
                .background(MColors.Surface, RoundedCornerShape(14.dp))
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
                        .background(if (on) MColors.Selected else Color.Transparent)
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
            .border(1.dp, MColors.Border, RoundedCornerShape(14.dp))
            .padding(1.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        prefix?.let {
            Box(
                Modifier
                    .fillMaxHeight()
                    .background(MColors.Surface, RoundedCornerShape(topStart = 13.dp, bottomStart = 13.dp))
                    .padding(horizontal = 14.dp),
                contentAlignment = Alignment.Center,
            ) { Text(it, fontSize = 16.sp, fontWeight = FontWeight.SemiBold) }
            Box(Modifier.width(1.dp).fillMaxHeight().background(MColors.Border))
        }
        BasicTextField(
            value = value,
            onValueChange = onValueChange,
            singleLine = true,
            textStyle = MaterialTheme.typography.bodyLarge.copy(fontSize = 16.sp, color = MColors.Ink),
            cursorBrush = SolidColor(MColors.Brand),
            keyboardOptions = KeyboardOptions(keyboardType = keyboardType, imeAction = ImeAction.Done),
            modifier = Modifier
                .weight(1f)
                .padding(horizontal = 14.dp)
                .then(if (focusRequester != null) Modifier.focusRequester(focusRequester) else Modifier)
                .semantics { contentDescription = label },
            decorationBox = { inner ->
                Box(contentAlignment = Alignment.CenterStart) {
                    if (value.isEmpty()) Text(placeholder, fontSize = 16.sp, color = MColors.Muted)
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
