package com.appjs.mirra.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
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
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.appjs.mirra.AppViewModel
import com.appjs.mirra.data.StyleTemplate
import com.appjs.mirra.data.Templates
import com.appjs.mirra.data.TopUpOffer
import com.appjs.mirra.data.UpiApp
import com.appjs.mirra.data.creditsLabel
import com.appjs.mirra.ui.components.PrimaryButton
import com.appjs.mirra.ui.components.RoundButton
import com.appjs.mirra.ui.theme.MColors
import com.appjs.mirra.ui.theme.RIcons

/**
 * Buy more coins with a one-time payment, whether or not they're on a plan. [forTemplate] is the style that
 * needed them, if any. Starts at the minimum (₹100) with quick presets and a custom amount option up to ₹5,000.
 */
@Composable
fun TopUpScreen(
    vm: AppViewModel,
    forTemplate: StyleTemplate?,
    onClose: () -> Unit,
    onBought: () -> Unit,
) {
    val context = LocalContext.current
    val focusManager = LocalFocusManager.current
    val keyboard = LocalSoftwareKeyboardController.current
    val offer = vm.topUpOffer
    val eligible = offer != null && (vm.canTopUp || (forTemplate != null && vm.canTopUpForTemplate))
    val scroll = rememberScrollState()
    var amountText by rememberSaveable(offer?.minCredits) { mutableStateOf(offer?.minRupees?.toString().orEmpty()) }
    var customMode by rememberSaveable { mutableStateOf(false) }
    val amountFocus = remember { FocusRequester() }
    val parsedAmount = amountText.toIntOrNull()
    val (credits, amountError) = offer?.validateAmount(parsedAmount) ?: (null to null)
    var pickingUpiApp by rememberSaveable { mutableStateOf(false) }

    fun pay(app: UpiApp?, qrTerms: String? = null) {
        pickingUpiApp = false
        val activity = context.findActivity() ?: return
        if (credits != null) vm.topUp(activity, credits, app, qrTerms, onBought)
    }
    // Pay in the app shown above the button; with none on the phone, say what can be done
    fun payByUpi() {
        vm.clearNotice()
        if (vm.isCashfree) {
            pay(null)
            return
        }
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
        if (vm.upiDirect && !vm.isCashfree) com.appjs.mirra.data.RazorpayCheckout.warmUpUpi(context)
    }

    // Keep the amount card and pay bar visible above the numeric keyboard
    val density = LocalDensity.current
    val ime = WindowInsets.ime
    LaunchedEffect(scroll, ime, density) {
        snapshotFlow { if (ime.getBottom(density) > 0) scroll.maxValue else null }
            .collect { if (it != null) scroll.scrollTo(it) }
    }

    Box(Modifier.fillMaxSize()) {
    Column(
        Modifier.fillMaxSize().background(MColors.Background).imePadding(),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(Modifier.weight(1f)) {
            Column(Modifier.fillMaxSize().verticalScroll(scroll), horizontalAlignment = Alignment.CenterHorizontally) {
                Box(Modifier.fillMaxWidth().height(180.dp)) {
                    CoverStrip(forTemplate)
                    RoundButton(
                        RIcons.Close, "Close",
                        onClick = {
                            keyboard?.hide()
                            onClose()
                        },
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
                        color = MColors.Muted,
                        modifier = Modifier.padding(top = 8.dp),
                    )
                    if (!eligible) {
                        Text(
                            if (offer == null) {
                                "Coins aren't on sale right now."
                            } else {
                                "Top-ups are available for active subscribers once you run out of coins."
                            },
                            fontSize = 14.sp,
                            color = MColors.Muted,
                            modifier = Modifier.padding(top = 20.dp),
                        )
                    } else {
                        val presets = remember(offer) { offer.presetAmounts }
                        AmountInputCard(
                            offer = offer,
                            amountText = amountText,
                            credits = credits,
                            amountError = amountError,
                            customMode = customMode,
                            forTemplate = forTemplate,
                            focusRequester = amountFocus,
                            onAmountChange = { raw ->
                                val cleaned = raw.filter { it.isDigit() }.take(5)
                                amountText = cleaned
                                val value = cleaned.toIntOrNull()
                                customMode = value == null || value !in presets
                            },
                            onClear = {
                                amountText = ""
                                customMode = true
                                runCatching { amountFocus.requestFocus() }
                                keyboard?.show()
                            },
                            onDone = { focusManager.clearFocus() },
                            modifier = Modifier.padding(top = 24.dp),
                        )
                        PresetAmountRow(
                            offer = offer,
                            presets = presets,
                            selectedAmount = parsedAmount,
                            customSelected = customMode || (parsedAmount != null && parsedAmount !in presets),
                            onPickPreset = { r ->
                                amountText = r.toString()
                                customMode = false
                                focusManager.clearFocus()
                                keyboard?.hide()
                            },
                            onPickCustom = {
                                customMode = true
                                runCatching { amountFocus.requestFocus() }
                                keyboard?.show()
                            },
                            modifier = Modifier.padding(top = 14.dp),
                        )
                    }
                }
            }
            StatusBarShade()
            // Once text scrolls up there, the clock needs a plain background
            val coverGone = with(density) { scroll.value.toDp() } > 140.dp
            if (coverGone) Box(Modifier.fillMaxWidth().background(MColors.Background).statusBarsPadding())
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
            if (eligible) {
                if (vm.needPhone) {
                    PayerFields(vm)
                    Spacer(Modifier.height(12.dp))
                }
                if (!vm.isCashfree) {
                    PayWithRow(vm.upiApp, enabled = !vm.paying, onChange = { pickingUpiApp = true })
                    Spacer(Modifier.height(8.dp))
                }
                PrimaryButton(
                    text = if (credits != null) "Pay ${offer.price(credits)}" else "Enter amount",
                    onClick = {
                        focusManager.clearFocus()
                        when {
                            credits == null -> Unit
                            vm.payerDetailsReady() -> payByUpi()
                            vm.needPhone && vm.payerPhone.isEmpty() -> suggestNumber()
                        }
                    },
                    enabled = credits != null,
                    loading = vm.paying,
                )
                Text(
                    if (vm.hasPlan) "One-time payment. Your plan doesn't change." else "One-time payment. It doesn't start a plan.",
                    fontSize = 12.sp,
                    lineHeight = 18.sp,
                    color = MColors.Muted,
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
    val status = vm.payingStatus
    if (vm.paying && vm.qr == null && status != null) {
        PayingOverlay(status.first, status.second)
    }
    }
}

/** Editable top-up amount card with live coin conversion and min/max validation. */
@Composable
private fun AmountInputCard(
    offer: TopUpOffer,
    amountText: String,
    credits: Int?,
    amountError: String?,
    customMode: Boolean,
    forTemplate: StyleTemplate?,
    focusRequester: FocusRequester,
    onAmountChange: (String) -> Unit,
    onClear: () -> Unit,
    onDone: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val borderColor = when {
        amountError != null -> MColors.Error
        customMode -> MColors.Brand
        else -> MColors.Border
    }
    val shape = RoundedCornerShape(22.dp)
    Column(
        modifier
            .fillMaxWidth()
            .clip(shape)
            .background(MColors.Surface)
            .border(1.5.dp, borderColor, shape)
            .padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text("Amount", fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = MColors.Muted)
            Text(
                "Min ${offer.price(offer.minCredits)} · Max ${offer.price(offer.maxCredits)}",
                fontSize = 12.sp,
                color = MColors.Muted,
            )
        }
        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Text(
                offer.currencySymbol,
                fontSize = 32.sp,
                fontWeight = FontWeight.Bold,
                color = if (amountText.isEmpty()) MColors.Muted else MColors.Ink,
            )
            BasicTextField(
                value = amountText,
                onValueChange = onAmountChange,
                singleLine = true,
                textStyle = MaterialTheme.typography.displaySmall.copy(
                    fontSize = 36.sp,
                    lineHeight = 42.sp,
                    fontWeight = FontWeight.Bold,
                    color = MColors.Ink,
                ),
                cursorBrush = SolidColor(MColors.Brand),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number, imeAction = ImeAction.Done),
                keyboardActions = KeyboardActions(onDone = { onDone() }),
                modifier = Modifier
                    .weight(1f)
                    .focusRequester(focusRequester)
                    .semantics { contentDescription = "Top-up amount" },
                decorationBox = { inner ->
                    Box(contentAlignment = Alignment.CenterStart) {
                        if (amountText.isEmpty()) {
                            Text(
                                "${offer.minRupees}",
                                fontSize = 36.sp,
                                lineHeight = 42.sp,
                                fontWeight = FontWeight.Bold,
                                color = MColors.Muted.copy(alpha = 0.5f),
                            )
                        }
                        inner()
                    }
                },
            )
            if (customMode && amountText.isNotEmpty()) {
                Box(
                    Modifier
                        .size(32.dp)
                        .clip(RoundedCornerShape(50))
                        .background(MColors.Raised)
                        .clickable(role = Role.Button, onClick = onClear)
                        .semantics { contentDescription = "Clear amount" },
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(RIcons.Close, null, tint = MColors.Muted, modifier = Modifier.size(16.dp))
                }
            }
        }
        Box(Modifier.semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite }) {
            when {
                credits != null -> {
                    val perImage = forTemplate?.credits ?: Templates.all.maxOfOrNull { it.credits } ?: 0
                    val images = if (perImage > 0) credits / perImage else 0
                    val imageNote = when (images) {
                        0 -> ""
                        1 -> " · 1 image"
                        else -> " · $images images"
                    }
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Icon(RIcons.Coin, null, tint = MColors.Brand, modifier = Modifier.size(16.dp))
                        Text(
                            "You'll get ${creditsLabel(credits)}$imageNote",
                            fontSize = 14.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = MColors.Brand,
                        )
                    }
                }
                amountError != null -> Text(amountError, fontSize = 13.sp, color = MColors.Error)
                else -> Text(
                    "Enter between ${offer.price(offer.minCredits)} and ${offer.price(offer.maxCredits)}",
                    fontSize = 13.sp,
                    color = MColors.Muted,
                )
            }
        }
    }
}

