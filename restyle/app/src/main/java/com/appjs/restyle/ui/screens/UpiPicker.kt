package com.appjs.restyle.ui.screens

import android.content.Context
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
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
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.graphics.drawable.toBitmap
import com.appjs.restyle.data.UpiApp
import com.appjs.restyle.data.UpiApps
import com.appjs.restyle.ui.components.PrimaryButton
import com.appjs.restyle.ui.components.SecondaryButton
import com.appjs.restyle.ui.theme.RColors
import com.appjs.restyle.ui.theme.RIcons
import com.google.android.gms.auth.api.identity.GetPhoneNumberHintIntentRequest
import com.google.android.gms.auth.api.identity.Identity

/** Full-screen progress bar overlay while launching a UPI app or confirming a payment. */
@Composable
internal fun PayingOverlay(title: String, subtitle: String) {
    val source = remember { MutableInteractionSource() }
    Box(
        Modifier
            .fillMaxSize()
            .background(RColors.Background.copy(alpha = 0.88f))
            .clickable(interactionSource = source, indication = null, onClick = {})
            .padding(horizontal = 28.dp),
        contentAlignment = Alignment.Center,
    ) {
        Surface(
            shape = RoundedCornerShape(24.dp),
            color = RColors.Surface,
            modifier = Modifier.widthIn(max = 320.dp).fillMaxWidth(),
        ) {
            Column(
                Modifier.padding(24.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                Text(title, fontSize = 17.sp, fontWeight = FontWeight.Bold, color = RColors.Ink, textAlign = TextAlign.Center)
                LinearProgressIndicator(
                    color = RColors.Brand,
                    trackColor = RColors.Raised,
                    modifier = Modifier.fillMaxWidth().height(6.dp).clip(RoundedCornerShape(50)),
                )
                Text(subtitle, fontSize = 13.sp, lineHeight = 18.sp, color = RColors.Muted, textAlign = TextAlign.Center)
            }
        }
    }
}

/** Above the pay button: the UPI app it opens, and "Change" for another one or a QR code. Nothing when the phone has no UPI app. */
@Composable
fun PayWithRow(app: UpiApp?, enabled: Boolean, onChange: () -> Unit) {
    if (app == null) return
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .clickable(enabled = enabled, onClickLabel = "Change UPI app", role = Role.Button, onClick = onChange)
            .heightIn(min = 52.dp)
            .padding(horizontal = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        AppIcon(app, 32.dp)
        Text(app.label, fontSize = 16.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            Text("Change", fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = RColors.Brand)
            Icon(RIcons.ChevronDown, null, tint = RColors.Brand, modifier = Modifier.size(16.dp))
        }
    }
}

/**
 * The UPI apps on this phone, to choose which one the pay button opens ([chosen] now): picking one only
 * changes the choice. [onQr] pays by a code for a UPI app on another phone instead. With no UPI app this is what the
 * pay button opens, and [onOther], if any, is offered too.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun UpiPicker(
    apps: List<UpiApp>,
    chosen: UpiApp?,
    onChoose: (UpiApp) -> Unit,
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
            Text("Pay with", style = MaterialTheme.typography.titleLarge)
            if (apps.isEmpty()) {
                Text(
                    "There's no UPI app on this phone. Install one and link your bank account, or pay from another phone with a QR code.",
                    fontSize = 14.sp,
                    lineHeight = 20.sp,
                    color = RColors.Error,
                )
                PrimaryButton("Find a UPI app", { UpiApps.findOne(context) })
                SecondaryButton("Show QR code", onQr, Modifier.fillMaxWidth())
                if (onOther != null) SecondaryButton("Other ways to pay", onOther, Modifier.fillMaxWidth())
            } else {
                Column(Modifier.selectableGroup(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    apps.forEach { app -> AppRow(app, selected = app == chosen) { onChoose(app) } }
                }
                QrLink(onQr)
            }
        }
    }
}

/** The backup for when paying in an app on this phone doesn't work, so it's kept small. */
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

@Composable
private fun AppRow(app: UpiApp, selected: Boolean, onClick: () -> Unit) {
    val shape = RoundedCornerShape(16.dp)
    Row(
        Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(if (selected) RColors.BrandTint else RColors.Surface)
            .border(if (selected) 2.dp else 1.dp, if (selected) RColors.Brand else RColors.Border, shape)
            .selectable(selected = selected, role = Role.RadioButton, onClick = onClick)
            .padding(16.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        AppIcon(app, 36.dp)
        Text(app.label, fontSize = 16.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
        if (selected) Icon(RIcons.Check, null, tint = RColors.Brand, modifier = Modifier.size(20.dp))
    }
}

@Composable
private fun AppIcon(app: UpiApp, size: Dp) {
    val context = LocalContext.current
    val icon = remember(app.packageName) { appIcon(context, app.packageName) }
    icon?.let { Image(it, null, Modifier.size(size).clip(RoundedCornerShape(size / 4))) }
}

internal fun appIcon(context: Context, packageName: String): ImageBitmap? =
    runCatching { context.packageManager.getApplicationIcon(packageName).toBitmap(144, 144).asImageBitmap() }.getOrNull()

/**
 * Android's own list of this phone's numbers, so the mobile needn't be typed: call the result to show it,
 * [onNumber] gets the 10 digits. [onNone] runs when there is no number to offer (no SIM, no Play services) or
 * the payer closed the list.
 */
@Composable
fun rememberNumberHint(onNone: () -> Unit = {}, onNumber: (String) -> Unit): () -> Unit {
    val context = LocalContext.current
    val hint = rememberLauncherForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) { result ->
        val number = runCatching { Identity.getSignInClient(context).getPhoneNumberFromIntent(result.data) }.getOrNull()
        if (number != null) onNumber(number.filter { it.isDigit() }.takeLast(10)) else onNone()
    }
    return {
        Identity.getSignInClient(context)
            .getPhoneNumberHintIntent(GetPhoneNumberHintIntentRequest.builder().build())
            .addOnSuccessListener { intent ->
                runCatching { hint.launch(IntentSenderRequest.Builder(intent.intentSender).build()) }.onFailure { onNone() }
            }
            .addOnFailureListener {
                android.util.Log.i("Restyle", "no phone number to suggest", it)
                onNone()
            }
    }
}
