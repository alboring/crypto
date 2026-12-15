package com.cryptoradar.app.data.exchange.okx

import okhttp3.HttpUrl.Companion.toHttpUrl
import org.junit.Assert.assertTrue
import org.junit.Test

class OkxReadOnlyGuardTest {

    private fun rejected(method: String, url: String, allowTime: Boolean = false): Boolean {
        val result = OkxReadOnlyGuard.check(method, url.toHttpUrl(), allowUnsignedPublicTime = allowTime)
        return result is OkxReadOnlyGuard.Check.Rejected
    }

    @Test
    fun onlyAllowlistedReadOnlyGetsAreAllowed() {
        assertTrue(OkxReadOnlyGuard.check("GET", "https://www.okx.com/api/v5/account/config".toHttpUrl()) is OkxReadOnlyGuard.Check.Allowed)
        assertTrue(OkxReadOnlyGuard.check("GET", "https://www.okx.com/api/v5/account/balance".toHttpUrl()) is OkxReadOnlyGuard.Check.Allowed)
        assertTrue(OkxReadOnlyGuard.check("GET", "https://www.okx.com/api/v5/asset/balances".toHttpUrl()) is OkxReadOnlyGuard.Check.Allowed)
        // Write methods are rejected even on allowlisted paths.
        listOf("POST", "PUT", "DELETE", "PATCH").forEach { method ->
            assertTrue(method, rejected(method, "https://www.okx.com/api/v5/account/balance"))
        }
        // Non-allowlisted paths and hosts are rejected.
        assertTrue(rejected("GET", "https://www.okx.com/api/v5/trade/order"))
        assertTrue(rejected("GET", "https://www.okx.com/api/v5/account/balance?x=1".replace("balance?x=1", "positions")))
        assertTrue(rejected("GET", "https://evil.example.com/api/v5/account/balance"))
        assertTrue(rejected("GET", "http://www.okx.com/api/v5/account/balance"))
        // Public time only when explicitly flagged; still GET only.
        assertTrue(rejected("GET", "https://www.okx.com/api/v5/public/time"))
        assertTrue(OkxReadOnlyGuard.check("GET", "https://www.okx.com/api/v5/public/time".toHttpUrl(), allowUnsignedPublicTime = true) is OkxReadOnlyGuard.Check.Allowed)
        assertTrue(rejected("POST", "https://www.okx.com/api/v5/public/time", allowTime = true))
    }
}
