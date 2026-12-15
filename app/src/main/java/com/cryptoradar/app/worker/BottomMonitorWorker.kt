package com.cryptoradar.app.worker

import android.annotation.SuppressLint
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.media.AudioAttributes
import android.media.RingtoneManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.ForegroundInfo
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.OutOfQuotaPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import com.cryptoradar.app.CryptoRadarApplication
import com.cryptoradar.app.MainActivity
import com.cryptoradar.app.R
import com.cryptoradar.app.data.local.AlertHistoryRecord
import com.cryptoradar.app.data.local.AlertHistoryType
import com.cryptoradar.app.data.local.CryptoRadarSettings
import com.cryptoradar.app.data.local.SettingsSanitizer
import com.cryptoradar.app.data.repository.SymbolScanOutcome
import com.cryptoradar.app.data.repository.AiContextBuilder
import com.cryptoradar.app.data.repository.DeepSeekCallResult
import com.cryptoradar.app.domain.model.AiScoreMode
import com.cryptoradar.app.domain.engine.BottomAlertPolicy
import com.cryptoradar.app.domain.engine.TopAlertPolicy
import com.cryptoradar.app.domain.engine.AiTextSanitizer
import java.util.UUID
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CancellationException
import org.json.JSONObject
import com.cryptoradar.app.data.local.ResearchBundleLoader
import com.cryptoradar.app.data.local.room.RoomSignalSnapshotRepository
import com.cryptoradar.app.data.local.room.SignalSnapshotEntity

