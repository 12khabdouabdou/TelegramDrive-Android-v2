package com.tgdrive.core.telegram

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.pdf.PdfRenderer
import android.media.MediaMetadataRetriever
import android.os.ParcelFileDescriptor
import com.tgdrive.core.common.BitmapUtils
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.util.concurrent.atomic.AtomicLong
import java.util.zip.ZipEntry
import java.util.zip.ZipFile

/**
 * Generates compact upload preview thumbnails and prunes stale temporary
 * thumbnail and upload-alias directories from the application cache.
 */
internal class TdLibUploadThumbnailer(
    private val appContext: Context,
) {
    private val lastPruneMs = AtomicLong(0L)

    fun pruneStaleTempDirs() {
        val now = System.currentTimeMillis()
        val prev = lastPruneMs.get()
        if (now - prev < PRUNE_INTERVAL_MS || !lastPruneMs.compareAndSet(prev, now)) return
        val dir = File(appContext.cacheDir, "upload_thumbs")
        if (dir.isDirectory) {
            val cutoff = now - THUMB_TTL_MS
            dir.listFiles()?.forEach { f ->
                if (f.isFile && f.lastModified() < cutoff) {
                    runCatching { f.delete() }
                }
            }
        }
        val aliasRoot = File(appContext.cacheDir, "tdlib_upload_names")
        if (aliasRoot.isDirectory) {
            val aliasCutoff = now - ALIAS_TTL_MS
            aliasRoot.listFiles()?.forEach { f ->
                if (f.lastModified() < aliasCutoff) {
                    runCatching { f.deleteRecursively() }
                }
            }
        }
    }

    fun buildUploadThumbnail(
        localPath: String,
        fileName: String,
        mimeType: String,
    ): Triple<File, Int, Int>? {
        val ext = fileName.substringAfterLast('.', "").lowercase()
        val mime = mimeType.lowercase()
        val rawBmp: Bitmap? = try {
            when {
                mime.startsWith("image/") || ext in IMAGE_THUMB_EXTS -> decodeImageThumb(localPath)
                mime.startsWith("video/") || ext in VIDEO_THUMB_EXTS -> decodeVideoThumb(localPath)
                mime == "application/pdf" || ext == "pdf" -> decodePdfThumb(localPath)
                mime == "application/zip" || ext == "zip" -> decodeZipCoverThumb(localPath)
                else -> null
            }
        } catch (_: Throwable) {
            null
        }
        if (rawBmp == null || rawBmp.isRecycled) return null

        val dir = File(appContext.cacheDir, "upload_thumbs").apply { mkdirs() }
        val outFile = File(dir, "thumb_${System.nanoTime()}.jpg")
        return try {
            val scaled = scaleDownBitmap(rawBmp, 320)
            val w = scaled.width.coerceAtLeast(1)
            val h = scaled.height.coerceAtLeast(1)
            FileOutputStream(outFile).use { fos ->
                scaled.compress(Bitmap.CompressFormat.JPEG, 80, fos)
            }
            if (outFile.length() > MAX_THUMB_FILE_BYTES) {
                FileOutputStream(outFile).use { fos ->
                    scaled.compress(Bitmap.CompressFormat.JPEG, 60, fos)
                }
            }
            if (scaled !== rawBmp && !rawBmp.isRecycled) rawBmp.recycle()
            if (!scaled.isRecycled) scaled.recycle()
            if (outFile.isFile && outFile.length() > 0L) Triple(outFile, w, h) else {
                outFile.delete()
                null
            }
        } catch (_: Throwable) {
            runCatching { outFile.delete() }
            if (!rawBmp.isRecycled) rawBmp.recycle()
            null
        }
    }

    private fun decodeImageThumb(localPath: String): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(localPath, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
        val sample = BitmapUtils.computeInSampleSize(bounds.outWidth, bounds.outHeight, 640)
        val decoded = BitmapFactory.decodeFile(
            localPath,
            BitmapFactory.Options().apply {
                inSampleSize = sample
                inPreferredConfig = Bitmap.Config.ARGB_8888
            },
        ) ?: return null
        return BitmapUtils.applyExifOrientationFromFile(localPath, decoded)
    }

    private fun decodeVideoThumb(localPath: String): Bitmap? {
        val retriever = MediaMetadataRetriever()
        return try {
            retriever.setDataSource(localPath)
            retriever.getFrameAtTime(1_000_000L, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
                ?: retriever.getFrameAtTime(0L, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
        } catch (_: Throwable) {
            null
        } finally {
            runCatching { retriever.release() }
        }
    }

    private fun decodePdfThumb(localPath: String): Bitmap? = synchronized(PDF_RENDER_LOCK) {
        val pfd = ParcelFileDescriptor.open(File(localPath), ParcelFileDescriptor.MODE_READ_ONLY)
        pfd.use { fd ->
            PdfRenderer(fd).use { renderer ->
                if (renderer.pageCount <= 0) return@synchronized null
                renderer.openPage(0).use { page ->
                    val maxDim = 320f
                    val scale = minOf(maxDim / page.width.coerceAtLeast(1), maxDim / page.height.coerceAtLeast(1))
                    val w = (page.width * scale).toInt().coerceIn(48, 320)
                    val h = (page.height * scale).toInt().coerceIn(48, 320)
                    val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
                    Canvas(bmp).drawColor(android.graphics.Color.WHITE)
                    page.render(bmp, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                    bmp
                }
            }
        }
    }

    private fun decodeZipCoverThumb(localPath: String): Bitmap? {
        return ZipFile(File(localPath)).use { zip ->
            val entries = zip.entries()
            var candidate: ZipEntry? = null
            while (entries.hasMoreElements()) {
                val entry = entries.nextElement()
                if (entry.isDirectory) continue
                val ext = entry.name.substringAfterLast('.', "").lowercase()
                if (ext in IMAGE_THUMB_EXTS && entry.size in 1L..MAX_ZIP_COVER_BYTES) {
                    candidate = entry
                    break
                }
            }
            val hit = candidate ?: return@use null
            val bytes = zip.getInputStream(hit).use { input ->
                val buf = ByteArray(16 * 1024)
                val out = ByteArrayOutputStream()
                var total = 0L
                while (true) {
                    val n = input.read(buf)
                    if (n <= 0) break
                    total += n
                    if (total > MAX_ZIP_COVER_BYTES) return@use null
                    out.write(buf, 0, n)
                }
                out.toByteArray()
            } ?: return@use null
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return@use null
            var sample = 1
            while (bounds.outWidth / sample > 640 || bounds.outHeight / sample > 640) {
                sample *= 2
            }
            BitmapFactory.decodeByteArray(
                bytes,
                0,
                bytes.size,
                BitmapFactory.Options().apply {
                    inSampleSize = sample
                    inPreferredConfig = Bitmap.Config.ARGB_8888
                },
            )
        }
    }

    private fun scaleDownBitmap(src: Bitmap, maxDim: Int): Bitmap {
        val w = src.width
        val h = src.height
        if (w <= maxDim && h <= maxDim) return src
        val ratio = minOf(maxDim.toFloat() / w.coerceAtLeast(1), maxDim.toFloat() / h.coerceAtLeast(1))
        val targetW = (w * ratio).toInt().coerceAtLeast(1)
        val targetH = (h * ratio).toInt().coerceAtLeast(1)
        return Bitmap.createScaledBitmap(src, targetW, targetH, true)
    }

    companion object {
        private val PDF_RENDER_LOCK = Any()
        private const val PRUNE_INTERVAL_MS = 30L * 60 * 1000L
        private const val THUMB_TTL_MS = 60L * 60 * 1000L
        private const val ALIAS_TTL_MS = 6L * 60 * 60 * 1000L
        private const val MAX_THUMB_FILE_BYTES = 180 * 1024
        private const val MAX_ZIP_COVER_BYTES = 10L * 1024 * 1024
        private val IMAGE_THUMB_EXTS = setOf("jpg", "jpeg", "png", "webp", "gif", "bmp", "heic", "heif", "avif")
        private val VIDEO_THUMB_EXTS = setOf("mp4", "m4v", "mkv", "mov", "webm", "avi", "3gp")
    }
}
