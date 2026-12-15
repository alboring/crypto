package com.cryptoradar.app.domain.engine

import com.cryptoradar.app.domain.model.CandlePoint
import com.cryptoradar.app.domain.model.TrendVolPositionCap
import kotlin.math.ln
import kotlin.math.sqrt

/**
 * S1_EMA reference position cap (App 0.6) - pure, side-effect free.
 *
 * Formula (from `CryptoRadar_2.1/RELEASE 归档的历史研究审计（simple_trend_vol_plateau）`):
 *   EMA20 <= EMA60 -> target weight 0 (trend weak)
 *   EMA20 >  EMA60 -> target weight = min(1.0, 0.40 / RV_30)
 *   RV_30 = std(last 30 closed daily log returns) * sqrt(365)
 *
 * Only CLOSED daily bars are used: a daily candle is closed 24h after its open
 * timestamp, so the still-running bar is dropped before any indicator is
 * computed. The input is the same 250-bar daily sample that
 * `CryptoRadarRepository` already fetches for the score calculators.
 *
 * IMPORTANT: this is a position-sizing reference for an asset that is ALREADY
 * held. It must never feed BottomScoreCalculator / TopScoreCalculator and must
 * never trigger a background notification.
 */
object TrendVolPositionCalculator {

    const val EMA_FAST = 20
    const val EMA_SLOW = 60
    const val RV_WINDOW = 30
    const val MIN_CLOSED_CANDLES = 60
    const val TARGET_VOL = 0.40
    const val DAYS_PER_YEAR = 365.0

    private const val ONE_DAY_MILLIS = 24L * 60L * 60L * 1000L

    /**
     * @param candles Ascending daily candles (open timestamp + close).
     * @param nowMillis Evaluation time; a daily bar counts as closed once
     *   24h have passed since its open timestamp.
     * @return null when the sample is too short or the volatility is unusable.
     */
    fun calculate(
        candles: List<CandlePoint>,
        nowMillis: Long = System.currentTimeMillis(),
    ): TrendVolPositionCap? {
        val closes = closedCloses(candles, nowMillis)
        if (closes.size < MIN_CLOSED_CANDLES) return null
        val emaFast = ema(closes, EMA_FAST) ?: return null
        val emaSlow = ema(closes, EMA_SLOW) ?: return null
        val rv30 = realizedVolatility(closes, RV_WINDOW) ?: return null
        val trendUp = emaFast > emaSlow
        val target = if (trendUp) minOf(1.0, TARGET_VOL / rv30) else 0.0
        return TrendVolPositionCap(
            ema20 = emaFast,
            ema60 = emaSlow,
            rv30 = rv30,
            trendUp = trendUp,
            targetWeight = target,
        )
    }

    /** Closed daily bars only, ascending, finite positive closes. */
    private fun closedCloses(candles: List<CandlePoint>, nowMillis: Long): List<Double> {
        if (candles.isEmpty()) return emptyList()
        return candles
            .asSequence()
            .filter { it.timestampMillis + ONE_DAY_MILLIS <= nowMillis }
            .sortedBy { it.timestampMillis }
            .map { it.close }
            .filter { it.isFinite() && it > 0.0 }
            .toList()
    }

    /**
     * Exponential moving average equivalent to pandas
     * `ewm(span = span, adjust = False)`: seeded with the first close.
     */
    private fun ema(closes: List<Double>, span: Int): Double? {
        if (closes.size < span) return null
        val alpha = 2.0 / (span + 1.0)
        var value = closes.first()
        for (index in 1 until closes.size) {
            value = alpha * closes[index] + (1.0 - alpha) * value
        }
        return value
    }

    /** Annualized realized volatility over the last [window] daily log returns. */
    private fun realizedVolatility(closes: List<Double>, window: Int): Double? {
        if (closes.size < window + 1) return null
        val logReturns = ArrayList<Double>(window)
        for (index in closes.size - window until closes.size) {
            val previous = closes[index - 1]
            val current = closes[index]
            if (previous <= 0.0 || current <= 0.0) return null
            val value = ln(current / previous)
            if (!value.isFinite()) return null
            logReturns.add(value)
        }
        val mean = logReturns.average()
        val variance = logReturns.sumOf { (it - mean) * (it - mean) } / (logReturns.size - 1)
        val rv = sqrt(variance) * sqrt(DAYS_PER_YEAR)
        return if (rv.isFinite() && rv > 0.0) rv else null
    }
}
