package com.cryptoradar.app.data.repository

import com.cryptoradar.app.data.exchange.AccountErrorKind
import com.cryptoradar.app.data.exchange.AccountFetchResult
import com.cryptoradar.app.data.exchange.CredentialValidation
import com.cryptoradar.app.data.exchange.ExchangeAdapter
import com.cryptoradar.app.data.secure.ExchangeCredentialStore
import com.cryptoradar.app.domain.model.AccountConnectionState
import com.cryptoradar.app.domain.model.AccountFreshness
import com.cryptoradar.app.domain.model.ExchangeCredentials
import com.cryptoradar.app.domain.model.RawAccountSnapshot
import com.cryptoradar.app.domain.model.SpotPriceQuote
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

data class AccountRepositoryState(
    val connectionState: AccountConnectionState = AccountConnectionState.NOT_CONFIGURED,
    val alias: String = "",
    val hasCredentials: Boolean = false,
    val lastError: String? = null,
    val lastSuccessAtMillis: Long? = null,
    val wsConnected: Boolean = false,
    val refreshing: Boolean = false,
)

sealed interface AccountConnectOutcome {
    data object Connected : AccountConnectOutcome
    data class Failure(val message: String) : AccountConnectOutcome
}

/**
 * App 2.3 read-only account coordinator.
 *
 * REST full snapshot first, then private WS notifications; every WS event triggers
 * a REST full resync (debounced); reconnect always performs a REST full snapshot
 * before resuming the stream. Failures never zero balances; disconnect wipes live
 * in-memory account state and (when requested) deletes stored credentials.
 */
