package com.cryptoradar.app.data.local.room

import kotlin.math.abs
import kotlin.math.sqrt

/** App 2.2 pure history-statistics helpers (direction hit rate, never a strategy return). */
object HistoryStatistics {

    /** Wilson score interval at 95% confidence for a binomial proportion. */
    fun wilsonInterval95(wins: Int, n: Int): Pair<Double, Double> {
        if (n <= 0) return 0.0 to 1.0
        val z = 1.96
        val p = wins.toDouble() / n.toDouble()
        val denom = 1.0 + z * z / n
        val center = (p + z * z / (2.0 * n)) / denom
        val half = z * sqrt(p * (1.0 - p) / n + z * z / (4.0 * n * n)) / denom
        return (center - half).coerceIn(0.0, 1.0) to (center + half).coerceIn(0.0, 1.0)
    }

    /**
     * Converts a resolved snapshot's price direction into a signed return and computes
     * descriptive stats. Cost is NOT included - callers must label it as directional
     * hit rate, not net strategy return.
     */
    data class DirectionStats(
        val resolvedCount: Int,
        val winRatePercent: Double,
        val averageWinReturn: Double?,
        val averageLossReturn: Double?,
        val averageWinLossRatio: Double?,
        val winRateCiLowPercent: Double,
        val winRateCiHighPercent: Double,
    )

    fun summarizeDirectionalReturns(returns: List<Double>): DirectionStats? {
        if (returns.isEmpty()) return null
        val wins = returns.filter { it > 0.0 }
        val losses = returns.filter { it < 0.0 }
        val ratio = when {
            wins.isEmpty() -> 0.0
            losses.isEmpty() -> Double.POSITIVE_INFINITY
            else -> wins.average() / losses.map { abs(it) }.average()
        }
        val (lo, hi) = wilsonInterval95(wins.size, returns.size)
        return DirectionStats(
            resolvedCount = returns.size,
            winRatePercent = wins.size * 100.0 / returns.size,
            averageWinReturn = wins.takeIf { it.isNotEmpty() }?.average(),
            averageLossReturn = losses.takeIf { it.isNotEmpty() }?.average(),
            averageWinLossRatio = ratio,
            winRateCiLowPercent = lo * 100.0,
            winRateCiHighPercent = hi * 100.0,
        )
    }
}
