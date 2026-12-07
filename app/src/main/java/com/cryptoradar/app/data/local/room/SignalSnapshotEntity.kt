package com.cryptoradar.app.data.local.room

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(
    tableName = "signal_snapshots",
    indices = [
        Index(value = ["symbol", "mode", "createdAt"]),
        Index(value = ["score", "createdAt"]),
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
) {
    companion object {
        const val MODE_BOTTOM = "BOTTOM"
        const val MODE_TOP = "TOP"
        const val STATUS_PENDING = "pending"
        const val STATUS_SEVEN_DAY_DONE = "seven_day_done"
        const val STATUS_COMPLETE = "complete"
        const val TYPE_ALERT = "alert"
        const val TYPE_DRIFT = "drift"
    }
}
