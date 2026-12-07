package com.cryptoradar.app.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable

/**
 * CryptoRadar ships a single fixed dark finance theme (PROJECT_SPEC §1). There is intentionally no
 * light or dynamic-color branch: the semantic up/down palette must stay stable for readability.
 */
private val DarkColorScheme = darkColorScheme(
    primary = PrimaryDark,
    onPrimary = OnPrimaryDark,
    primaryContainer = PrimaryContainerDark,
    onPrimaryContainer = RadarTextPrimary,
    secondary = SecondaryDark,
    background = RadarBackground,
    onBackground = RadarTextPrimary,
    surface = RadarCard,
    onSurface = RadarTextPrimary,
    surfaceVariant = RadarCardRaised,
    onSurfaceVariant = RadarTextSecondary,
    outline = RadarOutline,
    error = RadarCrash,
)

@Composable
fun CryptoRadarTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = DarkColorScheme,
        typography = CryptoRadarTypography,
        content = content,
    )
}
