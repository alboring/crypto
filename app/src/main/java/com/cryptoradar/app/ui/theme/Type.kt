package com.cryptoradar.app.ui.theme

import androidx.compose.material3.Typography
import androidx.compose.ui.text.TextStyle

private fun TextStyle.withTabularNumbers(): TextStyle = copy(fontFeatureSettings = "tnum")

private val DefaultTypography = Typography()

val CryptoRadarTypography = DefaultTypography.copy(
    displayLarge = DefaultTypography.displayLarge.withTabularNumbers(),
    displayMedium = DefaultTypography.displayMedium.withTabularNumbers(),
    displaySmall = DefaultTypography.displaySmall.withTabularNumbers(),
    headlineLarge = DefaultTypography.headlineLarge.withTabularNumbers(),
    headlineMedium = DefaultTypography.headlineMedium.withTabularNumbers(),
    headlineSmall = DefaultTypography.headlineSmall.withTabularNumbers(),
    titleLarge = DefaultTypography.titleLarge.withTabularNumbers(),
    titleMedium = DefaultTypography.titleMedium.withTabularNumbers(),
    titleSmall = DefaultTypography.titleSmall.withTabularNumbers(),
    bodyLarge = DefaultTypography.bodyLarge.withTabularNumbers(),
    bodyMedium = DefaultTypography.bodyMedium.withTabularNumbers(),
    bodySmall = DefaultTypography.bodySmall.withTabularNumbers(),
    labelLarge = DefaultTypography.labelLarge.withTabularNumbers(),
    labelMedium = DefaultTypography.labelMedium.withTabularNumbers(),
    labelSmall = DefaultTypography.labelSmall.withTabularNumbers(),
)
