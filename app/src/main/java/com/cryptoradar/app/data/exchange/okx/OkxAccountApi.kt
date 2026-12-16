package com.cryptoradar.app.data.exchange.okx

import com.cryptoradar.app.data.exchange.AccountErrorKind
import com.cryptoradar.app.data.exchange.AccountFetchResult
import com.cryptoradar.app.data.exchange.CredentialValidation
import com.cryptoradar.app.data.exchange.ExchangeAdapter
import com.cryptoradar.app.domain.model.AccountSection
import com.cryptoradar.app.domain.model.BalanceEntry
import com.cryptoradar.app.domain.model.ExchangeCredentials
import com.cryptoradar.app.domain.model.RawAccountSnapshot
import java.util.concurrent.atomic.AtomicLong
import okhttp3.OkHttpClient
import org.json.JSONArray

/**
 * OKX read-only adapter: permission validation, account/funding balances, and
 * private balance stream. Contains no trading, transfer, withdrawal or account
 * write method and only reaches the static read-only endpoints.
 */
class OkxAccountApi(
    private val baseHttpClient: OkHttpClient,
    private val clockMillis: () -> Long = { System.currentTimeMillis() },
    private val exchangeName: String = "OKX",
) : ExchangeAdapter {

    private val restClient: OkxPrivateRestClient = OkxPrivateRestClient(baseHttpClient, clockMillis)

    private val timeOffsetMillis = AtomicLong(0L)
    @Volatile
    private var validatedCredentialsFingerprint: String? = null
    @Volatile
    private var webSocket: OkxPrivateWebSocket? = null

    override suspend fun syncServerTime(): Long? {
        val server = restClient.fetchServerTimeMillis() ?: return null
        timeOffsetMillis.set(server - clockMillis())
        return server
    }

    override suspend fun validateReadOnlyCredentials(credentials: ExchangeCredentials): CredentialValidation {
        val response = restClient.get("/api/v5/account/config", credentials, timeOffsetMillis.get())
        return when (response) {
            is OkxPrivateResponse.Failure -> CredentialValidation.Rejected(
                reason = when (response.kind) {
                    AccountErrorKind.AUTH, AccountErrorKind.PERMISSION -> "认证失败：${response.message}"
                    AccountErrorKind.RATE_LIMITED -> "请求过于频繁，请稍后再试"
                    AccountErrorKind.NETWORK -> "网络请求失败，无法验证只读权限"
                    AccountErrorKind.PROTOCOL -> "权限验证失败：${response.message}"
                },
                kind = response.kind,
            )
            is OkxPrivateResponse.Success -> {
                val config = response.data.optJSONObject(0)
                if (config == null) {
                    CredentialValidation.Rejected("权限验证失败：未返回账户配置")
                } else {
                    val permission = OkxAccountParser.parsePermission(config.optString("perm"))
                    if (!permission.isStrictReadOnly) {
                        CredentialValidation.Rejected("该 API Key 不是严格只读权限，已拒绝连接；请仅勾选读取权限")
                    } else {
                        validatedCredentialsFingerprint = fingerprint(credentials)
                        val acctLv = config.optString("acctLv").ifBlank { "unknown" }
                        validatedAccountType = acctLv
                        CredentialValidation.Valid(accountType = acctLv, perm = permission.permRaw)
                    }
                }
            }
        }
    }

    override suspend fun fetchAccountBalances(credentials: ExchangeCredentials): AccountFetchResult {
        if (!isValidated(credentials)) {
            return AccountFetchResult.Failure(AccountErrorKind.PERMISSION, "只读权限尚未验证")
        }
        return when (val response = restClient.get("/api/v5/account/balance", credentials, timeOffsetMillis.get())) {
            is OkxPrivateResponse.Failure -> response.toFetchFailure()
            is OkxPrivateResponse.Success -> {
                if (!OkxAccountParser.hasAccountBalanceDetails(response.data)) {
                    return AccountFetchResult.Failure(
                        AccountErrorKind.PROTOCOL,
                        "账户余额响应缺少明细，未更新余额",
                    )
                }
                val root = org.json.JSONObject().put("data", response.data)
                val parsed = OkxAccountParser.parseAccountBalance(root)
                val snapshot = RawAccountSnapshot(
                    exchange = exchangeName,
                    accountType = validatedAccountType ?: "",
                    entries = parsed.entries,
                    sourceTimeMillis = parsed.sourceTimeMillis,
                    receivedAtMillis = clockMillis(),
                    hasExcludedParts = parsed.hasExcludedParts,
                    excludedNote = parsed.excludedNote,
                )
                AccountFetchResult.Success(snapshot)
            }
        }
    }

    override suspend fun fetchFundingBalances(credentials: ExchangeCredentials): AccountFetchResult {
        if (!isValidated(credentials)) {
            return AccountFetchResult.Failure(AccountErrorKind.PERMISSION, "只读权限尚未验证")
        }
        return when (val response = restClient.get("/api/v5/asset/balances", credentials, timeOffsetMillis.get())) {
            is OkxPrivateResponse.Failure -> response.toFetchFailure()
            is OkxPrivateResponse.Success -> {
                val root = org.json.JSONObject().put("data", response.data)
                val parsed = OkxAccountParser.parseFundingBalances(root)
                AccountFetchResult.Success(
                    RawAccountSnapshot(
                        exchange = exchangeName,
                        accountType = validatedAccountType ?: "",
                        entries = parsed.entries,
                        sourceTimeMillis = parsed.sourceTimeMillis,
                        receivedAtMillis = clockMillis(),
                    ),
                )
            }
        }
    }

    override fun connectBalanceStream(
        credentials: ExchangeCredentials,
        onEvent: () -> Unit,
        onState: (Boolean) -> Unit,
    ) {
        disconnect()
        if (!isValidated(credentials)) {
            onState(false)
            return
        }
        val socket = OkxPrivateWebSocket(
            baseHttpClient = baseHttpClient,
            clockMillis = clockMillis,
            timeOffsetMillis = { timeOffsetMillis.get() },
            onEvent = onEvent,
            onState = onState,
        )
        webSocket = socket
        socket.connect(credentials)
    }

    override fun disconnect() {
        webSocket?.close()
        webSocket = null
    }

    @Volatile
    private var validatedAccountType: String? = null

    private fun isValidated(credentials: ExchangeCredentials): Boolean =
        validatedCredentialsFingerprint == fingerprint(credentials)

    private fun fingerprint(credentials: ExchangeCredentials): String =
        exchangeName + ":" + credentials.apiKey.hashCode().toString(16) + ":" +
            credentials.secretKey.hashCode().toString(16)

    private fun OkxPrivateResponse.Failure.toFetchFailure(): AccountFetchResult.Failure =
        when (kind) {
            AccountErrorKind.AUTH -> AccountFetchResult.Failure(kind, "认证或权限失败：$message", code)
            AccountErrorKind.PERMISSION -> AccountFetchResult.Failure(kind, "权限不足：$message", code)
            AccountErrorKind.RATE_LIMITED -> AccountFetchResult.Failure(kind, "请求过于频繁，请稍后再试", code)
            AccountErrorKind.NETWORK -> AccountFetchResult.Failure(kind, "账户接口网络请求失败", code)
            AccountErrorKind.PROTOCOL -> AccountFetchResult.Failure(kind, message, code)
        }
}
