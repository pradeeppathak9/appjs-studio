package com.appjs.restyle.ui.screens

import androidx.compose.foundation.background
import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.LifecycleResumeEffect
import com.appjs.restyle.AppViewModel
import com.appjs.restyle.data.Plan
import com.appjs.restyle.data.StyleTemplate
import com.appjs.restyle.data.Templates
import com.appjs.restyle.data.creditsLabel
import com.appjs.restyle.ui.components.NavIconButton
import com.appjs.restyle.ui.components.Pill
import com.appjs.restyle.ui.components.PrimaryButton
import com.appjs.restyle.ui.theme.RColors
import com.appjs.restyle.ui.theme.RIcons

/**
 * Shown when the user taps a style they can't afford (or asks for credits).
 * [forTemplate] is the style that sent them here, if any. [payNow]: they already tapped Start trial or
 * Subscribe for [planSlug], so a UPI build opens the list of UPI apps right away (once it has the mobile
 * number Razorpay needs, which is typed above the button).
 */
@Composable
fun SubscribeScreen(
    vm: AppViewModel,
    forTemplate: StyleTemplate?,
    planSlug: String? = null,
    payNow: Boolean = false,
    onClose: () -> Unit,
    onSubscribed: () -> Unit,
) {
    val context = LocalContext.current
    var selectedSlug by rememberSaveable { mutableStateOf(planSlug) }
    val selected: Plan? = vm.plans.firstOrNull { it.slug == selectedSlug }
        ?: vm.plans.firstOrNull { it.badge != null } ?: vm.plans.firstOrNull()
    val canBuy = vm.paymentsEnabled && !vm.hasRenewingPlan
    var pickingUpiApp by rememberSaveable { mutableStateOf(false) }
    var payNowDone by rememberSaveable { mutableStateOf(false) }
    // UPI build: pick the UPI app that takes the payment
    fun showUpiApps() {
        vm.clearNotice()
        vm.checkUpi()
        pickingUpiApp = true
    }
    val suggestNumber = rememberNumberHint { number ->
        vm.onPayerPhoneChange(number)
        if (vm.payerDetailsReady()) showUpiApps()
    }
    fun pickUpiApp() {
        when {
            vm.paying -> Unit
            vm.payerDetailsReady() -> showUpiApps()
            vm.needPhone && vm.payerPhone.isEmpty() -> suggestNumber()
        }
    }
    LaunchedEffect(Unit) {
        vm.clearError()
        vm.clearNotice()
        if (payNow && !payNowDone && vm.upiDirect && canBuy) pickUpiApp()
        payNowDone = true
    }
    if (vm.upiDirect) {
        LifecycleResumeEffect(Unit) {
            vm.checkUpi()
            onPauseOrDispose {}
        }
    }

    Column(
        Modifier
            .fillMaxSize()
            .background(Color.White)
            .safeDrawingPadding()
            .padding(start = 20.dp, end = 20.dp, top = 8.dp, bottom = 16.dp),
    ) {
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState())) {
            NavIconButton(RIcons.Close, "Close", onClose, Modifier.offset(x = (-12).dp))

            Box(
                Modifier.padding(top = 8.dp).size(56.dp).background(RColors.Brand, RoundedCornerShape(16.dp)),
                contentAlignment = Alignment.Center,
            ) { Icon(RIcons.Sparkles, null, tint = Color.White, modifier = Modifier.size(28.dp)) }

            Text(
                "Get credits to create",
                style = MaterialTheme.typography.displaySmall,
                modifier = Modifier.padding(top = 20.dp),
            )
            Text(
                if (forTemplate != null) {
                    "${forTemplate.name} uses ${creditsLabel(forTemplate.credits)} per image. " +
                        "You have ${creditsLabel(vm.credits)}."
                } else {
                    "You have ${creditsLabel(vm.credits)}. Subscribe to get fresh credits every month."
                },
                style = MaterialTheme.typography.bodyLarge,
                color = RColors.Muted,
                modifier = Modifier.padding(top = 8.dp),
            )

            Column(
                Modifier.padding(top = 24.dp).selectableGroup(),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                if (vm.plans.isEmpty()) {
                    Text("No plans are on offer right now.", fontSize = 14.sp, color = RColors.Muted)
                }
                vm.plans.forEach { p -> PlanCard(p, selected = p == selected, onSelect = { selectedSlug = p.slug }) }
            }

            Column(Modifier.padding(top = 24.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                selected?.let { Benefit("${it.creditsPerMonth} credits every month") }
                Benefit("All ${Templates.all.size} styles, plus new ones as they're added")
                Benefit("Cancel anytime")
            }

            if (canBuy && selected != null && vm.showPayDetails) {
                PayDetails(vm, Modifier.padding(top = 24.dp))
            }
        }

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
        if (vm.planName != null) {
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
        if (canBuy && selected != null && vm.upiDirect && (vm.needEmail || vm.needPhone)) {
            PayerFields(vm)
            Spacer(Modifier.height(12.dp))
        }
        if (!(vm.paymentsEnabled && vm.hasRenewingPlan)) {
            PrimaryButton(
                text = when {
                    !vm.paymentsEnabled -> "Coming soon"
                    selected == null -> "Subscribe"
                    vm.startsTrial(selected) -> TrialText.label(selected)
                    else -> "Subscribe · ${selected.price}/${selected.period}"
                },
                onClick = {
                    val activity = context.findActivity()
                    when {
                        selected == null || activity == null -> Unit
                        vm.upiDirect -> pickUpiApp()
                        else -> vm.subscribe(activity, selected, onDone = onSubscribed)
                    }
                },
                enabled = selected != null && vm.paymentsEnabled,
                loading = vm.paying,
            )
            if (selected != null && vm.paymentsEnabled && vm.startsTrial(selected)) {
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
                "Paid by UPI Autopay through Razorpay. Renews automatically; cancel anytime from your profile."
            } else {
                "Paid plans are coming soon to the app."
            },
            fontSize = 12.sp,
            lineHeight = 18.sp,
            color = RColors.Muted,
            textAlign = TextAlign.Center,
            modifier = Modifier.fillMaxWidth().padding(top = 12.dp),
        )
    }

    if (pickingUpiApp && selected != null) {
        val trial = vm.startsTrial(selected)
        UpiPicker(
            apps = vm.upiApps,
            amount = if (trial) selected.trialPrice else selected.price,
            terms = if (trial) TrialText.note(selected) else "Renews every ${selected.period}. Cancel anytime from your profile.",
            onPay = { app ->
                pickingUpiApp = false
                context.findActivity()?.let { vm.subscribe(it, selected, app, onSubscribed) }
            },
            onDismiss = { pickingUpiApp = false },
        )
    }
}

