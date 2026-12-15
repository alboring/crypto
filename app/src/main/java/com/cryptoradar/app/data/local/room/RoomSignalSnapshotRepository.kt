package com.cryptoradar.app.data.local.room

import com.cryptoradar.app.BuildConfig
import com.cryptoradar.app.data.local.AlertHistoryRecord
import com.cryptoradar.app.data.local.ResearchBundleIntegrityChecker
import com.cryptoradar.app.data.local.SettingsRepository
import com.cryptoradar.app.domain.engine.UnifiedTrendVolEngine
import com.cryptoradar.app.domain.model.DriftObservation
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import org.json.JSONArray
import org.json.JSONObject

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
                snapshotType = SignalSnapshotEntity.TYPE_ALERT,
            ),
            cooldownMillis = SNAPSHOT_COOLDOWN_MILLIS,
        )
    }

    /**
     * Records the drift-monitor population (A-06.2): bottom-mode snapshots with
     * score >= 50, attributed to the research-snapshot regime. Kept separate from
     * the alert snapshots so the sample is not truncated by the alert threshold.
     */
    suspend fun recordDriftSnapshot(
        symbol: String,
        score: Int,
        triggerPrice: Double,
        marketRegime: String?,
        indicatorsJson: String,
        createdAt: Long = System.currentTimeMillis(),
    ): Boolean {
        if (!triggerPrice.isFinite() || triggerPrice <= 0.0) return false
        if (score < DRIFT_MIN_SCORE) return false
        return snapshots.insertIfOutsideCooldown(
            SignalSnapshotEntity(
                symbol = symbol,
                mode = SignalSnapshotEntity.MODE_BOTTOM,
                score = score,
                triggerPrice = triggerPrice,
                indicatorsJson = indicatorsJson,
                createdAt = createdAt,
                marketRegime = marketRegime,
                snapshotType = SignalSnapshotEntity.TYPE_DRIFT,
            ),
            cooldownMillis = SNAPSHOT_COOLDOWN_MILLIS,
        )
    }

    /** The app's own drift observation per symbol / regime / horizon. */
    fun observeDriftObservations(minScore: Int = DRIFT_MIN_SCORE): Flow<List<DriftObservation>> =
        snapshots.observeDriftPopulation(minScore).map { rows -> buildObservations(rows) }

    private fun buildObservations(rows: List<SignalSnapshotEntity>): List<DriftObservation> {
        val groups = rows.groupBy { it.symbol to (it.marketRegime ?: "") }
        val out = mutableListOf<DriftObservation>()
        groups.forEach { (key, list) ->
            val (symbol, regime) = key
            listOf(7, 30).forEach { horizon ->
                val resolved = list.mapNotNull { row ->
                    val price = if (horizon == 7) row.price7d else row.price30d
                    if (price == null || price <= 0.0 || row.triggerPrice <= 0.0) null
                    else price / row.triggerPrice - 1.0
                }
                val samples = resolved.size
                out.add(
                    DriftObservation(
                        symbol = symbol,
                        regime = regime,
                        horizonDays = horizon,
                        samples = samples,
                        hitRate = if (samples == 0) null else resolved.count { it > 0.0 } * 1.0 / samples,
                        averageReturn = if (samples == 0) null else resolved.average(),
                    ),
                )
            }
        }
        return out
    }

    /** Recent drift snapshots whose 7d/30d results are already settled. */
    suspend fun recentResolvedDriftSnapshots(limit: Int = 20): List<SignalSnapshotEntity> =
        snapshots.recentResolvedDriftSnapshots(limit)

    /** CSV export of the whole snapshot table (offline drift comparison). */
    suspend fun exportSnapshotsCsv(): String {
        val rows = snapshots.allSnapshots()
        val builder = StringBuilder()
        builder.append(
            "id,symbol,mode,snapshotType,score,triggerPrice,marketRegime,createdAt," +
                "price7d,price30d,backtestStatus,backfillAttempts,indicatorsJson",
        )
        builder.append("\n")
        rows.forEach { row ->
            builder.append(
                listOf(
                    row.id.toString(),
                    row.symbol,
                    row.mode,
                    row.snapshotType,
                    row.score.toString(),
                    row.triggerPrice.toString(),
                    row.marketRegime ?: "",
                    row.createdAt.toString(),
                    row.price7d?.toString() ?: "",
                    row.price30d?.toString() ?: "",
                    row.backtestStatus,
                    row.backfillAttempts.toString(),
                    row.indicatorsJson,
                ).joinToString(",") { it.toCsvField() },
            )
            builder.append("\n")
        }
        return builder.toString()
    }

    /** JSON export of the whole snapshot table (offline drift comparison). */
    suspend fun exportSnapshotsJson(): String {
        val rows = snapshots.allSnapshots()
        val result = JSONArray()
        rows.forEach { row ->
            result.put(
                JSONObject()
                    .put("id", row.id)
                    .put("symbol", row.symbol)
                    .put("mode", row.mode)
                    .put("snapshotType", row.snapshotType)
                    .put("score", row.score)
                    .put("triggerPrice", row.triggerPrice.asJsonNumber())
                    .put("marketRegime", row.marketRegime ?: "")
                    .put("createdAt", row.createdAt)
                    .put("price7d", row.price7d.asJsonNumber())
                    .put("price30d", row.price30d.asJsonNumber())
                    .put("backtestStatus", row.backtestStatus)
                    .put("backfillAttempts", row.backfillAttempts)
                    .put("indicatorsJson", row.indicatorsJson),
            )
        }
        return result.toString(2) + "\n"
    }

    suspend fun importLegacyAlertHistory() {
        val legacy = settingsRepository.exportAlertHistoryRecords()
        if (legacy.isEmpty()) return
        database.alertHistoryDao().insertAll(legacy.map { it.toEntity() })
    }

    fun observeSummary(): Flow<SignalHistorySummary> = combine(
        snapshots.observeHighScoreSignals(),
        snapshots.observeHighScoreCount(),
        snapshots.observeAlertCounts(),
    ) { records, highScoreCount, counts ->
        SignalHistorySummary(
            // The exact total comes from COUNT(*); the row list itself is bounded so the
            // aggregation stays O(1) however long the table lives.
            highScoreCount = highScoreCount,
            sevenDay = summarize(
                records.mapNotNull { row -> row.price7d?.let { row to it } },
                allRows = records,
                pickPrice = { it.price7d },
            ),
            thirtyDay = summarize(
                records.mapNotNull { row -> row.price30d?.let { row to it } },
                allRows = records,
                pickPrice = { it.price30d },
            ),
            totalAlertSnapshots = counts.total,
            pendingSnapshots = counts.pending,
            completedSnapshots = counts.completed,
            abandonedSnapshots = counts.abandoned,
            snapshotsWithBackfillFailure = counts.attemptedFailures,
        )
    }

    // ------------------------------------------------------------ App 2.2 risk audit
    suspend fun recordRiskAuditEvent(
        eventType: String,
        symbol: String = "",
        inputSnapshotJson: String = "{}",
        outputSnapshotJson: String = "{}",
        dataQualityJson: String = "{}",
        reasonCodesJson: String = "[]",
        researchBundleSha256: String? = null,
        settingsFingerprint: String = "",
        engineVersion: String = UnifiedTrendVolEngine.ENGINE_VERSION,
        createdAt: Long = System.currentTimeMillis(),
    ): Boolean {
        val safeSymbol = symbol.trim().uppercase().take(20)
        val safeType = eventType.trim().take(48).ifBlank { "UNKNOWN" }
        return try {
            database.riskAuditEventDao().insertAndTrim(
                RiskAuditEventEntity(
                    createdAt = createdAt.coerceIn(0L, System.currentTimeMillis()),
                    symbol = safeSymbol,
                    eventType = safeType,
                    engineVersion = engineVersion.take(32),
                    inputSnapshotJson = inputSnapshotJson.take(4_000),
                    outputSnapshotJson = outputSnapshotJson.take(4_000),
                    dataQualityJson = dataQualityJson.take(4_000),
                    reasonCodesJson = reasonCodesJson.take(1_000),
                    researchBundleSha256 = researchBundleSha256?.takeIf { it.isNotBlank() }?.take(64),
                    settingsFingerprint = settingsFingerprint.take(64),
                    appVersion = BuildConfig.VERSION_NAME,
                ),
            )
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            false
        }
    }

    fun observeRecentRiskAudit(limit: Int = 30): Flow<List<RiskAuditEventEntity>> =
        database.riskAuditEventDao().observeRecent(limit.coerceIn(1, RiskAuditEventDao.MAX_ROWS))

    fun observeRiskAuditCount(): Flow<Int> = database.riskAuditEventDao().observeCount()

    suspend fun riskAuditEventsForExport(): List<RiskAuditEventEntity> =
        database.riskAuditEventDao().recent(RiskAuditEventDao.MAX_ROWS)

    fun settingsFingerprint(parts: List<String>): String =
        ResearchBundleIntegrityChecker.sha256Hex(parts.joinToString("|").toByteArray(Charsets.UTF_8)).take(16)

    suspend fun exportRiskAuditJson(): String {
        val rows = riskAuditEventsForExport()
        val array = JSONArray()
        rows.forEach { row ->
            array.put(
                JSONObject()
                    .put("id", row.id)
                    .put("createdAt", row.createdAt)
                    .put("symbol", row.symbol)
                    .put("eventType", row.eventType)
                    .put("engineVersion", row.engineVersion)
                    .put("inputSnapshotJson", parseJsonOrRaw(row.inputSnapshotJson))
                    .put("outputSnapshotJson", parseJsonOrRaw(row.outputSnapshotJson))
                    .put("dataQualityJson", parseJsonOrRaw(row.dataQualityJson))
                    .put("reasonCodesJson", parseJsonOrRaw(row.reasonCodesJson))
                    .put("researchBundleSha256", row.researchBundleSha256 ?: JSONObject.NULL)
                    .put("settingsFingerprint", row.settingsFingerprint)
                    .put("appVersion", row.appVersion),
            )
        }
        return JSONObject()
            .put("format_version", 1)
            .put("kind", "cryptoradar_risk_audit_export")
            .put("app_version", BuildConfig.VERSION_NAME)
            .put("exported_at_ms", System.currentTimeMillis())
            .put("row_count", rows.size)
            .put("privacy_note", "仅本地导出：不含 DeepSeek API Key、交易纪律原文或账户信息")
            .put("field_dictionary", "见 docs/SPEC.md §6.8 风险审计字段表")
            .put("events", array)
            .toString(2) + "\n"
    }

    suspend fun exportRiskAuditCsv(): String {
        val rows = riskAuditEventsForExport()
        val builder = StringBuilder()
        builder.append(
            "id,createdAt,symbol,eventType,engineVersion,inputSnapshotJson,outputSnapshotJson," +
                "dataQualityJson,reasonCodesJson,researchBundleSha256,settingsFingerprint,appVersion\n",
        )
        rows.forEach { row ->
            builder.append(
                listOf(
                    row.id.toString(),
                    row.createdAt.toString(),
                    row.symbol,
                    row.eventType,
                    row.engineVersion,
                    row.inputSnapshotJson,
                    row.outputSnapshotJson,
                    row.dataQualityJson,
                    row.reasonCodesJson,
                    row.researchBundleSha256 ?: "",
                    row.settingsFingerprint,
                    row.appVersion,
                ).joinToString(",") { it.toCsvField() },
            )
            builder.append("\n")
        }
        return builder.toString()
    }

    private fun parseJsonOrRaw(raw: String): Any =
        runCatching { JSONObject(raw) }.getOrNull()
            ?: runCatching { JSONArray(raw) }.getOrNull()
            ?: raw

    suspend fun backfillDuePrices(
        nowMillis: Long = System.currentTimeMillis(),
        fetchCloseAt: suspend (symbol: String, timestampMillis: Long) -> Double,
    ) {
        val sevenCutoff = nowMillis - SEVEN_DAYS_MILLIS
        val thirtyCutoff = nowMillis - THIRTY_DAYS_MILLIS
        // One unresolvable row (delisted symbol, exchange outage at the target date)
        // must not starve every other due snapshot: keep going, persist whatever
        // resolved, and report the failure afterwards so the worker still retries.
        // The per-row attempt budget guarantees that a permanently broken row stops
        // being selected, so the worker's retry can never become an endless spiral.
        var failure: Throwable? = null
        snapshots.dueForBacktest(sevenCutoff, thirtyCutoff, MAX_BACKFILL_ATTEMPTS).forEach { row ->
            var sevenPrice = row.price7d
            var thirtyPrice = row.price30d
            var failed = false
            if (sevenPrice == null && row.createdAt <= sevenCutoff) {
                try {
                    sevenPrice = fetchCloseAt(row.symbol, row.createdAt + SEVEN_DAYS_MILLIS)
                } catch (e: CancellationException) {
                    throw e
                } catch (t: Throwable) {
                    if (failure == null) failure = t
                    failed = true
                }
            }
            if (thirtyPrice == null && row.createdAt <= thirtyCutoff) {
                try {
                    thirtyPrice = fetchCloseAt(row.symbol, row.createdAt + THIRTY_DAYS_MILLIS)
                } catch (e: CancellationException) {
                    throw e
                } catch (t: Throwable) {
                    if (failure == null) failure = t
                    failed = true
                }
            }
            val attempts = row.backfillAttempts + if (failed) 1 else 0
            if (sevenPrice != row.price7d || thirtyPrice != row.price30d || failed) {
                try {
                    snapshots.updateBacktest(
                        id = row.id,
                        price7d = sevenPrice,
                        price30d = thirtyPrice,
                        attempts = attempts,
                        maxAttempts = MAX_BACKFILL_ATTEMPTS,
                    )
                } catch (e: CancellationException) {
                    throw e
                } catch (t: Throwable) {
                    if (failure == null) failure = t
                }
            }
        }
        failure?.let { throw it }
    }

    private fun summarize(
        rows: List<Pair<SignalSnapshotEntity, Double>>,
        allRows: List<SignalSnapshotEntity> = emptyList(),
        pickPrice: (SignalSnapshotEntity) -> Double? = { null },
    ): HorizonSummary {
        if (rows.isEmpty()) {
            return HorizonSummary(
                pendingCount = allRows.count { pickPrice(it) == null && it.backtestStatus != SignalSnapshotEntity.STATUS_ABANDONED },
                abandonedCount = allRows.count { pickPrice(it) == null && it.backtestStatus == SignalSnapshotEntity.STATUS_ABANDONED },
            )
        }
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
        val (ciLow, ciHigh) = HistoryStatistics.wilsonInterval95(wins.size, returns.size)
        return HorizonSummary(
            resolvedCount = returns.size,
            winRatePercent = wins.size * 100.0 / returns.size,
            averageWinLossRatio = ratio,
            winRateCiLow = ciLow * 100.0,
            winRateCiHigh = ciHigh * 100.0,
            averageWinReturn = wins.takeIf { it.isNotEmpty() }?.average(),
            averageLossReturn = losses.takeIf { it.isNotEmpty() }?.average(),
            pendingCount = allRows.count { pickPrice(it) == null && it.backtestStatus != SignalSnapshotEntity.STATUS_ABANDONED },
            abandonedCount = allRows.count { pickPrice(it) == null && it.backtestStatus == SignalSnapshotEntity.STATUS_ABANDONED },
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
        /** The drift expectation is conditioned on the score>=50 bucket (A-06.2). */
        const val DRIFT_MIN_SCORE = 50
        /**
         * Attempt budget for one snapshot's 7d/30d history lookup. A row that keeps
         * failing is marked `abandoned` and never selected again, so a permanently
         * unresolvable symbol cannot pin the periodic worker in a retry spiral.
         */
        const val MAX_BACKFILL_ATTEMPTS = 6
        private const val SNAPSHOT_COOLDOWN_MILLIS = 24L * 60L * 60L * 1_000L
        private const val SEVEN_DAYS_MILLIS = 7L * 24L * 60L * 60L * 1_000L
        private const val THIRTY_DAYS_MILLIS = 30L * 24L * 60L * 60L * 1_000L
    }
}

private fun String.toCsvField(): String = "\"${replace("\"", "\"\"")}\""

private fun Double?.asJsonNumber(): Any =
    this?.takeIf { it.isFinite() } ?: JSONObject.NULL
