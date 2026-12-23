package com.appjs.restyle.ui.screens

import android.content.Context
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.graphics.drawable.toBitmap
import com.appjs.restyle.AppViewModel
import com.appjs.restyle.data.UpiApp
import com.appjs.restyle.data.UpiApps
import com.appjs.restyle.ui.components.Pill
import com.appjs.restyle.ui.components.PrimaryButton
import com.appjs.restyle.ui.theme.RColors
import com.google.android.gms.auth.api.identity.GetPhoneNumberHintIntentRequest
import com.google.android.gms.auth.api.identity.Identity

/**
 * The UPI apps on this phone, after tapping Start trial / Subscribe in an upiDirect build. A ready app
 * goes to [onPay], after asking for the email / mobile Razorpay needs if the account lacks them; one without a linked bank account is opened so the payer can set it up. [amount] is
 * what is charged now, [terms] what follows.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun UpiPicker(vm: AppViewModel, amount: String, terms: String, onPay: (UpiApp) -> Unit, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val apps = vm.upiApps
    // The app picked, while details are still being typed
    var picked by remember { mutableStateOf<UpiApp?>(null) }
    // Android's own list of this phone's numbers, so the mobile needn't be typed
    val numberHint = rememberLauncherForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) { result ->
        val number = runCatching { Identity.getSignInClient(context).getPhoneNumberFromIntent(result.data) }.getOrNull()
        val app = picked
        if (number != null && app != null) {
            vm.onPayerPhoneChange(number.filter { it.isDigit() }.takeLast(10))
            if (!vm.payerDetailsMissing) onPay(app)
        }
    }
    fun askNumber() {
        // With no number to offer (no SIM, no Play services) the field stays there to type in.
        Identity.getSignInClient(context)
            .getPhoneNumberHintIntent(GetPhoneNumberHintIntentRequest.builder().build())
            .addOnSuccessListener { intent ->
                runCatching { numberHint.launch(IntentSenderRequest.Builder(intent.intentSender).build()) }
            }
            .addOnFailureListener { android.util.Log.i("Restyle", "no phone number to suggest", it) }
    }
    val recommended = apps.firstOrNull { it.ready }
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = Color.White,
    ) {
        Column(
            Modifier
                .fillMaxWidth()
                .imePadding()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp)
                .padding(bottom = 16.dp)
                .navigationBarsPadding(),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text("Pay $amount with UPI", style = MaterialTheme.typography.headlineSmall)
            picked?.let { app ->
                Text(
                    "Razorpay needs this to set up autopay in ${app.label}. We'll remember it on this phone.",
                    fontSize = 14.sp,
                    lineHeight = 20.sp,
                    color = RColors.Muted,
                )
                PayerFields(vm)
                vm.error?.let { Text(it, fontSize = 13.sp, lineHeight = 19.sp, color = RColors.Error) }
                PrimaryButton("Continue to ${app.label}", { if (vm.payerDetailsReady()) onPay(app) })
                return@Column
            }
            Text(terms, fontSize = 14.sp, lineHeight = 20.sp, color = RColors.Muted)
            if (recommended == null) {
                Text(
                    if (apps.isEmpty()) {
                        "There's no UPI app on this phone. Install one, link your bank account, then come back."
                    } else {
                        "UPI isn't set up on this phone yet. Open an app, link your bank account, then come back."
                    },
                    fontSize = 14.sp,
                    lineHeight = 20.sp,
                    color = RColors.Error,
                )
            }
            apps.forEach { app ->
                AppRow(app, app == recommended) {
                    when {
                        !app.ready -> UpiApps.open(context, app)
                        vm.payerDetailsMissing -> {
                            picked = app
                            if (vm.needPhone) askNumber()
                        }
                        else -> onPay(app)
                    }
                }
            }
            if (apps.isEmpty()) PrimaryButton("Find a UPI app", { UpiApps.findOne(context) })
        }
    }
}

@Composable
private fun AppRow(app: UpiApp, recommended: Boolean, onClick: () -> Unit) {
    val context = LocalContext.current
    val icon = remember(app.packageName) { appIcon(context, app.packageName) }
    val shape = RoundedCornerShape(16.dp)
    Row(
        Modifier
            .fillMaxWidth()
            .clip(shape)
            .border(if (recommended) 2.dp else 1.dp, if (recommended) RColors.Brand else RColors.Border, shape)
            .clickable(role = Role.Button, onClick = onClick)
            .padding(16.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        icon?.let { Image(it, null, Modifier.size(36.dp).clip(RoundedCornerShape(9.dp))) }
        Column(Modifier.weight(1f)) {
            Text(app.label, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
            if (!app.ready) Text("Link a bank account first", fontSize = 13.sp, color = RColors.Muted)
        }
        if (recommended) {
            Pill("Recommended", RColors.Brand, Color.White, height = 24.dp, fontSize = 11)
        } else if (!app.ready) {
            Text("Open", fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = RColors.BrandDark)
        }
    }
}

private fun appIcon(context: Context, packageName: String): ImageBitmap? =
    runCatching { context.packageManager.getApplicationIcon(packageName).toBitmap(144, 144).asImageBitmap() }.getOrNull()
