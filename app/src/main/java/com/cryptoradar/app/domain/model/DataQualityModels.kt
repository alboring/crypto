package com.cryptoradar.app.domain.model

/** App 2.2 unified data quality status (missing data is never disguised as neutral). */
enum class DataQualityStatus(val label: String, val severity: Int) {
    HEALTHY("正常", 0),
    DEGRADED("降级（部分字段缺失/回退）", 1),
    STALE("陈旧（超过新鲜度阈值）", 2),
    UNAVAILABLE("不可用", 3),
    INVALID("非法（时间戳/价格/K线异常）", 4),
}

/** Fixed Chinese dictionary of quality reason codes; internal enums never reach the screen. */
enum class DataQualityReason(val label: String) {
    PRICE_MISSING("缺少最新价格"),
    PRICE_NON_FINITE("价格为非有限数值"),
    PRICE_NON_POSITIVE("价格必须大于 0"),
    PRICE_STALE("价格超过 45 秒未更新"),
    PRICE_FUTURE("价格时间戳位于未来"),
    CANDLE_MISSING("缺少日线 K 线"),
    CANDLE_UNCLOSED_ONLY("仅有未闭合 K 线"),
    CANDLE_INSUFFICIENT_FOR_SIZING("已闭合日线不足 60 根，无法计算 S1+ 上限"),
    CANDLE_PARTIAL_SMA("日线不足 200 根，SMA200 为部分口径"),
    CANDLE_GAP("日线存在缺口"),
    CANDLE_DUPLICATE("日线存在重复时间戳"),
    CANDLE_MISALIGNED_UTC("日线未对齐 UTC 00:00"),
    CANDLE_INVALID_OHLC("日线 OHLC 非法"),
    FUNDING_FALLBACK_ZERO("资金费率缺失/降级（值 0 非真实中性）"),
    FNG_MISSING("恐慌贪婪指数缺失"),
    FNG_STALE("恐慌贪婪指数数据陈旧"),
    FNG_BTC_ONLY("F&G 仅跟踪 BTC 情绪"),
    META_MISSING("未取得交易所精度元数据（成本估算不完整）"),
    META_PARTIAL("精度元数据不完整（tick/lot/minSz 有缺失）"),
    FETCH_FAILED("行情拉取失败，保留上次有效状态"),
    WS_STALE("WebSocket 超过 45 秒未收到新帧"),
}

data class SourceQuality(
    val source: String,
    val status: DataQualityStatus,
    val timestampMillis: Long?,
    val note: String,
    val missingFields: Set<String> = emptySet(),
    val reasons: Set<DataQualityReason> = emptySet(),
)

data class DataQualityAssessment(
    val status: DataQualityStatus,
    val checkedAtMillis: Long,
    val sourceTimestampMillis: Long?,
    val missingFields: Set<String> = emptySet(),
    val reasonCodes: Set<DataQualityReason> = emptySet(),
    val isUsableForScoring: Boolean = true,
    val isUsableForSizing: Boolean = true,
    val sources: List<SourceQuality> = emptyList(),
) {
    /** Human-readable, dictionary-only summary for UI and AI context. */
    val summaryText: String
        get() = buildString {
            append(status.label)
            if (reasonCodes.isNotEmpty()) {
                append("：")
                append(reasonCodes.joinToString("、") { it.label })
            }
        }
}

data class CandleQualityAssessment(
    val status: DataQualityStatus,
    val rawCount: Int,
    val closedCount: Int,
    val invalidOhlcCount: Int,
    val duplicateCount: Int,
    val gapCount: Int,
    val utcAligned: Boolean,
    val isUsableForScoring: Boolean,
    val isUsableForSizing: Boolean,
    val reasons: Set<DataQualityReason>,
)
