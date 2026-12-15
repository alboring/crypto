package com.cryptoradar.app.domain.engine

import com.cryptoradar.app.domain.model.CandlePoint
import com.cryptoradar.app.domain.model.CandleQualityAssessment
import com.cryptoradar.app.domain.model.DataQualityAssessment
import com.cryptoradar.app.domain.model.DataQualityReason
import com.cryptoradar.app.domain.model.DataQualityStatus
import com.cryptoradar.app.domain.model.InstrumentMeta
import com.cryptoradar.app.domain.model.SourceQuality
import kotlin.math.abs

/**
 * App 2.2 unified data quality & freshness engine.
 *
 * Pure, deterministic and read-only. It carries data availability as a first-class
 * signal so a missing value is never silently treated as a real neutral reading:
 *  - price: finite > 0, timestamp freshness 45s, future timestamps rejected;
 *  - daily candles: closed UTC bars only, duplicates/gaps/OHLC/misalignment tracked;
 *  - funding: `fallbackZero` is explicitly degraded, never a real 0;
 *  - Fear & Greed: missing/stale/BTC-only disclosure and source timestamp;
 *  - instrument precision: missing metadata marks cost estimates incomplete.
 */
object MarketDataHealthEngine {

    const val PRICE_STALE_MILLIS = 45_000L
    const val FNG_STALE_MILLIS = 3L * 24L * 60L * 60L * 1_000L
    const val MIN_SIZING_CANDLES = 60
    const val SMA_PERIOD = 200
    private const val FUTURE_TOLERANCE_MILLIS = 60_000L
    private const val DAY_MILLIS = 24L * 60L * 60L * 1_000L

    fun assessPrice(
        price: Double?,
        priceTimestampMillis: Long?,
        nowMillis: Long,
    ): SourceQuality {
        val reasons = linkedSetOf<DataQualityReason>()
        val missing = linkedSetOf<String>()
        val status: DataQualityStatus
        when {
            price == null -> {
                status = DataQualityStatus.UNAVAILABLE
                reasons += DataQualityReason.PRICE_MISSING
                missing += "price"
            }
            !price.isFinite() -> {
                status = DataQualityStatus.INVALID
                reasons += DataQualityReason.PRICE_NON_FINITE
                missing += "price"
            }
            price <= 0.0 -> {
                status = DataQualityStatus.INVALID
                reasons += DataQualityReason.PRICE_NON_POSITIVE
                missing += "price"
            }
            priceTimestampMillis == null -> {
                status = DataQualityStatus.DEGRADED
                reasons += DataQualityReason.PRICE_STALE
                missing += "price_timestamp"
            }
            priceTimestampMillis > nowMillis + FUTURE_TOLERANCE_MILLIS -> {
                status = DataQualityStatus.INVALID
                reasons += DataQualityReason.PRICE_FUTURE
            }
            abs(nowMillis - priceTimestampMillis) > PRICE_STALE_MILLIS -> {
                status = DataQualityStatus.STALE
                reasons += DataQualityReason.PRICE_STALE
            }
            else -> status = DataQualityStatus.HEALTHY
        }
        return SourceQuality(
            source = "price",
            status = status,
            timestampMillis = priceTimestampMillis,
            note = reasons.joinToString("、") { it.label }.ifBlank { "价格正常" },
            missingFields = missing,
            reasons = reasons,
        )
    }

