package com.cryptoradar.app.domain.model

/**
 * Chronological close sample parsed from OKX market candle arrays.
 *
 * @property timestampMillis Candle open timestamp in epoch milliseconds (OKX field index 0).
 * @property close Candle close price (OKX field index 4).
 */
data class CandlePoint(
    val timestampMillis: Long,
    val close: Double,
)
