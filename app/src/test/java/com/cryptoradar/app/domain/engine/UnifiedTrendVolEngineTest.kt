package com.cryptoradar.app.domain.engine

import com.cryptoradar.app.domain.model.CandlePoint
import com.cryptoradar.app.domain.model.CapBindReason
import com.cryptoradar.app.domain.model.S1PlusPersistedState
import kotlin.math.PI
import kotlin.math.ln
import kotlin.math.sin
import kotlin.math.sqrt
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * App 2.1 S1+ unified trend/volatility reference engine.
 *
 * Covers the Deep Evaluation P0/P1 corrections:
 *  - sigmaEff formula has no absorbed volFloor,
 *  - RS20 is unbiased (no per-day clipping),
 *  - hysteresis state is honoured,
 *  - 200D macro filter halves exposure below SMA200,
 *  - targetVol is a ceiling (`min(1, ceiling/sigma)` only shrinks),
 *  - tail brake triggers only on downside <= -3 lagged sigma, lasts exactly 48h and
 *    never liquidates (cap is kept, `noAddAllowed` is set).
 */
class UnifiedTrendVolEngineTest {

    private val day = 24L * 60L * 60L * 1000L
    private val start = 200L * day

    private fun bars(
        closes: List<Double>,
        spreads: List<Double>? = null,
    ): List<CandlePoint> = closes.mapIndexed { index, close ->
        val prev = if (index == 0) close else closes[index - 1]
        val wick = spreads?.getOrNull(index) ?: 0.02
        val open = prev
        val high = maxOf(open, close) * (1.0 + wick)
        val low = minOf(open, close) * (1.0 - wick)
        CandlePoint(
            timestampMillis = start + index * day,
            close = close,
            open = open,
            high = high,
            low = low,
            volume = 1000.0,
            isConfirmedClosed = true,
        )
    }

    private fun now(closes: List<Double>): Long = start + closes.size * day

    private fun rising(count: Int, step: Double = 0.004, wiggle: Double = 0.02): List<Double> =
        (0 until count).map { i ->
            100.0 * (1.0 + step * i) * (1.0 + wiggle * sin(i * PI / 5.0))
        }

    @Test
    fun risingMarketProducesBoundedReferenceCap() {
        val closes = rising(250)
        val output = UnifiedTrendVolEngine.calculate(
            symbol = "BTC",
            candles = bars(closes),
            nowMillis = now(closes),
        )
        assertNotNull(output)
        val cap = output!!.cap
        assertTrue(cap.trendUp)
        assertEquals(UnifiedTrendVolEngine.ENGINE_VERSION, cap.engineVersion)
        assertEquals(0.40, cap.targetVolUsed, 1e-12)
        assertTrue(cap.sigmaEff > 0.0)
        assertTrue(cap.targetWeight in 0.0..0.45)
        assertEquals(0.45, cap.riskBudgetApplied, 1e-12)
        assertTrue(cap.macroSma200 != null)
        assertEquals(1.0, cap.macroFactor, 1e-12)
        assertEquals(closes.size, cap.closedBarsUsed)
        assertFalse(cap.tailBrakeActive)
        assertFalse(cap.noAddAllowed)
    }

    @Test
    fun targetVolIsACeilingThatOnlyShrinksExposure() {
        val closes = rising(250, wiggle = 0.03)
        val low = requireNotNull(
            UnifiedTrendVolEngine.calculate(
                symbol = "ETH",
                candles = bars(closes),
                targetVol = 0.10,
                nowMillis = now(closes),
            ),
        ).cap
        val normal = requireNotNull(
            UnifiedTrendVolEngine.calculate(
                symbol = "ETH",
                candles = bars(closes),
                targetVol = 0.60,
                nowMillis = now(closes),
            ),
        ).cap
        // Lower ceiling must shrink (never lever up) the reference weight.
        assertTrue(low.targetWeight < normal.targetWeight)
        assertTrue(low.sigmaEff > 0.10)
        assertEquals(minOf(0.35, 0.10 / low.sigmaEff), low.targetWeight, 1e-9)
        assertEquals(CapBindReason.VOL_CEILING, low.capBindReason)
        // A ceiling above the realized vol cannot push the weight above the risk budget.
        assertTrue(normal.targetWeight <= 0.35 + 1e-12)
    }

