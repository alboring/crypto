package com.cryptoradar.app.domain.engine

import com.cryptoradar.app.domain.model.AccountSnapshot
import com.cryptoradar.app.domain.model.AnalysisModuleStatus
import com.cryptoradar.app.domain.model.AssetCorrelationContext
import com.cryptoradar.app.domain.model.PortfolioStressContext
import com.cryptoradar.app.domain.model.StressScenarioResult
import com.cryptoradar.app.domain.model.ValuationStatus

/**
 * Transparent static stress scenarios (not predictions, not VaR, not maximum loss).
 * Unpriced assets are never included in loss amounts and are disclosed as unknown exposure.
 */
object PortfolioStressAnalyzer {

    const val DISCLAIMER = "静态假设情景（非预测、非最大可能损失、非 VaR）；仅覆盖已估值资产，未估值资产不计入损失金额"
    const val HIGH_CORRELATION_THRESHOLD = 0.70

    fun analyze(
        snapshot: AccountSnapshot?,
        correlation: AssetCorrelationContext?,
    ): PortfolioStressContext {
        if (snapshot == null) {
            return PortfolioStressContext(
                status = AnalysisModuleStatus.UNAVAILABLE,
                pricedEquityUsdt = null,
                riskAssetValueUsdt = null,
                cashReserveValueUsdt = null,
                unpricedAssetCount = null,
                uncoveredRiskCount = null,
                scenarios = emptyList(),
                disclaimer = DISCLAIMER,
            )
        }
        val priced = snapshot.assets.filter { it.valuationStatus == ValuationStatus.PRICED && it.valueUsdt != null }
        val riskAssets = priced.filter { !it.isCashLike }
        val cashAssets = priced.filter { it.isCashLike }
        val equity = snapshot.pricedEquityUsdt.takeIf { it.isFinite() && it > 0.0 }
        val riskValue = riskAssets.sumOf { it.valueUsdt ?: 0.0 }
        val cashValue = cashAssets.sumOf { it.valueUsdt ?: 0.0 }
        val unpriced = snapshot.assets.filter { it.valuationStatus == ValuationStatus.UNPRICED }

        fun pct(loss: Double?): Double? = if (loss != null && equity != null && equity > 0.0) loss / equity else null

        val riskDown10 = riskValue * 0.10
        val riskDown20 = riskValue * 0.20
        val btcValue = riskAssets.filter { it.symbol.equals("BTC", ignoreCase = true) }.sumOf { it.valueUsdt ?: 0.0 }
        val otherRiskValue = riskAssets.filterNot { it.symbol.equals("BTC", ignoreCase = true) }.sumOf { it.valueUsdt ?: 0.0 }
        val btcShockLoss = btcValue * 0.10 + otherRiskValue * 0.05
        val depegLoss = cashValue * 0.05

        val scenarios = mutableListOf<StressScenarioResult>()
        scenarios += StressScenarioResult(
            id = "risk_assets_down_10",
            title = "风险资产统一下跌 10%",
            assumption = "所有已估值非稳定币风险资产价格同时下跌 10%，现金/稳定币不变",
            coveredSymbols = riskAssets.map { it.symbol },
            method = "loss = Σ风险资产估值 × 10%",
            estimatedLossUsdt = riskDown10.takeIf { riskAssets.isNotEmpty() } ?: 0.0,
            lossPctOfPricedEquity = pct(riskDown10),
            status = AnalysisModuleStatus.PASS,
            note = if (riskAssets.isEmpty()) "无已估值风险资产" else "覆盖 ${riskAssets.size} 项已估值风险资产",
        )
        scenarios += StressScenarioResult(
            id = "risk_assets_down_20",
            title = "风险资产统一下跌 20%",
            assumption = "所有已估值非稳定币风险资产价格同时下跌 20%，现金/稳定币不变",
            coveredSymbols = riskAssets.map { it.symbol },
            method = "loss = Σ风险资产估值 × 20%",
            estimatedLossUsdt = riskDown20.takeIf { riskAssets.isNotEmpty() } ?: 0.0,
            lossPctOfPricedEquity = pct(riskDown20),
            status = AnalysisModuleStatus.PASS,
            note = if (riskAssets.isEmpty()) "无已估值风险资产" else "覆盖 ${riskAssets.size} 项已估值风险资产",
        )
        scenarios += StressScenarioResult(
            id = "btc_down_10_others_5",
            title = "BTC 下跌 10%，其他风险资产独立下跌 5%",
            assumption = "BTC 价格 -10%，其他非稳定币风险资产独立假设 -5%，现金/稳定币不变",
            coveredSymbols = riskAssets.map { it.symbol },
            method = "loss = BTC估值×10% + 其他风险资产估值×5%",
            estimatedLossUsdt = btcShockLoss.takeIf { riskAssets.isNotEmpty() } ?: 0.0,
            lossPctOfPricedEquity = pct(btcShockLoss),
            status = AnalysisModuleStatus.PASS,
            note = if (btcValue <= 0.0) "未持有已估值 BTC，仅按其他风险资产 5% 计算"
            else "BTC 估值 ${"%.2f".format(java.util.Locale.US, btcValue)} USDT",
        )
        val highCorr = correlation?.pairs
            ?.filter { it.status == AnalysisModuleStatus.PASS && it.rho != null && it.rho >= HIGH_CORRELATION_THRESHOLD }
            .orEmpty()
        val highCorrSymbols = highCorr.flatMap { listOf(it.symbolA, it.symbolB) }.distinct()
        if (correlation == null || correlation.status == AnalysisModuleStatus.INSUFFICIENT_SAMPLE ||
            correlation.status == AnalysisModuleStatus.UNAVAILABLE
        ) {
            scenarios += StressScenarioResult(
                id = "high_correlation_joint_down_15",
                title = "高相关资产同时下跌 15%",
                assumption = "相关系数（$HIGH_CORRELATION_THRESHOLD 以上）资产同步下跌 15%",
                coveredSymbols = emptyList(),
                method = "基于本地日线收益相关性识别高相关资产对；样本不足时不计算金额",
                estimatedLossUsdt = null,
                lossPctOfPricedEquity = null,
                status = AnalysisModuleStatus.INSUFFICIENT_SAMPLE,
                note = "相关性样本不足，无法定义高相关资产组，不输出估算金额",
            )
        } else {
            val coveredAssets = riskAssets.filter { it.symbol in highCorrSymbols }
            val loss = coveredAssets.sumOf { it.valueUsdt ?: 0.0 } * 0.15
            scenarios += StressScenarioResult(
                id = "high_correlation_joint_down_15",
                title = "高相关资产同时下跌 15%",
                assumption = "相关系数 ≥ $HIGH_CORRELATION_THRESHOLD 的资产对涉及资产同时下跌 15%",
                coveredSymbols = coveredAssets.map { it.symbol },
                method = "loss = Σ高相关组风险资产估值 × 15%",
                estimatedLossUsdt = if (highCorr.isEmpty()) 0.0 else loss,
                lossPctOfPricedEquity = pct(if (highCorr.isEmpty()) 0.0 else loss),
                status = AnalysisModuleStatus.PASS,
                note = if (highCorr.isEmpty()) "当前窗口无相关系数 ≥ $HIGH_CORRELATION_THRESHOLD 的资产对"
                else "高相关对：${highCorr.joinToString("、") { "${it.symbolA}-${it.symbolB} ${"%.2f".format(java.util.Locale.US, it.rho ?: 0.0)}" }}",
            )
        }
        scenarios += StressScenarioResult(
            id = "stablecoin_depeg_5",
            title = "稳定币脱锚下跌 5%",
            assumption = "已估值现金/稳定币价格同时下跌 5%",
            coveredSymbols = cashAssets.map { it.symbol },
            method = "loss = 已估值稳定币价值 × 5%",
            estimatedLossUsdt = if (cashAssets.isEmpty()) 0.0 else depegLoss,
            lossPctOfPricedEquity = pct(if (cashAssets.isEmpty()) 0.0 else depegLoss),
            status = AnalysisModuleStatus.PASS,
            note = if (cashAssets.isEmpty()) "未持有已估值现金/稳定币" else "覆盖 ${cashAssets.size} 项现金/稳定币",
        )
        scenarios += StressScenarioResult(
            id = "unpriced_unknown_exposure",
            title = "未估值资产未知敞口",
            assumption = "未估值资产保留数量，但价格未知，不计入任何损失估计",
            coveredSymbols = unpriced.map { it.symbol },
            method = "仅列示未知敞口数量，不计算损失金额",
            estimatedLossUsdt = null,
            lossPctOfPricedEquity = null,
            status = if (unpriced.isEmpty()) AnalysisModuleStatus.PASS else AnalysisModuleStatus.PARTIAL,
            note = if (unpriced.isEmpty()) "无未估值资产"
            else "未估值资产 ${unpriced.size} 项（${unpriced.joinToString("、") { it.symbol }}），属于未知风险敞口",
        )
        val status = when {
            scenarios.any { it.status == AnalysisModuleStatus.INSUFFICIENT_SAMPLE } -> AnalysisModuleStatus.PARTIAL
            unpriced.isNotEmpty() -> AnalysisModuleStatus.PARTIAL
            else -> AnalysisModuleStatus.PASS
        }
        return PortfolioStressContext(
            status = status,
            pricedEquityUsdt = equity,
            riskAssetValueUsdt = riskValue,
            cashReserveValueUsdt = cashValue,
            unpricedAssetCount = unpriced.size,
            uncoveredRiskCount = unpriced.size,
            scenarios = scenarios,
            disclaimer = DISCLAIMER,
        )
    }
}
