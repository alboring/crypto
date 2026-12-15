package com.cryptoradar.app.data.repository

import com.cryptoradar.app.domain.engine.HistoricalOddsLookup
import com.cryptoradar.app.data.local.AlertHistoryRecord
import com.cryptoradar.app.data.local.ResearchBundle
import com.cryptoradar.app.domain.model.AiAuditRequestContext
import com.cryptoradar.app.domain.model.AiScoreMode
import com.cryptoradar.app.domain.model.BottomScoreResult
import com.cryptoradar.app.domain.model.DriftAssessment
import com.cryptoradar.app.domain.model.FlashCrashAlert
import com.cryptoradar.app.domain.model.HoldRiskContext
import com.cryptoradar.app.domain.model.ResearchContextPayload
import com.cryptoradar.app.domain.model.SymbolMarketState
import com.cryptoradar.app.domain.model.TopScoreResult
import com.cryptoradar.app.domain.model.TrendVolPositionCap
import java.util.Locale
import org.json.JSONArray
import org.json.JSONObject

data class DeepSeekAuditSnapshot(
    val symbol: String,
    val mode: AiScoreMode,
    val compositeScore: Int?,
    val latestPrice: Double?,
    val sma200: Double?,
    val smaPeriodUsed: Int?,
    val isPartialSma: Boolean,
    val mayerMultiple: Double?,
    val dailyRsi14: Double?,
    val weeklyRsi14: Double?,
    val fundingRateDecimal: Double?,
    val fundingRatePercent: Double?,
    val fundingFallbackZero: Boolean,
    val fearGreedIndex: Int?,
    val fearGreedClassification: String?,
    val flashCrashStatus: String,
    val currentBatchPlan: AiAuditRequestContext,
    val recentAlerts: List<AlertHistoryRecord>,
    /** Read-only research facts (admission state, regime, conditional probability, drift). */
    val researchContext: ResearchContextPayload? = null,
    /** Optional local position state; never fetched from an exchange. */
    val holdRiskContext: HoldRiskContext? = null,
    /** Read-only S1_EMA reference position cap (App 0.6); not an entry signal. */
    val trendVolPositionCap: TrendVolPositionCap? = null,
    /** App 2.2: data timestamp and unified quality summary for the audit evidence trail. */
    val dataTimestampMillis: Long? = null,
    val dataQualityStatus: String? = null,
    val dataQualityReasons: List<String> = emptyList(),
) {
    /** Compact JSON payload sent as the model's user message. */
    fun toUserPrompt(): String {
        val indicators = JSONObject()
            .put("current_price_usdt", latestPrice.asJsonValue())
            .put("sma_200d_usdt", sma200.asJsonValue())
            .put("sma_period_used", smaPeriodUsed ?: JSONObject.NULL)
            .put("is_partial_sma", isPartialSma)
            .put("mayer_multiple", mayerMultiple.asJsonValue())
            .put("rsi_14", JSONObject()
                .put("daily", dailyRsi14.asJsonValue())
                .put("weekly", weeklyRsi14.asJsonValue()))
            .put("funding_rate_decimal", fundingRateDecimal.asJsonValue())
            .put("funding_rate_percent", fundingRatePercent.asJsonValue())
            .put("funding_fallback_zero", fundingFallbackZero)
            .put("fear_greed_index", fearGreedIndex ?: JSONObject.NULL)
            .put("fear_greed_classification", fearGreedClassification ?: JSONObject.NULL)
            .put("one_minute_flash_crash", flashCrashStatus)

        val plan = currentBatchPlan.batchPlan?.let { batchPlan ->
            JSONObject()
                .put("calculator_mode", batchPlan.mode.wireValue)
                .put("base_price_usdt", batchPlan.basePrice.asJsonValue())
                .put("tiers", JSONArray().apply {
                    batchPlan.tiers.forEach { tier ->
                        put(
                            JSONObject()
                                .put("level", tier.level)
                                .put("price_usdt", tier.price.asJsonValue())
                                .put("discount_percent", tier.discountPercent.asJsonValue())
                                .put("weight_percent", tier.weightPercent.asJsonValue())
                                .put("amount_usdt", tier.amountUsdt.asJsonValue())
                                .put("quantity", tier.quantity.asJsonValue()),
                        )
                    }
                })
        } ?: JSONObject().put("available", false)

        val alerts = JSONArray().apply {
            recentAlerts.forEach { alert ->
                put(
                    JSONObject()
                        .put("symbol", alert.symbol)
                        .put("type", alert.type.wireValue)
                        .put("label", alert.type.label)
                        .put("triggered_at_ms", alert.timestampMillis)
                        .put("score", alert.score ?: JSONObject.NULL)
                        .put("detail", alert.detail ?: JSONObject.NULL),
                )
            }
        }

        val research = researchContext?.let { context ->
            JSONObject()
                .put("research_status", context.researchStatus)
                .put("admitted_tasks", JSONArray().apply {
                    context.admittedTasks.forEach { put(it) }
                })
                .put("bottom_direction_admitted_models", context.bottomAdmittedCount)
                .put("symbol_regime_v2", context.symbolRegime ?: JSONObject.NULL)
                .put("regime_attribution", context.regimeAttribution)
                .put("conditional_horizon_days", context.conditionalHorizonDays)
                .put("conditional_hit_rate", context.conditionalRate.asJsonValue())
                .put("conditional_ci_lo", context.conditionalCiLo.asJsonValue())
                .put("conditional_ci_hi", context.conditionalCiHi.asJsonValue())
                .put("conditional_n_eff", context.conditionalNEff.asJsonValue())
                .put("conditional_sample_size", context.conditionalSampleSize)
                .put("conditional_bucket", context.conditionalBucket ?: JSONObject.NULL)
                .put("conditional_caliber", context.conditionalCaliber ?: JSONObject.NULL)
                .put("drift_status", context.driftStatus)
                .put("drift_settled_samples", context.driftSamples)
                .put("drift_observed_hit_rate", context.driftObservedHitRate.asJsonValue())
                .put("drift_expected_hit_rate", context.driftExpectedRate.asJsonValue())
                .put("drift_note", context.driftNote)
                .put("task_raw_pass_count", context.taskRawPassCount)
                .put("task_raw_pass_names", JSONArray().apply { context.taskRawPassNames.forEach { put(it) } })
                .put("model_admitted_count", context.modelAdmittedCount)
                .put("strategy_decision", context.strategyDecision)
                .put("signals_enabled", context.signalsEnabled)
                .put("auto_trading_enabled", context.autoTradingEnabled)
                .put("freshness_label", context.freshnessLabel)
                .put("integrity_valid", context.integrityValid)
                .put("integrity_violations", JSONArray().apply { context.integrityViolations.forEach { put(it) } })
                .put("bundle_sha256", context.bundleSha256)
                .put("generated_at_utc", context.generatedAtUtc)
        } ?: JSONObject().put("available", false)

        val holdRisk = holdRiskContext?.let { hold ->
            JSONObject()
                .put("source", "user_input_local_only")
                .put("position_percent", hold.positionPercent.asJsonValue())
                .put("average_cost_usdt", hold.averageCostUsdt.asJsonValue())
        } ?: JSONObject().put("available", false)

        // Read-only S1+ reference cap for an asset that is ALREADY held (App 2.1).
        val trendVol = trendVolPositionCap?.let { cap ->
            JSONObject()
                .put("formula", "S1_PLUS_V2_2")
                .put("engine_version", cap.engineVersion)
                .put("ema20", cap.ema20.asJsonValue())
                .put("ema60", cap.ema60.asJsonValue())
                .put("ema_diff_ratio", cap.emaDiffRatio.asJsonValue())
                .put("in_hysteresis_band", cap.inHysteresisBand)
                .put("trend_up", cap.trendUp)
                .put("rv30", cap.rv30.asJsonValue())
                .put("sigma_ewma14", cap.sigmaEwma14.asJsonValue())
                .put("sigma_rs20", cap.sigmaRs20.asJsonValue())
                .put("sigma_eff", cap.sigmaEff.asJsonValue())
                .put("sigma_basis", cap.sigmaBasis.label)
                .put("state_engine_version", cap.stateEngineVersion)
                .put("target_vol_ceiling", cap.targetVolUsed.asJsonValue())
                .put("macro_sma200", cap.macroSma200.asJsonValue())
                .put("macro_factor", cap.macroFactor.asJsonValue())
                .put("tail_brake_active", cap.tailBrakeActive)
                .put("no_add_allowed", cap.noAddAllowed)
                .put("risk_budget_applied", cap.riskBudgetApplied.asJsonValue())
                .put("cap_bind_reason", cap.capBindReason.label)
                .put("target_weight_cap", cap.targetWeight.asJsonValue())
                .put("scope", "position_sizing_reference_for_already_held_asset_only")
                .put("is_buy_signal", false)
        } ?: JSONObject().put("available", false)

        return JSONObject()
            .put("symbol", "$symbol-USDT")
            .put("mode", mode.wireValue)
            .put("mode_label", mode.label)
            .put("composite_score", compositeScore ?: JSONObject.NULL)
            .put("indicators", indicators)
            .put("current_batch_plan", plan)
            .put("recent_7d_alerts", alerts)
            .put("research_context", research)
            .put("hold_risk_context", holdRisk)
            .put("trend_vol_position_cap", trendVol)
            .put("data_timestamp_ms", dataTimestampMillis ?: JSONObject.NULL)
            .put(
                "data_quality",
                JSONObject()
                    .put("status", dataQualityStatus ?: "UNKNOWN")
                    .put("reasons", JSONArray().apply { dataQualityReasons.forEach { put(it) } }),
            )
            .toString()
    }
}

