package com.tgdrive.feature.player

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.media.ExifInterface
import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.tgdrive.core.common.BitmapUtils
import com.tgdrive.core.common.DispatchersProvider
import com.tgdrive.core.common.Log
import com.tgdrive.core.common.PublicDownloadsExporter
import com.tgdrive.core.common.pip.PipController
import com.tgdrive.core.db.dao.FileCacheDao
import com.tgdrive.core.db.dao.TrashEntryDao
import com.tgdrive.core.db.entity.FileCacheEntity
import com.tgdrive.core.db.entity.TrashEntryEntity
import com.tgdrive.core.download.DownloadItem
import com.tgdrive.core.download.DownloadManager
import com.tgdrive.core.download.DownloadStatus
import com.tgdrive.core.download.MediaThumbnailCache
import com.tgdrive.core.download.NormalUploadOptions
import com.tgdrive.core.download.OfflinePinStore
import com.tgdrive.core.download.UploadConflictStrategy
import com.tgdrive.core.download.UploadEncryptionSpec
import com.tgdrive.core.download.UploadFileItem
import com.tgdrive.core.download.UploadManager
import com.tgdrive.core.download.ai.MediaAiIndexer
import com.tgdrive.core.download.sync.CloudSyncManager
import com.tgdrive.core.telegram.TelegramClient
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Locale
import javax.inject.Inject

data class ImageExifInfo(
    val fileName: String,
    val fileSize: Long,
    val width: Int,
    val height: Int,
    val dateTaken: String? = null,
    val camera: String? = null,
    val exposure: String? = null,
    val location: String? = null,
    val latitude: Double? = null,
    val longitude: Double? = null,
    val userNote: String = "",
)

