package com.appjs.restyle.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.LifecycleResumeEffect
import com.appjs.restyle.AppViewModel
import com.appjs.restyle.data.StyleTemplate
import com.appjs.restyle.data.UpiApp
import com.appjs.restyle.data.creditsLabel
import com.appjs.restyle.ui.components.PrimaryButton
import com.appjs.restyle.ui.components.RoundButton
import com.appjs.restyle.ui.theme.RColors
import com.appjs.restyle.ui.theme.RIcons

/**
 * Buy more coins with a one-time payment, for someone on a plan or trial. [forTemplate] is the style that
 * needed them, if any. The amounts and the price come from Studio.
 */
@Composable
fun TopUpScreen(
    vm: AppViewModel,
    forTemplate: StyleTemplate?,
    onClose: () -> Unit,
    onBought: () -> Unit,
    onSubscribe: () -> Unit,
) {
    val context = LocalContext.current
    val offer = vm.topUpOffer
    val scroll = rememberScrollState()
    var chosen by rememberSaveable { mutableStateOf<Int?>(null) }
    val credits = chosen?.takeIf { offer != null && it in offer.amounts } ?: offer?.step
    var pickingUpiApp by rememberSaveable { mutableStateOf(false) }

    fun pay(app: UpiApp?) {
        val activity = context.findActivity() ?: return
        if (credits != null) vm.topUp(activity, credits, app, onBought)
    }
    // With no UPI app on the phone, Razorpay's own checkout offers the other ways to pay
    fun pickUpiApp() {
        vm.clearNotice()
        vm.checkUpi()
        if (vm.upiApps.isEmpty()) pay(null) else pickingUpiApp = true
    }
    val suggestNumber = rememberNumberHint { number ->
        vm.onPayerPhoneChange(number)
        if (vm.payerDetailsReady()) pickUpiApp()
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
        Modifier.fillMaxSize().background(RColors.Background).navigationBarsPadding().imePadding(),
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
                        val text = if (!vm.hasPlan) "Subscribe to a plan to get more coins." else "Coins aren't on sale right now."
                        Text(text, fontSize = 14.sp, color = RColors.Muted, modifier = Modifier.padding(top = 20.dp))
                    } else {
                        Column(Modifier.padding(top = 20.dp).selectableGroup(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            offer.amounts.chunked(2).forEach { pair ->
                                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                    pair.forEach { n ->
                                        AmountTile(creditsLabel(n), offer.price(n), n == credits, Modifier.weight(1f)) { chosen = n }
                                    }
                                    if (pair.size == 1) Spacer(Modifier.weight(1f))
                                }
                            }
                        }
                    }
                }
            }
            StatusBarShade()
            // Once text scrolls up there, the clock needs a plain background
            val coverGone = with(LocalDensity.current) { scroll.value.toDp() } > 140.dp
            if (coverGone) Box(Modifier.fillMaxWidth().background(RColors.Background).statusBarsPadding())
        }

        Column(Modifier.widthIn(max = 560.dp).padding(horizontal = 24.dp).padding(top = 12.dp, bottom = 16.dp)) {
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
            if (offer == null && !vm.hasPlan) PrimaryButton(text = "See plans", onClick = onSubscribe)
            if (offer != null && credits != null) {
                if (vm.needEmail || vm.needPhone) {
                    PayerFields(vm)
                    Spacer(Modifier.height(12.dp))
                }
                PrimaryButton(
                    text = "Pay ${offer.price(credits)}",
                    onClick = {
                        when {
                            vm.payerDetailsReady() -> pickUpiApp()
                            vm.needPhone && vm.payerPhone.isEmpty() -> suggestNumber()
                        }
                    },
                    loading = vm.paying,
                )
                Text(
                    "One-time payment through Razorpay. Your plan doesn't change.",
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
        UpiPicker(
            apps = vm.upiApps,
            amount = offer.price(credits),
            terms = "${creditsLabel(credits)}, one-time payment.",
            onPay = { app ->
                pickingUpiApp = false
                pay(app)
            },
            onDismiss = { pickingUpiApp = false },
        )
    }
}

@Composable
private fun AmountTile(coins: String, price: String, selected: Boolean, modifier: Modifier, onSelect: () -> Unit) {
    val shape = RoundedCornerShape(18.dp)
    Column(
        modifier
            .clip(shape)
            .background(if (selected) RColors.BrandTint else RColors.Surface)
            .border(2.dp, if (selected) RColors.Brand else Color.Transparent, shape)
            .selectable(selected = selected, role = Role.RadioButton, onClick = onSelect)
            .padding(horizontal = 16.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        Text(coins, fontSize = 16.sp, fontWeight = FontWeight.Bold)
        Text(price, fontSize = 14.sp, color = RColors.Muted)
    }
}
