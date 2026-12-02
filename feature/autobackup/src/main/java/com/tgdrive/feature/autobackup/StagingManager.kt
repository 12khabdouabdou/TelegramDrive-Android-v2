package com.tgdrive.feature.autobackup

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.media.ExifInterface
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.os.StatFs
import androidx.annotation.OptIn
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.util.UnstableApi
import androidx.media3.transformer.Composition
import androidx.media3.transformer.ExportException
import androidx.media3.transformer.ExportResult
import androidx.media3.transformer.Transformer
import com.tgdrive.core.common.Log
import com.tgdrive.core.datastore.BackupQuality
import com.tgdrive.core.security.BackupCrypto
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import java.io.File
import java.io.FileOutputStream
import java.security.DigestInputStream
import java.security.MessageDigest
import java.text.SimpleDateFormat
import java.util.Locale
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Centralizes lifecycle, disk-space checks, Storage Saver image compression,
 * EXIF capture-date extraction, and optional AES-256-GCM encryption for staged
 * AutoBackup files in app cache.
 */
@Singleton
class StagingManager @Inject constructor(
    @ApplicationContext private val ctx: Context,
    private val backupCrypto: BackupCrypto,
) {

    data class MediaDimensions(
        val durationMs: Long = 0L,
        val width: Int = 0,
        val height: Int = 0,
    )

    sealed class StageOutcome {
        data class Ready(
            val path: String,
            val effectiveName: String,
            val effectiveMime: String,
            val effectiveSize: Long,
            val wasCompressed: Boolean = false,
            val wasEncrypted: Boolean = false,
            val plaintextSha256: String? = null,
        ) : StageOutcome()

        data class Failed(
            val reason: String,
            val retryable: Boolean = true,
        ) : StageOutcome()
    }

    private val stagingDir: File by lazy {
        File(ctx.cacheDir, "backup_staging").apply { mkdirs() }
    }

    fun hasEnoughDiskSpace(requiredBytes: Long): Boolean {
        if (requiredBytes <= 0L) return true
        return try {
            stagingDir.mkdirs()
            val available = StatFs(stagingDir.path).availableBytes.takeIf { it > 0L }
                ?: stagingDir.usableSpace
            available >= requiredBytes + FREE_SPACE_SAFETY_BUFFER_BYTES
        } catch (_: Throwable) {
            true
        }
    }

    private fun sanitizeStagingFileName(displayName: String): String =
        displayName.substringAfterLast('/').substringAfterLast('\\')
            .replace('\u0000', '_')
            .trim()
            .ifBlank { "file_${System.currentTimeMillis()}" }

    private fun allocateTaskDir(): File =
        File(stagingDir, "${System.currentTimeMillis()}_${java.util.UUID.randomUUID().toString().take(8)}")
            .apply { mkdirs() }

    /**
     * Copy a SAF document to a clean filename inside a unique staging subdirectory.
     * Returns the absolute path, or null on failure (e.g. URI no longer accessible).
     */
    fun stage(uriStr: String, displayName: String): String? {
        val uri = try { Uri.parse(uriStr) } catch (_: Throwable) { return null }
        val cleanName = sanitizeStagingFileName(displayName)
        val taskDir = allocateTaskDir()
        val target = File(taskDir, cleanName)
        return try {
            val input = ctx.contentResolver.openInputStream(uri) ?: run {
                Log.w("StagingManager: openInputStream returned null for '$displayName'")
                runCatching { taskDir.deleteRecursively() }
                return null
            }
            input.use { src ->
                FileOutputStream(target).use { dst -> src.copyTo(dst, bufferSize = STAGE_COPY_BUFFER_BYTES) }
            }
            target.absolutePath
        } catch (e: CancellationException) {
            runCatching { taskDir.deleteRecursively() }
            throw e
        } catch (t: Throwable) {
            Log.w("StagingManager: stage failed for '$displayName'", t)
            runCatching { taskDir.deleteRecursively() }
            null
        }
    }

    fun stageForUpload(
        uriStr: String,
        displayName: String,
        mimeType: String,
        expectedSize: Long,
        quality: BackupQuality,
        encrypt: Boolean,
    ): StageOutcome {
        val cleanName = sanitizeStagingFileName(displayName)
        val willCompress = quality == BackupQuality.STORAGE_SAVER &&
            (
                shouldTryStorageSaver(cleanName, mimeType, expectedSize) ||
                    shouldTryVideoStorageSaver(cleanName, mimeType, expectedSize)
                )

        if (encrypt && !willCompress) {
            val neededBytes = expectedSize + (expectedSize / 50L) + 65_536L
            if (!hasEnoughDiskSpace(neededBytes)) {
                return StageOutcome.Failed("Not enough free cache storage to stage file", retryable = false)
            }
            val encName = if (BackupCrypto.isEncryptedFileName(cleanName)) cleanName else "$cleanName${BackupCrypto.ENCRYPTED_EXT}"
            val taskDir = allocateTaskDir()
            val encFile = File(taskDir, encName)
            val uri = try { Uri.parse(uriStr) } catch (_: Throwable) {
                runCatching { taskDir.deleteRecursively() }
                return StageOutcome.Failed("Could not read file from device storage", retryable = true)
            }
            val input = try {
                ctx.contentResolver.openInputStream(uri)
            } catch (t: Throwable) {
                Log.w("StagingManager: openInputStream failed for '$displayName'", t)
                null
            } ?: run {
                runCatching { taskDir.deleteRecursively() }
                return StageOutcome.Failed("Could not read file from device storage", retryable = true)
            }
            return try {
                val md = MessageDigest.getInstance("SHA-256")
                DigestInputStream(input, md).use { digestIn ->
                    backupCrypto.encryptInputStreamWithBackupSettings(
                        input = digestIn,
                        outputFile = encFile,
                        totalBytes = expectedSize,
                    )
                }
                StageOutcome.Ready(
                    path = encFile.absolutePath,
                    effectiveName = encName,
                    effectiveMime = "application/octet-stream",
                    effectiveSize = encFile.length(),
                    wasCompressed = false,
                    wasEncrypted = true,
                    plaintextSha256 = toHex(md.digest()),
                )
            } catch (e: CancellationException) {
                runCatching { taskDir.deleteRecursively() }
                throw e
            } catch (t: Throwable) {
                runCatching { taskDir.deleteRecursively() }
                StageOutcome.Failed("Encryption failed: ${t.message ?: t.javaClass.simpleName}", retryable = false)
            }
        }

        val neededBytes = if (encrypt) expectedSize * 2L else expectedSize
        if (!hasEnoughDiskSpace(neededBytes)) {
            return StageOutcome.Failed("Not enough free cache storage to stage file", retryable = false)
        }

        val uri = try { Uri.parse(uriStr) } catch (_: Throwable) {
            return StageOutcome.Failed("Could not read file from device storage", retryable = true)
        }
        val taskDir = allocateTaskDir()
        var currentFile = File(taskDir, cleanName)
        val input = try {
            ctx.contentResolver.openInputStream(uri)
        } catch (t: Throwable) {
            Log.w("StagingManager: openInputStream failed for '$displayName'", t)
            null
        } ?: run {
            runCatching { taskDir.deleteRecursively() }
            return StageOutcome.Failed("Could not read file from device storage", retryable = true)
        }
        val plaintextSha = try {
            val md = MessageDigest.getInstance("SHA-256")
            DigestInputStream(input, md).use { src ->
                FileOutputStream(currentFile).use { dst ->
                    src.copyTo(dst, bufferSize = STAGE_COPY_BUFFER_BYTES)
                }
            }
            toHex(md.digest())
        } catch (e: CancellationException) {
            runCatching { taskDir.deleteRecursively() }
            throw e
        } catch (t: Throwable) {
            Log.w("StagingManager: stage copy failed for '$displayName'", t)
            runCatching { taskDir.deleteRecursively() }
            return StageOutcome.Failed("Could not read file from device storage", retryable = true)
        }

        var effectiveName = cleanName
        var effectiveMime = mimeType.ifBlank { "application/octet-stream" }
        var wasCompressed = false

        if (quality == BackupQuality.STORAGE_SAVER && shouldTryStorageSaver(cleanName, mimeType, currentFile.length())) {
            val compressed = runCatching { compressImageFile(currentFile) }.getOrNull()
            if (compressed != null && compressed.length() in 1L until currentFile.length()) {
                currentFile.delete()
                effectiveName = "${cleanName.substringBeforeLast('.')}.jpg"
                val finalCompressed = File(taskDir, effectiveName)
                if (finalCompressed.exists()) finalCompressed.delete()
                if (compressed.renameTo(finalCompressed)) {
                    currentFile = finalCompressed
                } else {
                    compressed.copyTo(finalCompressed, overwrite = true)
                    compressed.delete()
                    currentFile = finalCompressed
                }
                effectiveMime = "image/jpeg"
                wasCompressed = true
            } else {
                compressed?.delete()
            }
        } else if (quality == BackupQuality.STORAGE_SAVER && shouldTryVideoStorageSaver(cleanName, mimeType, currentFile.length())) {
            val transcoded = runCatching { transcodeVideoIfStorageSaver(currentFile, effectiveMime, cleanName) }.getOrNull()
            if (transcoded != null && transcoded.length() in 1L until currentFile.length()) {
                currentFile.delete()
                effectiveName = "${cleanName.substringBeforeLast('.')}.mp4"
                val finalVideo = File(taskDir, effectiveName)
                if (finalVideo.exists()) finalVideo.delete()
                if (transcoded.renameTo(finalVideo)) {
                    currentFile = finalVideo
                } else {
                    transcoded.copyTo(finalVideo, overwrite = true)
                    transcoded.delete()
                    currentFile = finalVideo
                }
                effectiveMime = "video/mp4"
                wasCompressed = true
            } else {
                transcoded?.delete()
            }
        }

        if (encrypt) {
            val encName = if (BackupCrypto.isEncryptedFileName(effectiveName)) effectiveName else "$effectiveName${BackupCrypto.ENCRYPTED_EXT}"
            val encFile = File(taskDir, encName)
            return try {
                backupCrypto.encryptFileWithBackupSettings(currentFile, encFile)
                currentFile.delete()
                StageOutcome.Ready(
                    path = encFile.absolutePath,
                    effectiveName = encName,
                    effectiveMime = "application/octet-stream",
                    effectiveSize = encFile.length(),
                    wasCompressed = wasCompressed,
                    wasEncrypted = true,
                    plaintextSha256 = plaintextSha,
                )
            } catch (e: CancellationException) {
                runCatching { taskDir.deleteRecursively() }
                throw e
            } catch (t: Throwable) {
                runCatching { taskDir.deleteRecursively() }
                StageOutcome.Failed("Encryption failed: ${t.message ?: t.javaClass.simpleName}", retryable = false)
            }
        }

        return StageOutcome.Ready(
            path = currentFile.absolutePath,
            effectiveName = effectiveName,
            effectiveMime = effectiveMime,
            effectiveSize = currentFile.length(),
            wasCompressed = wasCompressed,
            wasEncrypted = false,
            plaintextSha256 = plaintextSha,
        )
    }

    fun extractCaptureTimestampMs(
        uriStr: String,
        mimeType: String,
        fallbackLastModified: Long,
    ): Long {
        val isImage = mimeType.startsWith("image/", ignoreCase = true)
        if (isImage) {
            runCatching {
                val uri = Uri.parse(uriStr)
                ctx.contentResolver.openInputStream(uri)?.use { input ->
                    val exif = ExifInterface(input)
                    val raw = exif.getAttribute(ExifInterface.TAG_DATETIME_ORIGINAL)
                        ?: exif.getAttribute(ExifInterface.TAG_DATETIME_DIGITIZED)
                        ?: exif.getAttribute(ExifInterface.TAG_DATETIME)
                    if (!raw.isNullOrBlank()) {
                        val parsed = SimpleDateFormat("yyyy:MM:dd HH:mm:ss", Locale.US).parse(raw.trim())
                        if (parsed != null && parsed.time > 0L) {
                            return parsed.time
                        }
                    }
                }
            }
        }
        return if (fallbackLastModified > 0L) fallbackLastModified else System.currentTimeMillis()
    }

    /** Extract `(latitude, longitude)` from EXIF GPS tags when available, else null. */
    fun extractExifLatLng(
        uriStr: String,
        mimeType: String,
    ): Pair<Double, Double>? {
        val lowerMime = mimeType.lowercase(Locale.US)
        if (lowerMime.isNotEmpty() && !lowerMime.startsWith("image/")) return null
        return runCatching {
            val uri = Uri.parse(uriStr)
            ctx.contentResolver.openInputStream(uri)?.use { input ->
                val exif = ExifInterface(input)
                val latLong = FloatArray(2)
                @Suppress("DEPRECATION")
                if (exif.getLatLong(latLong)) {
                    latLong[0].toDouble() to latLong[1].toDouble()
                } else {
                    null
                }
            }
        }.getOrNull()
    }

    /** Extract `(durationMs, width, height)` for video/image items when available. */
    fun extractMediaMetadata(
        uriStr: String,
        mimeType: String,
    ): MediaDimensions? {
        val lowerMime = mimeType.lowercase(Locale.US)
        val isVideo = lowerMime.startsWith("video/")
        val isImage = lowerMime.startsWith("image/")
        if (!isVideo && !isImage) return null
        return runCatching {
            val uri = Uri.parse(uriStr)
            if (isVideo) {
                val retriever = MediaMetadataRetriever()
                try {
                    if (uri.scheme == "file" || uri.scheme.isNullOrBlank()) {
                        retriever.setDataSource(uri.path ?: uriStr)
                    } else {
                        retriever.setDataSource(ctx, uri)
                    }
                    val durationMs = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)
                        ?.toLongOrNull()?.coerceAtLeast(0L) ?: 0L
                    val w = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)
                        ?.toIntOrNull()?.coerceAtLeast(0) ?: 0
                    val h = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)
                        ?.toIntOrNull()?.coerceAtLeast(0) ?: 0
                    val rot = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION)
                        ?.toIntOrNull() ?: 0
                    val (finalW, finalH) = if (rot == 90 || rot == 270) h to w else w to h
                    MediaDimensions(durationMs = durationMs, width = finalW, height = finalH)
                } finally {
                    runCatching { retriever.release() }
                }
            } else {
                ctx.contentResolver.openInputStream(uri)?.use { input ->
                    val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                    BitmapFactory.decodeStream(input, null, opts)
                    MediaDimensions(
                        durationMs = 0L,
                        width = opts.outWidth.coerceAtLeast(0),
                        height = opts.outHeight.coerceAtLeast(0),
                    )
                }
            }
        }.getOrNull()
    }

    private fun shouldTryVideoStorageSaver(name: String, mime: String, sizeBytes: Long): Boolean {
        if (sizeBytes < VIDEO_STORAGE_SAVER_MIN_BYTES) return false
        val lowerMime = mime.lowercase(Locale.US)
        val lowerName = name.lowercase(Locale.US)
        return lowerMime.startsWith("video/") ||
            lowerName.endsWith(".mp4") || lowerName.endsWith(".mov") ||
            lowerName.endsWith(".mkv") || lowerName.endsWith(".m4v")
    }

    @OptIn(UnstableApi::class)
    internal fun transcodeVideoIfStorageSaver(
        source: File,
        mimeType: String,
        fileName: String,
    ): File? {
        if (!source.isFile || !shouldTryVideoStorageSaver(fileName, mimeType, source.length())) return null
        val parent = source.parentFile ?: stagingDir
        val outFile = File(parent, "saver_vid_${source.nameWithoutExtension}.mp4")
        val latch = CountDownLatch(1)
        val succeeded = AtomicBoolean(false)
        val activeTransformer = AtomicReference<Transformer?>(null)
        val mainHandler = Handler(Looper.getMainLooper())
        mainHandler.post {
            runCatching {
                val transformer = Transformer.Builder(ctx)
                    .setVideoMimeType(MimeTypes.VIDEO_H264)
                    .setAudioMimeType(MimeTypes.AUDIO_AAC)
                    .addListener(
                        object : Transformer.Listener {
                            override fun onCompleted(composition: Composition, exportResult: ExportResult) {
                                succeeded.set(true)
                                latch.countDown()
                            }

                            override fun onError(
                                composition: Composition,
                                exportResult: ExportResult,
                                exportException: ExportException,
                            ) {
                                Log.w("StagingManager: Media3 Transformer error", exportException)
                                succeeded.set(false)
                                latch.countDown()
                            }
                        },
                    )
                    .build()
                activeTransformer.set(transformer)
                transformer.start(MediaItem.fromUri(Uri.fromFile(source)), outFile.absolutePath)
            }.onFailure { t ->
                Log.w("StagingManager: Media3 Transformer start failed", t)
                latch.countDown()
            }
        }
        val finished = try {
            latch.await(180L, TimeUnit.SECONDS)
        } catch (e: InterruptedException) {
            Thread.currentThread().interrupt()
            mainHandler.post { runCatching { activeTransformer.get()?.cancel() } }
            outFile.delete()
            return null
        }
        if (!finished || !succeeded.get() || !outFile.isFile || outFile.length() <= 0L) {
            if (!finished) {
                mainHandler.post { runCatching { activeTransformer.get()?.cancel() } }
            }
            outFile.delete()
            return null
        }
        return outFile
    }

    /** Delete a staging file (and its per-file staging parent directory if inside [stagingDir]). */
    fun release(path: String?) {
        if (path == null) return
        runCatching {
            val f = File(path)
            val parent = f.parentFile
            if (parent != null && parent.parentFile == stagingDir) {
                parent.deleteRecursively()
            } else {
                f.delete()
            }
        }
    }

    /**
     * Delete all staging files/subdirs older than [maxAgeMs]. Called at the start
     * of every backup run to clean up files left behind by crashed runs.
     */
    fun purgeStale(maxAgeMs: Long = 60L * 60 * 1000) {
        if (!stagingDir.exists()) return
        val cutoff = System.currentTimeMillis() - maxAgeMs
        var purged = 0
        stagingDir.listFiles()?.forEach { f ->
            if (f.lastModified() < cutoff) {
                if (f.deleteRecursively()) purged++
            }
        }
        if (purged > 0) Log.i("StagingManager: purged $purged stale staging entry(s)")
    }

    /** Delete every staging file/subdir. Called when the user disables AutoBackup. */
    fun purgeAll() {
        if (!stagingDir.exists()) return
        var purged = 0
        stagingDir.listFiles()?.forEach { f ->
            if (f.deleteRecursively()) purged++
        }
        if (purged > 0) Log.i("StagingManager: purged all ($purged) staging entry(s)")
    }

    private fun shouldTryStorageSaver(name: String, mime: String, sizeBytes: Long): Boolean {
        if (sizeBytes <= STORAGE_SAVER_MIN_BYTES) return false
        val lowerName = name.lowercase(Locale.US)
        val lowerMime = mime.lowercase(Locale.US)
        if (lowerMime.contains("gif") || lowerMime.contains("svg") || lowerName.endsWith(".gif")) return false
        return lowerMime.startsWith("image/") ||
            lowerName.endsWith(".jpg") || lowerName.endsWith(".jpeg") ||
            lowerName.endsWith(".png") || lowerName.endsWith(".webp") ||
            lowerName.endsWith(".heic") || lowerName.endsWith(".heif")
    }

    private fun compressImageFile(source: File): File? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(source.absolutePath, bounds)
        val rawW = bounds.outWidth
        val rawH = bounds.outHeight
        if (rawW <= 0 || rawH <= 0) return null

        var sample = 1
        while ((rawW / sample) > STORAGE_SAVER_MAX_DIM * 2 || (rawH / sample) > STORAGE_SAVER_MAX_DIM * 2) {
            sample *= 2
        }
        val decodeOpts = BitmapFactory.Options().apply { inSampleSize = sample }
        var bitmap = BitmapFactory.decodeFile(source.absolutePath, decodeOpts) ?: return null
        var rotated: Bitmap? = null
        var scaled: Bitmap? = null
        val outFile = File(source.parentFile ?: stagingDir, "${source.name}_saver.jpg")
        try {
            val orientation = runCatching {
                ExifInterface(source.absolutePath).getAttributeInt(
                    ExifInterface.TAG_ORIENTATION,
                    ExifInterface.ORIENTATION_NORMAL,
                )
            }.getOrDefault(ExifInterface.ORIENTATION_NORMAL)

            val degrees = when (orientation) {
                ExifInterface.ORIENTATION_ROTATE_90 -> 90f
                ExifInterface.ORIENTATION_ROTATE_180 -> 180f
                ExifInterface.ORIENTATION_ROTATE_270 -> 270f
                else -> 0f
            }
            var working = bitmap
            if (degrees != 0f) {
                val matrix = Matrix().apply { postRotate(degrees) }
                rotated = Bitmap.createBitmap(working, 0, 0, working.width, working.height, matrix, true)
                working = rotated
            }
            val maxSide = maxOf(working.width, working.height)
            if (maxSide > STORAGE_SAVER_MAX_DIM) {
                val ratio = STORAGE_SAVER_MAX_DIM.toFloat() / maxSide.toFloat()
                val newW = (working.width * ratio).toInt().coerceAtLeast(1)
                val newH = (working.height * ratio).toInt().coerceAtLeast(1)
                scaled = Bitmap.createScaledBitmap(working, newW, newH, true)
                working = scaled
            }
            FileOutputStream(outFile).use { fos ->
                working.compress(Bitmap.CompressFormat.JPEG, STORAGE_SAVER_JPEG_QUALITY, fos)
            }
            runCatching {
                val srcExif = ExifInterface(source.absolutePath)
                val dstExif = ExifInterface(outFile.absolutePath)
                copyExifMetadata(srcExif, dstExif)
                dstExif.saveAttributes()
            }
            return outFile
        } finally {
            if (scaled != null && scaled !== rotated && scaled !== bitmap) scaled.recycle()
            if (rotated != null && rotated !== bitmap) rotated.recycle()
            bitmap.recycle()
        }
    }

    private fun toHex(bytes: ByteArray): String {
        val sb = StringBuilder(bytes.size * 2)
        for (b in bytes) {
            val i = b.toInt() and 0xFF
            sb.append(HEX[(i ushr 4) and 0x0F])
            sb.append(HEX[i and 0x0F])
        }
        return sb.toString()
    }

    internal companion object {
        const val STAGE_COPY_BUFFER_BYTES = 256 * 1024
        const val FREE_SPACE_SAFETY_BUFFER_BYTES = 50L * 1024 * 1024
        const val STORAGE_SAVER_MIN_BYTES = 350_000L
        const val VIDEO_STORAGE_SAVER_MIN_BYTES = 15L * 1024L * 1024L
        const val STORAGE_SAVER_MAX_DIM = 3840
        const val STORAGE_SAVER_JPEG_QUALITY = 85
        val HEX = "0123456789abcdef".toCharArray()

        internal val PRESERVED_EXIF_TAGS = listOf(
            ExifInterface.TAG_DATETIME_ORIGINAL,
            ExifInterface.TAG_DATETIME_DIGITIZED,
            ExifInterface.TAG_DATETIME,
            ExifInterface.TAG_OFFSET_TIME_ORIGINAL,
            ExifInterface.TAG_GPS_LATITUDE,
            ExifInterface.TAG_GPS_LATITUDE_REF,
            ExifInterface.TAG_GPS_LONGITUDE,
            ExifInterface.TAG_GPS_LONGITUDE_REF,
            ExifInterface.TAG_GPS_ALTITUDE,
            ExifInterface.TAG_GPS_ALTITUDE_REF,
            ExifInterface.TAG_GPS_TIMESTAMP,
            ExifInterface.TAG_GPS_DATESTAMP,
            ExifInterface.TAG_MAKE,
            ExifInterface.TAG_MODEL,
        )

        internal fun copyExifMetadata(source: ExifInterface, dest: ExifInterface) {
            for (tag in PRESERVED_EXIF_TAGS) {
                val v = source.getAttribute(tag)
                if (!v.isNullOrBlank()) {
                    dest.setAttribute(tag, v)
                }
            }
        }
    }
}
