package com.cryptoradar.app.data.local.room

import com.cryptoradar.app.data.local.AlertHistoryRecord
import com.cryptoradar.app.data.local.SettingsRepository
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

class RoomSignalSnapshotRepository(
    private val database: CryptoRadarDatabase,
    private val settingsRepository: SettingsRepository,
) {
    private val snapshots get() = database.signalSnapshotDao()

    suspend fun recordIfDue(
        symbol: String,
        mode: String,
        score: Int,
        triggerPrice: Double,
        indicatorsJson: String,
        createdAt: Long = System.currentTimeMillis(),
    ): Boolean {
        if (!triggerPrice.isFinite() || triggerPrice <= 0.0) return false
        return snapshots.insertIfOutsideCooldown(
            SignalSnapshotEntity(
                symbol = symbol,
                mode = mode,
                score = score,
                triggerPrice = triggerPrice,
                indicatorsJson = indicatorsJson,
                createdAt = createdAt,
            ),
            cooldownMillis = SNAPSHOT_COOLDOWN_MILLIS,
        )
    }

    suspend fun importLegacyAlertHistory() {
        val legacy = settingsRepository.exportAlertHistoryRecords()
        if (legacy.isEmpty()) return
        database.alertHistoryDao().insertAll(legacy.map { it.toEntity() })
    }

    fun observeSummary(): Flow<SignalHistorySummary> = snapshots.observeHighScoreSignals()
        .map { records ->
            SignalHistorySummary(
                highScoreCount = records.size,
                sevenDay = summarize(records.mapNotNull { row -> row.price7d?.let { row to it } }),
                thirtyDay = summarize(records.mapNotNull { row -> row.price30d?.let { row to it } }),
            )
        }

    suspend fun backfillDuePrices(
        nowMillis: Long = System.currentTimeMillis(),
        fetchCloseAt: suspend (symbol: String, timestampMillis: Long) -> Double,
    ) {
        val sevenCutoff = nowMillis - SEVEN_DAYS_MILLIS
        val thirtyCutoff = nowMillis - THIRTY_DAYS_MILLIS
        snapshots.dueForBacktest(sevenCutoff, thirtyCutoff).forEach { row ->
            var sevenPrice = row.price7d
            var thirtyPrice = row.price30d
            if (sevenPrice == null && row.createdAt <= sevenCutoff) {
                sevenPrice = fetchCloseAt(row.symbol, row.createdAt + SEVEN_DAYS_MILLIS)
            }
            if (thirtyPrice == null && row.createdAt <= thirtyCutoff) {
                thirtyPrice = fetchCloseAt(row.symbol, row.createdAt + THIRTY_DAYS_MILLIS)
            }
            snapshots.updateBacktest(row.id, sevenPrice, thirtyPrice)
        }
    }

    private fun summarize(rows: List<Pair<SignalSnapshotEntity, Double>>): HorizonSummary {
        if (rows.isEmpty()) return HorizonSummary()
        val returns = rows.mapNotNull { (row, futurePrice) ->
            if (row.triggerPrice <= 0.0 || futurePrice <= 0.0) return@mapNotNull null
            val direction = if (row.mode == SignalSnapshotEntity.MODE_TOP) -1.0 else 1.0
            (futurePrice / row.triggerPrice - 1.0) * direction
        }
        if (returns.isEmpty()) return HorizonSummary()
        val wins = returns.filter { it > 0.0 }
        val losses = returns.filter { it < 0.0 }
        val ratio = when {
            wins.isEmpty() -> 0.0
            losses.isEmpty() -> Double.POSITIVE_INFINITY
            else -> wins.average() / losses.map { kotlin.math.abs(it) }.average()
        }
        return HorizonSummary(
            resolvedCount = returns.size,
            winRatePercent = wins.size * 100.0 / returns.size,
            averageWinLossRatio = ratio,
        )
    }

    private fun AlertHistoryRecord.toEntity() = AlertHistoryEntity(
        symbol = symbol,
        type = type.name,
        timestampMillis = timestampMillis,
        score = score,
        detail = detail,
    )

    companion object {
        private const val SNAPSHOT_COOLDOWN_MILLIS = 24L * 60L * 60L * 1_000L
        private const val SEVEN_DAYS_MILLIS = 7L * 24L * 60L * 60L * 1_000L
        private const val THIRTY_DAYS_MILLIS = 30L * 24L * 60L * 60L * 1_000L
    }
}
