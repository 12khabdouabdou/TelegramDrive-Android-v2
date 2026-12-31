package com.tgdrive.core.download

import android.net.Uri
import android.os.StatFs
import java.io.File

/**
 * Staging directory, durable share-file cleanup, and free-space verification helpers
 * extracted from [UploadManager].
 */
internal object UploadStagingCleaner {
    const val STAGING_DIR_NAME = "upload_staging"
    const val DURABLE_SHARE_DIR_NAME = "pending_share_uploads"
    const val SHARE_STALE_STAGING_MS = 60L * 60 * 1000
    const val ORPHAN_SHARE_TTL_MS = 7L * 24 * 60 * 60 * 1000
    const val FREE_SPACE_SAFETY_BYTES = 64L * 1024 * 1024

    fun hasEnoughDiskSpace(dir: File, requiredBytes: Long): Boolean {
        if (requiredBytes <= 0L) return true
        val available = try {
            StatFs(dir.absolutePath).availableBytes.takeIf { it > 0L } ?: dir.usableSpace
        } catch (_: Throwable) {
            dir.usableSpace
        }
        return available >= requiredBytes + FREE_SPACE_SAFETY_BYTES
    }

    fun cleanupDurableShareFiles(filesDir: File, spec: UploadRetrySpec?) {
        val uris: List<Uri> = when (spec) {
            is UploadRetrySpec.SingleFile -> listOf(spec.file.uri)
            is UploadRetrySpec.UrisZip -> spec.files.map { it.uri }
            is UploadRetrySpec.FolderZip, null -> emptyList()
        }
        if (uris.isEmpty()) return
        val durableDir = runCatching { File(filesDir, DURABLE_SHARE_DIR_NAME).canonicalFile }.getOrNull() ?: return
        uris.forEach { uri ->
            if (uri.scheme == "file") {
                runCatching {
                    val f = uri.path?.let(::File)?.canonicalFile
                    if (f != null && f.parentFile == durableDir) {
                        f.delete()
                    }
                }
            }
        }
    }

    fun purgeStaleStaging(
        cacheDir: File,
        activeStagingDirs: Set<String>,
        startupTimeMs: Long,
    ) {
        val uploadDir = File(cacheDir, STAGING_DIR_NAME)
        if (uploadDir.isDirectory) {
            uploadDir.listFiles()?.forEach { child ->
                if (child.name in activeStagingDirs || child.lastModified() > startupTimeMs) {
                    return@forEach
                }
                runCatching { child.deleteRecursively() }
            }
        }
        val shareCutoff = System.currentTimeMillis() - SHARE_STALE_STAGING_MS
        for (dirName in listOf("share_staging", "saf_drafts")) {
            val staleDir = File(cacheDir, dirName)
            if (staleDir.isDirectory) {
                staleDir.listFiles()?.forEach { child ->
                    if (child.lastModified() < shareCutoff) {
                        runCatching { child.deleteRecursively() }
                    }
                }
            }
        }
    }

    fun purgeOrphanedDurableShareFiles(
        filesDir: File,
        retrySpecs: Collection<UploadRetrySpec>,
    ) {
        val durableDir = runCatching { File(filesDir, DURABLE_SHARE_DIR_NAME) }.getOrNull() ?: return
        if (!durableDir.isDirectory) return
        val referenced = HashSet<String>()
        retrySpecs.forEach { spec ->
            val uris: List<Uri> = when (spec) {
                is UploadRetrySpec.SingleFile -> listOf(spec.file.uri)
                is UploadRetrySpec.UrisZip -> spec.files.map { it.uri }
                is UploadRetrySpec.FolderZip -> emptyList()
            }
            uris.forEach { uri ->
                if (uri.scheme == "file") {
                    runCatching { uri.path?.let(::File)?.canonicalPath }.getOrNull()?.let { referenced.add(it) }
                }
            }
        }
        val cutoff = System.currentTimeMillis() - ORPHAN_SHARE_TTL_MS
        durableDir.listFiles()?.forEach { child ->
            if (!child.isFile) return@forEach
            val canonical = runCatching { child.canonicalPath }.getOrNull() ?: return@forEach
            if (canonical !in referenced && child.lastModified() < cutoff) {
                runCatching { child.delete() }
            }
        }
    }
}
