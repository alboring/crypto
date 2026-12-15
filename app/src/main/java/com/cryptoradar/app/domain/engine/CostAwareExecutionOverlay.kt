package com.cryptoradar.app.domain.engine

import com.cryptoradar.app.domain.model.AiSuggestedTier
import com.cryptoradar.app.domain.model.AlignedCostTier
import com.cryptoradar.app.domain.model.AssetLiquidityTier
import com.cryptoradar.app.domain.model.BottomBatchPlan
import com.cryptoradar.app.domain.model.CostAwareDistributionOverlay
import com.cryptoradar.app.domain.model.CostAwareEntryOverlay
import com.cryptoradar.app.domain.model.ExecutionFillMode
import com.cryptoradar.app.domain.model.InstrumentMeta
import com.cryptoradar.app.domain.model.OkxAccountRegion
import com.cryptoradar.app.domain.model.TopBatchPlan
import java.math.BigDecimal
import java.math.RoundingMode
import kotlin.math.max
import kotlin.math.round

/**
 * L4 Cost-Aware Execution & Exchange Precision Overlay (CryptoRadar App 2.1).
 *
 * Advisory limit-order schedule only: it never places orders, never touches a private
 * exchange API and never mutates the underlying batch plan.
 *
 * Deep Evaluation P1-4 / P1-5 fixes:
 *  - All tick/lot alignment uses BigDecimal integer-step arithmetic (`FLOOR` for buy
 *    prices and quantities, `CEILING` for sell prices).
 *  - Sub-minSz dust from a deeper tier is carried forward into the next nearer tier
 *    (higher execution certainty) instead of being silently dropped.
 *  - Residual budget / quantity and the executed ratio are exposed so the UI can say
 *    exactly how much of the plan is executable, and skipped tiers carry a reason.
 *  - Buy fees come out of the received base asset; sell fees come out of USDT proceeds,
 *    matching OKX spot rules.
 */
object CostAwareExecutionOverlay {

    const val TWAP_FRICTION_THRESHOLD_BPS = 35.0
    private const val BPS_MULTIPLIER = 10_000.0

