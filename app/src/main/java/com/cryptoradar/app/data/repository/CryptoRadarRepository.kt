package com.cryptoradar.app.data.repository

import com.cryptoradar.app.R
import com.cryptoradar.app.data.local.CryptoRadarSettings
import com.cryptoradar.app.data.local.SettingsRepository
import com.cryptoradar.app.data.local.SettingsSanitizer
import com.cryptoradar.app.data.remote.OkxApiProvider
import com.cryptoradar.app.data.remote.api.FearGreedApiService
import com.cryptoradar.app.data.remote.api.OkxApiService
import com.cryptoradar.app.data.remote.dto.OkxCandleParser
import com.cryptoradar.app.data.remote.dto.OkxTickerDto
import com.cryptoradar.app.domain.engine.BottomScoreCalculator
import com.cryptoradar.app.domain.engine.PitMarketNormalizer
import com.cryptoradar.app.domain.engine.TopScoreCalculator
import com.cryptoradar.app.domain.model.BottomScoreResult
import com.cryptoradar.app.domain.model.CandlePoint
import com.cryptoradar.app.domain.model.InstrumentMeta
import com.cryptoradar.app.domain.model.SpotPriceQuote
import com.cryptoradar.app.domain.model.TopScoreResult
import kotlinx.coroutines.CancellationException
import java.util.Locale
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.abs

data class FearGreedReading(
    val value: Int,
    val classification: String?,
    /** Alternative.me published data timestamp in millis (App 2.2 quality disclosure). */
    val timestampMillis: Long? = null,
)

data class FundingRateReading(
    val rate: Double,
    val isFallbackZero: Boolean,
    val settlementIntervalHours: Int = PitMarketNormalizer.DEFAULT_FUNDING_INTERVAL_HOURS,
    val annualizedRate: Double = 0.0,
)

sealed interface SpotPairValidation {
    data class Valid(val symbol: String) : SpotPairValidation
    data class Invalid(val message: String) : SpotPairValidation
}

sealed interface SymbolScanOutcome {
    val symbol: String

    data class Success(
        val result: BottomScoreResult,
        val topScoreResult: TopScoreResult,
        val dailyCandles: List<CandlePoint> = emptyList(),
        val weeklyCandles: List<CandlePoint> = emptyList(),
        val fundingIntervalHours: Int = PitMarketNormalizer.DEFAULT_FUNDING_INTERVAL_HOURS,
        val annualizedFundingRate: Double = 0.0,
        val instrumentMeta: InstrumentMeta? = null,
    ) : SymbolScanOutcome {
        override val symbol: String
            get() = result.symbol
    }

    data class Failure(override val symbol: String, val message: String) : SymbolScanOutcome
}

data class RadarScanBatch(
    val settings: CryptoRadarSettings,
    val fearGreed: FearGreedReading?,
    val outcomes: List<SymbolScanOutcome>,
    val scannedAtEpochMillis: Long,
)

/**
 * Coordinates DataStore settings, unauthenticated OKX & Alternative.me requests,
 * fault-tolerant parsing, and symmetric four-dimensional bottom/top score evaluation.
 */
