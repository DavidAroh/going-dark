package com.goingdark.app.ui.theme

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.goingdark.app.R

/** Instrument Serif carries display and titles. */
val SerifFamily = FontFamily(
    Font(R.font.instrument_serif_regular, FontWeight.Normal),
)

/** Manrope carries body, labels and buttons. */
val SansFamily = FontFamily(
    Font(R.font.manrope_regular, FontWeight.Normal),
    Font(R.font.manrope_medium, FontWeight.Medium),
    Font(R.font.manrope_bold, FontWeight.Bold),
)

/**
 * One palette per confirmed device state. The app itself inverts:
 * online is white paper, offline is black paper. No accent colors.
 */
@Immutable
data class MonoPalette(
    val background: Color,
    val surface: Color,
    val border: Color,
    val text: Color,
    val muted: Color,
    val inverse: Color,
)

val OnlinePalette = MonoPalette(
    background = Color(0xFFFFFFFF),
    surface = Color(0xFFF4F4F4),
    border = Color(0xFFD9D9D9),
    text = Color(0xFF000000),
    muted = Color(0xFF5C5C5C),
    inverse = Color(0xFFFFFFFF),
)

val OfflinePalette = MonoPalette(
    background = Color(0xFF000000),
    surface = Color(0xFF0F0F0F),
    border = Color(0xFF2A2A2A),
    text = Color(0xFFFFFFFF),
    muted = Color(0xFFA3A3A3),
    inverse = Color(0xFF000000),
)

val LocalMono = staticCompositionLocalOf { OnlinePalette }

private fun serif(size: Int, line: Int, tracking: Float = -0.2f) = TextStyle(
    fontFamily = SerifFamily,
    fontWeight = FontWeight.Normal,
    fontSize = size.sp,
    lineHeight = line.sp,
    letterSpacing = tracking.sp,
)

private fun sans(
    weight: FontWeight,
    size: Int,
    line: Int,
    tracking: Float = 0f,
) = TextStyle(
    fontFamily = SansFamily,
    fontWeight = weight,
    fontSize = size.sp,
    lineHeight = line.sp,
    letterSpacing = tracking.sp,
)

private val MonoTypography = Typography(
    displayLarge = serif(48, 52, -0.4f),
    displayMedium = serif(44, 48, -0.4f),
    displaySmall = serif(36, 40, -0.2f),
    headlineLarge = serif(36, 40, -0.2f),
    headlineMedium = serif(30, 34, -0.2f),
    headlineSmall = serif(24, 28, -0.1f),
    titleLarge = serif(28, 32, -0.1f),
    titleMedium = serif(22, 26),
    titleSmall = serif(20, 24),
    bodyLarge = sans(FontWeight.Normal, 15, 22),
    bodyMedium = sans(FontWeight.Normal, 15, 22),
    bodySmall = sans(FontWeight.Normal, 15, 22),
    labelLarge = sans(FontWeight.Bold, 16, 20),
    labelMedium = sans(FontWeight.Medium, 12, 16, 2f),
    labelSmall = sans(FontWeight.Medium, 11, 15, 1.6f),
)

private val MonoShapes = Shapes(
    extraSmall = RoundedCornerShape(8.dp),
    small = RoundedCornerShape(16.dp),
    medium = RoundedCornerShape(16.dp),
    large = RoundedCornerShape(24.dp),
    extraLarge = RoundedCornerShape(24.dp),
)

private fun monoScheme(palette: MonoPalette, dark: Boolean) = if (dark) {
    darkColorScheme(
        primary = palette.text,
        onPrimary = palette.inverse,
        primaryContainer = palette.text,
        onPrimaryContainer = palette.inverse,
        secondary = palette.text,
        onSecondary = palette.inverse,
        secondaryContainer = palette.surface,
        onSecondaryContainer = palette.text,
        tertiary = palette.text,
        onTertiary = palette.inverse,
        background = palette.background,
        onBackground = palette.text,
        surface = palette.surface,
        onSurface = palette.text,
        surfaceVariant = palette.surface,
        onSurfaceVariant = palette.muted,
        surfaceContainerLowest = palette.background,
        surfaceContainerLow = palette.surface,
        surfaceContainer = palette.surface,
        surfaceContainerHigh = palette.surface,
        surfaceContainerHighest = palette.surface,
        outline = palette.border,
        outlineVariant = palette.border,
        error = palette.text,
        onError = palette.inverse,
        errorContainer = palette.text,
        onErrorContainer = palette.inverse,
        scrim = Color.Black,
    )
} else {
    lightColorScheme(
        primary = palette.text,
        onPrimary = palette.inverse,
        primaryContainer = palette.text,
        onPrimaryContainer = palette.inverse,
        secondary = palette.text,
        onSecondary = palette.inverse,
        secondaryContainer = palette.surface,
        onSecondaryContainer = palette.text,
        tertiary = palette.text,
        onTertiary = palette.inverse,
        background = palette.background,
        onBackground = palette.text,
        surface = palette.surface,
        onSurface = palette.text,
        surfaceVariant = palette.surface,
        onSurfaceVariant = palette.muted,
        surfaceContainerLowest = palette.background,
        surfaceContainerLow = palette.surface,
        surfaceContainer = palette.surface,
        surfaceContainerHigh = palette.surface,
        surfaceContainerHighest = palette.surface,
        outline = palette.border,
        outlineVariant = palette.border,
        error = palette.text,
        onError = palette.inverse,
        errorContainer = palette.text,
        onErrorContainer = palette.inverse,
        scrim = Color.Black,
    )
}

@Composable
private fun animatedPalette(target: MonoPalette): MonoPalette {
    val spec = tween<Color>(durationMillis = 150)
    return MonoPalette(
        background = animateColorAsState(target.background, spec, label = "monoBackground").value,
        surface = animateColorAsState(target.surface, spec, label = "monoSurface").value,
        border = animateColorAsState(target.border, spec, label = "monoBorder").value,
        text = animateColorAsState(target.text, spec, label = "monoText").value,
        muted = animateColorAsState(target.muted, spec, label = "monoMuted").value,
        inverse = animateColorAsState(target.inverse, spec, label = "monoInverse").value,
    )
}

/**
 * The monochrome world. [offline] is the *confirmed* state of the phone:
 * the screen only inverts after the device reports it is fully dark.
 * Reduced motion replaces the circular inversion with a 150 ms fade.
 */
@Composable
fun MonochromeTheme(
    offline: Boolean,
    reducedMotion: Boolean,
    content: @Composable () -> Unit,
) {
    val target = if (offline) OfflinePalette else OnlinePalette
    val palette = if (reducedMotion) animatedPalette(target) else target
    CompositionLocalProvider(LocalMono provides palette) {
        MaterialTheme(
            colorScheme = monoScheme(palette, dark = offline),
            typography = MonoTypography,
            shapes = MonoShapes,
            content = content,
        )
    }
}
