package com.cryptoradar.app.data.remote

import com.cryptoradar.app.BuildConfig
import com.cryptoradar.app.data.local.CryptoRadarSettings
import com.cryptoradar.app.data.local.SettingsRepository
import com.cryptoradar.app.data.local.SettingsSanitizer
import com.cryptoradar.app.data.remote.api.FearGreedApiService
import com.cryptoradar.app.data.remote.api.OkxApiService
import java.io.IOException
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.serialization.json.Json
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Response
import okhttp3.logging.HttpLoggingInterceptor
import retrofit2.Retrofit
import retrofit2.converter.kotlinx.serialization.asConverterFactory

/**
 * Factory and cache for OkHttp 4 + Retrofit 2 clients.
 * Automatically disables HTTP logging in release builds.
 */
object NetworkModule {

    const val FEAR_GREED_BASE_URL: String = "https://api.alternative.me/"

    private val jsonMediaType = "application/json; charset=UTF-8".toMediaType()

    fun createJson(): Json = Json {
        ignoreUnknownKeys = true
        isLenient = true
        coerceInputValues = true
        explicitNulls = false
    }

    fun createLoggingInterceptor(isDebug: Boolean = BuildConfig.DEBUG): HttpLoggingInterceptor {
        return HttpLoggingInterceptor().apply {
            level = if (isDebug) {
                HttpLoggingInterceptor.Level.BODY
            } else {
                HttpLoggingInterceptor.Level.NONE
            }
        }
    }

    /**
     * The bare client owns the shared connection pool and dispatcher. Public OKX
     * traffic derives from it with logging + retry; the optional DeepSeek client
     * derives from the same base *without* inheriting either, so prompts, the API
     * key and paid POST requests can never leak into debug logs or be replayed.
     */
    fun createBaseOkHttpClient(): OkHttpClient {
        return OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(20, TimeUnit.SECONDS)
            .writeTimeout(15, TimeUnit.SECONDS)
            .build()
    }

    fun createOkHttpClient(
        isDebug: Boolean = BuildConfig.DEBUG,
        base: OkHttpClient = createBaseOkHttpClient(),
    ): OkHttpClient {
        return base.newBuilder()
            .addInterceptor(createLoggingInterceptor(isDebug))
            .addInterceptor(RetryInterceptor())
            .build()
    }

    /** DeepSeek: shared pool, 45 s read timeout, no BODY logger, no automatic retry. */
    fun createDeepSeekOkHttpClient(base: OkHttpClient): OkHttpClient {
        return base.newBuilder()
            .readTimeout(45, TimeUnit.SECONDS)
            .build()
    }

    fun createRetrofit(
        baseUrl: String,
        okHttpClient: OkHttpClient,
        json: Json,
    ): Retrofit {
        val normalizedUrl = SettingsSanitizer.toRetrofitBaseUrl(baseUrl)
        return Retrofit.Builder()
            .baseUrl(normalizedUrl)
            .client(okHttpClient)
            .addConverterFactory(json.asConverterFactory(jsonMediaType))
            .build()
    }

    fun createFearGreedApiService(
        okHttpClient: OkHttpClient,
        json: Json,
        baseUrl: String = FEAR_GREED_BASE_URL,
    ): FearGreedApiService {
        return Retrofit.Builder()
            .baseUrl(if (baseUrl.endsWith("/")) baseUrl else "$baseUrl/")
            .client(okHttpClient)
            .addConverterFactory(json.asConverterFactory(jsonMediaType))
            .build()
            .create(FearGreedApiService::class.java)
    }
}

/**
 * Retries transient failures (HTTP 429 / 5xx and connection resets) with exponential backoff.
 * OKX rate-limits `/api/v5/market/candles` to 40 requests / 2s per IP, so a wide watchlist refresh
 * will hit 429 without this.
 */
