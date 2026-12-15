package com.cryptoradar.app.domain.model

/**
 * Chronological OHLCV sample parsed from OKX market candle arrays.
 *
 * @property timestampMillis Candle open timestamp in epoch milliseconds (OKX field index 0).
 * @property close Candle close price (OKX field index 4).
 * @property open Optional open price (OKX field index 1).
 * @property high Optional high price (OKX field index 2).
 * @property low Optional low price (OKX field index 3).
 * @property volume Optional base-asset volume (OKX field index 5).
 * @property isConfirmedClosed Optional OKX confirm flag (`true` when index 8 == `"1"`, `false` when `"0"`).
 */
data class CandlePoint(
    val timestampMillis: Long,
    val close: Double,
    val open: Double? = null,
    val high: Double? = null,
    val low: Double? = null,
    val volume: Double? = null,
    val isConfirmedClosed: Boolean? = null,
) {
    /** True when full positive OHLC bounds are present and consistent. */
    fun hasValidOhlc(): Boolean {
        val o = open ?: return false
        val h = high ?: return false
        val l = low ?: return false
        return o.isFinite() && h.isFinite() && l.isFinite() && close.isFinite() &&
            o > 0.0 && l > 0.0 && h >= maxOf(o, close) && l <= minOf(o, close)
    }
}
