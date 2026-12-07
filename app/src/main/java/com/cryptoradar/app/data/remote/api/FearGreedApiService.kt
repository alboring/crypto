package com.cryptoradar.app.data.remote.api

import com.cryptoradar.app.data.remote.dto.FearGreedResponseDto
import retrofit2.http.GET
import retrofit2.http.Query

/**
 * Alternative.me public Fear & Greed Index endpoint (no API key required).
 */
interface FearGreedApiService {

    @GET("fng/")
    suspend fun getLatestFearGreed(
        @Query("limit") limit: Int = 1,
    ): FearGreedResponseDto
}
