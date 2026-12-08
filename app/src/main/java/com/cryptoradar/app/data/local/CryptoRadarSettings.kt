package com.cryptoradar.app.data.local

import java.net.URI
import java.util.Locale

/**
 * Persisted application preferences for CryptoRadar.
 */
data class CryptoRadarSettings(
    val monitoredSymbols: List<String> = DEFAULT_SYMBOLS,
    val alertScoreThreshold: Int = DEFAULT_ALERT_SCORE_THRESHOLD,
    val topAlertThreshold: Int = DEFAULT_TOP_ALERT_THRESHOLD,
    val flashCrashThresholdPercent: Double = DEFAULT_FLASH_CRASH_THRESHOLD_PERCENT,
    val restBaseUrl: String = DEFAULT_REST_BASE_URL,
    val wssBaseUrl: String = DEFAULT_WSS_BASE_URL,
    val deepseekBaseUrl: String = DEFAULT_DEEPSEEK_BASE_URL,
    val deepseekApiKey: String = "",
    val deepseekModel: String = DEFAULT_DEEPSEEK_MODEL,
    val backgroundScanIntervalMinutes: Int = DEFAULT_BACKGROUND_SCAN_INTERVAL_MINUTES,
    val tradingDiscipline: String = "",
    /** Optional local position state (user input only, never fetched from an exchange). */
    val positionPercent: Double? = null,
    val averageCostUsdt: Double? = null,
    /** Local trading budget in USDT, used by the cockpit position strip (App 1.0). */
    val totalBudgetUsdt: Double? = null,
    /** Current position amount in USDT, used by the cockpit position strip (App 1.0). */
    val positionUsdt: Double? = null,
    val batchFirstOrderDiscountPercent: Int = DEFAULT_BATCH_FIRST_ORDER_DISCOUNT_PERCENT,
    val batchStepDeclinePercent: Int = DEFAULT_BATCH_STEP_DECLINE_PERCENT,
    val batchTierCount: Int = DEFAULT_BATCH_TIER_COUNT,
) {
    /**
     * Retrofit requires base URLs to end with a trailing slash.
     */
    val retrofitRestBaseUrl: String
        get() = SettingsSanitizer.toRetrofitBaseUrl(restBaseUrl)

    companion object {
        val DEFAULT_SYMBOLS: List<String> = listOf("BTC", "ETH", "SOL")
        const val DEFAULT_ALERT_SCORE_THRESHOLD: Int = 75
        const val DEFAULT_TOP_ALERT_THRESHOLD: Int = 70
        const val MIN_TOP_ALERT_THRESHOLD: Int = 50
        const val MAX_TOP_ALERT_THRESHOLD: Int = 95
        const val MIN_ALERT_SCORE_THRESHOLD: Int = 50
        const val MAX_ALERT_SCORE_THRESHOLD: Int = 95
        const val DEFAULT_FLASH_CRASH_THRESHOLD_PERCENT: Double = 2.5
        const val MIN_FLASH_CRASH_THRESHOLD_PERCENT: Double = 1.0
        const val MAX_FLASH_CRASH_THRESHOLD_PERCENT: Double = 5.0
        const val DEFAULT_REST_BASE_URL: String = "https://www.okx.com"
        const val DEFAULT_WSS_BASE_URL: String = "wss://ws.okx.com:8443/ws/v5/public"
        const val DEFAULT_DEEPSEEK_BASE_URL: String = "https://api.deepseek.com"
        const val DEFAULT_DEEPSEEK_MODEL: String = "deepseek-chat"
        val DEEPSEEK_MODELS: Set<String> = setOf("deepseek-chat", "deepseek-reasoner")
        const val DEFAULT_BACKGROUND_SCAN_INTERVAL_MINUTES: Int = 15
        const val MIN_BACKGROUND_SCAN_INTERVAL_MINUTES: Int = 15
        const val MAX_BACKGROUND_SCAN_INTERVAL_MINUTES: Int = 60
        const val DEFAULT_BATCH_FIRST_ORDER_DISCOUNT_PERCENT: Int = 0
        const val MIN_BATCH_FIRST_ORDER_DISCOUNT_PERCENT: Int = 0
        const val MAX_BATCH_FIRST_ORDER_DISCOUNT_PERCENT: Int = 10
        const val DEFAULT_BATCH_STEP_DECLINE_PERCENT: Int = 5
        const val MIN_BATCH_STEP_DECLINE_PERCENT: Int = 1
        const val MAX_BATCH_STEP_DECLINE_PERCENT: Int = 10
        const val DEFAULT_BATCH_TIER_COUNT: Int = 4
        const val MIN_BATCH_TIER_COUNT: Int = 2
        const val MAX_BATCH_TIER_COUNT: Int = 6
        const val MAX_TRADING_DISCIPLINE_LENGTH: Int = 1200
        const val MAX_POSITION_PERCENT: Double = 100.0
    }
}

