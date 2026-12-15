package com.cryptoradar.app.domain.engine

import com.cryptoradar.app.domain.model.CandlePoint
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PitMarketNormalizerTest {

    private val hour = 3_600_000L
    private val day = 24L * hour

    @Test
    fun fundingIsAnnualizedByActualSettlementInterval() {
        val eightHour = PitMarketNormalizer.normalizeFunding(
            periodRate = 0.0001,
            fundingTimeMillis = 10 * hour,
            nextFundingTimeMillis = 18 * hour,
            isFallbackZero = false,
        )
        assertEquals(8, eightHour.intervalHours)
        assertEquals(0.1095, eightHour.annualizedRate, 1e-12)

        val oneHour = PitMarketNormalizer.normalizeFunding(
            periodRate = 0.0001,
            fundingTimeMillis = 10 * hour,
            nextFundingTimeMillis = 11 * hour,
            isFallbackZero = false,
        )
        assertEquals(1, oneHour.intervalHours)
        assertEquals(0.8760, oneHour.annualizedRate, 1e-12)

        val twoHour = PitMarketNormalizer.normalizeFunding(
            periodRate = -0.0002,
            fundingTimeMillis = 10 * hour,
            nextFundingTimeMillis = 12 * hour,
            isFallbackZero = false,
        )
        assertEquals(2, twoHour.intervalHours)
        assertEquals(-0.0002 * 12 * 365, twoHour.annualizedRate, 1e-12)
    }

    @Test
    fun missingFundingIntervalFallsBackToEightHoursAndFallbackZeroStaysZero() {
        val noTimestamps = PitMarketNormalizer.normalizeFunding(
            periodRate = 0.0003,
            fundingTimeMillis = null,
            nextFundingTimeMillis = null,
            isFallbackZero = false,
        )
        assertEquals(8, noTimestamps.intervalHours)
        assertEquals(0.0003 * 3 * 365, noTimestamps.annualizedRate, 1e-12)

        val fallback = PitMarketNormalizer.normalizeFunding(
            periodRate = 0.0,
            fundingTimeMillis = 10 * hour,
            nextFundingTimeMillis = 11 * hour,
            isFallbackZero = true,
        )
        assertTrue(fallback.isFallbackZero)
        assertEquals(0.0, fallback.annualizedRate, 1e-12)
        assertEquals(0.0, fallback.periodRate, 1e-12)
    }

    @Test
    fun closedUtcBarsFilterUnconfirmedAndFutureBars() {
        val base = 300 * day
        val bars = listOf(
            CandlePoint(timestampMillis = base, close = 100.0, isConfirmedClosed = true),
            CandlePoint(timestampMillis = base + day, close = 101.0, isConfirmedClosed = false),
            CandlePoint(timestampMillis = base + 2 * day, close = 102.0, isConfirmedClosed = true),
            CandlePoint(timestampMillis = base + 2 * day, close = 999.0, isConfirmedClosed = true), // dup
            CandlePoint(timestampMillis = base + 3 * day, close = 103.0, isConfirmedClosed = true), // not closed yet
        )
        // Evaluate just after the 3rd bar closed + 1h, so bar at base+3day is still open.
        val now = base + 3 * day + hour
        val filtered = PitMarketNormalizer.filterClosedDailyBars(bars, now)
        assertEquals(listOf(base, base + 2 * day), filtered.map { it.timestampMillis })
        // Bar whose open timestamp + day == now counts as closed.
        val inclusive = PitMarketNormalizer.filterClosedDailyBars(bars, base + 3 * day)
        assertEquals(2, inclusive.size)
    }

    @Test
    fun utcAlignmentCheckRejectsUtc8ShiftedDailyBars() {
        assertTrue(
            PitMarketNormalizer.areDailyBarsUtcAligned(
                listOf(CandlePoint(timestampMillis = 200 * day, close = 1.0)),
            ),
        )
        // 16:00 UTC is UTC+8 midnight, the classic OKX 1D misalignment.
        assertFalse(
            PitMarketNormalizer.areDailyBarsUtcAligned(
                listOf(CandlePoint(timestampMillis = 200 * day + 16 * hour, close = 1.0)),
            ),
        )
    }

    @Test
    fun instrumentMetaSanitizesPrecisionSteps() {
        val meta = PitMarketNormalizer.buildInstrumentMeta(
            instId = "SOL-USDT",
            symbol = "SOL",
            tickSz = "0.0100",
            lotSz = "0.1",
            minSz = "-1",
            listTime = "1601424000000",
        )
        assertEquals("0.01", meta.tickSz)
        assertEquals("0.1", meta.lotSz)
        assertEquals(null, meta.minSz)
        assertEquals(1601424000000L, meta.listTimeMillis)
        assertEquals(
            com.cryptoradar.app.domain.model.AssetLiquidityTier.TIER_2_MAJOR,
            PitMarketNormalizer.inferLiquidityTier("SOL-USDT"),
        )
    }
}
