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

    @Query("SELECT createdAt FROM signal_snapshots WHERE symbol = :symbol AND mode = :mode ORDER BY createdAt DESC LIMIT 1")
    protected abstract suspend fun latestCreatedAt(symbol: String, mode: String): Long?

    @Transaction
    open suspend fun insertIfOutsideCooldown(snapshot: SignalSnapshotEntity, cooldownMillis: Long): Boolean {
        val previous = latestCreatedAt(snapshot.symbol, snapshot.mode)
        if (previous != null && snapshot.createdAt - previous < cooldownMillis) return false
        return insert(snapshot) != -1L
    }

    @Query("SELECT * FROM signal_snapshots WHERE score >= 80 ORDER BY createdAt DESC")
    abstract fun observeHighScoreSignals(): Flow<List<SignalSnapshotEntity>>

    @Query("SELECT * FROM signal_snapshots WHERE (price7d IS NULL AND createdAt <= :sevenDayCutoff) OR (price30d IS NULL AND createdAt <= :thirtyDayCutoff) ORDER BY createdAt ASC LIMIT :limit")
    abstract suspend fun dueForBacktest(
        sevenDayCutoff: Long,
        thirtyDayCutoff: Long,
        limit: Int = 50,
    ): List<SignalSnapshotEntity>

    @Query("UPDATE signal_snapshots SET price7d = COALESCE(:price7d, price7d), price30d = COALESCE(:price30d, price30d), backtestStatus = CASE WHEN COALESCE(:price30d, price30d) IS NOT NULL THEN 'complete' WHEN COALESCE(:price7d, price7d) IS NOT NULL THEN 'seven_day_done' ELSE backtestStatus END WHERE id = :id")
    abstract suspend fun updateBacktest(id: Long, price7d: Double?, price30d: Double?)
}
