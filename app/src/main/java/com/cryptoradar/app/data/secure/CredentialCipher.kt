package com.cryptoradar.app.data.secure

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import java.security.KeyStore
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/** Encrypts/decrypts short credential strings; plaintext only exists transiently in memory. */
interface CredentialCipher {
    fun encrypt(plain: String): String
    fun decrypt(payload: String): String
}

/** Pure envelope helpers so version/format can be unit-tested on the JVM. */
object CredentialEnvelope {
    const val VERSION = 1
    private const val SEPARATOR = ":"

    fun encode(iv: ByteArray, ciphertext: ByteArray, version: Int = VERSION): String =
        listOf(
            version.toString(),
            Base64.getEncoder().encodeToString(iv),
            Base64.getEncoder().encodeToString(ciphertext),
        ).joinToString(SEPARATOR)

    fun decode(payload: String): Decoded? {
        val parts = payload.split(SEPARATOR)
        if (parts.size != 3) return null
        val version = parts[0].toIntOrNull() ?: return null
        if (version != VERSION) return null
        val iv = runCatching { Base64.getDecoder().decode(parts[1]) }.getOrNull() ?: return null
        val cipher = runCatching { Base64.getDecoder().decode(parts[2]) }.getOrNull() ?: return null
        if (iv.size != 12 || cipher.isEmpty()) return null
        return Decoded(version, iv, cipher)
    }

    data class Decoded(val version: Int, val iv: ByteArray, val ciphertext: ByteArray)
}

/**
 * Android Keystore AES-256-GCM cipher. The key never leaves the Keystore; only
 * version + IV + ciphertext are written to local storage.
 */
class AndroidKeystoreCredentialCipher(
    private val alias: String = KEY_ALIAS,
) : CredentialCipher {

    override fun encrypt(plain: String): String {
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, secretKey())
        val encrypted = cipher.doFinal(plain.toByteArray(Charsets.UTF_8))
        return CredentialEnvelope.encode(cipher.iv, encrypted)
    }

    override fun decrypt(payload: String): String {
        val decoded = CredentialEnvelope.decode(payload)
            ?: throw IllegalArgumentException("凭据密文格式无效")
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.DECRYPT_MODE, secretKey(), GCMParameterSpec(GCM_TAG_BITS, decoded.iv))
        val plain = cipher.doFinal(decoded.ciphertext)
        return String(plain, Charsets.UTF_8)
    }

    private fun secretKey(): SecretKey {
        val keyStore = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
        (keyStore.getEntry(alias, null) as? KeyStore.SecretKeyEntry)?.let { return it.secretKey }
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE)
        generator.init(
            KeyGenParameterSpec.Builder(
                alias,
                KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT,
            )
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .setUserAuthenticationRequired(false)
                .build(),
        )
        return generator.generateKey()
    }

    companion object {
        const val ANDROID_KEYSTORE = "AndroidKeyStore"
        const val KEY_ALIAS = "cryptoradar_exchange_credentials_v1"
        const val TRANSFORMATION = "AES/GCM/NoPadding"
        const val GCM_TAG_BITS = 128
    }
}