class RetryInterceptor(
    private val maxAttempts: Int = 3,
    private val initialDelayMillis: Long = 600L,
) : Interceptor {

    override fun intercept(chain: Interceptor.Chain): Response {
        var attempt = 1
        var delayMillis = initialDelayMillis
        while (true) {
            val response = try {
                chain.proceed(chain.request())
            } catch (e: IOException) {
                if (attempt >= maxAttempts) throw e
                sleepQuietly(delayMillis)
                attempt += 1
                delayMillis *= 2
                continue
            }
            if (attempt >= maxAttempts || !response.isRetryable()) return response
            response.close()
            sleepQuietly(delayMillis)
            attempt += 1
            delayMillis *= 2
        }
    }

    private fun Response.isRetryable(): Boolean = code == 429 || code in 500..599

    private fun sleepQuietly(millis: Long) {
        try {
            Thread.sleep(millis)
        } catch (e: InterruptedException) {
            Thread.currentThread().interrupt()
            throw IOException("retry interrupted", e)
        }
    }
}

/**
 * OkHttp interceptor that dynamically rewrites OKX REST requests to the latest
 * DataStore-configured REST Base URL on every request without requiring app restart.
 */
class DynamicBaseUrlInterceptor(
    private val baseUrlProvider: () -> String,
) : Interceptor {

    override fun intercept(chain: Interceptor.Chain): Response {
        val original = chain.request()
        val targetBaseUrl = SettingsSanitizer
            .toRetrofitBaseUrl(baseUrlProvider())
            .toHttpUrlOrNull()
            ?: return chain.proceed(original)

        val originalUrl = original.url
        val apiMarkerIndex = originalUrl.encodedPath.indexOf("/api/v5/")
        val rewrittenUrl = if (apiMarkerIndex >= 0) {
            val relativeApiPath = originalUrl.encodedPath.substring(apiMarkerIndex + 1)
            targetBaseUrl.newBuilder()
                .addEncodedPathSegments(relativeApiPath)
                .encodedQuery(originalUrl.encodedQuery)
                .build()
        } else {
            originalUrl.newBuilder()
                .scheme(targetBaseUrl.scheme)
                .host(targetBaseUrl.host)
                .port(targetBaseUrl.port)
                .build()
        }

        val updatedRequest = original.newBuilder()
            .url(rewrittenUrl)
            .build()
        return chain.proceed(updatedRequest)
    }
}

/**
 * Provides an [OkxApiService] backed by a dynamic [DynamicBaseUrlInterceptor] bound to the latest
 * REST Base URL persisted in DataStore.
 *
 * The cached URL is refreshed by a background collector, and [getService] additionally seeds it
 * synchronously from the caller's settings snapshot so the very first request cannot race ahead of
 * the collector. Both paths read the same DataStore key, so they never disagree in practice.
 */
class OkxApiProvider(
    okHttpClient: OkHttpClient,
    json: Json,
    settingsRepository: SettingsRepository? = null,
) {
    private val latestBaseUrl = AtomicReference(CryptoRadarSettings.DEFAULT_REST_BASE_URL)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val okxHttpClient: OkHttpClient = okHttpClient.newBuilder()
        .apply {
            // Insert dynamic base URL rewriting ahead of logging interceptor so logs show actual target URL.
            interceptors().add(
                0,
                DynamicBaseUrlInterceptor { latestBaseUrl.get() },
            )
        }
        .build()

    private val okxService: OkxApiService = NetworkModule
        .createRetrofit(
            baseUrl = CryptoRadarSettings.DEFAULT_REST_BASE_URL,
            okHttpClient = okxHttpClient,
            json = json,
        )
        .create(OkxApiService::class.java)

    init {
        if (settingsRepository != null) {
            scope.launch {
                settingsRepository.settingsFlow
                    .map { it.restBaseUrl }
                    .distinctUntilChanged()
                    .collect { latestBaseUrl.set(it) }
            }
        }
    }

    fun getService(rawBaseUrl: String): OkxApiService {
        latestBaseUrl.set(SettingsSanitizer.normalizeRestBaseUrl(rawBaseUrl))
        return okxService
    }
}
