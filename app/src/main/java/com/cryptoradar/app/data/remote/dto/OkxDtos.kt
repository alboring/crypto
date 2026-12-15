package com.cryptoradar.app.data.remote.dto

import com.cryptoradar.app.domain.model.CandlePoint
import kotlinx.serialization.Serializable

/**
 * Standard OKX v5 REST response wrapper.
 */
@Serializable
data class OkxEnvelopeDto<T>(
    val code: String = "",
    val msg: String = "",
    val data: List<T> = emptyList(),
)

/**
 * OKX v5 public perpetual funding rate item.
 */
@Serializable
data class OkxFundingRateItemDto(
    val instId: String = "",
    val fundingRate: String? = null,
    val nextFundingRate: String? = null,
    val fundingTime: String? = null,
    val nextFundingTime: String? = null,
    val ts: String? = null,
)

/** Public spot ticker row used for account asset valuation (App 2.3). */
@Serializable
data class OkxTickerDto(
    val instId: String = "",
    val last: String? = null,
    val ts: String? = null,
)

@Serializable
data class OkxInstrumentDto(
    val instId: String = "",
    val instType: String = "",
    val baseCcy: String = "",
    val quoteCcy: String = "",
    val state: String = "",
    val tickSz: String? = null,
    val lotSz: String? = null,
    val minSz: String? = null,
    val listTime: String? = null,
)

/**
 * Parses OKX reverse-chronological candle string matrices (`[ts, o, h, l, c, vol, ..., confirm]`)
 * into valid [CandlePoint] records sorted in ascending chronological order.
 */
object OkxCandleParser {
    private const val TIMESTAMP_INDEX = 0
    private const val OPEN_INDEX = 1
    private const val HIGH_INDEX = 2
    private const val LOW_INDEX = 3
    private const val CLOSE_INDEX = 4
    private const val VOLUME_INDEX = 5
    private const val CONFIRM_INDEX = 8

    fun parseAscending(rawRows: List<List<String>>): List<CandlePoint> {
        if (rawRows.isEmpty()) return emptyList()

        return rawRows
            .asSequence()
            .mapNotNull { row ->
                if (row.size <= CLOSE_INDEX) return@mapNotNull null
                val timestamp = parseTimestampMillis(row[TIMESTAMP_INDEX]) ?: return@mapNotNull null
                val close = row[CLOSE_INDEX].trim().toDoubleOrNull() ?: return@mapNotNull null
                if (!close.isFinite() || close <= 0.0) return@mapNotNull null
                val open = parsePositiveFinite(row.getOrNull(OPEN_INDEX))
                val high = parsePositiveFinite(row.getOrNull(HIGH_INDEX))
                val low = parsePositiveFinite(row.getOrNull(LOW_INDEX))
                val volume = row.getOrNull(VOLUME_INDEX)?.trim()?.toDoubleOrNull()
                    ?.takeIf { it.isFinite() && it >= 0.0 }
                val confirm = when (row.getOrNull(CONFIRM_INDEX)?.trim()) {
                    "1" -> true
                    "0" -> false
                    else -> null
                }
                CandlePoint(
                    timestampMillis = timestamp,
                    close = close,
                    open = open,
                    high = high,
                    low = low,
                    volume = volume,
                    isConfirmedClosed = confirm,
                )
            }
            .distinctBy { it.timestampMillis }
            .sortedBy { it.timestampMillis }
            .toList()
    }

    private fun parsePositiveFinite(raw: String?): Double? =
        raw?.trim()?.toDoubleOrNull()?.takeIf { it.isFinite() && it > 0.0 }

    private fun parseTimestampMillis(raw: String): Long? {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) return null
        trimmed.toLongOrNull()?.let { return it.takeIf { timestamp -> timestamp > 0L } }
        val value = trimmed.toDoubleOrNull()?.takeIf {
            it.isFinite() && it > 0.0 && it < Long.MAX_VALUE.toDouble() && it % 1.0 == 0.0
        } ?: return null
        return value.toLong()
    }
}
