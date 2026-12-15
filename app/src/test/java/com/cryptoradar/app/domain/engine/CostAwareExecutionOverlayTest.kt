package com.cryptoradar.app.domain.engine

import com.cryptoradar.app.domain.model.AssetLiquidityTier
import com.cryptoradar.app.domain.model.BottomBatchPlan
import com.cryptoradar.app.domain.model.BottomBatchTier
import com.cryptoradar.app.domain.model.ExecutionFillMode
import com.cryptoradar.app.domain.model.InstrumentMeta
import com.cryptoradar.app.domain.model.OkxAccountRegion
import com.cryptoradar.app.domain.model.TopBatchPlan
import com.cryptoradar.app.domain.model.TopBatchTier
import java.math.BigDecimal
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CostAwareExecutionOverlayTest {

    private fun meta(
        tick: String = "0.1",
        lot: String = "0.0001",
        minSz: String = "0.001",
        tier: AssetLiquidityTier = AssetLiquidityTier.TIER_1_CORE,
    ) = InstrumentMeta(
        instId = "BTC-USDT",
        symbol = "BTC",
        tickSz = tick,
        lotSz = lot,
        minSz = minSz,
        listTimeMillis = null,
        liquidityTier = tier,
    )

    private fun entryPlan(levels: List<Pair<Double, Double>>, total: Double = 1000.0): BottomBatchPlan {
        val tiers = levels.mapIndexed { index, (price, amount) ->
            BottomBatchTier(
                level = index + 1,
                allocationPercent = 25,
                drawdownPercent = index * 5,
                limitPrice = price,
                allocatedUsdt = amount,
                quantity = amount / price,
            )
        }
        return BottomBatchPlan(
            symbol = "BTC",
            basePrice = 50_000.0,
            totalFundsUsdt = total,
            tiers = tiers,
            averageCost = 45_000.0,
            totalQuantity = total / 45_000.0,
            safetyDiscountPercent = 15.0,
        )
    }

    @Test
    fun bigDecimalStepAlignmentIsExactFloorAndCeiling() {
        assertEquals(
            "45223.3",
            CostAwareExecutionOverlay.alignDown(BigDecimal("45223.32"), BigDecimal("0.1")).toPlainString(),
        )
        assertEquals(
            "45223.4",
            CostAwareExecutionOverlay.alignUp(BigDecimal("45223.32"), BigDecimal("0.1")).toPlainString(),
        )
        assertEquals(
            "0.0012",
            CostAwareExecutionOverlay.alignDown(BigDecimal("0.00129"), BigDecimal("0.0001")).toPlainString(),
        )
        assertEquals(
            "0.01",
            CostAwareExecutionOverlay.alignDown(BigDecimal("0.019"), BigDecimal("0.01")).toPlainString(),
        )
    }

    @Test
    fun entryOverlayIsFullyExecutableUnderNormalPrecision() {
        val plan = requireNotNull(BottomBatchCalculator.calculate(
            symbol = "BTC",
            basePrice = 50_000.0,
            totalFundsUsdt = 1000.0,
        ))
        val overlay = CostAwareExecutionOverlay.evaluateEntry(
            plan = plan,
            meta = meta(tick = "0.1", lot = "0.000001", minSz = "0.00001"),
            region = OkxAccountRegion.GLOBAL_REGULAR,
            fillMode = ExecutionFillMode.MAKER_LIMIT,
        )
        assertEquals(4, overlay.executableCount)
        assertEquals(0, overlay.skippedCount)
        assertTrue(overlay.usesExchangePrecision)
        assertEquals(1000.0, overlay.plannedNotionalUsdt, 1e-9)
        assertTrue(overlay.executedNotionalUsdt > 999.0)
        assertTrue(overlay.executionRatio > 0.999)
        assertTrue(overlay.totalFeeUsdt > 0.0)
        assertEquals(0.0, overlay.totalSlippageUsdt, 1e-12) // maker limit, no slippage
        assertEquals(8.0, overlay.totalFrictionBps, 1e-9)
        assertNotNull(overlay.netEffectiveAvgPrice)
        // Net avg includes 8 bps maker fee -> slightly above the gross weighted average.
        assertTrue(overlay.netEffectiveAvgPrice!! > plan.averageCost)
        assertFalse(overlay.recommendTwap)
        // Buy prices are aligned down to the 0.1 tick: alignedPrice / tick is an integer.
        overlay.tiers.forEach { tier ->
            val steps = tier.alignedPrice / 0.1
            assertEquals(kotlin.math.round(steps).toDouble(), steps, 1e-6)
            val qtySteps = tier.alignedQuantity / 0.000001
            assertEquals(kotlin.math.round(qtySteps).toDouble(), qtySteps, 1e-4)
        }
    }

    @Test
    fun dustFromDeepTiersIsCarriedIntoNearestExecutableTier() {
        // 10 USDT total on BTC @50k gives ~0.0002 base; minSz 0.00015 rejects each single
        // tier slice but the carried 10 USDT at level 1 can satisfy it.
        val plan = entryPlan(
            levels = listOf(
                50_000.0 to 1.5,
                47_500.0 to 2.0,
                45_000.0 to 3.0,
                42_500.0 to 3.5,
            ),
            total = 10.0,
        )
        val overlay = CostAwareExecutionOverlay.evaluateEntry(
            plan = plan,
            meta = meta(tick = "0.1", lot = "0.00001", minSz = "0.00019"),
            region = OkxAccountRegion.GLOBAL_REGULAR,
            fillMode = ExecutionFillMode.MAKER_LIMIT,
        )
        assertEquals(1, overlay.executableCount)
        assertEquals(3, overlay.skippedCount)
        val level1 = overlay.tiers.first { it.level == 1 }
        assertTrue(level1.executable)
        assertTrue("level 1 must show carried dust", level1.carriedDust)
        assertEquals(10.0, level1.plannedUsdt, 1e-9)
        assertTrue(overlay.tiers.filter { !it.executable }.all { it.skipReason?.contains("minSz") == true })
        assertTrue(overlay.executionRatio > 0.99)
        assertTrue(overlay.residualUsdt < 0.5)
    }

    @Test
    fun allSkippedWhenEvenAggregatedBudgetIsBelowMinSz() {
        val plan = entryPlan(listOf(50_000.0 to 5.0, 47_500.0 to 5.0), total = 10.0)
        val overlay = CostAwareExecutionOverlay.evaluateEntry(
            plan = plan,
            meta = meta(minSz = "1.0"),
        )
        assertEquals(0, overlay.executableCount)
        assertEquals(2, overlay.skippedCount)
        assertEquals(0.0, overlay.executionRatio, 1e-12)
        assertEquals(10.0, overlay.residualUsdt, 1e-9)
        assertTrue(overlay.tiers.first { it.level == 1 }.carriedDust)
    }

    @Test
    fun stressRegionFeeTriggersTwapAndTakerSlippage() {
        val plan = requireNotNull(BottomBatchCalculator.calculate("BTC", 50_000.0, 1000.0))
        val overlay = CostAwareExecutionOverlay.evaluateEntry(
            plan = plan,
            meta = meta(tick = "0.1", lot = "0.000001", minSz = "0.00001", tier = AssetLiquidityTier.TIER_3_ALT),
            region = OkxAccountRegion.AUSTRALIA_REGULAR,
            fillMode = ExecutionFillMode.TAKER_MARKET,
        )
        // 0.70% fee + 40 bps slippage = 110 bps one way
        assertEquals(110.0, overlay.totalFrictionBps, 1e-9)
        assertTrue(overlay.totalSlippageUsdt > 0.0)
        assertTrue(overlay.recommendTwap)
        assertTrue(overlay.twapReason!!.contains(">35 bps"))
        assertTrue(overlay.netEffectiveAvgPrice!! > plan.averageCost)
    }

    @Test
    fun tailBrakeMarksTwapReasonEvenAtLowFriction() {
        val plan = requireNotNull(BottomBatchCalculator.calculate("BTC", 50_000.0, 1000.0))
        val overlay = CostAwareExecutionOverlay.evaluateEntry(
            plan = plan,
            meta = meta(tick = "0.1", lot = "0.000001", minSz = "0.00001"),
            tailBrakeActive = true,
        )
        assertTrue(overlay.recommendTwap)
        assertTrue(overlay.twapReason!!.contains("禁止加仓"))
    }

    @Test
    fun distributionOverlayNetsFeesSlippageAndCarriesDust() {
        val plan = requireNotNull(TopBatchCalculator.calculate(
            symbol = "BTC",
            basePrice = 50_000.0,
            positionInput = 1.0,
            inputIsUsdtValue = false,
        ))
        val overlay = CostAwareExecutionOverlay.evaluateDistribution(
            plan = plan,
            meta = meta(tick = "0.1", lot = "0.001", minSz = "0.05"),
            region = OkxAccountRegion.GLOBAL_REGULAR,
            fillMode = ExecutionFillMode.TAKER_MARKET,
        )
        assertEquals(3, overlay.executableCount)
        assertEquals(0, overlay.skippedCount)
        assertEquals(1.0, overlay.plannedQuantity, 1e-9)
        assertEquals(1.0, overlay.totalSoldQuantity, 1e-9)
        assertTrue(overlay.residualQuantity <= 0.002)
        assertTrue(overlay.executionRatio > 0.998)
        assertTrue(overlay.totalFeeUsdt > 0.0)
        assertTrue(overlay.totalSlippageUsdt > 0.0)
        assertTrue(overlay.netProceedsUsdt < plan.totalProceedsUsdt)
        assertTrue(overlay.netAvgSellPrice!! < plan.averageSellPrice)

        // Sell dust carry: 0.08 BTC split as 0.024 / 0.032 / 0.024 all < minSz 0.05,
        // so every slice rolls into level 1 which can satisfy minSz with 0.08.
        val tiny = TopBatchPlan(
            symbol = "BTC",
            basePrice = 50_000.0,
            totalPositionQuantity = 0.08,
            currentPositionValueUsdt = 4_000.0,
            tiers = listOf(
                TopBatchTier(1, 30, 0, 50_000.0, 0.024, 1_200.0),
                TopBatchTier(2, 40, 8, 54_000.0, 0.032, 1_728.0),
                TopBatchTier(3, 30, 15, 57_500.0, 0.024, 1_380.0),
            ),
            averageSellPrice = 53_850.0,
            totalProceedsUsdt = 4_308.0,
        )
        val carried = CostAwareExecutionOverlay.evaluateDistribution(
            plan = tiny,
            meta = meta(tick = "0.1", lot = "0.001", minSz = "0.06"),
        )
        assertEquals(1, carried.executableCount)
        val level1 = carried.tiers.first { it.level == 1 }
        assertTrue(level1.executable)
        assertTrue(level1.carriedDust)
        assertEquals(0.08, level1.alignedQuantity, 1e-9)
        assertTrue(carried.executionRatio > 0.99)
        assertTrue(carried.tiers.filter { !it.executable }.all { it.skipReason?.contains("minSz") == true })
    }
}