    fun assessDailyCandles(
        candles: List<CandlePoint>,
        nowMillis: Long,
    ): CandleQualityAssessment {
        val reasons = linkedSetOf<DataQualityReason>()
        if (candles.isEmpty()) {
            return CandleQualityAssessment(
                status = DataQualityStatus.UNAVAILABLE,
                rawCount = 0,
                closedCount = 0,
                invalidOhlcCount = 0,
                duplicateCount = 0,
                gapCount = 0,
                utcAligned = true,
                isUsableForScoring = false,
                isUsableForSizing = false,
                reasons = setOf(DataQualityReason.CANDLE_MISSING),
            )
        }
        val closed = PitMarketNormalizer.filterClosedDailyBars(candles, nowMillis)
        if (closed.isEmpty()) {
            return CandleQualityAssessment(
                status = DataQualityStatus.INVALID,
                rawCount = candles.size,
                closedCount = 0,
                invalidOhlcCount = 0,
                duplicateCount = 0,
                gapCount = 0,
                utcAligned = true,
                isUsableForScoring = false,
                isUsableForSizing = false,
                reasons = setOf(DataQualityReason.CANDLE_UNCLOSED_ONLY),
            )
        }
        val duplicates = candles.size - candles.map { it.timestampMillis }.toSet().size
        if (duplicates > 0) reasons += DataQualityReason.CANDLE_DUPLICATE
        val invalidOhlc = closed.count { bar ->
            if (!bar.hasValidOhlc()) return@count true
            val o = bar.open!!
            val h = bar.high!!
            val l = bar.low!!
            val c = bar.close
            !o.isFinite() || !h.isFinite() || !l.isFinite() || !c.isFinite() ||
                o <= 0.0 || h <= 0.0 || l <= 0.0 || c <= 0.0 ||
                h < maxOf(o, c) || l > minOf(o, c)
        }
        if (invalidOhlc > 0) reasons += DataQualityReason.CANDLE_INVALID_OHLC
        val utcAligned = PitMarketNormalizer.areDailyBarsUtcAligned(closed)
        if (!utcAligned) reasons += DataQualityReason.CANDLE_MISALIGNED_UTC
        var gaps = 0
        for (i in 1 until closed.size) {
            val diff = closed[i].timestampMillis - closed[i - 1].timestampMillis
            if (diff != DAY_MILLIS) gaps++
        }
        if (gaps > 0) reasons += DataQualityReason.CANDLE_GAP
        if (closed.size < MIN_SIZING_CANDLES) {
            reasons += DataQualityReason.CANDLE_INSUFFICIENT_FOR_SIZING
        }
        if (closed.size < SMA_PERIOD) {
            reasons += DataQualityReason.CANDLE_PARTIAL_SMA
        }
        val criticalProblem = invalidOhlc > 0 || closed.size < MIN_SIZING_CANDLES
        val degraded = reasons.isNotEmpty()
        val status = when {
            criticalProblem || gaps > 0 && closed.size < MIN_SIZING_CANDLES -> DataQualityStatus.DEGRADED
            invalidOhlc > 0 -> DataQualityStatus.DEGRADED
            degraded -> DataQualityStatus.DEGRADED
            else -> DataQualityStatus.HEALTHY
        }
        return CandleQualityAssessment(
            status = status,
            rawCount = candles.size,
            closedCount = closed.size,
            invalidOhlcCount = invalidOhlc,
            duplicateCount = duplicates,
            gapCount = gaps,
            utcAligned = utcAligned,
            // Scoring has partial-history fallbacks; sizing requires >= 60 valid closed bars.
            isUsableForScoring = closed.isNotEmpty(),
            isUsableForSizing = closed.size >= MIN_SIZING_CANDLES && invalidOhlc < closed.size,
            reasons = reasons,
        )
    }

