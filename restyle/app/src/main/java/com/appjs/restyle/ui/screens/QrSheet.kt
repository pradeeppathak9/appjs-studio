package com.appjs.restyle.ui.screens

import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.appjs.restyle.AppViewModel
import com.appjs.restyle.ui.components.PrimaryButton
import com.appjs.restyle.ui.theme.RColors
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.qrcode.QRCodeWriter
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel

/** The payment in [AppViewModel.qr] as a code to scan from another phone. It goes away by itself once it's paid. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun QrSheet(vm: AppViewModel) {
    val qr = vm.qr ?: return
    val context = LocalContext.current
    val view = LocalView.current
    DisposableEffect(view) {
        view.keepScreenOn = true
        onDispose { view.keepScreenOn = false }
    }
    ModalBottomSheet(
        onDismissRequest = vm::closeQr,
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
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text("Scan to pay ${qr.amount}", style = MaterialTheme.typography.headlineSmall, textAlign = TextAlign.Center)
            Text(
                if (qr.autopay) "${qr.terms} Renewals are charged to the UPI account that scans this." else qr.terms,
                fontSize = 14.sp,
                lineHeight = 20.sp,
                color = RColors.Muted,
                textAlign = TextAlign.Center,
            )
            Box(
                Modifier.widthIn(max = 300.dp).fillMaxWidth().aspectRatio(1f).background(Color.White, RoundedCornerShape(20.dp)),
                contentAlignment = Alignment.Center,
            ) {
                when {
                    qr.expired -> Text("This code has expired.", fontSize = 15.sp, color = RColors.Background)
                    qr.link == null -> CircularProgressIndicator(color = RColors.Background, strokeWidth = 2.dp)
                    // The white around the code is part of it: scanners need it
                    else -> Image(
                        remember(qr.link) { qrCode(qr.link) },
                        "QR code to pay ${qr.amount}",
                        Modifier.fillMaxSize().padding(20.dp),
                        filterQuality = FilterQuality.None,
                    )
                }
            }
            when {
                qr.expired -> PrimaryButton("Get a new code", { context.findActivity()?.let(vm::newQr) })
                qr.link != null -> {
                    Text(
                        "Open PhonePe, Google Pay or any UPI app on another phone and scan this code. Keep this screen open.",
                        fontSize = 14.sp,
                        lineHeight = 20.sp,
                        color = RColors.Ink2,
                        textAlign = TextAlign.Center,
                    )
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        CircularProgressIndicator(color = RColors.Muted, strokeWidth = 2.dp, modifier = Modifier.size(16.dp))
                        Text("Waiting for the payment", fontSize = 14.sp, color = RColors.Muted)
                    }
                }
            }
        }
    }
}

/** [text] as a QR code, one pixel per module. Payment links are long, so the lowest error correction keeps it coarse. */
private fun qrCode(text: String): ImageBitmap {
    val hints = mapOf(EncodeHintType.ERROR_CORRECTION to ErrorCorrectionLevel.L, EncodeHintType.MARGIN to 0)
    val code = QRCodeWriter().encode(text, BarcodeFormat.QR_CODE, 0, 0, hints)
    val pixels = IntArray(code.width * code.height) { i ->
        if (code.get(i % code.width, i / code.width)) android.graphics.Color.BLACK else android.graphics.Color.WHITE
    }
    return Bitmap.createBitmap(pixels, code.width, code.height, Bitmap.Config.ARGB_8888).asImageBitmap()
}
