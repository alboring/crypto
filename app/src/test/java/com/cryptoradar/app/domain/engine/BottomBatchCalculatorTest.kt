package com.cryptoradar.app.domain.engine

import com.cryptoradar.app.domain.model.AiSuggestedTier
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BottomBatchCalculatorTest {

    @Test
    fun `calculates four pyramid tiers with exact allocations and drawdowns`() {
        val plan = requireNotNull(
            BottomBatchCalculator.calculate(symbol = "BTC", basePrice = 100.0, totalFundsUsdt = 1000.0),
        )

        assertEquals(listOf(15, 20, 30, 35), plan.tiers.map { it.allocationPercent })
        assertEquals(listOf(0, 5, 10, 15), plan.tiers.map { it.drawdownPercent })
        assertEquals(listOf(100.0, 95.0, 90.0, 85.0), plan.tiers.map { it.limitPrice })
        assertEquals(listOf(150.0, 200.0, 300.0, 350.0), plan.tiers.map { it.allocatedUsdt })
        assertEquals(100, plan.tiers.sumOf { it.allocationPercent })
        assertEquals(1000.0, plan.tiers.sumOf { it.allocatedUsdt }, 1e-9)
    }

    @Test
    fun `average cost is total funds divided by accumulated quantity`() {
        val plan = requireNotNull(
            BottomBatchCalculator.calculate(symbol = "ETH", basePrice = 100.0, totalFundsUsdt = 1000.0),
        )
        val expectedQuantity = 150.0 / 100.0 + 200.0 / 95.0 + 300.0 / 90.0 + 350.0 / 85.0
        val expectedAverage = 1000.0 / expectedQuantity

        assertEquals(expectedQuantity, plan.totalQuantity, 1e-12)
        assertEquals(expectedAverage, plan.averageCost, 1e-12)
        assertEquals((100.0 - expectedAverage) / 100.0 * 100.0, plan.safetyDiscountPercent, 1e-12)
        assertTrue(plan.averageCost < 100.0)
        assertTrue(plan.safetyDiscountPercent > 0.0)
    }

    @Test
    fun `scaling funds scales quantities without changing average cost`() {
        val small = requireNotNull(BottomBatchCalculator.calculate("SOL", 40.0, 1000.0))
        val large = requireNotNull(BottomBatchCalculator.calculate("SOL", 40.0, 2500.0))

        assertEquals(small.totalQuantity * 2.5, large.totalQuantity, 1e-12)
        assertEquals(small.averageCost, large.averageCost, 1e-12)
        assertEquals(small.safetyDiscountPercent, large.safetyDiscountPercent, 1e-12)
    }

    @Test
    fun `rejects nonpositive and nonfinite inputs`() {
        assertNull(BottomBatchCalculator.calculate("BTC", 0.0, 1000.0))
        assertNull(BottomBatchCalculator.calculate("BTC", 100.0, 0.0))
        assertNull(BottomBatchCalculator.calculate("BTC", Double.NaN, 1000.0))
        assertNull(BottomBatchCalculator.calculate("BTC", 100.0, Double.POSITIVE_INFINITY))
    }

    @Test
    fun `parseTotalFundsInput safely rejects empty, dot, zero, and negative strings`() {
        assertNull(BottomBatchCalculator.parseTotalFundsInput(""))
        assertNull(BottomBatchCalculator.parseTotalFundsInput("   "))
        assertNull(BottomBatchCalculator.parseTotalFundsInput("."))
        assertNull(BottomBatchCalculator.parseTotalFundsInput("0"))
        assertNull(BottomBatchCalculator.parseTotalFundsInput("-50"))
        assertNull(BottomBatchCalculator.parseTotalFundsInput("NaN"))
        assertEquals(1250.5, requireNotNull(BottomBatchCalculator.parseTotalFundsInput(" 1,250.5 ")), 1e-9)
    }

    @Test
    fun `AI entry overrides must be ordered at or below P0`() {
        val valid = listOf(AiSuggestedTier(0.0, 50.0), AiSuggestedTier(5.0, 50.0))
        val aboveBase = listOf(AiSuggestedTier(-1.0, 50.0), AiSuggestedTier(5.0, 50.0))
        val reversed = listOf(AiSuggestedTier(5.0, 50.0), AiSuggestedTier(0.0, 50.0))

        assertTrue(BottomBatchCalculator.calculate("BTC", 100.0, 1000.0, tierOverrides = valid) != null)
        assertNull(BottomBatchCalculator.calculate("BTC", 100.0, 1000.0, tierOverrides = aboveBase))
        assertNull(BottomBatchCalculator.calculate("BTC", 100.0, 1000.0, tierOverrides = reversed))
    }
}
