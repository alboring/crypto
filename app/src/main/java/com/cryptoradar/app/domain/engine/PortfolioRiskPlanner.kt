package com.cryptoradar.app.domain.engine

import com.cryptoradar.app.domain.model.PortfolioAllocationItem
import com.cryptoradar.app.domain.model.PortfolioRiskSummary
import com.cryptoradar.app.domain.model.RebalanceAdvice
import com.cryptoradar.app.domain.model.TrendVolPositionCap
import kotlin.math.max
import kotlin.math.min

/**
 * L3 Portfolio S1+ risk aggregator (CryptoRadar App 2.1).
 *
 * Turns per-asset S1+ reference caps into one portfolio summary using only explicit rules
 * (Deep Evaluation P0-2, P0-3, P1-3, P1-6):
 *  1. Per-asset weights already include trend filter, vol ceiling and the strategic risk
 *     budget b_i; there is no separate hidden cap claim.
 *  2. Total gross exposure is capped at 100% (`grossCapApplied`).
 *  3. Portfolio volatility check uses a conservative correlation = 1 upper bound:
 *     `sigma_p_upper = sum(w_i * sigma_eff,i)`. If it exceeds the vol ceiling, all weights
 *     are scaled down proportionally (`volCeilingApplied`). This makes the ceiling a real
 *     portfolio-level constraint instead of a per-asset-only promise.
 *  4. Rebalance advice compares the target gross weight against the user's locally entered
 *     position, using a friction-aware deadband
 *     `max(5%, roundTripFrictionRate * 5)` (P1-3), and blocks adds while tail brake is on.
 */
object PortfolioRiskPlanner {

    const val BASE_REBALANCE_DEADBAND = 0.05
    const val FRICTION_SAFETY_MULTIPLIER = 5.0

    fun summarize(
        capsBySymbol: Map<String, TrendVolPositionCap>,
        totalBudgetUsdt: Double? = null,
        targetVolCeiling: Double = UnifiedTrendVolEngine.DEFAULT_TARGET_VOL,
    ): PortfolioRiskSummary {
        val cleanBudget = totalBudgetUsdt?.takeIf { it.isFinite() && it > 0.0 }
        val ceiling = UnifiedTrendVolEngine.sanitizeTargetVolCeiling(targetVolCeiling)
        if (capsBySymbol.isEmpty()) {
            return PortfolioRiskSummary(
                totalAllocatedWeight = 0.0,
                cashReserveWeight = 1.0,
                totalBudgetUsdt = cleanBudget,
                allocatedBudgetUsdt = cleanBudget?.let { 0.0 },
                cashReserveUsdt = cleanBudget,
                items = emptyList(),
                targetVolCeiling = ceiling,
                estimatedVolUpperBound = 0.0,
            )
        }

        val rawBySymbol = capsBySymbol.mapValues { (_, cap) -> cap.targetWeight.coerceIn(0.0, 1.0) }
        val rawGross = rawBySymbol.values.sum()
        val grossScale = if (rawGross > 1.0) 1.0 / rawGross else 1.0
        val grossCapApplied = rawGross > 1.0

        val volUpperBeforeCeiling = capsBySymbol.entries.sumOf { (symbol, cap) ->
            rawBySymbol.getValue(symbol) * grossScale * cap.sigmaEff.coerceAtLeast(0.0)
        }
        val volScale = if (volUpperBeforeCeiling > ceiling && volUpperBeforeCeiling > 0.0) {
            ceiling / volUpperBeforeCeiling
        } else {
            1.0
        }
        val volCeilingApplied = volScale < 1.0

        val items = capsBySymbol.entries
            .sortedByDescending { rawBySymbol.getValue(it.key) }
            .map { (symbol, cap) ->
                val raw = rawBySymbol.getValue(symbol)
                val normalized = (raw * grossScale * volScale).coerceIn(0.0, 1.0)
                PortfolioAllocationItem(
                    symbol = symbol,
                    rawCapWeight = raw,
                    normalizedWeight = normalized,
                    allocatedBudgetUsdt = cleanBudget?.let { it * normalized },
                    capReason = cap.capBindReason.label,
                    effectiveVolAnnualized = cap.sigmaEff,
                    noAddAllowed = cap.noAddAllowed,
                )
            }

        val totalAllocatedWeight = items.sumOf { it.normalizedWeight }.coerceIn(0.0, 1.0)
        val cashReserveWeight = max(0.0, 1.0 - totalAllocatedWeight)
        val estimatedVolUpperBound = items.sumOf { it.normalizedWeight * it.effectiveVolAnnualized }
        return PortfolioRiskSummary(
            totalAllocatedWeight = totalAllocatedWeight,
            cashReserveWeight = cashReserveWeight,
            totalBudgetUsdt = cleanBudget,
            allocatedBudgetUsdt = cleanBudget?.let { it * totalAllocatedWeight },
            cashReserveUsdt = cleanBudget?.let { it * cashReserveWeight },
            items = items,
            targetVolCeiling = ceiling,
            estimatedVolUpperBound = estimatedVolUpperBound,
            grossCapApplied = grossCapApplied,
            volCeilingApplied = volCeilingApplied,
        )
    }

