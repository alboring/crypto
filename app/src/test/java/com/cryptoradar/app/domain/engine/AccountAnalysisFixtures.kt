package com.cryptoradar.app.domain.engine

import com.cryptoradar.app.domain.model.AccountSection
import com.cryptoradar.app.domain.model.AccountSnapshot
import com.cryptoradar.app.domain.model.BalanceEntry
import com.cryptoradar.app.domain.model.CandlePoint
import com.cryptoradar.app.domain.model.CompactAccountSnapshot
import com.cryptoradar.app.domain.model.DataQualityAssessment
import com.cryptoradar.app.domain.model.DataQualityStatus
import com.cryptoradar.app.domain.model.PortfolioAllocationItem
import com.cryptoradar.app.domain.model.PortfolioAnalysisInputV2
import com.cryptoradar.app.domain.model.PortfolioRiskSummary
import com.cryptoradar.app.domain.model.RawAccountSnapshot
import com.cryptoradar.app.domain.model.SpotPriceQuote
import com.cryptoradar.app.domain.model.SymbolMarketState
import com.cryptoradar.app.domain.model.TrendVolPositionCap
import org.json.JSONArray
import org.json.JSONObject

/** Shared test fixtures for App 2.3 AI v2 analyzers, evidence registry and validator. */
object AccountAnalysisFixtures {
    const val NOW = 1_800_000_000_000L
    const val DAY = 24L * 60L * 60L * 1_000L

    fun snapshot(
        entries: List<BalanceEntry> = listOf(
            BalanceEntry("BTC", AccountSection.TRADING, 1.0),
            BalanceEntry("ETH", AccountSection.FUNDING, 10.0),
            BalanceEntry("USDT", AccountSection.TRADING, 1_000.0),
        ),
        prices: Map<String, Double> = mapOf("BTC" to 50_000.0, "ETH" to 3_000.0, "USDT" to 1.0),
        receivedAtMillis: Long = NOW,
        sourceTimeMillis: Long = receivedAtMillis - 1_000L,
        balancesComplete: Boolean = true,
        hasExcludedParts: Boolean = false,
    ): AccountSnapshot {
        val raw = RawAccountSnapshot(
            entries = entries,
            sourceTimeMillis = sourceTimeMillis,
            receivedAtMillis = receivedAtMillis,
            balancesComplete = balancesComplete,
            hasExcludedParts = hasExcludedParts,
            excludedNote = if (hasExcludedParts) "账户含杠杆部分未纳入" else null,
        )
        val quotes = prices.map { (symbol, price) ->
            symbol to SpotPriceQuote(symbol, price, receivedAtMillis, "test")
        }.toMap()
        return AccountValuationEngine.valuate(raw, quotes, receivedAtMillis) ?: error("fixture valuation failed")
    }

    fun summary(targets: Map<String, Double> = mapOf("BTC" to 0.40, "ETH" to 0.30)): PortfolioRiskSummary {
        val items = targets.map { (symbol, weight) ->
            PortfolioAllocationItem(
                symbol = symbol,
                rawCapWeight = weight,
                normalizedWeight = weight,
                allocatedBudgetUsdt = null,
                capReason = "test",
                effectiveVolAnnualized = 0.5,
                noAddAllowed = false,
            )
        }
        val total = items.sumOf { it.normalizedWeight }
        return PortfolioRiskSummary(
            totalAllocatedWeight = total,
            cashReserveWeight = (1.0 - total).coerceAtLeast(0.0),
            totalBudgetUsdt = null,
            allocatedBudgetUsdt = null,
            cashReserveUsdt = null,
            items = items,
            targetVolCeiling = 0.40,
            estimatedVolUpperBound = total * 0.5,
        )
    }

    fun dailyCandles(
        count: Int = 45,
        start: Double = 100.0,
        step: Double = 0.5,
        phase: Double = 0.0,
        baseMillis: Long = NOW - 100L * DAY,
    ): List<CandlePoint> = (0 until count).map { i ->
        val close = start + step * i + kotlin.math.sin((i + phase) / 3.0) * 0.4
        CandlePoint(
            timestampMillis = baseMillis + i * DAY,
            close = close,
            open = close - 0.1,
            high = close + 0.5,
            low = close - 0.5,
            volume = 1.0,
            isConfirmedClosed = true,
        )
    }

    fun market(
        symbol: String,
        candles: List<CandlePoint> = emptyList(),
        withScores: Boolean = false,
        quality: DataQualityStatus = DataQualityStatus.HEALTHY,
        price: Double = 50_000.0,
        trendUp: Boolean = true,
    ): SymbolMarketState {
        val cap = TrendVolPositionCap(
            ema20 = 101.0,
            ema60 = 100.0,
            rv30 = 0.5,
            trendUp = trendUp,
            targetWeight = 0.4,
            sigmaEff = 0.5,
            targetVolUsed = 0.4,
        )
        return SymbolMarketState(
            symbol = symbol,
            latestPrice = price,
            change24hPercent = -2.0,
            fundingRate = 0.0001,
            isFundingFallbackZero = false,
            dailyCandles = candles,
            trendVolPositionCap = if (withScores) cap else cap,
            dataQuality = DataQualityAssessment(
                status = quality,
                checkedAtMillis = NOW,
                sourceTimestampMillis = NOW - 5_000L,
            ),
            lastTickReceivedAtMillis = NOW - 5_000L,
            lastTickerAtMillis = NOW - 5_000L,
        )
    }

