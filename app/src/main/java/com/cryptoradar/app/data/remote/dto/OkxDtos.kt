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
    val ts: String? = null,
)

@Serializable
data class OkxInstrumentDto(
    val instId: String = "",
    val instType: String = "",
    val baseCcy: String = "",
    val quoteCcy: String = "",
    val state: String = "",
)

/**
 * Parses OKX reverse-chronological candle string matrices (`[ts, o, h, l, c, ...]`)
 * into valid [CandlePoint] records sorted in ascending chronological order.
 */
object OkxCandleParser {
    private const val TIMESTAMP_INDEX = 0
    private const val CLOSE_INDEX = 4

    fun parseAscending(rawRows: List<List<String>>): List<CandlePoint> {
        if (rawRows.isEmpty()) return emptyList()

        return rawRows
            .asSequence()
            .mapNotNull { row ->
                if (row.size <= CLOSE_INDEX) return@mapNotNull null
                val timestamp = parseTimestampMillis(row[TIMESTAMP_INDEX]) ?: return@mapNotNull null
                val close = row[CLOSE_INDEX].trim().toDoubleOrNull() ?: return@mapNotNull null
                if (!close.isFinite() || close <= 0.0) return@mapNotNull null
                CandlePoint(timestampMillis = timestamp, close = close)
            }
            .distinctBy { it.timestampMillis }
            .sortedBy { it.timestampMillis }
            .toList()
    }

    private fun parseTimestampMillis(raw: String): Long? {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) return null
        return trimmed.toLongOrNull() ?: trimmed.toDoubleOrNull()?.toLong()
    }
}
