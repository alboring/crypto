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
        if (
            candle.open <= 0.0 ||
            !candle.open.isFinite() ||
            candle.low <= 0.0 ||
            !candle.low.isFinite() ||
            thresholdFraction <= 0.0
        ) {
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