class CryptoRadarRepository(
    private val settingsRepository: SettingsRepository,
    private val okxApiProvider: OkxApiProvider,
    private val fearGreedApiService: FearGreedApiService,
    private val messages: MessageProvider,
    private val clockMillis: () -> Long = { System.currentTimeMillis() },
) {

    /**
     * Caps parallel per-symbol scans. Each symbol issues 3 OKX requests; without a cap a 20-coin
     * watchlist fires 60 concurrent calls and reliably trips the 40 req / 2s rate limit.
     */
    private val symbolScanGate = Semaphore(MAX_CONCURRENT_SYMBOL_SCANS)
    private val instrumentMetaCache = ConcurrentHashMap<String, InstrumentMeta>()

    suspend fun scanAllMonitored(): RadarScanBatch = coroutineScope {
        val settings = settingsRepository.currentSettings()
        val okxApi = okxApiProvider.getService(settings.restBaseUrl)
        val fearGreed = fetchFearGreedSafely()

        val outcomes = settings.monitoredSymbols.map { symbol ->
            async {
                symbolScanGate.withPermit {
                    scanSymbolWithDependencies(
                        rawSymbol = symbol,
                        okxApi = okxApi,
                        baseUrl = settings.restBaseUrl,
                        fearGreed = fearGreed,
                    )
                }
            }
        }.awaitAll()

        RadarScanBatch(
            settings = settings,
            fearGreed = fearGreed,
            outcomes = outcomes,
            scannedAtEpochMillis = clockMillis(),
        )
    }

    suspend fun scanSymbol(rawSymbol: String): SymbolScanOutcome {
        val settings = settingsRepository.currentSettings()
        val okxApi = okxApiProvider.getService(settings.restBaseUrl)
        val fearGreed = fetchFearGreedSafely()
        return scanSymbolWithDependencies(
            rawSymbol = rawSymbol,
            okxApi = okxApi,
            baseUrl = settings.restBaseUrl,
            fearGreed = fearGreed,
        )
    }

    suspend fun fetchHistoricalCloseAt(rawSymbol: String, targetTimestampMillis: Long): Double {
        val symbol = SettingsSanitizer.normalizeSymbol(rawSymbol)
        require(symbol.isNotBlank()) { "无效交易对" }
        val settings = settingsRepository.currentSettings()
        // OKX cursor semantics: `after` returns candles *earlier* than the given
        // timestamp and `before` returns candles *newer* than it. To bracket the
        // target we need after = upper bound and before = lower bound.
        val response = okxApiProvider.getService(settings.restBaseUrl).getHistoryCandles(
            instId = "$symbol-USDT",
            bar = BAR_DAILY,
            after = targetTimestampMillis + HISTORY_LOOKUP_WINDOW_MILLIS,
            before = targetTimestampMillis - HISTORY_LOOKUP_WINDOW_MILLIS,
            limit = 20,
        )
        if (response.code != OKX_SUCCESS_CODE) {
            throw IOException("OKX 历史 K 线失败：${response.code} ${response.msg}")
        }
        return OkxCandleParser.parseAscending(response.data)
            .minByOrNull { abs(it.timestampMillis - targetTimestampMillis) }
            ?.takeIf { abs(it.timestampMillis - targetTimestampMillis) <= HISTORY_LOOKUP_WINDOW_MILLIS }
            ?.close
            ?: throw IOException("OKX 未返回目标时点附近的日线收盘价")
    }

    /**
     * App 2.3: public spot quotes used only to value read-only account balances.
     * Every non-USDT coin (including other stablecoins) must come from its own
     * real `{SYMBOL}-USDT` ticker, never assumed to be $1.
     *
     * USDT itself is the account reporting/quote currency: `1 USDT = 1 USDT` is a
     * unit identity, and OKX has no `USDT-USDT` ticker. Without this quote every
     * account holding USDT cash would be marked UNPRICED, forcing the whole
     * snapshot and portfolio risk bridge into DATA_HOLD.
     */
    suspend fun fetchSpotQuotesForAssets(rawAssets: Collection<String>): Map<String, SpotPriceQuote> {
        val wanted = rawAssets.map { it.trim().uppercase(Locale.US) }.filter { it.isNotBlank() }.toSet()
        if (wanted.isEmpty()) return emptyMap()
        val now = clockMillis()
        return try {
            val settings = settingsRepository.currentSettings()
            val response = okxApiProvider.getService(settings.restBaseUrl).getTickers(instType = "SPOT")
            if (response.code != OKX_SUCCESS_CODE) return buildAccountSpotQuotes(wanted, emptyList(), now)
            buildAccountSpotQuotes(wanted, response.data, now)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            // Network failure must not drop the USDT unit-of-account quote; other
            // assets stay UNPRICED and are disclosed instead of zero-filled.
            buildAccountSpotQuotes(wanted, emptyList(), now)
        }
    }

    suspend fun validateSpotPair(rawSymbol: String): SpotPairValidation {
        val symbol = SettingsSanitizer.normalizeSymbol(rawSymbol)
        if (symbol.isEmpty()) {
            return SpotPairValidation.Invalid(messages.get(R.string.error_symbol_format))
        }
        val instId = "$symbol-USDT"
        return try {
            val settings = settingsRepository.currentSettings()
            val response = okxApiProvider.getService(settings.restBaseUrl)
                .getInstruments(instId = instId)
            val instrument = response.data.firstOrNull { it.instId == instId }
            when {
                response.code != OKX_SUCCESS_CODE ->
                    SpotPairValidation.Invalid(
                        messages.get(R.string.error_okx_validate, response.msg.ifBlank { response.code }),
                    )
                instrument == null || instrument.instType != "SPOT" ||
                    instrument.baseCcy != symbol || instrument.quoteCcy != "USDT" ->
                    SpotPairValidation.Invalid(messages.get(R.string.error_pair_not_found, instId))
                instrument.state != "live" ->
                    SpotPairValidation.Invalid(messages.get(R.string.error_pair_not_tradable, instId))
                else -> {
                    instrumentMetaCache[instrumentCacheKey(settings.restBaseUrl, symbol)] =
                        PitMarketNormalizer.buildInstrumentMeta(
                            instId = instId,
                            symbol = symbol,
                            tickSz = instrument.tickSz,
                            lotSz = instrument.lotSz,
                            minSz = instrument.minSz,
                            listTime = instrument.listTime,
                        )
                    SpotPairValidation.Valid(symbol)
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (t: Throwable) {
            SpotPairValidation.Invalid(
                messages.get(
                    R.string.error_validate_exception,
                    t.message ?: messages.get(R.string.error_network_generic),
                ),
            )
        }
    }

    private suspend fun scanSymbolWithDependencies(
        rawSymbol: String,
        okxApi: OkxApiService,
        baseUrl: String,
        fearGreed: FearGreedReading?,
    ): SymbolScanOutcome {
        val symbol = SettingsSanitizer.normalizeSymbol(rawSymbol)
        if (symbol.isEmpty()) {
            return SymbolScanOutcome.Failure(
                symbol = rawSymbol,
                message = messages.get(R.string.error_invalid_symbol, rawSymbol),
            )
        }

        return try {
            coroutineScope {
                val spotInstId = "$symbol-USDT"
                val swapInstId = "$symbol-USDT-SWAP"

                val dailyDeferred = async {
                    fetchCandlesAscending(
                        okxApi = okxApi,
                        instId = spotInstId,
                        bar = BAR_DAILY,
                        limit = DAILY_CANDLE_LIMIT,
                    )
                }
                val weeklyDeferred = async {
                    fetchCandlesSafely(
                        okxApi = okxApi,
                        instId = spotInstId,
                        bar = BAR_WEEKLY,
                        limit = WEEKLY_CANDLE_LIMIT,
                    )
                }
                val fundingDeferred = async {
                    fetchFundingRateSafely(
                        okxApi = okxApi,
                        swapInstId = swapInstId,
                    )
                }
                val metaDeferred = async {
                    fetchInstrumentMetaSafely(
                        okxApi = okxApi,
                        baseUrl = baseUrl,
                        symbol = symbol,
                        instId = spotInstId,
                    )
                }

                val dailyCandles = dailyDeferred.await()
                if (dailyCandles.isEmpty()) {
                    return@coroutineScope SymbolScanOutcome.Failure(
                        symbol = symbol,
                        message = messages.get(R.string.error_no_daily_candles, spotInstId),
                    )
                }

                val weeklyCandles = weeklyDeferred.await()
                val funding = fundingDeferred.await()
                val instrumentMeta = metaDeferred.await()

                val scoreCalculatedAt = clockMillis()
                val scoreResult = BottomScoreCalculator.calculate(
                    symbol = symbol,
                    dailyCandles = dailyCandles,
                    weeklyCandles = weeklyCandles,
                    fundingRate = funding.rate,
                    isFundingFallbackZero = funding.isFallbackZero,
                    fearGreedIndex = fearGreed?.value,
                    fearGreedClassification = fearGreed?.classification,
                    calculatedAtEpochMillis = scoreCalculatedAt,
                )
                val topScoreResult = TopScoreCalculator.calculate(
                    symbol = symbol,
                    dailyCandles = dailyCandles,
                    weeklyCandles = weeklyCandles,
                    fundingRate = funding.rate,
                    isFundingFallbackZero = funding.isFallbackZero,
                    fearGreedIndex = fearGreed?.value,
                    fearGreedClassification = fearGreed?.classification,
                    calculatedAtEpochMillis = scoreCalculatedAt,
                )
                SymbolScanOutcome.Success(
                    result = scoreResult,
                    topScoreResult = topScoreResult,
                    dailyCandles = dailyCandles,
                    weeklyCandles = weeklyCandles,
                    fundingIntervalHours = funding.settlementIntervalHours,
                    annualizedFundingRate = funding.annualizedRate,
                    instrumentMeta = instrumentMeta,
                )
            }
        } catch (e: CancellationException) {
            throw e
        } catch (t: Throwable) {
            SymbolScanOutcome.Failure(
                symbol = symbol,
                message = t.message ?: t::class.java.simpleName,
            )
        }
    }

    internal suspend fun fetchInstrumentMetaSafely(
        okxApi: OkxApiService,
        baseUrl: String,
        symbol: String,
        instId: String,
    ): InstrumentMeta? {
        val key = instrumentCacheKey(baseUrl, symbol)
        instrumentMetaCache[key]?.let { return it }
        return try {
            val response = okxApi.getInstruments(instType = "SPOT", instId = instId)
            if (response.code != OKX_SUCCESS_CODE) return null
            val item = response.data.firstOrNull { it.instId == instId } ?: return null
            val meta = PitMarketNormalizer.buildInstrumentMeta(
                instId = instId,
                symbol = symbol,
                tickSz = item.tickSz,
                lotSz = item.lotSz,
                minSz = item.minSz,
                listTime = item.listTime,
            )
            instrumentMetaCache[key] = meta
            meta
        } catch (e: CancellationException) {
            throw e
        } catch (_: Throwable) {
            null
        }
    }

    private fun instrumentCacheKey(baseUrl: String, symbol: String): String =
        "${baseUrl.trimEnd('/')}|$symbol"

    private suspend fun fetchCandlesAscending(
        okxApi: OkxApiService,
        instId: String,
        bar: String,
        limit: Int,
    ): List<CandlePoint> {
        val response = okxApi.getCandles(instId = instId, bar = bar, limit = limit)
        if (response.code != OKX_SUCCESS_CODE) {
            throw IllegalStateException("OKX API error (${response.code}): ${response.msg}")
        }
        return OkxCandleParser.parseAscending(response.data)
    }

    private suspend fun fetchCandlesSafely(
        okxApi: OkxApiService,
        instId: String,
        bar: String,
        limit: Int,
    ): List<CandlePoint> {
        return try {
            fetchCandlesAscending(okxApi = okxApi, instId = instId, bar = bar, limit = limit)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Throwable) {
            emptyList()
        }
    }

    internal suspend fun fetchFundingRateSafely(
        okxApi: OkxApiService,
        swapInstId: String,
    ): FundingRateReading {
        return try {
            val response = okxApi.getFundingRate(instId = swapInstId)
            if (response.code != OKX_SUCCESS_CODE || response.data.isEmpty()) {
                FundingRateReading(rate = 0.0, isFallbackZero = true)
            } else {
                val item = response.data.first()
                val parsed = item.fundingRate?.trim()?.toDoubleOrNull()
                if (parsed == null || !parsed.isFinite()) {
                    FundingRateReading(rate = 0.0, isFallbackZero = true)
                } else {
                    val normalized = PitMarketNormalizer.normalizeFunding(
                        periodRate = parsed,
                        fundingTimeMillis = item.fundingTime?.trim()?.toLongOrNull(),
                        nextFundingTimeMillis = item.nextFundingTime?.trim()?.toLongOrNull(),
                        isFallbackZero = false,
                    )
                    FundingRateReading(
                        rate = normalized.periodRate,
                        isFallbackZero = false,
                        settlementIntervalHours = normalized.intervalHours,
                        annualizedRate = normalized.annualizedRate,
                    )
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Throwable) {
            // Coins without perpetual swaps return HTTP 4xx or OKX error codes; degrade gracefully to 0.0.
            FundingRateReading(rate = 0.0, isFallbackZero = true)
        }
    }

    internal suspend fun fetchFearGreedSafely(): FearGreedReading? {
        return try {
            val response = fearGreedApiService.getLatestFearGreed(limit = 1)
            val first = response.data.firstOrNull() ?: return null
            val parsedValue = first.value?.trim()?.toIntOrNull() ?: return null
            // A malformed upstream reading must not leak into the score ring or the
            // AI snapshot; only the documented 0..100 range is meaningful.
            if (parsedValue !in 0..100) return null
            val rawTimestamp = first.timestamp?.trim()?.toLongOrNull()
            val timestampMillis = rawTimestamp?.let { raw ->
                if (raw in 1_000_000_000L..9_999_999_999L) raw * 1_000L else raw
            }?.takeIf { it > 0L }
            FearGreedReading(
                value = parsedValue,
                classification = first.valueClassification,
                timestampMillis = timestampMillis,
            )
        } catch (e: CancellationException) {
            throw e
        } catch (_: Throwable) {
            null
        }
    }

    companion object {
        private const val OKX_SUCCESS_CODE = "0"
        private const val BAR_DAILY = "1Dutc"
        private const val BAR_WEEKLY = "1Wutc"
        private const val DAILY_CANDLE_LIMIT = 250
        private const val WEEKLY_CANDLE_LIMIT = 50
        private const val HISTORY_LOOKUP_WINDOW_MILLIS = 36L * 60L * 60L * 1_000L
        private const val MAX_CONCURRENT_SYMBOL_SCANS = 4
    }
}

/**
 * Resolves account valuation quotes from public spot tickers.
 *
 * `1 USDT = 1 USDT` is the reporting unit identity (not a stablecoin-$1 peg
 * assumption); every other symbol, including USDC/DAI, only gets a quote from
 * its own real `{SYMBOL}-USDT` ticker.
 */
internal fun buildAccountSpotQuotes(
    wanted: Set<String>,
    tickers: List<OkxTickerDto>,
    nowMillis: Long,
): Map<String, SpotPriceQuote> {
    if (wanted.isEmpty()) return emptyMap()
    return buildMap {
        if ("USDT" in wanted) {
            put(
                "USDT",
                SpotPriceQuote(
                    symbol = "USDT",
                    priceUsdt = 1.0,
                    timestampMillis = nowMillis,
                    source = "计价单位：1 USDT = 1 USDT",
                ),
            )
        }
        tickers.forEach { ticker ->
            val instId = ticker.instId.trim().uppercase(Locale.US)
            if (!instId.endsWith("-USDT")) return@forEach
            val symbol = instId.removeSuffix("-USDT")
            if (symbol !in wanted || symbol == "USDT") return@forEach
            val price = ticker.last?.trim()?.toDoubleOrNull()?.takeIf { it.isFinite() && it > 0.0 }
                ?: return@forEach
            // App 2.31: a ticker without a valid exchange timestamp is not a fresh quote.
            // Skipping it leaves the asset UNPRICED instead of stamping it with "now".
            val ts = ticker.ts?.trim()?.toLongOrNull()?.takeIf { it > 0L } ?: return@forEach
            put(
                symbol,
                SpotPriceQuote(
                    symbol = symbol,
                    priceUsdt = price,
                    timestampMillis = ts,
                    source = "OKX 公共现货行情",
                ),
            )
        }
    }
}