class BottomMonitorWorker(
    appContext: Context,
    workerParams: WorkerParameters,
) : CoroutineWorker(appContext, workerParams) {

    private data class PostedAlert(
        val symbol: String,
        val mode: AiScoreMode,
        val score: Int,
        val threshold: Int,
        val outcome: SymbolScanOutcome.Success,
    )

    override suspend fun getForegroundInfo(): ForegroundInfo {
        createNotificationChannel()
        val notification = NotificationCompat.Builder(applicationContext, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_radar_notification)
            .setColor(ACCENT_COLOR)
            .setContentTitle(applicationContext.getString(R.string.notification_foreground_title))
            .setContentText(applicationContext.getString(R.string.notification_foreground_text))
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setOngoing(true)
            .build()
        // API 34+ requires an explicit foreground service type; expedited jobs fall back to an FGS
        // on API <= 30 and whenever the system decides to promote the worker.
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ForegroundInfo(
                FOREGROUND_NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC,
            )
        } else {
            ForegroundInfo(FOREGROUND_NOTIFICATION_ID, notification)
        }
    }

    override suspend fun doWork(): Result {
        val app = applicationContext as? CryptoRadarApplication ?: return Result.failure()
        val settingsRepository = app.container.settingsRepository
        val forceTest = inputData.getBoolean(KEY_FORCE_TEST, false)

        return try {
            val batch = app.container.repository.scanAllMonitored()
            // Reuse the snapshot the repository actually scored against, so threshold and scores
            // can never come from two different DataStore reads.
            val threshold = batch.settings.alertScoreThreshold
            val topThreshold = batch.settings.topAlertThreshold
            val successes = batch.outcomes.filterIsInstance<SymbolScanOutcome.Success>()
            val qualifiedBottom = successes
                .filter { it.result.totalScore >= threshold }
                .associate { it.symbol to it.result.totalScore }
            val qualifiedTop = successes
                .filter { it.topScoreResult.totalScore >= topThreshold }
                .associate { it.symbol to it.topScoreResult.totalScore }
            val nowMillis = System.currentTimeMillis()

            try {
                recordQualifiedSnapshots(app, successes, threshold, topThreshold, nowMillis)
                recordDriftSnapshots(app, successes, nowMillis)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                // Local notifications remain available even if optional Room snapshots fail.
            }

            if (forceTest) {
                if (!canNotify()) {
                    return Result.failure(workDataOf(KEY_ERROR to applicationContext.getString(R.string.msg_test_blocked)))
                }
                qualifiedBottom.forEach { (symbol, score) ->
                    postScoreNotification(symbol, score, threshold, isTest = true)
                }
                qualifiedTop.forEach { (symbol, score) ->
                    postTopScoreNotification(symbol, score, topThreshold, isTest = true)
                }
                if (qualifiedBottom.isEmpty() && qualifiedTop.isEmpty()) {
                    val message = when {
                        batch.outcomes.isEmpty() ->
                            applicationContext.getString(R.string.notification_test_no_symbols)
                        successes.isEmpty() ->
                            applicationContext.getString(R.string.notification_test_scan_failed)
                        else -> applicationContext.getString(
                            R.string.notification_test_below_thresholds,
                            successes.maxOf { it.result.totalScore },
                            threshold,
                            successes.maxOf { it.topScoreResult.totalScore },
                            topThreshold,
                        )
                    }
                    postTestSummary(message)
                }
                return Result.success()
            }

            val scanFailed = batch.outcomes.isNotEmpty() && successes.isEmpty()

            val lastAlertTimestamps = buildMap {
                qualifiedBottom.keys.forEach { symbol ->
                    settingsRepository.lastBottomAlertTimestamp(symbol)?.let { put(symbol, it) }
                }
            }
            val dueBottomSymbols = BottomAlertPolicy.dueSymbols(
                scores = qualifiedBottom,
                threshold = threshold,
                lastAlertTimestamps = lastAlertTimestamps,
                nowMillis = nowMillis,
            )
            val lastTopAlertTimestamps = buildMap {
                qualifiedTop.keys.forEach { symbol ->
                    settingsRepository.lastTopAlertTimestamp(symbol)?.let { put(symbol, it) }
                }
            }
            val dueTopSymbols = TopAlertPolicy.dueSymbols(
                scores = qualifiedTop,
                threshold = topThreshold,
                lastAlertTimestamps = lastTopAlertTimestamps,
                nowMillis = nowMillis,
            )

            val postedAlerts = mutableListOf<PostedAlert>()
            var alertHistoryWriteFailed = false
            dueBottomSymbols.forEach { symbol ->
                val score = qualifiedBottom.getValue(symbol)
                if (postScoreNotification(
                        symbol,
                        score,
                        threshold,
                        isTest = false,
                    )
                ) {
                    if (!recordAlertSafely(
                        settingsRepository,
                        AlertHistoryRecord(
                            symbol = symbol,
                            type = AlertHistoryType.BOTTOM_SCORE,
                            timestampMillis = nowMillis,
                            score = score,
                            detail = "达到阈值 $threshold 分",
                        ),
                        nowMillis,
                    )) alertHistoryWriteFailed = true
                    successes.firstOrNull { it.symbol == symbol }?.let {
                        postedAlerts += PostedAlert(symbol, AiScoreMode.BOTTOM, score, threshold, it)
                    }
                }
            }

            dueTopSymbols.forEach { symbol ->
                val score = qualifiedTop.getValue(symbol)
                if (postTopScoreNotification(
                        symbol,
                        score,
                        topThreshold,
                        isTest = false,
                    )
                ) {
                    if (!recordAlertSafely(
                        settingsRepository,
                        AlertHistoryRecord(
                            symbol = symbol,
                            type = AlertHistoryType.TOP_SCORE,
                            timestampMillis = nowMillis,
                            score = score,
                            detail = "达到阈值 $topThreshold 分",
                        ),
                        nowMillis,
                    )) alertHistoryWriteFailed = true
                    successes.firstOrNull { it.symbol == symbol }?.let {
                        postedAlerts += PostedAlert(symbol, AiScoreMode.TOP, score, topThreshold, it)
                    }
                }
            }

            // Base score notifications are already visible before any optional provider call.
            // Each audit uses the mode and score of the notification that actually fired.
            if (batch.settings.deepseekApiKey.isNotBlank()) {
                postedAlerts.forEach { alert ->
                    try {
                        val alerts = settingsRepository.recentAlertHistory(
                            symbol = alert.symbol,
                            sinceTimestampMillis = nowMillis - ALERT_HISTORY_WINDOW_MILLIS,
                        )
                        val recentFlashCrash = alerts.any {
                            it.type == AlertHistoryType.FLASH_CRASH &&
                                nowMillis - it.timestampMillis in 0..FLASH_CRASH_REASONER_WINDOW_MILLIS
                        }
                        val useReasoner = alert.score >= REASONER_SCORE_THRESHOLD || recentFlashCrash
                        val outcome = alert.outcome
                        val snapshot = AiContextBuilder.fromScores(
                            symbol = alert.symbol,
                            mode = alert.mode,
                            bottom = outcome.result,
                            top = outcome.topScoreResult,
                            latestPrice = outcome.result.mayerDimension.latestPrice,
                            fundingRate = outcome.result.fundingDimension.fundingRate,
                            fundingFallbackZero = outcome.result.fundingDimension.isFallbackZero,
                            flashCrashStatusOverride = if (recentFlashCrash) {
                                "近 1 小时有本地记录的 1m 急跌插针预警"
                            } else {
                                "后台 REST 巡检未获取 1m 实时插针流；当前状态不可用"
                            },
                            recentAlerts = alerts,
                        )
                        when (
                            val audit = app.container.deepSeekRepository.audit(
                                baseUrl = batch.settings.deepseekBaseUrl,
                                apiKey = batch.settings.deepseekApiKey,
                                model = if (useReasoner) REASONER_MODEL else CryptoRadarSettings.DEFAULT_DEEPSEEK_MODEL,
                                discipline = batch.settings.tradingDiscipline,
                                snapshot = snapshot,
                            )
                        ) {
                            is DeepSeekCallResult.Success -> {
                                val hint = AiTextSanitizer
                                    .sanitize(audit.audit?.disciplineCheck ?: audit.text)
                                    .firstSentence()
                                // Re-posting an unchanged notification would only re-trigger the
                                // shade update; skip it when the model gave nothing usable.
                                if (hint.isNotBlank()) {
                                    if (alert.mode == AiScoreMode.BOTTOM) {
                                        postScoreNotification(
                                            alert.symbol, alert.score, alert.threshold,
                                            isTest = false, riskHint = hint, onlyAlertOnce = true,
                                        )
                                    } else {
                                        postTopScoreNotification(
                                            alert.symbol, alert.score, alert.threshold,
                                            isTest = false, riskHint = hint, onlyAlertOnce = true,
                                        )
                                    }
                                }
                            }
                            is DeepSeekCallResult.Failure -> Unit
                        }
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Exception) {
                        // Optional AI failures must not change local alert delivery or scoring.
                    }
                }
            }

            var backfillFailed = false
            try {
                app.container.signalSnapshotRepository.backfillDuePrices(nowMillis) { symbol, target ->
                    app.container.repository.fetchHistoricalCloseAt(symbol, target)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                // Return retry after posting alerts so public-history failures cannot block them.
                backfillFailed = true
            }
            if (scanFailed || backfillFailed || alertHistoryWriteFailed) Result.retry() else Result.success()
        } catch (e: CancellationException) {
            throw e
        } catch (_: Throwable) {
            if (forceTest) {
                postTestSummary(applicationContext.getString(R.string.notification_test_scan_failed))
                Result.success()
            } else {
                Result.retry()
            }
        }
    }

    /**
     * Records the drift-monitor population (A-06.2): bottom-mode snapshots with
     * score >= 50, attributed to the regime of the research snapshot. The
     * population is separate from the alert snapshots so the sample is not
     * truncated by the user's alert threshold.
     */
    private suspend fun recordDriftSnapshots(
        app: CryptoRadarApplication,
        successes: List<SymbolScanOutcome.Success>,
        timestamp: Long,
    ) {
        val regimes = ResearchBundleLoader.loadBundle(app.applicationContext)
            ?.symbols
            ?.associate { entry -> entry.symbol to entry.marketRegimeV2 }
            ?: emptyMap()
        successes.forEach { outcome ->
            val bottom = outcome.result
            if (bottom.totalScore < RoomSignalSnapshotRepository.DRIFT_MIN_SCORE) return@forEach
            app.container.signalSnapshotRepository.recordDriftSnapshot(
                symbol = outcome.symbol,
                score = bottom.totalScore,
                triggerPrice = bottom.mayerDimension.latestPrice,
                marketRegime = regimes[outcome.symbol],
                indicatorsJson = JSONObject()
                    .put("mayer_multiple", bottom.mayerDimension.mayerMultiple)
                    .put("daily_rsi14", bottom.rsiDimension.dailyRsi14)
                    .put("weekly_rsi14", bottom.rsiDimension.weeklyRsi14)
                    .put("funding_rate", bottom.fundingDimension.fundingRate)
                    .put("fear_greed", bottom.fearGreedDimension.indexValue ?: JSONObject.NULL)
                    .toString(),
                createdAt = timestamp,
            )
        }
    }

    private suspend fun recordQualifiedSnapshots(
        app: CryptoRadarApplication,
        successes: List<SymbolScanOutcome.Success>,
        bottomThreshold: Int,
        topThreshold: Int,
        timestamp: Long,
    ) {
        successes.forEach { outcome ->
            val bottom = outcome.result
            if (bottom.totalScore >= bottomThreshold) {
                app.container.signalSnapshotRepository.recordIfDue(
                    symbol = outcome.symbol,
                    mode = SignalSnapshotEntity.MODE_BOTTOM,
                    score = bottom.totalScore,
                    triggerPrice = bottom.mayerDimension.latestPrice,
                    indicatorsJson = JSONObject()
                        .put("mayer_multiple", bottom.mayerDimension.mayerMultiple)
                        .put("daily_rsi14", bottom.rsiDimension.dailyRsi14)
                        .put("weekly_rsi14", bottom.rsiDimension.weeklyRsi14)
                        .put("funding_rate", bottom.fundingDimension.fundingRate)
                        .put("fear_greed", bottom.fearGreedDimension.indexValue ?: JSONObject.NULL)
                        .toString(),
                    createdAt = timestamp,
                )
            }
            val top = outcome.topScoreResult
            if (top.totalScore >= topThreshold) {
                app.container.signalSnapshotRepository.recordIfDue(
                    symbol = outcome.symbol,
                    mode = SignalSnapshotEntity.MODE_TOP,
                    score = top.totalScore,
                    triggerPrice = top.mayerDimension.latestPrice,
                    indicatorsJson = JSONObject()
                        .put("mayer_multiple", top.mayerDimension.mayerMultiple)
                        .put("daily_rsi14", top.rsiDimension.dailyRsi14)
                        .put("weekly_rsi14", top.rsiDimension.weeklyRsi14)
                        .put("funding_rate", top.fundingDimension.fundingRate)
                        .put("fear_greed", top.fearGreedDimension.indexValue ?: JSONObject.NULL)
                        .toString(),
                    createdAt = timestamp,
                )
            }
        }
    }

    private fun canNotify(): Boolean {
        val permissionGranted = Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
            ContextCompat.checkSelfPermission(
                applicationContext,
                android.Manifest.permission.POST_NOTIFICATIONS,
            ) == android.content.pm.PackageManager.PERMISSION_GRANTED
        return permissionGranted && NotificationManagerCompat.from(applicationContext).areNotificationsEnabled()
    }

    @SuppressLint("MissingPermission")
    private fun postScoreNotification(
        symbol: String,
        score: Int,
        threshold: Int,
        isTest: Boolean,
        riskHint: String? = null,
        onlyAlertOnce: Boolean = false,
    ): Boolean {
        if (!canNotify()) return false
        val suffix = if (isTest) applicationContext.getString(R.string.notification_test_suffix) else ""
        val title = applicationContext.getString(R.string.notification_alert_title, symbol, score, suffix)
        val text = applicationContext.getString(R.string.notification_alert_text, threshold)
        return postNotification(
            notificationId = notificationIdFor(symbol),
            title = title,
            text = text,
            expandedText = text.withRiskHint(riskHint),
            symbol = symbol,
            onlyAlertOnce = onlyAlertOnce,
        )
    }

    private fun postTopScoreNotification(
        symbol: String,
        score: Int,
        threshold: Int,
        isTest: Boolean,
        riskHint: String? = null,
        onlyAlertOnce: Boolean = false,
    ): Boolean {
        if (!canNotify()) return false
        val suffix = if (isTest) applicationContext.getString(R.string.notification_test_suffix) else ""
        val title = applicationContext.getString(R.string.notification_top_alert_title, symbol, score, suffix)
        val text = applicationContext.getString(R.string.notification_top_alert_text, threshold)
        return postNotification(
            notificationId = topNotificationIdFor(symbol),
            title = title,
            text = text,
            expandedText = text.withRiskHint(riskHint),
            symbol = symbol,
            isTopAlert = true,
            onlyAlertOnce = onlyAlertOnce,
        )
    }

    private fun postTestSummary(text: String) {
        postNotification(
            notificationId = TEST_NOTIFICATION_ID,
            title = applicationContext.getString(R.string.notification_test_title),
            text = text,
            symbol = null,
        )
    }

    @SuppressLint("MissingPermission")
    private fun postNotification(
        notificationId: Int,
        title: String,
        text: String,
        expandedText: String = text,
        symbol: String?,
        isTopAlert: Boolean = false,
        onlyAlertOnce: Boolean = false,
    ): Boolean {
        if (!canNotify()) return false
        createNotificationChannel()
        val notification = NotificationCompat.Builder(applicationContext, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_radar_notification)
            .setColor(if (isTopAlert) TOP_ALERT_COLOR else ACCENT_COLOR)
            .setContentTitle(title)
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(expandedText))
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setCategory(NotificationCompat.CATEGORY_ALARM)
            .setDefaults(NotificationCompat.DEFAULT_SOUND or NotificationCompat.DEFAULT_VIBRATE)
            .setVibrate(NOTIFICATION_VIBRATION_PATTERN)
            .setAutoCancel(true)
            .setOnlyAlertOnce(onlyAlertOnce)
            .setContentIntent(createContentIntent(symbol))
            .build()
        return try {
            NotificationManagerCompat.from(applicationContext).notify(notificationId, notification)
            true
        } catch (_: SecurityException) {
            false
        }
    }

    private fun createContentIntent(symbol: String?): PendingIntent {
        val intent = Intent(applicationContext, MainActivity::class.java).apply {
            action = symbol?.let { "$ACTION_OPEN_SYMBOL.$it" } ?: ACTION_OPEN_RADAR
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            if (symbol != null) putExtra(MainActivity.EXTRA_SYMBOL, symbol)
        }
        return PendingIntent.getActivity(
            applicationContext,
            symbol?.hashCode() ?: 0,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
    }

    private fun String.withRiskHint(riskHint: String?): String = riskHint
        ?.takeIf { it.isNotBlank() }
        ?.let { "$this\n\nAI 风险提示：$it" }
        ?: this

    private suspend fun recordAlertSafely(
        settingsRepository: com.cryptoradar.app.data.local.SettingsRepository,
        record: AlertHistoryRecord,
        timestampMillis: Long,
    ): Boolean = try {
        when (record.type) {
            AlertHistoryType.BOTTOM_SCORE -> settingsRepository.recordBottomAlertTimestamp(record.symbol, timestampMillis)
            AlertHistoryType.TOP_SCORE -> settingsRepository.recordTopAlertTimestamp(record.symbol, timestampMillis)
            else -> Unit
        }
        settingsRepository.recordAlertHistory(record)
        true
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        false
    }

    private fun String.firstSentence(): String {
        val trimmed = trim()
        val end = trimmed.indexOfFirst { it == '。' || it == '！' || it == '？' || it == '!' || it == '?' }
        return (if (end >= 0) trimmed.substring(0, end + 1) else trimmed.lineSequence().firstOrNull().orEmpty())
            .take(180)
    }

    private fun createNotificationChannel() {
        val sound = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION)
        val channel = NotificationChannel(
            CHANNEL_ID,
            applicationContext.getString(R.string.notification_channel_name),
            NotificationManager.IMPORTANCE_HIGH,
        ).apply {
            description = applicationContext.getString(R.string.notification_channel_description)
            enableVibration(true)
            vibrationPattern = NOTIFICATION_VIBRATION_PATTERN
            enableLights(true)
            setSound(
                sound,
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_NOTIFICATION)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                    .build(),
            )
        }
        applicationContext.getSystemService(NotificationManager::class.java)
            .createNotificationChannel(channel)
    }

    companion object {
        const val KEY_FORCE_TEST: String = "force_test_notification"
        const val KEY_ERROR: String = "error_message"
        private const val CHANNEL_ID = "bottom_resonance_alerts"
        private const val ACTION_OPEN_SYMBOL = "com.cryptoradar.app.action.OPEN_SYMBOL"
        private const val ACTION_OPEN_RADAR = "com.cryptoradar.app.action.OPEN_RADAR"
        // The positive per-symbol namespace is capped at 0x3FFFFFFF so the two
        // bookkeeping notifications can live in the next two slots without ever
        // colliding with a real alert (a symbol hash can be any positive Int).
        internal const val TEST_NOTIFICATION_ID = 0x40000000
        internal const val FOREGROUND_NOTIFICATION_ID = 0x40000001
        private const val SYMBOL_NOTIFICATION_MASK = 0x3FFFFFFF
        private const val ALERT_HISTORY_WINDOW_MILLIS = 7L * 24L * 60L * 60L * 1_000L
        private const val FLASH_CRASH_REASONER_WINDOW_MILLIS = 60L * 60L * 1_000L
        private const val REASONER_SCORE_THRESHOLD = 80
        private const val REASONER_MODEL = "deepseek-reasoner"
        private const val ACCENT_COLOR = 0xFF34D399.toInt()
        private const val TOP_ALERT_COLOR = 0xFFFF647C.toInt()
        private val NOTIFICATION_VIBRATION_PATTERN = longArrayOf(0L, 220L, 120L, 280L)

        /** Stable non-negative per-symbol ID; top alerts use the negative ID namespace. */
        fun notificationIdFor(symbol: String): Int =
            symbol.hashCode() and SYMBOL_NOTIFICATION_MASK

        /** Uses a separate id namespace so a top alert cannot replace the same symbol's bottom alert. */
        fun topNotificationIdFor(symbol: String): Int =
            notificationIdFor(symbol) or Int.MIN_VALUE
    }
}

