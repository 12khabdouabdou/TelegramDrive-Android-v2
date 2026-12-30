package com.tgdrive.core.security

import android.content.Context
import android.os.Build
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyPermanentlyInvalidatedException
import android.security.keystore.KeyProperties
import androidx.annotation.RequiresApi
import androidx.biometric.BiometricManager
import androidx.biometric.BiometricPrompt
import androidx.core.content.ContextCompat
import androidx.fragment.app.FragmentActivity
import com.tgdrive.core.common.Log
import dagger.hilt.android.qualifiers.ApplicationContext
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Wrapper around [BiometricPrompt] so ViewModels can request biometric
 * unlock with a one-shot callback.
 *
 * Uses Class 3 (`BIOMETRIC_STRONG`) and hardware-backed `CryptoObject` binding
 * on Android 11+ (API 30+) when available.
 */
@Singleton
class BiometricHelper @Inject constructor(
    @ApplicationContext private val ctx: Context,
) {

    enum class Availability { AVAILABLE, NO_HARDWARE, NOT_ENROLLED, UNAVAILABLE }

    private fun allowedAuthenticators(): Int =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            BiometricManager.Authenticators.BIOMETRIC_STRONG or
                BiometricManager.Authenticators.DEVICE_CREDENTIAL
        } else {
            BiometricManager.Authenticators.BIOMETRIC_WEAK or
                BiometricManager.Authenticators.DEVICE_CREDENTIAL
        }

    fun availability(): Availability {
        val bm = BiometricManager.from(ctx)
        return when (bm.canAuthenticate(allowedAuthenticators())) {
            BiometricManager.BIOMETRIC_SUCCESS -> Availability.AVAILABLE
            BiometricManager.BIOMETRIC_ERROR_NO_HARDWARE -> Availability.NO_HARDWARE
            BiometricManager.BIOMETRIC_ERROR_NONE_ENROLLED -> Availability.NOT_ENROLLED
            else -> Availability.UNAVAILABLE
        }
    }

    /**
     * Prompt the user for biometric unlock. Calls [onSuccess] or [onError].
     * Must be called from the main thread; caller must pass the current
     * [FragmentActivity].
     */
    fun authenticate(
        activity: FragmentActivity,
        title: String,
        subtitle: String,
        onSuccess: () -> Unit,
        onError: (String) -> Unit,
    ) {
        val executor = ContextCompat.getMainExecutor(activity)
        var boundCrypto = buildCryptoObjectIfSupported()
        val prompt = BiometricPrompt(
            activity,
            executor,
            object : BiometricPrompt.AuthenticationCallback() {
                override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {
                    if (boundCrypto != null) {
                        val proved = runCatching {
                            val cipher = result.cryptoObject?.cipher ?: return@runCatching false
                            cipher.doFinal(byteArrayOf(0))
                            true
                        }.getOrDefault(false)
                        if (!proved) {
                            onError("Biometric cryptographic verification failed")
                            return
                        }
                    }
                    onSuccess()
                }

                override fun onAuthenticationError(errorCode: Int, errString: CharSequence) {
                    Log.w("Biometric error $errorCode: $errString")
                    onError(errString.toString())
                }

                override fun onAuthenticationFailed() {
                    /* user can retry */
                }
            },
        )
        val info = BiometricPrompt.PromptInfo.Builder()
            .setTitle(title)
            .setSubtitle(subtitle)
            .setAllowedAuthenticators(allowedAuthenticators())
            .build()
        val cryptoObject = boundCrypto
        if (cryptoObject != null) {
            try {
                prompt.authenticate(info, cryptoObject)
            } catch (e: IllegalArgumentException) {
                Log.w("BiometricHelper: CryptoObject rejected by OEM prompt, falling back", e)
                boundCrypto = null
                prompt.authenticate(info)
            }
        } else {
            prompt.authenticate(info)
        }
    }

    private fun buildCryptoObjectIfSupported(): BiometricPrompt.CryptoObject? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return null
        val bm = BiometricManager.from(ctx)
        if (bm.canAuthenticate(BiometricManager.Authenticators.BIOMETRIC_STRONG) != BiometricManager.BIOMETRIC_SUCCESS) {
            return null
        }
        return runCatching {
            createCryptoObjectApi30(recreate = false)
        }.recoverCatching { err ->
            if (err is KeyPermanentlyInvalidatedException) {
                createCryptoObjectApi30(recreate = true)
            } else {
                throw err
            }
        }.onFailure { err ->
            Log.w("BiometricHelper: CryptoObject unavailable, falling back to strong prompt", err)
        }.getOrNull()
    }

    @RequiresApi(Build.VERSION_CODES.R)
    private fun createCryptoObjectApi30(recreate: Boolean): BiometricPrompt.CryptoObject {
        val keyStore = KeyStore.getInstance(KEYSTORE_PROVIDER).apply { load(null) }
        if (recreate && keyStore.containsAlias(BIOMETRIC_KEY_ALIAS)) {
            keyStore.deleteEntry(BIOMETRIC_KEY_ALIAS)
        }
        val secretKey = if (keyStore.containsAlias(BIOMETRIC_KEY_ALIAS)) {
            keyStore.getKey(BIOMETRIC_KEY_ALIAS, null) as SecretKey
        } else {
            val spec = KeyGenParameterSpec.Builder(
                BIOMETRIC_KEY_ALIAS,
                KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT,
            )
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .setUserAuthenticationRequired(true)
                .setUserAuthenticationParameters(
                    0,
                    KeyProperties.AUTH_BIOMETRIC_STRONG or KeyProperties.AUTH_DEVICE_CREDENTIAL,
                )
                .setInvalidatedByBiometricEnrollment(true)
                .build()
            KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, KEYSTORE_PROVIDER).run {
                init(spec)
                generateKey()
            }
        }
        val cipher = Cipher.getInstance("AES/GCM/NoPadding").apply {
            init(Cipher.ENCRYPT_MODE, secretKey)
        }
        return BiometricPrompt.CryptoObject(cipher)
    }

    companion object {
        private const val KEYSTORE_PROVIDER = "AndroidKeyStore"
        private const val BIOMETRIC_KEY_ALIAS = "tgdrive_biometric_auth_key_v1"
    }
}