    fun assessFunding(
        fundingRate: Double?,
        isFallbackZero: Boolean,
        intervalHours: Int,
        annualizedRate: Double?,
    ): SourceQuality {
        val reasons = linkedSetOf<DataQualityReason>()
        val missing = linkedSetOf<String>()
        val status = when {
            fundingRate == null || !fundingRate.isFinite() -> {
                reasons += DataQualityReason.FUNDING_FALLBACK_ZERO
                missing += "funding_rate"
                DataQualityStatus.UNAVAILABLE
            }
            isFallbackZero -> {
                reasons += DataQualityReason.FUNDING_FALLBACK_ZERO
                missing += "funding_rate"
                DataQualityStatus.DEGRADED
            }
            intervalHours !in setOf(1, 2, 4, 6, 8) -> {
                reasons += DataQualityReason.FUNDING_FALLBACK_ZERO
                DataQualityStatus.DEGRADED
            }
            annualizedRate != null && !annualizedRate.isFinite() -> {
                reasons += DataQualityReason.FUNDING_FALLBACK_ZERO
                DataQualityStatus.DEGRADED
            }
            else -> DataQualityStatus.HEALTHY
        }
        val note = if (isFallbackZero) {
            "资金费率缺失/降级（fallbackZero=true，不视为真实 0）"
        } else {
            "资金费率 ${intervalHours}h 结算 · 年化 ${annualizedRate?.let {
                String.format(java.util.Locale.US, "%+.2f%%", it * 100.0)
            } ?: "—"}"
        }
        return SourceQuality(
            source = "funding",
            status = status,
            timestampMillis = null,
            note = note,
            missingFields = missing,
            reasons = reasons,
        )
    }

    fun assessFearGreed(
        value: Int?,
        dataTimestampMillis: Long?,
        nowMillis: Long,
    ): SourceQuality {
        val reasons = linkedSetOf<DataQualityReason>()
        val missing = linkedSetOf<String>()
        if (value != null) reasons += DataQualityReason.FNG_BTC_ONLY
        val status = when {
            value == null || value !in 0..100 -> {
                reasons += DataQualityReason.FNG_MISSING
                missing += "fear_greed"
                DataQualityStatus.UNAVAILABLE
            }
            dataTimestampMillis != null && abs(nowMillis - dataTimestampMillis) > FNG_STALE_MILLIS -> {
                reasons += DataQualityReason.FNG_STALE
                DataQualityStatus.STALE
            }
            dataTimestampMillis != null && dataTimestampMillis > nowMillis + FUTURE_TOLERANCE_MILLIS -> {
                reasons += DataQualityReason.FNG_STALE
                DataQualityStatus.INVALID
            }
            else -> DataQualityStatus.HEALTHY
        }
        return SourceQuality(
            source = "fear_greed",
            status = status,
            timestampMillis = dataTimestampMillis,
            note = when (status) {
                DataQualityStatus.HEALTHY -> "F&G=$value（仅 BTC 情绪口径）"
                DataQualityStatus.STALE -> "F&G=$value 但数据时间陈旧"
                else -> "F&G 缺失或非法"
            },
            missingFields = missing,
            reasons = reasons,
        )
    }

    fun assessInstrument(meta: InstrumentMeta?): SourceQuality {
        val reasons = linkedSetOf<DataQualityReason>()
        val missing = linkedSetOf<String>()
        if (meta == null) {
            reasons += DataQualityReason.META_MISSING
            missing += "instrument_meta"
            return SourceQuality(
                source = "instrument_meta",
                status = DataQualityStatus.DEGRADED,
                timestampMillis = null,
                note = "未取得交易所精度元数据，成本估算仅为理论值",
                missingFields = missing,
                reasons = reasons,
            )
        }
        if (meta.tickSz.isNullOrBlank()) missing += "tickSz"
        if (meta.lotSz.isNullOrBlank()) missing += "lotSz"
        if (meta.minSz.isNullOrBlank()) missing += "minSz"
        if (missing.isNotEmpty()) {
            reasons += DataQualityReason.META_PARTIAL
            return SourceQuality(
                source = "instrument_meta",
                status = DataQualityStatus.DEGRADED,
                timestampMillis = meta.listTimeMillis,
                note = "精度元数据不完整（${missing.joinToString("、")}），成本估算不完整",
                missingFields = missing,
                reasons = reasons,
            )
        }
        return SourceQuality(
            source = "instrument_meta",
            status = DataQualityStatus.HEALTHY,
            timestampMillis = meta.listTimeMillis,
            note = "精度元数据完整",
        )
    }

    /**
     * Composes the overall quality assessment.
     *  - scoring stays usable when daily candles exist and price is valid (degraded factors disclosed);
     *  - sizing requires fresh valid price + >=60 closed valid daily bars; otherwise the caller must
     *    keep the last valid reference cap and NOT emit a new one.
     */
    fun assessSymbol(
        symbol: String,
        latestPrice: Double?,
        priceTimestampMillis: Long?,
        nowMillis: Long,
        dailyCandles: List<CandlePoint>,
        fundingRate: Double?,
        isFundingFallbackZero: Boolean,
        fundingIntervalHours: Int,
        annualizedFundingRate: Double?,
        fearGreedValue: Int?,
        fearGreedTimestampMillis: Long?,
        instrumentMeta: InstrumentMeta?,
    ): DataQualityAssessment {
        val priceQuality = assessPrice(latestPrice, priceTimestampMillis, nowMillis)
        val candleQuality = assessDailyCandles(dailyCandles, nowMillis)
        val fundingQuality = assessFunding(
            fundingRate,
            isFundingFallbackZero,
            fundingIntervalHours,
            annualizedFundingRate,
        )
        val fngQuality = assessFearGreed(fearGreedValue, fearGreedTimestampMillis, nowMillis)
        val metaQuality = assessInstrument(instrumentMeta)
        val sources = listOf(
            priceQuality,
            SourceQuality(
                source = "daily_candles",
                status = candleQuality.status,
                timestampMillis = dailyCandles.maxOfOrNull { it.timestampMillis },
                note = "已闭合 ${candleQuality.closedCount}/${candleQuality.rawCount} 根" +
                    if (candleQuality.reasons.isNotEmpty()) {
                        " · " + candleQuality.reasons.joinToString("、") { it.label }
                    } else "",
                reasons = candleQuality.reasons,
            ),
            fundingQuality,
            fngQuality,
            metaQuality,
        )
        val reasons = linkedSetOf<DataQualityReason>()
        val missingFields = linkedSetOf<String>()
        var worst = DataQualityStatus.HEALTHY
        sources.forEach { source ->
            reasons += source.reasons
            missingFields += source.missingFields
            if (source.status.severity > worst.severity) worst = source.status
        }
        val priceOkForSizing = priceQuality.status == DataQualityStatus.HEALTHY
        val scoringUsable = candleQuality.isUsableForScoring && priceQuality.status != DataQualityStatus.INVALID &&
            priceQuality.status != DataQualityStatus.UNAVAILABLE
        val sizingUsable = priceOkForSizing && candleQuality.isUsableForSizing
        val overallStatus = when {
            worst.severity >= DataQualityStatus.UNAVAILABLE.severity ->
                DataQualityStatus.UNAVAILABLE
            priceQuality.status == DataQualityStatus.INVALID ||
                candleQuality.status == DataQualityStatus.INVALID ||
                fngQuality.status == DataQualityStatus.INVALID ->
                DataQualityStatus.INVALID
            priceQuality.status == DataQualityStatus.STALE || fngQuality.status == DataQualityStatus.STALE ->
                DataQualityStatus.STALE
            worst == DataQualityStatus.DEGRADED -> DataQualityStatus.DEGRADED
            else -> DataQualityStatus.HEALTHY
        }
        return DataQualityAssessment(
            status = overallStatus,
            checkedAtMillis = nowMillis,
            sourceTimestampMillis = priceTimestampMillis,
            missingFields = missingFields,
            reasonCodes = reasons,
            isUsableForScoring = scoringUsable,
            isUsableForSizing = sizingUsable,
            sources = sources,
        )
    }

    /** Marks a failed fetch: keep the last valid state, never synthesize a neutral value. */
    fun markFetchFailed(
        previous: DataQualityAssessment?,
        nowMillis: Long,
    ): DataQualityAssessment {
        val priorReasons = previous?.reasonCodes.orEmpty()
        return DataQualityAssessment(
            status = DataQualityStatus.UNAVAILABLE,
            checkedAtMillis = nowMillis,
            sourceTimestampMillis = previous?.sourceTimestampMillis,
            missingFields = previous?.missingFields.orEmpty() + "fetch",
            reasonCodes = priorReasons + DataQualityReason.FETCH_FAILED,
            isUsableForScoring = false,
            isUsableForSizing = false,
            sources = (previous?.sources.orEmpty()).map { source ->
                if (source.source == "price" || source.source == "daily_candles") {
                    source.copy(
                        status = DataQualityStatus.UNAVAILABLE,
                        reasons = source.reasons + DataQualityReason.FETCH_FAILED,
                    )
                } else {
                    source
                }
            },
        )
    }
}