/** Quick preset pills (starting at ₹100) plus a Custom pill that focuses the input field. */
@Composable
private fun PresetAmountRow(
    offer: TopUpOffer,
    presets: List<Int>,
    selectedAmount: Int?,
    customSelected: Boolean,
    onPickPreset: (Int) -> Unit,
    onPickCustom: () -> Unit,
    modifier: Modifier = Modifier,
) {
    LazyRow(
        modifier.fillMaxWidth().selectableGroup(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        items(presets, key = { it }) { amount ->
            val on = !customSelected && selectedAmount == amount
            val label = offer.creditsForAmount(amount)?.let(offer::price) ?: "${offer.currencySymbol}$amount"
            AmountChip(label = label, selected = on, onClick = { onPickPreset(amount) })
        }
        item(key = "custom") {
            AmountChip(label = "Custom", selected = customSelected, onClick = onPickCustom)
        }
    }
}

@Composable
private fun AmountChip(label: String, selected: Boolean, onClick: () -> Unit) {
    Box(
        Modifier
            .height(42.dp)
            .clip(RoundedCornerShape(50))
            .background(if (selected) MColors.Ink else MColors.Surface)
            .border(1.dp, if (selected) MColors.Ink else MColors.Border, RoundedCornerShape(50))
            .selectable(selected = selected, role = Role.RadioButton, onClick = onClick)
            .padding(horizontal = 16.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            label,
            fontSize = 14.sp,
            fontWeight = FontWeight.SemiBold,
            color = if (selected) MColors.OnBrand else MColors.Ink,
        )
    }
}
