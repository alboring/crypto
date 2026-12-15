package com.cryptoradar.app.domain.model

enum class OkxAccountRegion(
    val wireValue: String,
    val label: String,
    val makerFeeRate: Double,
    val takerFeeRate: Double,
) {
    GLOBAL_REGULAR("global_regular", "全球常规 (M 0.08% / T 0.10%)", 0.0008, 0.0010),
    GLOBAL_VIP1("global_vip1", "全球 VIP1 (M 0.0675% / T 0.08%)", 0.000675, 0.0008),
    EEA_SPOT_ONLY("eea_spot_only", "欧洲 EEA 纯现货 (M 0.10% / T 0.20%)", 0.0010, 0.0020),
    SINGAPORE_REGULAR("singapore_regular", "新加坡 (M 0.10% / T 0.20%)", 0.0010, 0.0020),
    US_REGULAR("us_regular", "美国常规 (M 0.20% / T 0.35%)", 0.0020, 0.0035),
    AUSTRALIA_REGULAR("australia_regular", "澳大利亚 (M 0.70% / T 0.70%)", 0.0070, 0.0070);

    companion object {
        fun fromWire(raw: String?): OkxAccountRegion =
            entries.firstOrNull { it.wireValue.equals(raw?.trim(), ignoreCase = true) }
                ?: GLOBAL_REGULAR
    }
}

enum class ExecutionFillMode(val wireValue: String, val label: String) {
    MAKER_LIMIT("maker", "限价 Maker"),
    TAKER_MARKET("taker", "市价 Taker");

    companion object {
        fun fromWire(raw: String?): ExecutionFillMode =
            entries.firstOrNull { it.wireValue.equals(raw?.trim(), ignoreCase = true) }
                ?: MAKER_LIMIT
    }
}

data class AlignedCostTier(
    val level: Int,
    /** Planned budget for this tier after dust carry-forward from deeper tiers. */
    val plannedUsdt: Double,
    val alignedPrice: Double,
    val alignedQuantity: Double,
    val alignedNotionalUsdt: Double,
    val feeUsdt: Double,
    val slippageUsdt: Double,
    val executable: Boolean,
    /** True when a deeper tier's sub-minSz budget was rolled into this (nearer) tier. */
    val carriedDust: Boolean = false,
    val skipReason: String? = null,
)

data class CostAwareEntryOverlay(
    val symbol: String,
    val region: OkxAccountRegion,
    val fillMode: ExecutionFillMode,
    val liquidityTier: AssetLiquidityTier,
    val usesExchangePrecision: Boolean,
    val tickSz: String?,
    val lotSz: String?,
    val minSz: String?,
    val tiers: List<AlignedCostTier>,
    val executableCount: Int,
    val skippedCount: Int,
    val plannedNotionalUsdt: Double,
    val executedNotionalUsdt: Double,
    val totalNotionalUsdt: Double,
    val totalQuantity: Double,
    val totalFeeUsdt: Double,
    val totalSlippageUsdt: Double,
    val residualUsdt: Double,
    /** executedNotionalUsdt / plannedNotionalUsdt in [0,1]; surfaces silent under-execution. */
    val executionRatio: Double,
    val netEffectiveAvgPrice: Double?,
    val totalFrictionBps: Double,
    val recommendTwap: Boolean,
    val twapReason: String?,
)

data class CostAwareDistributionOverlay(
    val symbol: String,
    val region: OkxAccountRegion,
    val fillMode: ExecutionFillMode,
    val liquidityTier: AssetLiquidityTier,
    val usesExchangePrecision: Boolean,
    val tickSz: String?,
    val lotSz: String?,
    val minSz: String?,
    val tiers: List<AlignedCostTier>,
    val executableCount: Int,
    val skippedCount: Int,
    val plannedQuantity: Double,
    val grossProceedsUsdt: Double,
    val totalFeeUsdt: Double,
    val totalSlippageUsdt: Double,
    val netProceedsUsdt: Double,
    val netAvgSellPrice: Double?,
    val totalSoldQuantity: Double,
    val residualQuantity: Double,
    val executionRatio: Double,
    val totalFrictionBps: Double,
    val recommendTwap: Boolean,
    val twapReason: String?,
)

data class PortfolioAllocationItem(
    val symbol: String,
    /** Per-asset S1+ reference cap after trend / vol ceiling / risk budget. */
    val rawCapWeight: Double,
    /** Weight after portfolio gross cap and portfolio vol-ceiling scaling. */
    val normalizedWeight: Double,
    val allocatedBudgetUsdt: Double?,
    val capReason: String,
    /** Effective volatility used in the portfolio upper-bound check. */
    val effectiveVolAnnualized: Double = 0.0,
    /** Tail brake blocks new adds for this symbol (hold / trim only). */
    val noAddAllowed: Boolean = false,
)

data class PortfolioRiskSummary(
    val totalAllocatedWeight: Double,
    val cashReserveWeight: Double,
    val totalBudgetUsdt: Double?,
    val allocatedBudgetUsdt: Double?,
    val cashReserveUsdt: Double?,
    val items: List<PortfolioAllocationItem>,
    /** Volatility ceiling configured for S1+ (not a target that can lever up). */
    val targetVolCeiling: Double = 0.40,
    /** Conservative upper bound with correlation = 1: sum(w_i * sigma_eff,i). */
    val estimatedVolUpperBound: Double = 0.0,
    /** True when portfolio gross > 100% and was scaled down. */
    val grossCapApplied: Boolean = false,
    /** True when the correlation-1 vol upper bound exceeded the ceiling and was scaled down. */
    val volCeilingApplied: Boolean = false,
)