/** Collects the live scored state, calculator output, and locally retained alert history. */
object AiContextBuilder {
    fun build(
        market: SymbolMarketState,
        requestContext: AiAuditRequestContext,
        recentAlerts: List<AlertHistoryRecord>,
        researchContext: ResearchContextPayload? = null,
        holdRiskContext: HoldRiskContext? = null,
    ): DeepSeekAuditSnapshot = fromScores(
        symbol = market.symbol,
        mode = requestContext.scoreMode,
        bottom = market.score,
        top = market.topScore,
        latestPrice = market.latestPrice,
        fundingRate = market.fundingRate,
        fundingFallbackZero = market.isFundingFallbackZero,
        flashCrash = market.flashCrash,
        batchContext = requestContext,
        recentAlerts = recentAlerts,
        researchContext = researchContext,
        holdRiskContext = holdRiskContext,
        trendVolPositionCap = market.trendVolPositionCap,
        dataTimestampMillis = market.lastTickReceivedAtMillis ?: market.dataQuality?.sourceTimestampMillis,
        dataQualityStatus = market.dataQuality?.status?.name,
        dataQualityReasons = market.dataQuality?.reasonCodes?.map { it.label }.orEmpty(),
    )

    fun fromScores(
        symbol: String,
        mode: AiScoreMode,
        bottom: BottomScoreResult?,
        top: TopScoreResult?,
        latestPrice: Double? = bottom?.mayerDimension?.latestPrice ?: top?.mayerDimension?.latestPrice,
        fundingRate: Double? = bottom?.fundingDimension?.fundingRate ?: top?.fundingDimension?.fundingRate,
        fundingFallbackZero: Boolean = bottom?.fundingDimension?.isFallbackZero
            ?: top?.fundingDimension?.isFallbackZero ?: true,
        flashCrash: FlashCrashAlert? = null,
        flashCrashStatusOverride: String? = null,
        batchContext: AiAuditRequestContext = AiAuditRequestContext(scoreMode = mode),
        recentAlerts: List<AlertHistoryRecord> = emptyList(),
        researchContext: ResearchContextPayload? = null,
        holdRiskContext: HoldRiskContext? = null,
        trendVolPositionCap: TrendVolPositionCap? = null,
        dataTimestampMillis: Long? = null,
        dataQualityStatus: String? = null,
        dataQualityReasons: List<String> = emptyList(),
    ): DeepSeekAuditSnapshot {
        val bottomMayer = bottom?.mayerDimension
        val topMayer = top?.mayerDimension
        val bottomRsi = bottom?.rsiDimension
        val topRsi = top?.rsiDimension
        val bottomFunding = bottom?.fundingDimension
        val topFunding = top?.fundingDimension
        val bottomFearGreed = bottom?.fearGreedDimension
        val topFearGreed = top?.fearGreedDimension
        val rate = fundingRate ?: bottomFunding?.fundingRate ?: topFunding?.fundingRate
        val flashStatus = flashCrashStatusOverride ?: flashCrash?.let {
            "已触发，跌幅 " + String.format(Locale.US, "%.2f", it.dropPercent) + "%"
        } ?: "当前没有已触发的 1m 急跌插针告警"

        return DeepSeekAuditSnapshot(
            symbol = symbol,
            mode = mode,
            compositeScore = if (mode == AiScoreMode.BOTTOM) bottom?.totalScore else top?.totalScore,
            latestPrice = latestPrice,
            sma200 = bottomMayer?.sma200 ?: topMayer?.sma200,
            smaPeriodUsed = bottomMayer?.smaPeriodUsed ?: topMayer?.smaPeriodUsed,
            isPartialSma = bottomMayer?.isPartialSma ?: topMayer?.isPartialSma ?: false,
            mayerMultiple = bottomMayer?.mayerMultiple ?: topMayer?.mayerMultiple,
            dailyRsi14 = bottomRsi?.dailyRsi14 ?: topRsi?.dailyRsi14,
            weeklyRsi14 = bottomRsi?.weeklyRsi14 ?: topRsi?.weeklyRsi14,
            fundingRateDecimal = rate,
            fundingRatePercent = rate?.let { it * 100.0 }
                ?: bottomFunding?.fundingRatePercent ?: topFunding?.fundingRatePercent,
            fundingFallbackZero = fundingFallbackZero,
            fearGreedIndex = bottomFearGreed?.indexValue ?: topFearGreed?.indexValue,
            fearGreedClassification = bottomFearGreed?.classification ?: topFearGreed?.classification,
            flashCrashStatus = flashStatus,
            currentBatchPlan = batchContext,
            recentAlerts = recentAlerts,
            researchContext = researchContext,
            holdRiskContext = holdRiskContext,
            trendVolPositionCap = trendVolPositionCap,
            dataTimestampMillis = dataTimestampMillis,
            dataQualityStatus = dataQualityStatus,
            dataQualityReasons = dataQualityReasons,
        )
    }

