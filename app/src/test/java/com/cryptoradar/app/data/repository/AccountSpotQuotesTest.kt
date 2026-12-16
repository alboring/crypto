package com.cryptoradar.app.data.repository

import com.cryptoradar.app.data.remote.dto.OkxTickerDto
import com.cryptoradar.app.domain.engine.AccountValuationEngine
import com.cryptoradar.app.domain.model.AccountSection
import com.cryptoradar.app.domain.model.BalanceEntry
import com.cryptoradar.app.domain.model.RawAccountSnapshot
import com.cryptoradar.app.domain.model.ValuationCompleteness
import com.cryptoradar.app.domain.model.ValuationStatus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class AccountSpotQuotesTest {

    private val now = 1_800_000_000_000L

    @Test
    fun usdtIsUnitOfAccountQuoteWhileOtherStablecoinsNeedRealTicker() {
        val tickers = listOf(
            OkxTickerDto(instId = "BTC-USDT", last = "50000", ts = (now - 1_000L).toString()),
            OkxTickerDto(instId = "USDC-USDT", last = "0.999", ts = (now - 1_000L).toString()),
        )
        val quotes = buildAccountSpotQuotes(setOf("USDT", "BTC", "USDC", "DAI"), tickers, now)
        assertEquals(setOf("USDT", "BTC", "USDC"), quotes.keys)
        val usdt = quotes.getValue("USDT")
        assertEquals(1.0, usdt.priceUsdt, 0.0)
        assertEquals(now, usdt.timestampMillis)
        assertEquals("计价单位：1 USDT = 1 USDT", usdt.source)
        assertEquals(50_000.0, quotes.getValue("BTC").priceUsdt, 0.0)
        // Other stablecoins are never assumed to be $1: USDC uses its real ticker, DAI stays unpriced.
        assertEquals(0.999, quotes.getValue("USDC").priceUsdt, 0.0)
        assertNull(quotes["DAI"])
    }

    @Test
    fun tickerWithoutValidTimestampIsNotStampedFresh() {
        val tickers = listOf(
            OkxTickerDto(instId = "BTC-USDT", last = "50000", ts = null),
            OkxTickerDto(instId = "ETH-USDT", last = "3000", ts = "0"),
            OkxTickerDto(instId = "SOL-USDT", last = "150", ts = "not-a-time"),
        )
        val quotes = buildAccountSpotQuotes(setOf("BTC", "ETH", "SOL", "USDT"), tickers, now)
        // Only the unit-of-account USDT quote survives; malformed tickers stay unpriced.
        assertEquals(setOf("USDT"), quotes.keys)
    }

    @Test
    fun usdtQuoteSurvivesTickerOutageWithoutPricingOtherAssets() {
        val quotes = buildAccountSpotQuotes(setOf("USDT", "ETH"), emptyList(), now)
        assertEquals(setOf("USDT"), quotes.keys)
    }

    @Test
    fun usdtCashIsPricedIntoEquityAndNotCountedAsUnpriced() {
        val raw = RawAccountSnapshot(
            entries = listOf(
                BalanceEntry("BTC", AccountSection.TRADING, 0.001008),
                BalanceEntry("USDT", AccountSection.TRADING, 53.9141),
            ),
            receivedAtMillis = now,
        )
        val quotes = buildAccountSpotQuotes(
            setOf("BTC", "USDT"),
            listOf(OkxTickerDto(instId = "BTC-USDT", last = "45138.0", ts = (now - 1_000L).toString())),
            now,
        )
        val snapshot = AccountValuationEngine.valuate(raw, quotes, now)!!
        assertEquals(0, snapshot.unpricedAssetCount)
        assertEquals(ValuationCompleteness.COMPLETE, snapshot.completeness)
        assertEquals(0.001008 * 45_138.0 + 53.9141, snapshot.pricedEquityUsdt, 1e-6)
        assertNotNull(snapshot.assets.firstOrNull { it.symbol == "USDT" && it.valuationStatus == ValuationStatus.PRICED })
    }

    @Test
    fun usdcWithoutTickerStillUnpricedNotAssumedOneDollar() {
        val raw = RawAccountSnapshot(
            entries = listOf(BalanceEntry("USDC", AccountSection.TRADING, 100.0)),
            receivedAtMillis = now,
        )
        val snapshot = AccountValuationEngine.valuate(raw, emptyMap(), now)!!
        assertEquals(1, snapshot.unpricedAssetCount)
        assertEquals(ValuationCompleteness.PARTIAL_UNPRICED, snapshot.completeness)
        assertNull(snapshot.assets.first().valueUsdt)
    }
}
