package com.cryptoradar.app.domain.engine

import com.cryptoradar.app.domain.model.AiSuggestedTier
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TopBatchCalculatorTest {

    @Test
    fun `distribution default sells 30 40 30 at P0 plus eight and fifteen percent`() {
        val plan = requireNotNull(TopBatchCalculator.calculate("BTC", 100.0, 10.0))

        assertEquals(listOf(30, 40, 30), plan.tiers.map { it.allocationPercent })
        listOf(100.0, 108.0, 115.0).forEachIndexed { index, expected ->
            assertEquals(expected, plan.tiers[index].targetPrice, 1e-9)
        }
        assertEquals(10.0, plan.tiers.sumOf { it.quantity }, 1e-9)
        assertTrue(plan.totalProceedsUsdt > 0.0)
    }

    @Test
    fun `USDT input converts to coin quantity and invalid sell tiers are rejected`() {
        val plan = requireNotNull(
            TopBatchCalculator.calculate("ETH", 100.0, 1_000.0, inputIsUsdtValue = true),
        )
        val belowP0 = listOf(AiSuggestedTier(0.0, 50.0), AiSuggestedTier(5.0, 50.0))
        val reversed = listOf(AiSuggestedTier(-8.0, 50.0), AiSuggestedTier(0.0, 50.0))

        assertEquals(10.0, plan.totalPositionQuantity, 1e-9)
        assertNull(TopBatchCalculator.calculate("ETH", 100.0, 1_000.0, tierOverrides = belowP0))
        assertNull(TopBatchCalculator.calculate("ETH", 100.0, 1_000.0, tierOverrides = reversed))
    }
}
