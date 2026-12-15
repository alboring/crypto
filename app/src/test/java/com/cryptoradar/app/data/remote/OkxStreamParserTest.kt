package com.cryptoradar.app.data.remote

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class OkxStreamParserTest {

    private val parser = OkxStreamParser()

    @Test
    fun `subscription contains ticker funding and candle channels for every unique symbol`() {
        val payload = OkxSubscriptionFactory.build(
            listOf("btc", "ETH-USDT", "SOL-USDT-SWAP", "BTC"),
        )

        val root = Json.parseToJsonElement(payload).jsonObject
        assertEquals("subscribe", root.getValue("op").jsonPrimitive.content)
        val args = root.getValue("args").jsonArray
        assertEquals(9, args.size)

        val expected = listOf("BTC", "ETH", "SOL").flatMap { symbol ->
            listOf(
                Triple("tickers", "$symbol-USDT", symbol),
                Triple("funding-rate", "$symbol-USDT-SWAP", symbol),
                Triple("candle1m", "$symbol-USDT", symbol),
            )
        }
        args.forEachIndexed { index, element ->
            val argument = element.jsonObject
            assertEquals(expected[index].first, argument.getValue("channel").jsonPrimitive.content)
            assertEquals(expected[index].second, argument.getValue("instId").jsonPrimitive.content)
        }
    }

    @Test
    fun `ticker message parses latest price open24h and timestamp`() {
        val event = parser.parse(
            """
            {
              "arg":{"channel":"tickers","instId":"BTC-USDT"},
              "data":[{"instId":"BTC-USDT","last":"67000.5","open24h":"65000","ts":"1700000000000"}]
            }
            """.trimIndent(),
        ).single() as OkxStreamEvent.Ticker

        assertEquals("BTC", event.symbol)
        assertEquals(67000.5, event.lastPrice, 1e-9)
        assertEquals(65000.0, event.open24h, 1e-9)
        assertEquals(1700000000000L, event.timestampMillis)
    }

    @Test
    fun `funding message parses signed decimal rate without converting units`() {
        val event = parser.parse(
            """
            {
              "arg":{"channel":"funding-rate","instId":"ETH-USDT-SWAP"},
              "data":[{"instId":"ETH-USDT-SWAP","fundingRate":"-0.00035","fundingTime":"1700000001000"}]
            }
            """.trimIndent(),
        ).single() as OkxStreamEvent.FundingRate

        assertEquals("ETH", event.symbol)
        assertEquals(-0.00035, event.rate, 1e-12)
        assertEquals(1700000001000L, event.timestampMillis)
    }

    @Test
    fun `candle message parses OHLC and confirmation flag`() {
        val event = parser.parse(
            """
            {
              "arg":{"channel":"candle1m","instId":"SOL-USDT"},
              "data":[["1700000002000","100","101","97.4","98.5","12","1","1","0"]]
            }
            """.trimIndent(),
        ).single() as OkxStreamEvent.Candle1m

        assertEquals("SOL", event.symbol)
        assertEquals(1700000002000L, event.candle.timestampMillis)
        assertEquals(100.0, event.candle.open, 1e-9)
        assertEquals(101.0, event.candle.high, 1e-9)
        assertEquals(97.4, event.candle.low, 1e-9)
        assertEquals(98.5, event.candle.close, 1e-9)
        assertFalse(event.candle.isConfirmed)
    }

    @Test
    fun `invalid candle timestamps and inconsistent OHLC rows are dropped`() {
        val rows = listOf(
            "[\"NaN\",\"100\",\"101\",\"97\",\"99\"]",
            "[\"1700000002000.5\",\"100\",\"101\",\"97\",\"99\"]",
            "[\"-1\",\"100\",\"101\",\"97\",\"99\"]",
            "[\"1700000002000\",\"100\",\"99\",\"97\",\"98\"]",
            "[\"1700000002000\",\"100\",\"101\",\"102\",\"99\"]",
        )

        rows.forEach { row ->
            val payload = """{"arg":{"channel":"candle1m","instId":"BTC-USDT"},"data":[$row]}"""
            assertTrue("should reject $row", parser.parse(payload).isEmpty())
        }
    }

    @Test
    fun `heartbeat acknowledgements and malformed payloads are ignored`() {
        val inputs = listOf(
            "",
            "pong",
            "not-json",
            """{"event":"subscribe","arg":{"channel":"tickers"}}""",
            """{"arg":{"channel":"unknown"},"data":[{}]}""",
            """{"arg":{"channel":"tickers","instId":"BTC-USDT"},"data":[{"last":"0","open24h":"1"}]}""",
        )

        inputs.forEach { input -> assertTrue(parser.parse(input).isEmpty()) }
    }

    @Test
    fun `okx error frames surface as subscription errors instead of being dropped`() {
        val event = parser.parse(
            """{"event":"error","code":"60012","msg":"Invalid request"}""",
        ).single() as OkxStreamEvent.SubscriptionError

        assertEquals("60012", event.code)
        assertEquals("Invalid request", event.message)
    }

    @Test
    fun `subscription errors without a message still produce an event`() {
        val event = parser.parse("""{"event":"error","code":"60013"}""")
            .single() as OkxStreamEvent.SubscriptionError

        assertEquals("60013", event.code)
        assertEquals("", event.message)
    }
}