    fun evaluateEntry(
        plan: BottomBatchPlan,
        meta: InstrumentMeta?,
        region: OkxAccountRegion = OkxAccountRegion.GLOBAL_REGULAR,
        fillMode: ExecutionFillMode = ExecutionFillMode.MAKER_LIMIT,
        tailBrakeActive: Boolean = false,
    ): CostAwareEntryOverlay {
        val tierMeta = meta?.liquidityTier ?: PitMarketNormalizer.inferLiquidityTier(plan.symbol)
        val feeRate = if (fillMode == ExecutionFillMode.MAKER_LIMIT) region.makerFeeRate else region.takerFeeRate
        val slippageRate = if (fillMode == ExecutionFillMode.MAKER_LIMIT) {
            0.0
        } else {
            tierMeta.defaultSlippageBps / BPS_MULTIPLIER
        }
        val totalFrictionBps = (feeRate + slippageRate) * BPS_MULTIPLIER

        val tick = meta?.tickSz?.toBigDecimalOrNull()?.takeIf { it > BigDecimal.ZERO }
        val lot = meta?.lotSz?.toBigDecimalOrNull()?.takeIf { it > BigDecimal.ZERO }
        val minSz = meta?.minSz?.toBigDecimalOrNull()?.takeIf { it > BigDecimal.ZERO }

        var carryUsdt = 0.0
        val builtReversed = plan.tiers.sortedByDescending { it.level }.map { tier ->
            val budget = tier.allocatedUsdt + carryUsdt
            val carriedDust = carryUsdt > 0.0
            val alignedPriceDec = alignDown(BigDecimal.valueOf(tier.limitPrice), tick)
            val alignedPrice = alignedPriceDec.toDouble()
            val rawQtyDec = if (alignedPriceDec > BigDecimal.ZERO) {
                BigDecimal.valueOf(budget).divide(alignedPriceDec, 16, RoundingMode.DOWN)
            } else {
                BigDecimal.ZERO
            }
            val alignedQtyDec = alignDown(rawQtyDec, lot)
            val alignedQty = alignedQtyDec.toDouble()
            val belowMinSz = minSz != null && alignedQtyDec < minSz
            val validPrice = alignedPriceDec > BigDecimal.ZERO && alignedPrice > 0.0
            val validQty = alignedQtyDec > BigDecimal.ZERO && alignedQty > 0.0
            if (!validPrice || !validQty || belowMinSz) {
                carryUsdt = budget
                val reason = when {
                    !validPrice -> "限价向下对齐后价格无效"
                    belowMinSz -> "低于最小下单量 minSz=${meta.minSz}"
                    else -> "精度向下取整后数量为 0"
                }
                AlignedCostTier(
                    level = tier.level,
                    plannedUsdt = budget,
                    alignedPrice = alignedPrice,
                    alignedQuantity = 0.0,
                    alignedNotionalUsdt = 0.0,
                    feeUsdt = 0.0,
                    slippageUsdt = 0.0,
                    executable = false,
                    carriedDust = carriedDust,
                    skipReason = reason,
                )
            } else {
                carryUsdt = 0.0
                val notional = alignedPrice * alignedQty
                val feeUsdt = notional * feeRate
                val slippageUsdt = notional * slippageRate
                AlignedCostTier(
                    level = tier.level,
                    plannedUsdt = budget,
                    alignedPrice = alignedPrice,
                    alignedQuantity = alignedQty,
                    alignedNotionalUsdt = notional,
                    feeUsdt = feeUsdt,
                    slippageUsdt = slippageUsdt,
                    executable = true,
                    carriedDust = carriedDust,
                    skipReason = null,
                )
            }
        }.sortedBy { it.level }

        val executable = builtReversed.filter { it.executable }
        val totalNotional = executable.sumOf { it.alignedNotionalUsdt }
        val totalQty = executable.sumOf { it.alignedQuantity }
        val totalFee = executable.sumOf { it.feeUsdt }
        val totalSlippage = executable.sumOf { it.slippageUsdt }
        val netBaseReceived = executable.sumOf { it.alignedQuantity * (1.0 - feeRate) }
        val netEffectiveAvg = if (netBaseReceived > 0.0) {
            (totalNotional + totalSlippage) / netBaseReceived
        } else {
            null
        }
        val plannedNotional = plan.totalFundsUsdt.takeIf { it.isFinite() && it > 0.0 } ?: 0.0
        val residualUsdt = max(0.0, plannedNotional - totalNotional)
        val executionRatio = if (plannedNotional > 0.0) {
            (totalNotional / plannedNotional).coerceIn(0.0, 1.0)
        } else {
            0.0
        }
        val twapReason = buildTwapReason(totalFrictionBps, tailBrakeActive)

        return CostAwareEntryOverlay(
            symbol = plan.symbol,
            region = region,
            fillMode = fillMode,
            liquidityTier = tierMeta,
            usesExchangePrecision = tick != null || lot != null || minSz != null,
            tickSz = meta?.tickSz,
            lotSz = meta?.lotSz,
            minSz = meta?.minSz,
            tiers = builtReversed,
            executableCount = executable.size,
            skippedCount = builtReversed.size - executable.size,
            plannedNotionalUsdt = plannedNotional,
            executedNotionalUsdt = totalNotional,
            totalNotionalUsdt = totalNotional,
            totalQuantity = totalQty,
            totalFeeUsdt = totalFee,
            totalSlippageUsdt = totalSlippage,
            residualUsdt = residualUsdt,
            executionRatio = executionRatio,
            netEffectiveAvgPrice = netEffectiveAvg,
            totalFrictionBps = totalFrictionBps,
            recommendTwap = twapReason != null,
            twapReason = twapReason,
        )
    }

