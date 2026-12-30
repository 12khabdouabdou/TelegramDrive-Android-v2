package com.tgdrive.core.security

import android.content.ContextWrapper
import com.google.common.truth.Truth.assertThat
import org.junit.jupiter.api.Test

class AccessLockManagerTest {

    private fun fakeKeystore(): KeystoreHelper {
        val store = mutableMapOf<String, String>()
        return object : KeystoreHelper(object : ContextWrapper(null) {}) {
            override fun getString(key: String, default: String?): String? = store[key] ?: default
            override fun putString(key: String, value: String): Boolean {
                store[key] = value
                return true
            }
            override fun remove(key: String): Boolean {
                store.remove(key)
                return true
            }
        }
    }

    @Test
    fun `setPassword validates minimum length verifies hash clears and overwrites`() {
        val manager = AccessLockManager(fakeKeystore(), defaultIterations = 1_000)
        assertThat(AccessLockManager.MIN_PASSWORD_LENGTH).isEqualTo(6)
        assertThat(AccessLockManager.PBKDF2_ITERATIONS).isEqualTo(600_000)
        assertThat(manager.hasPassword()).isFalse()
        assertThat(manager.verifyPassword("123456")).isFalse()

        // Short / blank passwords rejected (< 6 chars)
        assertThat(manager.setPassword("12345")).isFalse()
        assertThat(manager.setPassword("      ")).isFalse()
        assertThat(manager.hasPassword()).isFalse()

        // Valid password hashes with random salt and verifies properly (trimmed + unicode safe)
        assertThat(manager.setPassword("  s3cr3t-🔒  ")).isTrue()
        assertThat(manager.hasPassword()).isTrue()
        assertThat(manager.verifyPassword("s3cr3t-🔒")).isTrue()
        assertThat(manager.verifyPassword("wrong-pass")).isFalse()
        assertThat(manager.verifyPassword("")).isFalse()

        // Overwrite replaces old hash
        assertThat(manager.setPassword("987654")).isTrue()
        assertThat(manager.verifyPassword("s3cr3t-🔒")).isFalse()
        assertThat(manager.verifyPassword("987654")).isTrue()

        // Clear removes stored hash
        manager.clearPassword()
        assertThat(manager.hasPassword()).isFalse()
        assertThat(manager.verifyPassword("987654")).isFalse()
    }

    @Test
    fun `verifyPassword supports legacy 4-char 120k hash and enforces exponential lockout`() {
        val ks = fakeKeystore()
        val legacy = AccessLockManager(ks, defaultIterations = 120_000)
        // Store a legacy 4-char hash using the same salt:iterations:hash format
        val salt = ByteArray(16) { it.toByte() }
        val spec = javax.crypto.spec.PBEKeySpec("1234".toCharArray(), salt, 120_000, 256)
        val hash = javax.crypto.SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded
        val hex = { b: ByteArray -> b.joinToString("") { "%02x".format(it) } }
        ks.putString(AccessLockManager.KEY_ACCESS_LOCK_HASH, "${hex(salt)}:120000:${hex(hash)}")
        assertThat(legacy.verifyPassword("1234")).isTrue()

        val fast = AccessLockManager(ks, defaultIterations = 1_000)
        assertThat(fast.setPassword("abcdef")).isTrue()
        val t0 = 1_000_000L
        repeat(AccessLockManager.LOCKOUT_THRESHOLD - 1) { i ->
            assertThat(fast.verifyPassword("wrong!", nowMs = t0 + i)).isFalse()
            assertThat(fast.lockoutRemainingMs(nowMs = t0 + i)).isEqualTo(0L)
        }
        // 5th failure triggers 30s lockout
        assertThat(fast.verifyPassword("wrong!", nowMs = t0 + 10L)).isFalse()
        assertThat(fast.lockoutRemainingMs(nowMs = t0 + 10L)).isEqualTo(AccessLockManager.BASE_LOCKOUT_MS)
        // Even correct password is rejected during lockout
        assertThat(fast.verifyPassword("abcdef", nowMs = t0 + 5_000L)).isFalse()
        // After cooldown expires, correct password succeeds and resets counter
        assertThat(fast.verifyPassword("abcdef", nowMs = t0 + 10L + AccessLockManager.BASE_LOCKOUT_MS)).isTrue()
        assertThat(fast.lockoutRemainingMs(nowMs = t0 + 10L + AccessLockManager.BASE_LOCKOUT_MS)).isEqualTo(0L)
        // Backward clock skew clamps remaining lockout safely
        repeat(AccessLockManager.LOCKOUT_THRESHOLD) { i ->
            fast.verifyPassword("wrong!", nowMs = t0 + 100_000L + i)
        }
        assertThat(fast.lockoutRemainingMs(nowMs = 0L)).isEqualTo(AccessLockManager.MAX_LOCKOUT_MS)
    }

    @Test
    fun `setPassword returns false when keystore write fails`() {
        val failingKeystore = object : KeystoreHelper(object : ContextWrapper(null) {}) {
            override fun putString(key: String, value: String): Boolean = false
        }
        val manager = AccessLockManager(failingKeystore, defaultIterations = 1_000)
        assertThat(manager.setPassword("valid123")).isFalse()
    }

    @Test
    fun `isAppSessionUnlocked enforces lock state and background timeout`() {
        val manager = AccessLockManager(fakeKeystore())

        // Biometric disabled -> always unlocked
        assertThat(
            manager.isAppSessionUnlocked(
                biometricEnabled = false,
                biometricLastBgTimeMs = 1_000L,
                timeoutSeconds = 60,
                nowMs = 999_999L,
            ),
        ).isTrue()

        // Biometric enabled before unlock -> locked
        assertThat(
            manager.isAppSessionUnlocked(
                biometricEnabled = true,
                biometricLastBgTimeMs = 0L,
                timeoutSeconds = 60,
                nowMs = 10_000L,
            ),
        ).isFalse()

        // Explicit unlock -> unlocked while within timeout
        manager.markAppUnlocked()
        assertThat(
            manager.isAppSessionUnlocked(
                biometricEnabled = true,
                biometricLastBgTimeMs = 10_000L,
                timeoutSeconds = 60,
                nowMs = 45_000L,
            ),
        ).isTrue()

        // Elapsed >= timeoutSeconds -> auto-locks session
        assertThat(
            manager.isAppSessionUnlocked(
                biometricEnabled = true,
                biometricLastBgTimeMs = 10_000L,
                timeoutSeconds = 60,
                nowMs = 70_000L,
            ),
        ).isFalse()
        assertThat(manager.isAppSessionUnlocked(biometricEnabled = true)).isFalse()

        // Backward clock skew -> relocks safely
        manager.markAppUnlocked()
        assertThat(
            manager.isAppSessionUnlocked(
                biometricEnabled = true,
                biometricLastBgTimeMs = 50_000L,
                timeoutSeconds = 60,
                nowMs = 40_000L,
            ),
        ).isFalse()

        // Manual lock
        manager.markAppUnlocked()
        manager.markAppLocked()
        assertThat(manager.isAppSessionUnlocked(biometricEnabled = true)).isFalse()
    }
}
