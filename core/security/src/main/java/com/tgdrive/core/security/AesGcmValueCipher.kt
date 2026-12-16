package com.tgdrive.core.security

import java.security.GeneralSecurityException
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Hardware-keystore friendly AES-256-GCM string codec with per-key AAD binding.
 * Lets AndroidKeyStore generate the IV on encryption (avoiding Keystore restrictions on
 * caller-supplied IVs) and encodes `v2:<base64([1B ivLen | iv | ciphertext+tag])>`.
 */
internal object AesGcmValueCipher {
    private const val PREFIX = "v2:"
    private const val TRANSFORMATION = "AES/GCM/NoPadding"
    private const val TAG_BITS = 128
    private const val MIN_IV_BYTES = 12
    private const val MAX_IV_BYTES = 16

    fun isEncryptedPayload(raw: String?): Boolean =
        raw != null && raw.startsWith(PREFIX)

    fun encrypt(
        plaintext: String,
        key: SecretKey,
        aadKey: String,
    ): String {
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, key)
        cipher.updateAAD(aadKey.toByteArray(Charsets.UTF_8))
        val iv = cipher.iv
            ?: throw GeneralSecurityException("Cipher produced null GCM IV")
        if (iv.size !in MIN_IV_BYTES..MAX_IV_BYTES) {
            throw GeneralSecurityException("Unexpected GCM IV length: ${iv.size}")
        }
        val ciphertext = cipher.doFinal(plaintext.toByteArray(Charsets.UTF_8))
        val payload = ByteArray(1 + iv.size + ciphertext.size)
        payload[0] = iv.size.toByte()
        System.arraycopy(iv, 0, payload, 1, iv.size)
        System.arraycopy(ciphertext, 0, payload, 1 + iv.size, ciphertext.size)
        return PREFIX + Base64.getEncoder().encodeToString(payload)
    }

    fun decrypt(
        encoded: String,
        key: SecretKey,
        aadKey: String,
    ): String {
        if (!encoded.startsWith(PREFIX)) {
            throw GeneralSecurityException("Invalid payload version prefix")
        }
        val raw = Base64.getDecoder().decode(encoded.removePrefix(PREFIX))
        if (raw.size < 1 + MIN_IV_BYTES + 16) {
            throw GeneralSecurityException("Truncated encrypted payload")
        }
        val ivLen = raw[0].toInt() and 0xFF
        if (ivLen !in MIN_IV_BYTES..MAX_IV_BYTES || raw.size <= 1 + ivLen + 16) {
            throw GeneralSecurityException("Invalid GCM IV length in payload: $ivLen")
        }
        val iv = raw.copyOfRange(1, 1 + ivLen)
        val ciphertext = raw.copyOfRange(1 + ivLen, raw.size)
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(TAG_BITS, iv))
        cipher.updateAAD(aadKey.toByteArray(Charsets.UTF_8))
        return String(cipher.doFinal(ciphertext), Charsets.UTF_8)
    }
}
