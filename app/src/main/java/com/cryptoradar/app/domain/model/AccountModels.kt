package com.cryptoradar.app.domain.model

/** App 2.3 account connection lifecycle (read-only OKX spot account). */
enum class AccountConnectionState(val label: String) {
    CONNECTED_LIVE("实时同步"),
    CONNECTED_REST("定时同步"),
    STALE("数据陈旧"),
    AUTH_ERROR("认证或权限错误"),
    RATE_LIMITED("请求过于频繁"),
    DISCONNECTED("已断开"),
    NOT_CONFIGURED("未连接"),
}

/** Time-based freshness derived from the last successful account snapshot. */
enum class AccountFreshness(val label: String) {
    LIVE("实时"),
    DELAYED("数据延迟"),
    STALE("数据陈旧"),
    OFFLINE("未连接"),
}

enum class AccountSection(val label: String) {
    TRADING("交易账户"),
    FUNDING("资金账户"),
}

enum class ValuationStatus(val label: String) {
    PRICED("已估值"),
    UNPRICED("未估值"),
}

enum class ValuationCompleteness(val label: String) {
    COMPLETE("完整估值"),
    PARTIAL_UNPRICED("部分估值（含未估值资产）"),
    EMPTY("无资产"),
}

enum class AccountDataSource(val label: String) {
    OKX_ACCOUNT("OKX 账户"),
    LOCAL_INPUT("本地输入"),
    NONE("未连接"),
}

enum class AccountRiskState(val label: String) {
    NORMAL("正常"),
    ATTENTION("注意"),
    REDUCE_ONLY("仅减仓参考"),
    DATA_HOLD("数据暂停"),
}

/** In-memory exchange credentials. Never persisted in plaintext, logged or exported. */
data class ExchangeCredentials(
    val apiKey: String,
    val secretKey: String,
    val passphrase: String,
    val alias: String = "",
) {
    override fun toString(): String = "ExchangeCredentials(alias=$alias, redacted=true)"
}

/** One balance line returned by the exchange, before pricing. */
data class BalanceEntry(
    val asset: String,
    val section: AccountSection,
    val quantity: Double,
    val available: Double = quantity,
    val frozen: Double = 0.0,
    val liability: Double = 0.0,
    val updatedAtMillis: Long = 0L,
)

/** Normalized exchange balance snapshot before USDT valuation. */
data class RawAccountSnapshot(
    val exchange: String = "OKX",
    val alias: String = "",
    val accountType: String = "",
    val entries: List<BalanceEntry> = emptyList(),
    val sourceTimeMillis: Long = 0L,
    val receivedAtMillis: Long = 0L,
    /** True when derivatives / borrowing / excluded account parts were detected. */
    val hasExcludedParts: Boolean = false,
    val excludedNote: String? = null,
    /** True only when both trading and funding balance endpoints returned successfully. */
    val balancesComplete: Boolean = true,
)

/** One valued (or explicitly unpriced) spot asset. Quantity is never discarded. */
data class AccountAsset(
    val symbol: String,
    val sections: Set<AccountSection>,
    val quantity: Double,
    val available: Double,
    val frozen: Double,
    val liability: Double,
    val priceUsdt: Double? = null,
    val valueUsdt: Double? = null,
    val priceAtMillis: Long? = null,
    val priceSource: String? = null,
    val valuationStatus: ValuationStatus = ValuationStatus.UNPRICED,
    val balanceAtMillis: Long = 0L,
    val note: String? = null,
) {
    val isCashLike: Boolean get() = symbol in STABLE_SYMBOLS

    companion object {
        /**
         * Stablecoins are NOT assumed to equal 1 USDT. They are only grouped as
         * cash reserve after a real public market price was found.
         */
        val STABLE_SYMBOLS: Set<String> = setOf("USDT", "USDC", "DAI", "FDUSD", "TUSD", "USDE")
    }
}

