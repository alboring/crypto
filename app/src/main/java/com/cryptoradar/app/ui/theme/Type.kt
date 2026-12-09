package com.cryptoradar.app.ui.theme

import androidx.compose.material3.Typography
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp

/**
 * App 1.6: a tuned type scale.
 *
 * The stock Material scale mixed 12 sp footnotes with 14 sp body copy without
 * any rhythm, and every line had the default line height. The scale below is
 * deliberately narrow - five steps - so a screen can only pick one of them.
 * Every step keeps tabular numerals: all the numbers in this app are compared
 * vertically, and proportional digits make the columns jump.
 */
private fun TextStyle.tnum(): TextStyle = copy(fontFeatureSettings = "tnum")

private val DefaultTypography = Typography()

val CryptoRadarTypography = DefaultTypography.copy(
    // Display: the one number a screen is about (the score, the probability).
    displayLarge = DefaultTypography.displayLarge.copy(
        fontSize = 44.sp,
        lineHeight = 48.sp,
        fontWeight = FontWeight.Bold,
        letterSpacing = (-1).sp,
    ).tnum(),
    displayMedium = DefaultTypography.displayMedium.copy(
        fontSize = 34.sp,
        lineHeight = 38.sp,
        fontWeight = FontWeight.Bold,
        letterSpacing = (-0.6).sp,
    ).tnum(),
    displaySmall = DefaultTypography.displaySmall.copy(
        fontSize = 28.sp,
        lineHeight = 34.sp,
        fontWeight = FontWeight.Bold,
        letterSpacing = (-0.4).sp,
    ).tnum(),
    // Headline: screen and section titles.
    headlineLarge = DefaultTypography.headlineLarge.copy(
        fontSize = 26.sp,
        lineHeight = 32.sp,
        fontWeight = FontWeight.Bold,
        letterSpacing = (-0.3).sp,
    ).tnum(),
    headlineMedium = DefaultTypography.headlineMedium.copy(
        fontSize = 22.sp,
        lineHeight = 28.sp,
        fontWeight = FontWeight.Bold,
        letterSpacing = (-0.2).sp,
    ).tnum(),
    headlineSmall = DefaultTypography.headlineSmall.copy(
        fontSize = 19.sp,
        lineHeight = 25.sp,
        fontWeight = FontWeight.SemiBold,
    ).tnum(),
    // Title: card and row titles.
    titleLarge = DefaultTypography.titleLarge.copy(
        fontSize = 17.sp,
        lineHeight = 23.sp,
        fontWeight = FontWeight.SemiBold,
    ).tnum(),
    titleMedium = DefaultTypography.titleMedium.copy(
        fontSize = 15.sp,
        lineHeight = 21.sp,
        fontWeight = FontWeight.SemiBold,
    ).tnum(),
    titleSmall = DefaultTypography.titleSmall.copy(
        fontSize = 13.sp,
        lineHeight = 18.sp,
        fontWeight = FontWeight.Medium,
    ).tnum(),
    // Body: reading copy.
    bodyLarge = DefaultTypography.bodyLarge.copy(
        fontSize = 15.sp,
        lineHeight = 22.sp,
    ).tnum(),
    bodyMedium = DefaultTypography.bodyMedium.copy(
        fontSize = 13.sp,
        lineHeight = 19.sp,
    ).tnum(),
    bodySmall = DefaultTypography.bodySmall.copy(
        fontSize = 12.sp,
        lineHeight = 17.sp,
    ).tnum(),
    // Label: eyebrows, chips, units.
    labelLarge = DefaultTypography.labelLarge.copy(
        fontSize = 13.sp,
        lineHeight = 17.sp,
        fontWeight = FontWeight.SemiBold,
        letterSpacing = 0.1.sp,
    ).tnum(),
    labelMedium = DefaultTypography.labelMedium.copy(
        fontSize = 12.sp,
        lineHeight = 16.sp,
        fontWeight = FontWeight.Medium,
        letterSpacing = 0.2.sp,
    ).tnum(),
    labelSmall = DefaultTypography.labelSmall.copy(
        fontSize = 11.sp,
        lineHeight = 15.sp,
        fontWeight = FontWeight.Medium,
        letterSpacing = 0.3.sp,
    ).tnum(),
)

/** Monospace stack for codes and hashes (research ledger only). */
val RadarMonoFont = FontFamily.Monospace
