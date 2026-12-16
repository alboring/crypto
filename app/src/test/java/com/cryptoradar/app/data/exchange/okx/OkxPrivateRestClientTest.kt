package com.cryptoradar.app.data.exchange.okx

import com.cryptoradar.app.data.exchange.AccountErrorKind
import com.cryptoradar.app.domain.model.ExchangeCredentials
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.runBlocking
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class OkxPrivateRestClientTest {

    private lateinit var server: MockWebServer
    private val now = 1_797_310_841_123L
    private val credentials = ExchangeCredentials("api-key-123", "super-secret-key", "pass-456", "alias")

    @Before
    fun setUp() {
        server = MockWebServer()
        server.start()
    }

    @After
    fun tearDown() {
        server.shutdown()
    }

    private fun client(): OkxPrivateRestClient = OkxPrivateRestClient(
        baseHttpClient = OkHttpClient(),
        clockMillis = { now },
        baseUrl = server.url("/").toString().toHttpUrl(),
        allowedHosts = setOf(server.hostName),
        requireHttps = false,
    )

    @Test
    fun signedGetCarriesOkxHeadersAndNoBody() = runBlocking {
        server.enqueue(MockResponse().setBody("""{"code":"0","msg":"","data":[]}"""))
        val result = client().get("/api/v5/account/balance", credentials)
        assertTrue(result is OkxPrivateResponse.Success)
        val request = server.takeRequest(2, TimeUnit.SECONDS)!!
        assertEquals("GET", request.method)
        assertEquals("/api/v5/account/balance", request.path)
        assertEquals("api-key-123", request.getHeader("OK-ACCESS-KEY"))
        assertEquals("pass-456", request.getHeader("OK-ACCESS-PASSPHRASE"))
        val ts = request.getHeader("OK-ACCESS-TIMESTAMP")!!
        assertEquals(OkxRequestSigner.timestamp(now), ts)
        assertEquals(
            OkxRequestSigner.sign("super-secret-key", ts, "GET", "/api/v5/account/balance"),
            request.getHeader("OK-ACCESS-SIGN"),
        )
        assertEquals(0L, request.bodySize)
    }

    @Test
    fun pathNotInAllowlistAndWriteMethodsNeverReachNetwork() = runBlocking {
        val rest = client()
        val rejected = rest.get("/api/v5/trade/order", credentials)
        assertTrue(rejected is OkxPrivateResponse.Failure)
        assertEquals(AccountErrorKind.PERMISSION, (rejected as OkxPrivateResponse.Failure).kind)
        assertEquals(0, server.requestCount)
        // No write API exists on the client at all; guard also rejects non-GET.
        val check = OkxReadOnlyGuard.check(
            "POST",
            server.url("/api/v5/account/balance"),
            allowedHosts = setOf(server.hostName),
            requireHttps = false,
        )
        assertTrue(check is OkxReadOnlyGuard.Check.Rejected)
    }

    @Test
    fun authRateLimitAndErrorMappingDoNotEchoCredentials() = runBlocking {
        server.enqueue(MockResponse().setResponseCode(401).setBody("error api-key-123 super-secret-key pass-456"))
        val auth = client().get("/api/v5/account/config", credentials) as OkxPrivateResponse.Failure
        assertEquals(AccountErrorKind.AUTH, auth.kind)
        assertFalse(auth.message.contains("api-key-123"))
        assertFalse(auth.message.contains("super-secret-key"))
        assertFalse(auth.message.contains("pass-456"))

        server.enqueue(MockResponse().setResponseCode(429).setBody("{}"))
        val limited = client().get("/api/v5/account/balance", credentials) as OkxPrivateResponse.Failure
        assertEquals(AccountErrorKind.RATE_LIMITED, limited.kind)

        server.enqueue(MockResponse().setBody("""{"code":"50111","msg":"Invalid OK-ACCESS-KEY super-secret-key","data":[]}"""))
        val badKey = client().get("/api/v5/account/config", credentials) as OkxPrivateResponse.Failure
        assertEquals(AccountErrorKind.AUTH, badKey.kind)
        assertTrue(badKey.code == "50111")
        assertFalse(badKey.message.contains("super-secret-key"))
    }

    @Test
    fun missingSuccessCodeOrDataIsAProtocolFailureNotAnEmptyAccount() = runBlocking {
        server.enqueue(MockResponse().setBody("""{"msg":"ok","data":[]}"""))
        val blankCode = client().get("/api/v5/account/balance", credentials) as OkxPrivateResponse.Failure
        assertEquals(AccountErrorKind.PROTOCOL, blankCode.kind)
        assertTrue(blankCode.message.contains("成功码"))

        server.enqueue(MockResponse().setBody("""{"code":"0"}"""))
        val missingData = client().get("/api/v5/asset/balances", credentials) as OkxPrivateResponse.Failure
        assertEquals(AccountErrorKind.PROTOCOL, missingData.kind)
        assertTrue(missingData.message.contains("data"))

        // An explicit empty data array is still a valid funding response (no funding assets).
        server.enqueue(MockResponse().setBody("""{"code":"0","data":[]}"""))
        assertTrue(client().get("/api/v5/asset/balances", credentials) is OkxPrivateResponse.Success)
    }

    @Test
    fun serverTimeUsesAllowlistedPublicEndpointOnly() = runBlocking {
        server.enqueue(MockResponse().setBody("""{"code":"0","data":[{"ts":"1700000000123"}]}"""))
        val ts = client().fetchServerTimeMillis()
        assertEquals(1_700_000_000_123L, ts)
        val request = server.takeRequest(2, TimeUnit.SECONDS)!!
        assertEquals("/api/v5/public/time", request.path)
        assertEquals(null, request.getHeader("OK-ACCESS-KEY"))
    }
}