/** Valued account snapshot produced from RAW balances + public market prices. */
data class AccountSnapshot(
    val exchange: String,
    val alias: String,
    val accountType: String,
    val assets: List<AccountAsset>,
    val pricedEquityUsdt: Double,
    val unpricedAssetCount: Int,
    val completeness: ValuationCompleteness,
    val sourceTimeMillis: Long,
    val receivedAtMillis: Long,
    val hasExcludedParts: Boolean = false,
    val excludedNote: String? = null,
    val balancesComplete: Boolean = true,
) {
    val totalEquityUsdt: Double get() = pricedEquityUsdt
    val isFullyPriced: Boolean get() = unpricedAssetCount == 0
    val cashReserveUsdt: Double
        get() = assets.filter { it.valuationStatus == ValuationStatus.PRICED && it.isCashLike }
            .sumOf { it.valueUsdt ?: 0.0 }
    val cashReserveWeight: Double
        get() = if (pricedEquityUsdt > 0.0) (cashReserveUsdt / pricedEquityUsdt).coerceIn(0.0, 1.0) else 0.0
    val notice: String?
        get() = buildString {
            if (hasExcludedParts) {
                append(excludedNote?.takeIf { it.isNotBlank() } ?: "账户含衍生品/借贷等未纳入本版组合模型的部分")
            }
            if (unpricedAssetCount > 0) {
                if (isNotEmpty()) append(" · ")
                append("$unpricedAssetCount 项资产未估值")
            }
        }.ifBlank { null }
}

/** Per-asset account risk line (read-only, never an order). */
data class AccountAssetRisk(
    val symbol: String,
    val valueUsdt: Double?,
    val actualWeight: Double?,
    val targetWeight: Double?,
    val deltaWeight: Double?,
    val deltaValueUsdt: Double?,
    val valuationStatus: ValuationStatus,
    val action: RiskAction,
    val reasonCodes: Set<RiskReason>,
    val isCashReserve: Boolean = false,
)

/**
 * Portfolio risk report bound to one input snapshot. In account mode this is
 * produced from real balances; in local mode from user-entered local positions.
 */
data class AccountRiskReport(
    val dataSource: AccountDataSource,
    val snapshotAtMillis: Long,
    val riskState: AccountRiskState,
    val primaryReason: String,
    val actualInvestedWeight: Double?,
    val targetInvestedWeight: Double,
    val cashReserveWeight: Double?,
    val currentGrossExposure: Double?,
    val targetGrossExposure: Double,
    val portfolioDelta: Double?,
    val assets: List<AccountAssetRisk>,
    val deadbandWeight: Double,
    val unpricedAssetCount: Int = 0,
    val stale: Boolean = false,
    val hasExcludedParts: Boolean = false,
)

/** One asset row in the AI portfolio context; explicitly excludes credentials/UID/order ids. */
data class PortfolioAiAsset(
    val symbol: String,
    val quantity: Double,
    val valueUsdt: Double?,
    val weight: Double?,
    val targetWeight: Double?,
    val deltaWeight: Double?,
    val actionLabel: String,
    val valuationStatus: String,
    val dataTimestampMillis: Long?,
)

data class PortfolioAiContext(
    val dataSource: String,
    val snapshotAtMillis: Long,
    val totalPricedEquityUsdt: Double,
    val unpricedAssetCount: Int,
    val cashReserveWeight: Double?,
    val actualInvestedWeight: Double?,
    val targetInvestedWeight: Double,
    val riskState: String,
    val primaryReason: String,
    val assets: List<PortfolioAiAsset>,
    val dataLimitations: List<String>,
    val payloadJson: String,
    val previewLines: List<String>,
)

data class PortfolioAiRiskObservation(
    val claim: String,
    val evidenceFields: List<String>,
    val severity: String,
    val reasoning: String,
    val whatWouldChangeThisView: String,
)

data class PortfolioAiOpinion(
    val overallAssessment: String,
    val topRisks: List<PortfolioAiRiskObservation>,
    val allocationObservations: List<String>,
    val systemConstraints: List<String>,
    val counterEvidence: List<String>,
    val dataLimitations: List<String>,
    val confidence: String,
    val asOf: String,
)

/** UI state for the user-triggered AI portfolio opinion. */
data class PortfolioOpinionState(
    val isAnalyzing: Boolean = false,
    val opinion: PortfolioAiOpinion? = null,
    val error: String? = null,
    val model: String = "",
    val generatedAtMillis: Long = 0L,
    val inputSnapshotAtMillis: Long = 0L,
    val inputDataSource: String = "",
)

/** Public market price quote used only to value account balances (never from exchange account API). */
data class SpotPriceQuote(
    val symbol: String,
    val priceUsdt: Double,
    val timestampMillis: Long,
    val source: String,
)