class AccountRepository(
    private val credentialStore: ExchangeCredentialStore,
    private val adapter: ExchangeAdapter,
    private val quoteFetcher: suspend (Collection<String>) -> Map<String, SpotPriceQuote>,
    private val clockMillis: () -> Long = { System.currentTimeMillis() },
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO),
) {
    private val _state = MutableStateFlow(AccountRepositoryState())
    val state: StateFlow<AccountRepositoryState> = _state.asStateFlow()

    private val _rawSnapshot = MutableStateFlow<RawAccountSnapshot?>(null)
    val rawSnapshot: StateFlow<RawAccountSnapshot?> = _rawSnapshot.asStateFlow()

    private val _quotes = MutableStateFlow<Map<String, SpotPriceQuote>>(emptyMap())
    val quotes: StateFlow<Map<String, SpotPriceQuote>> = _quotes.asStateFlow()

    @Volatile
    private var credentials: ExchangeCredentials? = null
    @Volatile
    private var foreground = false
    /** Generation whose refresh currently holds the single in-flight slot (-1 = none). */
    @Volatile
    private var refreshInFlightGeneration = -1L
    /** Bumped on every connect/disconnect; stale in-flight snapshots must not commit. */
    @Volatile
    private var sessionGeneration = 0L
    @Volatile
    private var authBlocked = false
    private var pollJob: Job? = null
    private var reconnectJob: Job? = null
    private var debounceJob: Job? = null
    private var connectJob: Job? = null

    init {
        scope.launch {
            val stored = credentialStore.load()
            if (stored != null) {
                credentials = stored
                _state.update { it.copy(hasCredentials = true, alias = stored.alias) }
                connectInternal(stored, persist = false)
            }
        }
    }

    /** Current time-based freshness; UI calls this on every tick. */
    fun freshness(nowMillis: Long): AccountFreshness {
        val s = _state.value
        if (!s.hasCredentials || s.connectionState == AccountConnectionState.NOT_CONFIGURED ||
            s.connectionState == AccountConnectionState.DISCONNECTED
        ) {
            return AccountFreshness.OFFLINE
        }
        if (s.connectionState == AccountConnectionState.STALE ||
            s.connectionState == AccountConnectionState.AUTH_ERROR
        ) {
            return AccountFreshness.STALE
        }
        val last = s.lastSuccessAtMillis ?: return AccountFreshness.STALE
        val age = nowMillis - last
        return when {
            age > STALE_AFTER_MILLIS -> AccountFreshness.STALE
            age > DELAYED_AFTER_MILLIS -> AccountFreshness.DELAYED
            else -> AccountFreshness.LIVE
        }
    }

    /** Effective state shown to the user (STALE overrides connected labels after 2 minutes). */
    fun effectiveConnectionState(nowMillis: Long): AccountConnectionState {
        val s = _state.value
        if ((s.connectionState == AccountConnectionState.CONNECTED_LIVE ||
                s.connectionState == AccountConnectionState.CONNECTED_REST) &&
            freshness(nowMillis) == AccountFreshness.STALE
        ) {
            return AccountConnectionState.STALE
        }
        return s.connectionState
    }

    suspend fun connect(
        rawApiKey: String,
        rawSecret: String,
        rawPassphrase: String,
        rawAlias: String,
    ): AccountConnectOutcome {
        val apiKey = rawApiKey.trim()
        val secret = rawSecret.trim()
        val passphrase = rawPassphrase.trim()
        val alias = rawAlias.trim().take(32).ifBlank { "OKX 账户" }
        if (apiKey.isBlank() || secret.isBlank() || passphrase.isBlank()) {
            return AccountConnectOutcome.Failure("请填写 API Key、Secret Key 和 Passphrase")
        }
        if (apiKey.any { it.isWhitespace() } || secret.any { it.isWhitespace() } || passphrase.any { it.isWhitespace() }) {
            return AccountConnectOutcome.Failure("凭据不能包含空白字符")
        }
        authBlocked = false
        _state.update { it.copy(lastError = null, alias = alias) }
        val creds = ExchangeCredentials(apiKey, secret, passphrase, alias)
        connectInternal(creds, persist = true)
        val result = _state.value
        return if (result.lastSuccessAtMillis != null &&
            (result.connectionState == AccountConnectionState.CONNECTED_REST ||
                result.connectionState == AccountConnectionState.CONNECTED_LIVE)
        ) {
            if (foreground) startStream()
            AccountConnectOutcome.Connected
        } else {
            AccountConnectOutcome.Failure(result.lastError ?: "连接失败，请检查只读权限与网络")
        }
    }

    private suspend fun connectInternal(creds: ExchangeCredentials, persist: Boolean) {
        val generation = ++sessionGeneration
        _state.update { it.copy(refreshing = true, lastError = null) }
        try {
            // Calibrate device clock skew before any signed request.
            runCatching { adapter.syncServerTime() }
            when (val validation = adapter.validateReadOnlyCredentials(creds)) {
                is CredentialValidation.Rejected -> {
                    if (generation != sessionGeneration) return
                    when (validation.kind) {
                        AccountErrorKind.AUTH, AccountErrorKind.PERMISSION -> {
                            // Permanent rejection: stop auto-retry and discard a failed new key.
                            authBlocked = true
                            if (persist) {
                                runCatching { credentialStore.clear() }
                                credentials = null
                                _rawSnapshot.value = null
                                _quotes.value = emptyMap()
                            }
                            _state.update {
                                it.copy(
                                    connectionState = AccountConnectionState.AUTH_ERROR,
                                    hasCredentials = !persist && it.hasCredentials,
                                    lastError = validation.reason,
                                    refreshing = false,
                                    wsConnected = false,
                                )
                            }
                        }
                        AccountErrorKind.RATE_LIMITED, AccountErrorKind.NETWORK, AccountErrorKind.PROTOCOL -> {
                            // Transient failure (offline launch, rate limit, malformed reply):
                            // keep any stored credentials/last valid snapshot, do not lock auth,
                            // and allow the next refresh/poll to validate again.
                            authBlocked = false
                            _state.update {
                                val last = it.lastSuccessAtMillis
                                it.copy(
                                    connectionState = when (validation.kind) {
                                        AccountErrorKind.RATE_LIMITED -> AccountConnectionState.RATE_LIMITED
                                        else -> if (last != null) AccountConnectionState.STALE
                                        else AccountConnectionState.DISCONNECTED
                                    },
                                    hasCredentials = !persist && it.hasCredentials,
                                    lastError = validation.reason,
                                    refreshing = false,
                                    wsConnected = false,
                                )
                            }
                        }
                    }
                    return
                }
                is CredentialValidation.Valid -> {
                    if (generation != sessionGeneration) return
                    if (persist) runCatching { credentialStore.save(creds) }
                    if (generation != sessionGeneration) return
                    authBlocked = false
                    credentials = creds
                    _state.update {
                        it.copy(
                            hasCredentials = true,
                            alias = creds.alias,
                            connectionState = AccountConnectionState.CONNECTED_REST,
                        )
                    }
                    refreshSnapshot(creds)
                    if (foreground && !authBlocked) startStream()
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            if (generation == sessionGeneration) {
                _state.update {
                    it.copy(
                        connectionState = if (it.lastSuccessAtMillis != null) AccountConnectionState.STALE
                        else AccountConnectionState.DISCONNECTED,
                        lastError = "账户同步初始化失败",
                        refreshing = false,
                    )
                }
            }
        } finally {
            if (generation == sessionGeneration) {
                _state.update { it.copy(refreshing = false) }
            }
        }
    }

    /**
     * Re-validate first when the previous validation failed transiently (offline launch,
     * rate limit, protocol error); otherwise do a normal snapshot refresh.
     */
    private suspend fun refreshOrRevalidate(creds: ExchangeCredentials): Boolean {
        val connection = _state.value.connectionState
        if (connection == AccountConnectionState.DISCONNECTED ||
            connection == AccountConnectionState.RATE_LIMITED ||
            connection == AccountConnectionState.NOT_CONFIGURED
        ) {
            connectInternal(creds, persist = false)
            val result = _state.value
            return result.lastSuccessAtMillis != null && (
                result.connectionState == AccountConnectionState.CONNECTED_REST ||
                    result.connectionState == AccountConnectionState.CONNECTED_LIVE
                )
        }
        return refreshSnapshot(creds)
    }

    fun setForeground(active: Boolean) {
        foreground = active
        if (active) {
            startPolling()
            if (credentials != null && !authBlocked) {
                scope.launch {
                    val creds = credentials ?: return@launch
                    val wasDisconnected = _state.value.connectionState == AccountConnectionState.DISCONNECTED ||
                        _state.value.connectionState == AccountConnectionState.RATE_LIMITED ||
                        _state.value.connectionState == AccountConnectionState.NOT_CONFIGURED
                    val ok = refreshOrRevalidate(creds)
                    // connectInternal already starts the stream after a successful validation.
                    if (ok && !wasDisconnected && foreground && !authBlocked) startStream()
                }
            }
        } else {
            pollJob?.cancel()
            pollJob = null
            reconnectJob?.cancel()
            reconnectJob = null
            debounceJob?.cancel()
            adapter.disconnect()
            _state.update { it.copy(wsConnected = false) }
        }
    }

    suspend fun refresh(): Boolean {
        val creds = credentials ?: return false
        if (authBlocked) return false
        return refreshOrRevalidate(creds)
    }

    private fun startPolling() {
        pollJob?.cancel()
        pollJob = scope.launch {
            while (isActive && foreground) {
                delay(POLL_INTERVAL_MILLIS)
                val creds = credentials ?: continue
                if (!authBlocked && foreground) refreshOrRevalidate(creds)
            }
        }
    }

    private suspend fun refreshSnapshot(creds: ExchangeCredentials?): Boolean {
        val active = creds ?: return false
        val generation = sessionGeneration
        // One in-flight refresh per connection generation. A stale in-flight request
        // from before a disconnect/connect must not block or overwrite the new session.
        if (refreshInFlightGeneration == generation) return false
        refreshInFlightGeneration = generation
        _state.update { it.copy(refreshing = true) }
        try {
            val trading = adapter.fetchAccountBalances(active)
            if (generation != sessionGeneration || credentials !== active) return false
            if (trading is AccountFetchResult.Failure) {
                handleFetchFailure(trading, generation)
                return false
            }
            val tradingSnapshot = (trading as AccountFetchResult.Success).snapshot
            val funding = adapter.fetchFundingBalances(active)
            if (generation != sessionGeneration || credentials !== active) return false
            val fundingOk = funding is AccountFetchResult.Success
            val entries = buildList {
                addAll(tradingSnapshot.entries)
                if (funding is AccountFetchResult.Success) addAll(funding.snapshot.entries)
            }
            val now = clockMillis()
            val merged = RawAccountSnapshot(
                exchange = "OKX",
                alias = active.alias,
                accountType = tradingSnapshot.accountType,
                entries = entries,
                sourceTimeMillis = maxOf(
                    tradingSnapshot.sourceTimeMillis,
                    (funding as? AccountFetchResult.Success)?.snapshot?.sourceTimeMillis ?: 0L,
                ),
                receivedAtMillis = now,
                hasExcludedParts = tradingSnapshot.hasExcludedParts ||
                    !fundingOk,
                excludedNote = tradingSnapshot.excludedNote,
                balancesComplete = fundingOk,
            )
            val quotes = runCatching { quoteFetcher(entries.map { it.asset }.distinct()) }
                .getOrDefault(emptyMap())
            // Final commit guard: if the user disconnected (or a new connect started)
            // while REST/quotes were in flight, this result must be discarded.
            if (generation != sessionGeneration || credentials !== active) return false
            _rawSnapshot.value = merged
            _quotes.update { previous -> previous + quotes }
            _state.update {
                it.copy(
                    connectionState = if (it.wsConnected) AccountConnectionState.CONNECTED_LIVE
                    else AccountConnectionState.CONNECTED_REST,
                    hasCredentials = true,
                    alias = active.alias,
                    lastSuccessAtMillis = now,
                    lastError = if (!fundingOk) "资金账户同步失败 · 仅显示交易账户" else null,
                    refreshing = false,
                )
            }
            return true
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            if (generation == sessionGeneration) {
                _state.update {
                    it.copy(
                        connectionState = if (it.connectionState == AccountConnectionState.CONNECTED_LIVE)
                            AccountConnectionState.CONNECTED_LIVE else AccountConnectionState.CONNECTED_REST,
                        lastError = "账户同步失败，保留上次有效快照",
                        refreshing = false,
                    )
                }
            }
            return false
        } finally {
            if (refreshInFlightGeneration == generation) refreshInFlightGeneration = -1L
            if (generation == sessionGeneration) {
                _state.update { it.copy(refreshing = false) }
            }
        }
    }

    private fun handleFetchFailure(failure: AccountFetchResult.Failure, generation: Long) {
        if (generation != sessionGeneration) return
        when (failure.kind) {
            AccountErrorKind.AUTH, AccountErrorKind.PERMISSION -> {
                authBlocked = true
                adapter.disconnect()
                _state.update {
                    it.copy(
                        connectionState = AccountConnectionState.AUTH_ERROR,
                        lastError = failure.message,
                        wsConnected = false,
                    )
                }
            }
            AccountErrorKind.RATE_LIMITED -> {
                _state.update {
                    it.copy(
                        connectionState = AccountConnectionState.RATE_LIMITED,
                        lastError = failure.message,
                    )
                }
            }
            AccountErrorKind.NETWORK, AccountErrorKind.PROTOCOL -> {
                _state.update {
                    val last = it.lastSuccessAtMillis
                    val stale = last != null && clockMillis() - last > STALE_AFTER_MILLIS
                    it.copy(
                        connectionState = when {
                            last == null -> AccountConnectionState.DISCONNECTED
                            stale -> AccountConnectionState.STALE
                            else -> it.connectionState
                        },
                        lastError = failure.message,
                    )
                }
            }
        }
    }

    private fun startStream() {
        val creds = credentials ?: return
        if (!foreground || authBlocked) return
        reconnectJob?.cancel()
        adapter.connectBalanceStream(
            credentials = creds,
            onEvent = { scheduleWsResync() },
            onState = { connected ->
                if (connected) {
                    _state.update {
                        it.copy(
                            wsConnected = true,
                            connectionState = AccountConnectionState.CONNECTED_LIVE,
                        )
                    }
                } else {
                    val wasLive = _state.value.wsConnected
                    _state.update {
                        it.copy(
                            wsConnected = false,
                            connectionState = if (it.connectionState == AccountConnectionState.CONNECTED_LIVE)
                                AccountConnectionState.CONNECTED_REST else it.connectionState,
                        )
                    }
                    if (wasLive || foreground) scheduleReconnect()
                }
            },
        )
    }

    private fun scheduleWsResync() {
        debounceJob?.cancel()
        debounceJob = scope.launch {
            delay(1_500L)
            if (foreground && !authBlocked) refreshSnapshot(credentials)
        }
    }

    private fun scheduleReconnect() {
        if (reconnectJob?.isActive == true) return
        reconnectJob = scope.launch {
            var backoff = 5_000L
            while (isActive && foreground && credentials != null && !authBlocked) {
                delay(backoff)
                if (!foreground || authBlocked || credentials == null) break
                // Reconnect rule: full REST snapshot first (re-validating if needed),
                // then resume the private stream.
                val sentinel = credentials ?: break
                val ok = refreshOrRevalidate(sentinel)
                if (ok && !authBlocked && foreground) {
                    startStream()
                    break
                }
                backoff = (backoff * 2).coerceAtMost(60_000L)
            }
        }
    }

    /** Disconnect and delete encrypted credentials; clears all live account state. */
    suspend fun disconnectAndDelete() {
        // Invalidate every in-flight operation before clearing: a refresh that finishes
        // after this point must not resurrect live state or hasCredentials.
        sessionGeneration++
        refreshInFlightGeneration = -1L
        pollJob?.cancel(); pollJob = null
        reconnectJob?.cancel(); reconnectJob = null
        debounceJob?.cancel(); debounceJob = null
        connectJob?.cancel(); connectJob = null
        adapter.disconnect()
        runCatching { credentialStore.clear() }
        credentials = null
        authBlocked = false
        foreground = false
        _rawSnapshot.value = null
        _quotes.value = emptyMap()
        _state.value = AccountRepositoryState(
            connectionState = AccountConnectionState.NOT_CONFIGURED,
            hasCredentials = false,
        )
    }

    companion object {
        const val DELAYED_AFTER_MILLIS = 30_000L
        const val STALE_AFTER_MILLIS = 120_000L
        const val POLL_INTERVAL_MILLIS = 30_000L
    }
}
