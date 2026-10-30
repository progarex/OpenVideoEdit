package com.example.corto.ui.theme

import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.ui.graphics.Color

// Corto brand palette (fixed in light and dark mode)
val CortoCoral = Color(0xFFFF5B3A)
val CortoCoralDeep = Color(0xFFC2391B)   // coral for small text on light backgrounds
val CortoSun = Color(0xFFFFC93C)
val CortoInk = Color(0xFF1F1A33)
val CortoInkRaised = Color(0xFF2A2440)
val CortoInkHigh = Color(0xFF3A3452)
val CortoCream = Color(0xFFFFF4E6)
val CortoMuted = Color(0xFF5A5470)       // secondary text on cream
val CortoMutedOnInk = Color(0xFFB7B1CC)  // secondary text on ink

// Every role is set on purpose so no default Material purple leaks into the UI.
// Needs Compose Material 3 1.2+ for the surfaceContainer roles.
val CortoLightColors = lightColorScheme(
    primary = CortoCoral,
    onPrimary = CortoInk,
    primaryContainer = Color(0xFFFFD6CE),
    onPrimaryContainer = CortoInk,
    inversePrimary = CortoCoral,
    secondary = CortoSun,
    onSecondary = CortoInk,
    secondaryContainer = Color(0xFFFFEFC4),
    onSecondaryContainer = CortoInk,
    tertiary = CortoInk,
    onTertiary = CortoCream,
    tertiaryContainer = CortoInkHigh,
    onTertiaryContainer = CortoCream,
    background = CortoCream,
    onBackground = CortoInk,
    surface = CortoCream,
    onSurface = CortoInk,
    surfaceVariant = Color(0xFFF5E8D6),
    onSurfaceVariant = CortoMuted,
    surfaceTint = CortoCream,
    inverseSurface = CortoInk,
    inverseOnSurface = CortoCream,
    error = Color(0xFFB3261E),
    onError = Color.White,
    errorContainer = Color(0xFFF9DEDC),
    onErrorContainer = Color(0xFF410E0B),
    outline = Color(0xFF7D7792),
    outlineVariant = Color(0xFFE2D6C6),
    scrim = Color.Black,
    surfaceBright = Color(0xFFFFF9F1),
    surfaceDim = Color(0xFFEAD9C2),
    surfaceContainerLowest = Color.White,
    surfaceContainerLow = Color(0xFFFFF9F1),
    surfaceContainer = Color(0xFFFBEEDD),
    surfaceContainerHigh = Color(0xFFF6E8D5),
    surfaceContainerHighest = Color(0xFFF1E2CD),
)

val CortoDarkColors = darkColorScheme(
    primary = CortoCoral,
    onPrimary = CortoInk,
    primaryContainer = Color(0xFF7A2A1A),
    onPrimaryContainer = Color(0xFFFFD6CE),
    inversePrimary = CortoCoralDeep,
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