    fun input(
        snapshot: AccountSnapshot? = snapshot(),
        summary: PortfolioRiskSummary = summary(),
        markets: List<SymbolMarketState> = emptyList(),
        staleSymbols: Set<String> = emptySet(),
        storedHistory: List<CompactAccountSnapshot> = emptyList(),
        discipline: String = "只做现货，不加杠杆",
        nowMillis: Long = NOW,
    ): PortfolioAnalysisInputV2? {
        val report = if (snapshot == null) null else AccountRiskBridge.buildFromAccount(
            snapshot = snapshot,
            summary = summary,
            nowMillis = nowMillis,
            roundTripFrictionBps = 16.0,
            marketDataHoldSymbols = staleSymbols,
        )
        return PortfolioAiContextV2Builder.build(
            snapshot = snapshot,
            report = report,
            markets = markets,
            staleSymbols = staleSymbols,
            storedHistory = storedHistory,
            disciplineText = discipline,
            nowMillis = nowMillis,
        )
    }

    fun compactOf(
        snapshot: AccountSnapshot,
        nowMillis: Long = snapshot.receivedAtMillis,
        quality: String = "PASS",
    ): CompactAccountSnapshot? {
        val report = AccountRiskBridge.buildFromAccount(snapshot, summary(), nowMillis, 16.0)
        return PortfolioAiContextV2Builder.compactSnapshotOf(snapshot, report, com.cryptoradar.app.domain.model.AccountDataQualityStatus.valueOf(quality))
    }

    fun evidenceId(input: PortfolioAnalysisInputV2, fieldPath: String): String? =
        input.evidenceRegistry.findByPath(fieldPath)?.id

    /** Builds a structurally valid v2 response bound to the fixture input. */
    fun validJson(
        input: PortfolioAnalysisInputV2,
        findingTitle: String = "资产集中度偏高",
        claim: String = "已估值资产集中度较高",
        riskPath: String = "集中会放大单一资产波动",
        severity: String = "MEDIUM",
        confidence: String = "MEDIUM",
        evidenceIds: List<String>? = null,
        counterIds: List<String>? = null,
        overallStatus: String? = null,
        summary: String = "组合存在集中度风险，需结合数据限制观察",
        historyText: String = "历史样本不足，无法判断趋势",
        correlationText: String = "相关性样本不足，无法判断联动",
        marketText: String = "市场状态数据不足，无法判断",
        stressText: String = "压力情景为静态假设，不是预测",
        blindSpots: List<String> = listOf("历史与联动样本不足"),
        limitations: List<String> = listOf("仅覆盖 OKX 现货账户"),
        asOf: Long = input.snapshotAtMillis,
        snapshotId: String = input.inputSnapshotId,
        findingsOverride: JSONArray? = null,
    ): String {
        val defaultEvidence = evidenceIds ?: listOfNotNull(evidenceId(input, "structure.hhi"))
        val defaultCounter = counterIds ?: emptyList()
        val findings = findingsOverride ?: JSONArray().put(
            JSONObject()
                .put("finding_id", "F001")
                .put("title", findingTitle)
                .put("severity", severity)
                .put("confidence", confidence)
                .put("claim", claim)
                .put("evidence_ids", JSONArray(defaultEvidence))
                .put("risk_path", riskPath)
                .put("counter_evidence_ids", JSONArray(defaultCounter))
                .put("what_to_watch", "关注集中度指标变化")
                .put("invalidated_if", "若集中度指标明显下降"),
        )
        val status = overallStatus ?: if (input.dataQuality.status == com.cryptoradar.app.domain.model.AccountDataQualityStatus.HOLD ||
            input.riskEngine.riskState == "DATA_HOLD"
        ) "DATA_HOLD" else "ATTENTION"
        return JSONObject()
            .put("contract_version", "account_opinion.v2")
            .put("input_snapshot_id", snapshotId)
            .put("overall_status", status)
            .put("executive_summary", summary)
            .put("key_findings", findings)
            .put("portfolio_readthrough", JSONObject()
                .put("structure", "账户结构由本地指标计算")
                .put("history", historyText)
                .put("correlation", correlationText)
                .put("market", marketText)
                .put("stress", stressText))
            .put("blind_spots", JSONArray(blindSpots))
            .put("data_limitations", JSONArray(limitations))
            .put("as_of_ms", asOf)
            .toString()
    }
}
