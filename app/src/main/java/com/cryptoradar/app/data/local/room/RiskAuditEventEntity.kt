package com.cryptoradar.app.data.local.room

import androidx.room.Dao
import androidx.room.Entity
import androidx.room.Index
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Transaction
import kotlinx.coroutines.flow.Flow

/** App 2.2 bounded local risk audit event (read-only history, never uploaded). */
@Entity(
    tableName = "risk_audit_events",
    indices = [
        Index(value = ["symbol", "createdAt"]),
        Index(value = ["createdAt"]),
        Index(value = ["eventType", "createdAt"]),
    ],
)
data class RiskAuditEventEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val createdAt: Long,
    /** Empty for portfolio/global events. */
    val symbol: String,
    val eventType: String,
    val engineVersion: String,
    val inputSnapshotJson: String,
    val outputSnapshotJson: String,
    val dataQualityJson: String,
    val reasonCodesJson: String,
    val researchBundleSha256: String?,
    val settingsFingerprint: String,
    val appVersion: String,
) {
    companion object {
        const val EVENT_TREND_SWITCH = "TREND_SWITCH"
        const val EVENT_BIND_REASON_SWITCH = "CAP_BIND_REASON_SWITCH"
        const val EVENT_TAIL_BRAKE_ON = "TAIL_BRAKE_ON"
        const val EVENT_TAIL_BRAKE_OFF = "TAIL_BRAKE_OFF"
        const val EVENT_DATA_QUALITY_CHANGE = "DATA_QUALITY_CHANGE"
        const val EVENT_RESEARCH_INVALID = "RESEARCH_BUNDLE_INVALID"
        const val EVENT_RESEARCH_RECOVERED = "RESEARCH_BUNDLE_VALID"
        const val EVENT_USER_POSITION_EDIT = "USER_POSITION_EDIT"
        const val EVENT_COST_SETTINGS_CHANGE = "COST_SETTINGS_CHANGE"
        const val EVENT_PORTFOLIO_SCALE = "PORTFOLIO_SCALE"
    }
}

@Dao
abstract class RiskAuditEventDao {
    @Insert(onConflict = OnConflictStrategy.IGNORE)
    protected abstract suspend fun insert(event: RiskAuditEventEntity): Long

    @Query("DELETE FROM risk_audit_events WHERE id NOT IN (SELECT id FROM risk_audit_events ORDER BY createdAt DESC, id DESC LIMIT :maxRows)")
    protected abstract suspend fun trimTo(maxRows: Int)

    @Transaction
    open suspend fun insertAndTrim(event: RiskAuditEventEntity, maxRows: Int = MAX_ROWS): Boolean {
        val rowId = insert(event)
        if (rowId != -1L) trimTo(maxRows)
        return rowId != -1L
    }

    @Query("SELECT * FROM risk_audit_events ORDER BY createdAt DESC, id DESC LIMIT :limit")
    abstract fun observeRecent(limit: Int = 50): Flow<List<RiskAuditEventEntity>>

    @Query("SELECT * FROM risk_audit_events ORDER BY createdAt DESC, id DESC LIMIT :limit")
    abstract suspend fun recent(limit: Int = 2000): List<RiskAuditEventEntity>

    @Query("SELECT * FROM risk_audit_events ORDER BY createdAt ASC, id ASC LIMIT :limit")
    abstract suspend fun oldest(limit: Int = 2000): List<RiskAuditEventEntity>

    @Query("SELECT COUNT(*) FROM risk_audit_events")
    abstract fun observeCount(): Flow<Int>

    companion object {
        const val MAX_ROWS = 2000
    }
}
