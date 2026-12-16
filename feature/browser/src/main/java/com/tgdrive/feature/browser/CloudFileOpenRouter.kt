package com.tgdrive.feature.browser

import com.tgdrive.core.common.FileBucket
import com.tgdrive.core.common.classifyFile
import com.tgdrive.core.common.isHtmlFile
import com.tgdrive.core.common.isTextPreviewable
import com.tgdrive.core.db.entity.FileCacheEntity
import com.tgdrive.core.security.BackupCrypto

/**
 * Canonical tap-routing decision for cloud files across Folder, Home, Search, Categories,
 * and Vault screens so encryption, ZIP, HTML, media, PDF, and text precedence stays unified.
 */
sealed interface CloudFileOpenDecision {
    data object DecryptVault : CloudFileOpenDecision
    data object OpenZip : CloudFileOpenDecision
    data object OpenVideo : CloudFileOpenDecision
    data object OpenImage : CloudFileOpenDecision
    data object OpenAudio : CloudFileOpenDecision
    data object OpenPdf : CloudFileOpenDecision
    data object OpenHtml : CloudFileOpenDecision
    data object OpenText : CloudFileOpenDecision
    data object Fallback : CloudFileOpenDecision
}

fun decideCloudFileOpen(
    file: FileCacheEntity,
    hasVaultPassphrase: Boolean,
): CloudFileOpenDecision {
    val bucket = classifyFile(file.mimeType, file.fileName)
    val isZipArchive = !BackupCrypto.isEncryptedFileName(file.fileName) &&
        bucket == FileBucket.ARCHIVES &&
        file.fileName.endsWith(".zip", ignoreCase = true)
    if (!isZipArchive && (file.isEncryptedVault || BackupCrypto.isEncryptedFileName(file.fileName))) {
        val logicalPlain = BackupCrypto.stripEncryptedExtension(file.fileName)
        return if (isHtmlFile(null, logicalPlain) && hasVaultPassphrase) {
            CloudFileOpenDecision.OpenHtml
        } else {
            CloudFileOpenDecision.DecryptVault
        }
    }
    return when {
        isZipArchive -> CloudFileOpenDecision.OpenZip
        bucket == FileBucket.VIDEOS -> CloudFileOpenDecision.OpenVideo
        bucket == FileBucket.IMAGES -> CloudFileOpenDecision.OpenImage
        bucket == FileBucket.AUDIO -> CloudFileOpenDecision.OpenAudio
        bucket == FileBucket.PDF -> CloudFileOpenDecision.OpenPdf
        isHtmlFile(file.mimeType, file.fileName) -> CloudFileOpenDecision.OpenHtml
        isTextPreviewable(file.mimeType, file.fileName) -> CloudFileOpenDecision.OpenText
        else -> CloudFileOpenDecision.Fallback
    }
}
