package com.cryptoradar.app.data.repository

import com.cryptoradar.app.data.local.AlertHistoryRecord
import com.cryptoradar.app.domain.model.AiAuditRequestContext
import com.cryptoradar.app.domain.model.AiScoreMode
import com.cryptoradar.app.domain.model.BottomScoreResult
import com.cryptoradar.app.domain.model.FlashCrashAlert
import com.cryptoradar.app.domain.model.SymbolMarketState
import com.cryptoradar.app.domain.model.TopScoreResult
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

        return JSONObject()
            .put("symbol", "$symbol-USDT")
            .put("mode", mode.wireValue)
            .put("mode_label", mode.label)
            .put("composite_score", compositeScore ?: JSONObject.NULL)
            .put("indicators", indicators)
            .put("current_batch_plan", plan)
            .put("recent_7d_alerts", alerts)
            .toString()
    }
}

/** Collects the live scored state, calculator output, and locally retained alert history. */
object AiContextBuilder {
    fun build(
        market: SymbolMarketState,
        requestContext: AiAuditRequestContext,
        recentAlerts: List<AlertHistoryRecord>,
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
            "已触发，跌幅 ${String.format(Locale.US, "%.2f", it.dropPercent)}%"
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
        )
    }
}

private fun Double?.asJsonValue(): Any = this
    ?.takeIf(Double::isFinite)
    ?: JSONObject.NULL
