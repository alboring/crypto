package com.cryptoradar.app.data.local.room

data class SignalHistorySummary(
    val highScoreCount: Int = 0,
    val sevenDay: HorizonSummary = HorizonSummary(),
    val thirtyDay: HorizonSummary = HorizonSummary(),
    /** App 2.2 credibility disclosure (SQL aggregate over alert snapshots). */
    val totalAlertSnapshots: Int = 0,
    val pendingSnapshots: Int = 0,
    val completedSnapshots: Int = 0,
    val abandonedSnapshots: Int = 0,
    val snapshotsWithBackfillFailure: Int = 0,
)

data class HorizonSummary(
    val resolvedCount: Int = 0,
    val winRatePercent: Double? = null,
    val averageWinLossRatio: Double? = null,
    /** App 2.2: Wilson 95% interval for directional hit rate. */
    val winRateCiLow: Double? = null,
    val winRateCiHigh: Double? = null,
    val averageWinReturn: Double? = null,
    val averageLossReturn: Double? = null,
    val pendingCount: Int = 0,
    val abandonedCount: Int = 0,
    val costIncluded: Boolean = false,
    val metricLabel: String = "价格方向命中率（非策略收益率，未扣交易成本）",
)
