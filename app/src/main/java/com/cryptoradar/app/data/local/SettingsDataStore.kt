package com.cryptoradar.app.data.local

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.doublePreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.cryptoradar.app.domain.model.ExecutionFillMode
import com.cryptoradar.app.domain.model.OkxAccountRegion
import com.cryptoradar.app.domain.model.S1PlusPersistedState
import java.io.IOException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.json.JSONArray
import org.json.JSONObject

private const val ALERT_HISTORY_RETENTION_MILLIS = 7L * 24L * 60L * 60L * 1_000L
private const val MAX_ALERT_HISTORY_RECORDS = 500

private const val SETTINGS_DATASTORE_NAME = "cryptoradar_settings"

val Context.cryptoRadarSettingsDataStore: DataStore<Preferences> by preferencesDataStore(
    name = SETTINGS_DATASTORE_NAME,
)

/**
 * Abstraction over persisted CryptoRadar settings so callers and tests stay decoupled from Android Context.
 */
interface SettingsRepository {
    val settingsFlow: Flow<CryptoRadarSettings>

    suspend fun currentSettings(): CryptoRadarSettings

    suspend fun updateMonitoredSymbols(symbols: List<String>)

    suspend fun addMonitoredSymbol(symbol: String)

    suspend fun removeMonitoredSymbol(symbol: String)

    suspend fun updateAlertScoreThreshold(threshold: Int)

    suspend fun updateTopAlertThreshold(threshold: Int)

    suspend fun updateFlashCrashThresholdPercent(thresholdPercent: Double)

    suspend fun updateRestBaseUrl(url: String)

    suspend fun updateWssBaseUrl(url: String)

    suspend fun updateDeepSeekSettings(baseUrl: String, apiKey: String, model: String)

    suspend fun updateBackgroundScanIntervalMinutes(minutes: Int)

    suspend fun updateTradingDiscipline(text: String)

    /** Optional local hold-risk input; null clears it. */
    suspend fun updateHoldRisk(positionPercent: Double?, averageCostUsdt: Double?)

    /** Local budget + position amount for the cockpit strip; null clears them. */
    suspend fun updatePositionBudget(totalBudgetUsdt: Double?, positionUsdt: Double?)

    suspend fun updateBatchStrategy(firstDiscountPercent: Int, stepDeclinePercent: Int, tierCount: Int)

    /** S1+ volatility ceiling (0.10 / 0.30 / 0.40 / 0.60). */
    suspend fun updateS1TargetVolCeiling(ceiling: Double)

    /** Read-only cost-estimate settings; never places orders. */
    suspend fun updateExecutionCostSettings(region: OkxAccountRegion, fillMode: ExecutionFillMode)

    /** Merges per-symbol S1+ hysteresis / tail-brake memory into local preferences. */
    suspend fun updateS1States(states: Map<String, S1PlusPersistedState>)

    /** App 2.3: independent user consent for sending an account summary to the AI provider. */
    suspend fun updateAccountAiConsent(consent: Boolean)

    /** App 2.2: optional local per-symbol position amounts (USDT), never fetched from an exchange. */
    suspend fun updateAssetPositions(positions: Map<String, Double>)

    /** Explicit local opt-in allowing a position above the entered total budget. */
    suspend fun updateAllowOverBudgetPosition(allow: Boolean)

    suspend fun lastBottomAlertTimestamp(symbol: String): Long?

    suspend fun recordBottomAlertTimestamp(symbol: String, timestampMillis: Long)

    suspend fun lastTopAlertTimestamp(symbol: String): Long?

    suspend fun recordTopAlertTimestamp(symbol: String, timestampMillis: Long)

    suspend fun recentAlertHistory(symbol: String, sinceTimestampMillis: Long): List<AlertHistoryRecord>

    suspend fun exportAlertHistoryRecords(): List<AlertHistoryRecord> = emptyList()

    suspend fun recordAlertHistory(record: AlertHistoryRecord)

    suspend fun resetToDefaults()
}

/**
 * Jetpack DataStore Preferences implementation of [SettingsRepository].
 */
