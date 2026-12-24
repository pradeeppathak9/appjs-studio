package com.appjs.wander.ui.theme

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.appjs.wander.R

/** Colour tokens: the green of Indian highway signs on a cool, light ground, with milestone orange as the spark. */
object WColors {
    /** The accent: main buttons, the selected tab, links. Text and icons on it are [OnBrand]. */
    val Brand = Color(0xFF0B7A4B)
    val OnBrand = Color.White
    /** A selected card or a notice: the background with a little of the accent in it. */
    val BrandTint = Color(0xFFDDF0E6)
    /** The stone's cap: the credit bolt, "New", and the My trip templates. */
    val Orange = Color(0xFFFF5B2E)
    /** The World templates. */
    val Blue = Color(0xFF1F5FBF)

    val Background = Color(0xFFEDF5F6)
    val Surface = Color.White
    /** Round buttons, dialogs and sheets, over [Background] or [Surface]. */
    val Raised = Color.White
    /** The chosen part of a segmented control; text on it is [OnSelected]. */
    val Selected = Color(0xFF10231F)
    val OnSelected = Color.White

    val Ink = Color(0xFF10231F)
    val Ink2 = Color(0xFF2B423C)
    val Muted = Color(0xFF4A5F5A)
    val Border = Color(0xFFD3E1E1)
    val BorderStrong = Color(0xFF7C918C)
    val Error = Color(0xFFB3261E)
    /** Behind white text placed on a photo. */
    val Scrim = Color(0xB810231F)
}

val Barlow = FontFamily(
    Font(R.font.barlow_regular, FontWeight.Normal),
    Font(R.font.barlow_medium, FontWeight.Medium),
    Font(R.font.barlow_semibold, FontWeight.SemiBold),
    Font(R.font.barlow_bold, FontWeight.Bold),
)

/** Place names, titles, prices and the credit balance: condensed, like lettering on a road sign. */
val Display = FontFamily(Font(R.font.barlow_condensed_bold, FontWeight.Bold))

/** Buttons, chips and cards have the milestone's square foot. */
val FootShape = RoundedCornerShape(8.dp)

/** The milestone: a round top on a square foot. */
val StoneShape = RoundedCornerShape(topStartPercent = 50, topEndPercent = 50, bottomEndPercent = 5, bottomStartPercent = 5)

// No colour here: text inherits LocalContentColor (white on green buttons, ink elsewhere).
private val base = TextStyle(fontFamily = Barlow)
private val display = TextStyle(fontFamily = Display, fontWeight = FontWeight.Bold)

private val WanderTypography = Typography(
    displaySmall = display.copy(fontSize = 42.sp, lineHeight = 43.sp),
    headlineSmall = display.copy(fontSize = 38.sp, lineHeight = 40.sp),
    titleLarge = display.copy(fontSize = 32.sp, lineHeight = 33.sp),
    titleMedium = base.copy(fontSize = 17.sp, lineHeight = 22.sp, fontWeight = FontWeight.SemiBold),
    titleSmall = base.copy(fontSize = 15.sp, lineHeight = 20.sp, fontWeight = FontWeight.SemiBold),
    bodyLarge = base.copy(fontSize = 15.sp, lineHeight = 22.sp),
    bodyMedium = base.copy(fontSize = 14.sp, lineHeight = 20.sp),
    bodySmall = base.copy(fontSize = 13.sp, lineHeight = 18.sp),
    labelLarge = base.copy(fontSize = 16.sp, lineHeight = 20.sp, fontWeight = FontWeight.SemiBold),
    labelMedium = base.copy(fontSize = 13.sp, lineHeight = 16.sp, fontWeight = FontWeight.SemiBold),
    labelSmall = base.copy(fontSize = 12.sp, lineHeight = 16.sp, fontWeight = FontWeight.Medium),
)

@Composable
fun WanderTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = lightColorScheme(
            primary = WColors.Brand,
            onPrimary = WColors.OnBrand,
            primaryContainer = WColors.Raised,
            onPrimaryContainer = WColors.Ink,
            background = WColors.Background,
            onBackground = WColors.Ink,
            surface = WColors.Surface,
            onSurface = WColors.Ink,
            onSurfaceVariant = WColors.Muted,
            outline = WColors.BorderStrong,
            error = WColors.Error,
        ),
        typography = WanderTypography,
    ) {
        CompositionLocalProvider(LocalContentColor provides WColors.Ink, content = content)
    }
}
