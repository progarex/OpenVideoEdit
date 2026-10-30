package com.example.corto.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.runtime.Composable
import androidx.compose.ui.unit.dp

// Soft, friendly corners that echo the logo's round strokes
val CortoShapes = Shapes(
    extraSmall = RoundedCornerShape(8.dp),
    small = RoundedCornerShape(12.dp),
    medium = RoundedCornerShape(20.dp),
    large = RoundedCornerShape(28.dp),
    extraLarge = RoundedCornerShape(36.dp),
)

/**
 * Wrap your UI in CortoTheme { ... } to apply Corto's colors, type and shapes.
 * Dynamic color (Material You wallpaper colors) is intentionally not used,
 * so coral, sun and ink look the same on every phone.
 */
@Composable
fun CortoTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    content: @Composable () -> Unit,
) {
    MaterialTheme(
        colorScheme = if (darkTheme) CortoDarkColors else CortoLightColors,
        typography = CortoTypography,
        shapes = CortoShapes,
        content = content,
    )
}
