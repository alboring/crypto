package com.cryptoradar.app.data.exchange.okx

import okhttp3.HttpUrl

/**
 * Static GET-only allowlist for the private account client. UI, AI or remote
 * config can never pass an arbitrary endpoint: only the fixed OKX host and the
 * fixed read-only paths below are accepted, and no write method exists.
 */
object OkxReadOnlyGuard {

    const val OKX_HOST = "www.okx.com"
    val ALLOWED_HOSTS: Set<String> = setOf(OKX_HOST)

    /** Signed private GET endpoints (static allowlist). */
    val PRIVATE_GET_PATHS: Set<String> = setOf(
        "/api/v5/account/config",
        "/api/v5/account/balance",
        "/api/v5/asset/balances",
    )

    /** Unsigned public time endpoint used only to calibrate clock skew before signing. */
    const val PUBLIC_TIME_PATH: String = "/api/v5/public/time"

    sealed interface Check {
        data object Allowed : Check
        data class Rejected(val reason: String) : Check
    }

    fun check(
        method: String,
        url: HttpUrl,
        allowedHosts: Set<String> = ALLOWED_HOSTS,
        allowUnsignedPublicTime: Boolean = false,
        requireHttps: Boolean = true,
    ): Check {
        if (!method.equals("GET", ignoreCase = true)) {
            return Check.Rejected("只读客户端只允许 GET")
        }
        if (requireHttps && !url.isHttps) return Check.Rejected("只允许 HTTPS")
        if (url.host !in allowedHosts) return Check.Rejected("主机不在只读白名单")
        if (url.username.isNotEmpty() || url.password.isNotEmpty() || url.fragment != null) {
            return Check.Rejected("URL 不允许包含认证信息或片段")
        }
        val path = url.encodedPath
        if (path in PRIVATE_GET_PATHS) return Check.Allowed
        if (allowUnsignedPublicTime && path == PUBLIC_TIME_PATH) return Check.Allowed
        return Check.Rejected("路径不在只读白名单")
    }
}
