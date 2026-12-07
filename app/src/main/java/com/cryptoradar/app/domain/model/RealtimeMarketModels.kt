package com.cryptoradar.app.domain.model

enum class WebSocketConnectionState {
    CONNECTING,
    CONNECTED,
    RECONNECTING,
    DISCONNECTED,
}

data class MinuteCandle(
    val timestampMillis: Long,
    val open: Double,
    val high: Double,
    val low: Double,
    val close: Double,
    val isConfirmed: Boolean,
)

data class FlashCrashAlert(
    val symbol: String,
    val candleTimestampMillis: Long,
    val openPrice: Double,
    val lowPrice: Double,
    val dropPercent: Double,
)

data class SymbolMarketState(
    val symbol: String,
    val latestPrice: Double? = null,
    val change24hPercent: Double? = null,
    val fundingRate: Double? = null,
    val isFundingFallbackZero: Boolean = true,
    val score: BottomScoreResult? = null,
    val topScore: TopScoreResult? = null,
    val dailyCandles: List<CandlePoint> = emptyList(),
    val flashCrash: FlashCrashAlert? = null,
    /** Exchange-reported timestamp of the latest ticker frame (may drift from the device clock). */
    val lastTickerAtMillis: Long? = null,
    /** Device-clock time the latest frame was received; used for staleness detection. */
    val lastTickReceivedAtMillis: Long? = null,
    val errorMessage: String? = null,
    val isAiAuditing: Boolean = false,
    val aiAuditResult: StructuredRiskAudit? = null,
    val aiAuditUsesReasoner: Boolean = false,
    val aiAuditCalculatorMode: BatchCalculatorMode? = null,
    val aiAuditError: String? = null,
    val appliedAiSuggestedTiers: List<AiSuggestedTier>? = null,
    val appliedAiTierMode: BatchCalculatorMode? = null,
)
