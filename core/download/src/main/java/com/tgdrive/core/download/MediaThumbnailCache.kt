package com.tgdrive.core.download

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ImageDecoder
import android.graphics.pdf.PdfRenderer
import android.media.MediaDataSource
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Build
import android.os.ParcelFileDescriptor
import android.util.LruCache
import androidx.annotation.RequiresApi
import com.tgdrive.core.common.BitmapUtils
import com.tgdrive.core.common.DispatchersProvider
import com.tgdrive.core.common.FileBucket
import com.tgdrive.core.common.Log
import com.tgdrive.core.common.classifyFile
import com.tgdrive.core.datastore.AppPreferences
import com.tgdrive.core.db.dao.FileCacheDao
import com.tgdrive.core.db.entity.FileCacheEntity
import com.tgdrive.core.download.sync.CloudSyncManager
import com.tgdrive.core.security.BackupCrypto
import com.tgdrive.core.telegram.DownloadUpdate
import com.tgdrive.core.telegram.TelegramClient
import com.tgdrive.core.zip.ZipUploader
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Generates, caches, and persists 360px JPEG thumbnails in `cacheDir/media_thumbs/`
 * for locally available or uploaded files (images, videos, PDFs, and ZIP archives),
 * with bounded remote fallback for already-uploaded files whose Telegram message lacks a server thumbnail.
 */
