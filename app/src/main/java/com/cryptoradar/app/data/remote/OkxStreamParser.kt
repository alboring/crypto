package com.cryptoradar.app.data.remote

import com.cryptoradar.app.data.local.SettingsSanitizer
import com.cryptoradar.app.domain.model.MinuteCandle
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put

sealed interface OkxStreamEvent {
    data class Ticker(
        val symbol: String,
        val lastPrice: Double,
        val open24h: Double,
        val timestampMillis: Long,
    ) : OkxStreamEvent

    data class FundingRate(
        val symbol: String,
        val rate: Double,
        val timestampMillis: Long,
    ) : OkxStreamEvent

    data class Candle1m(
        val symbol: String,
        val candle: MinuteCandle,
    ) : OkxStreamEvent

    /**
     * OKX rejected part or all of the subscription batch (for example `code=60012` when an
     * `instId` has no perpetual contract, or `60013` when the batch exceeds limits).
     * Previously these frames were silently dropped, leaving the UI showing "实时" with frozen data.
     */
    data class SubscriptionError(
        val code: String,
        val message: String,
    ) : OkxStreamEvent
}

object OkxSubscriptionFactory {
    fun build(symbols: List<String>): String {
        val normalizedSymbols = SettingsSanitizer.normalizeSymbols(symbols)
        return buildJsonObject {
            put("op", "subscribe")
            put(
                "args",
                buildJsonArray {
                    normalizedSymbols.forEach { symbol ->
                        addSubscription(channel = "tickers", instId = "$symbol-USDT")
                        addSubscription(channel = "funding-rate", instId = "$symbol-USDT-SWAP")
                        addSubscription(channel = "candle1m", instId = "$symbol-USDT")
                    }
                },
            )
        }.toString()
    }

    private fun kotlinx.serialization.json.JsonArrayBuilder.addSubscription(
        channel: String,
        instId: String,
    ) {
        add(
            buildJsonObject {
                put("channel", channel)
                put("instId", instId)
            },
        )
    }
}

class OkxStreamParser(
    private val json: Json = Json { ignoreUnknownKeys = true; isLenient = true },
) {
    fun parse(text: String): List<OkxStreamEvent> {
        if (text.equals("pong", ignoreCase = true) || text.isBlank()) return emptyList()
        val root = try {
            json.parseToJsonElement(text) as? JsonObject
        } catch (_: Exception) {
            null
        } ?: return emptyList()

        // OKX control frames carry `event` instead of `arg`. Surface rejections instead of dropping them.
        val eventType = root["event"].stringValue()
        if (eventType != null) {
            return if (eventType.equals("error", ignoreCase = true)) {
                listOf(
                    OkxStreamEvent.SubscriptionError(
                        code = root["code"].stringValue().orEmpty(),
                        message = root["msg"].stringValue().orEmpty(),
                    ),
                )
            } else {
                emptyList()
            }
        }

        val argument = root["arg"] as? JsonObject ?: return emptyList()
        val channel = argument["channel"].stringValue() ?: return emptyList()
        val data = root["data"] as? JsonArray ?: return emptyList()

        return data.mapNotNull { element ->
            when (channel) {
                "tickers" -> parseTicker(argument, element)
                "funding-rate" -> parseFundingRate(argument, element)
                "candle1m" -> parseCandle(argument, element)
                else -> null
            }
        }
    }

    private fun parseTicker(argument: JsonObject, element: JsonElement): OkxStreamEvent.Ticker? {
        val item = element as? JsonObject ?: return null
        val symbol = spotSymbol(item["instId"].stringValue() ?: argument["instId"].stringValue())
        val last = item["last"].doubleValue() ?: return null
        val open24h = item["open24h"].doubleValue() ?: return null
        if (symbol == null || last <= 0.0 || open24h <= 0.0) return null
        return OkxStreamEvent.Ticker(
            symbol = symbol,
            lastPrice = last,
            open24h = open24h,
            timestampMillis = item["ts"].longValue() ?: 0L,
        )
    }

    private fun parseFundingRate(
        argument: JsonObject,
        element: JsonElement,
    ): OkxStreamEvent.FundingRate? {
        val item = element as? JsonObject ?: return null
        val instId = item["instId"].stringValue() ?: argument["instId"].stringValue()
        val symbol = instId
            ?.removeSuffix("-USDT-SWAP")
            ?.takeUnless { it == instId }
            ?.let(SettingsSanitizer::normalizeSymbol)
            ?.takeIf { it.isNotEmpty() }
            ?: return null
        val rate = item["fundingRate"].doubleValue() ?: return null
        return OkxStreamEvent.FundingRate(
            symbol = symbol,
            rate = rate,
            timestampMillis = item["fundingTime"].longValue()
                ?: item["ts"].longValue()
                ?: 0L,
        )
    }

    private fun parseCandle(argument: JsonObject, element: JsonElement): OkxStreamEvent.Candle1m? {
        val symbol = spotSymbol(argument["instId"].stringValue()) ?: return null
        val row = element as? JsonArray ?: return null
        if (row.size < 5) return null
        val timestamp = row[0].longValue() ?: return null
        val open = row[1].doubleValue() ?: return null
        val high = row[2].doubleValue() ?: return null
        val low = row[3].doubleValue() ?: return null
        val close = row[4].doubleValue() ?: return null
        if (timestamp <= 0L || listOf(open, high, low, close).any { !it.isFinite() || it <= 0.0 }) return null
        if (high < maxOf(open, low, close) || low > minOf(open, high, close)) return null
        return OkxStreamEvent.Candle1m(
            symbol = symbol,
            candle = MinuteCandle(
                timestampMillis = timestamp,
                open = open,
                high = high,
                low = low,
                close = close,
                isConfirmed = row.getOrNull(8).stringValue() == "1",
            ),
        )
    }

    private fun spotSymbol(instId: String?): String? {
        val symbol = instId
            ?.removeSuffix("-USDT")
            ?.takeUnless { it == instId }
            ?.let(SettingsSanitizer::normalizeSymbol)
            ?.takeIf { it.isNotEmpty() }
        return symbol
    }

    private fun JsonElement?.stringValue(): String? = when (this) {
        null -> null
        is JsonObject -> null
        is JsonArray -> null
        else -> try {
            jsonPrimitive.contentOrNull
        } catch (_: IllegalArgumentException) {
            null
        }
    }

    private fun JsonElement?.doubleValue(): Double? =
        stringValue()?.trim()?.toDoubleOrNull()?.takeIf { it.isFinite() }

    private fun JsonElement?.longValue(): Long? {
        val raw = stringValue()?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        raw.toLongOrNull()?.let { return it.takeIf { value -> value > 0L } }
        val value = raw.toDoubleOrNull()?.takeIf {
            it.isFinite() && it > 0.0 && it < Long.MAX_VALUE.toDouble() && it % 1.0 == 0.0
        } ?: return null
        return value.toLong()
    }
}
