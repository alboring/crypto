package com.cryptoradar.app.domain.engine

import com.cryptoradar.app.domain.model.AccountDataQualityStatus
import com.cryptoradar.app.domain.model.AccountRiskReport
import com.cryptoradar.app.domain.model.AccountSnapshot
import com.cryptoradar.app.domain.model.AccountSnapshotAnalysisContext as AccountSnapshotCtx
import com.cryptoradar.app.domain.model.AnalysisModuleStatus
import com.cryptoradar.app.domain.model.AnalysisValueStatus
import com.cryptoradar.app.domain.model.CompactAccountSnapshot
import com.cryptoradar.app.domain.model.CompactAssetSnapshot
import com.cryptoradar.app.domain.model.PortfolioAnalysisInputV2
import com.cryptoradar.app.domain.model.PortfolioRiskEngineAssetRow
import com.cryptoradar.app.domain.model.PortfolioRiskEngineContext
import com.cryptoradar.app.domain.model.SymbolMarketState
import com.cryptoradar.app.domain.model.UserDisciplineContext
import com.cryptoradar.app.domain.model.ValuationStatus
import java.util.Locale
import org.json.JSONArray
import org.json.JSONObject

/**
 * App 2.3 AI v2 modular context builder. Produces separate status/time-bearing modules,
 * a local EvidenceRegistry and a minimized versioned payload. Missing values stay null with
 * an explicit status and are never replaced by zero.
 */
object PortfolioAiContextV2Builder {

    fun build(
        snapshot: AccountSnapshot?,
        report: AccountRiskReport?,
        markets: List<SymbolMarketState>,
        staleSymbols: Set<String>,
        storedHistory: List<CompactAccountSnapshot>,
        disciplineText: String,
        nowMillis: Long,
    ): PortfolioAnalysisInputV2? {
        if (snapshot == null || report == null) return null
        val snapshotId = AccountSnapshotId.of(snapshot) ?: return null
        val structure = PortfolioStructureAnalyzer.analyze(snapshot)
        val riskSymbols = snapshot.assets
            .filter { !it.isCashLike }
            .map { it.symbol.uppercase() }
            .distinct()
        val candlesBySymbol = markets.associate { it.symbol.uppercase() to it.dailyCandles }
        val correlation = AssetCorrelationAnalyzer.analyze(
            requestedSymbols = riskSymbols,
            candlesBySymbol = candlesBySymbol,
            nowMillis = nowMillis,
        )
        val market = MarketRegimeContextBuilder.build(
            symbols = riskSymbols,
            markets = markets,
            staleSymbols = staleSymbols,
            nowMillis = nowMillis,
        )
        val preliminaryQuality = AccountDataQualityAnalyzer.analyze(
            snapshot = snapshot,
            nowMillis = nowMillis,
            historySnapshotCount = storedHistory.size,
            correlationStatus = correlation.status,
            marketStatus = market.status,
        )
        val compactCurrent = compactSnapshotOf(snapshot, report, preliminaryQuality.status)!!
        val history = AccountHistoryAnalyzer.analyze(compactCurrent, storedHistory)
        val stress = PortfolioStressAnalyzer.analyze(snapshot, correlation)
        val quality = AccountDataQualityAnalyzer.analyze(
            snapshot = snapshot,
            nowMillis = nowMillis,
            historySnapshotCount = storedHistory.size,
            correlationStatus = correlation.status,
            marketStatus = market.status,
        )
        val riskEngine = PortfolioRiskEngineContext(
            dataSource = report.dataSource.label,
            riskState = report.riskState.name,
            riskStateLabel = report.riskState.label,
            primaryReason = report.primaryReason,
            actualInvestedWeight = report.actualInvestedWeight,
            targetInvestedWeight = report.targetInvestedWeight,
            cashReserveWeight = report.cashReserveWeight,
            portfolioDelta = report.portfolioDelta,
            stale = report.stale,
            unpricedAssetCount = report.unpricedAssetCount,
            hasExcludedParts = report.hasExcludedParts,
            assets = report.assets.map { row ->
                PortfolioRiskEngineAssetRow(
                    symbol = row.symbol,
                    valueUsdt = row.valueUsdt,
                    actualWeight = row.actualWeight,
                    targetWeight = row.targetWeight,
                    deltaWeight = row.deltaWeight,
                    action = PortfolioAiContextBuilder.uiActionLabel(row),
                    reasons = row.reasonCodes.map { it.label },
                    valuationStatus = row.valuationStatus.name,
                )
            },
        )
        val registry = PortfolioEvidenceRegistry.build(
            snapshotId = snapshotId,
            snapshot = snapshot,
            report = report,
            structure = structure,
            history = history,
            correlation = correlation,
            market = market,
            stress = stress,
            quality = quality,
            riskEngine = riskEngine,
            nowMillis = nowMillis,
        )
        val limitations = buildList {
            addAll(quality.reasons)
            if (history.status != AnalysisModuleStatus.PASS) add(history.note)
            if (correlation.status != AnalysisModuleStatus.PASS) add(correlation.note)
            if (market.status != AnalysisModuleStatus.PASS) add(market.note)
            if (report.stale) add("账户数据陈旧：不输出确定性方向")
            if (snapshot.unpricedAssetCount > 0) add("${snapshot.unpricedAssetCount} 项资产未估值：不计入估值与损失金额")
            if (snapshot.hasExcludedParts) add(snapshot.excludedNote ?: "账户含未纳入模型的衍生品/借贷部分")
            add("仅覆盖 OKX 现货交易账户与资金账户，不代表用户全部个人资产")
        }.distinct()
        val account = AccountSnapshotCtx(
            exchange = snapshot.exchange,
            accountScope = "spot_trading_and_funding",
            balanceStatus = quality.status,
            snapshotAtMillis = snapshot.receivedAtMillis.takeIf { it > 0L },
            sourceTimeMillis = snapshot.sourceTimeMillis.takeIf { it > 0L },
            pricedEquityUsdt = if (snapshot.receivedAtMillis > 0L) snapshot.pricedEquityUsdt else null,
            pricedEquityStatus = if (snapshot.receivedAtMillis > 0L) AnalysisValueStatus.KNOWN else AnalysisValueStatus.UNKNOWN,
            valuationCoverage = structure.valuationCoverage,
            unpricedAssetCount = snapshot.unpricedAssetCount,
            cashReserveWeight = structure.cashWeight,
            hasExcludedParts = snapshot.hasExcludedParts,
            excludedNote = snapshot.excludedNote,
        )
        val userContext = UserDisciplineContext(disciplineText.trim().take(1200))
        val base = PortfolioAnalysisInputV2(
            inputSnapshotId = snapshotId,
            generatedAtMillis = nowMillis,
            snapshotAtMillis = snapshot.receivedAtMillis,
            account = account,
            structure = structure,
            history = history,
            correlation = correlation,
            market = market,
            stress = stress,
            dataQuality = quality,
            riskEngine = riskEngine,
            userContext = userContext,
            evidenceRegistry = registry,
            limitations = limitations,
        )
        val payload = encodePayload(base)
        val preview = buildPreviewLines(base)
        return base.copy(payloadJson = payload, previewLines = preview)
    }