    @Test
    fun riskBudgetCapsWeightWhenVolCeilingIsNotBinding() {
        val closes = rising(250, step = 0.001, wiggle = 0.002)
        val output = UnifiedTrendVolEngine.calculate(
            symbol = "SOL",
            candles = bars(closes),
            nowMillis = now(closes),
        )
        val cap = requireNotNull(output).cap
        assertTrue(cap.trendUp)
        assertTrue("low vol should make vol ratio 1.0", cap.sigmaEff < 0.40)
        assertEquals(0.20, cap.targetWeight, 1e-9)
        assertEquals(CapBindReason.RISK_BUDGET_CAP, cap.capBindReason)
        // custom alt gets the default 10% budget
        val custom = requireNotNull(
            UnifiedTrendVolEngine.calculate(
                symbol = "DOGE",
                candles = bars(closes),
                nowMillis = now(closes),
            ),
        ).cap
        assertEquals(0.10, custom.targetWeight, 1e-9)
    }

    @Test
    fun hysteresisBandUsesPersistedPreviousState() {
        // Gentle uptrend: EMA20-EMA60 spread stays well inside +/-0.5%.
        val closes = (0 until 220).map { i -> 100.0 * (1.0 + 0.00012 * i) + 0.05 * sin(i * PI / 4.0) }
        val base = requireNotNull(
            UnifiedTrendVolEngine.calculate(
                symbol = "BTC",
                candles = bars(closes),
                nowMillis = now(closes),
            ),
        ).cap
        assertTrue("fixture must land inside the hysteresis band", base.inHysteresisBand)
        val persistedUp = UnifiedTrendVolEngine.calculate(
            symbol = "BTC",
            candles = bars(closes),
            persistedState = S1PlusPersistedState(lastTrendUp = true),
            nowMillis = now(closes),
        )!!.cap
        val persistedDown = UnifiedTrendVolEngine.calculate(
            symbol = "BTC",
            candles = bars(closes),
            persistedState = S1PlusPersistedState(lastTrendUp = false),
            nowMillis = now(closes),
        )!!.cap
        assertTrue(persistedUp.trendUp)
        assertFalse(persistedDown.trendUp)
        assertEquals(0.0, persistedDown.targetWeight, 1e-12)
    }

    @Test
    fun shortHistoryBetween60And199BarsHalvesTrendMultiplier() {
        val closes = rising(150)
        val output = UnifiedTrendVolEngine.calculate(
            symbol = "BTC",
            candles = bars(closes),
            nowMillis = now(closes),
        )
        val cap = requireNotNull(output).cap
        assertTrue(cap.trendUp)
        assertNull("no 200D SMA is formed below 200 closed bars", cap.macroSma200)
        assertEquals(150, cap.closedBarsUsed)
        assertEquals(0.5, cap.macroFactor, 1e-12)
        assertEquals(CapBindReason.TREND_HALF_BELOW_MACRO, cap.capBindReason)
        assertEquals(minOf(0.45, 0.5 * minOf(1.0, 0.40 / cap.sigmaEff)), cap.targetWeight, 1e-9)
    }

    @Test
    fun fewerThanSixtyClosedBarsReturnsNull() {
        val closes = rising(59)
        assertNull(
            UnifiedTrendVolEngine.calculate(
                symbol = "BTC",
                candles = bars(closes),
                nowMillis = now(closes),
            ),
        )
    }

    @Test
    fun unclosedLastBarIsIgnored() {
        val closes = rising(250)
        // Evaluate 1 hour after the last bar opened: that bar is not closed yet.
        val nowMillis = start + (closes.size - 1) * day + 3_600_000L
        val output = UnifiedTrendVolEngine.calculate(
            symbol = "BTC",
            candles = bars(closes),
            nowMillis = nowMillis,
        )
        assertEquals(249, requireNotNull(output).cap.closedBarsUsed)
    }

