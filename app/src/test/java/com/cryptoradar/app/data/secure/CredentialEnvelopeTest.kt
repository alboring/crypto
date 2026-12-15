package com.cryptoradar.app.data.secure

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Test

class CredentialEnvelopeTest {

    @Test
    fun envelopeRoundTripKeepsVersionIvAndCiphertext() {
        val iv = ByteArray(12) { it.toByte() }
        val cipher = "secret-ciphertext".toByteArray()
        val encoded = CredentialEnvelope.encode(iv, cipher)
        val decoded = CredentialEnvelope.decode(encoded)!!
        assertEquals(CredentialEnvelope.VERSION, decoded.version)
        assertArrayEquals(iv, decoded.iv)
        assertArrayEquals(cipher, decoded.ciphertext)
        assertFalse(encoded.contains("apiKey"))
    }

    @Test
    fun invalidVersionMalformedOrWrongIvAreRejected() {
        assertNull(CredentialEnvelope.decode("not-base64"))
        assertNull(CredentialEnvelope.decode("2:AAAA:BBBB"))
        assertNull(CredentialEnvelope.decode("1:AAAA:BBBB"))
        assertNull(CredentialEnvelope.decode(CredentialEnvelope.encode(ByteArray(11), byteArrayOf(1))))
        assertNull(CredentialEnvelope.decode(CredentialEnvelope.encode(ByteArray(12), ByteArray(0))))
    }
}
