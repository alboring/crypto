package com.cryptoradar.app.domain.engine

import com.cryptoradar.app.domain.model.AccountAsset
import com.cryptoradar.app.domain.model.AccountSnapshot
import com.cryptoradar.app.domain.model.AnalysisModuleStatus
import com.cryptoradar.app.domain.model.AnalysisValueStatus
import com.cryptoradar.app.domain.model.PortfolioStructureMetrics
import com.cryptoradar.app.domain.model.StructureAssetRow
import com.cryptoradar.app.domain.model.ValuationStatus

/**
 * Local portfolio structure metrics (App 2.3 AI v2).
 * Concentration only covers priced assets and always discloses valuation coverage.
 * Unknown categories are UNCLASSIFIED; stablecoins are only cash-like after real pricing.
 */
object PortfolioStructureAnalyzer {

    const val CATEGORY_CASH_LIKE = "CASH_LIKE"
    const val CATEGORY_UNCLASSIFIED = "UNCLASSIFIED"

    fun analyze(snapshot: AccountSnapshot?): PortfolioStructureMetrics {
        if (snapshot == null) {
            return PortfolioStructureMetrics(
                status = AnalysisModuleStatus.UNAVAILABLE,
                pricedEquityUsdt = null,
                assetCount = null,
                pricedAssetCount = null,
                unpricedAssetCount = null,
                valuationCoverage = null,
                maxAssetWeight = null,
                maxAssetSymbol = null,
                top2Weight = null,
                top3Weight = null,
                hhi = null,
                cashWeight = null,
                categoryWeights = emptyMap(),
                rows = emptyList(),
                note = "无账户快照，未计算结构指标",
            )
        }
        val equity = snapshot.pricedEquityUsdt.takeIf { it.isFinite() && it > 0.0 }
        val rows = snapshot.assets.map { asset ->
            val priced = asset.valuationStatus == ValuationStatus.PRICED &&
                asset.valueUsdt != null && asset.valueUsdt.isFinite() && equity != null
            StructureAssetRow(
                symbol = asset.symbol,
                valueUsdt = asset.valueUsdt?.takeIf { priced },
                weight = if (priced) (asset.valueUsdt!! / equity!!).coerceAtLeast(0.0) else null,
                status = if (priced) AnalysisValueStatus.KNOWN else AnalysisValueStatus.UNPRICED,
                category = if (asset.isCashLike) CATEGORY_CASH_LIKE else CATEGORY_UNCLASSIFIED,
            )
        }
        val pricedRows = rows.filter { it.status == AnalysisValueStatus.KNOWN }.sortedByDescending { it.weight ?: 0.0 }
        val pricedCount = pricedRows.size
        val unpricedCount = snapshot.unpricedAssetCount
        val coverage = if (rows.isEmpty()) null else pricedCount.toDouble() / rows.size.toDouble()
        val weights = pricedRows.map { it.weight ?: 0.0 }
        val maxWeight = weights.maxOrNull()
        val cashWeight = pricedRows.filter { it.category == CATEGORY_CASH_LIKE }.sumOf { it.weight ?: 0.0 }
            .takeIf { pricedRows.any { row -> row.category == CATEGORY_CASH_LIKE } }
        val categoryWeights = buildMap<String, Double?> {
            put(CATEGORY_CASH_LIKE, cashWeight)
            put(CATEGORY_UNCLASSIFIED, pricedRows.filter { it.category == CATEGORY_UNCLASSIFIED }
                .takeIf { it.isNotEmpty() }?.sumOf { it.weight ?: 0.0 })
        }
        val status = when {
            unpricedCount > 0 -> AnalysisModuleStatus.PARTIAL
            else -> AnalysisModuleStatus.PASS
        }
        return PortfolioStructureMetrics(
            status = status,
            pricedEquityUsdt = equity,
            assetCount = rows.size,
            pricedAssetCount = pricedCount,
            unpricedAssetCount = unpricedCount,
            valuationCoverage = coverage,
            maxAssetWeight = maxWeight,
            maxAssetSymbol = pricedRows.firstOrNull()?.symbol,
            top2Weight = weights.take(2).takeIf { it.isNotEmpty() }?.sum(),
            top3Weight = weights.take(3).takeIf { it.isNotEmpty() }?.sum(),
            hhi = weights.takeIf { it.isNotEmpty() }?.sumOf { it * it },
            cashWeight = cashWeight,
            categoryWeights = categoryWeights,
            rows = rows,
            note = buildString {
                append("集中度仅按已估值资产计算（覆盖率按资产项数计）")
                if (unpricedCount > 0) append("；另有 $unpricedCount 项未估值资产，不能宣称完整组合集中度")
                if (pricedRows.isEmpty()) append("；无已估值资产")
            },
        )
    }
}
