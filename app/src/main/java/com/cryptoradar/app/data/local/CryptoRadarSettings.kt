package com.cryptoradar.app.data.local

import com.cryptoradar.app.domain.model.ExecutionFillMode
import com.cryptoradar.app.domain.model.OkxAccountRegion
import com.cryptoradar.app.domain.model.S1PlusPersistedState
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
    /** S1+ volatility ceiling (0.10 / 0.30 / 0.40 / 0.60). A ceiling, never a leverage target. */
    val s1TargetVolCeiling: Double = DEFAULT_S1_TARGET_VOL_CEILING,
    /** OKX spot fee schedule used only for read-only cost estimates. */
    val okxAccountRegion: OkxAccountRegion = OkxAccountRegion.GLOBAL_REGULAR,
    /** Estimated fill mode: maker limit or taker market. Never places an order. */
    val executionFillMode: ExecutionFillMode = ExecutionFillMode.MAKER_LIMIT,
    /** Persisted S1+ hysteresis / 48h tail-brake memory per symbol. */
    val s1States: Map<String, S1PlusPersistedState> = emptyMap(),
    /** App 2.2: optional local per-symbol position amounts in USDT (never fetched from an exchange). */
    val assetPositionUsdt: Map<String, Double> = emptyMap(),
    /** Explicit opt-in for local position exceeding total budget (default rejects). */
    val allowOverBudgetPosition: Boolean = false,
    /** Epoch millis of the last local holding/budget edit (local storage only). */
    val localPositionUpdatedAtMillis: Long? = null,
    /** App 2.3: explicit user authorization to send a portfolio summary to the configured AI provider. */
    val accountAiConsent: Boolean = false,
) {
    /**
     * Retrofit requires base URLs to end with a trailing slash.
     */
    val retrofitRestBaseUrl: String
        get() = SettingsSanitizer.toRetrofitBaseUrl(restBaseUrl)

    companion object {
        val DEFAULT_SYMBOLS: List<String> = listOf("BTC", "ETH", "SOL")
        /**
         * Hard ceiling on the watchlist. Every symbol costs three OKX REST calls per scan and
         * three WebSocket subscriptions, so an unbounded list would reliably trip the public
         * rate limit, drain the battery and push the subscribe frame past the exchange limit.
         */
        const val MAX_MONITORED_SYMBOLS: Int = 20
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
        const val DEFAULT_S1_TARGET_VOL_CEILING: Double = 0.40
        val S1_TARGET_VOL_OPTIONS: List<Double> = listOf(0.10, 0.30, 0.40, 0.60)
    }
}

/**
 * Input normalization and validation helpers for persisted symbols, thresholds, and endpoints.
 */
object SettingsSanitizer {

    private val validSymbolRegex = Regex("^[A-Z0-9]{1,20}$")
    private const val QUOTE_SUFFIX = "USDT"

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

    /**
     * Normalizes what the user typed in the add-symbol box.
     *
     * People routinely paste the whole pair without a separator ("BTCUSDT"). The plain
     * [normalizeSymbol] would keep that as an opaque 7-character ticker and every later
     * request would ask OKX for "BTCUSDT-USDT", which never resolves. Strip the quote
     * suffix here, at the input boundary only, so exchange payloads are never rewritten.
     */
    fun normalizeUserSymbolInput(raw: String): String {
        var cleaned = raw.trim().uppercase(Locale.US)
        cleaned = cleaned
            .removeSuffix("-USDT-SWAP")
            .removeSuffix("-USDT")
            .removeSuffix("/USDT")
            .removeSuffix("_USDT")
            .trim()
        if (cleaned.length > QUOTE_SUFFIX.length && cleaned.endsWith(QUOTE_SUFFIX)) {
            cleaned = cleaned.removeSuffix(QUOTE_SUFFIX).trim()
        }
        // "USDT" itself is the quote currency, never a monitored base asset.
        if (cleaned == QUOTE_SUFFIX) return ""
        return normalizeSymbol(cleaned)
    }