object BottomMonitorScheduler {
    private const val PERIODIC_WORK_NAME = "bottom_monitor_periodic"
    private const val TEST_WORK_NAME = "bottom_monitor_force_test"

    fun schedule(
        context: Context,
        intervalMinutes: Int = CryptoRadarSettings.DEFAULT_BACKGROUND_SCAN_INTERVAL_MINUTES,
    ) {
        val safeInterval = SettingsSanitizer.clampBackgroundScanIntervalMinutes(intervalMinutes)
        val constraints = Constraints.Builder()
            .setRequiredNetworkType(NetworkType.CONNECTED)
            .build()
        val request = PeriodicWorkRequestBuilder<BottomMonitorWorker>(safeInterval.toLong(), TimeUnit.MINUTES)
            .setConstraints(constraints)
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 1, TimeUnit.MINUTES)
            .build()
        WorkManager.getInstance(context.applicationContext).enqueueUniquePeriodicWork(
            PERIODIC_WORK_NAME,
            ExistingPeriodicWorkPolicy.UPDATE,
            request,
        )
    }

    /** Returns the work request id so callers can observe the outcome. */
    fun runTestNow(context: Context): UUID {
        val request = OneTimeWorkRequestBuilder<BottomMonitorWorker>()
            .setInputData(workDataOf(BottomMonitorWorker.KEY_FORCE_TEST to true))
            .setConstraints(
                Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build(),
            )
            .setExpedited(OutOfQuotaPolicy.RUN_AS_NON_EXPEDITED_WORK_REQUEST)
            .build()
        WorkManager.getInstance(context.applicationContext).enqueueUniqueWork(
            TEST_WORK_NAME,
            ExistingWorkPolicy.REPLACE,
            request,
        )
        return request.id
    }
}
