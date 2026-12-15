package com.cryptoradar.app.domain.engine

import com.cryptoradar.app.domain.model.CapBindReason
import com.cryptoradar.app.domain.model.DataQualityAssessment
import com.cryptoradar.app.domain.model.DataQualityReason
import com.cryptoradar.app.domain.model.DataQualityStatus
import com.cryptoradar.app.domain.model.PortfolioAllocationItem
import com.cryptoradar.app.domain.model.PortfolioRiskSummary
import com.cryptoradar.app.domain.model.RiskAction
import com.cryptoradar.app.domain.model.RiskReason
import com.cryptoradar.app.domain.model.TrendVolPositionCap
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PortfolioActionTest {

    private fun summary(
        items: List<Pair<String, Double>>,
        noAddSymbols: Set<String> = emptySet(),
    ): PortfolioRiskSummary {
        val allocations = items.map { (symbol, weight) ->
            PortfolioAllocationItem(
                symbol = symbol,
                rawCapWeight = weight,
                normalizedWeight = weight,
                allocatedBudgetUsdt = weight * 1000.0,
                capReason = CapBindReason.VOL_CEILING.label,
                effectiveVolAnnualized = 0.55,
                noAddAllowed = symbol in noAddSymbols,
            )
        }
        val total = allocations.sumOf { it.normalizedWeight }
        return PortfolioRiskSummary(
            totalAllocatedWeight = total,
            cashReserveWeight = 1.0 - total,
            totalBudgetUsdt = 1000.0,
            allocatedBudgetUsdt = total * 1000.0,
            cashReserveUsdt = (1.0 - total) * 1000.0,
            items = allocations,
            targetVolCeiling = 0.40,
            estimatedVolUpperBound = total * 0.55,
        )
    }

    @Test
    fun assetMismatchIsDetectedEvenWhenPortfolioTotalsMatch() {
        val plan = PortfolioRiskPlanner.buildAssetRebalancePlan(
            summary = summary(listOf("BTC" to 0.20, "ETH" to 0.30, "SOL" to 0.10)),
            assetPositionsUsdt = mapOf("BTC" to 400.0, "ETH" to 100.0, "SOL" to 100.0),
            totalBudgetUsdt = 1000.0,
            roundTripFrictionBps = 16.0,
        )
        assertTrue(plan.assetAllocationKnown)
        assertEquals(0.60, plan.currentGrossExposure!!, 1e-9)
        assertEquals(0.60, plan.targetGrossExposure, 1e-9)
        assertEquals(0.0, plan.portfolioDelta!!, 1e-9)
        val btc = plan.assetActions.first { it.symbol == "BTC" }
        val eth = plan.assetActions.first { it.symbol == "ETH" }
        val sol = plan.assetActions.first { it.symbol == "SOL" }
        assertEquals(RiskAction.REDUCE_ONLY, btc.action)
        assertEquals(-0.20, btc.deltaWeight!!, 1e-9)
        assertTrue(btc.canReduce)
        assertEquals(RiskAction.ADD_REFERENCE, eth.action)
        assertEquals(0.20, eth.deltaWeight!!, 1e-9)
        assertTrue(eth.canAdd)
        assertEquals(RiskAction.HOLD, sol.action)
        assertTrue(sol.reasonCodes.contains(RiskReason.WITHIN_FRICTION_DEADBAND))
        assertFalse(plan.portfolioAddAllowed)
    }

    @Test
    fun oneBrakingAssetCannotBeAddedEvenWhenAnotherAssetIsAllowed() {
        val plan = PortfolioRiskPlanner.buildAssetRebalancePlan(
            summary = summary(listOf("BTC" to 0.20, "ETH" to 0.30), noAddSymbols = setOf("BTC")),
            assetPositionsUsdt = mapOf("BTC" to 0.0, "ETH" to 100.0),
            totalBudgetUsdt = 1000.0,
            roundTripFrictionBps = 16.0,
        )
        val btc = plan.assetActions.first { it.symbol == "BTC" }
        val eth = plan.assetActions.first { it.symbol == "ETH" }
        assertEquals(RiskAction.ADD_BLOCKED, btc.action)
        assertFalse(btc.canAdd)
        assertTrue(btc.reasonCodes.contains(RiskReason.TAIL_BRAKE_NO_ADD))
        assertEquals(RiskAction.ADD_REFERENCE, eth.action)
        assertFalse("portfolio gross add must be blocked by the braking asset", plan.portfolioAddAllowed)
        assertTrue(plan.portfolioReasonCodes.contains(RiskReason.PORTFOLIO_ADD_BLOCKED))
    }

    @Test
    fun pureReductionIsNotMisclassifiedWhenAllBrakesAreActive() {
        val plan = PortfolioRiskPlanner.buildAssetRebalancePlan(
            summary = summary(listOf("BTC" to 0.20, "ETH" to 0.20), noAddSymbols = setOf("BTC", "ETH")),
            assetPositionsUsdt = mapOf("BTC" to 500.0, "ETH" to 300.0),
            totalBudgetUsdt = 1000.0,
            roundTripFrictionBps = 16.0,
        )
        plan.assetActions.forEach { action ->
            assertEquals(RiskAction.REDUCE_ONLY, action.action)
            assertTrue(action.canReduce)
            assertFalse(action.canAdd)
        }
        assertTrue(plan.portfolioCanReduce)
        assertFalse(plan.portfolioAddAllowed)
    }

    @Test
    fun missingPerAssetHoldingsMarksAllocationUnknownWithoutFakeDeltas() {
        val plan = PortfolioRiskPlanner.buildAssetRebalancePlan(
            summary = summary(listOf("BTC" to 0.20, "ETH" to 0.30)),
            assetPositionsUsdt = emptyMap(),
            totalBudgetUsdt = 1000.0,
            fallbackTotalPositionUsdt = 400.0,
            roundTripFrictionBps = 16.0,
        )
        assertFalse(plan.assetAllocationKnown)
        assertTrue(plan.assetAllocationStatus.contains("ASSET_ALLOCATION_UNKNOWN"))
        assertEquals(0.40, plan.currentGrossExposure!!, 1e-9)
        assertEquals(0.10, plan.portfolioDelta!!, 1e-9)
        plan.assetActions.forEach { action ->
            assertEquals(RiskAction.DATA_HOLD, action.action)
            assertEquals(null, action.deltaWeight)
            assertFalse(action.canAdd)
            assertFalse(action.canReduce)
            assertTrue(action.reasonCodes.contains(RiskReason.ASSET_ALLOCATION_UNKNOWN))
        }
        assertFalse(plan.portfolioAddAllowed)
    }

    @Test
    fun dataQualityHoldBlocksNewActionsForThatAssetOnly() {
        val badQuality = DataQualityAssessment(
            status = DataQualityStatus.STALE,
            checkedAtMillis = 1L,
            sourceTimestampMillis = null,
            reasonCodes = setOf(DataQualityReason.PRICE_STALE),
            isUsableForScoring = true,
            isUsableForSizing = false,
        )
        val plan = PortfolioRiskPlanner.buildAssetRebalancePlan(
            summary = summary(listOf("BTC" to 0.20, "ETH" to 0.30)),
            assetPositionsUsdt = mapOf("BTC" to 0.0, "ETH" to 0.0),
            totalBudgetUsdt = 1000.0,
            roundTripFrictionBps = 16.0,
            dataQualityBySymbol = mapOf("BTC" to badQuality),
        )
        val btc = plan.assetActions.first { it.symbol == "BTC" }
        assertEquals(RiskAction.DATA_HOLD, btc.action)
        assertTrue(btc.reasonCodes.contains(RiskReason.DATA_QUALITY_NOT_USABLE))
        assertFalse(btc.canAdd)
        val eth = plan.assetActions.first { it.symbol == "ETH" }
        assertEquals(RiskAction.ADD_REFERENCE, eth.action)
        assertFalse("data hold on one asset blocks portfolio add", plan.portfolioAddAllowed)
    }

    @Test
    fun validTargetsNeverExceedGrossAndVolCeilingInvariants() {
        val caps = mapOf(
            "BTC" to TrendVolPositionCap(100.0, 90.0, 0.6, true, 0.40, sigmaEff = 0.6),
            "ETH" to TrendVolPositionCap(100.0, 90.0, 0.6, true, 0.40, sigmaEff = 0.6),
            "SOL" to TrendVolPositionCap(100.0, 90.0, 0.6, true, 0.40, sigmaEff = 0.6),
        )
        val s = PortfolioRiskPlanner.summarize(caps, 1000.0, 0.40)
        assertTrue(s.totalAllocatedWeight <= 1.0 + 1e-9)
        assertTrue(s.estimatedVolUpperBound <= 0.40 + 1e-9)
        val plan = PortfolioRiskPlanner.buildAssetRebalancePlan(
            s,
            assetPositionsUsdt = mapOf("BTC" to 0.0, "ETH" to 0.0, "SOL" to 0.0),
            totalBudgetUsdt = 1000.0,
            roundTripFrictionBps = 16.0,
        )
        assertTrue(plan.targetGrossExposure <= 1.0 + 1e-9)
        plan.assetActions.forEach { action ->
            val w = action.targetWeight ?: 0.0
            assertTrue(w in 0.0..1.0)
        }
    }
}
