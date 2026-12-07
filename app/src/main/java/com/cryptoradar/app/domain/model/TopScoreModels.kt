package com.cryptoradar.app.domain.model

enum class TopZone(val label: String) {
    HIGH_RISK_DISTRIBUTION("高危过热止盈区"),
    DISTRIBUTION_WATCH("右侧派发观察区"),
    NORMAL_FLUCTUATION("常规波动区"),
}

data class TopMayerDimensionDetail(
    val latestPrice: Double,
    val sma200: Double?,
    val smaPeriodUsed: Int,
    val isPartialSma: Boolean,
    val mayerMultiple: Double?,
    val score: Int,
    val maxScore: Int,
)

data class TopRsiDimensionDetail(
    val dailyRsi14: Double?,
    val weeklyRsi14: Double?,
    val score: Int,
    val maxScore: Int = 25,
)

data class TopFundingDimensionDetail(
    val fundingRate: Double,
    val fundingRatePercent: Double,
    val isFallbackZero: Boolean,
    val score: Int,
    val maxScore: Int = 25,
)

data class TopFearGreedDimensionDetail(
    val indexValue: Int?,
    val classification: String?,
    val score: Int,
    val maxScore: Int = 20,
)

data class TopScoreResult(
    val symbol: String,
    val totalScore: Int,
    val maxTotalScore: Int = 100,
    val zone: TopZone,
    val statusLabel: String = zone.label,
    val mayerDimension: TopMayerDimensionDetail,
    val rsiDimension: TopRsiDimensionDetail,
    val fundingDimension: TopFundingDimensionDetail,
    val fearGreedDimension: TopFearGreedDimensionDetail,
    val calculatedAtEpochMillis: Long,
)
