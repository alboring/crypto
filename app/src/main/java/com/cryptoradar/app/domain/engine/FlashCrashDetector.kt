package com.cryptoradar.app.domain.engine

import com.cryptoradar.app.domain.model.FlashCrashAlert
import com.cryptoradar.app.domain.model.MinuteCandle

/** Detects a real-time lower wick within one 1m candle, including before candle close. */
object FlashCrashDetector {
    const val DEFAULT_THRESHOLD_FRACTION: Double = 0.025

    fun detect(
        symbol: String,
        candle: MinuteCandle,
        thresholdFraction: Double = DEFAULT_THRESHOLD_FRACTION,
    ): FlashCrashAlert? {
        val prices = listOf(candle.open, candle.high, candle.low, candle.close)
        if (candle.timestampMillis <= 0L || prices.any { !it.isFinite() || it <= 0.0 }) return null
        if (candle.high < maxOf(candle.open, candle.low, candle.close) ||
            candle.low > minOf(candle.open, candle.high, candle.close)
        ) return null
        if (!thresholdFraction.isFinite() || thresholdFraction <= 0.0) {
            return null
        }

        val dropFraction = (candle.open - candle.low) / candle.open
        if (dropFraction < thresholdFraction) return null

        return FlashCrashAlert(
            symbol = symbol,
            candleTimestampMillis = candle.timestampMillis,
            openPrice = candle.open,
            lowPrice = candle.low,
            dropPercent = dropFraction * 100.0,
        )
    }
}
