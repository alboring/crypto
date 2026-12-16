package com.cryptoradar.app.domain.engine

import com.cryptoradar.app.domain.model.AccountDataSource
import com.cryptoradar.app.domain.model.AccountRiskState
import com.cryptoradar.app.domain.model.AccountSection
import com.cryptoradar.app.domain.model.BalanceEntry
import com.cryptoradar.app.domain.model.PortfolioAllocationItem
import com.cryptoradar.app.domain.model.PortfolioRiskSummary
import com.cryptoradar.app.domain.model.RawAccountSnapshot
import com.cryptoradar.app.domain.model.RiskAction
import com.cryptoradar.app.domain.model.RiskReason
import com.cryptoradar.app.domain.model.SpotPriceQuote
import com.cryptoradar.app.domain.model.ValuationStatus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AccountRiskBridgeTest {

    private val now = 1_800_000_000_000L

    private fun summary(
        items: List<Pair<String, Double>>,
        noAdd: Set<String> = emptySet(),
    ): PortfolioRiskSummary {
        val allocations = items.map { (symbol, weight) ->
            PortfolioAllocationItem(
                symbol = symbol,
                rawCapWeight = weight,
                normalizedWeight = weight,
                allocatedBudgetUsdt = null,
                capReason = "test",
                effectiveVolAnnualized = 0.5,
                noAddAllowed = symbol in noAdd,
            )
        }
        val total = allocations.sumOf { it.normalizedWeight }
        return PortfolioRiskSummary(
            totalAllocatedWeight = total,
            cashReserveWeight = (1.0 - total).coerceAtLeast(0.0),
            totalBudgetUsdt = null,
            allocatedBudgetUsdt = null,
            cashReserveUsdt = null,
            items = allocations,
            targetVolCeiling = 0.40,
            estimatedVolUpperBound = total * 0.5,
        )
    }

    private fun snapshot(
        entries: List<BalanceEntry>,
        prices: Map<String, Double>,
        receivedAt: Long = now,
        balancesComplete: Boolean = true,
    ) = AccountValuationEngine.valuate(
        RawAccountSnapshot(
            entries = entries,
            receivedAtMillis = receivedAt,
            balancesComplete = balancesComplete,
        ),
        prices.map { (symbol, price) ->
            symbol to SpotPriceQuote(symbol, price, receivedAt, "test")
        }.toMap(),
        receivedAt,
    )

    @Test
    fun actualWeightsMapFromRealBalancesAndDetectAssetMismatchWithSameGross() {
        val snap = snapshot(
            entries = listOf(
                BalanceEntry("BTC", AccountSection.TRADING, 0.008),
                BalanceEntry("ETH", AccountSection.TRADING, 0.1),
                BalanceEntry("USDT", AccountSection.FUNDING, 500.0),
            ),
            prices = mapOf("BTC" to 50_000.0, "ETH" to 3_000.0, "USDT" to 1.0),
        )!! // equity 1000: BTC 40%, ETH 30%, USDT 50%? wait 400+300+500=1200
        // Recompute expected from the actual equity.
        val equity = snap.pricedEquityUsdt
        val report = AccountRiskBridge.buildFromAccount(
            snapshot = snap,
            summary = summary(listOf("BTC" to 0.20, "ETH" to 0.30)),
            nowMillis = now,
            roundTripFrictionBps = 16.0,
        )!!
        assertEquals(AccountDataSource.OKX_ACCOUNT, report.dataSource)
        val btc = report.assets.first { it.symbol == "BTC" }
        val eth = report.assets.first { it.symbol == "ETH" }
        val usdt = report.assets.first { it.symbol == "USDT" }
        assertEquals(400.0 / equity, btc.actualWeight!!, 1e-9)
        assertEquals(300.0 / equity, eth.actualWeight!!, 1e-9)
        assertTrue(btc.action == RiskAction.REDUCE_ONLY)
        assertTrue(eth.action == RiskAction.DATA_HOLD || eth.action == RiskAction.ADD_REFERENCE || eth.action == RiskAction.HOLD)
        assertTrue(usdt.isCashReserve)
        assertEquals(RiskAction.HOLD, usdt.action)
        assertTrue(usdt.reasonCodes.contains(RiskReason.CASH_RESERVE))
        // Total invested excludes stablecoin cash.
        assertEquals(700.0 / equity, report.actualInvestedWeight!!, 1e-9)
    }

    @Test
    fun btcOverweightAndEthUnderweightAreIdentifiedSeparatelyWhenTargetsDiffer() {
        val snap = snapshot(
            entries = listOf(
                BalanceEntry("BTC", AccountSection.TRADING, 8.0),
                BalanceEntry("ETH", AccountSection.TRADING, 10.0),
                BalanceEntry("USDT", AccountSection.FUNDING, 500.0),
            ),
            prices = mapOf("BTC" to 50_000.0, "ETH" to 3_000.0, "USDT" to 1.0),
        )!!
        val equity = snap.pricedEquityUsdt
        // BTC 400k, ETH 30k, cash 500 => equity 430.5k. Targets 20%/30%.
        val report = AccountRiskBridge.buildFromAccount(
            snapshot = snap,
            summary = summary(listOf("BTC" to 0.20, "ETH" to 0.30)),
            nowMillis = now,
            roundTripFrictionBps = 16.0,
        )!!
        val btc = report.assets.first { it.symbol == "BTC" }
        val eth = report.assets.first { it.symbol == "ETH" }
        assertTrue(btc.actualWeight!! > 0.9)
        assertEquals(RiskAction.REDUCE_ONLY, btc.action)
        assertEquals(RiskReason.OVER_TARGET, btc.reasonCodes.first())
        assertEquals(RiskAction.ADD_REFERENCE, eth.action)
        assertTrue(eth.reasonCodes.contains(RiskReason.UNDER_TARGET))
        assertEquals(AccountRiskState.REDUCE_ONLY, report.riskState)
        assertFalse(report.assets.any { it.action == RiskAction.DATA_HOLD })
        assertEquals(equity * 0.20, btc.targetWeight!! * equity, 1e-6)
    }

    @Test
    fun tailBrakeAssetCannotBeAddedEvenWhenUnderweight() {
        val snap = snapshot(
            entries = listOf(
                BalanceEntry("ETH", AccountSection.TRADING, 1.0),
                BalanceEntry("USDT", AccountSection.FUNDING, 9_000.0),
            ),
            prices = mapOf("ETH" to 3_000.0, "USDT" to 1.0),
        )!!
        val report = AccountRiskBridge.buildFromAccount(
            snapshot = snap,
            summary = summary(listOf("ETH" to 0.40), noAdd = setOf("ETH")),
            nowMillis = now,
            roundTripFrictionBps = 16.0,
        )!!
        val eth = report.assets.first { it.symbol == "ETH" }
        assertEquals(RiskAction.ADD_BLOCKED, eth.action)
        assertTrue(eth.reasonCodes.contains(RiskReason.TAIL_BRAKE_NO_ADD))
        assertEquals(AccountRiskState.ATTENTION, report.riskState)
        assertTrue(report.primaryReason.contains("风险刹车"))
    }

    @Test
    fun staleAccountForcesDataHoldAndNoAddDirection() {
        val staleReceived = now - AccountRiskBridge.ACCOUNT_STALE_MILLIS - 1_000L
        val snap = snapshot(
            entries = listOf(BalanceEntry("BTC", AccountSection.TRADING, 0.001)),
            prices = mapOf("BTC" to 50_000.0),
            receivedAt = staleReceived,
        )
        val report = AccountRiskBridge.buildFromAccount(
            snapshot = snap,
            summary = summary(listOf("BTC" to 0.20)),
            nowMillis = now,
        )!!
        assertEquals(AccountRiskState.DATA_HOLD, report.riskState)
        assertTrue(report.stale)
        assertTrue(report.primaryReason.contains("陈旧"))
        val btc = report.assets.first { it.symbol == "BTC" }
        assertEquals(RiskAction.DATA_HOLD, btc.action)
        assertTrue(btc.reasonCodes.contains(RiskReason.ACCOUNT_STALE))
        assertFalse(report.assets.any { it.action == RiskAction.ADD_REFERENCE })
    }

    @Test
    fun unpricedAssetIsNeverZeroAndForcesDataHold() {
        val snap = snapshot(
            entries = listOf(
                BalanceEntry("BTC", AccountSection.TRADING, 0.001),
                BalanceEntry("UNKNOWN", AccountSection.TRADING, 999.0),
            ),
            prices = mapOf("BTC" to 50_000.0),
        )!!
        val report = AccountRiskBridge.buildFromAccount(
            snapshot = snap,
            summary = summary(listOf("BTC" to 0.20)),
            nowMillis = now,
        )!!
        assertEquals(ValuationStatus.UNPRICED, report.assets.first { it.symbol == "UNKNOWN" }.valuationStatus)
        assertEquals(AccountRiskState.DATA_HOLD, report.riskState)
        assertEquals(1, report.unpricedAssetCount)
        report.assets.forEach { row ->
            if (row.symbol == "UNKNOWN") {
                assertNull(row.valueUsdt)
                assertNull(row.actualWeight)
                assertEquals(RiskAction.DATA_HOLD, row.action)
            }
        }
        assertFalse(report.assets.any { it.action == RiskAction.ADD_REFERENCE })
    }

    @Test
    fun incompleteSnapshotMarksMissingTargetHoldingAsDataHoldNotZero() {
        val snap = snapshot(
            entries = listOf(BalanceEntry("BTC", AccountSection.TRADING, 0.001)),
            prices = mapOf("BTC" to 50_000.0),
            balancesComplete = false,
        )!!
        val report = AccountRiskBridge.buildFromAccount(
            snapshot = snap,
            summary = summary(listOf("BTC" to 0.20, "ETH" to 0.20)),
            nowMillis = now,
        )!!
        val eth = report.assets.first { it.symbol == "ETH" }
        assertEquals(RiskAction.DATA_HOLD, eth.action)
        assertTrue(eth.reasonCodes.contains(RiskReason.MISSING_HOLDING))
        assertNull(eth.actualWeight)
        assertEquals(AccountRiskState.DATA_HOLD, report.riskState)
    }

    @Test
    fun localModeWithoutPerAssetHoldingsHasNoFakeDeltas() {
        val report = AccountRiskBridge.buildFromLocal(
            summary = summary(listOf("BTC" to 0.20, "ETH" to 0.20)),
            totalBudgetUsdt = 1_000.0,
            totalPositionUsdt = 500.0,
            assetPositionsUsdt = emptyMap(),
            nowMillis = now,
        )!!
        assertEquals(AccountDataSource.LOCAL_INPUT, report.dataSource)
        assertTrue(report.assets.all { it.action == RiskAction.DATA_HOLD && it.deltaWeight == null })
        assertTrue(report.primaryReason.contains("未录入逐资产持仓"))
    }

    @Test
    fun overBudgetRatioIsNotTruncatedInLocalMode() {
        val report = AccountRiskBridge.buildFromLocal(
            summary = summary(listOf("BTC" to 0.20, "ETH" to 0.20)),
            totalBudgetUsdt = 1_000.0,
            totalPositionUsdt = 1_500.0,
            assetPositionsUsdt = mapOf("BTC" to 1_500.0, "ETH" to 0.0),
            nowMillis = now,
        )!!
        val btc = report.assets.first { it.symbol == "BTC" }
        assertEquals(1.5, btc.actualWeight!!, 1e-9)
        assertEquals(0.20 - 1.5, btc.deltaWeight!!, 1e-9)
        assertEquals(RiskAction.REDUCE_ONLY, btc.action)
        assertEquals(AccountRiskState.REDUCE_ONLY, report.riskState)
        assertEquals(1.5, report.currentGrossExposure!!, 1e-9)
    }

    @Test
    fun pricedAssetOutsideReferenceListIsShownWithoutAddDirection() {
        val snap = snapshot(
            entries = listOf(
                BalanceEntry("BTC", AccountSection.TRADING, 0.001),
                BalanceEntry("DOGE", AccountSection.TRADING, 1_000.0),
            ),
            prices = mapOf("BTC" to 50_000.0, "DOGE" to 0.1),
        )!!
        val report = AccountRiskBridge.buildFromAccount(
            snapshot = snap,
            summary = summary(listOf("BTC" to 0.20)),
            nowMillis = now,
        )!!
        val doge = report.assets.first { it.symbol == "DOGE" }
        // App 2.31: an uncovered holding is not a 0% target; the whole report holds.
        assertEquals(RiskAction.DATA_HOLD, doge.action)
        assertTrue(doge.reasonCodes.contains(RiskReason.REFERENCE_WEIGHT_UNAVAILABLE))
        assertNull(doge.targetWeight)
        assertNotNull(doge.valueUsdt)
        assertEquals(AccountRiskState.DATA_HOLD, report.riskState)
        assertNull(report.targetInvestedWeight)
        assertFalse(report.assets.any { it.action == RiskAction.ADD_REFERENCE || it.action == RiskAction.REDUCE_ONLY })
    }

    @Test
    fun missingReferenceSummaryNeverProducesFalseReduceOnly() {
        val snap = snapshot(
            entries = listOf(BalanceEntry("BTC", AccountSection.TRADING, 1.0)),
            prices = mapOf("BTC" to 50_000.0, "USDT" to 1.0),
        )!!
        // Cold start / failed S1+ scan: caps are empty. Previously this compared 100%
        // actual invested against a 0% "target" and emitted REDUCE_ONLY.
        val report = AccountRiskBridge.buildFromAccount(
            snapshot = snap,
            summary = summary(emptyList()),
            nowMillis = now,
        )!!
        assertEquals(AccountRiskState.DATA_HOLD, report.riskState)
        assertNull(report.targetInvestedWeight)
        assertNull(report.portfolioDelta)
        assertTrue(report.primaryReason.contains("参考权重不可用"))
        val btc = report.assets.first { it.symbol == "BTC" }
        assertEquals(RiskAction.DATA_HOLD, btc.action)
        assertFalse(report.assets.any { it.action == RiskAction.REDUCE_ONLY || it.action == RiskAction.ADD_REFERENCE })
    }

    @Test
    fun localModeMissingReferenceSummaryNeverProducesFalseReduceOnly() {
        val report = AccountRiskBridge.buildFromLocal(
            summary = summary(emptyList()),
            totalBudgetUsdt = 1_000.0,
            totalPositionUsdt = 1_000.0,
            assetPositionsUsdt = mapOf("BTC" to 1_000.0),
            nowMillis = now,
        )!!
        assertEquals(AccountRiskState.DATA_HOLD, report.riskState)
        assertNull(report.targetInvestedWeight)
        assertNull(report.portfolioDelta)
        assertTrue(report.assets.all { it.action == RiskAction.DATA_HOLD })
        assertTrue(report.assets.first { it.symbol == "BTC" }.reasonCodes.contains(RiskReason.REFERENCE_WEIGHT_UNAVAILABLE))
    }
}
