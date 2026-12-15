package com.cryptoradar.app.data.exchange

import com.cryptoradar.app.domain.model.ExchangeCredentials
import com.cryptoradar.app.domain.model.RawAccountSnapshot

sealed interface CredentialValidation {
    data class Valid(val accountType: String, val perm: String) : CredentialValidation
    data class Rejected(val reason: String) : CredentialValidation
}

sealed interface AccountFetchResult {
    data class Success(val snapshot: RawAccountSnapshot) : AccountFetchResult
    data class Failure(val kind: AccountErrorKind, val message: String, val code: String? = null) : AccountFetchResult
}

enum class AccountErrorKind { AUTH, PERMISSION, RATE_LIMITED, NETWORK, PROTOCOL }

/** Read-only exchange boundary. Deliberately contains NO write/order methods. */
interface ExchangeAdapter {
    suspend fun validateReadOnlyCredentials(credentials: ExchangeCredentials): CredentialValidation
    suspend fun fetchAccountBalances(credentials: ExchangeCredentials): AccountFetchResult
    suspend fun fetchFundingBalances(credentials: ExchangeCredentials): AccountFetchResult
    fun connectBalanceStream(credentials: ExchangeCredentials, onEvent: () -> Unit, onState: (Boolean) -> Unit)
    fun disconnect()
    suspend fun syncServerTime(): Long?

    companion object {
        /** Compile-time reminder: only these two read-only capabilities are exposed. */
        val ALLOWED_CAPABILITIES: Set<String> = setOf(
            "validateReadOnlyCredentials",
            "fetchAccountBalances",
            "fetchFundingBalances",
            "connectBalanceStream",
            "disconnect",
            "syncServerTime",
        )
    }
}