    fun normalizeSymbols(symbols: List<String>): List<String> {
        return symbols
            .asSequence()
            .map(::normalizeSymbol)
            .filter { it.isNotEmpty() }
            .distinct()
            .take(CryptoRadarSettings.MAX_MONITORED_SYMBOLS)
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

    fun isValidRestBaseUrl(raw: String, allowLoopbackCleartext: Boolean = false): Boolean =
        isValidWebEndpoint(
            raw = raw,
            secureScheme = "https",
            cleartextScheme = if (allowLoopbackCleartext) "http" else null,
        )

    fun isValidWssBaseUrl(raw: String, allowLoopbackCleartext: Boolean = false): Boolean =
        isValidWebEndpoint(
            raw = raw,
            secureScheme = "wss",
            cleartextScheme = if (allowLoopbackCleartext) "ws" else null,
        )

    /**
     * Persisted endpoints must be secure. The only cleartext exception is loopback
     * (JVM tests and local mock servers), which never crosses the network.
     */
    private fun isValidWebEndpoint(
        raw: String,
        secureScheme: String,
        cleartextScheme: String?,
    ): Boolean {
        val candidate = raw.trim()
        if (candidate.isEmpty()) return false
        return try {
            val uri = URI(candidate)
            val scheme = uri.scheme?.lowercase(Locale.US)
            val host = uri.host
            val schemeAllowed = scheme == secureScheme ||
                (
                    cleartextScheme != null &&
                        scheme == cleartextScheme &&
                        isLoopbackHost(host)
                    )
            schemeAllowed &&
                !host.isNullOrBlank() &&
                uri.rawUserInfo == null &&
                uri.rawQuery == null &&
                uri.rawFragment == null &&
                (uri.port == -1 || uri.port in 1..65_535)
        } catch (_: Exception) {
            false
        }
    }

    private fun isLoopbackHost(host: String?): Boolean {
        val normalized = host
            ?.lowercase(Locale.US)
            ?.removeSurrounding("[", "]")
            ?: return false
        if (normalized == "localhost" ||
            normalized == "::1" ||
            normalized == "0:0:0:0:0:0:0:1"
        ) {
            return true
        }
        // 127.0.0.0/8 only: a prefix check would also accept attacker-controlled
        // names such as "127.evil.com", which are not loopback at all.
        val octets = normalized.split('.')
        if (octets.size != 4 || octets.first() != "127") return false
        return octets.all { octet ->
            octet.isNotEmpty() &&
                octet.length <= 3 &&
                octet.all { it in '0'..'9' } &&
                octet.toInt() in 0..255
        }
    }

    fun normalizeRestBaseUrl(raw: String?): String {
        val candidate = raw?.trim().orEmpty()
        if (candidate.isEmpty()) return CryptoRadarSettings.DEFAULT_REST_BASE_URL
        return if (isValidRestBaseUrl(candidate, allowLoopbackCleartext = true)) {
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
        return if (isValidWssBaseUrl(candidate, allowLoopbackCleartext = true)) {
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
                uri.fragment == null &&
                (uri.port == -1 || uri.port in 1..65_535)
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

    /**
     * The key is interpolated into an HTTP header, so every whitespace and control
     * character is stripped: a stray newline from a paste would otherwise be a header
     * injection vector (and OkHttp would reject the request outright).
     */
    fun normalizeDeepSeekApiKey(raw: String?): String =
        raw?.filterNot { it.isWhitespace() || it.isISOControl() }.orEmpty()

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
        raw?.takeIf { it.isFinite() && it > 0.0 }

    /** Local trading budget in USDT; must be positive. */
    fun normalizeBudgetUsdt(raw: Double?): Double? =
        raw?.takeIf { it.isFinite() && it > 0.0 }

    /** Current position amount in USDT; must not be negative. */
    fun normalizePositionUsdt(raw: Double?): Double? =
        raw?.takeIf { it.isFinite() && it >= 0.0 }

    /** App 2.2: local per-symbol holdings map, zero/negative/non-finite entries dropped. */
    fun normalizeAssetPositions(raw: Map<String, Double>?): Map<String, Double> {
        if (raw == null) return emptyMap()
        return buildMap {
            raw.forEach { (key, value) ->
                val symbol = normalizeSymbol(key)
                if (symbol.isNotEmpty() && value.isFinite() && value > 0.0) put(symbol, value)
            }
        }
    }

    /** Numeric guard used at the storage boundary when opt-in is off. */
    fun isPositionWithinBudget(
        totalBudgetUsdt: Double?,
        positionUsdt: Double?,
        assetPositionsUsdt: Map<String, Double>,
        allowOverBudget: Boolean,
    ): Boolean {
        if (allowOverBudget) return true
        val budget = totalBudgetUsdt?.takeIf { it.isFinite() && it > 0.0 } ?: return true
        val position = positionUsdt?.takeIf { it.isFinite() && it >= 0.0 } ?: 0.0
        if (position > budget + 1e-9) return false
        val sumAssets = assetPositionsUsdt.values.filter { it.isFinite() && it > 0.0 }.sum()
        return sumAssets <= budget + 1e-9
    }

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

    fun normalizeS1TargetVolCeiling(raw: Double?): Double {
        val value = raw?.takeIf { it.isFinite() } ?: return CryptoRadarSettings.DEFAULT_S1_TARGET_VOL_CEILING
        return CryptoRadarSettings.S1_TARGET_VOL_OPTIONS.minByOrNull { kotlin.math.abs(it - value) }
            ?: CryptoRadarSettings.DEFAULT_S1_TARGET_VOL_CEILING
    }

    fun normalizeS1States(raw: Map<String, S1PlusPersistedState>?): Map<String, S1PlusPersistedState> {
        if (raw == null) return emptyMap()
        return buildMap {
            raw.forEach { (key, state) ->
                val symbol = normalizeSymbol(key)
                if (symbol.isEmpty()) return@forEach
                val trend = state.lastTrendUp
                val until = state.tailBrakeUntilMillis?.takeIf { it > 0L }
                if (trend != null || until != null) {
                    put(
                        symbol,
                        S1PlusPersistedState(
                            lastTrendUp = trend,
                            tailBrakeUntilMillis = until,
                            engineVersion = state.engineVersion.take(32),
                        ),
                    )
                }
            }
        }
    }
}
