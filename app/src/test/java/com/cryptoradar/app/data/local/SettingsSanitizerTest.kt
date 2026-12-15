package com.cryptoradar.app.data.local

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SettingsSanitizerTest {

    @Test
    fun `plain tickers pass through unchanged`() {
        assertEquals("BTC", SettingsSanitizer.normalizeUserSymbolInput("btc"))
        assertEquals("ETH", SettingsSanitizer.normalizeUserSymbolInput("  eth  "))
        assertEquals("SOL", SettingsSanitizer.normalizeUserSymbolInput("Sol"))
    }

    @Test
    fun `pair notations are reduced to the base asset`() {
        assertEquals("BTC", SettingsSanitizer.normalizeUserSymbolInput("BTC-USDT"))
        assertEquals("BTC", SettingsSanitizer.normalizeUserSymbolInput("BTC-USDT-SWAP"))
        assertEquals("BTC", SettingsSanitizer.normalizeUserSymbolInput("BTC/USDT"))
        assertEquals("BTC", SettingsSanitizer.normalizeUserSymbolInput("BTC_USDT"))
    }

    @Test
    fun `a pasted pair without a separator is not treated as an opaque ticker`() {
        // Without this the watchlist would hold "BTCUSDT" and every later request would ask
        // OKX for the non-existent "BTCUSDT-USDT".
        assertEquals("BTC", SettingsSanitizer.normalizeUserSymbolInput("BTCUSDT"))
        assertEquals("DOGE", SettingsSanitizer.normalizeUserSymbolInput("dogeusdt"))
    }

    @Test
    fun `the quote currency itself is never a monitored base asset`() {
        assertEquals("", SettingsSanitizer.normalizeUserSymbolInput("USDT"))
        assertEquals("", SettingsSanitizer.normalizeUserSymbolInput("usdt-usdt"))
    }

    @Test
    fun `invalid input stays invalid`() {
        assertEquals("", SettingsSanitizer.normalizeUserSymbolInput(""))
        assertEquals("", SettingsSanitizer.normalizeUserSymbolInput("   "))
        assertEquals("", SettingsSanitizer.normalizeUserSymbolInput("BTC-USDC"))
        assertEquals("", SettingsSanitizer.normalizeUserSymbolInput("BT C"))
        assertEquals("", SettingsSanitizer.normalizeUserSymbolInput("BTC-USDT-PERP"))
    }

    @Test
    fun `exchange payloads are never rewritten by the input normalizer`() {
        // normalizeSymbol must stay untouched: it is used to parse OKX instId values.
        assertEquals("BTCUSDT", SettingsSanitizer.normalizeSymbol("BTCUSDT"))
        assertEquals("BTC", SettingsSanitizer.normalizeSymbol("BTC-USDT"))
    }

    @Test
    fun `background interval snaps to the five minute grid and stays in range`() {
        assertEquals(15, SettingsSanitizer.clampBackgroundScanIntervalMinutes(1))
        assertEquals(15, SettingsSanitizer.clampBackgroundScanIntervalMinutes(19))
        assertEquals(20, SettingsSanitizer.clampBackgroundScanIntervalMinutes(20))
        assertEquals(55, SettingsSanitizer.clampBackgroundScanIntervalMinutes(59))
        assertEquals(60, SettingsSanitizer.clampBackgroundScanIntervalMinutes(60))
        assertEquals(60, SettingsSanitizer.clampBackgroundScanIntervalMinutes(999))
        assertEquals(15, SettingsSanitizer.clampBackgroundScanIntervalMinutes(Int.MIN_VALUE))
    }

    @Test
    fun `the deepseek key can never smuggle a header break`() {
        val injected = "sk-abc\r\nX-Evil: 1"
        val normalized = SettingsSanitizer.normalizeDeepSeekApiKey(injected)

        assertEquals("sk-abcX-Evil:1", normalized)
        assertFalse(normalized.contains('\n'))
        assertFalse(normalized.contains('\r'))
        assertFalse(normalized.contains(' '))
        // Surrounding whitespace from a paste is stripped, not preserved.
        assertEquals("sk-abc", SettingsSanitizer.normalizeDeepSeekApiKey("  sk-abc  "))
        assertEquals("", SettingsSanitizer.normalizeDeepSeekApiKey(null))
        assertEquals("", SettingsSanitizer.normalizeDeepSeekApiKey("   "))
    }

    @Test
    fun `only secure endpoints are persisted`() {
        assertTrue(SettingsSanitizer.isValidRestBaseUrl("https://www.okx.com"))
        assertFalse(SettingsSanitizer.isValidRestBaseUrl("http://www.okx.com"))
        assertFalse(SettingsSanitizer.isValidRestBaseUrl("https://user:pw@www.okx.com"))
        assertFalse(SettingsSanitizer.isValidRestBaseUrl("https://www.okx.com?x=1"))
        assertFalse(SettingsSanitizer.isValidRestBaseUrl("https://www.okx.com#f"))
        assertFalse(SettingsSanitizer.isValidRestBaseUrl(""))

        // The cleartext exception is loopback only, and a lookalike host is not loopback.
        assertTrue(SettingsSanitizer.isValidRestBaseUrl("http://127.0.0.1:8080", allowLoopbackCleartext = true))
        assertFalse(SettingsSanitizer.isValidRestBaseUrl("http://127.evil.com", allowLoopbackCleartext = true))
        assertFalse(SettingsSanitizer.isValidRestBaseUrl("http://127.0.0.1:8080"))
    }

    @Test
    fun `hold risk inputs reject non finite and out of range values`() {
        assertNull(SettingsSanitizer.normalizePositionPercent(Double.NaN))
        assertNull(SettingsSanitizer.normalizePositionPercent(null))
        assertEquals(0.0, SettingsSanitizer.normalizePositionPercent(-5.0))
        assertEquals(100.0, SettingsSanitizer.normalizePositionPercent(180.0))
        assertNull(SettingsSanitizer.normalizeAverageCostUsdt(-1.0))
        assertNull(SettingsSanitizer.normalizeBudgetUsdt(0.0))
        assertEquals(0.0, SettingsSanitizer.normalizePositionUsdt(0.0))
    }

    @Test
    fun `the watchlist can never grow past the request budget`() {
        val oversized = (1..40).map { "S$it" }

        val normalized = SettingsSanitizer.normalizeSymbols(oversized)

        assertEquals(CryptoRadarSettings.MAX_MONITORED_SYMBOLS, normalized.size)
        assertEquals("S1", normalized.first())
        // Duplicates and invalid entries are dropped before the cap is applied.
        assertEquals(
            listOf("BTC", "ETH"),
            SettingsSanitizer.normalizeSymbols(listOf("BTC", "btc", "ETH", "", "???")),
        )
    }

    @Test
    fun `s1 target vol ceiling only accepts the supported options`() {
        assertEquals(0.40, SettingsSanitizer.normalizeS1TargetVolCeiling(null), 1e-12)
        assertEquals(0.40, SettingsSanitizer.normalizeS1TargetVolCeiling(Double.NaN), 1e-12)
        assertEquals(0.10, SettingsSanitizer.normalizeS1TargetVolCeiling(0.09), 1e-12)
        assertEquals(0.30, SettingsSanitizer.normalizeS1TargetVolCeiling(0.30), 1e-12)
        assertEquals(0.60, SettingsSanitizer.normalizeS1TargetVolCeiling(0.99), 1e-12)
    }

    @Test
    fun `s1 persisted states are keyed by normalized symbol and drop empty rows`() {
        val normalized = SettingsSanitizer.normalizeS1States(
            mapOf(
                "btc-usdt" to com.cryptoradar.app.domain.model.S1PlusPersistedState(
                    lastTrendUp = true,
                    tailBrakeUntilMillis = 1234L,
                ),
                "???" to com.cryptoradar.app.domain.model.S1PlusPersistedState(lastTrendUp = false),
                "ETH" to com.cryptoradar.app.domain.model.S1PlusPersistedState(),
            ),
        )
        assertEquals(setOf("BTC"), normalized.keys)
        assertEquals(true, normalized.getValue("BTC").lastTrendUp)
        assertEquals(1234L, normalized.getValue("BTC").tailBrakeUntilMillis)
    }
}
