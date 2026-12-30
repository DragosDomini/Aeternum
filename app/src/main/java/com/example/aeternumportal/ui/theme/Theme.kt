package com.example.aeternumportal.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable

private val DarkColorScheme = darkColorScheme(
    primary = CelestialGold,
    onPrimary = DeepBlack,
    secondary = Silver,
    onSecondary = PureWhite,
    background = DeepBlack,
    onBackground = PureWhite,
    surface = Charcoal,
    onSurface = PureWhite,
    surfaceVariant = SurfaceDark,
    onSurfaceVariant = Silver
)

@Composable
fun AeternumPortalTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = DarkColorScheme,
        typography = Typography,
        content = content
    )
}
