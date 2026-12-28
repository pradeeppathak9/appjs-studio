package com.appjs.restyle.ui.screens

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.appjs.restyle.R
import com.appjs.restyle.ui.theme.RColors
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull

private const val MIN_MS = 750L // snappier launch once cached templates are ready
private const val MAX_WAIT_MS = 1_300L

/**
 * The opening screen, over the app while it loads. Android 12+ first shows the icon by itself
 * (values-v31/themes.xml); this has it in the same place and size, and adds the name and a line under it. It leaves when the first
 * screen is [ready], or after [MIN_MS] + [MAX_WAIT_MS] on a slow connection.
 */
@Composable
fun SplashScreen(ready: Boolean, onDone: () -> Unit) {
    val isReady by rememberUpdatedState(ready)
    val name = remember { Animatable(0f) }
    val screen = remember { Animatable(1f) }
    LaunchedEffect(Unit) {
        name.animateTo(1f, tween(450, delayMillis = 100))
        delay(MIN_MS - 550)
        withTimeoutOrNull(MAX_WAIT_MS) { snapshotFlow { isReady }.first { it } }
        screen.animateTo(0f, tween(250))
        onDone()
    }
    Box(
        Modifier
            .fillMaxSize()
            .graphicsLayer { alpha = screen.value }
            .background(RColors.Background)
            // keeps taps from reaching the screen underneath
            .pointerInput(Unit) { awaitPointerEventScope { while (true) awaitPointerEvent().changes.forEach { it.consume() } } },
        contentAlignment = Alignment.Center,
    ) {
        Box(Modifier.size(160.dp).clip(CircleShape).background(RColors.Brand), contentAlignment = Alignment.Center) {
            Image(painterResource(R.drawable.ic_launcher_foreground), null, Modifier.requiredSize(240.dp))
        }
        Column(
            Modifier.offset(y = 138.dp).graphicsLayer {
                alpha = name.value
                translationY = (1f - name.value) * 16.dp.toPx()
            },
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Text("Rangpix", style = MaterialTheme.typography.headlineSmall, color = RColors.Ink)
            Text("New styles everyday!", fontSize = 16.sp, color = RColors.Brand)
        }
    }
}