    @Test
    fun laggedThreeSigmaDownsideShockActivatesBrakeWithoutLiquidating() {
        val base = rising(249, step = 0.002, wiggle = 0.01)
        // Add a -12% crash day far beyond -3 lagged daily sigma.
        val closes = base + (base.last() * 0.88)
        val series = bars(closes)
        val shockBar = series.last()
        val shockCloseTime = shockBar.timestampMillis + day
        val cap = requireNotNull(
            UnifiedTrendVolEngine.calculate(
                symbol = "BTC",
                candles = series,
                nowMillis = shockCloseTime + 3_600_000L,
            ),
        ).cap
        assertTrue(cap.tailBrakeActive)
        assertTrue(cap.noAddAllowed)
        assertTrue("tail brake must never zero the reference cap", cap.targetWeight > 0.0)
        assertEquals(shockCloseTime + 2 * day, cap.tailBrakeUntilMillis)

        // Exactly 48h after the shock bar close: brake has expired.
        val expired = requireNotNull(
            UnifiedTrendVolEngine.calculate(
                symbol = "BTC",
                candles = series,
                nowMillis = shockCloseTime + 2 * day,
            ),
        ).cap
        assertFalse(expired.tailBrakeActive)
        assertFalse(expired.noAddAllowed)
        assertNull(expired.tailBrakeUntilMillis)
    }

    @Test
    fun largeUpMoveDoesNotTriggerDownsideBrake() {
        val base = rising(249, step = 0.002, wiggle = 0.01)
        val closes = base + (base.last() * 1.15)
        val series = bars(closes)
        val shockCloseTime = series.last().timestampMillis + day
        val cap = requireNotNull(
            UnifiedTrendVolEngine.calculate(
                symbol = "BTC",
                candles = series,
                nowMillis = shockCloseTime + 3_600_000L,
            ),
        ).cap
        assertFalse(cap.tailBrakeActive)
    }

    @Test
    fun persistedBrakeKeepsBlockingAddsUntilExpiry() {
        val closes = rising(200)
        val until = now(closes) + 12 * 3_600_000L
        val cap = requireNotNull(
            UnifiedTrendVolEngine.calculate(
                symbol = "BTC",
                candles = bars(closes),
                persistedState = S1PlusPersistedState(lastTrendUp = true, tailBrakeUntilMillis = until),
                nowMillis = now(closes),
            ),
        ).cap
        assertTrue(cap.tailBrakeActive)
        assertEquals(until, cap.tailBrakeUntilMillis)
        assertTrue(cap.targetWeight > 0.0)
    }

    @Test
    fun rogersSatchellDoesNotClipNegativeDailyTerms() {
        val closes = rising(200, step = -0.0005, wiggle = 0.03)
        val series = bars(closes, spreads = List(closes.size) { 0.08 })
        val slice = series.takeLast(20)
        val expectedSum = slice.sumOf { bar ->
            val o = bar.open!!
            val h = bar.high!!
            val l = bar.low!!
            val c = bar.close
            ln(h / c) * ln(h / o) + ln(l / c) * ln(l / o)
        }
        val expected = sqrt((expectedSum / 20.0) * 365.0)
        val actual = UnifiedTrendVolEngine.annualizedRogersSatchellVolatility(slice)
        assertEquals(expected, requireNotNull(actual), 1e-9)
        // With wide wicks the average is positive even if some daily terms are negative.
        assertEquals(expected, actual, 1e-12)
    }

    @Test
    fun sanitizeTargetVolCeilingSnapsToSupportedValues() {
        assertEquals(0.40, UnifiedTrendVolEngine.sanitizeTargetVolCeiling(0.39), 1e-12)
        assertEquals(0.10, UnifiedTrendVolEngine.sanitizeTargetVolCeiling(0.0), 1e-12)
        assertEquals(0.30, UnifiedTrendVolEngine.sanitizeTargetVolCeiling(0.29), 1e-12)
        assertEquals(0.40, UnifiedTrendVolEngine.sanitizeTargetVolCeiling(Double.NaN), 1e-12)
    }
}
