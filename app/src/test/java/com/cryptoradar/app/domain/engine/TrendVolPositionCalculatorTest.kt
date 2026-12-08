package com.cryptoradar.app.domain.engine

import com.cryptoradar.app.domain.model.CandlePoint
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.sin

/**
 * S1_EMA reference position cap (App 0.6).
 *
 * The calculator is a pure function: it must never influence the score
 * calculators or the alert chain, and it must degrade to null instead of
 * guessing when the sample is too short.
 */
class TrendVolPositionCalculatorTest {

    private val day = 24L * 60L * 60L * 1000L
    private val start = 1_500_000_000_000L

    private fun candles(closes: List<Double>): List<CandlePoint> =
        closes.mapIndexed { index, close ->
            CandlePoint(timestampMillis = start + index * day, close = close)
        }

    /** Rising closes with a deterministic wiggle so the volatility is non-zero. */
    private fun rising(count: Int): List<Double> = (0 until count).map { index ->
        val trend = 1.0 + 0.01 * index
        val wiggle = 1.0 + 0.03 * sin(index * PI / 6.0)
        100.0 * trend * wiggle
    }

    /** Falling closes with the same wiggle. */
    private fun falling(count: Int): List<Double> = (0 until count).map { index ->
        val trend = 1.0 - 0.01 * index
        val wiggle = 1.0 + 0.03 * sin(index * PI / 6.0)
        100.0 * trend * wiggle
    }

    /** Every bar closed: now is one day after the last open timestamp. */
    private fun closedNow(count: Int): Long = start + count * day

    @Test
    fun risingTrendProducesACappedPosition() {
        val closes = rising(120)
        val cap = TrendVolPositionCalculator.calculate(
            candles = candles(closes),
            nowMillis = closedNow(closes.size),
        )
        assertNotNull(cap)
        requireNotNull(cap)
        assertTrue("EMA20 should lead EMA60 in an uptrend", cap.trendUp)
        assertTrue(cap.ema20 > cap.ema60)
        assertTrue("volatility target must be positive", cap.rv30 > 0.0)
        assertTrue("cap must stay within [0, 1]", cap.targetWeight in 0.0..1.0)
    }

    @Test
    fun volTargetScalesWithRealizedVolatility() {
        val closes = rising(120)
        val cap = TrendVolPositionCalculator.calculate(
            candles = candles(closes),
            nowMillis = closedNow(closes.size),
        )
        requireNotNull(cap)
        val expected = minOf(1.0, TrendVolPositionCalculator.TARGET_VOL / cap.rv30)
        assertEquals(expected, cap.targetWeight, 1e-12)
    }

    @Test
    fun fallingTrendForcesZeroPosition() {
        val closes = falling(120)
        val cap = TrendVolPositionCalculator.calculate(
            candles = candles(closes),
            nowMillis = closedNow(closes.size),
        )
        requireNotNull(cap)
        assertFalse("EMA20 should trail EMA60 in a downtrend", cap.trendUp)
        assertEquals(0.0, cap.targetWeight, 0.0)
        assertTrue(cap.rv30 > 0.0)
    }

    @Test
    fun fewerThanSixtyClosedBarsDegradeToNull() {
        val closes = rising(59)
        assertNull(
            TrendVolPositionCalculator.calculate(
                candles = candles(closes),
                nowMillis = closedNow(closes.size),
            ),
        )
    }

    @Test
    fun sixtyClosedBarsAreEnough() {
        val closes = rising(60)
        val cap = TrendVolPositionCalculator.calculate(
            candles = candles(closes),
            nowMillis = closedNow(closes.size),
        )
        assertNotNull(cap)
    }

    @Test
    fun theStillRunningBarIsIgnored() {
        val closes = rising(61)
        val all = candles(closes)
        // now is one day after the 60th bar: the 61st bar is still open.
        val now = start + 60 * day
        val withOpenBar = TrendVolPositionCalculator.calculate(all, nowMillis = now)
        val closedOnly = TrendVolPositionCalculator.calculate(all.take(60), nowMillis = now)
        requireNotNull(withOpenBar)
        requireNotNull(closedOnly)
        assertEquals(closedOnly.ema20, withOpenBar.ema20, 1e-12)
        assertEquals(closedOnly.ema60, withOpenBar.ema60, 1e-12)
        assertEquals(closedOnly.rv30, withOpenBar.rv30, 1e-12)
        assertEquals(closedOnly.targetWeight, withOpenBar.targetWeight, 1e-12)
    }

    @Test
    fun zeroVolatilityIsRejected() {
        val closes = List(90) { 100.0 }
        assertNull(
            TrendVolPositionCalculator.calculate(
                candles = candles(closes),
                nowMillis = closedNow(closes.size),
            ),
        )
    }

    @Test
    fun emptyInputDegradesToNull() {
        assertNull(TrendVolPositionCalculator.calculate(emptyList(), nowMillis = closedNow(1)))
    }
}
