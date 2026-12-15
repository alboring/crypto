package com.cryptoradar.app.data.local.room

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class HistoryStatisticsTest {

    @Test
    fun wilsonIntervalKnownCases() {
        val (lo, hi) = HistoryStatistics.wilsonInterval95(65, 100)
        assertEquals(0.553, lo, 0.002)
        assertEquals(0.736, hi, 0.002)
        val (lo2, hi2) = HistoryStatistics.wilsonInterval95(10, 15)
        assertEquals(0.417, lo2, 0.002)
        assertEquals(0.848, hi2, 0.002)
    }

    @Test
    fun directionalHitRateIsNotLabeledAsStrategyReturn() {
        val stats = HistoryStatistics.summarizeDirectionalReturns(listOf(0.03, -0.02, 0.05, 0.0))
        assertNotNull(stats)
        assertEquals(4, stats!!.resolvedCount)
        assertEquals(50.0, stats.winRatePercent, 1e-9)
        assertTrue(stats.winRateCiLowPercent > 0.0)
        assertTrue(stats.winRateCiLowPercent < 50.0)
        assertTrue(stats.winRateCiHighPercent > 50.0)
        assertTrue(stats.winRateCiHighPercent < 100.0)
        assertTrue(stats.averageWinReturn!! > 0.0)
        assertTrue(stats.averageLossReturn!! < 0.0)
        assertNull(HistoryStatistics.summarizeDirectionalReturns(emptyList()))
    }

    @Test
    fun summaryDefaultsDiscloseNoCostAndPendingStates() {
        val summary = SignalHistorySummary()
        assertEquals(0, summary.pendingSnapshots)
        assertEquals(0, summary.abandonedSnapshots)
        val horizon = HorizonSummary()
        assertFalse(horizon.costIncluded)
        assertTrue(horizon.metricLabel.contains("非策略收益率"))
        assertTrue(horizon.metricLabel.contains("未扣交易成本"))
    }
}
