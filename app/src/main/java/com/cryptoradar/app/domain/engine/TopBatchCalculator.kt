package com.cryptoradar.app.domain.engine

import com.cryptoradar.app.domain.model.TopBatchPlan
import com.cryptoradar.app.domain.model.TopBatchTier
import com.cryptoradar.app.domain.model.AiSuggestedTier
import kotlin.math.roundToInt

/** Three-level distribution plan. Fees and slippage are not included. */
object TopBatchCalculator {

    private val allocationPercents = listOf(30, 40, 30)
    private val risePercents = listOf(0, 8, 15)

    fun parsePositionInput(raw: String): Double? {
        val cleaned = raw.trim().replace(",", "")
        if (cleaned.isEmpty() || cleaned == ".") return null
        return cleaned.toDoubleOrNull()?.takeIf { it.isFinite() && it > 0.0 }
    }

    /** If [inputIsUsdtValue] is true, converts current position value to coin quantity at P0. */
    fun calculate(
        symbol: String,
        basePrice: Double,
        positionInput: Double,
        inputIsUsdtValue: Boolean = false,
        tierOverrides: List<AiSuggestedTier>? = null,
    ): TopBatchPlan? {
        if (!basePrice.isFinite() || basePrice <= 0.0) return null
        if (!positionInput.isFinite() || positionInput <= 0.0) return null
        if (tierOverrides != null && !tierOverrides.isValidAiTierSet()) return null

        val totalQuantity = if (inputIsUsdtValue) positionInput / basePrice else positionInput
        if (!totalQuantity.isFinite() || totalQuantity <= 0.0) return null
        val currentValue = totalQuantity * basePrice
        if (!currentValue.isFinite() || currentValue <= 0.0) return null

        val weights = tierOverrides?.let(::normalizedWeights) ?: allocationPercents.map(Int::toDouble)
        val discounts = tierOverrides?.map { it.discount } ?: risePercents.map { -it.toDouble() }
        val tiers = weights.mapIndexed { index, weightPercent ->
            val discountPercent = discounts[index]
            val targetPrice = basePrice * (1.0 - discountPercent / 100.0)
            val quantity = totalQuantity * weightPercent / 100.0
            val proceedsUsdt = quantity * targetPrice
            if (!targetPrice.isFinite() || !quantity.isFinite() || !proceedsUsdt.isFinite()) {
                return null
            }
            TopBatchTier(
                level = index + 1,
                allocationPercent = weightPercent.roundToInt(),
                risePercent = (-discountPercent).roundToInt(),
                targetPrice = targetPrice,
                quantity = quantity,
                proceedsUsdt = proceedsUsdt,
                discountPercent = discountPercent,
                weightPercent = weightPercent,
            )
        }
        val soldQuantity = tiers.sumOf { it.quantity }
        val totalProceeds = tiers.sumOf { it.proceedsUsdt }
        if (!soldQuantity.isFinite() || soldQuantity <= 0.0) return null
        if (!totalProceeds.isFinite() || totalProceeds <= 0.0) return null

        return TopBatchPlan(
            symbol = symbol,
            basePrice = basePrice,
            totalPositionQuantity = totalQuantity,
            currentPositionValueUsdt = currentValue,
            tiers = tiers,
            averageSellPrice = totalProceeds / soldQuantity,
            totalProceedsUsdt = totalProceeds,
        )
    }

    private fun List<AiSuggestedTier>.isValidAiTierSet(): Boolean =
        size in 2..6 && all {
            it.discount.isFinite() && it.discount in -80.0..95.0 &&
                it.weight.isFinite() && it.weight > 0.0
        } && sumOf { it.weight }.isFinite() && sumOf { it.weight } > 0.0

    private fun normalizedWeights(tiers: List<AiSuggestedTier>): List<Double> {
        val totalWeight = tiers.sumOf { it.weight }
        return tiers.map { it.weight * 100.0 / totalWeight }
    }
}
