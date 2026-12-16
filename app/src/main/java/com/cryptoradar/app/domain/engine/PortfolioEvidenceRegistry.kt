package com.cryptoradar.app.domain.engine

import com.cryptoradar.app.domain.model.AccountDataQualityContext
import com.cryptoradar.app.domain.model.AccountHistoryContext
import com.cryptoradar.app.domain.model.AccountRiskReport
import com.cryptoradar.app.domain.model.AccountSnapshot
import com.cryptoradar.app.domain.model.AnalysisEvidenceItem
import com.cryptoradar.app.domain.model.AnalysisModuleStatus
import com.cryptoradar.app.domain.model.AnalysisValueStatus
import com.cryptoradar.app.domain.model.AssetCorrelationContext
import com.cryptoradar.app.domain.model.EvidenceRegistry
import com.cryptoradar.app.domain.model.MarketRegimeContext
import com.cryptoradar.app.domain.model.PortfolioRiskEngineContext
import com.cryptoradar.app.domain.model.PortfolioStressContext
import com.cryptoradar.app.domain.model.PortfolioStructureMetrics
import java.util.Locale

/**
 * Builds the only evidence whitelist for one analysis request. The model may cite
 * only IDs registered here; values retain nullable status instead of zero-filling.
 */
object PortfolioEvidenceRegistry {

