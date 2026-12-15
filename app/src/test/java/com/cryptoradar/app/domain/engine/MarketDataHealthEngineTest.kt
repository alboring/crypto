package com.cryptoradar.app.domain.engine

import com.cryptoradar.app.domain.model.AssetLiquidityTier
import com.cryptoradar.app.domain.model.CandlePoint
import com.cryptoradar.app.domain.model.DataQualityReason
import com.cryptoradar.app.domain.model.DataQualityStatus
import com.cryptoradar.app.domain.model.InstrumentMeta
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MarketDataHealthEngineTest {

    private val day = 24L * 60L * 60L * 1_000L
    private val start = 10_000L * day
    private val now = start + 260L * day

    private fun bars(count: Int, close: Double = 100.0): List<CandlePoint> =
        (0 until count).map { i ->
            CandlePoint(
                timestampMillis = start + i * day,
                close = close + i * 0.1,
                open = close + i * 0.1 - 0.05,
                high = close + i * 0.1 + 0.5,
                low = close + i * 0.1 - 0.5,
                volume = 1.0,
                isConfirmedClosed = true,
            )
        }

    @Test
    fun priceFreshnessBoundaryIs45Seconds() {
        assertEquals(
            DataQualityStatus.HEALTHY,
            MarketDataHealthEngine.assessPrice(100.0, now - 45_000L, now).status,
        )
        assertEquals(
            DataQualityStatus.STALE,
            MarketDataHealthEngine.assessPrice(100.0, now - 45_001L, now).status,
        )
        assertTrue(
            MarketDataHealthEngine.assessPrice(100.0, now - 45_001L, now)
                .reasons.contains(DataQualityReason.PRICE_STALE),
        )
        assertEquals(
            DataQualityStatus.INVALID,
            MarketDataHealthEngine.assessPrice(Double.NaN, now, now).status,
        )
        assertEquals(
            DataQualityStatus.INVALID,
            MarketDataHealthEngine.assessPrice(0.0, now, now).status,
        )
        assertEquals(
            DataQualityStatus.INVALID,
            MarketDataHealthEngine.assessPrice(100.0, now + 120_000L, now).status,
        )
        assertEquals(
            DataQualityStatus.UNAVAILABLE,
            MarketDataHealthEngine.assessPrice(null, now, now).status,
        )
    }

    @Test
    fun closedUtcCandlesDisclosePartialGapsAndDuplicates() {
        val good = MarketDataHealthEngine.assessDailyCandles(bars(250), now)
        assertEquals(DataQualityStatus.HEALTHY, good.status)
        assertEquals(250, good.closedCount)
        assertTrue(good.isUsableForSizing)

        val short = MarketDataHealthEngine.assessDailyCandles(bars(45), now)
        assertEquals(DataQualityStatus.DEGRADED, short.status)
        assertTrue(short.reasons.contains(DataQualityReason.CANDLE_INSUFFICIENT_FOR_SIZING))
        assertFalse(short.isUsableForSizing)
        assertTrue(short.isUsableForScoring)

        val gap = bars(250).filterIndexed { i, _ -> i != 100 }
        val gapResult = MarketDataHealthEngine.assessDailyCandles(gap, now)
        assertEquals(1, gapResult.gapCount)
        assertTrue(gapResult.reasons.contains(DataQualityReason.CANDLE_GAP))

        val dup = bars(250) + bars(250).take(1)
        assertTrue(
            MarketDataHealthEngine.assessDailyCandles(dup, now)
                .reasons.contains(DataQualityReason.CANDLE_DUPLICATE),
        )

        val misaligned = bars(250).map { it.copy(timestampMillis = it.timestampMillis + 16 * 3_600_000L) }
        assertTrue(
            MarketDataHealthEngine.assessDailyCandles(misaligned, now)
                .reasons.contains(DataQualityReason.CANDLE_MISALIGNED_UTC),
        )

        val badOhlc = bars(250).toMutableList().also { it[10] = it[10].copy(high = 1.0, low = 200.0) }
        assertTrue(
            MarketDataHealthEngine.assessDailyCandles(badOhlc, now)
                .reasons.contains(DataQualityReason.CANDLE_INVALID_OHLC),
        )
    }

    @Test
    fun unclosedOnlyBarsAreInvalid() {
        val futureBars = (0 until 70).map { i ->
            CandlePoint(
                timestampMillis = now - 1_000L + i * day,
                close = 100.0 + i,
                open = 99.0 + i,
                high = 102.0 + i,
                low = 98.0 + i,
                isConfirmedClosed = true,
            )
        }
        val result = MarketDataHealthEngine.assessDailyCandles(futureBars, now)
        assertFalse(result.isUsableForScoring)
        assertTrue(result.reasons.contains(DataQualityReason.CANDLE_UNCLOSED_ONLY))
    }

    @Test
    fun fundingMissingIsDegradedNotRealZero() {
        val fallback = MarketDataHealthEngine.assessFunding(0.0, true, 8, null)
        assertEquals(DataQualityStatus.DEGRADED, fallback.status)
        assertTrue(fallback.reasons.contains(DataQualityReason.FUNDING_FALLBACK_ZERO))
        assertTrue(fallback.missingFields.contains("funding_rate"))

        val realZero = MarketDataHealthEngine.assessFunding(0.0, false, 8, 0.0)
        assertEquals(DataQualityStatus.HEALTHY, realZero.status)
        assertTrue(realZero.reasons.isEmpty())
    }

    @Test
    fun fearGreedTimestampAndBtcOnlyDisclosure() {
        val healthy = MarketDataHealthEngine.assessFearGreed(20, now - day, now)
        assertEquals(DataQualityStatus.HEALTHY, healthy.status)
        assertTrue(healthy.reasons.contains(DataQualityReason.FNG_BTC_ONLY))
        assertEquals(
            DataQualityStatus.STALE,
            MarketDataHealthEngine.assessFearGreed(20, now - 5 * day, now).status,
        )
        assertEquals(
            DataQualityStatus.UNAVAILABLE,
            MarketDataHealthEngine.assessFearGreed(null, null, now).status,
        )
    }

    @Test
    fun instrumentMetaMissingMarksCostEstimateIncomplete() {
        val missing = MarketDataHealthEngine.assessInstrument(null)
        assertEquals(DataQualityStatus.DEGRADED, missing.status)
        assertTrue(missing.reasons.contains(DataQualityReason.META_MISSING))

        val partial = MarketDataHealthEngine.assessInstrument(
            InstrumentMeta("BTC-USDT", "BTC", "0.1", null, "0.001", null, AssetLiquidityTier.TIER_1_CORE),
        )
        assertEquals(DataQualityStatus.DEGRADED, partial.status)
        assertTrue(partial.reasons.contains(DataQualityReason.META_PARTIAL))

        val full = MarketDataHealthEngine.assessInstrument(
            InstrumentMeta("BTC-USDT", "BTC", "0.1", "0.0001", "0.001", null, AssetLiquidityTier.TIER_1_CORE),
        )
        assertEquals(DataQualityStatus.HEALTHY, full.status)
    }

    @Test
    fun stalePriceBlocksNewSizingButScoringStaysAvailable() {
        val quality = MarketDataHealthEngine.assessSymbol(
            symbol = "BTC",
            latestPrice = 50_000.0,
            priceTimestampMillis = now - 60_000L,
            nowMillis = now,
            dailyCandles = bars(250),
            fundingRate = 0.0,
            isFundingFallbackZero = true,
            fundingIntervalHours = 8,
            annualizedFundingRate = 0.0,
            fearGreedValue = 20,
            fearGreedTimestampMillis = now - day,
            instrumentMeta = null,
        )
        assertEquals(DataQualityStatus.STALE, quality.status)
        assertFalse(quality.isUsableForSizing)
        assertTrue(quality.isUsableForScoring)
        assertTrue(quality.reasonCodes.contains(DataQualityReason.PRICE_STALE))
        assertTrue(quality.reasonCodes.contains(DataQualityReason.FUNDING_FALLBACK_ZERO))
    }

    @Test
    fun fetchFailurePreservesLastStateAndMarksUnavailable() {
        val previous = MarketDataHealthEngine.assessSymbol(
            symbol = "BTC",
            latestPrice = 50_000.0,
            priceTimestampMillis = now,
            nowMillis = now,
            dailyCandles = bars(250),
            fundingRate = 0.0001,
            isFundingFallbackZero = false,
            fundingIntervalHours = 8,
            annualizedFundingRate = 0.1,
            fearGreedValue = 20,
            fearGreedTimestampMillis = now - day,
            instrumentMeta = InstrumentMeta(
                "BTC-USDT", "BTC", "0.1", "0.0001", "0.001", null,
                AssetLiquidityTier.TIER_1_CORE,
            ),
        )
        val failed = MarketDataHealthEngine.markFetchFailed(previous, now + 1000L)
        assertEquals(DataQualityStatus.UNAVAILABLE, failed.status)
        assertFalse(failed.isUsableForSizing)
        assertTrue(failed.reasonCodes.contains(DataQualityReason.FETCH_FAILED))
    }
}