    /**
     * Friction-aware rebalance rule (P1-3). `roundTripFrictionBps` is the estimated
     * round-trip cost (fees + slippage). The trade is only suggested when the target /
     * current gap is at least `max(5%, roundTripFrictionRate * 5)` and no add-block applies.
     */
    fun assessRebalance(
        summary: PortfolioRiskSummary,
        currentPositionUsdt: Double? = null,
        roundTripFrictionBps: Double? = null,
    ): RebalanceAdvice {
        val budget = summary.totalBudgetUsdt?.takeIf { it.isFinite() && it > 0.0 }
        val position = currentPositionUsdt?.takeIf { it.isFinite() && it >= 0.0 }
        val currentWeight = if (budget != null && position != null) {
            (position / budget).coerceIn(0.0, 1.0)
        } else {
            null
        }
        val frictionBps = roundTripFrictionBps?.takeIf { it.isFinite() && it >= 0.0 }
        val frictionRate = frictionBps?.div(10_000.0)
        val deadband = max(
            BASE_REBALANCE_DEADBAND,
            (frictionRate ?: 0.0) * FRICTION_SAFETY_MULTIPLIER,
        )
        val current = currentWeight ?: 0.0
        val delta = currentWeight?.let { summary.totalAllocatedWeight - it }
        val additionsBlocked = summary.items.isNotEmpty() &&
            summary.items.all { it.noAddAllowed } &&
            delta != null && delta > 0.0
        val shouldRebalance = when {
            delta == null -> false
            kotlin.math.abs(delta) < deadband && !(summary.totalAllocatedWeight == 0.0 && current > 0.01) -> false
            additionsBlocked -> false
            else -> true
        }
        val reason = when {
            delta == null -> "未填写本地总预算/当前持仓，仅展示比例，不判断是否调仓"
            abs(delta) < deadband -> "目标与当前仓位差 ${formatPct(delta)}，低于摩擦死区 ${formatPct(deadband)}，建议持有不动"
            additionsBlocked -> "3σ 尾部刹车期间禁止加仓，仅允许维持或分批减仓"
            else -> "仓位差 ${formatPct(delta)} 超过死区 ${formatPct(deadband)}，可按分批限价计划人工调整"
        }
        return RebalanceAdvice(
            hasCurrentPosition = currentWeight != null,
            currentInvestedWeight = currentWeight,
            targetInvestedWeight = summary.totalAllocatedWeight,
            deltaWeight = delta,
            deadbandWeight = deadband,
            roundTripFrictionBps = frictionBps,
            additionsBlocked = additionsBlocked,
            shouldRebalance = shouldRebalance,
            reason = reason,
        )
    }

    /**
     * Estimates a round-trip friction rate in bps for the given region / fill / tier so the
     * rebalance deadband and UI can share one number.
     */
    fun estimateRoundTripFrictionBps(
        region: com.cryptoradar.app.domain.model.OkxAccountRegion,
        fillMode: com.cryptoradar.app.domain.model.ExecutionFillMode,
        liquidityTier: com.cryptoradar.app.domain.model.AssetLiquidityTier,
    ): Double {
        val feeRate = if (fillMode == com.cryptoradar.app.domain.model.ExecutionFillMode.MAKER_LIMIT) {
            region.makerFeeRate
        } else {
            region.takerFeeRate
        }
        val slippageRate = if (fillMode == com.cryptoradar.app.domain.model.ExecutionFillMode.MAKER_LIMIT) {
            0.0
        } else {
            liquidityTier.defaultSlippageBps / 10_000.0
        }
        return (feeRate + slippageRate) * 2.0 * 10_000.0
    }

    private fun abs(value: Double): Double = kotlin.math.abs(value)

    private fun formatPct(weight: Double): String =
        String.format(java.util.Locale.US, "%+.1f%%", weight * 100.0)
}