/**
 * Input normalization and validation helpers for persisted symbols, thresholds, and endpoints.
 */
object SettingsSanitizer {

    private val validSymbolRegex = Regex("^[A-Z0-9]{1,20}$")

    fun normalizeSymbol(raw: String): String {
        val cleaned = raw
            .trim()
            .uppercase(Locale.US)
            .removeSuffix("-USDT-SWAP")
            .removeSuffix("-USDT")
            .removeSuffix("/USDT")
            .trim()
        return if (validSymbolRegex.matches(cleaned)) cleaned else ""
    }

    fun normalizeSymbols(symbols: List<String>): List<String> {
        return symbols
            .asSequence()
            .map(::normalizeSymbol)
            .filter { it.isNotEmpty() }
            .distinct()
            .toList()
    }

    fun clampThreshold(threshold: Int): Int = threshold.coerceIn(
        CryptoRadarSettings.MIN_ALERT_SCORE_THRESHOLD,
        CryptoRadarSettings.MAX_ALERT_SCORE_THRESHOLD,
    )

    fun clampTopThreshold(threshold: Int): Int = threshold.coerceIn(
        CryptoRadarSettings.MIN_TOP_ALERT_THRESHOLD,
        CryptoRadarSettings.MAX_TOP_ALERT_THRESHOLD,
    )

    fun normalizeFlashCrashThresholdPercent(raw: Double?): Double {
        return raw
            ?.takeIf { it.isFinite() }
            ?.coerceIn(
                CryptoRadarSettings.MIN_FLASH_CRASH_THRESHOLD_PERCENT,
                CryptoRadarSettings.MAX_FLASH_CRASH_THRESHOLD_PERCENT,
            )
            ?: CryptoRadarSettings.DEFAULT_FLASH_CRASH_THRESHOLD_PERCENT
    }

    fun isValidRestBaseUrl(raw: String, allowCleartext: Boolean = false): Boolean {
        val candidate = raw.trim()
        if (candidate.isEmpty()) return false
        return try {
            val uri = URI(candidate)
            val scheme = uri.scheme?.lowercase(Locale.US)
            val validScheme = if (allowCleartext) {
                scheme == "https" || scheme == "http"
            } else {
                scheme == "https"
            }
            validScheme && !uri.host.isNullOrBlank()
        } catch (_: Exception) {
            false
        }
    }

    fun isValidWssBaseUrl(raw: String, allowCleartext: Boolean = false): Boolean {
        val candidate = raw.trim()
        if (candidate.isEmpty()) return false
        return try {
            val uri = URI(candidate)
            val scheme = uri.scheme?.lowercase(Locale.US)
            val validScheme = if (allowCleartext) {
                scheme == "wss" || scheme == "ws"
            } else {
                scheme == "wss"
            }
            validScheme && !uri.host.isNullOrBlank()
        } catch (_: Exception) {
            false
        }
    }

    fun normalizeRestBaseUrl(raw: String?): String {
        val candidate = raw?.trim().orEmpty()
        if (candidate.isEmpty()) return CryptoRadarSettings.DEFAULT_REST_BASE_URL
        return if (isValidRestBaseUrl(candidate, allowCleartext = true)) {
            candidate.trimEnd('/')
        } else {
            CryptoRadarSettings.DEFAULT_REST_BASE_URL
        }
    }

