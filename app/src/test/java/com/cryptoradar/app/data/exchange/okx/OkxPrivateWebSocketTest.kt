package com.cryptoradar.app.data.exchange.okx

import com.cryptoradar.app.domain.model.ExchangeCredentials
import java.util.Collections
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import okhttp3.OkHttpClient
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class OkxPrivateWebSocketTest {

    private lateinit var server: MockWebServer
    private val now = 1_797_310_841_123L
    private val credentials = ExchangeCredentials("ws-key", "ws-secret", "ws-pass", "alias")

    @Before
    fun setUp() {
        server = MockWebServer()
        server.start()
    }

    @After
    fun tearDown() {
        runCatching { server.shutdown() }
    }

    @Test
    fun loginThenSubscribeThenBalanceEventAndDisconnectState() {
        val received = Collections.synchronizedList(mutableListOf<String>())
        val serverListener = object : WebSocketListener() {
            override fun onMessage(webSocket: WebSocket, text: String) {
                received += text
                val obj = runCatching { JSONObject(text) }.getOrNull() ?: return
                when (obj.optString("op")) {
                    "login" -> webSocket.send("""{"event":"login","code":"0","msg":""}""")
                    "subscribe" -> {
                        webSocket.send("""{"event":"subscribe","arg":{"channel":"account"}}""")
                        webSocket.send("""{"arg":{"channel":"account"},"data":[{"bal":"1"}]}""")
                    }
                }
            }
        }
        server.enqueue(MockResponse().withWebSocketUpgrade(serverListener))
        val live = CountDownLatch(1)
        val event = CountDownLatch(1)
        val lost = CountDownLatch(1)
        val socket = OkxPrivateWebSocket(
            baseHttpClient = OkHttpClient(),
            clockMillis = { now },
            url = server.url("/").toString().replaceFirst("http://", "ws://").replaceFirst("https://", "wss://"),
            onEvent = { event.countDown() },
            onState = { connected -> if (connected) live.countDown() else lost.countDown() },
        )
        try {
            socket.connect(credentials)
            assertTrue("WS should report live after login", live.await(5, TimeUnit.SECONDS))
            assertTrue("account channel event should reach callback", event.await(5, TimeUnit.SECONDS))
            val loginFrame = received.first { it.contains("\"op\":\"login\"") }
            val arg = JSONObject(loginFrame).getJSONArray("args").getJSONObject(0)
            assertEquals("ws-key", arg.getString("apiKey"))
            assertEquals("ws-pass", arg.getString("passphrase"))
            val ts = arg.getString("timestamp")
            assertEquals(OkxRequestSigner.timestamp(now), ts)
            assertEquals(OkxRequestSigner.signWsLogin("ws-secret", ts), arg.getString("sign"))
            val subscribeFrame = received.first { it.contains("\"op\":\"subscribe\"") }
            assertTrue(subscribeFrame.contains("\"channel\":\"account\""))
        } finally {
            socket.close()
        }
        assertTrue("close must notify disconnected state", lost.await(2, TimeUnit.SECONDS))
    }

    @Test
    fun loginFailureReportsDisconnectedAndNeverLogsSecret() {
        val serverListener = object : WebSocketListener() {
            override fun onMessage(webSocket: WebSocket, text: String) {
                if (text.contains("\"op\":\"login\"")) {
                    webSocket.send("""{"event":"error","code":"60009","msg":"Login failed"}""")
                }
            }
        }
        server.enqueue(MockResponse().withWebSocketUpgrade(serverListener))
        val lost = CountDownLatch(1)
        val errors = Collections.synchronizedList(mutableListOf<String>())
        val socket = OkxPrivateWebSocket(
            baseHttpClient = OkHttpClient(),
            clockMillis = { now },
            url = server.url("/").toString().replaceFirst("http://", "ws://"),
            onEvent = {},
            onState = { connected -> if (!connected) lost.countDown() },
            onError = { message -> errors += message },
        )
        try {
            socket.connect(credentials)
            assertTrue(lost.await(5, TimeUnit.SECONDS))
            assertTrue(errors.isNotEmpty())
            assertTrue(errors.none { it.contains("ws-secret") || it.contains("ws-pass") })
        } finally {
            socket.close()
        }
    }
}
