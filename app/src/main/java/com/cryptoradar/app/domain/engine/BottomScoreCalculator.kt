package com.cryptoradar.app.domain.engine

import com.cryptoradar.app.domain.model.BottomScoreResult
import com.cryptoradar.app.domain.model.BottomZone
import com.cryptoradar.app.domain.model.CandlePoint
import com.cryptoradar.app.domain.model.FearGreedDimensionDetail
import com.cryptoradar.app.domain.model.FundingDimensionDetail
import com.cryptoradar.app.domain.model.MayerDimensionDetail
import com.cryptoradar.app.domain.model.RsiDimensionDetail

/**
 * Pure, side-effect-free four-dimensional quantitative bottom resonance calculator (0..100).
 *
 * All candle inputs are normalized to ascending chronological order before indicators are computed.
 */
object BottomScoreCalculator {

    const val MAYER_SMA_WINDOW: Int = 200
    const val RSI_PERIOD: Int = 14

    private const val FUNDING_DEEP_NEGATIVE_THRESHOLD = -0.0003 // -0.03%
    private const val FUNDING_MODERATE_NEGATIVE_THRESHOLD = -0.0001 // -0.01%

    fun calculate(
        symbol: String,
        dailyCandles: List<CandlePoint>,
        weeklyCandles: List<CandlePoint>,
        fundingRate: Double,
        isFundingFallbackZero: Boolean = false,
        fearGreedIndex: Int?,
        fearGreedClassification: String? = null,
        calculatedAtEpochMillis: Long = 0L,
    ): BottomScoreResult {
        return calculateFromValidCloses(
            symbol = symbol,
            dailyCloses = dailyCandles.toAscendingValidCloses(),
            weeklyCloses = weeklyCandles.toAscendingValidCloses(),
            fundingRate = fundingRate,
            isFundingFallbackZero = isFundingFallbackZero,
            fearGreedIndex = fearGreedIndex,
            fearGreedClassification = fearGreedClassification,
            calculatedAtEpochMillis = calculatedAtEpochMillis,
        )
    }

    /**
     * Sorts ascending and drops non-finite / non-positive closes in a single pass.
     * Already-sorted, already-valid input (the normal case, since [OkxCandleParser] guarantees it)
     * avoids the extra `sortedBy` allocation.
     */
    private fun List<CandlePoint>.toAscendingValidCloses(): List<Double> {
        if (isEmpty()) return emptyList()
        var needsSort = false
        var needsFilter = false
        for (index in indices) {
            val point = this[index]
            if (!point.close.isFinite() || point.close <= 0.0) needsFilter = true
            if (index > 0 && this[index - 1].timestampMillis > point.timestampMillis) needsSort = true
        }
        val ordered = if (needsSort) sortedBy { it.timestampMillis } else this
        val closes = ordered.map { it.close }
        return if (needsFilter) closes.filter { it.isFinite() && it > 0.0 } else closes
    }

    /** Internal fast path: callers guarantee ascending order and finite positive closes. */
    private fun calculateFromValidCloses(
        symbol: String,
        dailyCloses: List<Double>,
        weeklyCloses: List<Double>,
        fundingRate: Double,
        isFundingFallbackZero: Boolean,
        fearGreedIndex: Int?,
        fearGreedClassification: String?,
        calculatedAtEpochMillis: Long,
    ): BottomScoreResult {
        val mayerDimension = computeMayerFromValid(dailyCloses)
        val dailyRsi = wilderRsiFromValid(dailyCloses, RSI_PERIOD)
        val weeklyRsi = wilderRsiFromValid(weeklyCloses, RSI_PERIOD)
        val rsiDimension = RsiDimensionDetail(
            dailyRsi14 = dailyRsi,
            weeklyRsi14 = weeklyRsi,
            score = scoreDualWilderRsi(dailyRsi, weeklyRsi),
        )
        val fundingDimension = computeFundingDimension(fundingRate, isFundingFallbackZero)
        val fearGreedDimension = computeFearGreedDimension(fearGreedIndex, fearGreedClassification)

        val totalScore = (
            mayerDimension.score +
                rsiDimension.score +
                fundingDimension.score +
                fearGreedDimension.score
            ).coerceIn(0, 100)

        val zone = classifyZone(totalScore)

        return BottomScoreResult(
            symbol = symbol,
            totalScore = totalScore,
            zone = zone,
            statusLabel = zone.label,
            mayerDimension = mayerDimension,
            rsiDimension = rsiDimension,
            fundingDimension = fundingDimension,
            fearGreedDimension = fearGreedDimension,
            calculatedAtEpochMillis = calculatedAtEpochMillis,
        )
    }

