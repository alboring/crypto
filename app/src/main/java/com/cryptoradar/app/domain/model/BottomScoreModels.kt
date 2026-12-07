package com.cryptoradar.app.domain.model

/**
 * Resonance zone classification derived from total score (0..100).
 */
enum class BottomZone(val label: String) {
    HIGH_ODDS_BOTTOM("高赔率底部共振区"),
    LEFT_SIDE_WATCH("左侧观察区"),
    NORMAL_FLUCTUATION("常规波动区"),
}

/**
 * Dimension 1 breakdown: Mayer Multiple (max 30 points).
 */
data class MayerDimensionDetail(
    val latestPrice: Double,
    val sma200: Double?,
    val smaPeriodUsed: Int,
    val isPartialSma: Boolean,
    val mayerMultiple: Double?,
    val score: Int,
    val maxScore: Int = 30,
)

/**
 * Dimension 2 breakdown: Dual-timeframe Wilder RSI(14) (max 25 points).
 */
data class RsiDimensionDetail(
    val dailyRsi14: Double?,
    val weeklyRsi14: Double?,
    val score: Int,
    val maxScore: Int = 25,
)

/**
 * Dimension 3 breakdown: Perpetual swap funding rate (max 25 points).
 *
 * @property fundingRate Decimal ratio returned by OKX (e.g., `-0.0003` represents `-0.03%`).
 */
data class FundingDimensionDetail(
    val fundingRate: Double,
    val fundingRatePercent: Double,
    val isFallbackZero: Boolean,
    val score: Int,
    val maxScore: Int = 25,
)

/**
 * Dimension 4 breakdown: Alternative.me Fear & Greed Index (max 20 points).
 */
data class FearGreedDimensionDetail(
    val indexValue: Int?,
    val classification: String?,
    val score: Int,
    val maxScore: Int = 20,
)

/**
 * Complete quantitative scoring output produced by [com.cryptoradar.app.domain.engine.BottomScoreCalculator].
 */
data class BottomScoreResult(
    val symbol: String,
    val totalScore: Int,
    val maxTotalScore: Int = 100,
    val zone: BottomZone,
    val statusLabel: String = zone.label,
    val mayerDimension: MayerDimensionDetail,
    val rsiDimension: RsiDimensionDetail,
    val fundingDimension: FundingDimensionDetail,
    val fearGreedDimension: FearGreedDimensionDetail,
    val calculatedAtEpochMillis: Long,
)