    /** Compact persisted snapshot (no alias/credentials) used for future history comparisons. */
    fun compactSnapshotOf(
        snapshot: AccountSnapshot,
        report: AccountRiskReport?,
        qualityStatus: AccountDataQualityStatus,
    ): CompactAccountSnapshot? {
        val id = AccountSnapshotId.of(snapshot) ?: return null
        val structure = PortfolioStructureAnalyzer.analyze(snapshot)
        return CompactAccountSnapshot(
            snapshotId = id,
            receivedAtMillis = snapshot.receivedAtMillis,
            sourceTimeMillis = snapshot.sourceTimeMillis.takeIf { it > 0L },
            pricedEquityUsdt = if (snapshot.receivedAtMillis > 0L) snapshot.pricedEquityUsdt else null,
            unpricedAssetCount = snapshot.unpricedAssetCount,
            valuationCoverage = structure.valuationCoverage,
            cashWeight = structure.cashWeight,
            maxAssetWeight = structure.maxAssetWeight,
            top3Weight = structure.top3Weight,
            hhi = structure.hhi,
            riskState = report?.riskState?.name,
            dataQualityStatus = qualityStatus.name,
            assets = snapshot.assets.map { asset ->
                CompactAssetSnapshot(
                    symbol = asset.symbol,
                    quantity = asset.quantity.takeIf { it.isFinite() && it >= 0.0 },
                    priceUsdt = asset.priceUsdt?.takeIf { it.isFinite() && it > 0.0 },
                    valueUsdt = asset.valueUsdt?.takeIf { it.isFinite() && it >= 0.0 },
                    status = if (asset.valuationStatus == ValuationStatus.PRICED && asset.valueUsdt != null)
                        AnalysisValueStatus.KNOWN else AnalysisValueStatus.UNPRICED,
                )
            },
        )
    }

