package com.cryptoradar.app.data.repository

import com.cryptoradar.app.data.exchange.AccountErrorKind
import com.cryptoradar.app.data.exchange.AccountFetchResult
import com.cryptoradar.app.data.exchange.CredentialValidation
import com.cryptoradar.app.data.exchange.ExchangeAdapter
import com.cryptoradar.app.data.secure.CredentialEnvelope
import com.cryptoradar.app.data.secure.CredentialCipher
import com.cryptoradar.app.data.secure.ExchangeCredentialStore
import com.cryptoradar.app.domain.model.AccountConnectionState
import com.cryptoradar.app.domain.model.AccountSection
import com.cryptoradar.app.domain.model.BalanceEntry
import com.cryptoradar.app.domain.model.ExchangeCredentials
import com.cryptoradar.app.domain.model.RawAccountSnapshot
import com.cryptoradar.app.domain.model.SpotPriceQuote
import java.util.Base64
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AccountRepositoryTest {

    /** XOR test cipher; production uses Android Keystore AES-GCM. */
    private class FakeCipher : CredentialCipher {
        override fun encrypt(plain: String): String {
            val iv = ByteArray(12) { 7 }
            val cipher = plain.toByteArray().map { (it.toInt() xor 0x5A).toByte() }.toByteArray()
            return CredentialEnvelope.encode(iv, cipher)
        }
        override fun decrypt(payload: String): String {
            val decoded = CredentialEnvelope.decode(payload)!!
            return decoded.ciphertext.map { (it.toInt() xor 0x5A).toByte() }.toByteArray().decodeToString()
        }
    }

    private class FakeStore : ExchangeCredentialStore {
        var credentials: ExchangeCredentials? = null
        var saveCount = 0
        var clearCount = 0
        private val flow = MutableStateFlow(false)
        override val hasStoredCredentials: Flow<Boolean> = flow
        override suspend fun save(credentials: ExchangeCredentials) {
            this.credentials = credentials
            saveCount++
            flow.value = true
        }
        override suspend fun load(): ExchangeCredentials? = credentials
        override suspend fun clear() {
            credentials = null
            clearCount++
            flow.value = false
        }
    }

    private class FakeAdapter : ExchangeAdapter {
        var validation: CredentialValidation = CredentialValidation.Valid("1", "read_only")
        var trading: AccountFetchResult = AccountFetchResult.Success(
            RawAccountSnapshot(
                entries = listOf(BalanceEntry("BTC", AccountSection.TRADING, 0.01)),
                sourceTimeMillis = 100L,
            ),
        )
        var funding: AccountFetchResult = AccountFetchResult.Success(
            RawAccountSnapshot(
                entries = listOf(BalanceEntry("BTC", AccountSection.FUNDING, 0.02)),
                sourceTimeMillis = 200L,
            ),
        )
        var wsState: ((Boolean) -> Unit)? = null
        var wsEvents: (() -> Unit)? = null
        var wsConnections = 0
        var disconnects = 0
        var calls = 0
        var tradingGate: CompletableDeferred<Unit>? = null

        override suspend fun validateReadOnlyCredentials(credentials: ExchangeCredentials): CredentialValidation = validation
        override suspend fun fetchAccountBalances(credentials: ExchangeCredentials): AccountFetchResult {
            calls++
            tradingGate?.await()
            return trading
        }
        override suspend fun fetchFundingBalances(credentials: ExchangeCredentials): AccountFetchResult = funding
        override fun connectBalanceStream(
            credentials: ExchangeCredentials,
            onEvent: () -> Unit,
            onState: (Boolean) -> Unit,
        ) {
            wsConnections++
            wsState = onState
            wsEvents = onEvent
        }
        override fun disconnect() {
            disconnects++
        }
        override suspend fun syncServerTime(): Long = 500L
    }

    private class Harness(
        val repo: AccountRepository,
        val store: FakeStore,
        val adapter: FakeAdapter,
        val scope: CoroutineScope,
        val quotes: MutableMap<String, SpotPriceQuote>,
    )

    private fun harness(
        now: Long = 1_000_000L,
        stored: ExchangeCredentials? = null,
        configure: FakeAdapter.() -> Unit = {},
    ): Harness {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val store = FakeStore().apply { credentials = stored }
        val adapter = FakeAdapter().apply(configure)
        val quotes = mutableMapOf<String, SpotPriceQuote>()
        val repo = AccountRepository(
            credentialStore = store,
            adapter = adapter,
            quoteFetcher = { assets ->
                assets.associateWith { SpotPriceQuote(it, 1.0, now, "test") }
            },
            clockMillis = { now },
            scope = scope,
        )
        return Harness(repo, store, adapter, scope, quotes)
    }

    @After
    fun tearDown() {
        // Scopes created by tests are cancelled inside each test.
    }

    @Test
    fun tradingAndFundingAreMergedAndDisconnectClearsLiveStateAndCredentials() = runBlocking {
        val h = harness()
        try {
            val outcome = h.repo.connect("key", "secret", "pass", "alias")
            assertEquals(AccountConnectOutcome.Connected, outcome)
            assertEquals(1, h.store.saveCount)
            assertEquals("alias", h.store.credentials!!.alias)
            assertEquals(AccountConnectionState.CONNECTED_REST, h.repo.state.value.connectionState)
            assertNotNull(h.repo.state.value.lastSuccessAtMillis)
            val raw = h.repo.rawSnapshot.value!!
            assertEquals(2, raw.entries.size)
            assertTrue(raw.balancesComplete)
            runBlocking { h.repo.disconnectAndDelete() }
            assertNull(h.repo.rawSnapshot.value)
            assertNull(h.repo.quotes.value["BTC"])
            assertNull(h.store.credentials)
            assertEquals(1, h.store.clearCount)
            assertEquals(AccountConnectionState.NOT_CONFIGURED, h.repo.state.value.connectionState)
            assertFalse(h.repo.state.value.hasCredentials)
            assertTrue(h.adapter.disconnects >= 1)
        } finally {
            h.scope.cancel()
        }
    }

    @Test
    fun nonReadOnlyPermissionIsRejectedAndCredentialsAreNotSaved() = runBlocking {
        val h = harness()
        h.adapter.validation = CredentialValidation.Rejected("该 API Key 不是严格只读权限，已拒绝连接；请仅勾选读取权限")
        try {
            val outcome = h.repo.connect("key", "secret", "pass", "alias")
            assertTrue(outcome is AccountConnectOutcome.Failure)
            assertEquals(0, h.store.saveCount)
            assertNull(h.store.credentials)
            assertEquals(AccountConnectionState.AUTH_ERROR, h.repo.state.value.connectionState)
            assertNull(h.repo.rawSnapshot.value)
            assertTrue(h.repo.state.value.lastError!!.contains("只读"))
        } finally {
            h.scope.cancel()
        }
    }

    @Test
    fun fetchFailureNeverZerosOrReplacesLastValidSnapshot() = runBlocking {
        val h = harness()
        try {
            assertTrue(h.repo.connect("key", "secret", "pass", "alias") is AccountConnectOutcome.Connected)
            val before = h.repo.rawSnapshot.value!!
            h.adapter.trading = AccountFetchResult.Failure(AccountErrorKind.NETWORK, "账户接口网络请求失败")
            assertEquals(false, h.repo.refresh())
            assertEquals(before, h.repo.rawSnapshot.value)
            assertNotNull(h.repo.rawSnapshot.value)
            // Auth failure flips state but does not wipe the last valid snapshot.
            h.adapter.trading = AccountFetchResult.Failure(AccountErrorKind.AUTH, "认证失败")
            assertEquals(false, h.repo.refresh())
            assertEquals(AccountConnectionState.AUTH_ERROR, h.repo.state.value.connectionState)
            assertNotNull(h.repo.rawSnapshot.value)
        } finally {
            h.scope.cancel()
        }
    }

    @Test
    fun fundingFailureMarksSnapshotIncompleteInsteadOfPretendingComplete() = runBlocking {
        val h = harness()
        h.adapter.funding = AccountFetchResult.Failure(AccountErrorKind.NETWORK, "资金账户失败")
        try {
            assertTrue(h.repo.connect("key", "secret", "pass", "alias") is AccountConnectOutcome.Connected)
            val raw = h.repo.rawSnapshot.value!!
            assertFalse(raw.balancesComplete)
            assertEquals(1, raw.entries.size)
            assertTrue(h.repo.state.value.lastError!!.contains("资金账户"))
        } finally {
            h.scope.cancel()
        }
    }

    @Test
    fun rateLimitedMappingAndFreshnessBoundaries() = runBlocking {
        val h = harness(now = 100_000L)
        try {
            assertEquals(0L, h.repo.freshness(100_000L).let { 0L }) // OFFLINE before connect
            assertEquals(com.cryptoradar.app.domain.model.AccountFreshness.OFFLINE, h.repo.freshness(100_000L))
            assertTrue(h.repo.connect("key", "secret", "pass", "alias") is AccountConnectOutcome.Connected)
            assertEquals(com.cryptoradar.app.domain.model.AccountFreshness.LIVE, h.repo.freshness(100_000L))
            assertEquals(com.cryptoradar.app.domain.model.AccountFreshness.LIVE, h.repo.freshness(130_000L))
            assertEquals(com.cryptoradar.app.domain.model.AccountFreshness.DELAYED, h.repo.freshness(130_001L))
            assertEquals(com.cryptoradar.app.domain.model.AccountFreshness.DELAYED, h.repo.freshness(220_000L))
            assertEquals(com.cryptoradar.app.domain.model.AccountFreshness.STALE, h.repo.freshness(220_001L))
            assertEquals(AccountConnectionState.STALE, h.repo.effectiveConnectionState(220_001L))
            h.adapter.trading = AccountFetchResult.Failure(AccountErrorKind.RATE_LIMITED, "请求过于频繁，请稍后再试")
            h.repo.refresh()
            assertEquals(AccountConnectionState.RATE_LIMITED, h.repo.state.value.connectionState)
        } finally {
            h.scope.cancel()
        }
    }

    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    @Test
    fun wsEventTriggersRestResyncAndReconnectRefetchesFullSnapshotFirst() = runTest {
        val adapter = FakeAdapter()
        val store = FakeStore()
        val repo = AccountRepository(
            credentialStore = store,
            adapter = adapter,
            quoteFetcher = { emptyMap() },
            clockMillis = { 100_000L },
            scope = backgroundScope,
        )
        runCurrent()
        assertTrue(repo.connect("key", "secret", "pass", "alias") is AccountConnectOutcome.Connected)
        runCurrent()
        val callsAfterConnect = adapter.calls
        val wsAfterConnect = adapter.wsConnections
        repo.setForeground(true)
        runCurrent()
        assertTrue("foreground connect starts the private stream", adapter.wsConnections > wsAfterConnect)
        val wsConnectionsStarted = adapter.wsConnections
        val callsBeforeEvent = adapter.calls
        adapter.wsState!!(true)
        assertEquals(AccountConnectionState.CONNECTED_LIVE, repo.state.value.connectionState)
        // A WS balance event must be followed by a REST full resync (debounced).
        adapter.wsEvents!!()
        advanceTimeBy(1_600L)
        runCurrent()
        assertTrue("WS event triggers REST snapshot", adapter.calls > callsBeforeEvent)
        // Drop: reconnect must fetch REST first and then resume the stream.
        val callsBeforeDrop = adapter.calls
        adapter.wsState!!(false)
        assertEquals(AccountConnectionState.CONNECTED_REST, repo.state.value.connectionState)
        advanceTimeBy(5_100L)
        runCurrent()
        assertTrue("reconnect performs REST full snapshot", adapter.calls > callsBeforeDrop)
        assertTrue("reconnect reopens the private stream", adapter.wsConnections > wsConnectionsStarted)
        repo.setForeground(false)
        runCurrent()
        assertTrue(callsAfterConnect > 0)
    }

    @Test
    fun transientValidationFailureOnStoredCredentialsDoesNotLockAuthAndCanRetry() = runBlocking {
        val stored = ExchangeCredentials("key", "secret", "pass", "alias")
        val h = harness(
            stored = stored,
            configure = {
                validation = CredentialValidation.Rejected("网络请求失败，无法验证只读权限", AccountErrorKind.NETWORK)
            },
        )
        try {
            // Offline launch: stored credentials stay, auth is NOT permanently blocked.
            assertTrue(h.repo.state.value.hasCredentials)
            assertEquals(AccountConnectionState.DISCONNECTED, h.repo.state.value.connectionState)
            assertTrue(h.repo.state.value.lastError!!.contains("网络"))
            assertEquals(0, h.store.clearCount)
            assertNotNull(h.store.credentials)

            // Once the network recovers, a manual refresh re-validates and connects.
            h.adapter.validation = CredentialValidation.Valid("1", "read_only")
            assertTrue(h.repo.refresh())
            assertEquals(AccountConnectionState.CONNECTED_REST, h.repo.state.value.connectionState)
            assertTrue(h.repo.state.value.hasCredentials)
            assertNotNull(h.repo.rawSnapshot.value)
        } finally {
            h.scope.cancel()
        }
    }

    @Test
    fun transientFailureWhileAddingKeyIsNotLabeledAuthErrorAndSavesNothing() = runBlocking {
        val h = harness(
            configure = {
                validation = CredentialValidation.Rejected("请求过于频繁，请稍后再试", AccountErrorKind.RATE_LIMITED)
            },
        )
        try {
            val outcome = h.repo.connect("key", "secret", "pass", "alias")
            assertTrue(outcome is AccountConnectOutcome.Failure)
            assertEquals(0, h.store.saveCount)
            assertNull(h.store.credentials)
            assertEquals(AccountConnectionState.RATE_LIMITED, h.repo.state.value.connectionState)
            assertFalse(h.repo.state.value.hasCredentials)
        } finally {
            h.scope.cancel()
        }
    }

    @Test
    fun inFlightRefreshCannotResurrectStateAfterDisconnect() = runBlocking {
        val h = harness()
        try {
            assertTrue(h.repo.connect("key", "secret", "pass", "alias") is AccountConnectOutcome.Connected)
            val gate = CompletableDeferred<Unit>()
            h.adapter.tradingGate = gate
            val callsBefore = h.adapter.calls
            val pending = launch(Dispatchers.Default) { h.repo.refresh() }
            withTimeout(3_000L) {
                while (h.adapter.calls == callsBefore) delay(5L)
            }
            h.repo.disconnectAndDelete()
            gate.complete(Unit)
            pending.join()
            assertNull(h.repo.rawSnapshot.value)
            assertNull(h.store.credentials)
            assertFalse(h.repo.state.value.hasCredentials)
            assertEquals(AccountConnectionState.NOT_CONFIGURED, h.repo.state.value.connectionState)
        } finally {
            h.scope.cancel()
        }
    }
}
