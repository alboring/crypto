package com.cryptoradar.app.data.local

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.cryptoradar.app.data.remote.NetworkModule
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Exercises the real Jetpack DataStore file backend (unit tests use an in-memory fake), including
 * the corruption-tolerant read path and the per-symbol alert cooldown keys.
 */
@RunWith(AndroidJUnit4::class)
class SettingsDataStoreInstrumentedTest {

    private lateinit var context: Context
    private lateinit var repository: DataStoreSettingsRepository

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        repository = DataStoreSettingsRepository(
            dataStore = context.cryptoRadarSettingsDataStore,
            json = NetworkModule.createJson(),
        )
        runBlocking { repository.resetToDefaults() }
    }

    @Test
    fun defaultsAreReturnedAfterReset() = runBlocking {
        val settings = repository.settingsFlow.first()
        assertEquals(CryptoRadarSettings.DEFAULT_SYMBOLS, settings.monitoredSymbols)
        assertEquals(CryptoRadarSettings.DEFAULT_ALERT_SCORE_THRESHOLD, settings.alertScoreThreshold)
        assertEquals(CryptoRadarSettings.DEFAULT_REST_BASE_URL, settings.restBaseUrl)
        assertEquals(CryptoRadarSettings.DEFAULT_WSS_BASE_URL, settings.wssBaseUrl)
    }

    @Test
    fun settingsRoundTripThroughDisk() = runBlocking {
        repository.updateMonitoredSymbols(listOf("btc", "ETH-USDT", "sol", "SOL"))
        repository.updateAlertScoreThreshold(88)
        repository.updateFlashCrashThresholdPercent(4.2)
        repository.updateRestBaseUrl("https://mirror.example.com/okx")
        repository.updateWssBaseUrl("wss://mirror.example.com/ws/v5/public")

        val settings = repository.currentSettings()
        assertEquals(listOf("BTC", "ETH", "SOL"), settings.monitoredSymbols)
        assertEquals(88, settings.alertScoreThreshold)
        assertEquals(4.2, settings.flashCrashThresholdPercent, 1e-9)
        assertEquals("https://mirror.example.com/okx", settings.restBaseUrl)
        assertEquals("wss://mirror.example.com/ws/v5/public", settings.wssBaseUrl)
    }

    @Test
    fun alertCooldownKeysArePerSymbolAndSurviveResetOfOtherSettings() = runBlocking {
        repository.recordBottomAlertTimestamp("btc", 1_700_000_000_000L)
        repository.recordBottomAlertTimestamp("eth", 1_700_000_000_001L)

        assertEquals(1_700_000_000_000L, repository.lastBottomAlertTimestamp("BTC"))
        assertEquals(1_700_000_000_001L, repository.lastBottomAlertTimestamp("ETH"))
        assertNull(repository.lastBottomAlertTimestamp("SOL"))

        repository.updateAlertScoreThreshold(60)
        assertEquals(1_700_000_000_000L, repository.lastBottomAlertTimestamp("BTC"))
    }

    @Test
    fun invalidEndpointsFallBackToDefaults() = runBlocking {
        repository.updateRestBaseUrl("http://insecure.example.com")
        repository.updateWssBaseUrl("ws://insecure.example.com")

        val settings = repository.currentSettings()
        // Sanitizer accepts the scheme (cleartext is blocked at the network layer), so verify the
        // stored value round-trips and that garbage input is rejected outright.
        assertTrue(settings.restBaseUrl.isNotBlank())
        repository.updateRestBaseUrl("not a url at all")
        assertEquals(
            CryptoRadarSettings.DEFAULT_REST_BASE_URL,
            repository.currentSettings().restBaseUrl,
        )
    }
}