    fun toRetrofitBaseUrl(rawRestBaseUrl: String?): String {
        return "${normalizeRestBaseUrl(rawRestBaseUrl)}/"
    }

    fun normalizeWssBaseUrl(raw: String?): String {
        val candidate = raw?.trim().orEmpty()
        if (candidate.isEmpty()) return CryptoRadarSettings.DEFAULT_WSS_BASE_URL
        return if (isValidWssBaseUrl(candidate, allowCleartext = true)) {
            candidate
        } else {
            CryptoRadarSettings.DEFAULT_WSS_BASE_URL
        }
    }

    fun isValidDeepSeekBaseUrl(raw: String): Boolean {
        val candidate = raw.trim()
        if (candidate.isEmpty()) return false
        return try {
            val uri = URI(candidate)
            uri.scheme?.lowercase(Locale.US) == "https" &&
                !uri.host.isNullOrBlank() &&
                uri.userInfo == null &&
                uri.query == null &&
                uri.fragment == null
        } catch (_: Exception) {
            false
        }
    }

    fun normalizeDeepSeekBaseUrl(raw: String?): String {
        val candidate = raw?.trim()?.trimEnd('/').orEmpty()
        return if (isValidDeepSeekBaseUrl(candidate)) {
            candidate
        } else {
            CryptoRadarSettings.DEFAULT_DEEPSEEK_BASE_URL
        }
    }

    fun normalizeDeepSeekApiKey(raw: String?): String = raw?.trim().orEmpty()

    fun normalizeDeepSeekModel(raw: String?): String = raw
        ?.trim()
        ?.takeIf { it in CryptoRadarSettings.DEEPSEEK_MODELS }
        ?: CryptoRadarSettings.DEFAULT_DEEPSEEK_MODEL

    fun clampBackgroundScanIntervalMinutes(minutes: Int): Int =
        ((minutes / 5) * 5).coerceIn(
            CryptoRadarSettings.MIN_BACKGROUND_SCAN_INTERVAL_MINUTES,
            CryptoRadarSettings.MAX_BACKGROUND_SCAN_INTERVAL_MINUTES,
        )

    fun normalizeTradingDiscipline(raw: String?): String =
        raw.orEmpty().take(CryptoRadarSettings.MAX_TRADING_DISCIPLINE_LENGTH)

    fun normalizePositionPercent(raw: Double?): Double? =
        raw?.takeIf { it.isFinite() }?.coerceIn(0.0, CryptoRadarSettings.MAX_POSITION_PERCENT)

    fun normalizeAverageCostUsdt(raw: Double?): Double? =
        raw?.takeIf { it.isFinite() && it >= 0.0 }

    /** Local trading budget in USDT; must be positive. */
    fun normalizeBudgetUsdt(raw: Double?): Double? =
        raw?.takeIf { it.isFinite() && it > 0.0 }

    /** Current position amount in USDT; must not be negative. */
    fun normalizePositionUsdt(raw: Double?): Double? =
        raw?.takeIf { it.isFinite() && it >= 0.0 }

    fun clampBatchFirstOrderDiscountPercent(percent: Int): Int = percent.coerceIn(
        CryptoRadarSettings.MIN_BATCH_FIRST_ORDER_DISCOUNT_PERCENT,
        CryptoRadarSettings.MAX_BATCH_FIRST_ORDER_DISCOUNT_PERCENT,
    )

    fun clampBatchStepDeclinePercent(percent: Int): Int = percent.coerceIn(
        CryptoRadarSettings.MIN_BATCH_STEP_DECLINE_PERCENT,
        CryptoRadarSettings.MAX_BATCH_STEP_DECLINE_PERCENT,
    )

    fun clampBatchTierCount(count: Int): Int = count.coerceIn(
        CryptoRadarSettings.MIN_BATCH_TIER_COUNT,
        CryptoRadarSettings.MAX_BATCH_TIER_COUNT,
    )
}
