package com.tgdrive.core.security

import java.security.MessageDigest
import java.security.SecureRandom
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.PBEKeySpec
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Manages the user's app-access password/PIN for Private Vault and chosen locked folders.
 *
 * Stored as a salted PBKDF2-HMAC-SHA256 hash in [KeystoreHelper] (separate from the PassVault
 * file encryption passphrase in [BackupCrypto]).
 */
@Singleton
class AccessLockManager internal constructor(
    private val keystoreHelper: KeystoreHelper,
    private val defaultIterations: Int,
) {
    @Inject
    constructor(keystoreHelper: KeystoreHelper) : this(keystoreHelper, PBKDF2_ITERATIONS)

    @Volatile
    private var appSessionUnlocked: Boolean = false

    fun markAppUnlocked() {
        appSessionUnlocked = true
    }

    fun markAppLocked() {
        appSessionUnlocked = false
    }

    fun hadKeystoreRecoveryReset(): Boolean = keystoreHelper.hadRecoveryReset

    /**
     * Returns whether SAF / background entry points may access unlocked content given
     * [biometricEnabled], the last background timestamp, and [timeoutSeconds].
     */
    fun isAppSessionUnlocked(
        biometricEnabled: Boolean,
        biometricLastBgTimeMs: Long = 0L,
        timeoutSeconds: Int = 60,
        nowMs: Long = System.currentTimeMillis(),
    ): Boolean {
        if (!biometricEnabled) return true
        if (!appSessionUnlocked) return false
        if (biometricLastBgTimeMs > 0L) {
            val timeoutMs = timeoutSeconds.coerceAtLeast(0).toLong() * 1000L
            if (nowMs < biometricLastBgTimeMs || (nowMs - biometricLastBgTimeMs) >= timeoutMs) {
                appSessionUnlocked = false
                return false
            }
        }
        return true
    }

    fun hasPassword(): Boolean = !keystoreHelper.getString(KEY_ACCESS_LOCK_HASH).isNullOrBlank()

    fun lockoutRemainingMs(nowMs: Long = System.currentTimeMillis()): Long {
        val lockedUntil = keystoreHelper.getString(KEY_ACCESS_LOCK_LOCKED_UNTIL_MS)?.toLongOrNull() ?: return 0L
        val remaining = lockedUntil - nowMs
        if (remaining <= 0L) return 0L
        return minOf(remaining, MAX_LOCKOUT_MS)
    }

    fun setPassword(password: String): Boolean {
        val clean = password.trim()
        if (clean.length < MIN_PASSWORD_LENGTH) return false
        val salt = ByteArray(SALT_BYTES).also { SecureRandom().nextBytes(it) }
        val chars = clean.toCharArray()
        val hash = try {
            deriveHash(chars, salt, defaultIterations)
        } finally {
            chars.fill('\u0000')
        }
        val encoded = try {
            "${salt.toHex()}:$defaultIterations:${hash.toHex()}"
        } finally {
            salt.fill(0)
            hash.fill(0)
        }
        val saved = keystoreHelper.putString(KEY_ACCESS_LOCK_HASH, encoded)
        if (saved) {
            clearLockoutState()
        }
        return saved
    }

    fun clearPassword() {
        keystoreHelper.remove(KEY_ACCESS_LOCK_HASH)
        clearLockoutState()
    }

    fun verifyPassword(
        candidate: String,
        nowMs: Long = System.currentTimeMillis(),
    ): Boolean {
        if (lockoutRemainingMs(nowMs) > 0L) return false
        val clean = candidate.trim()
        if (clean.isEmpty()) return false
        val stored = keystoreHelper.getString(KEY_ACCESS_LOCK_HASH)?.takeIf { it.isNotBlank() } ?: return false
        val parts = stored.split(':')
        if (parts.size != 3) return false
        val salt = fromHex(parts[0]) ?: return false
        val iterations = parts[1].toIntOrNull()?.takeIf { it in 1_000..1_000_000 } ?: return false
        val expectedHash = fromHex(parts[2]) ?: return false
        val chars = clean.toCharArray()
        val actualHash = try {
            deriveHash(chars, salt, iterations)
        } catch (_: Throwable) {
            return false
        } finally {
            chars.fill('\u0000')
            salt.fill(0)
        }
        val matched = try {
            MessageDigest.isEqual(expectedHash, actualHash)
        } finally {
            expectedHash.fill(0)
            actualHash.fill(0)
        }
        if (matched) {
            clearLockoutState()
        } else {
            recordFailedAttempt(nowMs)
        }
        return matched
    }

    private fun recordFailedAttempt(nowMs: Long) {
        val current = keystoreHelper.getString(KEY_ACCESS_LOCK_FAIL_COUNT)?.toIntOrNull() ?: 0
        val nextCount = current + 1
        keystoreHelper.putString(KEY_ACCESS_LOCK_FAIL_COUNT, nextCount.toString())
        if (nextCount >= LOCKOUT_THRESHOLD) {
            val exponent = (nextCount - LOCKOUT_THRESHOLD).coerceAtMost(5)
            val backoff = minOf(MAX_LOCKOUT_MS, BASE_LOCKOUT_MS * (1L shl exponent))
            keystoreHelper.putString(KEY_ACCESS_LOCK_LOCKED_UNTIL_MS, (nowMs + backoff).toString())
        }
    }

    private fun clearLockoutState() {
        keystoreHelper.remove(KEY_ACCESS_LOCK_FAIL_COUNT)
        keystoreHelper.remove(KEY_ACCESS_LOCK_LOCKED_UNTIL_MS)
    }

    private fun deriveHash(
        password: CharArray,
        salt: ByteArray,
        iterations: Int,
    ): ByteArray {
        val spec = PBEKeySpec(password, salt, iterations, KEY_BITS)
        return try {
            SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded
        } finally {
            spec.clearPassword()
        }
    }

    private fun ByteArray.toHex(): String = joinToString("") { "%02x".format(it) }

    private fun fromHex(hex: String): ByteArray? {
        if (hex.isEmpty() || hex.length % 2 != 0) return null
        return runCatching {
            ByteArray(hex.length / 2) { idx ->
                val hi = Character.digit(hex[idx * 2], 16)
                val lo = Character.digit(hex[idx * 2 + 1], 16)
                require(hi >= 0 && lo >= 0) { "Invalid hex" }
                ((hi shl 4) or lo).toByte()
            }
        }.getOrNull()
    }

    companion object {
        internal const val KEY_ACCESS_LOCK_HASH = "tgdrive_access_lock_hash_v1"
        internal const val KEY_ACCESS_LOCK_FAIL_COUNT = "tgdrive_access_lock_fail_count_v1"
        internal const val KEY_ACCESS_LOCK_LOCKED_UNTIL_MS = "tgdrive_access_lock_locked_until_v1"
        const val MIN_PASSWORD_LENGTH = 6
        const val LOCKOUT_THRESHOLD = 5
        const val BASE_LOCKOUT_MS = 30_000L
        const val MAX_LOCKOUT_MS = 15L * 60_000L
        internal const val PBKDF2_ITERATIONS = 600_000
        private const val SALT_BYTES = 16
        private const val KEY_BITS = 256
    }
}
