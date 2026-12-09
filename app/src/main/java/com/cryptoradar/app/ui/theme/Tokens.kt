package com.cryptoradar.app.ui.theme

import androidx.compose.ui.unit.dp

/**
 * App 1.6: the design tokens.
 *
 * Everything visual is derived from this file so the three screens look like
 * one product instead of three. The base palette (background / card / sheet,
 * 1 dp hairline borders, zero elevation, tabular numerals) stays as the
 * project requires; this file adds the ramps that were missing:
 *
 *  - a four step text ramp (primary / secondary / tertiary / disabled),
 *  - a four step surface ramp,
 *  - a three step border ramp (subtle / strong / accent),
 *  - a spacing and a radius scale,
 *  - motion durations.
 */

// ---------------------------------------------------------------- text ramp
/** Primary text: values, headlines, anything the eye must land on first. */
val RadarTextPrimary = androidx.compose.ui.graphics.Color(0xFFF4F7FB)

/** Secondary text: supporting copy that still has to be readable. */
val RadarTextSecondary = androidx.compose.ui.graphics.Color(0xFFA7B3C6)

/** Tertiary text: timestamps, units, footnotes. */
val RadarTextTertiary = androidx.compose.ui.graphics.Color(0xFF7A8798)

/** Disabled text: inert controls only. */
val RadarTextDisabled = androidx.compose.ui.graphics.Color(0xFF55607080)

// ------------------------------------------------------------ surface ramp
/** Page background. */
val RadarBackground = androidx.compose.ui.graphics.Color(0xFF0B0E14)

/** Default card surface. */
val RadarCard = androidx.compose.ui.graphics.Color(0xFF131722)

/** Raised surface: chips, nested rows, secondary blocks. */
val RadarCardRaised = androidx.compose.ui.graphics.Color(0xFF1C2230)

/** Overlay surface: sheets, dialogs, floating rows. */
val RadarSheet = androidx.compose.ui.graphics.Color(0xFF1C2230)

// ------------------------------------------------------------- border ramp
/** Default hairline: 1 dp white at 6% (project rule). */
val RadarOutline = androidx.compose.ui.graphics.Color.White.copy(alpha = 0.06f)

/** Emphasis hairline for the element the user is looking at. */
val RadarOutlineStrong = androidx.compose.ui.graphics.Color.White.copy(alpha = 0.14f)

/** Accent hairline, tinted with the state color. */
fun accentBorder(color: androidx.compose.ui.graphics.Color) = color.copy(alpha = 0.35f)

// --------------------------------------------------------- semantic colors
/**
 * Crypto convention (OKX / Binance / Bybit): green is up and entry,
 * red is down and exit. The app used to mix the A-share rule (red = up) with
 * the action colors (green = entry), which made an "up probability" in green
 * and a rising price in red on the same screen.
 */
val RadarEmerald = androidx.compose.ui.graphics.Color(0xFF00C087)
val RadarAmber = androidx.compose.ui.graphics.Color(0xFFF0B90B)
val RadarAmberDeep = androidx.compose.ui.graphics.Color(0xFFE07B39)
val RadarCrash = androidx.compose.ui.graphics.Color(0xFFF6465D)

/** Price up (and entry / 抄底). */
val RadarUp = RadarEmerald

/** Price down (and exit / 逃顶). */
val RadarDown = RadarCrash

/** Brand accent used for the primary action and for AI moments. */
val RadarClay = androidx.compose.ui.graphics.Color(0xFFD08C60)

/** Quiet brand accent for AI surfaces. */
val RadarClaySurface = androidx.compose.ui.graphics.Color(0x1FD08C60)

// ------------------------------------------------------------- chart paint
val RadarChartBackground = RadarCard
val RadarChartPlot = RadarBackground
val RadarChartGrid = androidx.compose.ui.graphics.Color(0xFF232A38)
val RadarChartClose = RadarEmerald
val RadarChartSma = RadarAmber

// ------------------------------------------------------------ spacing scale
val SpaceXs = 4.dp
val SpaceSm = 8.dp
val SpaceMd = 12.dp
val SpaceLg = 16.dp
val SpaceXl = 20.dp
val SpaceXxl = 28.dp

// -------------------------------------------------------------- radius scale
val RadiusChip = 8.dp
val RadiusControl = 12.dp
val RadiusCard = 18.dp
val RadiusSheet = 24.dp

// ------------------------------------------------------------- motion scale
const val MotionFast = 120
const val MotionNormal = 220
const val MotionSlow = 380

// Material 3 scheme inputs (dark finance theme only).
val PrimaryDark = RadarEmerald
val OnPrimaryDark = androidx.compose.ui.graphics.Color(0xFF061A14)
val PrimaryContainerDark = androidx.compose.ui.graphics.Color(0xFF16372D)
val SecondaryDark = RadarTextSecondary
