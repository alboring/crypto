package com.cryptoradar.app.domain.model

/** Time windows offered by the local account trajectory card. */
enum class AccountHistoryRange(
    val label: String,
    val durationMillis: Long?,
) {
    H24("24小时", 24L * 60L * 60L * 1_000L),
    D7("7天", 7L * 24L * 60L * 60L * 1_000L),
    D30("30天", 30L * 24L * 60L * 60L * 1_000L),
    ALL("全部", null),
}

/** Whether the first/last quoted snapshots are comparable enough to state a change. */
enum class AccountHistoryDeltaStatus {
    KNOWN,
    INCOMPLETE_UNPRICED,
    INSUFFICIENT_SAMPLE,
}

/**
 * One plotted point of the local account trajectory. [pricedEquityUsdt] is the
 * app's "已估值合计" (priced assets only), never a claim of complete net worth.
 */
data class AccountHistoryPoint(
    val snapshotId: String,
    val atMillis: Long,
    val pricedEquityUsdt: Double,
    val unpricedAssetCount: Int?,
    val valuationCoverage: Double?,
    val riskState: String?,
) {
    /** Missing unpriced count is treated as incomplete, not as zero. */
    val hasUnpricedAssets: Boolean
        get() = unpricedAssetCount == null || unpricedAssetCount > 0
}

/**
 * Read-only view model for the local account trajectory card. A null delta means
 * "not stated" (insufficient sample or unpriced endpoint), never zero.
 */
data class AccountHistoryView(
    val range: AccountHistoryRange,
    val rangeStartMillis: Long,
    val rangeEndMillis: Long,
    val points: List<AccountHistoryPoint>,
    val firstUsdt: Double?,
    val lastUsdt: Double?,
    val deltaUsdt: Double?,
    val deltaPercent: Double?,
    val highUsdt: Double?,
    val lowUsdt: Double?,
    val spanMillis: Long,
    val unpricedPointCount: Int,
    val ignoredCount: Int,
    val deltaStatus: AccountHistoryDeltaStatus,
    val note: String,
)