@HiltViewModel
class VideoPlayerViewModel @Inject constructor(
    val downloadManager: DownloadManager,
    val pipController: PipController,
    private val fileCacheDao: FileCacheDao,
    val telegramClient: TelegramClient,
    private val offlinePinStore: OfflinePinStore,
    private val trashEntryDao: TrashEntryDao,
    private val cloudSyncManager: CloudSyncManager,
    private val mediaAiIndexer: MediaAiIndexer,
    private val mediaThumbnailCache: MediaThumbnailCache,
    private val uploadManager: UploadManager,
    private val dispatchers: DispatchersProvider,
    @ApplicationContext private val appContext: Context,
) : ViewModel() {

    private val persistScope = CoroutineScope(SupervisorJob() + dispatchers.io)
    val ioDispatcher: kotlinx.coroutines.CoroutineDispatcher get() = dispatchers.io
    val editorDispatchers: DispatchersProvider get() = dispatchers

    fun getLocalPath(messageId: Long, chatId: Long = 0L): String? =
        com.tgdrive.core.download.LocalFileResolver.resolve(
            offlinePinStore = offlinePinStore,
            downloadManager = downloadManager,
            chatId = chatId,
            messageId = messageId,
        )

    fun getDownloadProgress(messageId: Long, chatId: Long = 0L): Float? {
        val item = downloadManager.findItem(chatId, messageId) ?: return null
        return when (item.status) {
            DownloadStatus.DOWNLOADING -> item.progress.coerceIn(0f, 1f)
            DownloadStatus.QUEUED -> 0f
            else -> null
        }
    }

    suspend fun getCachedEntry(chatId: Long, messageId: Long): FileCacheEntity? {
        if (chatId == 0L) return null
        return runCatching { fileCacheDao.getById(chatId, messageId) }.getOrNull()
    }

    suspend fun loadSiblingImages(chatId: Long): List<FileCacheEntity> {
        if (chatId == 0L) return emptyList()
        return runCatching {
            fileCacheDao.forChat(chatId).filter { entity ->
                val mime = entity.mimeType.orEmpty().lowercase()
                val ext = entity.fileName.substringAfterLast('.', "").lowercase()
                mime.startsWith("image/") || ext in IMAGE_EXTS
            }
        }.getOrDefault(emptyList())
    }

    suspend fun loadSiblingMedia(chatId: Long, includeLocked: Boolean = false): List<FileCacheEntity> {
        if (chatId == 0L) return emptyList()
        return runCatching {
            fileCacheDao.forChat(chatId).filter { entity ->
                if (!includeLocked && entity.isLocked) return@filter false
                val mime = entity.mimeType.orEmpty().lowercase()
                val ext = entity.fileName.substringAfterLast('.', "").lowercase()
                mime.startsWith("image/") ||
                    mime.startsWith("video/") ||
                    ext in IMAGE_EXTS ||
                    ext in VIDEO_EXTS
            }
        }.getOrDefault(emptyList())
    }

    suspend fun loadTimelineMedia(): List<FileCacheEntity> =
        runCatching { fileCacheDao.getUnlockedMediaItems() }.getOrDefault(emptyList())

    suspend fun loadAlbumMedia(albumId: String): List<FileCacheEntity> {
        if (albumId.isBlank()) return emptyList()
        return runCatching { fileCacheDao.getMediaItemsForAlbum(albumId) }.getOrDefault(emptyList())
    }

    suspend fun loadSiblingVideos(chatId: Long): List<FileCacheEntity> {
        if (chatId == 0L) return emptyList()
        return runCatching {
            fileCacheDao.forChat(chatId).filter { entity ->
                if (entity.isLocked || entity.isEncryptedVault) return@filter false
                val mime = entity.mimeType.orEmpty().lowercase()
                val ext = entity.fileName.substringAfterLast('.', "").lowercase()
                mime.startsWith("video/") || ext in VIDEO_EXTS
            }
        }.getOrDefault(emptyList())
    }

    suspend fun recognizeBitmapText(bitmap: Bitmap): String = mediaAiIndexer.recognizeBitmapText(bitmap)

    suspend fun saveFileToPublicDownloads(
        source: File,
        displayName: String,
        mimeType: String,
    ): File? = withContext(dispatchers.io) {
        com.tgdrive.core.common.PublicDownloadsExporter.saveToPublicDownloads(
            ctx = appContext,
            source = source,
            displayName = displayName,
            mimeType = mimeType,
        )
    }

    suspend fun saveEditedTextToDownloads(fileName: String, text: String): Boolean = withContext(dispatchers.io) {
        val dir = File(appContext.cacheDir, "text_edits").apply { mkdirs() }
        val tmp = File(dir, fileName.ifBlank { "edited.txt" })
        try {
            tmp.writeText(text, Charsets.UTF_8)
            saveFileToPublicDownloads(tmp, tmp.name, "text/plain") != null
        } catch (e: CancellationException) {
            throw e
        } catch (_: Throwable) {
            false
        } finally {
            runCatching { tmp.delete() }
        }
    }

    fun reuploadEditedText(
        chatId: Long,
        fileName: String,
        text: String,
        virtualPath: String = "",
        mimeType: String? = null,
        encryptWithPassVault: Boolean = false,
    ) {
        if (chatId == 0L) return
        viewModelScope.launch(dispatchers.io) {
            val dir = File(appContext.cacheDir, "text_edits").apply { mkdirs() }
            val safeName = fileName.replace(Regex("[/\\\\]"), "_").ifBlank { "edited.txt" }
            val uploadName = if (encryptWithPassVault) safeName.removeSuffix(".tgenc").ifBlank { "edited.txt" } else safeName
            val out = File(dir, "${System.currentTimeMillis()}_$uploadName")
            out.writeText(text, Charsets.UTF_8)
            val uri = Uri.fromFile(out)
            uploadManager.enqueueFiles(
                chatId = chatId,
                files = listOf(
                    UploadFileItem(
                        uri = uri,
                        displayName = uploadName,
                        mimeType = mimeType?.takeIf { it.isNotBlank() } ?: "text/plain",
                        sizeBytes = out.length(),
                    ),
                ),
                options = NormalUploadOptions(
                    conflictStrategy = UploadConflictStrategy.REPLACE,
                    encryption = UploadEncryptionSpec(
                        enabled = encryptWithPassVault,
                        useSavedPassphrase = true,
                    ),
                    virtualPath = virtualPath,
                ),
            )
        }
    }

    suspend fun saveBitmapToPublicDownloads(bitmap: Bitmap, displayName: String): Boolean = withContext(dispatchers.io) {
        val safeName = PublicDownloadsExporter.sanitizeFileName(displayName, fallback = "frame.jpg")
        PublicDownloadsExporter.saveStreamToPublicDownloads(
            ctx = appContext,
            displayName = safeName,
            mimeType = "image/jpeg",
        ) { out ->
            bitmap.compress(Bitmap.CompressFormat.JPEG, 92, out)
        }
    }

    suspend fun updateUserNote(chatId: Long, messageId: Long, rawNote: String): String =
        withContext(dispatchers.io) {
            val cleaned = rawNote.trim().ifEmpty { null }
            runCatching {
                fileCacheDao.updateUserNote(chatId, messageId, cleaned)
                cloudSyncManager.noteUserNoteChanged(chatId, messageId, cleaned)
            }
            cleaned.orEmpty()
        }

    suspend fun saveCroppedCopyToDownloads(
        sourcePath: String,
        originalName: String,
        rotationDeg: Float,
        targetAspect: Float?,
    ): String? = withContext(dispatchers.io) {
        var decoded: Bitmap? = null
        var normalized: Bitmap? = null
        var rotated: Bitmap? = null
        var cropped: Bitmap? = null
        var tempFile: File? = null
        try {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(sourcePath, bounds)
            val opts = BitmapFactory.Options().apply {
                inSampleSize = BitmapUtils.computeInSampleSize(bounds.outWidth, bounds.outHeight, 4096)
            }
            decoded = runCatching { BitmapFactory.decodeFile(sourcePath, opts) }.getOrNull()
                ?: return@withContext null
            val normalizedBmp = BitmapUtils.applyExifOrientationFromFile(sourcePath, decoded)
            normalized = normalizedBmp
            if (normalizedBmp !== decoded && !decoded.isRecycled) {
                decoded.recycle()
            }
            decoded = null

            val normRot = ((rotationDeg % 360f) + 360f) % 360f
            val base = if (normRot > 0.5f) {
                val matrix = Matrix().apply { postRotate(normRot) }
                Bitmap.createBitmap(
                    normalizedBmp, 0, 0, normalizedBmp.width, normalizedBmp.height, matrix, true,
                ).also { rotated = it }
            } else {
                normalizedBmp
            }
            val resultBmp = if (targetAspect != null && targetAspect > 0f) {
                val w = base.width
                val h = base.height
                val curRatio = w.toFloat() / h.toFloat().coerceAtLeast(1f)
                val (cropW, cropH) = if (curRatio > targetAspect) {
                    (h * targetAspect).toInt().coerceIn(1, w) to h
                } else {
                    w to (w / targetAspect).toInt().coerceIn(1, h)
                }
                val x = ((w - cropW) / 2).coerceAtLeast(0)
                val y = ((h - cropH) / 2).coerceAtLeast(0)
                Bitmap.createBitmap(base, x, y, cropW, cropH).also { cropped = it }
            } else {
                base
            }

            val stem = originalName.substringBeforeLast('.', originalName).ifBlank { "photo" }
            val safeStem = stem.replace(Regex("[^A-Za-z0-9._-]"), "_")
            val outName = "${safeStem}_edited.jpg"
            tempFile = File.createTempFile("crop_", ".jpg", appContext.cacheDir)
            val compressed = tempFile.outputStream().use { out ->
                resultBmp.compress(Bitmap.CompressFormat.JPEG, 95, out)
            }
            if (!compressed) return@withContext null
            val saved = PublicDownloadsExporter.saveToPublicDownloads(
                ctx = appContext,
                source = tempFile,
                displayName = outName,
                mimeType = "image/jpeg",
            )
            if (saved != null) outName else null
        } catch (e: CancellationException) {
            throw e
        } catch (t: Throwable) {
            Log.w("VideoPlayerViewModel: saveCroppedCopy failed", t)
            null
        } finally {
            runCatching { tempFile?.delete() }
            listOfNotNull(cropped, rotated, normalized, decoded).distinct().forEach { bmp ->
                if (!bmp.isRecycled) bmp.recycle()
            }
        }
    }

    suspend fun exportLocalFileToDownloads(
        source: File,
        displayName: String,
        mimeType: String,
    ): Boolean = withContext(dispatchers.io) {
        PublicDownloadsExporter.saveToPublicDownloads(
            ctx = appContext,
            source = source,
            displayName = PublicDownloadsExporter.sanitizeFileName(displayName, fallback = "edited_copy"),
            mimeType = mimeType,
        ) != null
    }

    suspend fun uploadEditedMediaFile(
        chatId: Long,
        localFile: File,
        displayName: String,
        mimeType: String,
        virtualPath: String = "",
    ) {
        if (chatId == 0L || !localFile.isFile) return
        val dir = File(appContext.cacheDir, "media_edits").apply { mkdirs() }
        val persistent = File(dir, "${System.currentTimeMillis()}_$displayName")
        withContext(dispatchers.io) {
            localFile.copyTo(persistent, overwrite = true)
            runCatching { localFile.delete() }
        }
        uploadManager.enqueueFiles(
            chatId = chatId,
            files = listOf(
                UploadFileItem(
                    uri = Uri.fromFile(persistent),
                    displayName = displayName,
                    mimeType = mimeType,
                    sizeBytes = persistent.length(),
                ),
            ),
            options = NormalUploadOptions(virtualPath = virtualPath),
        )
    }

    fun savePlaybackPosition(
        chatId: Long,
        messageId: Long,
        positionMs: Long,
        durationMs: Long,
    ) {
        if (chatId == 0L) return
        val effective = when {
            durationMs > 0L && positionMs >= durationMs - 3_000L -> 0L
            positionMs >= 3_000L -> positionMs
            else -> 0L
        }
        persistScope.launch {
            runCatching { fileCacheDao.updatePlaybackPosition(chatId, messageId, effective) }
            cloudSyncManager.notePlaybackPositionChanged(chatId, messageId, effective)
        }
    }

    fun ensureDownloaded(entry: FileCacheEntity) {
        if (entry.remoteId.isBlank()) return
        downloadManager.enqueue(
            DownloadItem(
                id = entry.messageId,
                chatId = entry.chatId,
                remoteId = entry.remoteId,
                fileName = entry.fileName,
                totalBytes = entry.fileSize,
            ),
        )
    }

    fun forceRedownload(entry: FileCacheEntity) {
        if (entry.remoteId.isBlank()) return
        downloadManager.forceRedownload(
            DownloadItem(
                id = entry.messageId,
                chatId = entry.chatId,
                remoteId = entry.remoteId,
                fileName = entry.fileName,
                totalBytes = entry.fileSize,
            ),
        )
    }

    fun ensurePdfThumbnail(
        chatId: Long,
        messageId: Long,
        localPath: String,
        fileName: String,
    ) {
        if (chatId == 0L || messageId == 0L || localPath.isBlank()) return
        if (mediaThumbnailCache.getCachedThumbnailPath(chatId, messageId) != null) return
        persistScope.launch {
            runCatching {
                mediaThumbnailCache.generateFromLocalFile(
                    chatId = chatId,
                    messageId = messageId,
                    localPath = localPath,
                    mimeType = "application/pdf",
                    fileName = fileName,
                )
            }
        }
    }

    fun cancelStream(fileId: Int) {
        if (fileId == 0) return
        viewModelScope.launch {
            runCatching { telegramClient.cancelFileStream(fileId) }
        }
    }

    suspend fun toggleStar(entry: FileCacheEntity): Boolean = withContext(dispatchers.io) {
        val next = !entry.isStarred
        fileCacheDao.setStarred(entry.chatId, entry.messageId, next)
        cloudSyncManager.noteStarChanged(entry.chatId, entry.messageId, next)
        next
    }

    suspend fun togglePinOffline(entry: FileCacheEntity): Boolean = withContext(dispatchers.io) {
        if (entry.isPinnedOffline) {
            offlinePinStore.unpinFile(entry.chatId, entry.messageId)
            false
        } else {
            val local = getLocalPath(entry.messageId, entry.chatId)
            if (local != null) {
                offlinePinStore.pinFile(entry.chatId, entry.messageId, local, entry.fileName)
            } else if (entry.remoteId.isNotEmpty()) {
                downloadManager.enqueue(
                    DownloadItem(
                        id = entry.messageId,
                        chatId = entry.chatId,
                        remoteId = entry.remoteId,
                        fileName = entry.fileName,
                        totalBytes = entry.fileSize,
                        pinOfflineWhenDone = true,
                    ),
                )
                fileCacheDao.setPinnedOffline(entry.chatId, entry.messageId, true)
            }
            true
        }
    }

    suspend fun toggleVaultLock(entry: FileCacheEntity): Boolean = withContext(dispatchers.io) {
        val next = !entry.isLocked
        fileCacheDao.setLocked(entry.chatId, entry.messageId, next)
        cloudSyncManager.noteLockChanged(entry.chatId, entry.messageId, next)
        next
    }

    suspend fun ensureAndAwaitLocalPath(entry: FileCacheEntity): String? = withContext(dispatchers.io) {
        com.tgdrive.core.download.LocalFileResolver.resolveOrDownload(
            offlinePinStore = offlinePinStore,
            downloadManager = downloadManager,
            entity = entry,
        )
    }

    suspend fun moveToTrash(entry: FileCacheEntity) = withContext(dispatchers.io) {
        try {
            trashEntryDao.upsert(
                TrashEntryEntity(
                    messageId = entry.messageId,
                    chatId = entry.chatId,
                    fileName = entry.fileName,
                    fileSize = entry.fileSize,
                    mimeType = entry.mimeType,
                    thumbnailPath = entry.thumbnailPath,
                    remoteId = entry.remoteId,
                    originalDate = entry.date,
                    isStarred = entry.isStarred,
                    deletedAt = System.currentTimeMillis(),
                ),
            )
            fileCacheDao.deleteById(entry.chatId, entry.messageId)
            cloudSyncManager.schedulePushMetadata()
        } catch (e: CancellationException) {
            throw e
        }
    }

    suspend fun restoreFromTrash(entry: FileCacheEntity) = withContext(dispatchers.io) {
        try {
            trashEntryDao.deleteById(entry.chatId, entry.messageId)
            fileCacheDao.upsertAll(listOf(entry))
            cloudSyncManager.schedulePushMetadata()
        } catch (e: CancellationException) {
            throw e
        }
    }

    suspend fun readImageExif(localPath: String?, entry: FileCacheEntity?): ImageExifInfo = withContext(dispatchers.io) {
        var width = 0
        var height = 0
        var dateTaken: String? = null
        var camera: String? = null
        var exposure: String? = null
        var location: String? = null

        if (localPath != null && File(localPath).isFile) {
            runCatching {
                val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeFile(localPath, opts)
                width = opts.outWidth.coerceAtLeast(0)
                height = opts.outHeight.coerceAtLeast(0)
            }
            runCatching {
                val exif = ExifInterface(localPath)
                dateTaken = exif.getAttribute(ExifInterface.TAG_DATETIME_ORIGINAL)
                    ?: exif.getAttribute(ExifInterface.TAG_DATETIME)

                val make = exif.getAttribute(ExifInterface.TAG_MAKE)?.trim().orEmpty()
                val model = exif.getAttribute(ExifInterface.TAG_MODEL)?.trim().orEmpty()
                camera = when {
                    make.isNotEmpty() && model.isNotEmpty() && !model.startsWith(make, ignoreCase = true) -> "$make $model"
                    model.isNotEmpty() -> model
                    make.isNotEmpty() -> make
                    else -> null
                }

                val parts = mutableListOf<String>()
                exif.getAttribute(ExifInterface.TAG_F_NUMBER)?.takeIf { it.isNotBlank() }?.let { ap ->
                    parts += "f/$ap"
                }
                exif.getAttribute(ExifInterface.TAG_EXPOSURE_TIME)?.toDoubleOrNull()?.let { sec ->
                    if (sec > 0.0 && sec < 1.0) {
                        parts += "1/${Math.round(1.0 / sec)}s"
                    } else if (sec >= 1.0) {
                        parts += "${String.format(Locale.US, "%.1f", sec)}s"
                    }
                }
                (exif.getAttribute("ISOSpeedRatings") ?: exif.getAttribute("PhotographicSensitivity"))
                    ?.takeIf { it.isNotBlank() }
                    ?.let { iso ->
                        parts += "ISO $iso"
                    }
                exif.getAttribute(ExifInterface.TAG_FOCAL_LENGTH)?.let { raw ->
                    val segs = raw.split('/')
                    val mm = if (segs.size == 2) {
                        val a = segs[0].toDoubleOrNull()
                        val b = segs[1].toDoubleOrNull()
                        if (a != null && b != null && b != 0.0) a / b else null
                    } else {
                        raw.toDoubleOrNull()
                    }
                    if (mm != null && mm > 0.0) {
                        parts += "${String.format(Locale.US, "%.1f", mm)}mm"
                    }
                }
                if (parts.isNotEmpty()) {
                    exposure = parts.joinToString(" · ")
                }

                var parsedLat = entry?.exifLat
                var parsedLng = entry?.exifLng
                val latLong = FloatArray(2)
                if (exif.getLatLong(latLong)) {
                    parsedLat = latLong[0].toDouble()
                    parsedLng = latLong[1].toDouble()
                    if (entry != null && entry.exifLat == null && !entry.isLocked && !entry.isEncryptedVault) {
                        runCatching {
                            fileCacheDao.updateExifLocation(entry.chatId, entry.messageId, parsedLat, parsedLng)
                            cloudSyncManager.noteAiIndexChanged(
                                chatId = entry.chatId,
                                messageId = entry.messageId,
                                ocrText = entry.ocrText,
                                aiTags = entry.aiTags,
                                exifLat = parsedLat,
                                exifLng = parsedLng,
                            )
                        }
                    }
                }
                if (parsedLat != null && parsedLng != null) {
                    location = "${String.format(Locale.US, "%.5f", parsedLat)}, ${String.format(Locale.US, "%.5f", parsedLng)}"
                }
            }
        } else if (entry?.exifLat != null && entry.exifLng != null) {
            location = "${String.format(Locale.US, "%.5f", entry.exifLat)}, ${String.format(Locale.US, "%.5f", entry.exifLng)}"
        }

        val finalLat = runCatching {
            localPath?.takeIf { File(it).isFile }?.let { p ->
                val arr = FloatArray(2)
                if (ExifInterface(p).getLatLong(arr)) arr[0].toDouble() else entry?.exifLat
            } ?: entry?.exifLat
        }.getOrNull()
        val finalLng = runCatching {
            localPath?.takeIf { File(it).isFile }?.let { p ->
                val arr = FloatArray(2)
                if (ExifInterface(p).getLatLong(arr)) arr[1].toDouble() else entry?.exifLng
            } ?: entry?.exifLng
        }.getOrNull()

        ImageExifInfo(
            fileName = entry?.fileName ?: localPath?.let { File(it).name }.orEmpty(),
            fileSize = entry?.fileSize ?: localPath?.let { File(it).length() } ?: 0L,
            width = width,
            height = height,
            dateTaken = dateTaken,
            camera = camera,
            exposure = exposure,
            location = location,
            latitude = finalLat,
            longitude = finalLng,
            userNote = entry?.userNote.orEmpty(),
        )
    }

    override fun onCleared() {
        pipController.setActive(false)
    }

    companion object {
        private val IMAGE_EXTS = setOf("jpg", "jpeg", "png", "webp", "gif", "bmp", "heic", "heif")
        private val VIDEO_EXTS = setOf("mp4", "m4v", "mkv", "mov", "webm", "avi", "3gp")
    }
}
