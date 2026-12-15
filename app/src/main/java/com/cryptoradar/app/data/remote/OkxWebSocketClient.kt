package com.cryptoradar.app.data.remote

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import androidx.annotation.MainThread
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.ProcessLifecycleOwner
import com.cryptoradar.app.data.local.SettingsRepository
import com.cryptoradar.app.domain.model.WebSocketConnectionState
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener

/**
 * Process-wide OKX socket. OkHttp callbacks only enqueue raw text; parsing and scoring run on
 * background coroutines. The app-level text heartbeat is independent from protocol ping frames.
 */
class OkxWebSocketClient(
    context: Context,
    private val settingsRepository: SettingsRepository,
    okHttpClient: OkHttpClient,
    private val parser: OkxStreamParser = OkxStreamParser(),
) : DefaultLifecycleObserver {

    private val connectivityManager =
        context.applicationContext.getSystemService(ConnectivityManager::class.java)
    private val webSocketHttpClient = okHttpClient.newBuilder()
        .readTimeout(0, TimeUnit.MILLISECONDS)
        .pingInterval(0, TimeUnit.MILLISECONDS)
        .build()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val incomingMessages = Channel<String>(
        capacity = RAW_MESSAGE_BUFFER,
        onBufferOverflow = BufferOverflow.DROP_OLDEST,
    )
    private val mutableEvents = MutableSharedFlow<OkxStreamEvent>(
        replay = 0,
        extraBufferCapacity = EVENT_BUFFER,
        onBufferOverflow = BufferOverflow.DROP_OLDEST,
    )
    private val lock = Any()

    private val mutableState = MutableStateFlow(WebSocketConnectionState.DISCONNECTED)
    val state: StateFlow<WebSocketConnectionState> = mutableState.asStateFlow()

    /** Hot, multi-consumer-safe event stream. Late collectors never replay stale ticks. */
    val events: SharedFlow<OkxStreamEvent> = mutableEvents.asSharedFlow()

    @Volatile
    private var isForeground = false

    @Volatile
    private var hasNetwork = connectivityManager?.activeNetwork != null

    @Volatile
    private var generation = 0L
    private var started = false
    private var connectionJob: Job? = null
    private var activeSocket: WebSocket? = null

    private val networkCallback = object : ConnectivityManager.NetworkCallback() {
        override fun onAvailable(network: Network) {
            hasNetwork = true
            restartConnection()
        }

        override fun onLost(network: Network) {
            val active = connectivityManager?.activeNetwork
            hasNetwork = active != null && active != network
            if (hasNetwork) {
                restartConnection()
            } else {
                closeConnection(WebSocketConnectionState.DISCONNECTED)
            }
        }
    }

    @MainThread
    fun start() {
        val shouldStart = synchronized(lock) {
            if (started) false else {
                started = true
                true
            }
        }
        if (!shouldStart) return

        ProcessLifecycleOwner.get().lifecycle.addObserver(this)
        // Some OEM builds throw when the default network callback cannot be registered.
        // This runs on the Application startup path, so a throw here would take the whole
        // process down; degrade to "no automatic network-triggered reconnect" instead.
        val registered = runCatching {
            connectivityManager?.registerDefaultNetworkCallback(networkCallback)
        }.isSuccess
        if (!registered) hasNetwork = connectivityManager?.activeNetwork != null
        scope.launch { pumpMessages() }
        scope.launch {
            settingsRepository.settingsFlow
                .map { it.wssBaseUrl to it.monitoredSymbols }
                .distinctUntilChanged()
                .collect { restartConnection() }
        }
    }

    override fun onStart(owner: LifecycleOwner) {
        isForeground = true
        restartConnection()
    }

    override fun onStop(owner: LifecycleOwner) {
        isForeground = false
        closeConnection(WebSocketConnectionState.DISCONNECTED)
    }

    @MainThread
    fun close() {
        isForeground = false
        closeConnection(WebSocketConnectionState.DISCONNECTED)
        connectivityManager?.let { cm ->
            runCatching { cm.unregisterNetworkCallback(networkCallback) }
        }
        ProcessLifecycleOwner.get().lifecycle.removeObserver(this)
        incomingMessages.close()
        scope.cancel()
        // Terminal by design: the channel and the scope are gone, so `started` stays true and a
        // later start() is a deliberate no-op instead of wiring a fresh client into a dead scope.
    }

    private fun restartConnection() {
        if (!isForeground || !hasNetwork) return
        synchronized(lock) {
            if (!isForeground || !hasNetwork) return
            generation += 1
            val currentGeneration = generation
            connectionJob?.cancel()
            activeSocket?.close(1000, "configuration or network changed")
            activeSocket = null
            connectionJob = scope.launch { runConnectionLoop(currentGeneration) }
        }
    }

    private fun closeConnection(targetState: WebSocketConnectionState) {
        val socket = synchronized(lock) {
            generation += 1
            connectionJob?.cancel()
            connectionJob = null
            activeSocket.also { activeSocket = null }
        }
        socket?.close(1001, "connection stopped")
        mutableState.value = targetState
    }

    private suspend fun runConnectionLoop(connectionGeneration: Long) {
        var failureNumber = 0
        val lastConnectedAt = AtomicLong(0L)

        while (currentCoroutineContext().isActive && isCurrent(connectionGeneration)) {
            if (!hasNetwork) {
                updateState(connectionGeneration, WebSocketConnectionState.DISCONNECTED)
                return
            }

            val settings = try {
                settingsRepository.currentSettings()
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                null
            }
            if (settings == null) {
                scheduleRetry(connectionGeneration, ++failureNumber)
                continue
            }
            if (settings.monitoredSymbols.isEmpty()) {
                updateState(connectionGeneration, WebSocketConnectionState.DISCONNECTED)
                return
            }

            updateState(
                connectionGeneration,
                if (failureNumber == 0) {
                    WebSocketConnectionState.CONNECTING
                } else {
                    WebSocketConnectionState.RECONNECTING
                },
            )

            val closed = CompletableDeferred<Unit>()
            val opened = AtomicBoolean(false)
            val heartbeatJob = AtomicReference<Job?>(null)
            val listener = object : WebSocketListener() {
                override fun onOpen(webSocket: WebSocket, response: Response) {
                    if (!isCurrent(connectionGeneration)) {
                        webSocket.close(1000, "stale connection")
                        closed.complete(Unit)
                        return
                    }
                    opened.set(true)
                    lastConnectedAt.set(System.currentTimeMillis())
                    updateState(connectionGeneration, WebSocketConnectionState.CONNECTED)
                    if (!webSocket.send(OkxSubscriptionFactory.build(settings.monitoredSymbols))) {
                        closed.complete(Unit)
                        webSocket.cancel()
                        return
                    }
                    heartbeatJob.set(startHeartbeat(connectionGeneration, webSocket, closed))
                }

                override fun onMessage(webSocket: WebSocket, text: String) {
                    if (text.equals("ping", ignoreCase = true)) {
                        webSocket.send("pong")
                    } else if (!text.equals("pong", ignoreCase = true)) {
                        incomingMessages.trySend(text)
                    }
                }

                override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
                    webSocket.close(code, reason)
                    closed.complete(Unit)
                }

                override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                    closed.complete(Unit)
                }

                override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                    closed.complete(Unit)
                }
            }

            val socket = try {
                webSocketHttpClient.newWebSocket(
                    Request.Builder().url(settings.wssBaseUrl).build(),
                    listener,
                )
            } catch (_: Exception) {
                null
            }
            if (socket == null) {
                scheduleRetry(connectionGeneration, ++failureNumber)
                continue
            }

            val stale = synchronized(lock) {
                if (!isCurrent(connectionGeneration)) true else {
                    activeSocket = socket
                    false
                }
            }
            if (stale) {
                socket.cancel()
                return
            }

            try {
                closed.await()
            } finally {
                heartbeatJob.get()?.cancel()
                synchronized(lock) {
                    if (activeSocket === socket) activeSocket = null
                }
                socket.cancel()
            }
            if (!isCurrent(connectionGeneration)) return

            val stableForMillis = System.currentTimeMillis() - lastConnectedAt.get()
            failureNumber = if (opened.get() && stableForMillis >= STABLE_CONNECTION_MILLIS) {
                1
            } else {
                failureNumber + 1
            }
            scheduleRetry(connectionGeneration, failureNumber)
        }
    }

    private fun startHeartbeat(
        connectionGeneration: Long,
        socket: WebSocket,
        closed: CompletableDeferred<Unit>,
    ): Job = scope.launch {
        while (isActive && isCurrent(connectionGeneration)) {
            delay(PING_INTERVAL_MILLIS)
            if (!socket.send("ping")) {
                closed.complete(Unit)
                socket.cancel()
                break
            }
        }
    }

    private suspend fun scheduleRetry(connectionGeneration: Long, failureNumber: Int) {
        if (!isCurrent(connectionGeneration)) return
        updateState(connectionGeneration, WebSocketConnectionState.RECONNECTING)
        delay(ReconnectPolicy.delayAfterFailure(failureNumber))
    }

    private suspend fun pumpMessages() {
        for (message in incomingMessages) {
            val parsed = runCatching { parser.parse(message) }.getOrDefault(emptyList())
            parsed.forEach { mutableEvents.emit(it) }
        }
    }

    private fun isCurrent(connectionGeneration: Long): Boolean =
        isForeground && hasNetwork && generation == connectionGeneration

    private fun updateState(
        connectionGeneration: Long,
        targetState: WebSocketConnectionState,
    ) {
        if (isCurrent(connectionGeneration)) mutableState.value = targetState
    }

    companion object {
        const val PING_INTERVAL_MILLIS: Long = 20_000L
        private const val STABLE_CONNECTION_MILLIS: Long = 60_000L
        private const val RAW_MESSAGE_BUFFER: Int = 512
        private const val EVENT_BUFFER: Int = 64
    }
}
