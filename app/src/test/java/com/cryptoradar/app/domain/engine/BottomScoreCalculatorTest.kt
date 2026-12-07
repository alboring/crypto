package com.cryptoradar.app.domain.engine

import com.cryptoradar.app.domain.model.BottomZone
import com.cryptoradar.app.domain.model.CandlePoint
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BottomScoreCalculatorTest {

    @Test
    fun `scoreMayerMultiple covers all tiers accurately`() {
        assertEquals(30, BottomScoreCalculator.scoreMayerMultiple(0.6499))
        assertEquals(20, BottomScoreCalculator.scoreMayerMultiple(0.65))
        assertEquals(20, BottomScoreCalculator.scoreMayerMultiple(0.7999))
        assertEquals(10, BottomScoreCalculator.scoreMayerMultiple(0.80))
        assertEquals(10, BottomScoreCalculator.scoreMayerMultiple(0.8999))
        assertEquals(0, BottomScoreCalculator.scoreMayerMultiple(0.90))
        assertEquals(0, BottomScoreCalculator.scoreMayerMultiple(1.25))
        assertEquals(0, BottomScoreCalculator.scoreMayerMultiple(null))
    }

    @Test
    fun `computeMayerDimension marks partial SMA when fewer than 200 daily candles exist`() {
        val closes = List(49) { 100.0 } + listOf(50.0)
        val detail = BottomScoreCalculator.computeMayerDimension(closes)

        val expectedSma = (49 * 100.0 + 50.0) / 50.0
        assertTrue(detail.isPartialSma)
        assertEquals(50, detail.smaPeriodUsed)
        assertEquals(expectedSma, detail.sma200!!, 1e-6)
        assertEquals(50.0 / expectedSma, detail.mayerMultiple!!, 1e-6)
        assertEquals(30, detail.score)
    }

    @Test
    fun `computeMayerDimension uses trailing 200 candles and sets isPartialSma false when 200 or more exist`() {
        // First 20 outliers should be ignored because trailing 200 candles are all 100.0 except the last (70.0).
        val closes = List(20) { 10000.0 } + List(199) { 100.0 } + listOf(70.0)
        val detail = BottomScoreCalculator.computeMayerDimension(closes)

        val expectedSma = (199 * 100.0 + 70.0) / 200.0
        assertFalse(detail.isPartialSma)
        assertEquals(200, detail.smaPeriodUsed)
        assertEquals(expectedSma, detail.sma200!!, 1e-6)
        assertEquals(70.0 / expectedSma, detail.mayerMultiple!!, 1e-6)
        assertEquals(20, detail.score)
    }

    @Test
    fun `calculateWilderRsi handles insufficient data, flat series, and oversold decline`() {
        assertNull(BottomScoreCalculator.calculateWilderRsi(List(14) { 100.0 }))

        val flat = List(20) { 100.0 }
        assertEquals(50.0, BottomScoreCalculator.calculateWilderRsi(flat)!!, 1e-6)

        // Strictly decreasing sequence produces RSI = 0.0
        val declining = (30 downTo 1).map { it.toDouble() }
        val decliningRsi = BottomScoreCalculator.calculateWilderRsi(declining)
        assertNotNull(decliningRsi)
        assertTrue(decliningRsi!! < 30.0)

        // Exact Wilder smoothing check:
        // 15 closes -> gains=3.34, losses=1.40 -> RSI = 3.34 / 4.74 * 100 = 70.464135021...
        // 16th close (46.00, loss=0.28) -> (3.34*13)/(3.34*13 + 1.40*13 + 0.28*14) * 100 = 43.42 / 65.54 * 100
        val textbook15 = listOf(
            44.34, 44.09, 44.15, 43.61, 44.33, 44.83, 45.10, 45.42,
            45.84, 46.08, 45.89, 46.03, 45.61, 46.28, 46.28,
        )
        assertEquals(3.34 / 4.74 * 100.0, BottomScoreCalculator.calculateWilderRsi(textbook15)!!, 1e-9)
        assertEquals(43.42 / 65.54 * 100.0, BottomScoreCalculator.calculateWilderRsi(textbook15 + 46.00)!!, 1e-9)
    }

    @Test
    fun `scoreDualWilderRsi awards 25 for dual oversold and 15 for daily-only oversold`() {
        assertEquals(25, BottomScoreCalculator.scoreDualWilderRsi(dailyRsi = 29.9, weeklyRsi = 37.9))
        assertEquals(15, BottomScoreCalculator.scoreDualWilderRsi(dailyRsi = 29.9, weeklyRsi = 38.0))
        assertEquals(15, BottomScoreCalculator.scoreDualWilderRsi(dailyRsi = 25.0, weeklyRsi = null))
        assertEquals(0, BottomScoreCalculator.scoreDualWilderRsi(dailyRsi = 30.0, weeklyRsi = 20.0))
        assertEquals(0, BottomScoreCalculator.scoreDualWilderRsi(dailyRsi = null, weeklyRsi = 20.0))
    }

    @Test
    fun `scoreFundingRate covers negative thresholds and zero fallback`() {
        assertEquals(25, BottomScoreCalculator.scoreFundingRate(-0.00031))
        assertEquals(15, BottomScoreCalculator.scoreFundingRate(-0.00030))
        assertEquals(15, BottomScoreCalculator.scoreFundingRate(-0.00011))
        assertEquals(5, BottomScoreCalculator.scoreFundingRate(-0.00010))
        assertEquals(5, BottomScoreCalculator.scoreFundingRate(-0.00005))
        assertEquals(0, BottomScoreCalculator.scoreFundingRate(0.0))
        assertEquals(0, BottomScoreCalculator.scoreFundingRate(0.0001))
    }

    @Test
    fun `scoreFearGreedIndex covers all buckets`() {
        assertEquals(0, BottomScoreCalculator.scoreFearGreedIndex(-1))
        assertEquals(20, BottomScoreCalculator.scoreFearGreedIndex(0))
        assertEquals(20, BottomScoreCalculator.scoreFearGreedIndex(12))
        assertEquals(12, BottomScoreCalculator.scoreFearGreedIndex(13))
        assertEquals(12, BottomScoreCalculator.scoreFearGreedIndex(20))
        assertEquals(5, BottomScoreCalculator.scoreFearGreedIndex(21))
        assertEquals(5, BottomScoreCalculator.scoreFearGreedIndex(30))
        assertEquals(0, BottomScoreCalculator.scoreFearGreedIndex(31))
        assertEquals(0, BottomScoreCalculator.scoreFearGreedIndex(101))
        assertEquals(0, BottomScoreCalculator.scoreFearGreedIndex(null))
    }

    @Test
    fun `calculate produces max 100 high-odds bottom resonance and sorts unsorted candles`() {
        // 200 daily candles descending from 100.0 down to 40.0 (newest is 40.0 -> Mayer < 0.65, RSI < 30)
        val sortedDaily = (0 until 200).map { day ->
            val close = if (day < 170) 100.0 else 100.0 - (day - 169) * 2.0
            CandlePoint(timestampMillis = (day + 1) * 86_400_000L, close = close)
        }
        // Reverse order intentionally to verify calculate() sorts ascending before computing
        val reverseDaily = sortedDaily.reversed()
        val reverseWeekly = (0 until 30).map { week ->
            CandlePoint(timestampMillis = (week + 1) * 604_800_000L, close = 100.0 - week * 1.8)
        }.reversed()

        val result = BottomScoreCalculator.calculate(
            symbol = "BTC",
            dailyCandles = reverseDaily,
            weeklyCandles = reverseWeekly,
            fundingRate = -0.0005, // -0.05% -> 25
            fearGreedIndex = 9, // <= 12 -> 20
            fearGreedClassification = "Extreme Fear",
        )

        assertEquals(100, result.totalScore)
        assertEquals(BottomZone.HIGH_ODDS_BOTTOM, result.zone)
        assertEquals("高赔率底部共振区", result.statusLabel)
        assertEquals(30, result.mayerDimension.score)
        assertEquals(25, result.rsiDimension.score)
        assertEquals(25, result.fundingDimension.score)
        assertEquals(20, result.fearGreedDimension.score)
        assertFalse(result.mayerDimension.isPartialSma)
    }

    @Test
    fun `classifyZone maps 75+, 50-74, and below 50 to expected Chinese labels`() {
        assertEquals("高赔率底部共振区", BottomScoreCalculator.classifyZone(75).label)
        assertEquals("左侧观察区", BottomScoreCalculator.classifyZone(74).label)
        assertEquals("左侧观察区", BottomScoreCalculator.classifyZone(50).label)
        assertEquals("常规波动区", BottomScoreCalculator.classifyZone(49).label)
    }
}