    fun evaluateDistribution(
        plan: TopBatchPlan,
        meta: InstrumentMeta?,
        region: OkxAccountRegion = OkxAccountRegion.GLOBAL_REGULAR,
        fillMode: ExecutionFillMode = ExecutionFillMode.MAKER_LIMIT,
        tailBrakeActive: Boolean = false,
    ): CostAwareDistributionOverlay {
        val tierMeta = meta?.liquidityTier ?: PitMarketNormalizer.inferLiquidityTier(plan.symbol)
        val feeRate = if (fillMode == ExecutionFillMode.MAKER_LIMIT) region.makerFeeRate else region.takerFeeRate
        val slippageRate = if (fillMode == ExecutionFillMode.MAKER_LIMIT) {
            0.0
        } else {
            tierMeta.defaultSlippageBps / BPS_MULTIPLIER
        }
        val totalFrictionBps = (feeRate + slippageRate) * BPS_MULTIPLIER

        val tick = meta?.tickSz?.toBigDecimalOrNull()?.takeIf { it > BigDecimal.ZERO }
        val lot = meta?.lotSz?.toBigDecimalOrNull()?.takeIf { it > BigDecimal.ZERO }
        val minSz = meta?.minSz?.toBigDecimalOrNull()?.takeIf { it > BigDecimal.ZERO }

        var carryQty = 0.0
        val builtReversed = plan.tiers.sortedByDescending { it.level }.map { tier ->
            val budgetQty = tier.quantity + carryQty
            val carriedDust = carryQty > 0.0
            val alignedPriceDec = alignUp(BigDecimal.valueOf(tier.targetPrice), tick)
            val alignedPrice = alignedPriceDec.toDouble()
            val alignedQtyDec = alignDown(BigDecimal.valueOf(budgetQty), lot)
            val alignedQty = alignedQtyDec.toDouble()
            val belowMinSz = minSz != null && alignedQtyDec < minSz
            val validPrice = alignedPriceDec > BigDecimal.ZERO && alignedPrice > 0.0
            val validQty = alignedQtyDec > BigDecimal.ZERO && alignedQty > 0.0
            if (!validPrice || !validQty || belowMinSz) {
                carryQty = budgetQty
                val reason = when {
                    !validPrice -> "限价向上对齐后价格无效"
                    belowMinSz -> "低于最小下单量 minSz=${meta.minSz}"
                    else -> "精度向下取整后数量为 0"
                }
                AlignedCostTier(
                    level = tier.level,
                    plannedUsdt = alignedPrice * budgetQty,
                    alignedPrice = alignedPrice,
                    alignedQuantity = 0.0,
                    alignedNotionalUsdt = 0.0,
                    feeUsdt = 0.0,
                    slippageUsdt = 0.0,
                    executable = false,
                    carriedDust = carriedDust,
                    skipReason = reason,
                )
            } else {
                carryQty = 0.0
                val gross = alignedPrice * alignedQty
                AlignedCostTier(
                    level = tier.level,
                    plannedUsdt = alignedPrice * budgetQty,
                    alignedPrice = alignedPrice,
                    alignedQuantity = alignedQty,
                    alignedNotionalUsdt = gross,
                    feeUsdt = gross * feeRate,
                    slippageUsdt = gross * slippageRate,
                    executable = true,
                    carriedDust = carriedDust,
                    skipReason = null,
                )
            }
        }.sortedBy { it.level }

        val executable = builtReversed.filter { it.executable }
        val grossProceeds = executable.sumOf { it.alignedNotionalUsdt }
        val totalFee = executable.sumOf { it.feeUsdt }
        val totalSlippage = executable.sumOf { it.slippageUsdt }
        val netProceeds = max(0.0, grossProceeds - totalFee - totalSlippage)
        val soldQty = executable.sumOf { it.alignedQuantity }
        val plannedQty = plan.totalPositionQuantity.takeIf { it.isFinite() && it > 0.0 } ?: 0.0
        val residualQty = max(0.0, plannedQty - soldQty)
        val netAvgSell = if (soldQty > 0.0) netProceeds / soldQty else null
        val executionRatio = if (plannedQty > 0.0) (soldQty / plannedQty).coerceIn(0.0, 1.0) else 0.0
        val twapReason = buildTwapReason(totalFrictionBps, tailBrakeActive)

        return CostAwareDistributionOverlay(
            symbol = plan.symbol,
            region = region,
            fillMode = fillMode,
            liquidityTier = tierMeta,
            usesExchangePrecision = tick != null || lot != null || minSz != null,
            tickSz = meta?.tickSz,
            lotSz = meta?.lotSz,
            minSz = meta?.minSz,
            tiers = builtReversed,
            executableCount = executable.size,
            skippedCount = builtReversed.size - executable.size,
            plannedQuantity = plannedQty,
            grossProceedsUsdt = grossProceeds,
            totalFeeUsdt = totalFee,
            totalSlippageUsdt = totalSlippage,
            netProceedsUsdt = netProceeds,
            netAvgSellPrice = netAvgSell,
            totalSoldQuantity = soldQty,
            residualQuantity = residualQty,
            executionRatio = executionRatio,
            totalFrictionBps = totalFrictionBps,
            recommendTwap = twapReason != null,
            twapReason = twapReason,
        )
    }

