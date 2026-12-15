package com.cryptoradar.app.data.exchange.okx

import java.time.Instant
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.Base64
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

/**
 * OKX V5 request signing:
 * Base64(HMAC_SHA256(timestamp + method + requestPath + body, secretKey))
 *
 * Timestamp is UTC ISO-8601 with millisecond precision. Query parameters are
 * part of requestPath. Signatures are never logged.
 */
object OkxRequestSigner {

    private val UTC_MILLIS: DateTimeFormatter = DateTimeFormatter
        .ofPattern("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'")
        .withZone(ZoneOffset.UTC)

    fun timestamp(nowMillis: Long): String = UTC_MILLIS.format(Instant.ofEpochMilli(nowMillis))

    fun sign(
        secretKey: String,
        timestamp: String,
        method: String,
        requestPath: String,
        body: String = "",
    ): String {
        val payload = timestamp + method.uppercase(java.util.Locale.US) + requestPath + body
        val mac = Mac.getInstance("HmacSHA256")
        mac.init(SecretKeySpec(secretKey.toByteArray(Charsets.UTF_8), "HmacSHA256"))
        return Base64.getEncoder().encodeToString(mac.doFinal(payload.toByteArray(Charsets.UTF_8)))
    }

    /** Private WebSocket login signature uses GET + /users/self/verify and an empty body. */
    fun signWsLogin(secretKey: String, timestamp: String): String =
        sign(secretKey, timestamp, "GET", "/users/self/verify", "")
}
