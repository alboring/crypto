package com.cryptoradar.app.data.exchange.okx

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test

class OkxRequestSignerTest {

    @Test
    fun timestampIsUtcIso8601WithMilliseconds() {
        assertEquals("2026-12-15T05:00:41.123Z", OkxRequestSigner.timestamp(1797310841123L))
        assertEquals("1970-01-01T00:00:00.000Z", OkxRequestSigner.timestamp(0L))
    }

    @Test
    fun signatureMatchesHmacSha256Base64AndIncludesQueryPath() {
        val secret = "test-secret"
        val ts = "2026-12-15T07:40:41.123Z"
        val sign = OkxRequestSigner.sign(secret, ts, "GET", "/api/v5/account/balance")
        // Base64 is 32-byte HMAC => 44 characters ending with '='.
        assertEquals(44, sign.length)
        val withQuery = OkxRequestSigner.sign(secret, ts, "GET", "/api/v5/account/balance?ccy=BTC")
        assertNotEquals(sign, withQuery)
        val lowerMethod = OkxRequestSigner.sign(secret, ts, "get", "/api/v5/account/balance")
        assertEquals(sign, lowerMethod)
        val changedSecret = OkxRequestSigner.sign("other", ts, "GET", "/api/v5/account/balance")
        assertNotEquals(sign, changedSecret)
    }

    @Test
    fun wsLoginUsesGetAndSelfVerifyPath() {
        assertEquals(
            OkxRequestSigner.sign("s", "t", "GET", "/users/self/verify", ""),
            OkxRequestSigner.signWsLogin("s", "t"),
        )
    }
}
