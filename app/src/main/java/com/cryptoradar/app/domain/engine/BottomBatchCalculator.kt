package com.cryptoradar.app.domain.engine

import com.cryptoradar.app.domain.model.BottomBatchPlan
import com.cryptoradar.app.data.local.CryptoRadarSettings
import com.cryptoradar.app.domain.model.BottomBatchTier
import com.cryptoradar.app.domain.model.AiSuggestedTier
import kotlin.math.floor
import kotlin.math.roundToInt

/** Four-level pyramid left-side limit order plan; fees and slippage are not included. */
object BottomBatchCalculator {

    private val allocationPercents = listOf(15, 20, 30, 35)
    private val defaultDrawdownPercents = listOf(0, 5, 10, 15)

    fun parseTotalFundsInput(raw: String): Double? {
        val cleaned = raw.trim().replace(",", "")
        if (cleaned.isEmpty() || cleaned == ".") return null
        return cleaned.toDoubleOrNull()?.takeIf { it.isFinite() && it > 0.0 }
    }

    fun calculate(
        symbol: String,
        basePrice: Double,
        totalFundsUsdt: Double,
        firstOrderDiscountPercent: Int = CryptoRadarSettings.DEFAULT_BATCH_FIRST_ORDER_DISCOUNT_PERCENT,
        stepDeclinePercent: Int = CryptoRadarSettings.DEFAULT_BATCH_STEP_DECLINE_PERCENT,
        tierCount: Int = CryptoRadarSettings.DEFAULT_BATCH_TIER_COUNT,
        tierOverrides: List<AiSuggestedTier>? = null,
    ): BottomBatchPlan? {
        if (!basePrice.isFinite() || basePrice <= 0.0) return null
        if (!totalFundsUsdt.isFinite() || totalFundsUsdt <= 0.0) return null
        if (firstOrderDiscountPercent !in 0..10 || stepDeclinePercent !in 1..10 || tierCount !in 2..6) return null
        if (tierOverrides != null && !tierOverrides.isValidAiTierSet()) return null

        val effectiveTierCount = tierOverrides?.size ?: tierCount
        val allocations = if (tierOverrides == null) {
            allocationPercentsFor(tierCount).map(Int::toDouble)
        } else {
            normalizedWeights(tierOverrides)
        }
        val drawdowns = if (tierOverrides != null) {
            tierOverrides.map { it.discount }
        } else if (
            tierCount == defaultDrawdownPercents.size &&
            firstOrderDiscountPercent == 0 &&
            stepDeclinePercent == 5
        ) {
            defaultDrawdownPercents.map(Int::toDouble)
        } else {
            List(tierCount) { index -> (firstOrderDiscountPercent + index * stepDeclinePercent).toDouble() }
        }
        val tiers = allocations.mapIndexed { index, allocationPercent ->
            val drawdownPercent = drawdowns[index]
            val limitPrice = basePrice * (1.0 - drawdownPercent / 100.0)
            val allocatedUsdt = totalFundsUsdt * allocationPercent / 100.0
            if (!limitPrice.isFinite() || limitPrice <= 0.0 || !allocatedUsdt.isFinite() || allocatedUsdt <= 0.0) {
                return null
            }
            BottomBatchTier(
                level = index + 1,
                allocationPercent = allocationPercent.roundToInt(),
                drawdownPercent = drawdownPercent.roundToInt(),
                limitPrice = limitPrice,
                allocatedUsdt = allocatedUsdt,
                quantity = allocatedUsdt / limitPrice,
                discountPercent = drawdownPercent,
                weightPercent = allocationPercent,
            )
        }
        if (tiers.size != effectiveTierCount) return null
        val totalQuantity = tiers.sumOf { it.quantity }
        if (!totalQuantity.isFinite() || totalQuantity <= 0.0) return null
        val averageCost = totalFundsUsdt / totalQuantity

        return BottomBatchPlan(
            symbol = symbol,
            basePrice = basePrice,
            totalFundsUsdt = totalFundsUsdt,
            tiers = tiers,
            averageCost = averageCost,
            totalQuantity = totalQuantity,
            safetyDiscountPercent = (basePrice - averageCost) / basePrice * 100.0,
        )
    }

    private fun allocationPercentsFor(tierCount: Int): List<Int> {
        if (tierCount == allocationPercents.size) return allocationPercents
        val weights = (1..tierCount).map { it.toDouble() }
        val totalWeight = weights.sum()
        val exactPercents = weights.map { it * 100.0 / totalWeight }
        val result = exactPercents.map { floor(it).toInt() }.toMutableList()
        var remaining = 100 - result.sum()
        exactPercents.indices
            .sortedByDescending { exactPercents[it] - result[it] }
            .forEach { index ->
                if (remaining > 0) {
                    result[index] += 1
                    remaining -= 1
                }
            }
        return result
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