@Composable
private fun PlanCard(plan: Plan, selected: Boolean, onSelect: () -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(18.dp))
            .background(if (selected) RColors.BrandTint else Color.White)
            .border(if (selected) 2.dp else 1.dp, if (selected) RColors.Brand else RColors.Border, RoundedCornerShape(18.dp))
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
                plan.badge?.let { Pill(it, RColors.Ink, Color.White, height = 22.dp, fontSize = 11) }
            }
            Text(plan.note, fontSize = 13.sp, color = RColors.Muted)
        }
        Column(horizontalAlignment = Alignment.End) {
            Text(plan.price, fontSize = 18.sp, fontWeight = FontWeight.Bold)
            Text("/${plan.period}", fontSize = 12.sp, color = RColors.Muted)
        }
    }
}

@Composable
private fun Benefit(text: String) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Box(Modifier.size(24.dp).background(RColors.BrandSoft, CircleShape), contentAlignment = Alignment.Center) {
            Icon(RIcons.Check, null, tint = RColors.BrandDark, modifier = Modifier.size(14.dp))
        }
        Text(text, fontSize = 15.sp, color = RColors.Ink2)
    }
}

/** UPI Autopay or card, plus the email / mobile Razorpay needs when the account has none. */
@Composable
private fun PayDetails(vm: AppViewModel, modifier: Modifier = Modifier) {
    Column(modifier, verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(
            Modifier
                .fillMaxWidth()
                .background(RColors.Field, RoundedCornerShape(14.dp))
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
                        .background(if (on) Color.White else Color.Transparent)
                        .selectable(selected = on, role = Role.RadioButton, onClick = { vm.payMethod = method })
                        .padding(vertical = 10.dp),
                    contentAlignment = Alignment.Center,
                ) { Text(label, fontWeight = FontWeight.SemiBold, fontSize = 15.sp) }
            }
        }
        PayerFields(vm)
    }
}

/** The email / mobile Razorpay needs when the account has none. */
@Composable
private fun PayerFields(vm: AppViewModel) {
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        if (vm.needEmail) {
            PayerField(
                value = vm.payerEmail,
                onValueChange = vm::onPayerEmailChange,
                placeholder = "Email for the receipt",
                label = "Email",
                keyboardType = KeyboardType.Email,
            )
        }
        if (vm.needPhone) {
            PayerField(
                value = vm.payerPhone,
                onValueChange = vm::onPayerPhoneChange,
                placeholder = "10-digit mobile number",
                label = "Mobile number",
                keyboardType = KeyboardType.Phone,
                prefix = vm.countryCode,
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
            textStyle = MaterialTheme.typography.bodyLarge.copy(fontSize = 16.sp),
            cursorBrush = SolidColor(RColors.Brand),
            keyboardOptions = KeyboardOptions(keyboardType = keyboardType, imeAction = ImeAction.Done),
            modifier = Modifier
                .weight(1f)
                .padding(horizontal = 14.dp)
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
