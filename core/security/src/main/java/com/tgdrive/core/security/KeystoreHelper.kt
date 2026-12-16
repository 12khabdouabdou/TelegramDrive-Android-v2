package com.tgdrive.core.security

import android.content.Context
import android.content.SharedPreferences
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import com.tgdrive.core.common.Log
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import java.security.GeneralSecurityException
import java.security.KeyStore
import java.security.SecureRandom
import java.util.Base64
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.inject.Inject
import javax.inject.Singleton

data class ApiCredentials(
    val apiId: String,
    val apiHash: String,
)

/**
 * Hardware-backed secure key-value storage built directly on AndroidKeyStore (AES-256-GCM)
 * and standard MODE_PRIVATE SharedPreferences, replacing deprecated Jetpack security-crypto.
 *
 * - Lazily initializes Keystore on first storage access so unit test doubles using
 *   `ContextWrapper(null)` never hit platform Keystore during construction.
 * - Fails closed on [SENSITIVE_KEYS] when Keystore is unavailable.
 * - Verifies a decryption canary on open and increments a single-generation recovery alias
 *   for OEM Keystore/Knox hiccups without infinite reset loops.
 * - Performs a one-time best-effort migration from legacy `tgdrive_secure_prefs`.
 */
@Singleton
open class KeystoreHelper @Inject constructor(
    @ApplicationContext private val context: Context,
) {
    private val storageLock = Any()

    @Volatile
    private var initialized: Boolean = false

    @Volatile
    private var _encryptionAvailable: Boolean = true

    @Volatile
    private var _hadRecoveryReset: Boolean = false

    private var activePrefs: SharedPreferences? = null
    private var activeKey: SecretKey? = null

    val isEncryptionAvailable: Boolean
        get() {
            ensureStorageReady()
            return _encryptionAvailable
        }

    val hadRecoveryReset: Boolean
        get() = _hadRecoveryReset

    private fun ensureStorageReady() {
        if (initialized) return
        synchronized(storageLock) {
            if (initialized) return
            initializeStorageLocked()
            initialized = true
        }
    }

    private fun initializeStorageLocked() {
        try {
            val prefs = context.getSharedPreferences(PREFS_NAME_V2, Context.MODE_PRIVATE)
            val generation = readGenerationLocked()
            val alias = aliasForGeneration(generation)
            val key = getOrCreateKeyLocked(alias)
            ensureCanaryLocked(prefs, key)
            migrateLegacyEncryptedPrefsLocked(prefs, key)
            activePrefs = prefs
            activeKey = key
            _encryptionAvailable = true
        } catch (t: Throwable) {
            if (!isCryptoError(t)) {
                Log.e("KeystoreHelper: storage init failed unexpectedly", t)
                _encryptionAvailable = false
                activeKey = null
                activePrefs = runCatching {
                    context.getSharedPreferences(PREFS_NAME_V2, Context.MODE_PRIVATE)
                }.getOrNull()
                return
            }
            Log.w("KeystoreHelper: Keystore/canary init failed — attempting single recovery", t)
            attemptRecoveryLocked()
        }
    }

    private fun attemptRecoveryLocked(): Boolean {
        val currentGen = readGenerationLocked()
        if (currentGen >= MAX_RECOVERY_GENERATION) {
            Log.e("KeystoreHelper: recovery budget exhausted (gen=$currentGen), failing closed")
            _encryptionAvailable = false
            activeKey = null
            initialized = true
            return false
        }
        val nextGen = currentGen + 1
        _hadRecoveryReset = true
        resetSecureStorageLocked()
        writeGenerationLocked(nextGen)
        return try {
            val prefs = context.getSharedPreferences(PREFS_NAME_V2, Context.MODE_PRIVATE)
            val key = getOrCreateKeyLocked(aliasForGeneration(nextGen))
            ensureCanaryLocked(prefs, key)
            activePrefs = prefs
            activeKey = key
            _encryptionAvailable = true
            initialized = true
            true
        } catch (t: Throwable) {
            Log.e("KeystoreHelper: recovery failed — refusing sensitive plaintext writes", t)
            _encryptionAvailable = false
            activeKey = null
            activePrefs = runCatching {
                context.getSharedPreferences(PREFS_NAME_V2, Context.MODE_PRIVATE)
            }.getOrNull()
            initialized = true
            false
        }
    }

    private fun getOrCreateKeyLocked(alias: String): SecretKey {
        val ks = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
        val existing = ks.getKey(alias, null) as? SecretKey
        if (existing != null) return existing
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE)
        val spec = KeyGenParameterSpec.Builder(
            alias,
            KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT,
        )
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(AES_KEY_BITS)
            .setRandomizedEncryptionRequired(true)
            .build()
        generator.init(spec)
        return generator.generateKey()
    }

    private fun ensureCanaryLocked(prefs: SharedPreferences, key: SecretKey) {
        val existingCanary = prefs.getString(KEY_CANARY, null)
        if (existingCanary != null) {
            val decoded = AesGcmValueCipher.decrypt(existingCanary, key, aadKey = KEY_CANARY)
            if (decoded != CANARY_VALUE) {
                throw GeneralSecurityException("Canary value mismatch")
            }
            return
        }
        val encryptedCanary = AesGcmValueCipher.encrypt(CANARY_VALUE, key, aadKey = KEY_CANARY)
        if (!prefs.edit().putString(KEY_CANARY, encryptedCanary).commit()) {
            throw IllegalStateException("Failed to persist Keystore canary")
        }
    }

    private fun verifyCanaryHealthyLocked(prefs: SharedPreferences, key: SecretKey): Boolean =
        runCatching {
            val existing = prefs.getString(KEY_CANARY, null) ?: return@runCatching false
            AesGcmValueCipher.decrypt(existing, key, aadKey = KEY_CANARY) == CANARY_VALUE
        }.getOrDefault(false)

    @Suppress("DEPRECATION")
    private fun migrateLegacyEncryptedPrefsLocked(prefs: SharedPreferences, key: SecretKey) {
        if (prefs.getBoolean(KEY_MIGRATED_V1, false)) return
        val dataDir = context.applicationInfo?.dataDir
        val legacyFile = dataDir?.let { File(it, "shared_prefs/$LEGACY_PREFS_NAME.xml") }
        if (legacyFile == null || !legacyFile.exists()) {
            prefs.edit().putBoolean(KEY_MIGRATED_V1, true).apply()
            return
        }

        try {
            val masterKey = androidx.security.crypto.MasterKey.Builder(context)
                .setKeyScheme(androidx.security.crypto.MasterKey.KeyScheme.AES256_GCM)
                .build()
            val legacyPrefs = androidx.security.crypto.EncryptedSharedPreferences.create(
                context,
                LEGACY_PREFS_NAME,
                masterKey,
                androidx.security.crypto.EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
                androidx.security.crypto.EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM,
            )
            val editor = prefs.edit()
            var copiedCount = 0
            for ((entryKey, entryValue) in legacyPrefs.all) {
                if (entryKey == KEY_CANARY || entryKey == KEY_MIGRATED_V1) continue
                if (entryValue is String && !prefs.contains(entryKey)) {
                    val encrypted = AesGcmValueCipher.encrypt(entryValue, key, aadKey = entryKey)
                    editor.putString(entryKey, encrypted)
                    copiedCount++
                }
            }
            editor.putBoolean(KEY_MIGRATED_V1, true)
            if (editor.commit()) {
                Log.i("KeystoreHelper: migrated $copiedCount secure entries from legacy prefs")
                deleteLegacyEncryptedStorageLocked()
            }
        } catch (t: Throwable) {
            Log.w("KeystoreHelper: legacy EncryptedSharedPreferences migration failed", t)
            if (isCryptoError(t)) {
                deleteLegacyEncryptedStorageLocked()
                prefs.edit().putBoolean(KEY_MIGRATED_V1, true).apply()
            }
        }
    }

    @Suppress("DEPRECATION")
    private fun deleteLegacyEncryptedStorageLocked() {
        runCatching { context.deleteSharedPreferences(LEGACY_PREFS_NAME) }
        runCatching {
            val ks = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
            val legacyAlias = androidx.security.crypto.MasterKey.DEFAULT_MASTER_KEY_ALIAS
            if (ks.containsAlias(legacyAlias)) {
                ks.deleteEntry(legacyAlias)
            }
        }
    }

    open fun getString(key: String, default: String? = null): String? {
        synchronized(storageLock) {
            ensureStorageReady()
            val prefs = activePrefs ?: return default
            val keyObj = activeKey
            if (!_encryptionAvailable || keyObj == null) {
                if (key in SENSITIVE_KEYS) {
                    Log.e("KeystoreHelper: refusing plaintext fallback read for $key")
                    return default
                }
                val raw = prefs.getString(key, null) ?: return default
                return if (AesGcmValueCipher.isEncryptedPayload(raw)) default else raw
            }
            val raw = prefs.getString(key, null) ?: return default
            if (!AesGcmValueCipher.isEncryptedPayload(raw)) {
                return if (key in SENSITIVE_KEYS) default else raw
            }
            return try {
                AesGcmValueCipher.decrypt(raw, keyObj, aadKey = key)
            } catch (t: Throwable) {
                if (isCryptoError(t) && !verifyCanaryHealthyLocked(prefs, keyObj)) {
                    Log.w("KeystoreHelper: Keystore read corrupted — resetting storage", t)
                    attemptRecoveryLocked()
                } else {
                    Log.w("KeystoreHelper: failed to decrypt entry '$key'", t)
                }
                default
            }
        }
    }

    open fun putString(key: String, value: String): Boolean {
        if (key == KEY_CANARY || key == KEY_MIGRATED_V1) return false
        synchronized(storageLock) {
            ensureStorageReady()
            val prefs = activePrefs ?: return false
            val keyObj = activeKey
            if (!_encryptionAvailable || keyObj == null) {
                if (key in SENSITIVE_KEYS) {
                    Log.e("KeystoreHelper: refusing plaintext fallback write for $key")
                    return false
                }
                return prefs.edit().putString(key, value).commit()
            }
            return try {
                val encrypted = AesGcmValueCipher.encrypt(value, keyObj, aadKey = key)
                prefs.edit().putString(key, encrypted).commit()
            } catch (t: Throwable) {
                if (!isCryptoError(t)) {
                    Log.w("KeystoreHelper: write failed for '$key'", t)
                    return false
                }
                Log.w("KeystoreHelper: crypto write failed — attempting recovery", t)
                if (!attemptRecoveryLocked()) return false
                val retryKey = activeKey ?: return false
                val retryPrefs = activePrefs ?: return false
                runCatching {
                    val encrypted = AesGcmValueCipher.encrypt(value, retryKey, aadKey = key)
                    retryPrefs.edit().putString(key, encrypted).commit()
                }.getOrDefault(false)
            }
        }
    }

    open fun remove(key: String): Boolean {
        if (key == KEY_CANARY || key == KEY_MIGRATED_V1) return false
        synchronized(storageLock) {
            ensureStorageReady()
            val prefs = activePrefs ?: return false
            return runCatching {
                prefs.edit().remove(key).commit()
            }.getOrDefault(false)
        }
    }

    fun getApiCreds(): ApiCredentials? {
        val id = getString(KEY_API_ID) ?: return null
        val hash = getString(KEY_API_HASH) ?: return null
        if (id.isBlank() || hash.isBlank()) return null
        return ApiCredentials(apiId = id, apiHash = hash)
    }

    fun saveApiCreds(apiId: String, apiHash: String): Boolean {
        val okId = putString(KEY_API_ID, apiId.trim())
        val okHash = putString(KEY_API_HASH, apiHash.trim())
        return okId && okHash
    }

    fun tdlibSessionKey(): ByteArray =
        getOrGenerate32ByteKey(KEY_TDLIB_SESSION_KEY, label = "tdlib_session_key")

    open fun localQueueKey(): ByteArray =
        getOrGenerate32ByteKey(KEY_LOCAL_QUEUE_KEY, label = "local_queue_key")

    fun regenerateTdlibSessionKey(): ByteArray {
        Log.i("KeystoreHelper: regenerating TDLib session key (preserving API creds)")
        remove(KEY_TDLIB_SESSION_KEY)
        return tdlibSessionKey()
    }

    fun resetSecureStorage() {
        synchronized(storageLock) {
            resetSecureStorageLocked()
        }
    }

    fun clear() {
        synchronized(storageLock) {
            _hadRecoveryReset = false
            writeGenerationLocked(0)
            resetSecureStorageLocked()
        }
    }

    private fun resetSecureStorageLocked() {
        for (gen in 0..MAX_RECOVERY_GENERATION) {
            val alias = aliasForGeneration(gen)
            runCatching {
                val ks = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
                if (ks.containsAlias(alias)) {
                    ks.deleteEntry(alias)
                    Log.i("KeystoreHelper: deleted keystore alias '$alias'")
                }
            }.onFailure { t ->
                Log.w("KeystoreHelper: failed to delete keystore alias '$alias'", t)
            }
        }
        runCatching {
            context.deleteSharedPreferences(PREFS_NAME_V2)
            Log.i("KeystoreHelper: deleted prefs '$PREFS_NAME_V2'")
        }.onFailure { t ->
            Log.w("KeystoreHelper: deleteSharedPreferences failed", t)
        }
        activeKey = null
        activePrefs = null
        initialized = false
    }

    private fun getOrGenerate32ByteKey(prefKey: String, label: String): ByteArray {
        val existingB64 = getString(prefKey)
        if (existingB64 != null) {
            try {
                val decoded = Base64.getDecoder().decode(existingB64)
                if (decoded.size == 32) return decoded
                Log.w("KeystoreHelper: stored $label invalid length (${decoded.size} bytes) — regenerating")
            } catch (t: Throwable) {
                Log.w("KeystoreHelper: stored $label corrupt — regenerating", t)
            }
        }
        val key = ByteArray(32).also { SecureRandom().nextBytes(it) }
        val ok = putString(prefKey, Base64.getEncoder().encodeToString(key))
        if (!ok) {
            Log.e("KeystoreHelper: failed to persist $label — key is in-memory only")
        }
        return key
    }

    private fun readGenerationLocked(): Int =
        runCatching {
            context.getSharedPreferences(META_PREFS_NAME, Context.MODE_PRIVATE)
                .getInt(KEY_RECOVERY_GENERATION, 0)
        }.getOrDefault(0)

    private fun writeGenerationLocked(generation: Int) {
        runCatching {
            context.getSharedPreferences(META_PREFS_NAME, Context.MODE_PRIVATE)
                .edit()
                .putInt(KEY_RECOVERY_GENERATION, generation)
                .commit()
        }
    }

    private fun aliasForGeneration(generation: Int): String =
        if (generation == 0) KEYSTORE_ALIAS_V2 else "${KEYSTORE_ALIAS_V2}_g$generation"

    private fun isCryptoError(t: Throwable): Boolean {
        var cur: Throwable? = t
        while (cur != null) {
            if (cur is GeneralSecurityException) return true
            val msg = cur.message.orEmpty()
            if (
                msg.contains("Keystore", ignoreCase = true) ||
                msg.contains("AEAD", ignoreCase = true) ||
                msg.contains("Tag mismatch", ignoreCase = true) ||
                msg.contains("BadPadding", ignoreCase = true)
            ) {
                return true
            }
            cur = cur.cause
        }
        return false
    }

    companion object {
        private const val ANDROID_KEYSTORE = "AndroidKeyStore"
        private const val KEYSTORE_ALIAS_V2 = "tgdrive_keystore_aes_v2"
        private const val PREFS_NAME_V2 = "tgdrive_secure_prefs_v2"
        private const val LEGACY_PREFS_NAME = "tgdrive_secure_prefs"
        private const val META_PREFS_NAME = "tgdrive_keystore_meta"
        private const val AES_KEY_BITS = 256

        private const val KEY_CANARY = "__tgdrive_keystore_canary__"
        private const val CANARY_VALUE = "tgdrive_keystore_ok_v2"
        private const val KEY_MIGRATED_V1 = "__tgdrive_migrated_v1__"
        private const val KEY_RECOVERY_GENERATION = "tgdrive_keystore_generation"
        private const val MAX_RECOVERY_GENERATION = 1

        private const val KEY_API_ID = "telegram_api_id"
        private const val KEY_API_HASH = "telegram_api_hash"
        private const val KEY_TDLIB_SESSION_KEY = "tdlib_session_key"
        private const val KEY_LOCAL_QUEUE_KEY = "local_queue_key"
        private const val KEY_PIN_HASH = "access_lock_pin_hash"

        private val SENSITIVE_KEYS = setOf(
            KEY_API_ID,
            KEY_API_HASH,
            KEY_TDLIB_SESSION_KEY,
            KEY_LOCAL_QUEUE_KEY,
            KEY_PIN_HASH,
        )
    }
}
