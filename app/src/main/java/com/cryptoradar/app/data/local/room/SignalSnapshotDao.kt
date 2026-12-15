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
        // A previous timestamp in the future can only come from a clock rollback and
        // must not block new snapshots until the wall clock catches up. Only a
        // previous timestamp in the past can still be inside the cooldown window.
        if (previous != null && previous <= snapshot.createdAt &&
            snapshot.createdAt - previous < cooldownMillis
        ) {
            return false
        }
        return insert(snapshot) != -1L
    }

    /**
     * Score-80+ alert snapshots used for the strategy history card.
     *
     * Bounded on purpose: the table grows forever, and an unbounded `Flow` would
     * re-emit and re-aggregate the whole history on every single insert. The exact
     * total is served by [observeHighScoreCount] instead of the row count here.
     */
    @Query("SELECT * FROM signal_snapshots WHERE snapshotType = 'alert' AND score >= 80 ORDER BY createdAt DESC LIMIT :limit")
    abstract fun observeHighScoreSignals(limit: Int = MAX_OBSERVED_ROWS): Flow<List<SignalSnapshotEntity>>

    @Query("SELECT COUNT(*) FROM signal_snapshots WHERE snapshotType = 'alert' AND score >= 80")
    abstract fun observeHighScoreCount(): Flow<Int>

    /**
     * Drift-monitor population (A-06.2): bottom-mode snapshots with score >= 50,
     * i.e. the same bucket the research expectation is conditioned on. Bounded for
     * the same reason as [observeHighScoreSignals].
     */
    @Query("SELECT * FROM signal_snapshots WHERE snapshotType = 'drift' AND mode = 'BOTTOM' AND score >= :minScore ORDER BY createdAt DESC LIMIT :limit")
    abstract fun observeDriftPopulation(
        minScore: Int,
        limit: Int = MAX_OBSERVED_ROWS,
    ): Flow<List<SignalSnapshotEntity>>

    /** Resolved drift snapshots for the read-only AI drift review. */
    @Query("SELECT * FROM signal_snapshots WHERE snapshotType = 'drift' AND (price7d IS NOT NULL OR price30d IS NOT NULL) ORDER BY createdAt DESC LIMIT :limit")
    abstract suspend fun recentResolvedDriftSnapshots(limit: Int): List<SignalSnapshotEntity>

    /** Full snapshot history for the offline export (read-only maintenance). */
    @Query("SELECT * FROM signal_snapshots ORDER BY createdAt DESC")
    abstract suspend fun allSnapshots(): List<SignalSnapshotEntity>

    /**
     * Rows whose 7d/30d horizon is due and still unresolved.
     *
     * Rows that already exhausted their attempt budget are skipped, so a single
     * permanently unresolvable snapshot can never occupy the window forever and
     * starve every newer row behind it.
     */
    @Query("SELECT * FROM signal_snapshots WHERE backfillAttempts < :maxAttempts AND ((price7d IS NULL AND createdAt <= :sevenDayCutoff) OR (price30d IS NULL AND createdAt <= :thirtyDayCutoff)) ORDER BY createdAt ASC LIMIT :limit")
    abstract suspend fun dueForBacktest(
        sevenDayCutoff: Long,
        thirtyDayCutoff: Long,
        maxAttempts: Int,
        limit: Int = 50,
    ): List<SignalSnapshotEntity>

    /**
     * Writes whatever resolved, bumps the attempt counter and derives the status.
     * A row that keeps failing is marked `abandoned` once the budget is spent.
     */
    @Query("UPDATE signal_snapshots SET price7d = COALESCE(:price7d, price7d), price30d = COALESCE(:price30d, price30d), backfillAttempts = :attempts, backtestStatus = CASE WHEN COALESCE(:price7d, price7d) IS NOT NULL AND COALESCE(:price30d, price30d) IS NOT NULL THEN 'complete' WHEN COALESCE(:price7d, price7d) IS NOT NULL THEN 'seven_day_done' WHEN :attempts >= :maxAttempts THEN 'abandoned' ELSE backtestStatus END WHERE id = :id")
    abstract suspend fun updateBacktest(
        id: Long,
        price7d: Double?,
        price30d: Double?,
        attempts: Int,
        maxAttempts: Int,
    )

    @Query("SELECT COUNT(*) AS total, " +
        "COALESCE(SUM(CASE WHEN backtestStatus = 'pending' THEN 1 ELSE 0 END), 0) AS pending, " +
        "COALESCE(SUM(CASE WHEN backtestStatus = 'complete' THEN 1 ELSE 0 END), 0) AS completed, " +
        "COALESCE(SUM(CASE WHEN backtestStatus = 'abandoned' THEN 1 ELSE 0 END), 0) AS abandoned, " +
        "COALESCE(SUM(CASE WHEN backfillAttempts > 0 THEN 1 ELSE 0 END), 0) AS attemptedFailures " +
        "FROM signal_snapshots WHERE snapshotType = 'alert'")
    abstract fun observeAlertCounts(): Flow<SnapshotCounts>

    companion object {
        /** Upper bound for the two hot observation queries; keeps the UI aggregation O(1). */
        const val MAX_OBSERVED_ROWS = 2_000
    }
}

/** App 2.2 bounded SQL aggregate for history credibility disclosure. */
data class SnapshotCounts(
    val total: Int = 0,
    val pending: Int = 0,
    val completed: Int = 0,
    val abandoned: Int = 0,
    val attemptedFailures: Int = 0,
)
