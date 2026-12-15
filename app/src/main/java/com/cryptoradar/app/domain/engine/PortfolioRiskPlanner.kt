package com.cryptoradar.app.domain.engine

import com.cryptoradar.app.domain.model.AssetRebalancePlan
import com.cryptoradar.app.domain.model.AssetRiskAction
import com.cryptoradar.app.domain.model.DataQualityAssessment
import com.cryptoradar.app.domain.model.PortfolioAllocationItem
import com.cryptoradar.app.domain.model.PortfolioRiskSummary
import com.cryptoradar.app.domain.model.RebalanceAdvice
import com.cryptoradar.app.domain.model.RiskAction
import com.cryptoradar.app.domain.model.RiskReason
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
            // App 2.3 fix: over-budget ratios are shown as-is, never truncated to 100%.
            (position / budget).coerceAtLeast(0.0)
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
     * App 2.2 asset-level rebalance plan (Deep Evaluation G / P0-D).
     *
     * Never infers per-asset deltas from a single portfolio total:
     *  - per-asset `deltaWeight_i = targetWeight_i - currentWeight_i`;
     *  - a tail-brake asset can never be added even if another asset can;
     *  - portfolio gross increase requires every positive-delta asset to be allowed;
     *  - missing per-asset holdings → `assetAllocationKnown = false`, no per-asset
     *    buy/sell direction is fabricated (only total exposure delta may be shown);
     *  - insufficient data quality for a symbol → `DATA_HOLD`, keeping last valid state.
     */
    fun buildAssetRebalancePlan(
        summary: PortfolioRiskSummary,
        assetPositionsUsdt: Map<String, Double>? = null,
        totalBudgetUsdt: Double? = null,
        fallbackTotalPositionUsdt: Double? = null,
        roundTripFrictionBps: Double? = null,
        dataQualityBySymbol: Map<String, DataQualityAssessment> = emptyMap(),
        marketDataHoldSymbols: Set<String> = emptySet(),
    ): AssetRebalancePlan {
        val budget = totalBudgetUsdt?.takeIf { it.isFinite() && it > 0.0 }
        val cleanPositions = assetPositionsUsdt
            ?.filterKeys { it.isNotBlank() }
            ?.mapValues { (_, v) -> v }
        val hasAssetPositions = !cleanPositions.isNullOrEmpty() && budget != null
        val deadband = deadbandWeight(roundTripFrictionBps)
        val targetBySymbol = summary.items.associate { it.symbol to it.normalizedWeight }
        val capsBySymbol = summary.items.associateBy { it.symbol }

        if (!hasAssetPositions) {
            val totalCurrent = if (budget != null) {
                fallbackTotalPositionUsdt?.takeIf { it.isFinite() && it >= 0.0 }
                    ?.let { (it / budget).coerceIn(0.0, 1.0) }
            } else {
                null
            }
            val actions = summary.items.map { item ->
                AssetRiskAction(
                    symbol = item.symbol,
                    currentWeight = null,
                    targetWeight = item.normalizedWeight,
                    deltaWeight = null,
                    noAddAllowed = item.noAddAllowed,
                    canAdd = false,
                    canReduce = false,
                    action = RiskAction.DATA_HOLD,
                    reasonCodes = setOf(RiskReason.ASSET_ALLOCATION_UNKNOWN),
                    capReason = item.capReason,
                    dataQualityStatus = dataQualityBySymbol[item.symbol]?.status,
                )
            }
            val portfolioDelta = totalCurrent?.let { summary.totalAllocatedWeight - it }
            return AssetRebalancePlan(
                assetAllocationKnown = false,
                assetAllocationStatus = "ASSET_ALLOCATION_UNKNOWN：未录入逐资产持仓，" +
                    "仅展示目标参考比例" + (if (totalCurrent != null) "与组合总暴露差（不构成逐币调仓建议）" else ""),
                assetActions = actions,
                currentGrossExposure = totalCurrent,
                targetGrossExposure = summary.totalAllocatedWeight,
                portfolioDelta = portfolioDelta,
                portfolioAddAllowed = false,
                portfolioCanReduce = false,
                deadbandWeight = deadband,
                roundTripFrictionBps = roundTripFrictionBps,
                portfolioReasonCodes = setOf(RiskReason.ASSET_ALLOCATION_UNKNOWN),
                summaryText = "未录入逐资产持仓：不生成逐币加仓/减仓方向；" +
                    "仅可核对组合目标总暴露 ${formatPctSimple(summary.totalAllocatedWeight)}",
            )
        }

        val symbols = linkedSetOf<String>().apply {
            addAll(summary.items.map { it.symbol })
            addAll(cleanPositions!!.keys.map { it.trim().uppercase() })
        }
        val actions = symbols.map { symbol ->
            val target = targetBySymbol[symbol]?.takeIf { it.isFinite() } ?: 0.0
            val rawPosition = cleanPositions!![symbol] ?: cleanPositions.entries
                .firstOrNull { it.key.trim().equals(symbol, ignoreCase = true) }?.value
            val capItem = capsBySymbol[symbol]
            val quality = dataQualityBySymbol[symbol]
            val invalidInput = rawPosition != null && (!rawPosition.isFinite() || rawPosition < 0.0)
            val currentWeight = if (invalidInput) {
                null
            } else {
                // App 2.3 fix: no upper clamp; a position above budget stays visible.
                ((rawPosition ?: 0.0) / budget!!).coerceAtLeast(0.0)
            }
            val noAdd = capItem?.noAddAllowed == true
            val qualityHold = symbol in marketDataHoldSymbols ||
                quality?.isUsableForSizing == false
            val delta = currentWeight?.let { target - it }
            val capReason = capItem?.capReason ?: "未在监控列表（目标 0%）"
            when {
                invalidInput -> AssetRiskAction(
                    symbol = symbol,
                    currentWeight = null,
                    targetWeight = target,
                    deltaWeight = null,
                    noAddAllowed = noAdd,
                    canAdd = false,
                    canReduce = false,
                    action = RiskAction.DATA_HOLD,
                    reasonCodes = setOf(RiskReason.POSITION_INPUT_INVALID),
                    capReason = capReason,
                    dataQualityStatus = quality?.status,
                )
                qualityHold -> AssetRiskAction(
                    symbol = symbol,
                    currentWeight = currentWeight,
                    targetWeight = target,
                    deltaWeight = delta,
                    noAddAllowed = noAdd,
                    canAdd = false,
                    canReduce = false,
                    action = RiskAction.DATA_HOLD,
                    reasonCodes = setOf(RiskReason.DATA_QUALITY_NOT_USABLE),
                    capReason = capReason,
                    dataQualityStatus = quality?.status,
                )
                else -> {
                    val d = delta ?: 0.0
                    val current = currentWeight ?: 0.0
                    val action: RiskAction
                    val reasons = linkedSetOf<RiskReason>()
                    var canAdd = false
                    var canReduce = current > 0.0
                    when {
                        d > deadband -> {
                            reasons += RiskReason.UNDER_TARGET
                            if (noAdd) {
                                action = RiskAction.ADD_BLOCKED
                                reasons += RiskReason.TAIL_BRAKE_NO_ADD
                                canAdd = false
                            } else {
                                action = RiskAction.ADD_REFERENCE
                                canAdd = true
                            }
                        }
                        d < -deadband -> {
                            action = RiskAction.REDUCE_ONLY
                            reasons += RiskReason.OVER_TARGET
                            canAdd = false
                            canReduce = true
                        }
                        else -> {
                            action = RiskAction.HOLD
                            reasons += RiskReason.WITHIN_FRICTION_DEADBAND
                            canAdd = false
                            if (noAdd) reasons += RiskReason.TAIL_BRAKE_NO_ADD
                        }
                    }
                    AssetRiskAction(
                        symbol = symbol,
                        currentWeight = currentWeight,
                        targetWeight = target,
                        deltaWeight = d,
                        noAddAllowed = noAdd,
                        canAdd = canAdd,
                        canReduce = canReduce,
                        action = action,
                        reasonCodes = reasons,
                        capReason = capReason,
                        dataQualityStatus = quality?.status,
                    )
                }
            }
        }

        val currentGross = actions.sumOf { it.currentWeight ?: 0.0 }.coerceAtLeast(0.0)
        val targetGross = summary.totalAllocatedWeight
        val portfolioDelta = targetGross - currentGross
        val positiveActions = actions.filter { (it.deltaWeight ?: 0.0) > deadband }
        val dataHoldPresent = actions.any { it.action == RiskAction.DATA_HOLD }
        val additionsBlocked = positiveActions.any { it.action != RiskAction.ADD_REFERENCE }
        val portfolioAddAllowed = portfolioDelta > deadband &&
            positiveActions.isNotEmpty() &&
            !additionsBlocked &&
            !dataHoldPresent &&
            targetGross <= 1.0 + 1e-9
        val portfolioCanReduce = actions.any { it.canReduce && (it.deltaWeight ?: 0.0) < -deadband } ||
            (portfolioDelta < -deadband && actions.any { it.canReduce })
        val portfolioReasons = linkedSetOf<RiskReason>()
        if (summary.grossCapApplied || summary.volCeilingApplied) {
            if (summary.grossCapApplied) portfolioReasons += RiskReason.PORTFOLIO_GROSS_CAP
            if (summary.volCeilingApplied) portfolioReasons += RiskReason.VOL_CEILING_APPLIED
        }
        if (positiveActions.isNotEmpty() && additionsBlocked) {
            portfolioReasons += RiskReason.PORTFOLIO_ADD_BLOCKED
        }
        if (portfolioCanReduce) portfolioReasons += RiskReason.PORTFOLIO_REDUCE_ONLY
        if (dataHoldPresent) portfolioReasons += RiskReason.DATA_QUALITY_NOT_USABLE
        val orderSummary = actions.joinToString("；") { action ->
            val deltaText = action.deltaWeight?.let {
                String.format(java.util.Locale.US, "%+.1f%%", it * 100.0)
            } ?: "—"
            "${action.symbol} ${action.action.label}（Δ $deltaText）"
        }
        val summaryText = buildString {
            append("逐资产参考：")
            append(orderSummary)
            append(" · 组合Δ ")
            append(String.format(java.util.Locale.US, "%+.1f%%", portfolioDelta * 100.0))
            append(" · 组合加仓许可=")
            append(if (portfolioAddAllowed) "允许参考" else "受阻")
            append(" · 摩擦死区 ")
            append(formatPctSimple(deadband))
        }
        return AssetRebalancePlan(
            assetAllocationKnown = true,
            assetAllocationStatus = "ASSET_ALLOCATION_LEDGER：本地逐资产持仓已录入",
            assetActions = actions,
            currentGrossExposure = currentGross,
            targetGrossExposure = targetGross,
            portfolioDelta = portfolioDelta,
            portfolioAddAllowed = portfolioAddAllowed,
            portfolioCanReduce = portfolioCanReduce,
            deadbandWeight = deadband,
            roundTripFrictionBps = roundTripFrictionBps,
            portfolioReasonCodes = portfolioReasons,
            summaryText = summaryText,
        )
    }

    fun deadbandWeight(roundTripFrictionBps: Double?): Double {
        val frictionBps = roundTripFrictionBps?.takeIf { it.isFinite() && it >= 0.0 }
        return max(
            BASE_REBALANCE_DEADBAND,
            (frictionBps ?: 0.0) / 10_000.0 * FRICTION_SAFETY_MULTIPLIER,
        )
    }

    private fun formatPctSimple(weight: Double): String =
        String.format(java.util.Locale.US, "%.1f%%", weight * 100.0)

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