    fun build(
        snapshotId: String,
        snapshot: AccountSnapshot,
        report: AccountRiskReport,
        structure: PortfolioStructureMetrics,
        history: AccountHistoryContext,
        correlation: AssetCorrelationContext,
        market: MarketRegimeContext,
        stress: PortfolioStressContext,
        quality: AccountDataQualityContext,
        riskEngine: PortfolioRiskEngineContext,
        nowMillis: Long,
    ): EvidenceRegistry {
        val c = Collector(snapshotId)
        val snapAt = snapshot.receivedAtMillis.takeIf { it > 0L }
        c.add(
            path = "account.priced_equity_usdt", label = "已估值账户权益", value = snapshot.pricedEquityUsdt,
            unit = "USDT", status = AnalysisValueStatus.KNOWN, asOf = snapAt, source = "OKX 账户 + 公开行情",
            method = "Σ 已估值资产数量 × 公开 USDT 价格", module = "account",
        )
        c.add(
            path = "account.valuation_coverage", label = "估值覆盖率（按资产项数）", value = structure.valuationCoverage,
            unit = "ratio", status = if (structure.valuationCoverage != null) AnalysisValueStatus.KNOWN else AnalysisValueStatus.UNKNOWN,
            asOf = snapAt, source = "本地估值", method = "已估值资产数 / 资产总数", module = "account",
        )
        c.add(
            path = "account.unpriced_asset_count", label = "未估值资产数", value = snapshot.unpricedAssetCount.toDouble(),
            unit = "count", status = AnalysisValueStatus.KNOWN, asOf = snapAt, source = "OKX 账户 + 公开行情",
            method = "无有效公开价格或价格陈旧的资产计数", module = "account",
        )
        c.add(
            path = "account.cash_reserve_weight", label = "现金/稳定币权重", value = structure.cashWeight,
            unit = "ratio", status = if (structure.cashWeight != null) AnalysisValueStatus.KNOWN else AnalysisValueStatus.UNKNOWN,
            asOf = snapAt, source = "本地估值", method = "已估值稳定币价值 / 已估值权益", module = "account",
            display = structure.cashWeight?.let { pct(it) } ?: "无已估值稳定币",
        )
        c.add(
            path = "structure.max_asset_weight", label = "最大单一资产权重", value = structure.maxAssetWeight,
            unit = "ratio", status = if (structure.maxAssetWeight != null) AnalysisValueStatus.KNOWN else AnalysisValueStatus.UNKNOWN,
            asOf = snapAt, source = "本地计算", method = "已估值资产最大权重（仅已估值范围）", module = "structure",
            display = structure.maxAssetWeight?.let { "${structure.maxAssetSymbol.orEmpty()} ${pct(it)}" } ?: "不可用",
        )
        c.add(
            path = "structure.top2_weight", label = "Top 2 权重", value = structure.top2Weight,
            unit = "ratio", status = if (structure.top2Weight != null) AnalysisValueStatus.KNOWN else AnalysisValueStatus.UNKNOWN,
            asOf = snapAt, source = "本地计算", method = "已估值资产前二权重和", module = "structure",
        )
        c.add(
            path = "structure.top3_weight", label = "Top 3 权重", value = structure.top3Weight,
            unit = "ratio", status = if (structure.top3Weight != null) AnalysisValueStatus.KNOWN else AnalysisValueStatus.UNKNOWN,
            asOf = snapAt, source = "本地计算", method = "已估值资产前三权重和", module = "structure",
        )
        c.add(
            path = "structure.hhi", label = "HHI 集中度", value = structure.hhi,
            unit = "ratio", status = if (structure.hhi != null) AnalysisValueStatus.KNOWN else AnalysisValueStatus.UNKNOWN,
            asOf = snapAt, source = "本地计算", method = "Σ 已估值资产权重²", module = "structure",
        )
        c.add(
            path = "history.stored_snapshot_count", label = "本地历史快照数", value = history.storedSnapshotCount.toDouble(),
            unit = "count", status = AnalysisValueStatus.KNOWN, asOf = nowMillis, source = "本地快照历史",
            method = "本地保存的账户快照条数", module = "history",
        )
        history.points.forEach { point ->
            val status = when {
                point.status == AnalysisModuleStatus.INSUFFICIENT_SAMPLE -> AnalysisValueStatus.INSUFFICIENT_SAMPLE
                // App 2.31: null may mean unpriced/HOLD endpoints, not a zero delta.
                point.equityDeltaPct == null -> AnalysisValueStatus.INSUFFICIENT_SAMPLE
                else -> AnalysisValueStatus.KNOWN
            }
            c.add(
                path = "history.${point.label}.equity_delta_pct", label = "账户权益变化（${point.label}）",
                value = point.equityDeltaPct, unit = "ratio", status = status,
                asOf = point.comparedAtMillis, source = "本地账户快照",
                method = "（当前已估值权益 − 历史已估值权益）/ 历史已估值权益", module = "history",
                display = point.equityDeltaPct?.let { signedPct(it) } ?: point.note,
            )
            c.add(
                path = "history.${point.label}.hhi_delta", label = "HHI 变化（${point.label}）",
                value = point.hhiDelta, unit = "ratio",
                status = if (point.hhiDelta != null) AnalysisValueStatus.KNOWN else AnalysisValueStatus.INSUFFICIENT_SAMPLE,
                asOf = point.comparedAtMillis, source = "本地账户快照", method = "当前 HHI − 历史 HHI", module = "history",
            )
            c.add(
                path = "history.${point.label}.risk_state_before", label = "历史风险状态（${point.label}）",
                value = null, unit = "", status = if (point.riskStateBefore != null) AnalysisValueStatus.KNOWN else AnalysisValueStatus.UNKNOWN,
                asOf = point.comparedAtMillis, source = "本地风险引擎", method = "历史快照风险状态", module = "history",
                display = point.riskStateBefore ?: "未知",
            )
        }
        c.add(
            path = "correlation.status", label = "资产联动状态", value = null, unit = "",
            status = if (correlation.status == AnalysisModuleStatus.PASS || correlation.status == AnalysisModuleStatus.PARTIAL)
                AnalysisValueStatus.KNOWN else AnalysisValueStatus.INSUFFICIENT_SAMPLE,
            asOf = nowMillis, source = "OKX 公共日线 + 本地计算",
            method = correlation.returnType, module = "correlation", display = correlation.status.label,
        )
        c.add(
            path = "correlation.coverage_ratio", label = "联动样本资产覆盖率", value = correlation.coverageRatio,
            unit = "ratio", status = if (correlation.coverageRatio != null) AnalysisValueStatus.KNOWN else AnalysisValueStatus.UNKNOWN,
            asOf = nowMillis, source = "本地计算", method = "有效日线资产数 / 请求资产数", module = "correlation",
        )
        c.add(
            path = "correlation.sample_count", label = "联动有效样本数", value = correlation.sampleCount.toDouble(),
            unit = "count", status = if (correlation.sampleCount > 0) AnalysisValueStatus.KNOWN else AnalysisValueStatus.INSUFFICIENT_SAMPLE,
            asOf = nowMillis, source = "本地计算", method = "对齐后日收益率样本数", module = "correlation",
        )
        correlation.pairs.forEach { pair ->
            val path = "correlation.pair.${pair.symbolA}_${pair.symbolB}.rho"
            c.add(
                path = path, label = "${pair.symbolA} / ${pair.symbolB} 相关系数",
                value = pair.rho, unit = "rho",
                status = if (pair.rho != null) AnalysisValueStatus.KNOWN else AnalysisValueStatus.INSUFFICIENT_SAMPLE,
                asOf = nowMillis, source = "OKX 公共日线 + 本地计算",
                method = "${pair.windowDays} 日窗口对数收益率 Pearson 相关系数（样本 ${pair.sampleCount}，不代表因果）",
                module = "correlation", display = pair.rho?.let { String.format(Locale.US, "%+.2f", it) } ?: pair.note,
            )
        }
        market.assets.forEach { asset ->
            val asOf = asset.marketDataAtMillis
            val valueStatus = if (asset.status == AnalysisModuleStatus.UNAVAILABLE) AnalysisValueStatus.UNKNOWN else AnalysisValueStatus.KNOWN
            c.add(
                path = "market.${asset.symbol}.bottom_score", label = "${asset.symbol} 底部四维分",
                value = asset.bottomScore?.toDouble(), unit = "score", status = if (asset.bottomScore != null) AnalysisValueStatus.KNOWN else AnalysisValueStatus.UNKNOWN,
                asOf = asOf, source = "本地四维评分", method = "既有四维底部评分（只读引用）", module = "market",
            )
            c.add(
                path = "market.${asset.symbol}.top_score", label = "${asset.symbol} 顶部四维分",
                value = asset.topScore?.toDouble(), unit = "score", status = if (asset.topScore != null) AnalysisValueStatus.KNOWN else AnalysisValueStatus.UNKNOWN,
                asOf = asOf, source = "本地四维评分", method = "既有四维顶部评分（只读引用）", module = "market",
            )
            c.add(
                path = "market.${asset.symbol}.trend_up", label = "${asset.symbol} 趋势状态",
                value = asset.trendUp?.let { if (it) 1.0 else 0.0 }, unit = "bool",
                status = if (asset.trendUp != null) AnalysisValueStatus.KNOWN else AnalysisValueStatus.UNKNOWN,
                asOf = asOf, source = "本地趋势指标", method = "EMA20/EMA60 趋势状态（只读引用）", module = "market",
                display = when (asset.trendUp) { true -> "向上"; false -> "走弱"; null -> "未知" },
            )
            c.add(
                path = "market.${asset.symbol}.sigma_eff", label = "${asset.symbol} 有效波动率",
                value = asset.sigmaEff, unit = "ratio", status = if (asset.sigmaEff != null) AnalysisValueStatus.KNOWN else AnalysisValueStatus.UNKNOWN,
                asOf = asOf, source = "本地波动指标", method = "既有有效波动率（只读引用）", module = "market",
                display = asset.sigmaEff?.let { pct(it) } ?: "未知",
            )
        }
        stress.scenarios.forEach { scenario ->
            c.add(
                path = "stress.${scenario.id}.estimated_loss_usdt", label = "${scenario.title} 估算损失",
                value = scenario.estimatedLossUsdt, unit = "USDT",
                status = when {
                    scenario.estimatedLossUsdt != null -> AnalysisValueStatus.KNOWN
                    scenario.status == AnalysisModuleStatus.INSUFFICIENT_SAMPLE -> AnalysisValueStatus.INSUFFICIENT_SAMPLE
                    else -> AnalysisValueStatus.UNKNOWN
                },
                asOf = nowMillis, source = "本地静态情景计算", method = scenario.method, module = "stress",
                display = scenario.estimatedLossUsdt?.let { String.format(Locale.US, "%,.2f USDT", it) }
                    ?: if (scenario.status == AnalysisModuleStatus.INSUFFICIENT_SAMPLE) "样本不足" else "不估算金额",
            )
            c.add(
                path = "stress.${scenario.id}.loss_pct", label = "${scenario.title} 占已估值权益",
                value = scenario.lossPctOfPricedEquity, unit = "ratio",
                status = if (scenario.lossPctOfPricedEquity != null) AnalysisValueStatus.KNOWN else AnalysisValueStatus.UNKNOWN,
                asOf = nowMillis, source = "本地静态情景计算", method = "估算损失 / 已估值权益", module = "stress",
                display = scenario.lossPctOfPricedEquity?.let { pct(it) } ?: "不适用",
            )
        }
        c.add(
            path = "risk_engine.risk_state", label = "本地组合风险状态", value = null, unit = "",
            status = AnalysisValueStatus.KNOWN, asOf = report.snapshotAtMillis, source = "本地组合风险参考",
            method = "只读 S1+ 组合风险桥接结果", module = "risk_engine", display = riskEngine.riskStateLabel,
        )
        c.add(
            path = "risk_engine.portfolio_delta", label = "实际与参考投入差",
            value = report.portfolioDelta, unit = "ratio",
            status = if (report.portfolioDelta != null) AnalysisValueStatus.KNOWN else AnalysisValueStatus.UNKNOWN,
            asOf = report.snapshotAtMillis, source = "本地组合风险参考",
            method = "参考投入权重 − 实际风险资产投入权重", module = "risk_engine",
            display = report.portfolioDelta?.let { signedPct(it) } ?: "未知",
        )
        c.add(
            path = "risk_engine.actual_invested_weight", label = "实际风险资产投入权重",
            value = report.actualInvestedWeight, unit = "ratio",
            status = if (report.actualInvestedWeight != null) AnalysisValueStatus.KNOWN else AnalysisValueStatus.UNKNOWN,
            asOf = report.snapshotAtMillis, source = "本地组合风险参考",
            method = "非稳定币已估值资产价值 / 已估值权益", module = "risk_engine",
        )
        c.add(
            path = "data_quality.status", label = "数据质量状态", value = null, unit = "",
            status = AnalysisValueStatus.KNOWN, asOf = snapshot.receivedAtMillis, source = "本地数据质量审计",
            method = "账户/价格/估值/历史/联动/市场检查聚合", module = "data_quality",
            display = quality.status.label,
        )
        c.add(
            path = "data_quality.account_snapshot_age_ms", label = "账户快照年龄",
            value = quality.accountSnapshotAgeMillis?.toDouble(), unit = "millis",
            status = if (quality.accountSnapshotAgeMillis != null) AnalysisValueStatus.KNOWN else AnalysisValueStatus.UNKNOWN,
            asOf = snapshot.receivedAtMillis, source = "本地数据质量审计", method = "当前时间 − 快照接收时间",
            module = "data_quality",
            display = quality.accountSnapshotAgeMillis?.let { "${it / 1000}s" } ?: "未知",
        )
        return c.result()
    }