    private fun encodePayload(input: PortfolioAnalysisInputV2): String {
        val json = JSONObject()
            .put("contract_version", input.contractVersion)
            .put("task", input.task)
            .put("input_snapshot_id", input.inputSnapshotId)
            .put("generated_at_ms", input.generatedAtMillis)
            .put("snapshot_at_ms", input.snapshotAtMillis)
        json.put(
            "account",
            JSONObject()
                .put("exchange", input.account.exchange)
                .put("account_scope", input.account.accountScope)
                .put("balance_status", input.account.balanceStatus.name)
                .put("snapshot_at_ms", nullable(input.account.snapshotAtMillis))
                .put("source_time_ms", nullable(input.account.sourceTimeMillis))
                .put(
                    "priced_equity_usdt",
                    valueObject(input.account.pricedEquityUsdt, input.account.pricedEquityStatus, "USDT"),
                )
                .put(
                    "valuation_coverage",
                    valueObject(input.account.valuationCoverage, input.account.pricedEquityStatus, "ratio"),
                )
                .put("unpriced_asset_count", nullable(input.account.unpricedAssetCount))
                .put("cash_reserve_weight", nullable(input.account.cashReserveWeight))
                .put("has_excluded_parts", input.account.hasExcludedParts)
                .put("excluded_note", input.account.excludedNote ?: JSONObject.NULL),
        )
        val s = input.structure
        json.put(
            "portfolio_structure",
            JSONObject()
                .put("status", s.status.name)
                .put("priced_equity_usdt", nullable(s.pricedEquityUsdt))
                .put("asset_count", nullable(s.assetCount))
                .put("priced_asset_count", nullable(s.pricedAssetCount))
                .put("unpriced_asset_count", nullable(s.unpricedAssetCount))
                .put("valuation_coverage", nullable(s.valuationCoverage))
                .put("max_asset_weight", nullable(s.maxAssetWeight))
                .put("max_asset_symbol", s.maxAssetSymbol ?: JSONObject.NULL)
                .put("top2_weight", nullable(s.top2Weight))
                .put("top3_weight", nullable(s.top3Weight))
                .put("hhi", nullable(s.hhi))
                .put("cash_weight", nullable(s.cashWeight))
                .put("category_weights", JSONObject().apply { s.categoryWeights.forEach { (k, v) -> put(k, nullable(v)) } })
                .put(
                    "assets",
                    JSONArray().apply {
                        s.rows.forEach { row ->
                            put(
                                JSONObject().put("symbol", row.symbol)
                                    .put("value_usdt", nullable(row.valueUsdt))
                                    .put("weight", nullable(row.weight))
                                    .put("status", row.status.name)
                                    .put("category", row.category),
                            )
                        }
                    },
                )
                .put("note", s.note),
        )
        val h = input.history
        json.put(
            "history",
            JSONObject()
                .put("status", h.status.name)
                .put("stored_snapshot_count", h.storedSnapshotCount)
                .put("available_days", nullable(h.availableDays))
                .put("attribution_method", h.attributionMethod)
                .put("note", h.note)
                .put(
                    "comparison_points",
                    JSONArray().apply {
                        h.points.forEach { p ->
                            put(
                                JSONObject()
                                    .put("label", p.label)
                                    .put("target_age_ms", p.targetAgeMillis)
                                    .put("compared_at_ms", nullable(p.comparedAtMillis))
                                    .put("status", p.status.name)
                                    .put("equity_before_usdt", nullable(p.pricedEquityBeforeUsdt))
                                    .put("equity_after_usdt", nullable(p.pricedEquityAfterUsdt))
                                    .put("equity_delta_usdt", nullable(p.equityDeltaUsdt))
                                    .put("equity_delta_pct", nullable(p.equityDeltaPct))
                                    .put("max_asset_weight_before", nullable(p.maxAssetWeightBefore))
                                    .put("max_asset_weight_after", nullable(p.maxAssetWeightAfter))
                                    .put("hhi_before", nullable(p.hhiBefore))
                                    .put("hhi_after", nullable(p.hhiAfter))
                                    .put("cash_weight_before", nullable(p.cashWeightBefore))
                                    .put("cash_weight_after", nullable(p.cashWeightAfter))
                                    .put("risk_state_before", p.riskStateBefore ?: JSONObject.NULL)
                                    .put("risk_state_after", p.riskStateAfter ?: JSONObject.NULL)
                                    .put("note", p.note)
                                    .put(
                                        "top_changes",
                                        JSONArray().apply {
                                            p.topChanges.forEach { c ->
                                                put(
                                                    JSONObject()
                                                        .put("symbol", c.symbol)
                                                        .put("delta_value_usdt", nullable(c.deltaValueUsdt))
                                                        .put("quantity_effect_usdt", nullable(c.quantityEffectUsdt))
                                                        .put("price_effect_usdt", nullable(c.priceEffectUsdt))
                                                        .put("cross_term_usdt", nullable(c.crossTermUsdt))
                                                        .put("status", c.status.name),
                                                )
                                            }
                                        },
                                    ),
                            )
                        }
                    },
                ),
        )
        val corr = input.correlation
        json.put(
            "correlation",
            JSONObject()
                .put("status", corr.status.name)
                .put("window_days", corr.windowDays)
                .put("return_type", corr.returnType)
                .put("requested_symbols", JSONArray(corr.requestedSymbols))
                .put("covered_symbols", JSONArray(corr.coveredSymbols))
                .put("missing_symbols", JSONArray(corr.missingSymbols))
                .put("sample_count", corr.sampleCount)
                .put("coverage_ratio", nullable(corr.coverageRatio))
                .put("note", corr.note)
                .put(
                    "pairs",
                    JSONArray().apply {
                        corr.pairs.forEach { p ->
                            put(
                                JSONObject()
                                    .put("symbol_a", p.symbolA)
                                    .put("symbol_b", p.symbolB)
                                    .put("rho", nullable(p.rho))
                                    .put("sample_count", p.sampleCount)
                                    .put("window_days", p.windowDays)
                                    .put("status", p.status.name)
                                    .put("note", p.note),
                            )
                        }
                    },
                ),
        )
        val m = input.market
        json.put(
            "market_context",
            JSONObject()
                .put("status", m.status.name)
                .put("missing_symbols", JSONArray(m.missingSymbols))
                .put("stale_symbols", JSONArray(m.staleSymbols))
                .put("note", m.note)
                .put(
                    "assets",
                    JSONArray().apply {
                        m.assets.forEach { a ->
                            put(
                                JSONObject()
                                    .put("symbol", a.symbol)
                                    .put("status", a.status.name)
                                    .put("price_usdt", nullable(a.priceUsdt))
                                    .put("change_24h_pct", nullable(a.change24hPercent))
                                    .put("bottom_score", nullable(a.bottomScore))
                                    .put("top_score", nullable(a.topScore))
                                    .put("trend_up", nullable(a.trendUp))
                                    .put("target_vol_ceiling", nullable(a.targetVolCeiling))
                                    .put("sigma_eff", nullable(a.sigmaEff))
                                    .put("tail_brake_active", nullable(a.tailBrakeActive))
                                    .put("data_quality_status", a.dataQualityStatus ?: JSONObject.NULL)
                                    .put("data_at_ms", nullable(a.marketDataAtMillis))
                                    .put("note", a.note),
                            )
                        }
                    },
                ),
        )
        val st = input.stress
        json.put(
            "stress_scenarios",
            JSONObject()
                .put("status", st.status.name)
                .put("priced_equity_usdt", nullable(st.pricedEquityUsdt))
                .put("risk_asset_value_usdt", nullable(st.riskAssetValueUsdt))
                .put("cash_reserve_value_usdt", nullable(st.cashReserveValueUsdt))
                .put("unpriced_asset_count", nullable(st.unpricedAssetCount))
                .put("disclaimer", st.disclaimer)
                .put(
                    "scenarios",
                    JSONArray().apply {
                        st.scenarios.forEach { sc ->
                            put(
                                JSONObject()
                                    .put("id", sc.id)
                                    .put("title", sc.title)
                                    .put("assumption", sc.assumption)
                                    .put("covered_symbols", JSONArray(sc.coveredSymbols))
                                    .put("method", sc.method)
                                    .put("estimated_loss_usdt", nullable(sc.estimatedLossUsdt))
                                    .put("loss_pct_of_priced_equity", nullable(sc.lossPctOfPricedEquity))
                                    .put("status", sc.status.name)
                                    .put("note", sc.note),
                            )
                        }
                    },
                ),
        )
        val re = input.riskEngine
        json.put(
            "risk_engine",
            JSONObject()
                .put("data_source", re.dataSource)
                .put("risk_state", re.riskState)
                .put("risk_state_label", re.riskStateLabel)
                .put("primary_reason", re.primaryReason)
                .put("actual_invested_weight", nullable(re.actualInvestedWeight))
                .put("target_invested_weight", nullable(re.targetInvestedWeight))
                .put("cash_reserve_weight", nullable(re.cashReserveWeight))
                .put("portfolio_delta", nullable(re.portfolioDelta))
                .put("stale", re.stale)
                .put("unpriced_asset_count", nullable(re.unpricedAssetCount))
                .put("has_excluded_parts", re.hasExcludedParts)
                .put(
                    "asset_actions",
                    JSONArray().apply {
                        re.assets.forEach { a ->
                            put(
                                JSONObject().put("symbol", a.symbol)
                                    .put("value_usdt", nullable(a.valueUsdt))
                                    .put("actual_weight", nullable(a.actualWeight))
                                    .put("target_weight", nullable(a.targetWeight))
                                    .put("delta_weight", nullable(a.deltaWeight))
                                    .put("action", a.action)
                                    .put("reasons", JSONArray(a.reasons))
                                    .put("valuation_status", a.valuationStatus),
                            )
                        }
                    },
                ),
        )
        val dq = input.dataQuality
        json.put(
            "data_quality",
            JSONObject()
                .put("status", dq.status.name)
                .put("account_snapshot_age_ms", nullable(dq.accountSnapshotAgeMillis))
                .put("oldest_price_age_ms", nullable(dq.oldestPriceAgeMillis))
                .put("newest_price_age_ms", nullable(dq.newestPriceAgeMillis))
                .put("valuation_coverage", nullable(dq.valuationCoverage))
                .put("unpriced_asset_count", nullable(dq.unpricedAssetCount))
                .put("reasons", JSONArray(dq.reasons))
                .put(
                    "checks",
                    JSONArray().apply {
                        dq.checks.forEach { c ->
                            put(
                                JSONObject().put("code", c.code).put("label", c.label)
                                    .put("passed", c.passed).put("status", c.status.name)
                                    .put("detail", c.detail).put("as_of_ms", nullable(c.asOfMillis)),
                            )
                        }
                    },
                ),
        )
        json.put(
            "user_context",
            JSONObject()
                .put("discipline_text", input.userContext.disciplineText)
                .put("note", input.userContext.note),
        )
        json.put(
            "evidence_registry",
            JSONArray().apply {
                input.evidenceRegistry.items.forEach { e ->
                    put(
                        JSONObject().put("id", e.id)
                            .put("field", e.fieldPath)
                            .put("label", e.label)
                            .put("value", e.valueDisplay)
                            .put("unit", e.unit)
                            .put("status", e.status.name)
                            .put("as_of_ms", nullable(e.asOfMillis))
                            .put("source", e.source)
                            .put("method", e.method)
                            .put("module", e.module),
                    )
                }
            },
        )
        json.put("limitations", JSONArray(input.limitations))
        return json.toString()
    }

