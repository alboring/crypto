package com.cryptoradar.app.data.local.room

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import kotlinx.coroutines.flow.Flow

@Dao
abstract class SignalSnapshotDao {
    @Insert(onConflict = OnConflictStrategy.IGNORE)
    protected abstract suspend fun insert(snapshot: SignalSnapshotEntity): Long

    @Query("SELECT createdAt FROM signal_snapshots WHERE symbol = :symbol AND mode = :mode AND snapshotType = :type ORDER BY createdAt DESC LIMIT 1")
    protected abstract suspend fun latestCreatedAt(symbol: String, mode: String, type: String): Long?

    @Transaction
    open suspend fun insertIfOutsideCooldown(snapshot: SignalSnapshotEntity, cooldownMillis: Long): Boolean {
        val previous = latestCreatedAt(snapshot.symbol, snapshot.mode, snapshot.snapshotType)
        if (previous != null && snapshot.createdAt - previous < cooldownMillis) return false
        return insert(snapshot) != -1L
    }

    @Query("SELECT * FROM signal_snapshots WHERE snapshotType = 'alert' AND score >= 80 ORDER BY createdAt DESC")
    abstract fun observeHighScoreSignals(): Flow<List<SignalSnapshotEntity>>

    /**
     * Drift-monitor population (A-06.2): bottom-mode snapshots with score >= 50,
     * i.e. the same bucket the research expectation is conditioned on.
     */
    @Query("SELECT * FROM signal_snapshots WHERE snapshotType = 'drift' AND mode = 'BOTTOM' AND score >= :minScore ORDER BY createdAt DESC")
    abstract fun observeDriftPopulation(minScore: Int): Flow<List<SignalSnapshotEntity>>

    /** Resolved drift snapshots for the read-only AI drift review. */
    @Query("SELECT * FROM signal_snapshots WHERE snapshotType = 'drift' AND (price7d IS NOT NULL OR price30d IS NOT NULL) ORDER BY createdAt DESC LIMIT :limit")
    abstract suspend fun recentResolvedDriftSnapshots(limit: Int): List<SignalSnapshotEntity>

    /** Full snapshot history for the offline export (read-only maintenance). */
    @Query("SELECT * FROM signal_snapshots ORDER BY createdAt DESC")
    abstract suspend fun allSnapshots(): List<SignalSnapshotEntity>

    @Query("SELECT * FROM signal_snapshots WHERE (price7d IS NULL AND createdAt <= :sevenDayCutoff) OR (price30d IS NULL AND createdAt <= :thirtyDayCutoff) ORDER BY createdAt ASC LIMIT :limit")
    abstract suspend fun dueForBacktest(
        sevenDayCutoff: Long,
        thirtyDayCutoff: Long,
        limit: Int = 50,
    ): List<SignalSnapshotEntity>

    @Query("UPDATE signal_snapshots SET price7d = COALESCE(:price7d, price7d), price30d = COALESCE(:price30d, price30d), backtestStatus = CASE WHEN COALESCE(:price30d, price30d) IS NOT NULL THEN 'complete' WHEN COALESCE(:price7d, price7d) IS NOT NULL THEN 'seven_day_done' ELSE backtestStatus END WHERE id = :id")
    abstract suspend fun updateBacktest(id: Long, price7d: Double?, price30d: Double?)
}
