package com.cryptoradar.app.domain.model

data class BottomBatchTier(
    val level: Int,
    val allocationPercent: Int,
    val drawdownPercent: Int,
    val limitPrice: Double,
    val allocatedUsdt: Double,
    val quantity: Double,
    val discountPercent: Double = drawdownPercent.toDouble(),
    val weightPercent: Double = allocationPercent.toDouble(),
)

data class BottomBatchPlan(
    val symbol: String,
    val basePrice: Double,
    val totalFundsUsdt: Double,
    val tiers: List<BottomBatchTier>,
    val averageCost: Double,
    val totalQuantity: Double,
    val safetyDiscountPercent: Double,
)
