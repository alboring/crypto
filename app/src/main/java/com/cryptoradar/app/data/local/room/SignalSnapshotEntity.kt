package com.cryptoradar.app.data.local.room

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(
    tableName = "signal_snapshots",
    indices = [
        Index(value = ["symbol", "mode", "createdAt"]),
        Index(value = ["score", "createdAt"]),
        Index(value = ["snapshotType", "score", "createdAt"]),
    ],
)
data class SignalSnapshotEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val symbol: String,
    val mode: String,
    val score: Int,
    val triggerPrice: Double,
    val indicatorsJson: String,
    val createdAt: Long,
    val price7d: Double? = null,
    val price30d: Double? = null,
    val backtestStatus: String = STATUS_PENDING,
    /** Regime (market_regime_v2) the snapshot was attributed to; null when unknown. */
    val marketRegime: String? = null,
    /** alert = alert-qualified snapshot, drift = drift-monitor population (A-06.2). */
    val snapshotType: String = TYPE_ALERT,
    /**
     * How many times the 7d/30d history lookup already failed for this row.
     * Bounded so one permanently unresolvable snapshot (delisted symbol, exchange
     * outage on that date) can never keep the periodic worker in an endless
     * `Result.retry()` backoff spiral and starve the newer rows behind it.
     */
    val backfillAttempts: Int = 0,
) {
    companion object {
        const val MODE_BOTTOM = "BOTTOM"
        const val MODE_TOP = "TOP"
        const val STATUS_PENDING = "pending"
        const val STATUS_SEVEN_DAY_DONE = "seven_day_done"
        const val STATUS_COMPLETE = "complete"
        /** History lookup exhausted its attempt budget; the row is never retried again. */
        const val STATUS_ABANDONED = "abandoned"
        const val TYPE_ALERT = "alert"
        const val TYPE_DRIFT = "drift"
    }
}
