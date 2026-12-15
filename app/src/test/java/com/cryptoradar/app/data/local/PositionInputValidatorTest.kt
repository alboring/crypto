package com.cryptoradar.app.data.local

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PositionInputValidatorTest {

    @Test
    fun malformedTextAndNonFiniteValuesAreRejected() {
        assertFalse(PositionInputValidator.parsePositiveBudget(".").ok)
        assertFalse(PositionInputValidator.parsePositiveBudget("-").ok)
        assertFalse(PositionInputValidator.parsePositiveBudget("abc").ok)
        assertFalse(PositionInputValidator.parsePositiveBudget("0").ok)
        assertFalse(PositionInputValidator.parsePositiveBudget("-10").ok)
        assertFalse(PositionInputValidator.parsePositiveBudget("1e999").ok)
        assertFalse(PositionInputValidator.parsePositiveBudget("NaN").ok)
        assertTrue(PositionInputValidator.parsePositiveBudget("1000").ok)
        assertEquals(1000.0, PositionInputValidator.parsePositiveBudget("1000").value!!, 1e-9)
    }

    @Test
    fun emptyOptionalInputClearsInsteadOfBecomingZero() {
        val budget = PositionInputValidator.parsePositiveBudget("")
        assertTrue(budget.ok)
        assertNull(budget.value)
        val position = PositionInputValidator.parseNonNegativeAmount("", "当前持仓")
        assertTrue(position.ok)
        assertNull(position.value)
    }

    @Test
    fun costMustBePositive() {
        assertFalse(PositionInputValidator.parsePositiveCost("0").ok)
        assertFalse(PositionInputValidator.parsePositiveCost("-1").ok)
        assertFalse(PositionInputValidator.parsePositiveCost(".").ok)
        assertEquals(50.0, PositionInputValidator.parsePositiveCost("50").value!!, 1e-9)
    }

    @Test
    fun positionAboveBudgetRejectedUnlessExplicitOptIn() {
        val rejected = PositionInputValidator.validate("1000", "1200", emptyMap(), allowOverBudget = false)
        assertFalse(rejected.ok)
        assertTrue(rejected.errors.any { it.contains("允许超预算持仓") })
        val allowed = PositionInputValidator.validate("1000", "1200", emptyMap(), allowOverBudget = true)
        assertTrue(allowed.ok)
        assertEquals(1200.0, allowed.positionUsdt!!, 1e-9)
    }

    @Test
    fun assetPositionsMustMatchTotalAndBudget() {
        val mismatch = PositionInputValidator.validate(
            budgetRaw = "1000",
            positionRaw = "200",
            assetRawBySymbol = mapOf("BTC" to "400", "ETH" to "100"),
            allowOverBudget = false,
        )
        assertFalse(mismatch.ok)
        assertTrue(mismatch.errors.any { it.contains("不一致") })

        val overBudget = PositionInputValidator.validate(
            budgetRaw = "1000",
            positionRaw = "",
            assetRawBySymbol = mapOf("BTC" to "700", "ETH" to "700"),
            allowOverBudget = false,
        )
        assertFalse(overBudget.ok)

        val ok = PositionInputValidator.validate(
            budgetRaw = "1000",
            positionRaw = "",
            assetRawBySymbol = mapOf("BTC" to "300", "ETH" to "200"),
            allowOverBudget = false,
        )
        assertTrue(ok.ok)
        assertEquals(500.0, ok.positionUsdt!!, 1e-9)
        assertEquals(300.0, ok.assetPositionsUsdt.getValue("BTC"), 1e-9)
    }

    @Test
    fun sanitizerDropsInvalidAssetPositionsAndZeroCost() {
        val normalized = SettingsSanitizer.normalizeAssetPositions(
            mapOf("btc" to 100.0, "ETH" to 0.0, "SOL" to -1.0, "BAD?" to 5.0, "XRP" to Double.NaN),
        )
        assertEquals(mapOf("BTC" to 100.0), normalized)
        assertNull(SettingsSanitizer.normalizeAverageCostUsdt(0.0))
        assertEquals(50.0, SettingsSanitizer.normalizeAverageCostUsdt(50.0)!!, 1e-9)
    }
}
