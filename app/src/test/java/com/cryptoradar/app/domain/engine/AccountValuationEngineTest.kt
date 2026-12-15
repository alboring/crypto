package com.cryptoradar.app.domain.engine

import com.cryptoradar.app.domain.model.AccountSection
import com.cryptoradar.app.domain.model.BalanceEntry
import com.cryptoradar.app.domain.model.RawAccountSnapshot
import com.cryptoradar.app.domain.model.SpotPriceQuote
import com.cryptoradar.app.domain.model.ValuationCompleteness
import com.cryptoradar.app.domain.model.ValuationStatus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AccountValuationEngineTest {

    private val now = 1_800_000_000_000L

    private fun quote(symbol: String, price: Double, at: Long = now - 1_000L) =
        SpotPriceQuote(symbol, price, at, "test")

    @Test
    fun sameCoinInTradingAndFundingIsCountedOnce() {
        val raw = RawAccountSnapshot(
            entries = listOf(
                BalanceEntry("BTC", AccountSection.TRADING, 0.5),
                BalanceEntry("BTC", AccountSection.FUNDING, 0.25),
            ),
            receivedAtMillis = now,
        )
        val snapshot = AccountValuationEngine.valuate(raw, mapOf("BTC" to quote("BTC", 50_000.0)), now)!!
        assertEquals(1, snapshot.assets.size)
        val btc = snapshot.assets.first()
        assertEquals(0.75, btc.quantity, 1e-12)
        assertEquals(setOf(AccountSection.TRADING, AccountSection.FUNDING), btc.sections)
        assertEquals(37_500.0, btc.valueUsdt!!, 1e-9)
        assertEquals(0.0, snapshot.cashReserveWeight, 1e-12)
    }

    @Test
    fun unpricedAssetKeepsQuantityAndIsNotZero() {
        val raw = RawAccountSnapshot(
            entries = listOf(
                BalanceEntry("BTC", AccountSection.TRADING, 1.0),
                BalanceEntry("MYSTERY", AccountSection.TRADING, 123.0),
            ),
            receivedAtMillis = now,
        )
        val snapshot = AccountValuationEngine.valuate(raw, mapOf("BTC" to quote("BTC", 50_000.0)), now)!!
        val mystery = snapshot.assets.first { it.symbol == "MYSTERY" }
        assertEquals(ValuationStatus.UNPRICED, mystery.valuationStatus)
        assertEquals(123.0, mystery.quantity, 0.0)
        assertNull(mystery.valueUsdt)
        assertEquals(1, snapshot.unpricedAssetCount)
        assertEquals(ValuationCompleteness.PARTIAL_UNPRICED, snapshot.completeness)
        assertEquals(50_000.0, snapshot.pricedEquityUsdt, 1e-9)
        assertNotNull(snapshot.notice)
        assertTrue(snapshot.notice!!.contains("1 项资产未估值"))
    }

    @Test
    fun stablecoinIsValuedByMarketPriceNotAssumedOneDollar() {
        val raw = RawAccountSnapshot(
            entries = listOf(BalanceEntry("USDT", AccountSection.TRADING, 1_000.0)),
            receivedAtMillis = now,
        )
        // No quote => unpriced, never assumed 1 USDT.
        val noQuote = AccountValuationEngine.valuate(raw, emptyMap(), now)!!
        assertEquals(ValuationStatus.UNPRICED, noQuote.assets.first().valuationStatus)
        assertEquals(0.0, noQuote.pricedEquityUsdt, 0.0)
        assertNull(noQuote.assets.first().valueUsdt)
        // Real price 0.998 is used as-is.
        val priced = AccountValuationEngine.valuate(raw, mapOf("USDT" to quote("USDT", 0.998)), now)!!
        assertEquals(998.0, priced.pricedEquityUsdt, 1e-9)
        assertEquals(1.0, priced.cashReserveWeight, 1e-12)
    }

    @Test
    fun staleOrFuturePriceMarksAssetUnpriced() {
        val raw = RawAccountSnapshot(
            entries = listOf(BalanceEntry("ETH", AccountSection.TRADING, 10.0)),
            receivedAtMillis = now,
        )
        val stale = AccountValuationEngine.valuate(
            raw,
            mapOf("ETH" to quote("ETH", 3_000.0, at = now - 60_000L)),
            now,
        )!!
        assertEquals(ValuationStatus.UNPRICED, stale.assets.first().valuationStatus)
        assertNull(stale.assets.first().valueUsdt)
        val future = AccountValuationEngine.valuate(
            raw,
            mapOf("ETH" to quote("ETH", 3_000.0, at = now + 120_000L)),
            now,
        )!!
        assertEquals(ValuationStatus.UNPRICED, future.assets.first().valuationStatus)
    }

    @Test
    fun emptyRawSnapshotIsNullButEmptyEntriesGiveEmptyCompleteness() {
        assertNull(AccountValuationEngine.valuate(null, emptyMap(), now))
        val empty = AccountValuationEngine.valuate(
            RawAccountSnapshot(entries = emptyList(), receivedAtMillis = now),
            emptyMap(),
            now,
        )!!
        assertEquals(ValuationCompleteness.EMPTY, empty.completeness)
        assertEquals(0, empty.unpricedAssetCount)
        assertTrue(empty.isFullyPriced)
    }
}
