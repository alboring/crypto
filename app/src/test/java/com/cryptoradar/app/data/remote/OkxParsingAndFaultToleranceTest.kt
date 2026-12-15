package com.cryptoradar.app.data.remote

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.emptyPreferences
import com.cryptoradar.app.data.local.DataStoreSettingsRepository
import com.cryptoradar.app.data.local.SettingsSanitizer
import com.cryptoradar.app.data.remote.dto.OkxCandleParser
import com.cryptoradar.app.data.repository.CryptoRadarRepository
import com.cryptoradar.app.data.repository.MessageProvider
import com.cryptoradar.app.data.repository.SpotPairValidation
import com.cryptoradar.app.data.repository.SymbolScanOutcome
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.test.runTest
import okhttp3.logging.HttpLoggingInterceptor
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class OkxParsingAndFaultToleranceTest {

    private lateinit var okxServer: MockWebServer
    private lateinit var okxMirrorServer: MockWebServer
    private lateinit var fearGreedServer: MockWebServer

    /** Unit tests have no Android Context; resource ids are enough to assert message plumbing. */
    private val testMessages = MessageProvider { resId, args ->
        if (args.isEmpty()) "res:$resId" else "res:$resId(${args.joinToString()})"
    }

    @Before
    fun setUp() {
        okxServer = MockWebServer()
        okxMirrorServer = MockWebServer()
        fearGreedServer = MockWebServer()
        okxServer.start()
        okxMirrorServer.start()
        fearGreedServer.start()
    }

    @After
    fun tearDown() {
        okxServer.shutdown()
        okxMirrorServer.shutdown()
        fearGreedServer.shutdown()
    }

    @Test
    fun `logging interceptor disables logs in release and enables in debug`() {
        val debugInterceptor = NetworkModule.createLoggingInterceptor(isDebug = true)
        val releaseInterceptor = NetworkModule.createLoggingInterceptor(isDebug = false)

        assertEquals(HttpLoggingInterceptor.Level.BODY, debugInterceptor.level)
        assertEquals(HttpLoggingInterceptor.Level.NONE, releaseInterceptor.level)
    }

    @Test
    fun `OkxCandleParser converts reverse-ordered OKX rows to ascending Double closes`() {
        val rawRows = listOf(
            listOf("1700000300000", "10", "12", "9", "105.5"),
            listOf("1700000100000", "8", "10", "7", "99.25"),
            listOf("1700000200000", "9", "11", "8", "101.0"),
            listOf("bad", "row"), // ignored gracefully
        )

        val parsed = OkxCandleParser.parseAscending(rawRows)

        assertEquals(3, parsed.size)
        assertEquals(1700000100000L, parsed[0].timestampMillis)
        assertEquals(99.25, parsed[0].close, 1e-6)
        assertEquals(1700000200000L, parsed[1].timestampMillis)
        assertEquals(101.0, parsed[1].close, 1e-6)
        assertEquals(1700000300000L, parsed[2].timestampMillis)
        assertEquals(105.5, parsed[2].close, 1e-6)
    }

    @Test
    fun `OkxCandleParser rejects zero fractional and nonfinite timestamps`() {
        val parsed = OkxCandleParser.parseAscending(
            listOf(
                listOf("0", "1", "1", "1", "1"),
                listOf("-1", "1", "1", "1", "1"),
                listOf("1700000000000.5", "1", "1", "1", "1"),
                listOf("NaN", "1", "1", "1", "1"),
                listOf("Infinity", "1", "1", "1", "1"),
            ),
        )

        assertTrue(parsed.isEmpty())
    }

    @Test
    fun `repository handles missing swap funding-rate 400 error, partial SMA under 200 days, and dynamic DataStore baseUrl`() = runTest {
        val dataStore = InMemoryPreferencesDataStore()
        val json = NetworkModule.createJson()
        val settingsRepo = DataStoreSettingsRepository(dataStore = dataStore, json = json)

        // Configure DataStore with dynamic REST base URL pointing to mock okxServer
        settingsRepo.updateRestBaseUrl(okxServer.url("/").toString())
        settingsRepo.updateWssBaseUrl("wss://custom.okx.example/ws/v5/public")
        settingsRepo.updateAlertScoreThreshold(80)
        settingsRepo.updateMonitoredSymbols(listOf("NEWCOIN"))

        val updatedSettings = settingsRepo.currentSettings()
        assertEquals(listOf("NEWCOIN"), updatedSettings.monitoredSymbols)
        assertEquals(80, updatedSettings.alertScoreThreshold)
        assertEquals("wss://custom.okx.example/ws/v5/public", updatedSettings.wssBaseUrl)

        okxServer.dispatcher = createOkxTestDispatcher(
            dailyCount = 30, // < 200 -> partial SMA!
            swapReturnsError = true, // No perpetual contract -> HTTP 400!
        )
        fearGreedServer.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setBody("""{"name":"Fear and Greed Index","data":[{"value":"12","value_classification":"Extreme Fear"}]}"""),
        )

        val okHttpClient = NetworkModule.createOkHttpClient(isDebug = false)
        val okxApiProvider = OkxApiProvider(
            okHttpClient = okHttpClient,
            json = json,
            settingsRepository = settingsRepo,
        )
        val fngService = NetworkModule.createFearGreedApiService(
            okHttpClient = okHttpClient,
            json = json,
            baseUrl = fearGreedServer.url("/").toString(),
        )

        val repo = CryptoRadarRepository(
            settingsRepository = settingsRepo,
            okxApiProvider = okxApiProvider,
            fearGreedApiService = fngService,
            messages = testMessages,
        )

        val outcome = repo.scanSymbol("NEWCOIN")
        assertTrue(outcome is SymbolScanOutcome.Success)
        val result = (outcome as SymbolScanOutcome.Success).result

        assertTrue(result.mayerDimension.isPartialSma)
        assertEquals(30, result.mayerDimension.smaPeriodUsed)
        assertTrue(result.fundingDimension.isFallbackZero)
        assertEquals(0.0, result.fundingDimension.fundingRate, 1e-9)
        assertEquals(0, result.fundingDimension.score)
        assertEquals(12, result.fearGreedDimension.indexValue)
        assertEquals(20, result.fearGreedDimension.score)

        // Now dynamically switch REST Base URL in DataStore and confirm the next call hits okxMirrorServer
        settingsRepo.updateRestBaseUrl(okxMirrorServer.url("/").toString())
        okxMirrorServer.dispatcher = createOkxTestDispatcher(
            dailyCount = 210,
            swapReturnsError = false,
            fundingRate = "-0.0004",
        )
        fearGreedServer.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setBody("""{"name":"Fear and Greed Index","data":[{"value":"10","value_classification":"Extreme Fear"}]}"""),
        )

        val mirrorOutcome = repo.scanSymbol("BTC")
        assertTrue(mirrorOutcome is SymbolScanOutcome.Success)
        val mirrorResult = (mirrorOutcome as SymbolScanOutcome.Success).result

        assertFalse(mirrorResult.mayerDimension.isPartialSma)
        assertEquals(200, mirrorResult.mayerDimension.smaPeriodUsed)
        assertFalse(mirrorResult.fundingDimension.isFallbackZero)
        assertEquals(-0.0004, mirrorResult.fundingDimension.fundingRate, 1e-9)
        assertEquals(25, mirrorResult.fundingDimension.score)
        assertTrue(okxMirrorServer.requestCount >= 3)
    }

    @Test
    fun `fetchHistoricalCloseAt brackets the target with OKX cursor semantics`() = runTest {
        val dataStore = InMemoryPreferencesDataStore()
        val json = NetworkModule.createJson()
        val settingsRepo = DataStoreSettingsRepository(dataStore = dataStore, json = json)
        settingsRepo.updateRestBaseUrl(okxServer.url("/").toString())

        val target = 1_700_000_000_000L
        val window = 36L * 60L * 60L * 1_000L
        okxServer.enqueue(
            MockResponse().setResponseCode(200).setBody(
                """{"code":"0","msg":"","data":[["$target","1","2","0.5","123.45","10","0","0"]]}""",
            ),
        )

        val okHttpClient = NetworkModule.createOkHttpClient(isDebug = false)
        val provider = OkxApiProvider(
            okHttpClient = okHttpClient,
            json = json,
            settingsRepository = settingsRepo,
        )
        val repo = CryptoRadarRepository(
            settingsRepository = settingsRepo,
            okxApiProvider = provider,
            fearGreedApiService = NetworkModule.createFearGreedApiService(
                okHttpClient = okHttpClient,
                json = json,
                baseUrl = okxServer.url("/").toString(),
            ),
            messages = testMessages,
        )

        assertEquals(123.45, repo.fetchHistoricalCloseAt("BTC", target), 1e-9)

        val request = okxServer.takeRequest()
        val url = request.requestUrl!!
        assertTrue(url.encodedPath.startsWith("/api/v5/market/history-candles"))
        assertEquals("BTC-USDT", url.queryParameter("instId"))
        assertEquals((target + window).toString(), url.queryParameter("after"))
        assertEquals((target - window).toString(), url.queryParameter("before"))
    }

    @Test
    fun `validateSpotPair exercises the Retrofit default-arg instruments call and rejects bad pairs`() = runTest {
        val dataStore = InMemoryPreferencesDataStore()
        val json = NetworkModule.createJson()
        val settingsRepo = DataStoreSettingsRepository(dataStore = dataStore, json = json)
        settingsRepo.updateRestBaseUrl(okxServer.url("/").toString())

        okxServer.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val path = request.path.orEmpty()
                return when {
                    path.startsWith("/api/v5/public/instruments") && path.contains("instId=BTC-USDT") ->
                        MockResponse().setResponseCode(200).setBody(
                            """{"code":"0","msg":"","data":[{"instId":"BTC-USDT","instType":"SPOT","baseCcy":"BTC","quoteCcy":"USDT","state":"live"}]}""",
                        )
                    path.startsWith("/api/v5/public/instruments") && path.contains("instId=DELIST-USDT") ->
                        MockResponse().setResponseCode(200).setBody(
                            """{"code":"0","msg":"","data":[{"instId":"DELIST-USDT","instType":"SPOT","baseCcy":"DELIST","quoteCcy":"USDT","state":"suspend"}]}""",
                        )
                    path.startsWith("/api/v5/public/instruments") ->
                        MockResponse().setResponseCode(200).setBody("""{"code":"0","msg":"","data":[]}""")
                    else -> MockResponse().setResponseCode(404)
                }
            }
        }

        val repo = CryptoRadarRepository(
            settingsRepository = settingsRepo,
            okxApiProvider = OkxApiProvider(
                okHttpClient = NetworkModule.createOkHttpClient(isDebug = false),
                json = json,
                settingsRepository = settingsRepo,
            ),
            fearGreedApiService = NetworkModule.createFearGreedApiService(
                okHttpClient = NetworkModule.createOkHttpClient(isDebug = false),
                json = json,
                baseUrl = fearGreedServer.url("/").toString(),
            ),
            messages = testMessages,
        )

        // Default `instType = "SPOT"` must survive Retrofit's dynamic proxy + Kotlin $default bridge.
        assertEquals(SpotPairValidation.Valid("BTC"), repo.validateSpotPair("btc"))
        assertTrue(repo.validateSpotPair("DELIST") is SpotPairValidation.Invalid)
        assertTrue(repo.validateSpotPair("NOPE") is SpotPairValidation.Invalid)
        assertTrue(repo.validateSpotPair("###") is SpotPairValidation.Invalid)

        val request = okxServer.takeRequest()
        assertTrue(request.path!!.contains("instType=SPOT"))
        assertTrue(request.path!!.contains("instId=BTC-USDT"))
    }

    @Test
    fun `settings persist crash threshold and per-symbol bottom alert timestamps`() = runTest {
        val settingsRepo = DataStoreSettingsRepository(InMemoryPreferencesDataStore())

        settingsRepo.updateAlertScoreThreshold(120)
        settingsRepo.updateFlashCrashThresholdPercent(3.7)
        assertEquals(95, settingsRepo.currentSettings().alertScoreThreshold)
        assertEquals(3.7, settingsRepo.currentSettings().flashCrashThresholdPercent, 1e-9)
        assertNull(settingsRepo.lastBottomAlertTimestamp("btc"))

        settingsRepo.recordBottomAlertTimestamp("btc", 1700000000000L)
        assertEquals(1700000000000L, settingsRepo.lastBottomAlertTimestamp("BTC"))
        assertNull(settingsRepo.lastBottomAlertTimestamp("ETH"))
    }

    @Test
    fun `dynamic interceptor switches host for a retained OkxApiService and validates https-wss urls`() = runTest {
        var activeUrl = okxServer.url("/").toString()
        val client = NetworkModule.createOkHttpClient(isDebug = false).newBuilder()
            .apply {
                interceptors().add(0, DynamicBaseUrlInterceptor { activeUrl })
            }
            .build()
        val retainedService = NetworkModule
            .createRetrofit("https://www.okx.com", client, NetworkModule.createJson())
            .create(com.cryptoradar.app.data.remote.api.OkxApiService::class.java)

        okxServer.enqueue(MockResponse().setResponseCode(200).setBody("""{"code":"0","msg":"","data":[]}"""))
        okxMirrorServer.enqueue(MockResponse().setResponseCode(200).setBody("""{"code":"0","msg":"","data":[]}"""))

        retainedService.getFundingRate("BTC-USDT-SWAP")
        assertEquals(1, okxServer.requestCount)
        assertEquals(0, okxMirrorServer.requestCount)

        activeUrl = okxMirrorServer.url("/prefix").toString()
        retainedService.getFundingRate("ETH-USDT-SWAP")
        assertEquals(1, okxMirrorServer.requestCount)
        assertTrue(okxMirrorServer.takeRequest().path!!.startsWith("/prefix/api/v5/public/funding-rate"))

        assertTrue(SettingsSanitizer.isValidRestBaseUrl("https://www.okx.com"))
        assertFalse(SettingsSanitizer.isValidRestBaseUrl("http://www.okx.com"))
        assertTrue(SettingsSanitizer.isValidWssBaseUrl("wss://ws.okx.com:8443/ws/v5/public"))
        assertFalse(SettingsSanitizer.isValidWssBaseUrl("ws://ws.okx.com:8443/ws/v5/public"))
        assertFalse(SettingsSanitizer.isValidRestBaseUrl("https://user:pass@okx.example"))
        assertFalse(SettingsSanitizer.isValidRestBaseUrl("https://okx.example/path?token=secret"))
        assertFalse(SettingsSanitizer.isValidRestBaseUrl("https://okx.example:65536"))
        assertFalse(SettingsSanitizer.isValidWssBaseUrl("wss://okx.example/#fragment"))
        assertFalse(SettingsSanitizer.isValidDeepSeekBaseUrl("https://user@api.example"))
        assertFalse(SettingsSanitizer.isValidDeepSeekBaseUrl("https://api.example:70000"))

        // Persisted endpoints are secure-only; only loopback cleartext is tolerated
        // so JVM MockWebServer tests can exercise the real Retrofit/OkHttp path.
        assertEquals(
            "https://www.okx.com",
            SettingsSanitizer.normalizeRestBaseUrl("http://www.okx.com"),
        )
        assertEquals(
            "http://127.0.0.1:8080",
            SettingsSanitizer.normalizeRestBaseUrl("http://127.0.0.1:8080/"),
        )
        assertEquals(
            "wss://ws.okx.com:8443/ws/v5/public",
            SettingsSanitizer.normalizeWssBaseUrl("ws://ws.okx.com:8443/ws/v5/public"),
        )
        assertEquals(
            "ws://127.0.0.1:8080/ws",
            SettingsSanitizer.normalizeWssBaseUrl("ws://127.0.0.1:8080/ws"),
        )
        // 127.0.0.0/8 must be parsed as four numeric octets; hostnames that merely
        // start with "127." are not loopback and must fall back to the secure default.
        assertEquals(
            "https://www.okx.com",
            SettingsSanitizer.normalizeRestBaseUrl("http://127.evil.com"),
        )
        assertEquals(
            "https://www.okx.com",
            SettingsSanitizer.normalizeRestBaseUrl("http://127.0.0.1.evil.com"),
        )
        assertEquals(
            "https://www.okx.com",
            SettingsSanitizer.normalizeRestBaseUrl("http://127.0.0.300"),
        )
        assertEquals(
            "http://127.1.2.3:9000",
            SettingsSanitizer.normalizeRestBaseUrl("http://127.1.2.3:9000/"),
        )
    }

    private fun createOkxTestDispatcher(
        dailyCount: Int,
        swapReturnsError: Boolean,
        fundingRate: String = "-0.0002",
    ): Dispatcher = object : Dispatcher() {
        override fun dispatch(request: RecordedRequest): MockResponse {
            val path = request.path.orEmpty()
            return when {
                path.startsWith("/api/v5/market/candles") && path.contains("bar=1D") -> {
                    val rows = (dailyCount downTo 1).joinToString(",") { day ->
                        val ts = 1_700_000_000_000L + day * 86_400_000L
                        val close = 100.0 - (dailyCount - day) * 0.5
                        """["$ts","100","105","95","$close"]"""
                    }
                    MockResponse().setResponseCode(200).setBody("""{"code":"0","msg":"","data":[$rows]}""")
                }
                path.startsWith("/api/v5/market/candles") && path.contains("bar=1W") -> {
                    val rows = (20 downTo 1).joinToString(",") { week ->
                        val ts = 1_700_000_000_000L + week * 604_800_000L
                        val close = 100.0 - (20 - week) * 1.2
                        """["$ts","100","105","95","$close"]"""
                    }
                    MockResponse().setResponseCode(200).setBody("""{"code":"0","msg":"","data":[$rows]}""")
                }
                path.startsWith("/api/v5/public/funding-rate") -> {
                    if (swapReturnsError) {
                        MockResponse()
                            .setResponseCode(400)
                            .setBody("""{"code":"51001","data":[],"msg":"Instrument ID doesn't exist."}""")
                    } else {
                        MockResponse()
                            .setResponseCode(200)
                            .setBody("""{"code":"0","msg":"","data":[{"instId":"BTC-USDT-SWAP","fundingRate":"$fundingRate"}]}""")
                    }
                }
                else -> MockResponse().setResponseCode(404)
            }
        }
    }

    private class InMemoryPreferencesDataStore : DataStore<Preferences> {
        private val mutex = Mutex()
        private val state = MutableStateFlow(emptyPreferences())

        override val data: Flow<Preferences> = state.asStateFlow()

        override suspend fun updateData(transform: suspend (t: Preferences) -> Preferences): Preferences {
            return mutex.withLock {
                val updated = transform(state.value)
                state.value = updated
                updated
            }
        }
    }
}
