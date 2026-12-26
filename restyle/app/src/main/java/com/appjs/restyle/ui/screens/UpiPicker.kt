package com.appjs.restyle.ui.screens

import android.content.Context
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.graphics.drawable.toBitmap
import com.appjs.restyle.data.UpiApp
import com.appjs.restyle.data.UpiApps
import com.appjs.restyle.ui.components.Pill
import com.appjs.restyle.ui.components.PrimaryButton
import com.appjs.restyle.ui.components.SecondaryButton
import com.appjs.restyle.ui.theme.RColors
import com.appjs.restyle.ui.theme.RIcons
import com.google.android.gms.auth.api.identity.GetPhoneNumberHintIntentRequest
import com.google.android.gms.auth.api.identity.Identity

/**
 * The UPI apps on this phone, after tapping Start trial / Subscribe in an upiDirect build. The one
 * picked goes to [onPay]; [onQr] shows a code for a UPI app on another phone instead. [amount] is what is
 * charged now, [terms] what follows. [onOther], if any, is offered when the phone has no UPI app.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun UpiPicker(
    apps: List<UpiApp>,
    amount: String,
    terms: String,
    onPay: (UpiApp) -> Unit,
    onQr: () -> Unit,
    onDismiss: () -> Unit,
    onOther: (() -> Unit)? = null,
) {
    val context = LocalContext.current
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = RColors.Surface,
    ) {
        Column(
            Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp)
                .padding(bottom = 16.dp)
                .navigationBarsPadding(),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text("Pay $amount with UPI", style = MaterialTheme.typography.headlineSmall)
            Text(terms, fontSize = 14.sp, lineHeight = 20.sp, color = RColors.Muted)
            if (apps.isEmpty()) {
                Text(
                    "There's no UPI app on this phone. Install one and link your bank account, or pay from another phone with a QR code.",
                    fontSize = 14.sp,
                    lineHeight = 20.sp,
                    color = RColors.Error,
                )
            }
            apps.forEach { app ->
                AppRow(app, recommended = app == apps.first()) { onPay(app) }
            }
            if (apps.isEmpty()) PrimaryButton("Find a UPI app", { UpiApps.findOne(context) })
            if (apps.isEmpty()) SecondaryButton("Show QR code", onQr, Modifier.fillMaxWidth()) else QrLink(onQr)
            if (apps.isEmpty() && onOther != null) SecondaryButton("Other ways to pay", onOther, Modifier.fillMaxWidth())
        }
    }
}

/** The backup for when paying in an app on this phone doesn't work: kept small so the apps stay the way to pay. */
@Composable
private fun ColumnScope.QrLink(onClick: () -> Unit) {
    Box(
        Modifier
            .align(Alignment.CenterHorizontally)
            .clip(RoundedCornerShape(12.dp))
            .clickable(role = Role.Button, onClick = onClick)
            .heightIn(min = 48.dp)
            .padding(horizontal = 16.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text("Show QR code", fontSize = 11.sp, color = RColors.Muted, textDecoration = TextDecoration.Underline)
    }
}

/** Tapping it pays right away, so no row looks chosen: a yellow outline means "selected" elsewhere, as on the plans. */
@Composable
private fun AppRow(app: UpiApp, recommended: Boolean, onClick: () -> Unit) {
    val context = LocalContext.current
    val icon = remember(app.packageName) { appIcon(context, app.packageName) }
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(RColors.Raised)
            .clickable(role = Role.Button, onClick = onClick)
            .padding(16.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        icon?.let { Image(it, null, Modifier.size(36.dp).clip(RoundedCornerShape(9.dp))) }
        Text(app.label, fontSize = 16.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
        if (recommended) Pill("Recommended", RColors.BrandTint, RColors.Brand, height = 24.dp, fontSize = 11)
        Icon(RIcons.ChevronRight, null, tint = RColors.Muted, modifier = Modifier.size(20.dp))
    }
}

internal fun appIcon(context: Context, packageName: String): ImageBitmap? =
    runCatching { context.packageManager.getApplicationIcon(packageName).toBitmap(144, 144).asImageBitmap() }.getOrNull()

/**
 * Android's own list of this phone's numbers, so the mobile needn't be typed: call the result to show it,
 * [onNumber] gets the 10 digits. Nothing happens when there is no number to offer (no SIM, no Play services).
 */
@Composable
fun rememberNumberHint(onNumber: (String) -> Unit): () -> Unit {
    val context = LocalContext.current
    val hint = rememberLauncherForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) { result ->
        runCatching { Identity.getSignInClient(context).getPhoneNumberFromIntent(result.data) }.getOrNull()
            ?.let { number -> onNumber(number.filter { it.isDigit() }.takeLast(10)) }
    }
    return {
        Identity.getSignInClient(context)
            .getPhoneNumberHintIntent(GetPhoneNumberHintIntentRequest.builder().build())
            .addOnSuccessListener { intent ->
                runCatching { hint.launch(IntentSenderRequest.Builder(intent.intentSender).build()) }
            }
            .addOnFailureListener { android.util.Log.i("Restyle", "no phone number to suggest", it) }
    }
}
