package org.libreframe.app.studio.ui.theme

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp

// Corto brand palette from the design kit (assets/app/.../ui/theme). Studio is dark-only by design.
val CortoCoral = Color(0xFFFF5B3A)
val CortoSun = Color(0xFFFFC93C)
val CortoInk = Color(0xFF1F1A33)
val CortoInkRaised = Color(0xFF2A2440)
val CortoInkHigh = Color(0xFF3A3452)
val CortoCream = Color(0xFFFFF4E6)
val CortoMutedOnInk = Color(0xFFB7B1CC)

val StudioDarkColors = darkColorScheme(
    primary = CortoCoral,
    onPrimary = CortoInk,
    primaryContainer = Color(0xFF7A2A1A),
    onPrimaryContainer = Color(0xFFFFD6CE),
    secondary = CortoSun,
    onSecondary = CortoInk,
    secondaryContainer = Color(0xFF5C4A12),
    onSecondaryContainer = Color(0xFFFFEFC4),
    tertiary = CortoMutedOnInk,
    onTertiary = CortoInk,
    tertiaryContainer = CortoInkHigh,
    onTertiaryContainer = CortoCream,
    background = CortoInk,
    onBackground = CortoCream,
    surface = CortoInk,
    onSurface = CortoCream,
    surfaceVariant = CortoInkHigh,
    onSurfaceVariant = CortoMutedOnInk,
    surfaceTint = CortoInk,
    inverseSurface = CortoCream,
    inverseOnSurface = CortoInk,
    error = Color(0xFFFFB4AB),
    onError = Color(0xFF690005),
    errorContainer = Color(0xFF93000A),
    onErrorContainer = Color(0xFFFFDAD6),
    outline = Color(0xFF8C86A0),
    outlineVariant = CortoInkHigh,
    scrim = Color.Black,
    surfaceBright = Color(0xFF3F395A),
    surfaceDim = CortoInk,
    surfaceContainerLowest = Color(0xFF17132A),
    surfaceContainerLow = Color(0xFF241F3A),
    surfaceContainer = CortoInkRaised,
    surfaceContainerHigh = Color(0xFF322C4A),
    surfaceContainerHighest = CortoInkHigh,
)

val StudioShapes = Shapes(
    extraSmall = RoundedCornerShape(8.dp),
    small = RoundedCornerShape(12.dp),
    medium = RoundedCornerShape(20.dp),
    large = RoundedCornerShape(28.dp),
    extraLarge = RoundedCornerShape(36.dp),
)

/** Shared colors for the editing canvas. Coral marks the playhead and every selected element. */
object StudioPalette {
    val playhead = CortoCoral
    val selection = CortoCoral
    val selectionEdge = CortoInk
    val snapGuide = CortoSun
    val limitWarning = CortoSun

    val mainClip = Color(0xFF5B4FA0)
    val overlayClip = Color(0xFF2F7F86)
    val textClip = Color(0xFFB07A1B)
    val stickerClip = Color(0xFFA8467A)
    val audioClip = Color(0xFF2F8F5B)
    val onClip = CortoCream

    val laneBackground = Color(0xFF241F3A)
    val laneBackgroundAlt = Color(0xFF2A2440)
    val rulerTick = CortoMutedOnInk
}

/** Nunito for display/headline/titleLarge and Nunito Sans for everything else (see StudioFonts.kt). */
val StudioTypography: Typography = studioTypography()

/**
 * Corto Studio theme: dark by default (and only), coral accent, 12/20/28 dp shapes, no dynamic color.
 */
@Composable
fun CortoStudioTheme(
    typography: Typography = StudioTypography,
    content: @Composable () -> Unit,
) {
    MaterialTheme(
        colorScheme = StudioDarkColors,
        typography = typography,
        shapes = StudioShapes,
        content = content,
    )
}
