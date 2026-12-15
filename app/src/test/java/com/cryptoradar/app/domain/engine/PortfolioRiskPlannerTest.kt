package com.cryptoradar.app.domain.engine

import com.cryptoradar.app.domain.model.AssetLiquidityTier
import com.cryptoradar.app.domain.model.CapBindReason
import com.cryptoradar.app.domain.model.ExecutionFillMode
import com.cryptoradar.app.domain.model.OkxAccountRegion
import com.cryptoradar.app.domain.model.TrendVolPositionCap
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PortfolioRiskPlannerTest {

    private fun cap(
        weight: Double,
        sigma: Double = 0.55,
        noAdd: Boolean = false,
        reason: CapBindReason = CapBindReason.VOL_CEILING,
    ) = TrendVolPositionCap(
        ema20 = 110.0,
        ema60 = 100.0,
        rv30 = sigma,
        trendUp = true,
        targetWeight = weight,
        sigmaEff = sigma,
        noAddAllowed = noAdd,
        capBindReason = reason,
    )

    @Test
    fun explicitRiskBudgetsProduceCashReserveAndVolUpperBoundWithinCeiling() {
        val summary = PortfolioRiskPlanner.summarize(
            capsBySymbol = mapOf(
                "BTC" to cap(0.45 * 0.40 / 0.55, sigma = 0.55),
                "ETH" to cap(0.35 * 0.40 / 0.60, sigma = 0.60),
                "SOL" to cap(0.20 * 0.40 / 0.85, sigma = 0.85),
            ),
            totalBudgetUsdt = 10_000.0,
            targetVolCeiling = 0.40,
        )
        val expectedGross = 0.45 * 0.40 / 0.55 + 0.35 * 0.40 / 0.60 + 0.20 * 0.40 / 0.85
        assertEquals(expectedGross, summary.totalAllocatedWeight, 1e-9)
        assertEquals(1.0 - expectedGross, summary.cashReserveWeight, 1e-9)
        assertTrue(summary.estimatedVolUpperBound <= 0.40 + 1e-9)
        assertFalse(summary.grossCapApplied)
        assertFalse(summary.volCeilingApplied)
        assertEquals(10_000.0 * expectedGross, summary.allocatedBudgetUsdt!!, 1e-6)
        assertEquals(10_000.0 * (1.0 - expectedGross), summary.cashReserveUsdt!!, 1e-6)
    }

    @Test
    fun grossCapAndPortfolioVolCeilingBothApply() {
        val summary = PortfolioRiskPlanner.summarize(
            capsBySymbol = mapOf(
                "A" to cap(0.80, sigma = 0.90),
                "B" to cap(0.80, sigma = 0.90),
            ),
            targetVolCeiling = 0.40,
        )
        assertTrue(summary.grossCapApplied)
        assertTrue(summary.volCeilingApplied)
        // gross scaled to 1.0 then vol scaled to 0.40 / (1.0 * 0.90)
        assertEquals(0.40 / 0.90, summary.totalAllocatedWeight, 1e-9)
        assertEquals(0.40, summary.estimatedVolUpperBound, 1e-9)
        assertEquals(1.0 - summary.totalAllocatedWeight, summary.cashReserveWeight, 1e-9)
    }

    @Test
    fun rebalanceUsesFrictionAwareDeadband() {
        val summary = PortfolioRiskPlanner.summarize(
            capsBySymbol = mapOf(
                "BTC" to cap(0.32, sigma = 0.55),
                "ETH" to cap(0.23, sigma = 0.60),
            ),
            totalBudgetUsdt = 10_000.0,
        )
        // 16 bps round-trip -> 16/10000 * 5 = 0.008 < 5% base deadband
        val quiet = PortfolioRiskPlanner.assessRebalance(
            summary = summary,
            currentPositionUsdt = 5_600.0, // 56% vs 55% target -> 1% gap
            roundTripFrictionBps = 16.0,
        )
        assertEquals(0.05, quiet.deadbandWeight, 1e-12)
        assertFalse(quiet.shouldRebalance)
        assertTrue(quiet.reason.contains("持有不动"))

        // Stress friction 120 bps -> 120/10000 * 5 = 6% deadband
        val stress = PortfolioRiskPlanner.assessRebalance(
            summary = summary,
            currentPositionUsdt = 5_000.0, // 50% vs 55% -> 5% gap < 6%
            roundTripFrictionBps = 120.0,
        )
        assertEquals(0.06, stress.deadbandWeight, 1e-12)
        assertFalse(stress.shouldRebalance)

        val bigGap = PortfolioRiskPlanner.assessRebalance(
            summary = summary,
            currentPositionUsdt = 1_000.0,
            roundTripFrictionBps = 16.0,
        )
        assertTrue(bigGap.shouldRebalance)
        assertEquals(0.45, bigGap.deltaWeight!!, 1e-9)
    }

    @Test
    fun tailBrakeBlocksAddsButStillAllowsTrimming() {
        val summary = PortfolioRiskPlanner.summarize(
            capsBySymbol = mapOf(
                "BTC" to cap(0.40, sigma = 0.55, noAdd = true, reason = CapBindReason.TAIL_BRAKE_NO_ADD),
            ),
            totalBudgetUsdt = 1_000.0,
        )
        val addAttempt = PortfolioRiskPlanner.assessRebalance(
            summary = summary,
            currentPositionUsdt = 100.0, // 10% -> would add
            roundTripFrictionBps = 16.0,
        )
        assertTrue(addAttempt.additionsBlocked)
        assertFalse(addAttempt.shouldRebalance)
        assertTrue(addAttempt.reason.contains("禁止加仓"))

        val trimAttempt = PortfolioRiskPlanner.assessRebalance(
            summary = summary,
            currentPositionUsdt = 600.0, // 60% -> trim toward 40%
            roundTripFrictionBps = 16.0,
        )
        assertFalse(trimAttempt.additionsBlocked)
        assertTrue(trimAttempt.shouldRebalance)
    }

    @Test
    fun estimateRoundTripFrictionMatchesRegionAndFillMode() {
        assertEquals(
            16.0,
            PortfolioRiskPlanner.estimateRoundTripFrictionBps(
                OkxAccountRegion.GLOBAL_REGULAR,
                ExecutionFillMode.MAKER_LIMIT,
                AssetLiquidityTier.TIER_1_CORE,
            ),
            1e-9,
        )
        // taker global = 10 bps fee + 5 bps slippage, two sides = 30 bps
        assertEquals(
            30.0,
            PortfolioRiskPlanner.estimateRoundTripFrictionBps(
                OkxAccountRegion.GLOBAL_REGULAR,
                ExecutionFillMode.TAKER_MARKET,
                AssetLiquidityTier.TIER_1_CORE,
            ),
            1e-9,
        )
        // Australia maker 70 bps * 2 = 140 bps
        assertTrue(
            PortfolioRiskPlanner.estimateRoundTripFrictionBps(
                OkxAccountRegion.AUSTRALIA_REGULAR,
                ExecutionFillMode.MAKER_LIMIT,
                AssetLiquidityTier.TIER_2_MAJOR,
            ) > 100.0,
        )
    }

    @Test
    fun noPositionStillShowsReferenceWeightsWithoutForcingTrade() {
        val summary = PortfolioRiskPlanner.summarize(
            capsBySymbol = mapOf("BTC" to cap(0.32, sigma = 0.55)),
        )
        val advice = PortfolioRiskPlanner.assessRebalance(summary, currentPositionUsdt = null)
        assertFalse(advice.hasCurrentPosition)
        assertFalse(advice.shouldRebalance)
        assertEquals(0.32, summary.totalAllocatedWeight, 1e-9)
        assertEquals(0.68, summary.cashReserveWeight, 1e-9)
    }
}
