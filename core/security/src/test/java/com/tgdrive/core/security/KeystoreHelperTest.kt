package com.tgdrive.core.security

import android.content.ContextWrapper
import com.google.common.truth.Truth.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import java.security.GeneralSecurityException
import javax.crypto.AEADBadTagException
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey

class KeystoreHelperTest {

    private fun generateTestAesKey(): SecretKey =
        KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()

    @Test
    fun `AesGcmValueCipher round-trips with unique IVs and enforces AAD and integrity`() {
        val key = generateTestAesKey()
        val c1 = AesGcmValueCipher.encrypt("secret-token-value", key, aadKey = "telegram_api_hash")
        val c2 = AesGcmValueCipher.encrypt("secret-token-value", key, aadKey = "telegram_api_hash")

        assertThat(AesGcmValueCipher.isEncryptedPayload(c1)).isTrue()
        assertThat(c1).isNotEqualTo(c2)
        assertThat(AesGcmValueCipher.decrypt(c1, key, aadKey = "telegram_api_hash"))
            .isEqualTo("secret-token-value")
        assertThat(AesGcmValueCipher.decrypt(c2, key, aadKey = "telegram_api_hash"))
            .isEqualTo("secret-token-value")

        // Swapping ciphertext across preference keys must fail AAD authentication
        assertThrows<AEADBadTagException> {
            AesGcmValueCipher.decrypt(c1, key, aadKey = "other_key")
        }

        // Tampering with ciphertext must fail GCM tag verification
        val tampered = c1.dropLast(4) + "AAAA"
        assertThrows<GeneralSecurityException> {
            AesGcmValueCipher.decrypt(tampered, key, aadKey = "telegram_api_hash")
        }

        // Missing or truncated payloads are rejected
        assertThrows<GeneralSecurityException> {
            AesGcmValueCipher.decrypt("plaintext", key, aadKey = "telegram_api_hash")
        }
    }

    @Test
    fun `saveApiCreds getApiCreds and tdlibSessionKey delegate through storage contract`() {
        val map = mutableMapOf<String, String>()
        val helper = object : KeystoreHelper(object : ContextWrapper(null) {}) {
            override fun getString(key: String, default: String?): String? = map[key] ?: default
            override fun putString(key: String, value: String): Boolean {
                map[key] = value
                return true
            }
            override fun remove(key: String): Boolean {
                map.remove(key)
                return true
            }
        }

        assertThat(helper.getApiCreds()).isNull()
        assertThat(helper.saveApiCreds("  12345 ", " hash_abc ")).isTrue()
        assertThat(helper.getApiCreds()).isEqualTo(ApiCredentials("12345", "hash_abc"))

        val sessionKey1 = helper.tdlibSessionKey()
        val sessionKey2 = helper.tdlibSessionKey()
        assertThat(sessionKey1).hasLength(32)
        assertThat(sessionKey2).isEqualTo(sessionKey1)

        val localKey = helper.localQueueKey()
        assertThat(localKey).hasLength(32)
        assertThat(localKey).isNotEqualTo(sessionKey1)

        val rotated = helper.regenerateTdlibSessionKey()
        assertThat(rotated).hasLength(32)
        assertThat(helper.tdlibSessionKey()).isEqualTo(rotated)
        assertThat(helper.getApiCreds()).isEqualTo(ApiCredentials("12345", "hash_abc"))
    }
}
