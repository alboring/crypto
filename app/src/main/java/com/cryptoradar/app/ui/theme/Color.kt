package com.cryptoradar.app.ui.theme

import androidx.compose.ui.graphics.Color

// Deep gray surfaces.
val RadarBackground = Color(0xFF0B0E14)
val RadarCard = Color(0xFF131722)
val RadarCardRaised = Color(0xFF1C2230)
val RadarSheet = Color(0xFF1C2230)
val RadarOutline = Color.White.copy(alpha = 0.06f)
val RadarTextPrimary = Color(0xFFF2F6FC)
val RadarTextSecondary = Color(0xFF8D9AAF)

// Saturated semantic colors are reserved for entry, exit, and danger states.
val RadarEmerald = Color(0xFF00C087)
val RadarAmber = Color(0xFFF0B90B)
val RadarCrash = Color(0xFFF6465D)
val RadarUp = RadarCrash
val RadarDown = RadarEmerald

// Material 3 scheme inputs (dark finance theme only).
val PrimaryDark = RadarEmerald
val OnPrimaryDark = Color(0xFF061A14)
val PrimaryContainerDark = Color(0xFF16372D)
val SecondaryDark = RadarTextSecondary

// Native Canvas chart palette.
val RadarChartBackground = RadarCard
val RadarChartPlot = RadarBackground
val RadarChartGrid = Color(0xFF2A3140)
val RadarChartClose = RadarEmerald
val RadarChartSma = RadarAmber
