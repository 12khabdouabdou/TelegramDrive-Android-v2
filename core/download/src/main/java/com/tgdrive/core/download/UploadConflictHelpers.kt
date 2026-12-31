package com.tgdrive.core.download

import android.webkit.MimeTypeMap
import com.tgdrive.core.security.BackupCrypto
import java.util.Locale

/**
 * Pure filename sanitization, duplicate-conflict naming, MIME guessing, and transient
 * error / FLOOD_WAIT parsing helpers extracted from [UploadManager].
 */
internal object UploadConflictHelpers {
    private val FLOOD_WAIT_REGEX = Regex("""FLOOD_WAIT_(\d+)""", RegexOption.IGNORE_CASE)

    fun parseFloodWaitSeconds(message: String?): Long? {
        if (message.isNullOrBlank()) return null
        return FLOOD_WAIT_REGEX.find(message)?.groupValues?.getOrNull(1)?.toLongOrNull()
    }

    fun isTransientError(t: Throwable): Boolean {
        if (t is java.io.IOException) return true
        val msg = t.message.orEmpty().lowercase(Locale.US)
        return "timeout" in msg ||
            "stalled" in msg ||
            "connection" in msg ||
            "network" in msg ||
            "reset" in msg ||
            "502" in msg ||
            "503" in msg ||
            "500" in msg
    }

    fun sanitizeLeafName(raw: String): String =
        raw.substringAfterLast('/')
            .substringAfterLast('\\')
            .replace('\u0000', '_')
            .trim()
            .ifBlank { "file_${System.currentTimeMillis()}" }

    fun normalizeLogicalName(fileName: String): String =
        DuplicateDetector.canonicalLogicalName(fileName)

    fun logicalFolderKey(virtualPath: String, fileName: String): String =
        "${DuplicateDetector.normalizeVpath(virtualPath)}\u0000${normalizeLogicalName(fileName)}"

    fun claimUniqueName(
        virtualPath: String,
        desiredName: String,
        claimedNames: MutableSet<String>,
    ): String {
        if (claimedNames.add(logicalFolderKey(virtualPath, desiredName))) return desiredName
        val isEnc = BackupCrypto.isEncryptedFileName(desiredName)
        val inner = if (isEnc) BackupCrypto.stripEncryptedExtension(desiredName) else desiredName
        val dot = inner.lastIndexOf('.')
        val stem = if (dot > 0) inner.substring(0, dot) else inner
        val ext = if (dot > 0) inner.substring(dot) else ""
        var index = 1
        while (true) {
            val candidateInner = "$stem ($index)$ext"
            val candidate = if (isEnc) "$candidateInner${BackupCrypto.ENCRYPTED_EXT}" else candidateInner
            if (claimedNames.add(logicalFolderKey(virtualPath, candidate))) return candidate
            index++
        }
    }

    fun guessMimeType(fileName: String): String {
        val ext = fileName.substringAfterLast('.', "").lowercase(Locale.US)
        if (ext.isNotEmpty()) {
            runCatching {
                MimeTypeMap.getSingleton()?.getMimeTypeFromExtension(ext)
            }.getOrNull()?.let { if (it.isNotBlank()) return it }
        }
        return when (ext) {
            "jpg", "jpeg" -> "image/jpeg"
            "png" -> "image/png"
            "webp" -> "image/webp"
            "gif" -> "image/gif"
            "heic", "heif" -> "image/heic"
            "mp4" -> "video/mp4"
            "mkv" -> "video/x-matroska"
            "mov" -> "video/quicktime"
            "webm" -> "video/webm"
            "mp3" -> "audio/mpeg"
            "m4a" -> "audio/mp4"
            "wav" -> "audio/wav"
            "flac" -> "audio/flac"
            "ogg", "opus" -> "audio/ogg"
            "pdf" -> "application/pdf"
            "zip" -> "application/zip"
            "txt", "log", "md" -> "text/plain"
            "json" -> "application/json"
            else -> "application/octet-stream"
        }
    }
}
