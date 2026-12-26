package com.appjs.restyle.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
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
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.LifecycleResumeEffect
import com.appjs.restyle.AppViewModel
import com.appjs.restyle.data.StyleTemplate
import com.appjs.restyle.data.TopUpOffer
import com.appjs.restyle.data.UpiApp
import com.appjs.restyle.data.creditsLabel
import com.appjs.restyle.ui.components.PrimaryButton
import com.appjs.restyle.ui.components.RoundButton
import com.appjs.restyle.ui.theme.RColors
import com.appjs.restyle.ui.theme.RIcons

/**
 * Buy more coins with a one-time payment, whether or not they're on a plan. [forTemplate] is the style that
 * needed them, if any. The amounts and the price come from Studio.
 */
@Composable
fun TopUpScreen(
    vm: AppViewModel,
    forTemplate: StyleTemplate?,
    onClose: () -> Unit,
    onBought: () -> Unit,
) {
    val context = LocalContext.current
    val offer = vm.topUpOffer
    val scroll = rememberScrollState()
    var chosen by rememberSaveable { mutableStateOf<Int?>(null) }
    val credits = chosen?.takeIf { offer != null && it in offer.amounts } ?: offer?.step
    var pickingUpiApp by rememberSaveable { mutableStateOf(false) }

    fun pay(app: UpiApp?, qrTerms: String? = null) {
        pickingUpiApp = false
        val activity = context.findActivity() ?: return
        if (credits != null) vm.topUp(activity, credits, app, qrTerms, onBought)
    }
    // Pay in the app shown above the button; with none on the phone, say what can be done
    fun payByUpi() {
        vm.clearNotice()
        vm.checkUpi()
        val app = vm.upiApp
        if (app == null) pickingUpiApp = true else pay(app)
    }
    val suggestNumber = rememberNumberHint { number ->
        vm.onPayerPhoneChange(number)
        if (vm.payerDetailsReady()) payByUpi()
    }
    LaunchedEffect(Unit) {
        vm.clearError()
        vm.clearNotice()
    }
    LifecycleResumeEffect(Unit) {
        vm.checkUpi()
        onPauseOrDispose {}
    }

    Column(
        Modifier.fillMaxSize().background(RColors.Background).imePadding(),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(Modifier.weight(1f)) {
            Column(Modifier.fillMaxSize().verticalScroll(scroll), horizontalAlignment = Alignment.CenterHorizontally) {
                Box(Modifier.fillMaxWidth().height(180.dp)) {
                    CoverStrip(forTemplate)
                    RoundButton(
                        RIcons.Close, "Close", onClose,
                        Modifier.align(Alignment.TopEnd).statusBarsPadding().padding(horizontal = 20.dp, vertical = 8.dp),
                        onPhoto = true,
                    )
                }
                Column(Modifier.widthIn(max = 560.dp).fillMaxWidth().padding(24.dp)) {
                    Text("Top up coins", style = MaterialTheme.typography.displaySmall)
                    Text(
                        if (forTemplate != null) {
                            "${forTemplate.name} uses ${creditsLabel(forTemplate.credits)} per image. You have ${creditsLabel(vm.credits)}."
                        } else {
                            "You have ${creditsLabel(vm.credits)}."
                        },
                        style = MaterialTheme.typography.bodyLarge,
                        color = RColors.Muted,
                        modifier = Modifier.padding(top = 8.dp),
                    )
                    if (offer == null) {
                        Text("Coins aren't on sale right now.", fontSize = 14.sp, color = RColors.Muted, modifier = Modifier.padding(top = 20.dp))
                    } else {
                        AmountStepper(offer, credits ?: offer.step, Modifier.padding(top = 24.dp)) { chosen = it }
                    }
                }
            }
            StatusBarShade()
            // Once text scrolls up there, the clock needs a plain background
            val coverGone = with(LocalDensity.current) { scroll.value.toDp() } > 140.dp
            if (coverGone) Box(Modifier.fillMaxWidth().background(RColors.Background).statusBarsPadding())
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
            if (offer != null && credits != null) {
                if (vm.needEmail || vm.needPhone) {
                    PayerFields(vm)
                    Spacer(Modifier.height(12.dp))
                }
                PayWithRow(vm.upiApp, enabled = !vm.paying, onChange = { pickingUpiApp = true })
                Spacer(Modifier.height(8.dp))
                PrimaryButton(
                    text = "Pay ${offer.price(credits)}",
                    onClick = {
                        when {
                            vm.payerDetailsReady() -> payByUpi()
                            vm.needPhone && vm.payerPhone.isEmpty() -> suggestNumber()
                        }
                    },
                    loading = vm.paying,
                )
                Text(
                    if (vm.hasPlan) "One-time payment through Razorpay. Your plan doesn't change." else "One-time payment through Razorpay. It doesn't start a plan.",
                    fontSize = 12.sp,
                    lineHeight = 18.sp,
                    color = RColors.Muted,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                )
            }
        }
    }

    if (pickingUpiApp && offer != null && credits != null) {
        val terms = "${creditsLabel(credits)}, one-time payment."
        UpiPicker(
            apps = vm.upiApps,
            chosen = vm.upiApp,
            onChoose = { app ->
                pickingUpiApp = false
                vm.chooseUpiApp(app)
            },
            onQr = { pay(null, qrTerms = terms) },
            onDismiss = { pickingUpiApp = false },
            // Razorpay's own checkout
            onOther = { pay(null) },
        )
    }
    QrSheet(vm)
}

/** How many coins to buy: one [TopUpOffer.step] more or less with each tap. */
@Composable
private fun AmountStepper(offer: TopUpOffer, credits: Int, modifier: Modifier, onChange: (Int) -> Unit) {
    val fewer = (credits - offer.step).takeIf { it in offer.amounts }
    val more = (credits + offer.step).takeIf { it in offer.amounts }
    Row(
        modifier.fillMaxWidth().background(RColors.Surface, RoundedCornerShape(22.dp)).padding(16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        StepButton(RIcons.Minus, "${creditsLabel(offer.step)} fewer", fewer, onChange)
        Column(
            Modifier.weight(1f).padding(horizontal = 8.dp)
                .semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite },
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text(creditsLabel(credits), fontSize = 26.sp, lineHeight = 32.sp, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center)
            Text(offer.price(credits), fontSize = 15.sp, color = RColors.Muted)
        }
        StepButton(RIcons.Plus, "${creditsLabel(offer.step)} more", more, onChange)
    }
}

/** Changes the amount to [to]; dimmed at the end of the range, where there is none. */
@Composable
private fun StepButton(icon: ImageVector, label: String, to: Int?, onChange: (Int) -> Unit) = RoundButton(
    icon, label, { to?.let(onChange) },
    Modifier.alpha(if (to == null) 0.4f else 1f),
    size = 52.dp,
    enabled = to != null,
)