    /**
     * Generates a volatility-adaptive 3-tier entry schedule `[0%, 0.75*sigmaD, 1.50*sigmaD]`
     * bounded cleanly for `BottomBatchCalculator(tierOverrides = ...)`.
     */
    fun buildVolatilityAdaptiveEntryTiers(annualSigmaEff: Double): List<AiSuggestedTier> {
        val safeAnnual = annualSigmaEff.takeIf { it.isFinite() && it > 0.0 } ?: 0.60
        val dailySigmaPercent = (safeAnnual / kotlin.math.sqrt(365.0)) * 100.0
        val tier2Drop = round((0.75 * dailySigmaPercent).coerceIn(1.5, 12.0) * 10.0) / 10.0
        val tier3Drop = round((1.50 * dailySigmaPercent).coerceIn(tier2Drop + 1.0, 24.0) * 10.0) / 10.0
        return listOf(
            AiSuggestedTier(discount = 0.0, weight = 25.0),
            AiSuggestedTier(discount = tier2Drop, weight = 35.0),
            AiSuggestedTier(discount = tier3Drop, weight = 40.0),
        )
    }

    fun alignDown(value: BigDecimal, step: BigDecimal?): BigDecimal {
        if (step == null || step <= BigDecimal.ZERO) return value
        return value.divide(step, 0, RoundingMode.FLOOR).multiply(step).stripTrailingZeros()
    }

    fun alignUp(value: BigDecimal, step: BigDecimal?): BigDecimal {
        if (step == null || step <= BigDecimal.ZERO) return value
        return value.divide(step, 0, RoundingMode.CEILING).multiply(step).stripTrailingZeros()
    }

    private fun buildTwapReason(frictionBps: Double, tailBrakeActive: Boolean): String? = when {
        tailBrakeActive && frictionBps > TWAP_FRICTION_THRESHOLD_BPS ->
            "处于 3σ 尾波刹车且预估摩擦 %.1f bps，若确需执行建议分时 TWAP".format(
                java.util.Locale.US,
                frictionBps,
            )
        tailBrakeActive -> "处于 3σ 尾波刹车窗口：禁止加仓，仅可维持或分批减仓"
        frictionBps > TWAP_FRICTION_THRESHOLD_BPS ->
            "预估滑点+费率摩擦 %.1f bps (>35 bps)，建议拆单或改用 Maker 限价".format(
                java.util.Locale.US,
                frictionBps,
            )
        else -> null
    }
}
