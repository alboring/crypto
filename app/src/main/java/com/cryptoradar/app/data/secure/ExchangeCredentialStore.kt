package com.cryptoradar.app.data.secure

import android.content.Context
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.cryptoradar.app.domain.model.ExchangeCredentials
import java.util.UUID
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import org.json.JSONObject

private val Context.exchangeCredentialsDataStore by preferencesDataStore(name = "cryptoradar_credentials")

/** Ciphertext-only credential store. No API key, secret or passphrase is written in plaintext. */
interface ExchangeCredentialStore {
    val hasStoredCredentials: Flow<Boolean>
    suspend fun save(credentials: ExchangeCredentials)
    suspend fun load(): ExchangeCredentials?
    suspend fun clear()
}

class DataStoreExchangeCredentialStore(
    private val context: Context,
    private val cipher: CredentialCipher = AndroidKeystoreCredentialCipher(),
) : ExchangeCredentialStore {

    private val hasStored = MutableStateFlow(false)
    private val dataStore get() = context.exchangeCredentialsDataStore

    override val hasStoredCredentials: Flow<Boolean> = hasStored

    override suspend fun save(credentials: ExchangeCredentials) {
        require(credentials.apiKey.isNotBlank() && credentials.secretKey.isNotBlank() && credentials.passphrase.isNotBlank()) {
            "凭据不完整"
        }
        val payload = JSONObject()
            .put("version", CredentialEnvelope.VERSION)
            .put("id", UUID.randomUUID().toString())
            .put("alias", credentials.alias.take(32))
            .put("apiKey", cipher.encrypt(credentials.apiKey.trim()))
            .put("secret", cipher.encrypt(credentials.secretKey.trim()))
            .put("passphrase", cipher.encrypt(credentials.passphrase.trim()))
            .toString()
        dataStore.edit { prefs -> prefs[KEY_CREDENTIALS] = payload }
        hasStored.value = true
    }

    override suspend fun load(): ExchangeCredentials? {
        val raw = dataStore.data.catch { emit(androidx.datastore.preferences.core.emptyPreferences()) }
            .map { it[KEY_CREDENTIALS] }
            .first() ?: run {
            hasStored.value = false
            return null
        }
        return try {
            val root = JSONObject(raw)
            if (root.optInt("version", 0) != CredentialEnvelope.VERSION) return null
            val credentials = ExchangeCredentials(
                apiKey = cipher.decrypt(root.getString("apiKey")),
                secretKey = cipher.decrypt(root.getString("secret")),
                passphrase = cipher.decrypt(root.getString("passphrase")),
                alias = root.optString("alias"),
            )
            hasStored.value = true
            credentials
        } catch (_: Exception) {
            // Corrupted ciphertext or rotated Keystore key: fail closed, never fall back to plaintext.
            null
        }
    }

    override suspend fun clear() {
        dataStore.edit { prefs -> prefs.remove(KEY_CREDENTIALS) }
        hasStored.value = false
    }

    companion object {
        private val KEY_CREDENTIALS = stringPreferencesKey("okx_credentials_encrypted_v1")
    }
}