    /**
     * Builds the read-only research context: admission facts, the symbol's regime
     * (snapshot attribution), the 30-day conditional probability with its Wilson
     * interval and n_eff, and the drift-monitor state.
     */
    fun buildResearchContext(
        bundle: ResearchBundle?,
        symbol: String,
        driftAssessments: List<DriftAssessment>,
        bottomScore: Int? = null,
        integrity: com.cryptoradar.app.data.local.ResearchBundleIntegrityReport? = null,
    ): ResearchContextPayload? {
        if (bundle == null) return null
        val entry = bundle.symbols.firstOrNull { it.symbol == symbol }
        val regime = entry?.marketRegimeV2?.takeIf { it.isNotBlank() }
        // Use the same quality-gated fallback chain as the odds card. Thin cells
        // stay visible in the audit ledger but are never promoted to AI evidence.
        val odds = regime?.let { value ->
            HistoricalOddsLookup.lookup(
                bundle = bundle,
                symbol = symbol,
                regime = value,
                bottomScore = bottomScore,
                horizonDays = 30,
            )
        }
        val cell = odds?.cell
        val drift = driftAssessments
            .filter { it.symbol == symbol && it.horizonDays == 30 }
            .maxByOrNull { it.samples }
        return ResearchContextPayload(
            researchStatus = bundle.researchStatus,
            admittedTasks = bundle.tasks.filter { it.decision == "PASS" }.map { it.task },
            bottomAdmittedCount = bundle.tasks.count {
                it.decision == "PASS" && it.task.endsWith("bottom_opportunity")
            },
            symbolRegime = regime,
            regimeAttribution = entry?.date?.let {
                "研究快照日 " + it + " 的 market_regime_v2（快照近似归属，非本机实时计算）"
            } ?: "研究快照未提供该币种的 regime",
            conditionalHorizonDays = 30,
            conditionalRate = cell?.rate,
            conditionalCiLo = cell?.ciLo,
            conditionalCiHi = cell?.ciHi,
            conditionalNEff = cell?.nEff,
            conditionalSampleSize = cell?.n ?: 0,
            conditionalBucket = cell?.bucket,
            conditionalCaliber = odds?.caliberLabel,
            driftStatus = drift?.status?.label ?: "无观测",
            driftSamples = drift?.samples ?: 0,
            driftObservedHitRate = drift?.observedHitRate,
            driftExpectedRate = drift?.expectedRate,
            driftNote = drift?.reason ?: "",
        )
    }
}

private fun Double?.asJsonValue(): Any = this
    ?.takeIf(Double::isFinite)
    ?: JSONObject.NULL
