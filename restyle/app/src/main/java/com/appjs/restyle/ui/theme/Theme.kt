package com.appjs.restyle.ui.theme

import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import com.appjs.restyle.R

/** Colour tokens: near-black screens, so the photos stand out, with the app icon's yellow as the accent. */
object RColors {
    /** The accent: main buttons, the selected tab, links. Text and icons on it are [OnBrand]. */
    val Brand = Color(0xFFFFD02E)
    val OnBrand = Color(0xFF10131F)
    /** A selected card or a notice: the background with a little of the accent in it. */
    val BrandTint = Color(0xFF2A271A)
    /** The icon's red and blue. */
    val Red = Color(0xFFF0401F)
    val Blue = Color(0xFF1F3BFF)

    val Background = Color(0xFF111114)
    val Surface = Color(0xFF1D1D22)
    /** Round buttons, dialogs and sheets, over [Background] or [Surface]. */
    val Raised = Color(0xFF2A2A31)
    /** The chosen part of a segmented control. */
    val Selected = Color(0xFF3A3A43)

    val Ink = Color(0xFFF5F4F1)
    val Ink2 = Color(0xFFDAD9DF)
    val Muted = Color(0xFFA9A8B1)
    val Border = Color(0xFF34343C)
    val BorderStrong = Color(0xFF6B6A75)
    val Error = Color(0xFFFF8A7A)
    /** Behind white text or icons placed on a photo. */
    val Scrim = Color(0xB8111114)
    val White = Color.White
}

val Inter = FontFamily(
    Font(R.font.inter_regular, FontWeight.Normal),
    Font(R.font.inter_medium, FontWeight.Medium),
    Font(R.font.inter_semibold, FontWeight.SemiBold),
    Font(R.font.inter_bold, FontWeight.Bold),
)

/** Titles, prices and the credit balance. */
val Display = FontFamily(Font(R.font.bricolage_bold, FontWeight.Bold))

// No colour here: text inherits LocalContentColor (dark on yellow buttons, ink elsewhere).
private val base = TextStyle(fontFamily = Inter)
private val display = TextStyle(fontFamily = Display, fontWeight = FontWeight.Bold)

private val RestyleTypography = Typography(
    displaySmall = display.copy(fontSize = 36.sp, lineHeight = 39.sp, letterSpacing = (-0.7).sp),
    headlineSmall = display.copy(fontSize = 30.sp, lineHeight = 34.sp, letterSpacing = (-0.6).sp),
    titleLarge = display.copy(fontSize = 26.sp, lineHeight = 30.sp, letterSpacing = (-0.5).sp),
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
fun RestyleTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = darkColorScheme(
            primary = RColors.Brand,
            onPrimary = RColors.OnBrand,
            primaryContainer = RColors.Raised,
            onPrimaryContainer = RColors.Ink,
            background = RColors.Background,
            onBackground = RColors.Ink,
            surface = RColors.Surface,
            onSurface = RColors.Ink,
            onSurfaceVariant = RColors.Muted,
            outline = RColors.BorderStrong,
            error = RColors.Error,
        ),
        typography = RestyleTypography,
    ) {
        CompositionLocalProvider(LocalContentColor provides RColors.Ink, content = content)
    }
}