@Singleton
class MediaThumbnailCache @Inject constructor(
    @ApplicationContext private val ctx: Context,
    private val telegramClient: TelegramClient,
    private val fileCacheDao: FileCacheDao,
    private val downloadManager: DownloadManager,
    private val offlinePinStore: OfflinePinStore,
    private val backupCrypto: BackupCrypto,
    private val cloudSyncManager: CloudSyncManager,
    private val appPreferences: AppPreferences,
    private val dispatchers: DispatchersProvider,
) {
    private val thumbsDir: File
        get() = File(ctx.cacheDir, "media_thumbs").apply { mkdirs() }

    private val encryptedThumbsDir: File
        get() = File(ctx.cacheDir, "encrypted_thumbs").apply { mkdirs() }

    private val scope = CoroutineScope(SupervisorJob() + dispatchers.io)
    @Volatile private var maxDiskBytes: Long = DEFAULT_DISK_LIMIT_BYTES
    private val writeCounter = AtomicInteger(0)
    private val lastEvictMs = AtomicLong(0L)
    private val decryptedThumbCache = object : LruCache<String, ByteArray>(DECRYPTED_MEM_CACHE_BYTES) {
        override fun sizeOf(key: String, value: ByteArray): Int = value.size.coerceAtLeast(1)
    }
    private val encryptedThumbPathCache = ConcurrentHashMap<Pair<Long, Long>, String>()
    private val verifiedThumbPaths = ConcurrentHashMap<String, Boolean>()

    private val pendingEncryptedThumbUploads = ConcurrentHashMap.newKeySet<Pair<Long, Long>>()
    private val encryptedThumbUploadQueue = Channel<Pair<Long, Long>>(Channel.UNLIMITED)

    private val dbThumbBatchLock = Any()
    private val pendingDbThumbUpdates = LinkedHashMap<Pair<Long, Long>, String>()
    private val dbThumbFlushSignal = Channel<Unit>(Channel.CONFLATED)

    init {
        scope.launch {
            runCatching {
                appPreferences.data.collect { prefs ->
                    maxDiskBytes = prefs.thumbnailCacheLimitBytes.coerceAtLeast(MIN_DISK_LIMIT_BYTES)
                }
            }
        }
        scope.launch {
            for ((chatId, messageId) in encryptedThumbUploadQueue) {
                pendingEncryptedThumbUploads.remove(chatId to messageId)
                val localPath = getEncryptedThumbnailPath(chatId, messageId) ?: continue
                val bytes = runCatching { File(localPath).readBytes() }.getOrNull()?.takeIf { it.isNotEmpty() }
                    ?: continue
                var uploaded = false
                for (attempt in 0..2) {
                    try {
                        val remoteId = cloudSyncManager.uploadEncryptedThumbBytes(chatId, messageId, bytes)
                        if (!remoteId.isNullOrBlank()) {
                            uploaded = true
                            break
                        }
                    } catch (t: Throwable) {
                        if (t is CancellationException) throw t
                        Log.w(
                            "MediaThumbnailCache: encrypted thumb upload attempt ${attempt + 1} failed",
                            t,
                        )
                    }
                    if (attempt < 2) {
                        delay(if (attempt == 0) 1_000L else 3_000L)
                    }
                }
                if (!uploaded) {
                    Log.w("MediaThumbnailCache: gave up uploading ${chatId}_$messageId.tgethumb after retries")
                }
                delay(150L)
            }
        }
        scope.launch {
            for (sig in dbThumbFlushSignal) {
                delay(200L)
                val batch = synchronized(dbThumbBatchLock) {
                    if (pendingDbThumbUpdates.isEmpty()) {
                        emptyList()
                    } else {
                        pendingDbThumbUpdates.entries.map { (k, path) ->
                            FileCacheDao.ThumbnailPathUpdate(
                                chatId = k.first,
                                messageId = k.second,
                                thumbnailPath = path,
                            )
                        }.also { pendingDbThumbUpdates.clear() }
                    }
                }
                if (batch.isNotEmpty()) {
                    runCatching { fileCacheDao.updateThumbnailPaths(batch) }
                }
            }
        }
    }

    private val fastThumbSemaphore = Semaphore(6)
    private val heavyFallbackSemaphore = Semaphore(2)
    private val inFlight = ConcurrentHashMap<Pair<Long, Long>, Deferred<String?>>()
    private val failedAtMs = ConcurrentHashMap<Pair<Long, Long>, Long>()
    private val encInFlight = ConcurrentHashMap<Pair<Long, Long>, Deferred<String?>>()
    private val encFailedAtMs = ConcurrentHashMap<Pair<Long, Long>, Long>()
    private val encBackfillInFlight = ConcurrentHashMap<Pair<Long, Long>, Deferred<String?>>()
    private val encBackfillFailedAtMs = ConcurrentHashMap<Pair<Long, Long>, Long>()

    private val _thumbnailReady = MutableSharedFlow<Pair<Long, Long>>(
        extraBufferCapacity = 256,
        onBufferOverflow = BufferOverflow.DROP_OLDEST,
    )
    val thumbnailReady: SharedFlow<Pair<Long, Long>> = _thumbnailReady.asSharedFlow()

    fun clearThumbnailFailure(chatId: Long, messageId: Long) {
        val key = chatId to messageId
        failedAtMs.remove(key)
        encFailedAtMs.remove(key)
        encBackfillFailedAtMs.remove(key)
    }

    private fun enqueueEncryptedThumbUpload(chatId: Long, messageId: Long) {
        val key = chatId to messageId
        if (pendingEncryptedThumbUploads.add(key)) {
            encryptedThumbUploadQueue.trySend(key)
        }
    }

    private fun enqueueDbThumbUpdate(chatId: Long, messageId: Long, path: String) {
        synchronized(dbThumbBatchLock) {
            pendingDbThumbUpdates[chatId to messageId] = path
        }
        dbThumbFlushSignal.trySend(Unit)
    }

    fun clearDecryptedMemoryCache() {
        decryptedThumbCache.evictAll()
    }

    private fun touchIfStale(file: File) {
        val now = System.currentTimeMillis()
        if (now - file.lastModified() > LRU_TOUCH_INTERVAL_MS) {
            runCatching { file.setLastModified(now) }
        }
    }

    private fun maybeEvictDiskCache() {
        val count = writeCounter.incrementAndGet()
        val now = System.currentTimeMillis()
        val prev = lastEvictMs.get()
        if ((count % EVICT_WRITE_STRIDE == 0 || now - prev >= EVICT_COOLDOWN_MS) &&
            lastEvictMs.compareAndSet(prev, now)
        ) {
            val evicted = runCatching {
                evictOldestFilesToCap(
                    dirs = listOf(thumbsDir, encryptedThumbsDir),
                    maxBytes = maxDiskBytes,
                )
            }.getOrDefault(0)
            if (evicted > 0) {
                encryptedThumbPathCache.clear()
                verifiedThumbPaths.clear()
            }
        }
    }

    fun getCachedThumbnailPath(chatId: Long, messageId: Long): String? {
        val webpFile = File(thumbsDir, "${chatId}_$messageId.webp")
        if (webpFile.isFile && webpFile.length() > 0L) {
            touchIfStale(webpFile)
            return webpFile.absolutePath
        }
        val jpgFile = File(thumbsDir, "${chatId}_$messageId.jpg")
        return jpgFile.takeIf { it.isFile && it.length() > 0L }?.also(::touchIfStale)?.absolutePath
    }

    suspend fun promotePrebuiltThumbnail(
        chatId: Long,
        messageId: Long,
        sourcePath: String,
    ): String? = withContext(dispatchers.io) {
        val src = File(sourcePath)
        if (!src.isFile || src.length() <= 0L) return@withContext null
        try {
            val rawBmp = decodeSampledImageFile(sourcePath)
            val saved = if (rawBmp != null && !rawBmp.isRecycled) {
                writeThumbnailJpeg(chatId, messageId, rawBmp)
            } else {
                val ext = src.extension.lowercase().ifBlank { "jpg" }
                val dest = File(thumbsDir, "${chatId}_$messageId.$ext")
                src.copyTo(dest, overwrite = true)
                maybeEvictDiskCache()
                dest.takeIf { it.isFile && it.length() > 0L }?.absolutePath
            }
            if (saved != null) {
                failedAtMs.remove(chatId to messageId)
                boundedPut(verifiedThumbPaths, saved, true)
                runCatching { fileCacheDao.updateThumbnailPath(chatId, messageId, saved) }
                _thumbnailReady.tryEmit(chatId to messageId)
            }
            saved
        } finally {
            if (sourcePath.contains("/upload_thumbs/") ||
                sourcePath.contains("${File.separator}upload_thumbs${File.separator}")
            ) {
                runCatching { src.delete() }
            }
        }
    }

    fun isValidThumbnailPath(path: String?): Boolean {
        if (path.isNullOrBlank()) return false
        if (verifiedThumbPaths[path] == true) return true
        val f = File(path)
        val valid = f.isFile && f.length() > 0L
        if (valid) {
            boundedPut(verifiedThumbPaths, path, true)
        }
        return valid
    }

    fun needsThumbnailUpgrade(path: String?): Boolean =
        path.isNullOrBlank() || path.contains("/minithumbs/") || !isValidThumbnailPath(path)

    suspend fun generateFromLocalFile(
        chatId: Long,
        messageId: Long,
        localPath: String,
        mimeType: String?,
        fileName: String,
    ): String? = withContext(dispatchers.io) {
        val src = File(localPath)
        if (!src.isFile || src.length() <= 0L) return@withContext null

        val bucket = classifyFile(mimeType, fileName)
        val rawBmp: Bitmap? = when {
            bucket == FileBucket.IMAGES -> decodeSampledImageFile(localPath)
            bucket == FileBucket.VIDEOS -> decodeVideoFrame(localPath)
            bucket == FileBucket.PDF -> decodePdfFirstPage(localPath)
            bucket == FileBucket.ARCHIVES && fileName.endsWith(".zip", ignoreCase = true) -> {
                decodeZipPreviewCollage(localPath, password = null) ?: return@withContext null
            }
            else -> null
        }
        if (rawBmp == null || rawBmp.isRecycled) return@withContext null

        val saved = writeThumbnailJpeg(chatId, messageId, rawBmp)
        if (saved != null) {
            failedAtMs.remove(chatId to messageId)
            boundedPut(verifiedThumbPaths, saved, true)
            runCatching { fileCacheDao.updateThumbnailPath(chatId, messageId, saved) }
            _thumbnailReady.tryEmit(chatId to messageId)
        }
        saved
    }

    /**
     * Returns an existing local `.tgethumb` path for `(chatId, messageId)` if already cached.
     */
    fun getEncryptedThumbnailPath(chatId: Long, messageId: Long): String? {
        val key = chatId to messageId
        encryptedThumbPathCache[key]?.let { cached ->
            if (cached.isEmpty()) return null
            return cached
        }
        val f = File(encryptedThumbsDir, "${chatId}_${messageId}$ENCRYPTED_THUMB_EXT")
        val resolved = f.takeIf { it.isFile && it.length() > 0L }?.also(::touchIfStale)?.absolutePath
        boundedPut(encryptedThumbPathCache, key, resolved ?: "")
        if (resolved != null) {
            boundedPut(verifiedThumbPaths, resolved, true)
        }
        return resolved
    }

    fun deleteThumbnail(chatId: Long, messageId: Long) {
        boundedPut(encryptedThumbPathCache, chatId to messageId, "")
        val encFile = File(encryptedThumbsDir, "${chatId}_${messageId}$ENCRYPTED_THUMB_EXT")
        verifiedThumbPaths.remove(encFile.absolutePath)
        runCatching { decryptedThumbCache.remove(encFile.absolutePath) }
        if (encFile.exists()) {
            runCatching { encFile.delete() }
        }
        runCatching {
            thumbsDir.listFiles { _, name ->
                name.startsWith("${chatId}_${messageId}.") || name.startsWith("${chatId}_${messageId}_")
            }?.forEach { f ->
                verifiedThumbPaths.remove(f.absolutePath)
                runCatching { f.delete() }
            }
        }
    }

    /**
     * Encodes a scaled JPEG preview in memory and writes an AES-256 `TGE1` encrypted sidecar
     * under `encrypted_thumbs/` without ever storing plaintext thumbnail bytes on disk.
     */
    suspend fun buildEncryptedThumbnailBytes(
        localPath: String,
        mimeType: String?,
        originalFileName: String,
        zipPassword: String? = null,
    ): ByteArray? = withContext(dispatchers.io) {
        val isContentUri = localPath.startsWith("content://", ignoreCase = true)
        val uri = if (isContentUri) runCatching { Uri.parse(localPath) }.getOrNull() else null
        if (!isContentUri) {
            val src = File(localPath)
            if (!src.isFile || src.length() <= 0L) return@withContext null
        } else if (uri == null) {
            return@withContext null
        }
        val bucket = classifyFile(mimeType, originalFileName)
        val rawBmp: Bitmap? = when {
            bucket == FileBucket.IMAGES -> {
                if (uri != null) decodeSampledImageUri(uri) else decodeSampledImageFile(localPath)
            }
            bucket == FileBucket.VIDEOS -> {
                if (uri != null) decodeVideoFrameUri(uri) else decodeVideoFrame(localPath)
            }
            bucket == FileBucket.PDF -> {
                if (uri != null) decodePdfFirstPageUri(uri) else decodePdfFirstPage(localPath)
            }
            bucket == FileBucket.ARCHIVES && originalFileName.endsWith(".zip", ignoreCase = true) -> {
                if (uri == null) decodeZipPreviewCollage(localPath, password = zipPassword) else null
            }
            else -> null
        }
        if (rawBmp == null || rawBmp.isRecycled) return@withContext null
        var scaled: Bitmap = rawBmp
        return@withContext try {
            scaled = BitmapUtils.scaleToMax(rawBmp, TARGET_MAX_PX)
            val jpegOut = ByteArrayOutputStream()
            scaled.compress(Bitmap.CompressFormat.JPEG, 80, jpegOut)
            val plainBytes = jpegOut.toByteArray()
            if (plainBytes.isEmpty()) return@withContext null
            backupCrypto.encryptThumbnailBytes(plainBytes)
        } catch (t: Throwable) {
            Log.w("MediaThumbnailCache: buildEncryptedThumbnailBytes failed", t)
            null
        } finally {
            if (scaled !== rawBmp && !scaled.isRecycled) scaled.recycle()
            if (!rawBmp.isRecycled) rawBmp.recycle()
        }
    }

    suspend fun buildEncryptedCollageBytes(bitmaps: List<Bitmap>): ByteArray? = withContext(dispatchers.io) {
        val collage = buildCollageBitmap(bitmaps) ?: return@withContext null
        try {
            val jpegOut = ByteArrayOutputStream()
            collage.compress(Bitmap.CompressFormat.JPEG, 82, jpegOut)
            val plain = jpegOut.toByteArray()
            if (plain.isEmpty()) return@withContext null
            backupCrypto.encryptThumbnailBytes(plain)
        } catch (t: Throwable) {
            Log.w("MediaThumbnailCache: buildEncryptedCollageBytes failed", t)
            null
        } finally {
            if (!collage.isRecycled) collage.recycle()
        }
    }

    suspend fun saveAndSyncEncryptedThumbBytes(
        chatId: Long,
        messageId: Long,
        encryptedBytes: ByteArray,
    ): String? = withContext(dispatchers.io) {
        val path = saveEncryptedThumbnailBytes(chatId, messageId, encryptedBytes) ?: return@withContext null
        encFailedAtMs.remove(chatId to messageId)
        encBackfillFailedAtMs.remove(chatId to messageId)
        runCatching { fileCacheDao.updateThumbnailPath(chatId, messageId, path) }
        enqueueEncryptedThumbUpload(chatId, messageId)
        _thumbnailReady.tryEmit(chatId to messageId)
        path
    }

    suspend fun migrateOrCloneEncryptedThumb(
        oldChatId: Long,
        oldMessageId: Long,
        newChatId: Long,
        newMessageId: Long,
        deleteOld: Boolean,
    ): String? = withContext(dispatchers.io) {
        val localBytes = getEncryptedThumbnailPath(oldChatId, oldMessageId)
            ?.let { path -> runCatching { File(path).readBytes() }.getOrNull() }
            ?.takeIf { it.isNotEmpty() }
        val bytes = localBytes
            ?: cloudSyncManager.restoreEncryptedThumbBytes(oldChatId, oldMessageId)
                ?.takeIf { it.isNotEmpty() }
        val newPath = if (bytes != null) {
            saveAndSyncEncryptedThumbBytes(newChatId, newMessageId, bytes)
        } else {
            null
        }
        if (deleteOld) {
            deleteThumbnail(oldChatId, oldMessageId)
        }
        newPath
    }

    suspend fun ensureEncryptedThumbnail(entity: FileCacheEntity, force: Boolean = false): String? {
        getEncryptedThumbnailPath(entity.chatId, entity.messageId)?.let { cached ->
            if (entity.thumbnailPath != cached) {
                enqueueDbThumbUpdate(entity.chatId, entity.messageId, cached)
            }
            return cached
        }
        val key = entity.chatId to entity.messageId
        if (force) {
            clearThumbnailFailure(entity.chatId, entity.messageId)
        }
        restoreEncryptedThumbFromCloud(entity.chatId, entity.messageId)?.let { restored ->
            return restored
        }
        if (!backupCrypto.hasVaultPassphrase()) return null
        val innerName = BackupCrypto.stripEncryptedExtension(entity.fileName)
        val bucket = classifyFile(null, innerName)
        if (bucket !in setOf(FileBucket.IMAGES, FileBucket.VIDEOS, FileBucket.PDF, FileBucket.ARCHIVES)) {
            return null
        }
        val prevFail = encBackfillFailedAtMs[key]
        if (!force && prevFail != null && System.currentTimeMillis() - prevFail < FAIL_COOLDOWN_MS) {
            return null
        }
        encBackfillInFlight[key]?.let { existing ->
            return existing.await()
        }
        val taskRef = AtomicReference<Deferred<String?>?>()
        val task = scope.async(start = CoroutineStart.LAZY) {
            try {
                val resolved = backfillEncryptedThumbFromContent(entity, innerName, bucket)
                if (resolved == null) {
                    boundedPutFailure(encBackfillFailedAtMs, key, System.currentTimeMillis())
                } else {
                    encBackfillFailedAtMs.remove(key)
                }
                resolved
            } catch (e: CancellationException) {
                throw e
            } catch (_: Throwable) {
                boundedPutFailure(encBackfillFailedAtMs, key, System.currentTimeMillis())
                null
            } finally {
                taskRef.get()?.let { encBackfillInFlight.remove(key, it) }
            }
        }
        taskRef.set(task)
        val active = encBackfillInFlight.putIfAbsent(key, task) ?: task
        if (active === task) {
            task.start()
        } else {
            task.cancel()
        }
        return active.await()
    }

    private suspend fun backfillEncryptedThumbFromContent(
        entity: FileCacheEntity,
        innerName: String,
        bucket: FileBucket,
    ): String? {
        val pinned = offlinePinStore.getPinnedFilePathSync(entity.chatId, entity.messageId)
        val dlLocal = downloadManager.findItem(entity.chatId, entity.messageId)
            ?.takeIf { it.status == DownloadStatus.DONE }
            ?.localPath
            ?.takeIf { File(it).isFile }
        val localEnc = pinned ?: dlLocal ?: run {
            if ((bucket != FileBucket.IMAGES && bucket != FileBucket.PDF) ||
                entity.fileSize !in 1L..MAX_REMOTE_ENC_THUMB_BYTES ||
                entity.remoteId.isBlank()
            ) {
                return null
            }
            heavyFallbackSemaphore.withPermit {
                var activeRemoteId = entity.remoteId
                var terminal = withTimeoutOrNull(20_000L) {
                    telegramClient.downloadFile(activeRemoteId, "")
                        .filter { it is DownloadUpdate.Done || it is DownloadUpdate.Failed }
                        .first()
                }
                if (terminal !is DownloadUpdate.Done && entity.chatId != 0L && entity.messageId != 0L) {
                    val refreshed = telegramClient.refreshMessageRemoteId(entity.chatId, entity.messageId)
                    if (!refreshed.isNullOrBlank() && refreshed != activeRemoteId) {
                        activeRemoteId = refreshed
                        terminal = withTimeoutOrNull(20_000L) {
                            telegramClient.downloadFile(activeRemoteId, "")
                                .filter { it is DownloadUpdate.Done || it is DownloadUpdate.Failed }
                                .first()
                        }
                    }
                }
                (terminal as? DownloadUpdate.Done)?.localPath?.takeIf { File(it).isFile }
            }
        } ?: return null

        val tmpDir = File(ctx.cacheDir, "enc_thumb_tmp").apply { mkdirs() }
        val safeExt = innerName.substringAfterLast('.', "")
            .lowercase()
            .replace(Regex("[^a-z0-9]"), "")
            .takeIf { it.isNotEmpty() }
            ?.let { ".$it" }
            ?: ""
        val tmpPlain = File(tmpDir, "dec_${entity.chatId}_${entity.messageId}_${System.nanoTime()}$safeExt")
        return try {
            backupCrypto.decryptFile(
                inputFile = File(localEnc),
                outputFile = tmpPlain,
            )
            generateAndSyncEncryptedThumb(
                chatId = entity.chatId,
                messageId = entity.messageId,
                localPath = tmpPlain.absolutePath,
                mimeType = null,
                originalFileName = innerName,
            )
        } catch (e: CancellationException) {
            throw e
        } catch (t: Throwable) {
            Log.w(
                "MediaThumbnailCache: encrypted backfill failed for ${entity.chatId}/${entity.messageId}",
                t,
            )
            null
        } finally {
            runCatching { tmpPlain.delete() }
        }
    }

    suspend fun generateAndSyncEncryptedThumb(
        chatId: Long,
        messageId: Long,
        localPath: String,
        mimeType: String?,
        originalFileName: String,
        zipPassword: String? = null,
    ): String? = withContext(dispatchers.io) {
        val bytes = buildEncryptedThumbnailBytes(
            localPath = localPath,
            mimeType = mimeType,
            originalFileName = originalFileName,
            zipPassword = zipPassword,
        ) ?: return@withContext null
        saveAndSyncEncryptedThumbBytes(chatId, messageId, bytes)
    }

    suspend fun restoreEncryptedThumbFromCloud(
        chatId: Long,
        messageId: Long,
    ): String? = withContext(dispatchers.io) {
        getEncryptedThumbnailPath(chatId, messageId)?.let { return@withContext it }
        val key = chatId to messageId
        val prevFail = encFailedAtMs[key]
        if (prevFail != null && System.currentTimeMillis() - prevFail < FAIL_COOLDOWN_MS) {
            return@withContext null
        }
        encInFlight[key]?.let { existing ->
            return@withContext existing.await()
        }
        val taskRef = AtomicReference<Deferred<String?>?>()
        val task = scope.async(start = CoroutineStart.LAZY) {
            try {
                val path = fastThumbSemaphore.withPermit {
                    val bytes = withTimeoutOrNull(15_000L) {
                        cloudSyncManager.restoreEncryptedThumbBytes(chatId, messageId)
                    } ?: return@withPermit null
                    saveEncryptedThumbnailBytes(chatId, messageId, bytes)
                }
                if (path != null) {
                    encFailedAtMs.remove(key)
                    enqueueDbThumbUpdate(chatId, messageId, path)
                    _thumbnailReady.tryEmit(key)
                } else {
                    boundedPutFailure(encFailedAtMs, key, System.currentTimeMillis())
                }
                path
            } catch (e: CancellationException) {
                throw e
            } catch (_: Throwable) {
                boundedPutFailure(encFailedAtMs, key, System.currentTimeMillis())
                null
            } finally {
                taskRef.get()?.let { encInFlight.remove(key, it) }
            }
        }
        taskRef.set(task)
        val active = encInFlight.putIfAbsent(key, task) ?: task
        if (active === task) {
            task.start()
        } else {
            task.cancel()
        }
        active.await()
    }

    private fun decodeZipPreviewCollage(zipPath: String, password: String?): Bitmap? {
        val previewBytes = ZipUploader.readPreviewImageEntriesBytes(
            zipPath = zipPath,
            maxCount = 4,
            password = password,
        )
        if (previewBytes.isEmpty()) return null
        val bitmaps = ArrayList<Bitmap>(previewBytes.size)
        for (bytes in previewBytes) {
            val decoded = decodeSampledImageBytes(bytes)
            if (decoded != null && !decoded.isRecycled) {
                bitmaps.add(decoded)
            }
        }
        if (bitmaps.isEmpty()) return null
        if (bitmaps.size == 1) return bitmaps[0]
        return try {
            buildCollageBitmap(bitmaps)
        } finally {
            for (b in bitmaps) {
                if (!b.isRecycled) b.recycle()
            }
        }
    }

    /**
     * Composes 1..4 bitmaps into a crisp square collage (single scaled for 1, split for 2,
     * 1+2 for 3, and 2x2 grid for 4). Caller retains ownership of input [bitmaps].
     */
    fun buildCollageBitmap(
        bitmaps: List<Bitmap>,
        sizePx: Int = TARGET_MAX_PX,
    ): Bitmap? = BitmapUtils.composeCollageBitmap(bitmaps, sizePx)

    fun saveEncryptedThumbnailBytes(
        chatId: Long,
        messageId: Long,
        encryptedBytes: ByteArray,
    ): String? {
        if (encryptedBytes.isEmpty()) return null
        return runCatching {
            val out = File(encryptedThumbsDir, "${chatId}_${messageId}$ENCRYPTED_THUMB_EXT")
            out.writeBytes(encryptedBytes)
            boundedPut(encryptedThumbPathCache, chatId to messageId, out.absolutePath)
            boundedPut(verifiedThumbPaths, out.absolutePath, true)
            maybeEvictDiskCache()
            out.absolutePath
        }.getOrNull()
    }

    suspend fun decryptThumbnailToBytes(encryptedThumbPath: String): ByteArray? = withContext(dispatchers.io) {
        decryptedThumbCache.get(encryptedThumbPath)?.let { return@withContext it }
        val f = File(encryptedThumbPath)
        if (!f.isFile || f.length() <= 0L) return@withContext null
        touchIfStale(f)
        runCatching {
            val decrypted = backupCrypto.decryptThumbnailBytes(f.readBytes()) ?: return@runCatching null
            if (decrypted.isNotEmpty() && decrypted.size <= MAX_CACHED_SINGLE_THUMB_BYTES) {
                decryptedThumbCache.put(encryptedThumbPath, decrypted)
            }
            decrypted
        }.getOrNull()
    }

    suspend fun ensureThumbnail(entity: FileCacheEntity, force: Boolean = false): String? {
        if (entity.thumbnailPath != null &&
            !entity.thumbnailPath!!.contains("/minithumbs/") &&
            isValidThumbnailPath(entity.thumbnailPath)
        ) {
            return entity.thumbnailPath
        }

        getCachedThumbnailPath(entity.chatId, entity.messageId)?.let { cached ->
            if (entity.thumbnailPath != cached) {
                enqueueDbThumbUpdate(entity.chatId, entity.messageId, cached)
            }
            return cached
        }

        val key = entity.chatId to entity.messageId
        if (force) {
            failedAtMs.remove(key)
        }
        val now = System.currentTimeMillis()
        val prevFail = failedAtMs[key]
        if (prevFail != null && now - prevFail < FAIL_COOLDOWN_MS) {
            return null
        }

        inFlight[key]?.let { existing ->
            return existing.await()
        }

        val taskRef = AtomicReference<Deferred<String?>?>()
        val task = scope.async(start = CoroutineStart.LAZY) {
            try {
                val resolved = resolveThumbnailInternal(entity)
                if (resolved == null) {
                    boundedPutFailure(failedAtMs, key, System.currentTimeMillis())
                } else {
                    failedAtMs.remove(key)
                    boundedPut(verifiedThumbPaths, resolved, true)
                    _thumbnailReady.tryEmit(key)
                }
                resolved
            } catch (e: CancellationException) {
                throw e
            } catch (_: Throwable) {
                boundedPutFailure(failedAtMs, key, System.currentTimeMillis())
                null
            } finally {
                taskRef.get()?.let { inFlight.remove(key, it) }
            }
        }
        taskRef.set(task)
        val active = inFlight.putIfAbsent(key, task) ?: task
        if (active === task) {
            task.start()
        } else {
            task.cancel()
        }
        return active.await()
    }

    private suspend fun resolveThumbnailInternal(entity: FileCacheEntity): String? = withContext(dispatchers.io) {
        if (entity.isLocked || entity.isEncryptedVault || BackupCrypto.isEncryptedFileName(entity.fileName)) {
            return@withContext null
        }
        val pinned = offlinePinStore.getPinnedFilePathSync(entity.chatId, entity.messageId)
        val dlLocal = downloadManager.findItem(entity.chatId, entity.messageId)
            ?.takeIf { it.status == DownloadStatus.DONE }
            ?.localPath
            ?.takeIf { File(it).isFile }
        val local = pinned ?: dlLocal
        if (local != null) {
            return@withContext generateFromLocalFile(
                entity.chatId,
                entity.messageId,
                local,
                entity.mimeType,
                entity.fileName,
            )
        }

        if (entity.remoteId.isEmpty()) return@withContext null

        val bucket = classifyFile(entity.mimeType, entity.fileName)
        if ((bucket == FileBucket.IMAGES ||
                bucket == FileBucket.VIDEOS ||
                bucket == FileBucket.PDF ||
                bucket == FileBucket.DOCUMENTS) &&
            entity.chatId != 0L &&
            entity.messageId != 0L
        ) {
            val serverThumb = fastThumbSemaphore.withPermit {
                withTimeoutOrNull(10_000L) {
                    runCatching {
                        telegramClient.requestMessageThumbnail(entity.chatId, entity.messageId)
                    }.getOrNull()
                }
            }
            if (serverThumb != null && isValidThumbnailPath(serverThumb)) {
                enqueueDbThumbUpdate(entity.chatId, entity.messageId, serverThumb)
                if (!serverThumb.contains("/minithumbs/")) {
                    return@withContext serverThumb
                }
            }
        }

        return@withContext when (bucket) {
            FileBucket.IMAGES -> {
                if (entity.fileSize > MAX_REMOTE_IMAGE_BYTES) return@withContext null
                heavyFallbackSemaphore.withPermit {
                    var activeRemoteId = entity.remoteId
                    var terminal = withTimeoutOrNull(20_000L) {
                        telegramClient.downloadFile(activeRemoteId, "")
                            .filter { it is DownloadUpdate.Done || it is DownloadUpdate.Failed }
                            .first()
                    }
                    if (terminal !is DownloadUpdate.Done && entity.chatId != 0L && entity.messageId != 0L) {
                        val refreshed = telegramClient.refreshMessageRemoteId(entity.chatId, entity.messageId)
                        if (!refreshed.isNullOrBlank() && refreshed != activeRemoteId) {
                            activeRemoteId = refreshed
                            terminal = withTimeoutOrNull(20_000L) {
                                telegramClient.downloadFile(activeRemoteId, "")
                                    .filter { it is DownloadUpdate.Done || it is DownloadUpdate.Failed }
                                    .first()
                            }
                        }
                    }
                    val done = terminal as? DownloadUpdate.Done ?: return@withPermit null
                    generateFromLocalFile(
                        entity.chatId,
                        entity.messageId,
                        done.localPath,
                        entity.mimeType,
                        entity.fileName,
                    )
                }
            }
            FileBucket.VIDEOS -> {
                heavyFallbackSemaphore.withPermit {
                    var activeRemoteId = entity.remoteId
                    var streamInfo = telegramClient.openStreamFile(activeRemoteId)
                    if (streamInfo == null && entity.chatId != 0L && entity.messageId != 0L) {
                        val refreshed = telegramClient.refreshMessageRemoteId(entity.chatId, entity.messageId)
                        if (!refreshed.isNullOrBlank() && refreshed != activeRemoteId) {
                            activeRemoteId = refreshed
                            streamInfo = telegramClient.openStreamFile(activeRemoteId)
                        }
                    }
                    if (streamInfo != null && streamInfo.size > 0L) {
                        val dsFrame = try {
                            withTimeoutOrNull(12_000L) {
                                decodeVideoFrameFromDataSource(
                                    TdLibRangeMediaDataSource(
                                        telegramClient = telegramClient,
                                        fileId = streamInfo.fileId,
                                        fileSize = streamInfo.size,
                                        ioDispatcher = dispatchers.io,
                                    ),
                                )
                            }
                        } finally {
                            runCatching { telegramClient.cancelFileStream(streamInfo.fileId) }
                        }
                        if (dsFrame != null) {
                            val saved = writeThumbnailJpeg(entity.chatId, entity.messageId, dsFrame)
                            if (saved != null) {
                                enqueueDbThumbUpdate(entity.chatId, entity.messageId, saved)
                                return@withPermit saved
                            }
                        }
                    }

                    var bytes = withTimeoutOrNull(15_000L) {
                        telegramClient.downloadFileRangeBytes(
                            remoteId = activeRemoteId,
                            offset = 0L,
                            length = VIDEO_PEEK_BYTES,
                        )
                    }
                    if ((bytes == null || bytes.isEmpty()) && entity.chatId != 0L && entity.messageId != 0L) {
                        val refreshed = telegramClient.refreshMessageRemoteId(entity.chatId, entity.messageId)
                        if (!refreshed.isNullOrBlank() && refreshed != activeRemoteId) {
                            activeRemoteId = refreshed
                            bytes = withTimeoutOrNull(15_000L) {
                                telegramClient.downloadFileRangeBytes(
                                    remoteId = activeRemoteId,
                                    offset = 0L,
                                    length = VIDEO_PEEK_BYTES,
                                )
                            }
                        }
                    }
                    if (bytes == null || bytes.isEmpty()) return@withPermit null

                    val ext = entity.fileName.substringAfterLast('.', "mp4")
                        .lowercase()
                        .replace(Regex("[^a-z0-9]"), "")
                        .ifBlank { "mp4" }
                    val tmpVideo = File(thumbsDir, "tmp_vid_${entity.chatId}_${entity.messageId}.$ext")
                    try {
                        tmpVideo.writeBytes(bytes)
                        val frame = decodeVideoFrame(tmpVideo.absolutePath) ?: return@withPermit null
                        val saved = writeThumbnailJpeg(entity.chatId, entity.messageId, frame)
                        if (saved != null) {
                            enqueueDbThumbUpdate(entity.chatId, entity.messageId, saved)
                        }
                        saved
                    } finally {
                        runCatching { tmpVideo.delete() }
                    }
                }
            }
            FileBucket.PDF -> {
                if (entity.fileSize > MAX_REMOTE_PDF_BYTES) return@withContext null
                heavyFallbackSemaphore.withPermit {
                    var activeRemoteId = entity.remoteId
                    var terminal = withTimeoutOrNull(20_000L) {
                        telegramClient.downloadFile(activeRemoteId, "")
                            .filter { it is DownloadUpdate.Done || it is DownloadUpdate.Failed }
                            .first()
                    }
                    if (terminal !is DownloadUpdate.Done && entity.chatId != 0L && entity.messageId != 0L) {
                        val refreshed = telegramClient.refreshMessageRemoteId(entity.chatId, entity.messageId)
                        if (!refreshed.isNullOrBlank() && refreshed != activeRemoteId) {
                            activeRemoteId = refreshed
                            terminal = withTimeoutOrNull(20_000L) {
                                telegramClient.downloadFile(activeRemoteId, "")
                                    .filter { it is DownloadUpdate.Done || it is DownloadUpdate.Failed }
                                    .first()
                            }
                        }
                    }
                    val done = terminal as? DownloadUpdate.Done ?: return@withPermit null
                    generateFromLocalFile(
                        entity.chatId,
                        entity.messageId,
                        done.localPath,
                        entity.mimeType,
                        entity.fileName,
                    )
                }
            }
            else -> null
        }
    }

    @Suppress("DEPRECATION")
    private fun thumbFormatAndExt(): Pair<Bitmap.CompressFormat, String> =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            Bitmap.CompressFormat.WEBP_LOSSY to "webp"
        } else {
            Bitmap.CompressFormat.WEBP to "webp"
        }

    private fun writeThumbnailJpeg(
        chatId: Long,
        messageId: Long,
        rawBmp: Bitmap,
    ): String? {
        val (compressFormat, ext) = thumbFormatAndExt()
        val outFile = File(thumbsDir, "${chatId}_$messageId.$ext")
        val tmpFile = File(thumbsDir, "${chatId}_$messageId.tmp")
        var scaled: Bitmap = rawBmp
        return try {
            scaled = BitmapUtils.scaleToMax(rawBmp, TARGET_MAX_PX)
            FileOutputStream(tmpFile).use { fos ->
                scaled.compress(compressFormat, 78, fos)
            }
            if (tmpFile.isFile && tmpFile.length() > 0L) {
                if (outFile.exists()) outFile.delete()
                if (!tmpFile.renameTo(outFile)) {
                    tmpFile.copyTo(outFile, overwrite = true)
                    tmpFile.delete()
                }
                maybeEvictDiskCache()
                outFile.absolutePath
            } else {
                tmpFile.delete()
                null
            }
        } catch (t: Throwable) {
            tmpFile.delete()
            Log.w("MediaThumbnailCache: failed saving thumb for $chatId/$messageId", t)
            null
        } finally {
            if (scaled !== rawBmp && !scaled.isRecycled) scaled.recycle()
            if (!rawBmp.isRecycled) rawBmp.recycle()
        }
    }

    private fun decodeSampledImageFile(path: String): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(path, bounds)
        if (bounds.outWidth > 0 && bounds.outHeight > 0) {
            val sample = BitmapUtils.computeInSampleSize(bounds.outWidth, bounds.outHeight, TARGET_MAX_PX)
            val bmp = BitmapFactory.decodeFile(
                path,
                BitmapFactory.Options().apply {
                    inSampleSize = sample
                    inPreferredConfig = Bitmap.Config.ARGB_8888
                },
            )
            if (bmp != null) {
                return BitmapUtils.applyExifOrientationFromFile(path, bmp)
            }
        }
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            decodeWithImageDecoderP { ImageDecoder.createSource(File(path)) }
        } else {
            null
        }
    }

    private fun decodeSampledImageBytes(bytes: ByteArray): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        if (bounds.outWidth > 0 && bounds.outHeight > 0) {
            val sample = BitmapUtils.computeInSampleSize(bounds.outWidth, bounds.outHeight, TARGET_MAX_PX)
            val bmp = BitmapFactory.decodeByteArray(
                bytes,
                0,
                bytes.size,
                BitmapFactory.Options().apply {
                    inSampleSize = sample
                    inPreferredConfig = Bitmap.Config.ARGB_8888
                },
            )
            if (bmp != null) {
                return BitmapUtils.applyExifOrientationFromBytes(bytes, bmp)
            }
        }
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            decodeWithImageDecoderP { ImageDecoder.createSource(ByteBuffer.wrap(bytes)) }
        } else {
            null
        }
    }

    private fun decodeVideoFrame(path: String): Bitmap? {
        val retriever = MediaMetadataRetriever()
        return try {
            retriever.setDataSource(path)
            retriever.getFrameAtTime(1_000_000L, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
                ?: retriever.getFrameAtTime(0L, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
        } catch (_: Throwable) {
            null
        } finally {
            runCatching { retriever.release() }
        }
    }

    private fun decodePdfFirstPage(path: String): Bitmap? {
        val srcFile = File(path)
        if (!srcFile.isFile || srcFile.length() < 5L) return null
        val pfd = runCatching {
            ParcelFileDescriptor.open(srcFile, ParcelFileDescriptor.MODE_READ_ONLY)
        }.getOrNull() ?: return null
        return renderPdfPageZero(pfd, srcFile.name)
    }

    private fun decodePdfFirstPageUri(uri: Uri): Bitmap? {
        val pfd = runCatching { ctx.contentResolver.openFileDescriptor(uri, "r") }.getOrNull() ?: return null
        return renderPdfPageZero(pfd, uri.lastPathSegment ?: "pdf")
    }

    private fun renderPdfPageZero(pfd: ParcelFileDescriptor, label: String): Bitmap? = synchronized(PDF_RENDER_LOCK) {
        pfd.use { fd ->
            runCatching {
                PdfRenderer(fd).use { renderer ->
                    if (renderer.pageCount <= 0) return@runCatching null
                    renderer.openPage(0).use { page ->
                        val (targetW, targetH) = computePdfThumbDimensions(page.width, page.height, TARGET_MAX_PX)
                        val bmp = Bitmap.createBitmap(targetW, targetH, Bitmap.Config.ARGB_8888)
                        Canvas(bmp).drawColor(Color.WHITE)
                        page.render(bmp, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                        bmp
                    }
                }
            }.onFailure { t ->
                Log.w("MediaThumbnailCache: failed rendering PDF thumb for $label", t)
            }.getOrNull()
        }
    }

    private fun decodeSampledImageUri(uri: Uri): Bitmap? = runCatching {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        ctx.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
        if (bounds.outWidth > 0 && bounds.outHeight > 0) {
            val sample = BitmapUtils.computeInSampleSize(bounds.outWidth, bounds.outHeight, TARGET_MAX_PX)
            val bmp = ctx.contentResolver.openInputStream(uri)?.use { stream ->
                BitmapFactory.decodeStream(
                    stream,
                    null,
                    BitmapFactory.Options().apply {
                        inSampleSize = sample
                        inPreferredConfig = Bitmap.Config.ARGB_8888
                    },
                )
            }
            if (bmp != null) return@runCatching bmp
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            decodeWithImageDecoderP { ImageDecoder.createSource(ctx.contentResolver, uri) }
        } else {
            null
        }
    }.getOrNull()

    @RequiresApi(Build.VERSION_CODES.P)
    private fun decodeWithImageDecoderP(createSource: () -> ImageDecoder.Source): Bitmap? = runCatching {
        ImageDecoder.decodeBitmap(createSource()) { decoder, info, _ ->
            decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
            val w = info.size.width
            val h = info.size.height
            if (w > TARGET_MAX_PX || h > TARGET_MAX_PX) {
                val scale = minOf(TARGET_MAX_PX.toFloat() / w, TARGET_MAX_PX.toFloat() / h)
                decoder.setTargetSize(
                    (w * scale).toInt().coerceAtLeast(1),
                    (h * scale).toInt().coerceAtLeast(1),
                )
            }
        }
    }.getOrNull()

    private fun decodeVideoFrameUri(uri: Uri): Bitmap? {
        val retriever = MediaMetadataRetriever()
        return try {
            retriever.setDataSource(ctx, uri)
            retriever.getFrameAtTime(1_000_000L, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
                ?: retriever.getFrameAtTime(0L, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
        } catch (_: Throwable) {
            null
        } finally {
            runCatching { retriever.release() }
        }
    }

    private fun decodeVideoFrameFromDataSource(source: MediaDataSource): Bitmap? {
        val retriever = MediaMetadataRetriever()
        return try {
            retriever.setDataSource(source)
            retriever.getFrameAtTime(1_000_000L, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
                ?: retriever.getFrameAtTime(0L, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
        } catch (_: Throwable) {
            null
        } finally {
            runCatching { retriever.release() }
            runCatching { source.close() }
        }
    }

    private class TdLibRangeMediaDataSource(
        private val telegramClient: TelegramClient,
        private val fileId: Int,
        private val fileSize: Long,
        private val ioDispatcher: CoroutineDispatcher,
    ) : MediaDataSource() {
        private val blocks = object : java.util.LinkedHashMap<Long, ByteArray>(8, 0.75f, true) {
            override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Long, ByteArray>?): Boolean = size > 8
        }
        @Volatile private var closed = false

        override fun getSize(): Long = fileSize

        override fun readAt(position: Long, buffer: ByteArray, offset: Int, size: Int): Int {
            if (closed || position < 0L || position >= fileSize) return -1
            if (size == 0) return 0
            val toRead = minOf(size.toLong(), fileSize - position).toInt()
            var copied = 0
            var pos = position
            while (copied < toRead && !closed) {
                val blockIdx = pos / BLOCK_SIZE
                val inBlockOffset = (pos % BLOCK_SIZE).toInt()
                val block = getBlock(blockIdx) ?: break
                if (inBlockOffset >= block.size) break
                val n = minOf(toRead - copied, block.size - inBlockOffset)
                System.arraycopy(block, inBlockOffset, buffer, offset + copied, n)
                copied += n
                pos += n
            }
            return if (copied > 0) copied else -1
        }

        private fun getBlock(blockIdx: Long): ByteArray? {
            synchronized(blocks) {
                blocks[blockIdx]?.let { return it }
            }
            val blockOffset = blockIdx * BLOCK_SIZE
            if (blockOffset >= fileSize) return null
            val wantLen = minOf(BLOCK_SIZE.toLong(), fileSize - blockOffset)
            val state = runCatching {
                runBlocking(ioDispatcher) {
                    withTimeoutOrNull(4_000L) {
                        telegramClient.ensureFileRangeDownloaded(fileId, blockOffset, wantLen)
                    }
                }
            }.getOrNull() ?: return null
            if (state.localPath.isEmpty()) return null
            val f = File(state.localPath)
            if (!f.isFile) return null
            val available = when {
                state.isCompleted -> wantLen
                state.downloadOffset > blockOffset -> 0L
                else -> (state.downloadOffset + state.downloadedPrefixSize - blockOffset).coerceIn(0L, wantLen)
            }
            if (available <= 0L) return null
            val data = runCatching {
                RandomAccessFile(f, "r").use { raf ->
                    val len = minOf(available, (f.length() - blockOffset).coerceAtLeast(0L)).toInt()
                    if (len <= 0) return@use ByteArray(0)
                    ByteArray(len).also { buf ->
                        raf.seek(blockOffset)
                        raf.readFully(buf)
                    }
                }
            }.getOrNull()?.takeIf { it.isNotEmpty() } ?: return null
            synchronized(blocks) {
                blocks[blockIdx] = data
            }
            return data
        }

        override fun close() {
            closed = true
            synchronized(blocks) { blocks.clear() }
        }

        private companion object {
            const val BLOCK_SIZE = 256 * 1024
        }
    }

    companion object {
        const val ENCRYPTED_THUMB_EXT = ".tgethumb"
        private const val TARGET_MAX_PX = 360
        private const val MAX_REMOTE_IMAGE_BYTES = 20L * 1024 * 1024
        private const val MAX_REMOTE_ENC_THUMB_BYTES = 15L * 1024 * 1024
        private const val MAX_REMOTE_PDF_BYTES = 25L * 1024 * 1024
        private const val VIDEO_PEEK_BYTES = 2L * 1024 * 1024
        private const val FAIL_COOLDOWN_MS = 45_000L
        private const val DEFAULT_DISK_LIMIT_BYTES = 128L * 1024 * 1024
        private const val MIN_DISK_LIMIT_BYTES = 10L * 1024 * 1024
        private const val EVICT_WRITE_STRIDE = 20
        private const val EVICT_COOLDOWN_MS = 30_000L
        private const val LRU_TOUCH_INTERVAL_MS = 3_600_000L
        private const val DECRYPTED_MEM_CACHE_BYTES = 8 * 1024 * 1024
        private const val MAX_CACHED_SINGLE_THUMB_BYTES = 2 * 1024 * 1024
        private const val MAX_AUX_CACHE_ENTRIES = 2_000
        private val PDF_RENDER_LOCK = Any()

        private fun <K, V> boundedPut(map: ConcurrentHashMap<K, V>, key: K, value: V) {
            if (map.size >= MAX_AUX_CACHE_ENTRIES && !map.containsKey(key)) {
                map.clear()
            }
            map[key] = value
        }

        private fun <K> boundedPutFailure(map: ConcurrentHashMap<K, Long>, key: K, nowMs: Long) {
            if (map.size >= MAX_AUX_CACHE_ENTRIES && !map.containsKey(key)) {
                map.entries.removeIf { nowMs - it.value >= FAIL_COOLDOWN_MS }
                if (map.size >= MAX_AUX_CACHE_ENTRIES) {
                    map.clear()
                }
            }
            map[key] = nowMs
        }

        internal fun evictOldestFilesToCap(
            dirs: List<File>,
            maxBytes: Long,
        ): Int {
            if (maxBytes <= 0L) return 0
            val files = dirs
                .asSequence()
                .filter { it.isDirectory }
                .flatMap { dir -> (dir.listFiles() ?: emptyArray()).asSequence() }
                .filter { it.isFile }
                .toMutableList()
            if (files.isEmpty()) return 0

            var totalBytes = files.sumOf { it.length() }
            if (totalBytes <= maxBytes) return 0

            val targetBytes = (maxBytes * 85L) / 100L
            files.sortBy { it.lastModified() }
            var evicted = 0
            for (file in files) {
                if (totalBytes <= targetBytes) break
                val len = file.length()
                if (file.delete()) {
                    totalBytes -= len
                    evicted++
                }
            }
            return evicted
        }

        internal fun computePdfThumbDimensions(
            pageWidth: Int,
            pageHeight: Int,
            maxDim: Int = TARGET_MAX_PX,
        ): Pair<Int, Int> {
            val w = pageWidth.coerceAtLeast(1)
            val h = pageHeight.coerceAtLeast(1)
            val scale = minOf(maxDim.toFloat() / w, maxDim.toFloat() / h)
            val targetW = (w * scale).toInt().coerceIn(48, maxDim)
            val targetH = (h * scale).toInt().coerceIn(48, maxDim)
            return targetW to targetH
        }
    }
}