    /**
     * Pure computation entry point using chronologically ascending close prices.
     */
    fun calculateFromCloses(
        symbol: String,
        dailyCloses: List<Double>,
        weeklyCloses: List<Double>,
        fundingRate: Double,
        isFundingFallbackZero: Boolean = false,
        fearGreedIndex: Int?,
        fearGreedClassification: String? = null,
        calculatedAtEpochMillis: Long = 0L,
    ): BottomScoreResult {
        return calculateFromValidCloses(
            symbol = symbol,
            dailyCloses = dailyCloses.filter { it.isFinite() && it > 0.0 },
            weeklyCloses = weeklyCloses.filter { it.isFinite() && it > 0.0 },
            fundingRate = fundingRate,
            isFundingFallbackZero = isFundingFallbackZero,
            fearGreedIndex = fearGreedIndex,
            fearGreedClassification = fearGreedClassification,
            calculatedAtEpochMillis = calculatedAtEpochMillis,
        )
    }

    /**
     * Computes Dimension 1 (Mayer Multiple = Latest Close / 200D SMA).
     * When fewer than 200 daily candles exist, averages all available closes and marks `isPartialSma = true`.
     */
    fun computeMayerDimension(dailyCloses: List<Double>): MayerDimensionDetail {
        val validCloses = dailyCloses.filter { it.isFinite() && it > 0.0 }
        return computeMayerFromValid(validCloses)
    }

    private fun computeMayerFromValid(validCloses: List<Double>): MayerDimensionDetail {
        if (validCloses.isEmpty()) {
            return MayerDimensionDetail(
                latestPrice = 0.0,
                sma200 = null,
                smaPeriodUsed = 0,
                isPartialSma = true,
                mayerMultiple = null,
                score = 0,
            )
        }

        val isPartialSma = validCloses.size < MAYER_SMA_WINDOW
        val fromIndex = if (isPartialSma) 0 else validCloses.size - MAYER_SMA_WINDOW
        var windowSum = 0.0
        for (index in fromIndex until validCloses.size) {
            windowSum += validCloses[index]
        }
        val periodUsed = validCloses.size - fromIndex
        val sma = windowSum / periodUsed
        val latestPrice = validCloses.last()
        val mayerMultiple = if (sma > 0.0) latestPrice / sma else null

        return MayerDimensionDetail(
            latestPrice = latestPrice,
            sma200 = sma,
            smaPeriodUsed = periodUsed,
            isPartialSma = isPartialSma,
            mayerMultiple = mayerMultiple,
            score = scoreMayerMultiple(mayerMultiple),
        )
    }

    fun scoreMayerMultiple(mayerMultiple: Double?): Int {
        if (mayerMultiple == null || !mayerMultiple.isFinite()) return 0
        return when {
            mayerMultiple < 0.65 -> 30
            mayerMultiple < 0.80 -> 20
            mayerMultiple < 0.90 -> 10
            else -> 0
        }
    }

    fun computeRsiDimension(
        dailyCloses: List<Double>,
        weeklyCloses: List<Double>,
    ): RsiDimensionDetail {
        val dailyRsi = calculateWilderRsi(dailyCloses, RSI_PERIOD)
        val weeklyRsi = calculateWilderRsi(weeklyCloses, RSI_PERIOD)
        return RsiDimensionDetail(
            dailyRsi14 = dailyRsi,
            weeklyRsi14 = weeklyRsi,
            score = scoreDualWilderRsi(dailyRsi, weeklyRsi),
        )
    }

