package com.appjs.mirra.ui.screens

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.appjs.mirra.ui.components.AppMark
import com.appjs.mirra.ui.theme.Display
import com.appjs.mirra.ui.theme.MColors
import kotlinx.coroutines.delay

@Composable
fun SplashScreen(ready: Boolean, onDone: () -> Unit) {
    var minElapsed by remember { mutableStateOf(false) }
    var fading by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        delay(650)
        minElapsed = true
    }
    LaunchedEffect(ready, minElapsed) {
        if (ready && minElapsed && !fading) {
            fading = true
            delay(260)
            onDone()
        }
    }
    val alpha by animateFloatAsState(if (fading) 0f else 1f, tween(240), label = "splash")
    Box(
        Modifier.fillMaxSize().alpha(alpha).background(MColors.Background),
        contentAlignment = Alignment.Center,
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(16.dp)) {
            AppMark(92.dp)
            Text("Mirra AI", fontFamily = Display, fontSize = 30.sp, fontWeight = FontWeight.SemiBold, color = MColors.Ink)
            Text("Try it on before you buy.", fontSize = 13.sp, color = MColors.Muted, letterSpacing = 0.4.sp)
        }
    }
}
