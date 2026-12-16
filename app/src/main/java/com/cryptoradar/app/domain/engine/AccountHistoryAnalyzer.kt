package com.cryptoradar.app.domain.engine

import com.cryptoradar.app.domain.model.AccountHistoryComparisonPoint
import com.cryptoradar.app.domain.model.AccountHistoryContext
import com.cryptoradar.app.domain.model.AnalysisModuleStatus
import com.cryptoradar.app.domain.model.AnalysisValueStatus
import com.cryptoradar.app.domain.model.AssetChangeAttribution
import com.cryptoradar.app.domain.model.CompactAccountSnapshot
import kotlin.math.abs

/**
 * Local history comparison over persisted compact account snapshots.
 * Uses only reliable time-aligned comparisons; gaps or insufficient history stay explicit.
 * Price/quantity attribution uses an exact discrete decomposition over stored quantity and price:
 *   delta = (q1-q0)*p0 [quantity] + q0*(p1-p0) [price] + (q1-q0)*(p1-p0) [cross]
 */
object AccountHistoryAnalyzer {

    const val WINDOW_RECENT = 0L
    const val WINDOW_24H = 24L * 60L * 60L * 1_000L
    const val WINDOW_7D = 7L * 24L * 60L * 60L * 1_000L
    const val TOLERANCE_24H = 3L * 60L * 60L * 1_000L
    const val TOLERANCE_7D = 18L * 60L * 60L * 1_000L
    const val ATTRIBUTION_METHOD = "discrete_qty_price_cross_decomposition_v1"

    fun analyze(
        current: CompactAccountSnapshot?,
        stored: List<CompactAccountSnapshot>,
    ): AccountHistoryContext {
        if (current == null) {
            return AccountHistoryContext(
                status = AnalysisModuleStatus.UNAVAILABLE,
                storedSnapshotCount = stored.size,
                availableDays = null,
                points = emptyList(),
                attributionMethod = ATTRIBUTION_METHOD,
                note = "无当前账户快照",
            )
        }
        val prior = stored
            .filter { it.snapshotId != current.snapshotId && it.receivedAtMillis < current.receivedAtMillis }
            .sortedByDescending { it.receivedAtMillis }
        if (prior.isEmpty()) {
            return AccountHistoryContext(
                status = AnalysisModuleStatus.INSUFFICIENT_SAMPLE,
                storedSnapshotCount = stored.size,
                availableDays = 0.0,
                points = emptyList(),
                attributionMethod = ATTRIBUTION_METHOD,
                note = "历史样本不足：仅有当前快照，不分析趋势",
            )
        }
        val recent = prior.first()
        val p24 = findNear(prior, current.receivedAtMillis - WINDOW_24H, TOLERANCE_24H)
        val p7 = findNear(prior, current.receivedAtMillis - WINDOW_7D, TOLERANCE_7D)
        val points = listOf(
            compare("recent", "较最近一次快照", WINDOW_RECENT, recent, current.receivedAtMillis, current),
            compare("24h", "较 24 小时前", WINDOW_24H, p24, current.receivedAtMillis, current),
            compare("7d", "较 7 天前", WINDOW_7D, p7, current.receivedAtMillis, current),
        )
        val availableDays = (current.receivedAtMillis - (prior.minOfOrNull { it.receivedAtMillis } ?: current.receivedAtMillis))
            .coerceAtLeast(0L) / (24.0 * 60.0 * 60.0 * 1_000.0)
        val allAvailable = points.all { it.status == AnalysisModuleStatus.PASS }
        val status = if (allAvailable) AnalysisModuleStatus.PASS else AnalysisModuleStatus.PARTIAL
        return AccountHistoryContext(
            status = status,
            storedSnapshotCount = stored.size,
            availableDays = availableDays,
            points = points,
            attributionMethod = ATTRIBUTION_METHOD,
            note = buildString {
                append("历史比较仅覆盖已有本地快照；24h 容差 ±3h、7d 容差 ±18h")
                if (!allAvailable) append("；部分窗口样本不足，不输出该窗口趋势")
                append("；变化分解为价格/数量/交叉项，不是收益率归因")
            },
        )
    }

    private fun findNear(
        prior: List<CompactAccountSnapshot>,
        targetMillis: Long,
        toleranceMillis: Long,
    ): CompactAccountSnapshot? = prior
        .filter { abs(it.receivedAtMillis - targetMillis) <= toleranceMillis }
        .minByOrNull { abs(it.receivedAtMillis - targetMillis) }

