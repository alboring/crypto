package com.cryptoradar.app.data.remote.api

import com.cryptoradar.app.data.remote.dto.OkxEnvelopeDto
import com.cryptoradar.app.data.remote.dto.OkxFundingRateItemDto
import com.cryptoradar.app.data.remote.dto.OkxInstrumentDto
import com.cryptoradar.app.data.remote.dto.OkxTickerDto
import retrofit2.http.GET
import retrofit2.http.Query

/**
 * Public unauthenticated OKX v5 market & public endpoints.
 */
interface OkxApiService {

    /**
     * Fetches historical candlesticks in reverse chronological order.
     * Example: `/api/v5/market/candles?instId=BTC-USDT&bar=1Dutc&limit=250`
     */
    @GET("api/v5/market/candles")
    suspend fun getCandles(
        @Query("instId") instId: String,
        @Query("bar") bar: String,
        @Query("limit") limit: Int,
    ): OkxEnvelopeDto<List<String>>

    /** Historical candles with OKX cursor timestamps (`after` older, `before` newer). */
    @GET("api/v5/market/history-candles")
    suspend fun getHistoryCandles(
        @Query("instId") instId: String,
        @Query("bar") bar: String,
        @Query("after") after: Long,
        @Query("before") before: Long,
        @Query("limit") limit: Int = 20,
    ): OkxEnvelopeDto<List<String>>

    /**
     * Fetches current perpetual swap funding rate.
     * Example: `/api/v5/public/funding-rate?instId=BTC-USDT-SWAP`
     */
    @GET("api/v5/public/funding-rate")
    suspend fun getFundingRate(
        @Query("instId") instId: String,
    ): OkxEnvelopeDto<OkxFundingRateItemDto>

    /** Public spot tickers: used only to value account holdings, never for signals. */
    @GET("api/v5/market/tickers")
    suspend fun getTickers(
        @Query("instType") instType: String = "SPOT",
    ): OkxEnvelopeDto<OkxTickerDto>

    @GET("api/v5/public/instruments")
    suspend fun getInstruments(
        @Query("instType") instType: String = "SPOT",
        @Query("instId") instId: String,
    ): OkxEnvelopeDto<OkxInstrumentDto>
}
