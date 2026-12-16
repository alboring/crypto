package com.cryptoradar.app.domain.engine

import com.cryptoradar.app.domain.model.AccountDataQualityStatus
import com.cryptoradar.app.domain.model.AccountSection
import com.cryptoradar.app.domain.model.AnalysisModuleStatus
import com.cryptoradar.app.domain.model.AnalysisValueStatus
import com.cryptoradar.app.domain.model.BalanceEntry
import com.cryptoradar.app.domain.model.CandlePoint
import com.cryptoradar.app.domain.model.CompactAccountSnapshot
import com.cryptoradar.app.domain.model.CompactAssetSnapshot
import com.cryptoradar.app.domain.model.ValuationStatus
import kotlin.math.abs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AccountAnalysisAnalyzersTest {

    private val day = AccountAnalysisFixtures.DAY
    private val now = AccountAnalysisFixtures.NOW

    // ------------------------------------------------------------ structure
    @Test
    fun structureComputesConcentrationHhiAndCashDisclosingCoverage() {
        val snapshot = AccountAnalysisFixtures.snapshot()
        val metrics = PortfolioStructureAnalyzer.analyze(snapshot)
        val equity = snapshot.pricedEquityUsdt
        val btcWeight = 50_000.0 / equity
        val ethWeight = 30_000.0 / equity
        val cashWeight = 1_000.0 / equity
        assertEquals(AnalysisModuleStatus.PASS, metrics.status)
        assertEquals(btcWeight, metrics.maxAssetWeight!!, 1e-9)
        assertEquals("BTC", metrics.maxAssetSymbol)
        assertEquals(btcWeight + ethWeight, metrics.top2Weight!!, 1e-9)
        assertEquals(1.0, metrics.top3Weight!!, 1e-9)
        assertEquals(btcWeight * btcWeight + ethWeight * ethWeight + cashWeight * cashWeight, metrics.hhi!!, 1e-9)
        assertEquals(cashWeight, metrics.cashWeight!!, 1e-9)
        assertEquals(1.0, metrics.valuationCoverage!!, 1e-9)
        assertEquals("CASH_LIKE", metrics.categoryWeights["CASH_LIKE"]?.let { "CASH_LIKE" })
        assertEquals(3, metrics.rows.size)
    }

    @Test
    fun structureWithUnpricedAssetIsPartialAndKeepsCoverage() {
        val snapshot = AccountAnalysisFixtures.snapshot(
            entries = listOf(
                BalanceEntry("BTC", AccountSection.TRADING, 1.0),
                BalanceEntry("MYSTERY", AccountSection.TRADING, 42.0),
            ),
        )
        val metrics = PortfolioStructureAnalyzer.analyze(snapshot)
        assertEquals(AnalysisModuleStatus.PARTIAL, metrics.status)
        assertEquals(1, metrics.unpricedAssetCount)
        assertEquals(0.5, metrics.valuationCoverage!!, 1e-9)
        assertTrue(metrics.note.contains("未估值"))
        val mystery = metrics.rows.first { it.symbol == "MYSTERY" }
        assertEquals(AnalysisValueStatus.UNPRICED, mystery.status)
        assertNull(mystery.valueUsdt)
        assertNull(mystery.weight)
    }

    @Test
    fun emptyAccountStructureHasNoFabricatedMetrics() {
        val snapshot = AccountAnalysisFixtures.snapshot(entries = emptyList())
        val metrics = PortfolioStructureAnalyzer.analyze(snapshot)
        assertEquals(0, metrics.assetCount)
        assertNull(metrics.pricedEquityUsdt)
        assertNull(metrics.hhi)
        assertNull(metrics.maxAssetWeight)
        assertNull(metrics.cashWeight)
        assertNull(metrics.valuationCoverage)
        assertNull(PortfolioStructureAnalyzer.analyze(null).pricedEquityUsdt)
    }

    // --------------------------------------------------------- data quality
    @Test
    fun qualityPassesForFreshCompleteValuation() {
        val snapshot = AccountAnalysisFixtures.snapshot()
        val quality = AccountDataQualityAnalyzer.analyze(
            snapshot = snapshot,
            nowMillis = now,
            historySnapshotCount = 3,
            correlationStatus = AnalysisModuleStatus.PASS,
            marketStatus = AnalysisModuleStatus.PASS,
        )
        assertEquals(AccountDataQualityStatus.PASS, quality.status)
        assertEquals(0L, quality.accountSnapshotAgeMillis)
        assertEquals(0.0, quality.oldestPriceAgeMillis!!.toDouble(), 0.0)
        assertTrue(quality.reasons.isEmpty())
    }

    @Test
    fun staleIncompleteFutureAndMisalignedSourcesHold() {
        val staleSnapshot = AccountAnalysisFixtures.snapshot(receivedAtMillis = now - 200_000L)
        val stale = AccountDataQualityAnalyzer.analyze(staleSnapshot, now)
        assertEquals(AccountDataQualityStatus.HOLD, stale.status)
        assertTrue(stale.reasons.any { it.contains("陈旧") || it.contains("未更新") })

        val incomplete = AccountAnalysisFixtures.snapshot(balancesComplete = false)
        assertEquals(AccountDataQualityStatus.HOLD, AccountDataQualityAnalyzer.analyze(incomplete, now).status)

        val future = AccountAnalysisFixtures.snapshot(receivedAtMillis = now + 120_000L)
        assertEquals(AccountDataQualityStatus.HOLD, AccountDataQualityAnalyzer.analyze(future, now).status)

        // App 2.31: uTime is the last balance CHANGE, not snapshot generation time.
        // An idle account with an old uTime stays usable instead of being forced on HOLD.
        val idleSince = AccountAnalysisFixtures.snapshot(sourceTimeMillis = now - 10 * 60_000L)
        val idle = AccountDataQualityAnalyzer.analyze(idleSince, now)
        assertTrue(idle.status != AccountDataQualityStatus.HOLD)
        val timeCheck = idle.checks.first { it.code == "TIME_ALIGNMENT" }
        assertEquals(AccountDataQualityStatus.PASS, timeCheck.status)
        assertTrue(timeCheck.detail.contains("仅作参考"))
        // Only a future uTime is an anomaly.
        val futureSource = AccountAnalysisFixtures.snapshot(sourceTimeMillis = now + 120_000L)
        assertEquals(AccountDataQualityStatus.HOLD, AccountDataQualityAnalyzer.analyze(futureSource, now).status)
        assertTrue(AccountDataQualityAnalyzer.analyze(null, now).status == AccountDataQualityStatus.HOLD)
    }

    @Test
    fun unpricedOrMissingHistoryIsPartialNotPass() {
        val unpricedSnapshot = AccountAnalysisFixtures.snapshot(
            entries = listOf(
                BalanceEntry("BTC", AccountSection.TRADING, 1.0),
                BalanceEntry("MYSTERY", AccountSection.TRADING, 99.0),
            ),
        )
        val quality = AccountDataQualityAnalyzer.analyze(unpricedSnapshot, now, historySnapshotCount = 1)
        assertEquals(AccountDataQualityStatus.PARTIAL, quality.status)
        assertEquals(1, quality.unpricedAssetCount)
        val noHistory = AccountDataQualityAnalyzer.analyze(AccountAnalysisFixtures.snapshot(), now, historySnapshotCount = 1)
        assertEquals(AccountDataQualityStatus.PARTIAL, noHistory.status)
    }

    // ------------------------------------------------------------- history
    private fun compact(
        at: Long,
        btcQty: Double,
        btcPrice: Double,
        ethQty: Double = 10.0,
        ethPrice: Double = 3_000.0,
        cash: Double = 1_000.0,
    ): CompactAccountSnapshot {
        val btcValue = btcQty * btcPrice
        val ethValue = ethQty * ethPrice
        val equity = btcValue + ethValue + cash
        val weights = listOf(btcValue / equity, ethValue / equity, cash / equity)
        return CompactAccountSnapshot(
            snapshotId = "snap-$at",
            receivedAtMillis = at,
            sourceTimeMillis = at - 1_000L,
            pricedEquityUsdt = equity,
            unpricedAssetCount = 0,
            valuationCoverage = 1.0,
            cashWeight = weights[2],
            maxAssetWeight = weights[0],
            top3Weight = weights.sum(),
            hhi = weights.sumOf { it * it },
            riskState = "ATTENTION",
            dataQualityStatus = "PASS",
            assets = listOf(
                CompactAssetSnapshot("BTC", btcQty, btcPrice, btcValue, AnalysisValueStatus.KNOWN),
                CompactAssetSnapshot("ETH", ethQty, ethPrice, ethValue, AnalysisValueStatus.KNOWN),
                CompactAssetSnapshot("USDT", cash, 1.0, cash, AnalysisValueStatus.KNOWN),
            ),
        )
    }

    @Test
    fun historyRequiresPriorSnapshotAndDoesNotFabricateTrend() {
        val current = compact(now, 1.0, 50_000.0)
        val ctx = AccountHistoryAnalyzer.analyze(current, emptyList())
        assertEquals(AnalysisModuleStatus.INSUFFICIENT_SAMPLE, ctx.status)
        assertTrue(ctx.points.isEmpty())
        assertTrue(ctx.note.contains("样本不足"))
        val sameOnly = AccountHistoryAnalyzer.analyze(current, listOf(current))
        assertEquals(AnalysisModuleStatus.INSUFFICIENT_SAMPLE, sameOnly.status)
    }

    @Test
    fun historyComparesRecent24h7dAndDecomposesPriceVsQuantity() {
        val current = compact(now, btcQty = 1.0, btcPrice = 50_000.0)
        val recent = compact(now - 60 * 60_000L, btcQty = 0.5, btcPrice = 40_000.0)
        val before24 = compact(now - day + 10 * 60_000L, btcQty = 0.5, btcPrice = 40_000.0)
        val before7 = compact(now - 7 * day - 60 * 60_000L, btcQty = 0.5, btcPrice = 40_000.0)
        val ctx = AccountHistoryAnalyzer.analyze(current, listOf(recent, before24, before7))
        assertEquals(AnalysisModuleStatus.PASS, ctx.status)
        val point = ctx.points.first { it.label == "recent" }
        assertEquals(AnalysisModuleStatus.PASS, point.status)
        val btc = point.topChanges.first { it.symbol == "BTC" }
        assertEquals(30_000.0, btc.deltaValueUsdt!!, 1e-9)
        assertEquals(20_000.0, btc.quantityEffectUsdt!!, 1e-9)
        assertEquals(5_000.0, btc.priceEffectUsdt!!, 1e-9)
        assertEquals(5_000.0, btc.crossTermUsdt!!, 1e-9)
        assertEquals(
            btc.deltaValueUsdt,
            btc.quantityEffectUsdt!! + btc.priceEffectUsdt!! + btc.crossTermUsdt!!,
            1e-6,
        )
        assertEquals(24L * 60 * 60_000L, ctx.points.first { it.label == "24h" }.targetAgeMillis)
        assertEquals(AnalysisModuleStatus.PASS, ctx.points.first { it.label == "7d" }.status)
        assertTrue(ctx.note.contains("不是收益率归因"))
    }

    @Test
    fun historyMissingWindowIsInsufficientForThatWindowOnly() {
        val current = compact(now, 1.0, 50_000.0)
        val recent = compact(now - 60 * 60_000L, 0.5, 40_000.0)
        val ctx = AccountHistoryAnalyzer.analyze(current, listOf(recent))
        assertEquals(AnalysisModuleStatus.PARTIAL, ctx.status)
        assertEquals(AnalysisModuleStatus.INSUFFICIENT_SAMPLE, ctx.points.first { it.label == "24h" }.status)
        assertNull(ctx.points.first { it.label == "7d" }.equityDeltaPct)
        assertTrue(ctx.points.first { it.label == "24h" }.note.contains("样本不足"))
    }

    @Test
    fun historyUnpricedEndpointDoesNotStateAnEquityChange() {
        val current = compact(now, 1.0, 50_000.0).copy(unpricedAssetCount = 1, dataQualityStatus = "PARTIAL")
        val recent = compact(now - 60 * 60_000L, 0.5, 40_000.0)
        val ctx = AccountHistoryAnalyzer.analyze(current, listOf(recent))
        val point = ctx.points.first { it.label == "recent" }
        assertEquals(AnalysisModuleStatus.PARTIAL, point.status)
        assertNull(point.equityDeltaUsdt)
        assertNull(point.equityDeltaPct)
        assertTrue(point.note.contains("未估值"))
    }

    @Test
    fun historyAttributesFullExitAndNewPositionWhenBothSnapshotsComplete() {
        val before = compact(now - 60 * 60_000L, 1.0, 40_000.0).copy(
            pricedEquityUsdt = 50_000.0,
            assets = listOf(
                CompactAssetSnapshot("BTC", 1.0, 40_000.0, 40_000.0, AnalysisValueStatus.KNOWN),
                CompactAssetSnapshot("SOL", 100.0, 100.0, 10_000.0, AnalysisValueStatus.KNOWN),
            ),
        )
        val current = compact(now, 1.0, 50_000.0).copy(
            pricedEquityUsdt = 80_000.0,
            assets = listOf(
                CompactAssetSnapshot("BTC", 1.0, 50_000.0, 50_000.0, AnalysisValueStatus.KNOWN),
                CompactAssetSnapshot("ETH", 10.0, 3_000.0, 30_000.0, AnalysisValueStatus.KNOWN),
            ),
        )
        val point = AccountHistoryAnalyzer.analyze(current, listOf(before)).points.first { it.label == "recent" }
        assertEquals(AnalysisModuleStatus.PASS, point.status)
        assertEquals(30_000.0, point.equityDeltaUsdt!!, 1e-9)
        assertEquals(0.6, point.equityDeltaPct!!, 1e-9)
        val eth = point.topChanges.first { it.symbol == "ETH" }
        assertEquals(30_000.0, eth.deltaValueUsdt!!, 1e-9)
        assertEquals(30_000.0, eth.quantityEffectUsdt!!, 1e-9)
        assertEquals(0.0, eth.valueBeforeUsdt!!, 0.0)
        assertEquals(AnalysisValueStatus.KNOWN, eth.status)
        val sol = point.topChanges.first { it.symbol == "SOL" }
        assertEquals(-10_000.0, sol.deltaValueUsdt!!, 1e-9)
        assertEquals(-10_000.0, sol.quantityEffectUsdt!!, 1e-9)
        assertEquals(0.0, sol.valueAfterUsdt!!, 0.0)
        assertEquals(AnalysisValueStatus.KNOWN, sol.status)
    }

    // --------------------------------------------------------- correlation
    private fun candlesFromReturns(returns: List<Double>, start: Double = 100.0): List<CandlePoint> {
        var close = start
        val list = mutableListOf(CandlePoint(now - (returns.size + 5L) * day, close, close, close * 1.01, close * 0.99, 1.0, true))
        returns.forEachIndexed { i, r ->
            close *= kotlin.math.exp(r)
            val ts = now - (returns.size - i + 4L) * day
            list += CandlePoint(ts, close, close * 0.999, close * 1.001, close * 0.999, 1.0, true)
        }
        return list
    }

    @Test
    fun singleAssetNeverFabricatesCorrelation() {
        val ctx = AssetCorrelationAnalyzer.analyze(listOf("BTC"), mapOf("BTC" to AccountAnalysisFixtures.dailyCandles()), now)
        assertEquals(AnalysisModuleStatus.INSUFFICIENT_SAMPLE, ctx.status)
        assertTrue(ctx.pairs.isEmpty())
        assertTrue(ctx.note.contains("少于 2"))
        assertNull(ctx.coverageRatio?.takeIf { it == 1.0 && ctx.coveredSymbols.size == 1 && ctx.pairs.isEmpty() && ctx.status == AnalysisModuleStatus.PASS })
    }

    @Test
    fun alignedLogReturnsProduceSymmetricBoundedCorrelationWithSampleCounts() {
        val returns = (0 until 40).map { i -> 0.01 * kotlin.math.sin(i * 0.7) + 0.002 }
        val a = candlesFromReturns(returns)
        val b = candlesFromReturns(returns.map { it * 1.2 })
        val ctx = AssetCorrelationAnalyzer.analyze(
            requestedSymbols = listOf("BTC", "ETH"),
            candlesBySymbol = mapOf("BTC" to a, "ETH" to b),
            nowMillis = now,
            windowDays = 30,
            minSamples = 20,
        )
        assertEquals(AnalysisModuleStatus.PASS, ctx.status)
        assertEquals(30, ctx.sampleCount)
        assertEquals(30, ctx.windowDays)
        val pair = ctx.pairs.single()
        assertEquals("BTC", pair.symbolA)
        assertEquals("ETH", pair.symbolB)
        assertEquals(30, pair.sampleCount)
        assertEquals(1.0, pair.rho!!, 1e-6)
        assertTrue(pair.rho!! in -1.0..1.0)
        assertTrue(ctx.note.contains("不代表因果"))
        assertTrue(ctx.returnType.contains("log_return"))
    }

    @Test
    fun oppositeReturnsGiveNegativeCorrelationWithinRange() {
        val returns = (0 until 30).map { i -> if (i % 2 == 0) 0.02 else -0.015 }
        val a = candlesFromReturns(returns)
        val b = candlesFromReturns(returns.map { -it })
        val ctx = AssetCorrelationAnalyzer.analyze(listOf("BTC", "ETH"), mapOf("BTC" to a, "ETH" to b), now, 30, 20)
        assertEquals(AnalysisModuleStatus.PASS, ctx.status)
        assertEquals(-1.0, ctx.pairs.single().rho!!, 1e-6)
    }

    @Test
    fun missingOrMisalignedSeriesAreDisclosedNotDroppedSilently() {
        val btc = AccountAnalysisFixtures.dailyCandles(count = 45)
        val ethShifted = AccountAnalysisFixtures.dailyCandles(count = 45).map {
            it.copy(timestampMillis = it.timestampMillis + 12 * 60 * 60_000L)
        }
        val missing = AssetCorrelationAnalyzer.analyze(listOf("BTC", "ETH"), mapOf("BTC" to btc), now)
        assertEquals(AnalysisModuleStatus.INSUFFICIENT_SAMPLE, missing.status)
        assertEquals(listOf("ETH"), missing.missingSymbols)
        assertEquals(listOf("BTC"), missing.coveredSymbols)
        assertEquals(0.5, missing.coverageRatio!!, 1e-9)
        val misaligned = AssetCorrelationAnalyzer.analyze(
            listOf("BTC", "ETH"),
            mapOf("BTC" to btc, "ETH" to ethShifted),
            now,
        )
        assertEquals(AnalysisModuleStatus.INSUFFICIENT_SAMPLE, misaligned.status)
        assertTrue(misaligned.pairs.isEmpty() || misaligned.pairs.all { it.rho == null })
        assertTrue(misaligned.note.contains("样本不足") || misaligned.pairs.all { it.note.contains("对齐") })
    }

    @Test
    fun partialCoverageDoesNotClaimFullPortfolio() {
        val btc = candlesFromReturns((0 until 30).map { 0.01 * kotlin.math.sin(it * 0.4) + 0.001 })
        val eth = candlesFromReturns((0 until 30).map { 0.008 * kotlin.math.sin(it * 0.4 + 0.2) + 0.001 })
        val ctx = AssetCorrelationAnalyzer.analyze(
            listOf("BTC", "ETH", "SOL"),
            mapOf("BTC" to btc, "ETH" to eth),
            now,
        )
        assertEquals(AnalysisModuleStatus.PARTIAL, ctx.status)
        assertEquals(listOf("SOL"), ctx.missingSymbols)
        assertTrue(ctx.pairs.single().status == AnalysisModuleStatus.PASS)
        assertTrue(ctx.note.contains("未覆盖"))
    }

    // ------------------------------------------------------------- market
    @Test
    fun marketContextNeverSubstitutesBtcForAnotherAsset() {
        val market = AccountAnalysisFixtures.market("BTC", AccountAnalysisFixtures.dailyCandles())
        val ctx = MarketRegimeContextBuilder.build(listOf("BTC", "ETH"), listOf(market), emptySet(), now)
        assertEquals(AnalysisModuleStatus.PARTIAL, ctx.status)
        val eth = ctx.assets.first { it.symbol == "ETH" }
        assertEquals(AnalysisModuleStatus.UNAVAILABLE, eth.status)
        assertNull(eth.bottomScore)
        assertNull(eth.priceUsdt)
        assertTrue(eth.note.contains("不能用 BTC"))
        assertTrue(ctx.missingSymbols.contains("ETH"))
        assertEquals(AnalysisModuleStatus.UNAVAILABLE, MarketRegimeContextBuilder.build(emptyList(), emptyList(), emptySet(), now).status)
    }

    @Test
    fun staleMarketIsMarkedPartialWithoutInventingScores() {
        val staleMarket = AccountAnalysisFixtures.market("BTC", AccountAnalysisFixtures.dailyCandles(), quality = com.cryptoradar.app.domain.model.DataQualityStatus.STALE)
        val ctx = MarketRegimeContextBuilder.build(listOf("BTC"), listOf(staleMarket), emptySet(), now)
        val btc = ctx.assets.single()
        assertEquals(AnalysisModuleStatus.PARTIAL, btc.status)
        assertTrue(ctx.staleSymbols.contains("BTC"))
        assertNull(btc.bottomScore)
        assertNull(btc.trendUp)
    }

    // ------------------------------------------------------------- stress
    @Test
    fun staticStressScenariosComputeExplicitAssumptionsWithoutPredictionLanguage() {
        val snapshot = AccountAnalysisFixtures.snapshot()
        val correlation = AssetCorrelationAnalyzer.analyze(
            listOf("BTC", "ETH"),
            mapOf(
                "BTC" to AccountAnalysisFixtures.dailyCandles(count = 45),
                "ETH" to AccountAnalysisFixtures.dailyCandles(count = 45, step = 0.5),
            ),
            now,
        )
        val stress = PortfolioStressAnalyzer.analyze(snapshot, correlation)
        val equity = snapshot.pricedEquityUsdt
        assertEquals(80_000.0, stress.riskAssetValueUsdt!!, 1e-9)
        assertEquals(1_000.0, stress.cashReserveValueUsdt!!, 1e-9)
        val down10 = stress.scenarios.first { it.id == "risk_assets_down_10" }
        assertEquals(8_000.0, down10.estimatedLossUsdt!!, 1e-9)
        assertEquals(8_000.0 / equity, down10.lossPctOfPricedEquity!!, 1e-9)
        val down20 = stress.scenarios.first { it.id == "risk_assets_down_20" }
        assertEquals(16_000.0, down20.estimatedLossUsdt!!, 1e-9)
        val btcShock = stress.scenarios.first { it.id == "btc_down_10_others_5" }
        assertEquals(6_500.0, btcShock.estimatedLossUsdt!!, 1e-9)
        val depeg = stress.scenarios.first { it.id == "stablecoin_depeg_5" }
        assertEquals(50.0, depeg.estimatedLossUsdt!!, 1e-9)
        assertTrue(stress.disclaimer.contains("非预测"))
        assertTrue(stress.disclaimer.contains("非 VaR"))
        val highCorr = stress.scenarios.first { it.id == "high_correlation_joint_down_15" }
        assertTrue(highCorr.estimatedLossUsdt == null || highCorr.estimatedLossUsdt!! >= 0.0)
    }

    @Test
    fun stressUnavailableCorrelationAndUnpricedExposureAreNotGuessed() {
        val snapshot = AccountAnalysisFixtures.snapshot(
            entries = listOf(
                BalanceEntry("BTC", AccountSection.TRADING, 1.0),
                BalanceEntry("ETH", AccountSection.FUNDING, 10.0),
                BalanceEntry("USDT", AccountSection.TRADING, 1_000.0),
                BalanceEntry("MYSTERY", AccountSection.TRADING, 50.0),
            ),
        )
        val stress = PortfolioStressAnalyzer.analyze(snapshot, null)
        val highCorr = stress.scenarios.first { it.id == "high_correlation_joint_down_15" }
        assertEquals(AnalysisModuleStatus.INSUFFICIENT_SAMPLE, highCorr.status)
        assertNull(highCorr.estimatedLossUsdt)
        val unknown = stress.scenarios.first { it.id == "unpriced_unknown_exposure" }
        assertNull(unknown.estimatedLossUsdt)
        assertEquals(listOf("MYSTERY"), unknown.coveredSymbols)
        assertEquals(1, stress.unpricedAssetCount)
        assertEquals(AnalysisModuleStatus.PARTIAL, stress.status)
        assertEquals(8_000.0, stress.scenarios.first { it.id == "risk_assets_down_10" }.estimatedLossUsdt!!, 1e-9)
    }

    @Test
    fun stressWithoutCashDoesNotInventDepegLoss() {
        val snapshot = AccountAnalysisFixtures.snapshot(
            entries = listOf(BalanceEntry("BTC", AccountSection.TRADING, 1.0)),
            prices = mapOf("BTC" to 50_000.0),
        )
        val stress = PortfolioStressAnalyzer.analyze(snapshot, null)
        val depeg = stress.scenarios.first { it.id == "stablecoin_depeg_5" }
        assertEquals(0.0, depeg.estimatedLossUsdt!!, 1e-9)
        assertTrue(depeg.note.contains("未持有"))
        assertEquals(0.0, stress.cashReserveValueUsdt!!, 1e-9)
    }

    // --------------------------------------------------- IDs + evidence + builder
    @Test
    fun snapshotIdIsBoundToContentAndTime() {
        val a = AccountAnalysisFixtures.snapshot()
        val b = AccountAnalysisFixtures.snapshot()
        val c = AccountAnalysisFixtures.snapshot(receivedAtMillis = now + 1_000L)
        assertNotNull(AccountSnapshotId.of(a))
        assertEquals(AccountSnapshotId.of(a), AccountSnapshotId.of(b))
        assertFalse(AccountSnapshotId.of(a) == AccountSnapshotId.of(c))
        assertNull(AccountSnapshotId.of(null))
    }

    @Test
    fun v2BuilderProducesVersionedModulesEvidenceAndMinimizedPayload() {
        val markets = listOf(
            AccountAnalysisFixtures.market("BTC", AccountAnalysisFixtures.dailyCandles(count = 60)),
            AccountAnalysisFixtures.market("ETH", AccountAnalysisFixtures.dailyCandles(count = 60)),
        )
        val input = AccountAnalysisFixtures.input(markets = markets)!!
        assertEquals("account_analysis.v2", input.contractVersion)
        assertEquals(com.cryptoradar.app.domain.model.PortfolioAnalysisInputV2.TASK_READ_ONLY_PORTFOLIO_RISK_ANALYSIS, input.task)
        assertEquals(AccountSnapshotId.of(AccountAnalysisFixtures.snapshot()), input.inputSnapshotId)
        assertEquals(input.inputSnapshotId, input.evidenceRegistry.snapshotId)
        assertTrue(input.evidenceRegistry.items.size > 10)
        assertEquals(input.evidenceRegistry.items.size, input.evidenceRegistry.ids().size)
        assertTrue(input.evidenceRegistry.items.all { it.id.matches(Regex("E\\d{3}")) })
        assertTrue(input.evidenceRegistry.findByPath("account.priced_equity_usdt")!!.numericValue!! > 0.0)
        assertNotNull(input.evidenceRegistry.findByPath("structure.hhi"))
        assertNotNull(input.evidenceRegistry.findByPath("history.stored_snapshot_count"))
        assertNotNull(input.evidenceRegistry.findByPath("risk_engine.risk_state"))
        assertNotNull(input.evidenceRegistry.findByPath("data_quality.status"))
        assertTrue(input.payloadJson.contains("\"contract_version\":\"account_analysis.v2\""))
        assertTrue(input.payloadJson.contains("\"evidence_registry\""))
        assertTrue(input.payloadJson.contains("\"user_context\""))
        assertTrue(input.payloadJson.contains("只做现货，不加杠杆"))
        assertFalse(input.payloadJson.contains("apiKey"))
        assertFalse(input.payloadJson.contains("secretKey"))
        assertFalse(input.payloadJson.contains("passphrase"))
        assertFalse(input.payloadJson.contains("alias"))
        assertFalse(input.payloadJson.contains("order_id"))
        assertFalse(input.payloadJson.contains("\"uid\""))
        assertTrue(input.previewLines.isNotEmpty())
        assertTrue(input.limitations.any { it.contains("不代表用户全部个人资产") })
    }

    @Test
    fun v2BuilderKeepsUnpricedAssetsNullAndMarksQualityHoldWhenStale() {
        val snapshot = AccountAnalysisFixtures.snapshot(
            entries = listOf(
                BalanceEntry("BTC", AccountSection.TRADING, 1.0),
                BalanceEntry("MYSTERY", AccountSection.TRADING, 42.0),
            ),
        )
        val input = AccountAnalysisFixtures.input(snapshot = snapshot)!!
        val structureJson = org.json.JSONObject(input.payloadJson).getJSONObject("portfolio_structure")
        val assets = structureJson.getJSONArray("assets")
        var foundNull = false
        for (i in 0 until assets.length()) {
            val row = assets.getJSONObject(i)
            if (row.getString("symbol") == "MYSTERY") {
                assertTrue(row.isNull("value_usdt"))
                assertTrue(row.isNull("weight"))
                assertEquals("UNPRICED", row.getString("status"))
                foundNull = true
            }
        }
        assertTrue(foundNull)
        assertEquals(1, input.account.unpricedAssetCount)
        val cashEvidence = input.evidenceRegistry.findByPath("account.cash_reserve_weight")!!
        assertEquals(AnalysisValueStatus.UNKNOWN, cashEvidence.status)
        assertNull(cashEvidence.numericValue)
        assertFalse(cashEvidence.valueDisplay == "0.0%" || cashEvidence.valueDisplay == "0.0")
        // Stale snapshot makes quality HOLD and risk state DATA_HOLD.
        val stale = AccountAnalysisFixtures.input(
            snapshot = AccountAnalysisFixtures.snapshot(receivedAtMillis = now - 200_000L),
            nowMillis = now,
        )!!
        assertEquals(AccountDataQualityStatus.HOLD, stale.dataQuality.status)
        assertEquals("DATA_HOLD", stale.riskEngine.riskState)
    }

}
