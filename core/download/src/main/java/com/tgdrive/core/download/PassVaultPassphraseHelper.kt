package com.tgdrive.core.download

import com.tgdrive.core.security.BackupCrypto
import kotlinx.coroutines.CancellationException

/**
 * Shared PassVault passphrase persistence and cloud-verification logic so feature
 * ViewModels keep trimming, minimum-length validation, verifier publishing, and
 * decrypted thumbnail cache invalidation consistent in one place.
 */
object PassVaultPassphraseHelper {
    const val MIN_PASSPHRASE_LENGTH = 8

    enum class VerifiedSaveOutcome {
        SAVED,
        CLOUD_MISMATCH,
        INVALID_LENGTH,
    }

    data class VerifiedSaveResult(
        val outcome: VerifiedSaveOutcome,
        val hasCloudVerifier: Boolean,
    )

    fun savePassphraseLocally(
        passphrase: String,
        backupCrypto: BackupCrypto,
        mediaThumbnailCache: MediaThumbnailCache? = null,
    ): Boolean {
        val clean = passphrase.trim()
        if (clean.length < MIN_PASSPHRASE_LENGTH) return false
        backupCrypto.setVaultPassphrase(clean)
        mediaThumbnailCache?.clearDecryptedMemoryCache()
        return true
    }

    suspend fun saveVerifiedPassphrase(
        passphrase: String,
        forceReplace: Boolean,
        backupCrypto: BackupCrypto,
        passVaultCloudVerifier: PassVaultCloudVerifier,
        mediaThumbnailCache: MediaThumbnailCache? = null,
    ): VerifiedSaveResult {
        val clean = passphrase.trim()
        if (clean.length < MIN_PASSPHRASE_LENGTH) {
            return VerifiedSaveResult(VerifiedSaveOutcome.INVALID_LENGTH, hasCloudVerifier = false)
        }
        val verify = if (forceReplace) {
            PassVaultCloudVerifier.CloudVerifyResult.NO_CLOUD_VERIFIER
        } else {
            passVaultCloudVerifier.verifyAgainstCloud(clean)
        }
        if (verify == PassVaultCloudVerifier.CloudVerifyResult.MISMATCH) {
            return VerifiedSaveResult(VerifiedSaveOutcome.CLOUD_MISMATCH, hasCloudVerifier = true)
        }
        backupCrypto.setVaultPassphrase(clean)
        mediaThumbnailCache?.clearDecryptedMemoryCache()
        var hasVerifier = verify == PassVaultCloudVerifier.CloudVerifyResult.MATCHED
        if (verify == PassVaultCloudVerifier.CloudVerifyResult.NO_CLOUD_VERIFIER || forceReplace) {
            try {
                passVaultCloudVerifier.publishVerifier(clean)
                hasVerifier = true
            } catch (e: CancellationException) {
                throw e
            } catch (_: Throwable) {
            }
        }
        return VerifiedSaveResult(VerifiedSaveOutcome.SAVED, hasCloudVerifier = hasVerifier)
    }
}