    /**
     * Computes Wilder's smoothed RSI for [period] (requires at least `period + 1` close samples).
     */
    fun calculateWilderRsi(
        closes: List<Double>,
        period: Int = RSI_PERIOD,
    ): Double? {
        if (period <= 0) return null
        return wilderRsiFromValid(closes.filter { it.isFinite() && it > 0.0 }, period)
    }

    private fun wilderRsiFromValid(validCloses: List<Double>, period: Int): Double? {
        if (period <= 0) return null
        if (validCloses.size <= period) return null

        var initialGainSum = 0.0
        var initialLossSum = 0.0
        for (i in 1..period) {
            val delta = validCloses[i] - validCloses[i - 1]
            if (delta > 0.0) {
                initialGainSum += delta
            } else if (delta < 0.0) {
                initialLossSum += -delta
            }
        }

        var avgGain = initialGainSum / period
        var avgLoss = initialLossSum / period

        for (i in (period + 1) until validCloses.size) {
            val delta = validCloses[i] - validCloses[i - 1]
            val gain = if (delta > 0.0) delta else 0.0
            val loss = if (delta < 0.0) -delta else 0.0
            avgGain = (avgGain * (period - 1) + gain) / period
            avgLoss = (avgLoss * (period - 1) + loss) / period
        }

        return when {
            avgGain == 0.0 && avgLoss == 0.0 -> 50.0
            avgLoss == 0.0 -> 100.0
            avgGain == 0.0 -> 0.0
            else -> {
                val rs = avgGain / avgLoss
                100.0 - (100.0 / (1.0 + rs))
            }
        }
    }

    fun scoreDualWilderRsi(dailyRsi: Double?, weeklyRsi: Double?): Int {
        if (dailyRsi == null || !dailyRsi.isFinite()) return 0
        return when {
            dailyRsi < 30.0 && weeklyRsi != null && weeklyRsi.isFinite() && weeklyRsi < 38.0 -> 25
            dailyRsi < 30.0 -> 15
            else -> 0
        }
    }

    fun computeFundingDimension(
        fundingRate: Double,
        isFallbackZero: Boolean = false,
    ): FundingDimensionDetail {
        val safeRate = if (fundingRate.isFinite()) fundingRate else 0.0
        return FundingDimensionDetail(
            fundingRate = safeRate,
            fundingRatePercent = safeRate * 100.0,
            isFallbackZero = isFallbackZero,
            score = scoreFundingRate(safeRate),
        )
    }

    /**
     * Scores perpetual funding rate given as a decimal ratio (e.g., `-0.0003` = `-0.03%`).
     */
    fun scoreFundingRate(fundingRate: Double): Int {
        if (!fundingRate.isFinite()) return 0
        return when {
            fundingRate < FUNDING_DEEP_NEGATIVE_THRESHOLD -> 25
            fundingRate < FUNDING_MODERATE_NEGATIVE_THRESHOLD -> 15
            fundingRate < 0.0 -> 5
            else -> 0
        }
    }

    fun computeFearGreedDimension(
        indexValue: Int?,
        classification: String? = null,
    ): FearGreedDimensionDetail {
        return FearGreedDimensionDetail(
            indexValue = indexValue,
            classification = classification,
            score = scoreFearGreedIndex(indexValue),
        )
    }

    fun scoreFearGreedIndex(indexValue: Int?): Int {
        if (indexValue == null || indexValue !in 0..100) return 0
        return when {
            indexValue <= 12 -> 20
            indexValue in 13..20 -> 12
            indexValue in 21..30 -> 5
            else -> 0
        }
    }

    fun classifyZone(totalScore: Int): BottomZone {
        return when {
            totalScore >= 75 -> BottomZone.HIGH_ODDS_BOTTOM
            totalScore >= 50 -> BottomZone.LEFT_SIDE_WATCH
            else -> BottomZone.NORMAL_FLUCTUATION
        }
    }
}
