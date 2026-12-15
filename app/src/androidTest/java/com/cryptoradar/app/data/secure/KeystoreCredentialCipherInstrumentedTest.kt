package com.cryptoradar.app.data.secure

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.cryptoradar.app.domain.model.ExchangeCredentials
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * App 2.3 device-only checks: Android Keystore AES-GCM encryption survives a new
 * cipher instance (process restart proxy) and the DataStore only stores ciphertext.
 * NOT executed in JVM CI; run via connectedDebugAndroidTest on a device/emulator.
 */
@RunWith(AndroidJUnit4::class)
class KeystoreCredentialCipherInstrumentedTest {

    @Test
    fun keystoreCipherEncryptsAndDecryptsAcrossInstances() {
        val cipher1 = AndroidKeystoreCredentialCipher()
        val payload = cipher1.encrypt("read-only-api-key")
        assertTrue(payload.startsWith("1:"))
        assertFalse(payload.contains("read-only-api-key"))
        val cipher2 = AndroidKeystoreCredentialCipher()
        assertEquals("read-only-api-key", cipher2.decrypt(payload))
        // A fresh encryption uses a new IV.
        val payload2 = cipher1.encrypt("read-only-api-key")
        assertFalse(payload == payload2)
        assertEquals("read-only-api-key", cipher1.decrypt(payload2))
    }

    @Test
    fun credentialStoreStoresOnlyCiphertextAndClearsOnDisconnect() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val store = DataStoreExchangeCredentialStore(context)
        store.clear()
        val credentials = ExchangeCredentials("api-key-plain", "secret-plain", "pass-plain", "alias")
        store.save(credentials)
        val raw = context.filesDir.resolve("datastore/cryptoradar_credentials.preferences_pb")
        if (raw.exists()) {
            val bytes = raw.readBytes().toString(Charsets.ISO_8859_1)
            assertFalse(bytes.contains("api-key-plain"))
            assertFalse(bytes.contains("secret-plain"))
            assertFalse(bytes.contains("pass-plain"))
        }
        val loaded = store.load()
        assertNotNull(loaded)
        assertEquals("api-key-plain", loaded!!.apiKey)
        assertEquals("secret-plain", loaded.secretKey)
        assertEquals("pass-plain", loaded.passphrase)
        assertEquals("alias", loaded.alias)
        store.clear()
        assertNull(store.load())
    }
}
