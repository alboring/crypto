package com.cryptoradar.app.domain.model

data class TopBatchTier(
    val level: Int,
    val allocationPercent: Int,
    val risePercent: Int,
    val targetPrice: Double,
    val quantity: Double,
    val proceedsUsdt: Double,
    val discountPercent: Double = -risePercent.toDouble(),
    val weightPercent: Double = allocationPercent.toDouble(),
)

data class TopBatchPlan(
    val symbol: String,
    val basePrice: Double,
    val totalPositionQuantity: Double,
    val currentPositionValueUsdt: Double,
    val tiers: List<TopBatchTier>,
    val averageSellPrice: Double,
    val totalProceedsUsdt: Double,
)