class DataStoreSettingsRepository(
    private val dataStore: DataStore<Preferences>,
    private val json: Json = Json { ignoreUnknownKeys = true },
) : SettingsRepository {

    override val settingsFlow: Flow<CryptoRadarSettings> = dataStore.data
        .catch { exception ->
            if (exception is IOException) {
                emit(emptyPreferences())
            } else {
                throw exception
            }
        }
        .map { preferences ->
            val rawSymbols = preferences[Keys.MONITORED_SYMBOLS]
            val symbols = decodeSymbols(rawSymbols)
            val threshold = preferences[Keys.ALERT_SCORE_THRESHOLD]
                ?.let(SettingsSanitizer::clampThreshold)
                ?: CryptoRadarSettings.DEFAULT_ALERT_SCORE_THRESHOLD
            val topThreshold = preferences[Keys.TOP_ALERT_THRESHOLD]
                ?.let(SettingsSanitizer::clampTopThreshold)
                ?: CryptoRadarSettings.DEFAULT_TOP_ALERT_THRESHOLD
            val restBaseUrl = SettingsSanitizer.normalizeRestBaseUrl(preferences[Keys.REST_BASE_URL])
            val wssBaseUrl = SettingsSanitizer.normalizeWssBaseUrl(preferences[Keys.WSS_BASE_URL])
            val flashCrashThreshold = SettingsSanitizer.normalizeFlashCrashThresholdPercent(
                preferences[Keys.FLASH_CRASH_THRESHOLD_PERCENT],
            )
            val deepseekBaseUrl = SettingsSanitizer.normalizeDeepSeekBaseUrl(
                preferences[Keys.DEEPSEEK_BASE_URL],
            )
            val deepseekApiKey = SettingsSanitizer.normalizeDeepSeekApiKey(
                preferences[Keys.DEEPSEEK_API_KEY],
            )
            val deepseekModel = SettingsSanitizer.normalizeDeepSeekModel(
                preferences[Keys.DEEPSEEK_MODEL],
            )
            val scanInterval = preferences[Keys.BACKGROUND_SCAN_INTERVAL_MINUTES]
                ?.let(SettingsSanitizer::clampBackgroundScanIntervalMinutes)
                ?: CryptoRadarSettings.DEFAULT_BACKGROUND_SCAN_INTERVAL_MINUTES
            val tradingDiscipline = SettingsSanitizer.normalizeTradingDiscipline(
                preferences[Keys.TRADING_DISCIPLINE],
            )
            val positionPercent = SettingsSanitizer.normalizePositionPercent(
                preferences[Keys.POSITION_PERCENT],
            )
            val averageCostUsdt = SettingsSanitizer.normalizeAverageCostUsdt(
                preferences[Keys.AVERAGE_COST_USDT],
            )
            val totalBudgetUsdt = SettingsSanitizer.normalizeBudgetUsdt(
                preferences[Keys.TOTAL_BUDGET_USDT],
            )
            val positionUsdt = SettingsSanitizer.normalizePositionUsdt(
                preferences[Keys.POSITION_USDT],
            )
            val firstDiscount = preferences[Keys.BATCH_FIRST_ORDER_DISCOUNT]
                ?.let(SettingsSanitizer::clampBatchFirstOrderDiscountPercent)
                ?: CryptoRadarSettings.DEFAULT_BATCH_FIRST_ORDER_DISCOUNT_PERCENT
            val stepDecline = preferences[Keys.BATCH_STEP_DECLINE]
                ?.let(SettingsSanitizer::clampBatchStepDeclinePercent)
                ?: CryptoRadarSettings.DEFAULT_BATCH_STEP_DECLINE_PERCENT
            val tierCount = preferences[Keys.BATCH_TIER_COUNT]
                ?.let(SettingsSanitizer::clampBatchTierCount)
                ?: CryptoRadarSettings.DEFAULT_BATCH_TIER_COUNT
            val s1TargetVol = SettingsSanitizer.normalizeS1TargetVolCeiling(
                preferences[Keys.S1_TARGET_VOL_CEILING],
            )
            val accountRegion = OkxAccountRegion.fromWire(preferences[Keys.OKX_ACCOUNT_REGION])
            val fillMode = ExecutionFillMode.fromWire(preferences[Keys.EXECUTION_FILL_MODE])
            val s1States = decodeS1States(preferences[Keys.S1_STATES])
            val assetPositions = SettingsSanitizer.normalizeAssetPositions(
                decodeAssetPositions(preferences[Keys.ASSET_POSITIONS_JSON]),
            )
            val allowOverBudget = preferences[Keys.ALLOW_OVER_BUDGET_POSITION] ?: false
            val positionUpdatedAt = preferences[Keys.LOCAL_POSITION_UPDATED_AT]?.takeIf { it > 0L }
            val accountAiConsent = preferences[Keys.ACCOUNT_AI_CONSENT] ?: false

            CryptoRadarSettings(
                monitoredSymbols = symbols,
                alertScoreThreshold = threshold,
                topAlertThreshold = topThreshold,
                flashCrashThresholdPercent = flashCrashThreshold,
                restBaseUrl = restBaseUrl,
                wssBaseUrl = wssBaseUrl,
                deepseekBaseUrl = deepseekBaseUrl,
                deepseekApiKey = deepseekApiKey,
                deepseekModel = deepseekModel,
                backgroundScanIntervalMinutes = scanInterval,
                tradingDiscipline = tradingDiscipline,
                positionPercent = positionPercent,
                averageCostUsdt = averageCostUsdt,
                totalBudgetUsdt = totalBudgetUsdt,
                positionUsdt = positionUsdt,
                batchFirstOrderDiscountPercent = firstDiscount,
                batchStepDeclinePercent = stepDecline,
                batchTierCount = tierCount,
                s1TargetVolCeiling = s1TargetVol,
                okxAccountRegion = accountRegion,
                executionFillMode = fillMode,
                s1States = s1States,
                assetPositionUsdt = assetPositions,
                allowOverBudgetPosition = allowOverBudget,
                localPositionUpdatedAtMillis = positionUpdatedAt,
                accountAiConsent = accountAiConsent,
            )
        }

    override suspend fun currentSettings(): CryptoRadarSettings = settingsFlow.first()

    override suspend fun updateMonitoredSymbols(symbols: List<String>) {
        val normalized = SettingsSanitizer.normalizeSymbols(symbols)
        dataStore.edit { preferences ->
            preferences[Keys.MONITORED_SYMBOLS] = json.encodeToString(normalized)
        }
    }

    override suspend fun addMonitoredSymbol(symbol: String) {
        val normalized = SettingsSanitizer.normalizeUserSymbolInput(symbol)
        if (normalized.isEmpty()) return

        dataStore.edit { preferences ->
            val current = decodeSymbols(preferences[Keys.MONITORED_SYMBOLS])
            if (normalized !in current && current.size < CryptoRadarSettings.MAX_MONITORED_SYMBOLS) {
                preferences[Keys.MONITORED_SYMBOLS] = json.encodeToString(current + normalized)
            }
        }
    }

    override suspend fun removeMonitoredSymbol(symbol: String) {
        val normalized = SettingsSanitizer.normalizeSymbol(symbol)
        if (normalized.isEmpty()) return

        dataStore.edit { preferences ->
            val current = decodeSymbols(preferences[Keys.MONITORED_SYMBOLS])
            val updated = current.filterNot { it == normalized }
            preferences[Keys.MONITORED_SYMBOLS] = json.encodeToString(updated)
        }
    }

    override suspend fun updateAlertScoreThreshold(threshold: Int) {
        val clamped = SettingsSanitizer.clampThreshold(threshold)
        dataStore.edit { preferences ->
            preferences[Keys.ALERT_SCORE_THRESHOLD] = clamped
        }
    }

    override suspend fun updateTopAlertThreshold(threshold: Int) {
        val clamped = SettingsSanitizer.clampTopThreshold(threshold)
        dataStore.edit { preferences ->
            preferences[Keys.TOP_ALERT_THRESHOLD] = clamped
        }
    }

    override suspend fun updateFlashCrashThresholdPercent(thresholdPercent: Double) {
        val normalized = SettingsSanitizer.normalizeFlashCrashThresholdPercent(thresholdPercent)
        dataStore.edit { preferences ->
            preferences[Keys.FLASH_CRASH_THRESHOLD_PERCENT] = normalized
        }
    }

    override suspend fun updateRestBaseUrl(url: String) {
        val normalized = SettingsSanitizer.normalizeRestBaseUrl(url)
        dataStore.edit { preferences ->
            preferences[Keys.REST_BASE_URL] = normalized
        }
    }

    override suspend fun updateWssBaseUrl(url: String) {
        val normalized = SettingsSanitizer.normalizeWssBaseUrl(url)
        dataStore.edit { preferences ->
            preferences[Keys.WSS_BASE_URL] = normalized
        }
    }

    override suspend fun updateDeepSeekSettings(baseUrl: String, apiKey: String, model: String) {
        val normalizedBaseUrl = SettingsSanitizer.normalizeDeepSeekBaseUrl(baseUrl)
        val normalizedApiKey = SettingsSanitizer.normalizeDeepSeekApiKey(apiKey)
        val normalizedModel = SettingsSanitizer.normalizeDeepSeekModel(model)
        dataStore.edit { preferences ->
            preferences[Keys.DEEPSEEK_BASE_URL] = normalizedBaseUrl
            preferences[Keys.DEEPSEEK_API_KEY] = normalizedApiKey
            preferences[Keys.DEEPSEEK_MODEL] = normalizedModel
        }
    }

    override suspend fun updateBackgroundScanIntervalMinutes(minutes: Int) {
        val normalized = SettingsSanitizer.clampBackgroundScanIntervalMinutes(minutes)
        dataStore.edit { it[Keys.BACKGROUND_SCAN_INTERVAL_MINUTES] = normalized }
    }

    override suspend fun updateTradingDiscipline(text: String) {
        val normalized = SettingsSanitizer.normalizeTradingDiscipline(text)
        dataStore.edit { it[Keys.TRADING_DISCIPLINE] = normalized }
    }

    override suspend fun updateHoldRisk(positionPercent: Double?, averageCostUsdt: Double?) {
        val pct = SettingsSanitizer.normalizePositionPercent(positionPercent)
        val cost = SettingsSanitizer.normalizeAverageCostUsdt(averageCostUsdt)
        dataStore.edit {
            if (pct == null) it.remove(Keys.POSITION_PERCENT) else it[Keys.POSITION_PERCENT] = pct
            if (cost == null) it.remove(Keys.AVERAGE_COST_USDT) else it[Keys.AVERAGE_COST_USDT] = cost
            it[Keys.LOCAL_POSITION_UPDATED_AT] = System.currentTimeMillis()
        }
    }

    override suspend fun updatePositionBudget(totalBudgetUsdt: Double?, positionUsdt: Double?) {
        val budget = SettingsSanitizer.normalizeBudgetUsdt(totalBudgetUsdt)
        val position = SettingsSanitizer.normalizePositionUsdt(positionUsdt)
        val current = dataStore.data.catch { exception ->
            if (exception is IOException) emit(emptyPreferences()) else throw exception
        }.first()
        val allowOver = current[Keys.ALLOW_OVER_BUDGET_POSITION] ?: false
        val existingAssets = SettingsSanitizer.normalizeAssetPositions(
            decodeAssetPositions(current[Keys.ASSET_POSITIONS_JSON]),
        )
        if (!SettingsSanitizer.isPositionWithinBudget(budget, position, existingAssets, allowOver)) {
            // Invalid local input is rejected at the storage boundary; the UI already
            // shows an explicit validation error before calling here.
            return
        }
        val derivedPercent = if (budget != null && position != null) {
            (position / budget * 100.0).coerceIn(0.0, CryptoRadarSettings.MAX_POSITION_PERCENT)
        } else {
            null
        }
        dataStore.edit {
            if (budget == null) it.remove(Keys.TOTAL_BUDGET_USDT) else it[Keys.TOTAL_BUDGET_USDT] = budget
            if (position == null) it.remove(Keys.POSITION_USDT) else it[Keys.POSITION_USDT] = position
            // Keep the shared hold-risk percentage consistent with the cockpit strip,
            // but never clear a manually entered hold-risk percentage when the budget
            // fields are empty: the hold-risk card owns that value independently.
            if (derivedPercent != null) {
                it[Keys.POSITION_PERCENT] = derivedPercent
            }
            it[Keys.LOCAL_POSITION_UPDATED_AT] = System.currentTimeMillis()
        }
    }

    override suspend fun updateAssetPositions(positions: Map<String, Double>) {
        val normalized = SettingsSanitizer.normalizeAssetPositions(positions)
        val current = dataStore.data.catch { exception ->
            if (exception is IOException) emit(emptyPreferences()) else throw exception
        }.first()
        val budget = SettingsSanitizer.normalizeBudgetUsdt(current[Keys.TOTAL_BUDGET_USDT])
        val allowOver = current[Keys.ALLOW_OVER_BUDGET_POSITION] ?: false
        if (!SettingsSanitizer.isPositionWithinBudget(budget, null, normalized, allowOver)) return
        val sum = normalized.values.sum()
        dataStore.edit { prefs ->
            if (normalized.isEmpty()) {
                prefs.remove(Keys.ASSET_POSITIONS_JSON)
            } else {
                prefs[Keys.ASSET_POSITIONS_JSON] = JSONObject().apply {
                    normalized.forEach { (symbol, value) -> put(symbol, value) }
                }.toString()
            }
            if (sum > 0.0) {
                prefs[Keys.POSITION_USDT] = sum
                val derived = budget?.let { (sum / it * 100.0).coerceIn(0.0, CryptoRadarSettings.MAX_POSITION_PERCENT) }
                if (derived != null) prefs[Keys.POSITION_PERCENT] = derived
            }
            prefs[Keys.LOCAL_POSITION_UPDATED_AT] = System.currentTimeMillis()
        }
    }

    override suspend fun updateAccountAiConsent(consent: Boolean) {
        dataStore.edit { prefs -> prefs[Keys.ACCOUNT_AI_CONSENT] = consent }
    }

    override suspend fun updateAllowOverBudgetPosition(allow: Boolean) {
        dataStore.edit { prefs ->
            prefs[Keys.ALLOW_OVER_BUDGET_POSITION] = allow
            prefs[Keys.LOCAL_POSITION_UPDATED_AT] = System.currentTimeMillis()
        }
    }

    override suspend fun updateBatchStrategy(
        firstDiscountPercent: Int,
        stepDeclinePercent: Int,
        tierCount: Int,
    ) {
        val firstDiscount = SettingsSanitizer.clampBatchFirstOrderDiscountPercent(firstDiscountPercent)
        val stepDecline = SettingsSanitizer.clampBatchStepDeclinePercent(stepDeclinePercent)
        val count = SettingsSanitizer.clampBatchTierCount(tierCount)
        dataStore.edit { preferences ->
            preferences[Keys.BATCH_FIRST_ORDER_DISCOUNT] = firstDiscount
            preferences[Keys.BATCH_STEP_DECLINE] = stepDecline
            preferences[Keys.BATCH_TIER_COUNT] = count
        }
    }

    override suspend fun updateS1TargetVolCeiling(ceiling: Double) {
        val normalized = SettingsSanitizer.normalizeS1TargetVolCeiling(ceiling)
        dataStore.edit { preferences ->
            preferences[Keys.S1_TARGET_VOL_CEILING] = normalized
        }
    }

    override suspend fun updateExecutionCostSettings(region: OkxAccountRegion, fillMode: ExecutionFillMode) {
        dataStore.edit { preferences ->
            preferences[Keys.OKX_ACCOUNT_REGION] = region.wireValue
            preferences[Keys.EXECUTION_FILL_MODE] = fillMode.wireValue
        }
    }

    override suspend fun updateS1States(states: Map<String, S1PlusPersistedState>) {
        if (states.isEmpty()) return
        val normalized = SettingsSanitizer.normalizeS1States(states)
        if (normalized.isEmpty()) return
        dataStore.edit { preferences ->
            val merged = decodeS1States(preferences[Keys.S1_STATES]).toMutableMap()
            merged.putAll(normalized)
            preferences[Keys.S1_STATES] = encodeS1States(merged)
        }
    }

    override suspend fun lastBottomAlertTimestamp(symbol: String): Long? {
        val normalized = SettingsSanitizer.normalizeSymbol(symbol)
        if (normalized.isEmpty()) return null
        return dataStore.data
            .catch { exception ->
                if (exception is IOException) {
                    emit(emptyPreferences())
                } else {
                    throw exception
                }
            }
            .first()[Keys.bottomAlertKey(normalized)]
    }

    override suspend fun recordBottomAlertTimestamp(symbol: String, timestampMillis: Long) {
        val normalized = SettingsSanitizer.normalizeSymbol(symbol)
        if (normalized.isEmpty()) return
        // Never persist a timestamp in the future: a wall-clock jump would otherwise
        // silently extend the 12-hour cooldown until the clock caught up.
        val safeTimestamp = timestampMillis.coerceIn(0L, System.currentTimeMillis())
        dataStore.edit { preferences ->
            preferences[Keys.bottomAlertKey(normalized)] = safeTimestamp
        }
    }

    override suspend fun lastTopAlertTimestamp(symbol: String): Long? {
        val normalized = SettingsSanitizer.normalizeSymbol(symbol)
        if (normalized.isEmpty()) return null
        return dataStore.data
            .catch { exception ->
                if (exception is IOException) {
                    emit(emptyPreferences())
                } else {
                    throw exception
                }
            }
            .first()[Keys.topAlertKey(normalized)]
    }

    override suspend fun recordTopAlertTimestamp(symbol: String, timestampMillis: Long) {
        val normalized = SettingsSanitizer.normalizeSymbol(symbol)
        if (normalized.isEmpty()) return
        // Same guard as the bottom timestamp: clamp future values to now.
        val safeTimestamp = timestampMillis.coerceIn(0L, System.currentTimeMillis())
        dataStore.edit { preferences ->
            preferences[Keys.topAlertKey(normalized)] = safeTimestamp
        }
    }

    override suspend fun recentAlertHistory(
        symbol: String,
        sinceTimestampMillis: Long,
    ): List<AlertHistoryRecord> {
        val normalized = SettingsSanitizer.normalizeSymbol(symbol)
        if (normalized.isEmpty()) return emptyList()
        val now = System.currentTimeMillis()
        val retentionFloor = now - ALERT_HISTORY_RETENTION_MILLIS
        val requestedFloor = maxOf(sinceTimestampMillis, retentionFloor)
        val raw = dataStore.data
            .catch { exception ->
                if (exception is IOException) emit(emptyPreferences()) else throw exception
            }
            .first()[Keys.ALERT_HISTORY]
        return decodeAlertHistory(raw)
            .filter { it.symbol == normalized }
            .filter { it.timestampMillis in requestedFloor..now }
            .sortedByDescending { it.timestampMillis }
    }

    override suspend fun exportAlertHistoryRecords(): List<AlertHistoryRecord> {
        val raw = dataStore.data
            .catch { exception ->
                if (exception is IOException) emit(emptyPreferences()) else throw exception
            }
            .first()[Keys.ALERT_HISTORY]
        return decodeAlertHistory(raw).sortedBy { it.timestampMillis }
    }

    override suspend fun recordAlertHistory(record: AlertHistoryRecord) {
        val normalized = SettingsSanitizer.normalizeSymbol(record.symbol)
        if (normalized.isEmpty() || record.timestampMillis <= 0L) return
        val now = System.currentTimeMillis()
        val safeRecord = record.copy(
            symbol = normalized,
            // Flash-crash records carry the exchange candle timestamp, which can sit ahead of the
            // device clock. A future timestamp would be dropped by the `..now` window in
            // [recentAlertHistory], silently losing the event and the R1 routing that depends on it.
            timestampMillis = record.timestampMillis.coerceAtMost(now),
            score = record.score?.coerceIn(0, 100),
            detail = record.detail?.take(160),
        )
        val retentionFloor = now - ALERT_HISTORY_RETENTION_MILLIS
        dataStore.edit { preferences ->
            val records = decodeAlertHistory(preferences[Keys.ALERT_HISTORY])
                .filter { it.timestampMillis >= retentionFloor }
                .plus(safeRecord)
                .sortedBy { it.timestampMillis }
                .takeLast(MAX_ALERT_HISTORY_RECORDS)
            preferences[Keys.ALERT_HISTORY] = encodeAlertHistory(records)
        }
    }

    override suspend fun resetToDefaults() {
        dataStore.edit { preferences ->
            preferences.clear()
        }
    }

    private fun decodeSymbols(rawJson: String?): List<String> {
        if (rawJson == null) return CryptoRadarSettings.DEFAULT_SYMBOLS
        return try {
            val decoded = json.decodeFromString<List<String>>(rawJson)
            SettingsSanitizer.normalizeSymbols(decoded)
        } catch (_: Exception) {
            CryptoRadarSettings.DEFAULT_SYMBOLS
        }
    }

    private fun decodeAlertHistory(rawJson: String?): List<AlertHistoryRecord> {
        if (rawJson.isNullOrBlank()) return emptyList()
        return runCatching {
            val array = JSONArray(rawJson)
            buildList {
                for (index in 0 until array.length()) {
                    val item = array.optJSONObject(index) ?: continue
                    val symbol = SettingsSanitizer.normalizeSymbol(item.optString("symbol"))
                    val type = AlertHistoryType.entries.firstOrNull {
                        it.wireValue == item.optString("type")
                    } ?: continue
                    val timestamp = item.optLong("timestamp_ms", 0L)
                    if (symbol.isBlank() || timestamp <= 0L) continue
                    add(
                        AlertHistoryRecord(
                            symbol = symbol,
                            type = type,
                            timestampMillis = timestamp,
                            score = if (item.isNull("score")) null else item.optInt("score").coerceIn(0, 100),
                            detail = item.optString("detail").takeIf { it.isNotBlank() }?.take(160),
                        ),
                    )
                }
            }
        }.getOrDefault(emptyList())
    }

    private fun decodeS1States(rawJson: String?): Map<String, S1PlusPersistedState> {
        if (rawJson.isNullOrBlank()) return emptyMap()
        return runCatching {
            val root = JSONObject(rawJson)
            val decoded = mutableMapOf<String, S1PlusPersistedState>()
            val keys = root.keys()
            while (keys.hasNext()) {
                val rawKey = keys.next()
                val item = root.optJSONObject(rawKey) ?: continue
                val trend = if (item.has("trend") && !item.isNull("trend")) item.optBoolean("trend") else null
                val until = if (item.has("until") && !item.isNull("until")) {
                    item.optLong("until").takeIf { it > 0L }
                } else {
                    null
                }
                val engine = if (item.has("engine") && !item.isNull("engine")) {
                    item.optString("engine").takeIf { it.isNotBlank() }
                } else {
                    "S1_PLUS_V2_1"
                }
                if (trend != null || until != null) {
                    decoded[rawKey] = S1PlusPersistedState(
                        lastTrendUp = trend,
                        tailBrakeUntilMillis = until,
                        engineVersion = engine.orEmpty(),
                    )
                }
            }
            SettingsSanitizer.normalizeS1States(decoded)
        }.getOrDefault(emptyMap())
    }

    private fun decodeAssetPositions(rawJson: String?): Map<String, Double> {
        if (rawJson.isNullOrBlank()) return emptyMap()
        return runCatching {
            val root = JSONObject(rawJson)
            val out = mutableMapOf<String, Double>()
            val keys = root.keys()
            while (keys.hasNext()) {
                val rawKey = keys.next()
                val value = root.optDouble(rawKey, Double.NaN)
                if (value.isFinite() && value > 0.0) out[rawKey] = value
            }
            SettingsSanitizer.normalizeAssetPositions(out)
        }.getOrDefault(emptyMap())
    }

    private fun encodeS1States(states: Map<String, S1PlusPersistedState>): String = JSONObject().apply {
        states.forEach { (symbol, state) ->
            put(
                symbol,
                JSONObject()
                    .put("trend", state.lastTrendUp ?: JSONObject.NULL)
                    .put("until", state.tailBrakeUntilMillis ?: JSONObject.NULL)
                    .put("engine", state.engineVersion),
            )
        }
    }.toString()

    private fun encodeAlertHistory(records: List<AlertHistoryRecord>): String = JSONArray().apply {
        records.forEach { record ->
            put(
                JSONObject()
                    .put("symbol", record.symbol)
                    .put("type", record.type.wireValue)
                    .put("timestamp_ms", record.timestampMillis)
                    .put("score", record.score ?: JSONObject.NULL)
                    .put("detail", record.detail ?: JSONObject.NULL),
            )
        }
    }.toString()

    private object Keys {
        val MONITORED_SYMBOLS = stringPreferencesKey("monitored_symbols")
        val ALERT_SCORE_THRESHOLD = intPreferencesKey("alert_score_threshold")
        val TOP_ALERT_THRESHOLD = intPreferencesKey("top_alert_threshold")
        val FLASH_CRASH_THRESHOLD_PERCENT = doublePreferencesKey("flash_crash_threshold_percent")
        val REST_BASE_URL = stringPreferencesKey("rest_base_url")
        val WSS_BASE_URL = stringPreferencesKey("wss_base_url")
        val DEEPSEEK_BASE_URL = stringPreferencesKey("deepseek_base_url")
        val DEEPSEEK_API_KEY = stringPreferencesKey("deepseek_api_key")
        val DEEPSEEK_MODEL = stringPreferencesKey("deepseek_model")
        val BACKGROUND_SCAN_INTERVAL_MINUTES = intPreferencesKey("background_scan_interval_minutes")
        val TRADING_DISCIPLINE = stringPreferencesKey("trading_discipline")
        val POSITION_PERCENT = doublePreferencesKey("position_percent")
        val AVERAGE_COST_USDT = doublePreferencesKey("average_cost_usdt")
        val TOTAL_BUDGET_USDT = doublePreferencesKey("total_budget_usdt")
        val POSITION_USDT = doublePreferencesKey("position_usdt")
        val BATCH_FIRST_ORDER_DISCOUNT = intPreferencesKey("batch_first_order_discount_percent")
        val BATCH_STEP_DECLINE = intPreferencesKey("batch_step_decline_percent")
        val BATCH_TIER_COUNT = intPreferencesKey("batch_tier_count")
        val ALERT_HISTORY = stringPreferencesKey("alert_history_json")
        val S1_TARGET_VOL_CEILING = doublePreferencesKey("s1_target_vol_ceiling")
        val OKX_ACCOUNT_REGION = stringPreferencesKey("okx_account_region")
        val EXECUTION_FILL_MODE = stringPreferencesKey("execution_fill_mode")
        val S1_STATES = stringPreferencesKey("s1_states_json")
        val ASSET_POSITIONS_JSON = stringPreferencesKey("asset_positions_json")
        val ALLOW_OVER_BUDGET_POSITION = androidx.datastore.preferences.core.booleanPreferencesKey("allow_over_budget_position")
        val LOCAL_POSITION_UPDATED_AT = longPreferencesKey("local_position_updated_at")
        val ACCOUNT_AI_CONSENT = androidx.datastore.preferences.core.booleanPreferencesKey("account_ai_consent")

        fun bottomAlertKey(symbol: String) = longPreferencesKey("bottom_alert_at_$symbol")

        fun topAlertKey(symbol: String) = longPreferencesKey("lastTopAlertTimestamp_$symbol")
    }
}
