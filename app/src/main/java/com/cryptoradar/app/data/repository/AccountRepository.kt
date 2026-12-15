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
    @Volatile
    private var refreshInFlight = false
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
        _state.update { it.copy(refreshing = true, lastError = null) }
        try {
            // Calibrate device clock skew before any signed request.
            runCatching { adapter.syncServerTime() }
            when (val validation = adapter.validateReadOnlyCredentials(creds)) {
                is CredentialValidation.Rejected -> {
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
                    return
                }
                is CredentialValidation.Valid -> {
                    if (persist) runCatching { credentialStore.save(creds) }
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
            _state.update {
                it.copy(
                    connectionState = if (it.lastSuccessAtMillis != null) AccountConnectionState.STALE
                    else AccountConnectionState.DISCONNECTED,
                    lastError = "账户同步初始化失败",
                    refreshing = false,
                )
            }
        } finally {
            _state.update { it.copy(refreshing = false) }
        }
    }

    fun setForeground(active: Boolean) {
        foreground = active
        if (active) {
            startPolling()
            if (credentials != null && !authBlocked) {
                scope.launch {
                    refreshSnapshot(credentials)
                    startStream()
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
        return refreshSnapshot(creds)
    }

    private fun startPolling() {
        pollJob?.cancel()
        pollJob = scope.launch {
            while (isActive && foreground) {
                delay(POLL_INTERVAL_MILLIS)
                val creds = credentials ?: continue
                if (!authBlocked && foreground) refreshSnapshot(creds)
            }
        }
    }

    private suspend fun refreshSnapshot(creds: ExchangeCredentials?): Boolean {
        val active = creds ?: return false
        if (refreshInFlight) return false
        refreshInFlight = true
        _state.update { it.copy(refreshing = true) }
        try {
            val trading = adapter.fetchAccountBalances(active)
            if (trading is AccountFetchResult.Failure) {
                handleFetchFailure(trading)
                return false
            }
            val tradingSnapshot = (trading as AccountFetchResult.Success).snapshot
            val funding = adapter.fetchFundingBalances(active)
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
            _state.update {
                it.copy(
                    connectionState = if (it.connectionState == AccountConnectionState.CONNECTED_LIVE)
                        AccountConnectionState.CONNECTED_LIVE else AccountConnectionState.CONNECTED_REST,
                    lastError = "账户同步失败，保留上次有效快照",
                    refreshing = false,
                )
            }
            return false
        } finally {
            refreshInFlight = false
            _state.update { it.copy(refreshing = false) }
        }
    }

    private fun handleFetchFailure(failure: AccountFetchResult.Failure) {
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
                // Reconnect rule: full REST snapshot first, then resume the private stream.
                refreshSnapshot(credentials)
                if (!authBlocked && foreground) {
                    startStream()
                    break
                }
                backoff = (backoff * 2).coerceAtMost(60_000L)
            }
        }
    }

    /** Disconnect and delete encrypted credentials; clears all live account state. */
    suspend fun disconnectAndDelete() {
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
