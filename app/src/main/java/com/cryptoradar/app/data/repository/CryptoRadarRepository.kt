package com.cryptoradar.app.data.repository

import com.cryptoradar.app.R
import com.cryptoradar.app.data.local.CryptoRadarSettings
import com.cryptoradar.app.data.local.SettingsRepository
import com.cryptoradar.app.data.local.SettingsSanitizer
import com.cryptoradar.app.data.remote.OkxApiProvider
import com.cryptoradar.app.data.remote.api.FearGreedApiService
import com.cryptoradar.app.data.remote.api.OkxApiService
import com.cryptoradar.app.data.remote.dto.OkxCandleParser
import com.cryptoradar.app.domain.engine.BottomScoreCalculator
import com.cryptoradar.app.domain.engine.TopScoreCalculator
import com.cryptoradar.app.domain.model.BottomScoreResult
import com.cryptoradar.app.domain.model.CandlePoint
import com.cryptoradar.app.domain.model.TopScoreResult
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import java.io.IOException
import kotlin.math.abs

data class FearGreedReading(
    val value: Int,
    val classification: String?,
)

data class FundingRateReading(
    val rate: Double,
    val isFallbackZero: Boolean,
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
            fearGreed = fearGreed,
        )
    }

    suspend fun fetchHistoricalCloseAt(rawSymbol: String, targetTimestampMillis: Long): Double {
        val symbol = SettingsSanitizer.normalizeSymbol(rawSymbol)
        require(symbol.isNotBlank()) { "无效交易对" }
        val settings = settingsRepository.currentSettings()
        val response = okxApiProvider.getService(settings.restBaseUrl).getHistoryCandles(
            instId = "$symbol-USDT",
            bar = BAR_DAILY,
            after = targetTimestampMillis - HISTORY_LOOKUP_WINDOW_MILLIS,
            before = targetTimestampMillis + HISTORY_LOOKUP_WINDOW_MILLIS,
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
                else -> SpotPairValidation.Valid(symbol)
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

                val dailyCandles = dailyDeferred.await()
                if (dailyCandles.isEmpty()) {
                    return@coroutineScope SymbolScanOutcome.Failure(
                        symbol = symbol,
                        message = messages.get(R.string.error_no_daily_candles, spotInstId),
                    )
                }

                val weeklyCandles = weeklyDeferred.await()
                val funding = fundingDeferred.await()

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
                val parsed = response.data.first().fundingRate?.trim()?.toDoubleOrNull()
                if (parsed == null || !parsed.isFinite()) {
                    FundingRateReading(rate = 0.0, isFallbackZero = true)
                } else {
                    FundingRateReading(rate = parsed, isFallbackZero = false)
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
            FearGreedReading(
                value = parsedValue,
                classification = first.valueClassification,
            )
        } catch (e: CancellationException) {
            throw e
        } catch (_: Throwable) {
            null
        }
    }

    companion object {
        private const val OKX_SUCCESS_CODE = "0"
        private const val BAR_DAILY = "1D"
        private const val BAR_WEEKLY = "1W"
        private const val DAILY_CANDLE_LIMIT = 250
        private const val WEEKLY_CANDLE_LIMIT = 50
        private const val HISTORY_LOOKUP_WINDOW_MILLIS = 36L * 60L * 60L * 1_000L
        private const val MAX_CONCURRENT_SYMBOL_SCANS = 4
    }
}
