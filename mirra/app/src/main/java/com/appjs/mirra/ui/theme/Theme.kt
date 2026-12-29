package com.appjs.mirra.ui.theme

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
import androidx.compose.ui.unit.sp
import com.appjs.mirra.R

/**
 * Mirra AI editorial fashion palette: warm alabaster ivory canvas, crisp white lookbook cards,
 * deep espresso-charcoal ink, and warm rose-terracotta accent.
 */
object MColors {
    /** Primary fashion accent: rose-terracotta. Text and icons on it are [OnBrand]. */
    val Brand = Color(0xFFB85D43)
    val OnBrand = Color(0xFFFFFFFF)
    /** Soft blush tint for highlighted cards, notices, and badges. */
    val BrandTint = Color(0xFFF6EAE5)
    /** Editorial dark espresso card (used for the Try Any Outfit hero banner). */
    val HeroBg = Color(0xFF171614)
    val HeroInk = Color(0xFFFAF8F5)
    val HeroMuted = Color(0xFFB8B0A6)

    val Red = Color(0xFFC94A38)
    val Blue = Color(0xFF2F5597)

    val Background = Color(0xFFFAF8F5)
    val Surface = Color(0xFFFFFFFF)
    /** Pill buttons, inputs, sheets, over [Background] or [Surface]. */
    val Raised = Color(0xFFF2EDE6)
    /** Selected state of segmented controls and filter chips. */
    val Selected = Color(0xFFE7DFD4)

    val Ink = Color(0xFF171614)
    val Ink2 = Color(0xFF3E3A35)
    val Muted = Color(0xFF70695F)
    val Border = Color(0xFFE5DDD2)
    val BorderStrong = Color(0xFFC5BAA9)
    val Error = Color(0xFFC94A38)
    /** Scrim behind white text or icons placed on top of photos. */
    val Scrim = Color(0xB8171614)
    val White = Color.White
}

val Inter = FontFamily(
    Font(R.font.inter_regular, FontWeight.Normal),
    Font(R.font.inter_medium, FontWeight.Medium),
    Font(R.font.inter_semibold, FontWeight.SemiBold),
    Font(R.font.inter_bold, FontWeight.Bold),
)

/** Editorial serif display typography for fashion headlines, brand wordmark, and lookbook titles. */
val Display = FontFamily.Serif

private val base = TextStyle(fontFamily = Inter)
private val display = TextStyle(fontFamily = Display, fontWeight = FontWeight.SemiBold)

private val MirraTypography = Typography(
    displaySmall = display.copy(fontSize = 36.sp, lineHeight = 40.sp, letterSpacing = (-0.5).sp),
    headlineSmall = display.copy(fontSize = 30.sp, lineHeight = 35.sp, letterSpacing = (-0.4).sp),
    titleLarge = display.copy(fontSize = 25.sp, lineHeight = 30.sp, letterSpacing = (-0.3).sp),
    titleMedium = base.copy(fontSize = 17.sp, lineHeight = 22.sp, fontWeight = FontWeight.SemiBold),
    titleSmall = base.copy(fontSize = 15.sp, lineHeight = 20.sp, fontWeight = FontWeight.SemiBold),
    bodyLarge = base.copy(fontSize = 15.sp, lineHeight = 22.sp),
    bodyMedium = base.copy(fontSize = 14.sp, lineHeight = 20.sp),
    bodySmall = base.copy(fontSize = 13.sp, lineHeight = 18.sp),
    labelLarge = base.copy(fontSize = 15.sp, lineHeight = 20.sp, fontWeight = FontWeight.SemiBold),
    labelMedium = base.copy(fontSize = 13.sp, lineHeight = 16.sp, fontWeight = FontWeight.SemiBold),
    labelSmall = base.copy(fontSize = 12.sp, lineHeight = 16.sp, fontWeight = FontWeight.Medium),
)

@Composable
fun MirraTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = lightColorScheme(
            primary = MColors.Brand,
            onPrimary = MColors.OnBrand,
            primaryContainer = MColors.BrandTint,
            onPrimaryContainer = MColors.Ink,
            background = MColors.Background,
            onBackground = MColors.Ink,
            surface = MColors.Surface,
            onSurface = MColors.Ink,
            onSurfaceVariant = MColors.Muted,
            outline = MColors.BorderStrong,
            error = MColors.Error,
        ),
        typography = MirraTypography,
    ) {
        CompositionLocalProvider(LocalContentColor provides MColors.Ink, content = content)
    }
}
