package com.cryptoradar.app.domain.engine

import com.cryptoradar.app.domain.model.AiSuggestedTier

/** Validates AI supplied tiers against the calculator's direction and price semantics. */
object AiTierSetValidator {
    fun isValidEntry(tiers: List<AiSuggestedTier>): Boolean =
        isValid(tiers, minimumDiscount = 0.0, maximumDiscount = 95.0, descendingDiscounts = false)

    fun isValidDistribution(tiers: List<AiSuggestedTier>): Boolean =
        isValid(tiers, minimumDiscount = -80.0, maximumDiscount = 0.0, descendingDiscounts = true)

    private fun isValid(
        tiers: List<AiSuggestedTier>,
        minimumDiscount: Double,
        maximumDiscount: Double,
        descendingDiscounts: Boolean,
    ): Boolean {
        if (tiers.size !in 2..6) return false
        if (tiers.any {
                !it.discount.isFinite() || it.discount !in minimumDiscount..maximumDiscount ||
                    !it.weight.isFinite() || it.weight <= 0.0 || it.weight > 1_000.0
            }
        ) return false
        val totalWeight = tiers.sumOf { it.weight }
        if (!totalWeight.isFinite() || totalWeight <= 0.0) return false
        return tiers.zipWithNext().all { (first, second) ->
            if (descendingDiscounts) first.discount >= second.discount
            else first.discount <= second.discount
        }
    }
}
