package com.cryptoradar.app.data.exchange.okx

import com.cryptoradar.app.domain.model.ExchangeCredentials
import java.util.Locale
import java.util.concurrent.TimeUnit
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import org.json.JSONObject

/**
 * OKX private WebSocket (login -> subscribe `account`). It only listens for
 * balance-change notifications; the caller recalibrates via REST. No log
 * interceptor is attached and no credentials are ever printed.
 */
class OkxPrivateWebSocket(
    baseHttpClient: OkHttpClient,
    private val clockMillis: () -> Long = { System.currentTimeMillis() },
    private val timeOffsetMillis: () -> Long = { 0L },
    private val url: String = DEFAULT_WSS_URL,
    private val onEvent: () -> Unit,
    private val onState: (Boolean) -> Unit,
    private val onError: (String) -> Unit = {},
) {
    private val client: OkHttpClient = baseHttpClient.newBuilder()
        .pingInterval(20, TimeUnit.SECONDS)
        .build()
    private var webSocket: WebSocket? = null
    private var loggedIn = false
    @Volatile
    private var closed = false

    fun connect(credentials: ExchangeCredentials) {
        closed = false
        loggedIn = false
        val request = Request.Builder().url(url).build()
        webSocket = client.newWebSocket(
            request,
            object : WebSocketListener() {
                override fun onOpen(webSocket: WebSocket, response: Response) {
                    val timestamp = OkxRequestSigner.timestamp(clockMillis() + timeOffsetMillis())
                    val sign = OkxRequestSigner.signWsLogin(credentials.secretKey, timestamp)
                    val login = JSONObject()
                        .put("op", "login")
                        .put(
                            "args",
                            org.json.JSONArray().put(
                                JSONObject()
                                    .put("apiKey", credentials.apiKey)
                                    .put("passphrase", credentials.passphrase)
                                    .put("timestamp", timestamp)
                                    .put("sign", sign),
                            ),
                        )
                    webSocket.send(login.toString())
                }

                override fun onMessage(webSocket: WebSocket, text: String) {
                    if (closed) return
                    val root = runCatching { JSONObject(text) }.getOrNull() ?: return
                    val event = root.optString("event")
                    val code = root.optString("code")
                    when {
                        event == "login" -> {
                            if (code == "0") {
                                loggedIn = true
                                val subscribe = JSONObject()
                                    .put("op", "subscribe")
                                    .put(
                                        "args",
                                        org.json.JSONArray().put(JSONObject().put("channel", "account")),
                                    )
                                webSocket.send(subscribe.toString())
                                onState(true)
                            } else {
                                onError("账户推送登录失败" + if (root.optString("msg").isNotBlank()) "：" + root.optString("msg").take(80) else "")
                                onState(false)
                            }
                        }
                        event == "error" -> {
                            onError("账户推送错误" + if (code.isNotBlank()) "（$code）" else "")
                            if (!loggedIn) onState(false)
                        }
                        event == "subscribe" -> Unit
                        else -> {
                            val channel = root.optJSONObject("arg")?.optString("channel")
                            if (loggedIn && (channel == "account" || channel == "balance_and_position")) {
                                onEvent()
                            }
                        }
                    }
                }

                override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
                    webSocket.close(1000, null)
                    handleDrop()
                }

                override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                    handleDrop()
                }

                override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                    // Never surface the raw exception message: request headers carry credentials.
                    handleDrop()
                }
            },
        )
    }

    private fun handleDrop() {
        if (closed) return
        closed = true
        loggedIn = false
        onState(false)
    }

    fun close() {
        closed = true
        loggedIn = false
        runCatching { webSocket?.close(1000, "close") }
        webSocket = null
        onState(false)
    }

    companion object {
        const val DEFAULT_WSS_URL = "wss://ws.okx.com:8443/ws/v5/private"
    }
}