    private fun buildPreviewLines(input: PortfolioAnalysisInputV2): List<String> = buildList {
        add("快照 ${input.inputSnapshotId} · 数据时间 ${formatTime(input.snapshotAtMillis)} · 数据质量 ${input.dataQuality.status.label}")
        add("已估值权益 ${input.account.pricedEquityUsdt?.let { formatUsdt(it) } ?: "未知"} USDT · 未估值 ${input.account.unpricedAssetCount ?: "未知"} 项")
        add("结构：${input.structure.note}")
        add("历史：${input.history.note}")
        add("联动：${input.correlation.note}")
        add("市场：${input.market.note}")
        add("压力：${input.stress.status.label} · ${input.stress.disclaimer}")
        add("本地风险引擎：${input.riskEngine.riskStateLabel} · ${input.riskEngine.primaryReason}")
        add("发送内容仅含上述聚合模块、证据白名单、用户纪律文本；不含 API Key、UID、订单号。")
    }

    private fun valueObject(value: Double?, status: AnalysisValueStatus, unit: String): JSONObject =
        JSONObject().put("value", nullable(value)).put("status", if (value == null) AnalysisValueStatus.UNKNOWN.name else status.name).put("unit", unit)

    private fun nullable(value: Any?): Any = when (value) {
        null -> JSONObject.NULL
        is Double -> if (value.isFinite()) value else JSONObject.NULL
        else -> value
    }

    private fun formatUsdt(value: Double): String = String.format(Locale.US, "%,.2f", value)
    private fun formatTime(millis: Long?): String =
        if (millis == null || millis <= 0L) "未知" else java.text.SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.CHINA)
            .format(java.util.Date(millis))
}
