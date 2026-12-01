package com.tgdrive.core.security

import java.security.SecureRandom
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * Ephemeral Zero-Knowledge `#k=` share links: generates an independent 256-bit key, encrypts
 * shared payloads with AES-256-GCM before upload, and encodes the key exclusively inside the URL
 * `#k=<base64url>` fragment so Telegram servers never observe the decryption key.
 */
object ZeroKnowledgeShareLink {
    private const val KEY_BYTES = 32
    private const val NONCE_BYTES = 12
    private const val TAG_BITS = 128

    fun generateEphemeralKey(): ByteArray = ByteArray(KEY_BYTES).also { SecureRandom().nextBytes(it) }

    fun buildShareUrl(baseUrl: String, shareKey: ByteArray): String {
        require(shareKey.size == KEY_BYTES) { "Share key must be 32 bytes" }
        val encoded = Base64.getUrlEncoder().withoutPadding().encodeToString(shareKey)
        val cleanBase = baseUrl.substringBefore('#')
        return "$cleanBase#k=$encoded"
    }

    fun extractKeyFromUrl(url: String): ByteArray? {
        val frag = url.substringAfter('#', "")
        if (frag.isBlank()) return null
        val param = frag.split('&').firstOrNull { it.startsWith("k=") } ?: return null
        val raw = param.removePrefix("k=")
        if (raw.isBlank()) return null
        return runCatching {
            val decoded = Base64.getUrlDecoder().decode(raw)
            decoded.takeIf { it.size == KEY_BYTES }
        }.getOrNull()
    }

    fun encryptBlob(plain: ByteArray, shareKey: ByteArray): ByteArray {
        require(shareKey.size == KEY_BYTES) { "Share key must be 32 bytes" }
        val nonce = ByteArray(NONCE_BYTES).also { SecureRandom().nextBytes(it) }
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(shareKey, "AES"), GCMParameterSpec(TAG_BITS, nonce))
        val enc = cipher.doFinal(plain)
        return ByteArray(NONCE_BYTES + enc.size).apply {
            System.arraycopy(nonce, 0, this, 0, NONCE_BYTES)
            System.arraycopy(enc, 0, this, NONCE_BYTES, enc.size)
        }
    }

    fun decryptBlob(blob: ByteArray, shareKey: ByteArray): ByteArray {
        require(shareKey.size == KEY_BYTES) { "Share key must be 32 bytes" }
        require(blob.size > NONCE_BYTES + 16) { "Truncated ZK share payload" }
        val nonce = blob.copyOfRange(0, NONCE_BYTES)
        val ciphertext = blob.copyOfRange(NONCE_BYTES, blob.size)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(shareKey, "AES"), GCMParameterSpec(TAG_BITS, nonce))
        return cipher.doFinal(ciphertext)
    }
}
