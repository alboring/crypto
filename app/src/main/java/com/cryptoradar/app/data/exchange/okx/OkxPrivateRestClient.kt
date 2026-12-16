package com.cryptoradar.app.data.exchange.okx

import com.cryptoradar.app.data.exchange.AccountErrorKind
import com.cryptoradar.app.domain.model.ExchangeCredentials
import java.io.IOException
import java.util.Locale
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import okhttp3.Call
import okhttp3.Callback
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import org.json.JSONArray
import org.json.JSONObject
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

sealed interface OkxPrivateResponse {
    data class Success(val data: JSONArray) : OkxPrivateResponse
    data class Failure(
        val kind: AccountErrorKind,
        val message: String,
        val code: String? = null,
    ) : OkxPrivateResponse
}

/**
 * GET-only private account REST client. No logger, no retry interceptor, static
 * path + host allowlist, credentials only in request headers while the call runs.
 * There is deliberately no method that sends POST/PUT/DELETE or a request body.
 */
class OkxPrivateRestClient(
    baseHttpClient: OkHttpClient,
    private val clockMillis: () -> Long = { System.currentTimeMillis() },
    private val baseUrl: HttpUrl = "https://www.okx.com".toHttpUrl(),
    private val allowedHosts: Set<String> = OkxReadOnlyGuard.ALLOWED_HOSTS,
    private val requireHttps: Boolean = true,
) {
    // Reuse only the shared connection pool/dispatcher. Building a fresh client
    // (rather than newBuilder) guarantees no inherited BODY logger or retry
    // interceptor can ever see the signed headers, and disables redirects so
    // credentials can only reach the static allowlisted host.
    private val client: OkHttpClient = OkHttpClient.Builder()
        .connectionPool(baseHttpClient.connectionPool)
        .dispatcher(baseHttpClient.dispatcher)
        .readTimeout(15, TimeUnit.SECONDS)
        .connectTimeout(10, TimeUnit.SECONDS)
        .followRedirects(false)
        .followSslRedirects(false)
        .build()

    suspend fun get(
        pathWithQuery: String,
        credentials: ExchangeCredentials,
        timeOffsetMillis: Long = 0L,
    ): OkxPrivateResponse = withContext(Dispatchers.IO) {
        val url = resolve(pathWithQuery) ?: return@withContext OkxPrivateResponse.Failure(
            AccountErrorKind.PROTOCOL, "请求地址无效",
        )
        when (val guard = OkxReadOnlyGuard.check(
            method = "GET",
            url = url,
            allowedHosts = allowedHosts,
            requireHttps = requireHttps,
        )) {
            is OkxReadOnlyGuard.Check.Rejected -> return@withContext OkxPrivateResponse.Failure(
                AccountErrorKind.PERMISSION, guard.reason,
            )
            OkxReadOnlyGuard.Check.Allowed -> Unit
        }
        val requestPath = url.encodedPath + (url.encodedQuery?.let { "?$it" } ?: "")
        val timestamp = OkxRequestSigner.timestamp(clockMillis() + timeOffsetMillis)
        val sign = OkxRequestSigner.sign(credentials.secretKey, timestamp, "GET", requestPath)
        val request = Request.Builder()
            .url(url)
            .get()
            .header("OK-ACCESS-KEY", credentials.apiKey)
            .header("OK-ACCESS-SIGN", sign)
            .header("OK-ACCESS-TIMESTAMP", timestamp)
            .header("OK-ACCESS-PASSPHRASE", credentials.passphrase)
            .header("Content-Type", "application/json")
            .header("Accept", "application/json")
            .build()
        execute(request, credentials)
    }

    /** Unsigned public time: used only to compute device clock offset before signing. */
    suspend fun fetchServerTimeMillis(): Long? = withContext(Dispatchers.IO) {
        val url = resolve(OkxReadOnlyGuard.PUBLIC_TIME_PATH) ?: return@withContext null
        when (OkxReadOnlyGuard.check("GET", url, allowedHosts, allowUnsignedPublicTime = true, requireHttps = requireHttps)) {
            is OkxReadOnlyGuard.Check.Rejected -> return@withContext null
            OkxReadOnlyGuard.Check.Allowed -> Unit
        }
        val request = Request.Builder().url(url).get().header("Accept", "application/json").build()
        when (val response = execute(request, null)) {
            is OkxPrivateResponse.Failure -> null
            is OkxPrivateResponse.Success -> response.data.optJSONObject(0)?.optString("ts")?.toLongOrNull()
        }
    }

    private suspend fun execute(request: Request, credentials: ExchangeCredentials?): OkxPrivateResponse {
        val call = client.newCall(request)
        return try {
            val response = suspendCancellableCoroutine { continuation ->
                continuation.invokeOnCancellation { call.cancel() }
                call.enqueue(
                    object : Callback {
                        override fun onFailure(call: Call, e: IOException) {
                            if (continuation.isActive) continuation.resumeWithException(e)
                        }

                        override fun onResponse(call: Call, response: Response) {
                            if (continuation.isActive) continuation.resume(response) else response.close()
                        }
                    },
                )
            }
            response.use { http ->
                val bodyText = http.body?.string().orEmpty()
                val root = runCatching { JSONObject(bodyText) }.getOrNull()
                if (!http.isSuccessful) {
                    val kind = when (http.code) {
                        401, 403 -> AccountErrorKind.AUTH
                        429 -> AccountErrorKind.RATE_LIMITED
                        else -> AccountErrorKind.PROTOCOL
                    }
                    return failure(kind, "HTTP ${http.code}", credentials, root?.optString("code"))
                }
                if (root == null) return OkxPrivateResponse.Failure(AccountErrorKind.PROTOCOL, "响应格式无效")
                val code = root.optString("code")
                val msg = root.optString("msg")
                // A blank/missing code is NOT a successful empty account. Treating it
                // as success used to turn malformed payloads into zero balances.
                if (code != "0") {
                    val kind = when (code) {
                        "50011", "50061", "50004" -> AccountErrorKind.RATE_LIMITED
                        "50111", "50112", "50113", "50114", "50115", "50101", "50102", "50103" -> AccountErrorKind.AUTH
                        else -> AccountErrorKind.PROTOCOL
                    }
                    val message = if (code.isBlank()) "OKX 响应缺少成功码" else safeMessage(code, msg)
                    return failure(kind, message, credentials, code.ifBlank { null })
                }
                // Missing data must not be defaulted to an empty array (which looks like
                // an empty account). An explicit empty array remains valid for funding.
                val data = root.optJSONArray("data")
                    ?: return OkxPrivateResponse.Failure(AccountErrorKind.PROTOCOL, "OKX 响应缺少 data")
                OkxPrivateResponse.Success(data)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: IOException) {
            OkxPrivateResponse.Failure(AccountErrorKind.NETWORK, "账户接口网络请求失败")
        } catch (_: Exception) {
            OkxPrivateResponse.Failure(AccountErrorKind.PROTOCOL, "账户接口响应处理失败")
        }
    }

    private fun failure(
        kind: AccountErrorKind,
        message: String,
        credentials: ExchangeCredentials?,
        code: String?,
    ): OkxPrivateResponse.Failure {
        var clean = message.replace(Regex("[\\r\\n]+"), " ").take(160)
        if (credentials != null) {
            clean = clean.replace(credentials.apiKey, "[已隐藏]")
                .replace(credentials.secretKey, "[已隐藏]")
                .replace(credentials.passphrase, "[已隐藏]")
        }
        return OkxPrivateResponse.Failure(kind, clean.ifBlank { "账户接口请求失败" }, code)
    }

    private fun safeMessage(code: String, msg: String): String {
        val text = msg.replace(Regex("[\\r\\n]+"), " ").take(120)
        return if (text.isBlank()) "OKX 错误 $code" else "OKX $code：$text"
    }

    private fun resolve(pathWithQuery: String): HttpUrl? {
        if (!pathWithQuery.startsWith("/") || pathWithQuery.contains("://") || pathWithQuery.contains("..")) return null
        return runCatching { baseUrl.newBuilder()
            .encodedPath(pathWithQuery.substringBefore('?'))
            .apply {
                pathWithQuery.substringAfter('?', "").takeIf { it.isNotBlank() }?.let { encodedQuery(it) }
            }
            .build() }.getOrNull()
    }
}
