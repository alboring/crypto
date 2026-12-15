package com.cryptoradar.app.domain.engine

import com.cryptoradar.app.domain.model.MinuteCandle
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class FlashCrashDetectorTest {

    @Test
    fun `detects unconfirmed one minute lower wick above threshold`() {
        val alert = FlashCrashDetector.detect(
            symbol = "BTC",
            candle = candle(open = 100.0, low = 97.49, isConfirmed = false),
        )

        assertNotNull(alert)
        requireNotNull(alert)
        assertEquals("BTC", alert.symbol)
        assertEquals(100.0, alert.openPrice, 1e-9)
        assertEquals(97.49, alert.lowPrice, 1e-9)
        assertEquals(2.51, alert.dropPercent, 1e-9)
    }

    @Test
    fun `exactly two point five percent triggers and strictly lower does not trigger`() {
        val atThreshold = FlashCrashDetector.detect(
            symbol = "ETH",
            candle = candle(open = 100.0, low = 97.5),
        )
        val belowThreshold = FlashCrashDetector.detect(
            symbol = "ETH",
            candle = candle(open = 100.0, low = 97.51),
        )

        assertNotNull(atThreshold)
        assertEquals(2.5, requireNotNull(atThreshold).dropPercent, 1e-9)
        assertNull(belowThreshold)
    }

    @Test
    fun `recovered close still triggers when intraminute low exceeded threshold`() {
        val alert = FlashCrashDetector.detect(
            symbol = "SOL",
            candle = candle(open = 100.0, low = 96.0, close = 99.8),
        )

        assertNotNull(alert)
        assertEquals(4.0, requireNotNull(alert).dropPercent, 1e-9)
    }

    @Test
    fun `invalid prices and nonpositive thresholds are ignored`() {
        assertNull(FlashCrashDetector.detect("BTC", candle(open = 0.0, low = 90.0)))
        assertNull(FlashCrashDetector.detect("BTC", candle(open = 100.0, low = 0.0)))
        assertNull(
            FlashCrashDetector.detect(
                symbol = "BTC",
                candle = candle(open = 100.0, low = 90.0),
                thresholdFraction = 0.0,
            ),
        )
        assertNull(
            FlashCrashDetector.detect(
                symbol = "BTC",
                candle = candle(open = 100.0, low = 90.0),
                thresholdFraction = Double.NaN,
            ),
        )
        assertNull(
            FlashCrashDetector.detect(
                symbol = "BTC",
                candle = candle(open = 100.0, low = 90.0).copy(high = 95.0),
            ),
        )
    }

    private fun candle(
        open: Double,
        low: Double,
        close: Double = open,
        isConfirmed: Boolean = true,
    ) = MinuteCandle(
        timestampMillis = 1700000000000L,
        open = open,
        high = maxOf(open, close),
        low = low,
        close = close,
        isConfirmed = isConfirmed,
    )
}