    private fun compare(
        label: String,
        title: String,
        targetAgeMillis: Long,
        before: CompactAccountSnapshot?,
        currentMillis: Long,
        current: CompactAccountSnapshot,
    ): AccountHistoryComparisonPoint {
        if (before == null) {
            return AccountHistoryComparisonPoint(
                label = label,
                targetAgeMillis = targetAgeMillis,
                comparedAtMillis = null,
                ageDeltaMillis = null,
                status = AnalysisModuleStatus.INSUFFICIENT_SAMPLE,
                pricedEquityBeforeUsdt = null,
                pricedEquityAfterUsdt = current.pricedEquityUsdt,
                equityDeltaUsdt = null,
                equityDeltaPct = null,
                maxAssetWeightBefore = null,
                maxAssetWeightAfter = current.maxAssetWeight,
                maxAssetWeightDelta = null,
                hhiBefore = null,
                hhiAfter = current.hhi,
                hhiDelta = null,
                cashWeightBefore = null,
                cashWeightAfter = current.cashWeight,
                cashWeightDelta = null,
                riskStateBefore = null,
                riskStateAfter = current.riskState,
                topChanges = emptyList(),
                note = "$title 附近无可靠历史快照，样本不足",
            )
        }
        val equityBefore = before.pricedEquityUsdt
        val equityAfter = current.pricedEquityUsdt
        // App 2.31: a valuation-coverage change is not an equity change. Only state a
        // delta when both endpoints have zero unpriced assets and neither is on HOLD.
        val endpointsComplete = before.isCompleteForComparison() && current.isCompleteForComparison()
        val equityDelta = if (endpointsComplete && equityBefore != null && equityAfter != null) {
            equityAfter - equityBefore
        } else null
        val equityPct = if (equityDelta != null && equityBefore != null && equityBefore > 0.0) {
            equityDelta / equityBefore
        } else null
        val changes = compareAssets(before, current)
        val pointStatus = if (endpointsComplete && equityBefore != null && equityAfter != null &&
            changes.none { it.status == AnalysisValueStatus.INSUFFICIENT_SAMPLE }
        ) {
            AnalysisModuleStatus.PASS
        } else {
            AnalysisModuleStatus.PARTIAL
        }
        return AccountHistoryComparisonPoint(
            label = label,
            targetAgeMillis = targetAgeMillis,
            comparedAtMillis = before.receivedAtMillis,
            ageDeltaMillis = currentMillis - before.receivedAtMillis,
            status = pointStatus,
            pricedEquityBeforeUsdt = equityBefore,
            pricedEquityAfterUsdt = equityAfter,
            equityDeltaUsdt = equityDelta,
            equityDeltaPct = equityPct,
            maxAssetWeightBefore = before.maxAssetWeight,
            maxAssetWeightAfter = current.maxAssetWeight,
            maxAssetWeightDelta = if (before.maxAssetWeight != null && current.maxAssetWeight != null) {
                current.maxAssetWeight - before.maxAssetWeight
            } else null,
            hhiBefore = before.hhi,
            hhiAfter = current.hhi,
            hhiDelta = if (before.hhi != null && current.hhi != null) current.hhi - before.hhi else null,
            cashWeightBefore = before.cashWeight,
            cashWeightAfter = current.cashWeight,
            cashWeightDelta = if (before.cashWeight != null && current.cashWeight != null) {
                current.cashWeight - before.cashWeight
            } else null,
            riskStateBefore = before.riskState,
            riskStateAfter = current.riskState,
            topChanges = changes,
            note = when {
                !endpointsComplete -> "$title 端点含未估值或暂停数据，不输出金额变化"
                pointStatus == AnalysisModuleStatus.PASS -> "$title 可比较"
                else -> "$title 可比较，但部分资产变化分解数据不足"
            },
        )
    }

    /** Complete means unpriced count known to be zero and not a data-quality HOLD snapshot. */
    private fun CompactAccountSnapshot.isCompleteForComparison(): Boolean =
        unpricedAssetCount == 0 && dataQualityStatus != "HOLD"