    private class Collector(snapshotId: String) {
        private val snapshotId = snapshotId
        private val items = mutableListOf<AnalysisEvidenceItem>()

        fun add(
            path: String,
            label: String,
            value: Double?,
            unit: String,
            status: AnalysisValueStatus,
            asOf: Long?,
            source: String,
            method: String,
            module: String,
            display: String? = null,
        ) {
            if (items.any { it.fieldPath == path }) return
            val id = "E" + (items.size + 1).toString().padStart(3, '0')
            val safeValue = value?.takeIf { it.isFinite() }
            val finalStatus = if (value != null && safeValue == null) AnalysisValueStatus.UNKNOWN else status
            val text = display ?: when {
                safeValue == null -> when (finalStatus) {
                    AnalysisValueStatus.UNKNOWN -> "未知"
                    AnalysisValueStatus.UNPRICED -> "未估值"
                    AnalysisValueStatus.STALE -> "陈旧"
                    AnalysisValueStatus.EXCLUDED -> "已排除"
                    AnalysisValueStatus.INSUFFICIENT_SAMPLE -> "样本不足"
                    AnalysisValueStatus.KNOWN -> "未知"
                }
                unit == "USDT" -> String.format(Locale.US, "%,.2f USDT", safeValue)
                unit == "ratio" -> pct(safeValue)
                unit == "score" -> String.format(Locale.US, "%.0f", safeValue)
                unit == "count" -> safeValue.toInt().toString()
                unit == "rho" -> String.format(Locale.US, "%+.2f", safeValue)
                else -> String.format(Locale.US, "%.4f", safeValue)
            }
            items += AnalysisEvidenceItem(
                id = id,
                fieldPath = path,
                label = label,
                valueDisplay = text,
                numericValue = safeValue,
                unit = unit,
                status = finalStatus,
                asOfMillis = asOf?.takeIf { it > 0L },
                source = source,
                method = method,
                module = module,
            )
        }

        fun result(): EvidenceRegistry = EvidenceRegistry(snapshotId = snapshotId, items = items.toList())
    }

    private fun pct(value: Double): String = String.format(Locale.US, "%.1f%%", value * 100.0)
    private fun signedPct(value: Double): String = String.format(Locale.US, "%+.1f%%", value * 100.0)
}
