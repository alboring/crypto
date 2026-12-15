package com.cryptoradar.app.domain.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TopScoreCalculatorTest {

    @Test
    fun `no daily history stays unavailable instead of synthesizing a 1_0 mayer multiple`() {
        val result = TopScoreCalculator.calculateFromCloses(
            symbol = "BTC",
            dailyCloses = emptyList(),
            weeklyCloses = emptyList(),
            fundingRate = 0.0,
            fearGreedIndex = null,
            latestPrice = 100.0,
        )

        assertEquals(0.0, result.mayerDimension.latestPrice, 0.0)
        assertNull(result.mayerDimension.mayerMultiple)
        assertNull(result.mayerDimension.sma200)
        assertEquals(0, result.totalScore)
    }

    @Test
    fun `the live price replaces the still running daily bar`() {
        val daily = List(200) { 100.0 }

        val withoutLive = TopScoreCalculator.calculateFromCloses(
            symbol = "BTC",
            dailyCloses = daily,
            weeklyCloses = emptyList(),
            fundingRate = 0.0,
            fearGreedIndex = null,
        )
        val withLive = TopScoreCalculator.calculateFromCloses(
            symbol = "BTC",
            dailyCloses = daily,
            weeklyCloses = emptyList(),
            fundingRate = 0.0,
            fearGreedIndex = null,
            latestPrice = 200.0,
        )

        assertEquals(1.0, withoutLive.mayerDimension.mayerMultiple!!, 1e-9)
        assertTrue(withLive.mayerDimension.mayerMultiple!! > 1.9)
        // The sample count must not grow: the live price replaces, never appends.
        assertEquals(200, withLive.mayerDimension.smaPeriodUsed)
    }

    @Test
    fun `a partial sma caps the mayer dimension at ten points`() {
        val closes = List(50) { 100.0 } + 500.0

        val result = TopScoreCalculator.calculateFromCloses(
            symbol = "BTC",
            dailyCloses = closes,
            weeklyCloses = emptyList(),
            fundingRate = 0.0,
            fearGreedIndex = null,
        )

        assertTrue(result.mayerDimension.isPartialSma)
        assertEquals(10, result.mayerDimension.score)
        assertEquals(10, result.mayerDimension.maxScore)
    }

    @Test
    fun `top zones follow the documented thresholds`() {
        assertEquals(
            "高危过热止盈区",
            TopScoreCalculator.classifyZone(70).label,
        )
        assertEquals(
            "右侧派发观察区",
            TopScoreCalculator.classifyZone(50).label,
        )
        assertEquals(
            "常规波动区",
            TopScoreCalculator.classifyZone(49).label,
        )
    }
}