    private fun compareAssets(
        before: CompactAccountSnapshot,
        after: CompactAccountSnapshot,
    ): List<AssetChangeAttribution> {
        val beforeBy = before.assets.associateBy { it.symbol }
        val afterBy = after.assets.associateBy { it.symbol }
        val bothComplete = before.isCompleteForComparison() && after.isCompleteForComparison()
        val symbols = (beforeBy.keys + afterBy.keys).sorted()
        return symbols.map { symbol ->
            val b = beforeBy[symbol]
            val a = afterBy[symbol]
            val q0 = b?.quantity?.takeIf { it.isFinite() && it >= 0.0 }
            val q1 = a?.quantity?.takeIf { it.isFinite() && it >= 0.0 }
            val p0 = b?.priceUsdt?.takeIf { it.isFinite() && it > 0.0 }
            val p1 = a?.priceUsdt?.takeIf { it.isFinite() && it > 0.0 }
            val v0 = b?.valueUsdt?.takeIf { it.isFinite() && it >= 0.0 }
            val v1 = a?.valueUsdt?.takeIf { it.isFinite() && it >= 0.0 }
            val bothPriced = b?.status == AnalysisValueStatus.KNOWN && a?.status == AnalysisValueStatus.KNOWN &&
                q0 != null && q1 != null && p0 != null && p1 != null && v0 != null && v1 != null
            // A full exit/new position is absent on one side. When both snapshots are
            // complete, absence is an explicit zero, so the change belongs in topChanges.
            val newPosition = bothComplete && b == null && a?.status == AnalysisValueStatus.KNOWN &&
                q1 != null && p1 != null && v1 != null
            val fullExit = bothComplete && a == null && b?.status == AnalysisValueStatus.KNOWN &&
                q0 != null && p0 != null && v0 != null
            if (!bothPriced && !newPosition && !fullExit) {
                AssetChangeAttribution(
                    symbol = symbol,
                    valueBeforeUsdt = v0,
                    valueAfterUsdt = v1,
                    deltaValueUsdt = if (v0 != null && v1 != null) v1 - v0 else null,
                    quantityEffectUsdt = null,
                    priceEffectUsdt = null,
                    crossTermUsdt = null,
                    quantityBefore = q0,
                    quantityAfter = q1,
                    priceBeforeUsdt = p0,
                    priceAfterUsdt = p1,
                    status = AnalysisValueStatus.INSUFFICIENT_SAMPLE,
                )
            } else if (newPosition && v1 != null) {
                AssetChangeAttribution(
                    symbol = symbol,
                    valueBeforeUsdt = 0.0,
                    valueAfterUsdt = v1,
                    deltaValueUsdt = v1,
                    quantityEffectUsdt = v1,
                    priceEffectUsdt = 0.0,
                    crossTermUsdt = 0.0,
                    quantityBefore = 0.0,
                    quantityAfter = q1,
                    priceBeforeUsdt = null,
                    priceAfterUsdt = p1,
                    status = AnalysisValueStatus.KNOWN,
                )
            } else if (fullExit && v0 != null) {
                AssetChangeAttribution(
                    symbol = symbol,
                    valueBeforeUsdt = v0,
                    valueAfterUsdt = 0.0,
                    deltaValueUsdt = -v0,
                    quantityEffectUsdt = -v0,
                    priceEffectUsdt = 0.0,
                    crossTermUsdt = 0.0,
                    quantityBefore = q0,
                    quantityAfter = 0.0,
                    priceBeforeUsdt = p0,
                    priceAfterUsdt = null,
                    status = AnalysisValueStatus.KNOWN,
                )
            } else {
                val quantityEffect = (q1!! - q0!!) * p0!!
                val priceEffect = q0 * (p1!! - p0)
                val cross = (q1 - q0) * (p1 - p0)
                AssetChangeAttribution(
                    symbol = symbol,
                    valueBeforeUsdt = v0,
                    valueAfterUsdt = v1,
                    deltaValueUsdt = v1!! - v0!!,
                    quantityEffectUsdt = quantityEffect,
                    priceEffectUsdt = priceEffect,
                    crossTermUsdt = cross,
                    quantityBefore = q0,
                    quantityAfter = q1,
                    priceBeforeUsdt = p0,
                    priceAfterUsdt = p1,
                    status = AnalysisValueStatus.KNOWN,
                )
            }
        }.sortedByDescending { abs(it.deltaValueUsdt ?: 0.0) }.take(6)
    }
}
