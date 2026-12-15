package com.cryptoradar.app.domain.engine

import com.cryptoradar.app.domain.model.CandlePoint
import com.cryptoradar.app.domain.model.TopFearGreedDimensionDetail
import com.cryptoradar.app.domain.model.TopFundingDimensionDetail
import com.cryptoradar.app.domain.model.TopMayerDimensionDetail
import com.cryptoradar.app.domain.model.TopRsiDimensionDetail
import com.cryptoradar.app.domain.model.TopScoreResult
import com.cryptoradar.app.domain.model.TopZone

/** Pure, side-effect-free four-dimensional overheat score (0..100), calibrated for post-ETF volatility. */
object TopScoreCalculator {

    fun calculate(
        symbol: String,
        dailyCandles: List<CandlePoint>,
        weeklyCandles: List<CandlePoint>,
        fundingRate: Double,
        isFundingFallbackZero: Boolean = false,
        fearGreedIndex: Int?,
        fearGreedClassification: String? = null,
        calculatedAtEpochMillis: Long = 0L,
        latestPrice: Double? = null,
    ): TopScoreResult {
        return calculateFromCloses(
            symbol = symbol,
            dailyCloses = dailyCandles
                .asSequence()
                .filter { it.close.isFinite() && it.close > 0.0 }
                .sortedBy { it.timestampMillis }
                .map { it.close }
                .toList(),
            weeklyCloses = weeklyCandles
                .asSequence()
                .filter { it.close.isFinite() && it.close > 0.0 }
                .sortedBy { it.timestampMillis }
                .map { it.close }
                .toList(),
            fundingRate = fundingRate,
            isFundingFallbackZero = isFundingFallbackZero,
            fearGreedIndex = fearGreedIndex,
            fearGreedClassification = fearGreedClassification,
            calculatedAtEpochMillis = calculatedAtEpochMillis,
            latestPrice = latestPrice,
        )
    }

    /** Inputs are chronological close samples; the optional live price replaces the last daily close. */
    fun calculateFromCloses(
        symbol: String,
        dailyCloses: List<Double>,
        weeklyCloses: List<Double>,
        fundingRate: Double,
        isFundingFallbackZero: Boolean = false,
        fearGreedIndex: Int?,
        fearGreedClassification: String? = null,
        calculatedAtEpochMillis: Long = 0L,
        latestPrice: Double? = null,
    ): TopScoreResult {
        val validDaily = dailyCloses.filter { it.isFinite() && it > 0.0 }
        val validLatestPrice = latestPrice?.takeIf { it.isFinite() && it > 0.0 }
        // The live price replaces the still-running daily bar. Without any daily history there
        // is no bar to replace, and synthesizing a one-sample series would report a meaningless
        // Mayer Multiple of exactly 1.0 instead of "unavailable".
        val daily = if (validLatestPrice != null && validDaily.isNotEmpty()) {
            validDaily.dropLast(1) + validLatestPrice
        } else {
            validDaily
        }
        val weekly = weeklyCloses.filter { it.isFinite() && it > 0.0 }

        val bottomMayer = BottomScoreCalculator.computeMayerDimension(daily)
        val mayerScore = scoreMayerMultiple(
            mayerMultiple = bottomMayer.mayerMultiple,
            isPartialSma = bottomMayer.isPartialSma,
        )
        val mayerDimension = TopMayerDimensionDetail(
            latestPrice = bottomMayer.latestPrice,
            sma200 = bottomMayer.sma200,
            smaPeriodUsed = bottomMayer.smaPeriodUsed,
            isPartialSma = bottomMayer.isPartialSma,
            mayerMultiple = bottomMayer.mayerMultiple,
            score = mayerScore,
            maxScore = if (bottomMayer.isPartialSma) 10 else 30,
        )

        val dailyRsi = BottomScoreCalculator.calculateWilderRsi(daily)
        val weeklyRsi = BottomScoreCalculator.calculateWilderRsi(weekly)
        val rsiDimension = TopRsiDimensionDetail(
            dailyRsi14 = dailyRsi,
            weeklyRsi14 = weeklyRsi,
            score = scoreDualWilderRsi(dailyRsi, weeklyRsi),
        )

        val safeFundingRate = fundingRate.takeIf { it.isFinite() } ?: 0.0
        val fundingDimension = TopFundingDimensionDetail(
            fundingRate = safeFundingRate,
            fundingRatePercent = safeFundingRate * 100.0,
            isFallbackZero = isFundingFallbackZero,
            score = scoreFundingRate(safeFundingRate),
        )

        val fearGreedDimension = TopFearGreedDimensionDetail(
            indexValue = fearGreedIndex,
            classification = fearGreedClassification,
            score = scoreFearGreedIndex(fearGreedIndex),
        )

        val totalScore = (
            mayerDimension.score +
                rsiDimension.score +
                fundingDimension.score +
                fearGreedDimension.score
            ).coerceIn(0, 100)
        val zone = classifyZone(totalScore)

        return TopScoreResult(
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

    fun scoreMayerMultiple(mayerMultiple: Double?, isPartialSma: Boolean = false): Int {
        if (mayerMultiple == null || !mayerMultiple.isFinite()) return 0
        val fullScore = when {
            mayerMultiple >= 1.80 -> 30
            mayerMultiple >= 1.55 -> 20
            mayerMultiple >= 1.35 -> 10
            else -> 0
        }
        return if (isPartialSma) fullScore.coerceAtMost(10) else fullScore
    }

    fun scoreDualWilderRsi(dailyRsi: Double?, weeklyRsi: Double?): Int {
        val dailyIsOverbought = dailyRsi?.isFinite() == true && dailyRsi > 75.0
        val weeklyIsOverbought = weeklyRsi?.isFinite() == true && weeklyRsi > 75.0
        return when {
            dailyIsOverbought && weeklyRsi?.isFinite() == true && weeklyRsi > 78.0 -> 25
            dailyIsOverbought || weeklyIsOverbought -> 15
            else -> 0
        }
    }

    /** OKX returns funding rate as a decimal ratio; 0.0005 is +0.05%. */
    fun scoreFundingRate(fundingRate: Double): Int {
        if (!fundingRate.isFinite()) return 0
        return when {
            fundingRate >= 0.0005 -> 25
            fundingRate >= 0.0002 -> 15
            fundingRate >= 0.0001 -> 5
            else -> 0
        }
    }

    fun scoreFearGreedIndex(indexValue: Int?): Int {
        if (indexValue == null || indexValue !in 0..100) return 0
        return when {
            indexValue >= 85 -> 20
            indexValue >= 75 -> 12
            indexValue >= 68 -> 5
            else -> 0
        }
    }

    fun classifyZone(totalScore: Int): TopZone = when {
        totalScore >= 70 -> TopZone.HIGH_RISK_DISTRIBUTION
        totalScore >= 50 -> TopZone.DISTRIBUTION_WATCH
        else -> TopZone.NORMAL_FLUCTUATION
    }
}
