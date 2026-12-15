package com.cryptoradar.app.domain.engine

import com.cryptoradar.app.domain.model.CandlePoint
import com.cryptoradar.app.domain.model.S1PlusPersistedState
import com.cryptoradar.app.domain.model.SigmaEffBasis
import java.util.TimeZone
import kotlin.math.PI
import kotlin.math.sin
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class UnifiedTrendVolEngine2x2Test {

    private val day = 24L * 60L * 60L * 1_000L
    private val start = 200L * day

    private fun series(
        closes: List<Double>,
        withOhlc: Boolean = true,
        spread: Double = 0.02,
    ): List<CandlePoint> = closes.mapIndexed { index, close ->
        val open = if (index == 0) close else closes[index - 1]
        CandlePoint(
            timestampMillis = start + index * day,
            close = close,
            open = if (withOhlc) open else null,
            high = if (withOhlc) maxOf(open, close) * (1.0 + spread) else null,
            low = if (withOhlc) minOf(open, close) * (1.0 - spread) else null,
            volume = 100.0,
            isConfirmedClosed = true,
        )
    }

    private fun rising(count: Int, step: Double = 0.002, wiggle: Double = 0.02): List<Double> =
        (0 until count).map { i ->
            100.0 * (1.0 + step * i) * (1.0 + wiggle * sin(i * PI / 5.0 + 0.3))
        }

    private fun now(closes: List<Double>) = start + closes.size * day

    @Test
    fun invalidInputsNeverProduceAValidCap() {
        val good = rising(120)
        val bars = series(good)
        // Non-finite or non-positive close.
        assertNull(UnifiedTrendVolEngine.calculate("BTC", bars.toMutableList().also {
            it[10] = it[10].copy(close = Double.NaN)
        }, nowMillis = now(good)))
        assertNull(UnifiedTrendVolEngine.calculate("BTC", bars.toMutableList().also {
            it[10] = it[10].copy(close = -1.0)
        }, nowMillis = now(good)))
        // Out-of-order bars.
        val swapped = bars.toMutableList().also {
            val tmp = it[10]; it[10] = it[11]; it[11] = tmp
        }
        assertNull(UnifiedTrendVolEngine.calculate("BTC", swapped, nowMillis = now(good)))
        // Duplicate timestamps.
        assertNull(UnifiedTrendVolEngine.calculate("BTC", bars.toMutableList().also {
            it[12] = it[12].copy(timestampMillis = it[11].timestampMillis)
        }, nowMillis = now(good)))
        // Non-positive timestamps.
        assertNull(UnifiedTrendVolEngine.calculate("BTC", bars.toMutableList().also {
            it[0] = it[0].copy(timestampMillis = 0L)
        }, nowMillis = now(good)))
    }

    @Test
    fun sigmaBasisNeverClaimsHybridWhenOhlcIsMissing() {
        val closes = rising(150)
        val hybrid = requireNotNull(
            UnifiedTrendVolEngine.calculate("BTC", series(closes, withOhlc = true), nowMillis = now(closes)),
        ).cap
        assertEquals(SigmaEffBasis.HYBRID_RS20_EWMA14, hybrid.sigmaBasis)
        assertNotNull(hybrid.sigmaRs20)

        val fallback = requireNotNull(
            UnifiedTrendVolEngine.calculate("BTC", series(closes, withOhlc = false), nowMillis = now(closes)),
        ).cap
        assertEquals(SigmaEffBasis.RV30_WITH_EWMA14, fallback.sigmaBasis)
        assertNull(fallback.sigmaRs20)
        assertNotNull(fallback.sigmaEwma14)
        assertTrue(fallback.sigmaEff >= fallback.rv30)
        assertTrue(hybrid.engineVersion == UnifiedTrendVolEngine.ENGINE_VERSION)
        assertEquals(UnifiedTrendVolEngine.ENGINE_VERSION, hybrid.stateEngineVersion)
    }

    @Test
    fun unknownPersistedStateVersionIsIgnoredNotReinterpreted() {
        val closes = (0 until 220).map { i ->
            100.0 * (1.0 + 0.00012 * i) + 0.05 * sin(i * PI / 4.0)
        }
        val bars = series(closes)
        val base = requireNotNull(
            UnifiedTrendVolEngine.calculate("BTC", bars, nowMillis = now(closes)),
        ).cap
        assertTrue("fixture must be inside hysteresis band", base.inHysteresisBand)
        // A compatible 2.1 state is honoured.
        val compatible = requireNotNull(
            UnifiedTrendVolEngine.calculate(
                "BTC",
                bars,
                persistedState = S1PlusPersistedState(lastTrendUp = false, engineVersion = "S1_PLUS_V2_1"),
                nowMillis = now(closes),
            ),
        ).cap
        assertFalse(compatible.trendUp)
        // An unknown future version is ignored rather than interpreted with 2.2 rules.
        val future = requireNotNull(
            UnifiedTrendVolEngine.calculate(
                "BTC",
                bars,
                persistedState = S1PlusPersistedState(lastTrendUp = false, engineVersion = "S1_PLUS_V9"),
                nowMillis = now(closes),
            ),
        ).cap
        assertEquals(base.trendUp, future.trendUp)
    }

    @Test
    fun sameInputIsDeterministicAcrossRepeatedRuns() {
        val closes = rising(220)
        val bars = series(closes)
        val first = requireNotNull(
            UnifiedTrendVolEngine.calculate("ETH", bars, nowMillis = now(closes)),
        ).cap
        val second = requireNotNull(
            UnifiedTrendVolEngine.calculate("ETH", bars, nowMillis = now(closes)),
        ).cap
        assertEquals(first.targetWeight, second.targetWeight, 0.0)
        assertEquals(first.sigmaEff, second.sigmaEff, 0.0)
        assertEquals(first.trendUp, second.trendUp)
        assertEquals(first.sigmaBasis, second.sigmaBasis)
    }

    @Test
    fun utcDailyCalculationIsIndependentOfDeviceTimeZone() {
        val closes = rising(210)
        val bars = series(closes)
        val original = TimeZone.getDefault()
        try {
            TimeZone.setDefault(TimeZone.getTimeZone("Asia/Shanghai"))
            val shanghai = requireNotNull(
                UnifiedTrendVolEngine.calculate("BTC", bars, nowMillis = now(closes)),
            ).cap
            TimeZone.setDefault(TimeZone.getTimeZone("America/New_York"))
            val newYork = requireNotNull(
                UnifiedTrendVolEngine.calculate("BTC", bars, nowMillis = now(closes)),
            ).cap
            assertEquals(shanghai.targetWeight, newYork.targetWeight, 0.0)
            assertEquals(shanghai.sigmaEff, newYork.sigmaEff, 0.0)
        } finally {
            TimeZone.setDefault(original)
        }
    }

    @Test
    fun randomSeriesSatisfyWeightAndCeilingInvariants() {
        var rng = 123456789L
        fun nextDouble(): Double {
            rng = (rng * 1_103_515_245L + 12_345L) and 0x7fffffffL
            return rng.toDouble() / 0x7fffffffL
        }
        repeat(40) { round ->
            val count = 60 + (nextDouble() * 200).toInt()
            var price = 50.0 + nextDouble() * 100.0
            val closes = (0 until count).map {
                price *= 1.0 + (nextDouble() - 0.48) * 0.12
                price.coerceAtLeast(1.0)
            }
            val ceiling = listOf(0.10, 0.30, 0.40, 0.60)[round % 4]
            val cap = UnifiedTrendVolEngine.calculate(
                symbol = listOf("BTC", "ETH", "SOL", "DOGE")[round % 4],
                candles = series(closes),
                targetVol = ceiling,
                nowMillis = now(closes),
            )?.cap ?: return@repeat
            val budget = UnifiedTrendVolEngine.riskBudgetFor(
                listOf("BTC", "ETH", "SOL", "DOGE")[round % 4],
            )
            assertTrue("weight finite", cap.targetWeight.isFinite())
            assertTrue("weight in [0,1]", cap.targetWeight in 0.0..1.0)
            assertTrue("weight <= risk budget", cap.targetWeight <= budget + 1e-9)
            assertTrue("sigmaEff finite positive", cap.sigmaEff.isFinite() && cap.sigmaEff > 0.0)
            assertTrue(
                "weight <= volatility ratio",
                cap.targetWeight <= minOf(1.0, ceiling / cap.sigmaEff) + 1e-9,
            )
            if (cap.tailBrakeActive) assertTrue(cap.noAddAllowed)
        }
    }
}
