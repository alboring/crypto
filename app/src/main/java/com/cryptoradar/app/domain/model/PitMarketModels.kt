package com.cryptoradar.app.domain.model

import kotlin.math.abs

/**
 * Asset liquidity tier used ONLY for slippage assumptions in the cost-aware overlay.
 * Position sizing is governed by the explicit S1+ risk budget, not by a second hidden cap.
 */
enum class AssetLiquidityTier(
    val label: String,
    val defaultSlippageBps: Int,
) {
    TIER_1_CORE("核心高流动", 5),
    TIER_2_MAJOR("主流资产", 15),
    TIER_3_ALT("高滑点长尾", 40),
}

/**
 * Normalized OKX spot instrument precision and listing metadata.
 */
data class InstrumentMeta(
    val instId: String,
    val symbol: String,
    val tickSz: String?,
    val lotSz: String?,
    val minSz: String?,
    val listTimeMillis: Long?,
    val liquidityTier: AssetLiquidityTier,
)

/**
 * Dynamic perpetual funding rate normalized to its true settlement interval and APR.
 */
data class FundingNormalizedDetail(
    val periodRate: Double,
    val intervalHours: Int,
    val annualizedRate: Double,
    val isFallbackZero: Boolean,
)

/**
 * Known telemetry caveats attached to 1.0 four-dimension readings in v2.1.
 */
data class TelemetryDisclosure(
    val isFngBtcOnlyOverlap: Boolean = true,
    val fundingIntervalHours: Int = 8,
    val annualizedFundingPercent: Double? = null,
    val isDailyUtcAligned: Boolean = true,
    val note: String = "",
)

/** Portfolio-level rebalance advice using the cost-aware deadband (P1-3). */
data class RebalanceAdvice(
    val hasCurrentPosition: Boolean,
    val currentInvestedWeight: Double?,
    val targetInvestedWeight: Double,
    val deltaWeight: Double?,
    /** `max(0.05, roundTripFrictionRate * 5)` — friction-aware deadband. */
    val deadbandWeight: Double,
    val roundTripFrictionBps: Double?,
    val additionsBlocked: Boolean,
    val shouldRebalance: Boolean,
    val reason: String,
)

/** A single S1+ reference cap check against the local position (read-only). */
data class PositionCapAssessment(
    val symbol: String,
    val heldWeight: Double?,
    val capWeight: Double,
    val gapWeight: Double?,
    val isOverCap: Boolean,
    val noAddAllowed: Boolean,
    val keepOrTrimOnly: Boolean,
    val note: String,
)

internal fun Double?.isFinitePositive(): Boolean = this != null && isFinite() && this > 0.0

internal fun Double?.approximatelyEquals(other: Double?, eps: Double = 1e-9): Boolean {
    if (this == null || other == null) return this == other
    return abs(this - other) <= eps
}
