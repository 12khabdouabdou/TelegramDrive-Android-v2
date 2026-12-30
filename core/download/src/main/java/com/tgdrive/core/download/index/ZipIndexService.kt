package com.tgdrive.core.download.index

import com.tgdrive.core.common.DispatchersProvider
import com.tgdrive.core.common.Log
import com.tgdrive.core.db.dao.FileCacheDao
import com.tgdrive.core.db.dao.ZipEntryDao
import com.tgdrive.core.db.entity.FileCacheEntity
import com.tgdrive.core.db.entity.ZipEntryEntity
import com.tgdrive.core.download.sync.CloudSyncManager
import com.tgdrive.core.telegram.TelegramClient
import com.tgdrive.core.zip.SurgicalDecryptException
import com.tgdrive.core.zip.SurgicalZipEntry
import com.tgdrive.core.zip.SurgicalZipExtractor
import com.tgdrive.core.zip.ZipEntryInfo
import com.tgdrive.core.zip.ZipUploader
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.OutputStream
import java.util.LinkedHashMap
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject
import javax.inject.Singleton

enum class SurgicalExtractResult {
    /** Keep UNSUPPORTED first so relaxed MockK test doubles default safely to fallback. */
    UNSUPPORTED,
    SUCCESS,
    PASSWORD_REQUIRED,
    WRONG_PASSWORD,
    FAILED,
}

/**
 * Indexes internal entries of `.zip` archives into Room ([ZipEntryDao]) and triggers
 * cloud index sync without downloading entire multi-gigabyte archives:
 *
 * 1. Immediate indexing on upload (`indexPartEntries`).
 * 2. Local archive listing when already downloaded (`indexLocalEntries`).
 * 3. Remote Central Directory tail-peek (<64 KB typically) via TDLib byte-range reads (`peekRemoteZip`).
 * 4. Surgical byte-range single-entry extraction (plain and encrypted) (`extractSingleEntrySurgicalResult`).
 */
@Singleton
class ZipIndexService @Inject constructor(
    private val telegramClient: TelegramClient,
    private val zipEntryDao: ZipEntryDao,
    private val fileCacheDao: FileCacheDao,
    private val cloudSyncManager: CloudSyncManager,
    private val dispatchers: DispatchersProvider,
) {
    private val cdCacheLock = Any()
    private val cdFetchMutexes = ConcurrentHashMap<String, Mutex>()
    private val detailedCdCache =
        object : LinkedHashMap<String, List<SurgicalZipEntry>>(16, 0.75f, true) {
            override fun removeEldestEntry(
                eldest: MutableMap.MutableEntry<String, List<SurgicalZipEntry>>?,
            ): Boolean = size > MAX_CACHED_CD_ARCHIVES
        }

    private val sliceCacheLock = Any()
    private var cachedRetrySliceKey: String? = null
    private var cachedRetrySliceFile: File? = null
    suspend fun indexPartEntries(
        chatId: Long,
        zipMessageId: Long,
        zipFileName: String,
        entryPaths: List<String>,
        encrypted: Boolean,
    ) = withContext(dispatchers.io) {
        if (entryPaths.isEmpty()) return@withContext
        val now = System.currentTimeMillis()
        val rows = entryPaths.mapNotNull { raw ->
            val path = raw.trimEnd('/')
            if (path.isEmpty()) return@mapNotNull null
            ZipEntryEntity(
                chatId = chatId,
                zipMessageId = zipMessageId,
                zipFileName = zipFileName,
                entryPath = raw,
                entryName = path.substringAfterLast('/'),
                entrySize = 0L,
                isEncrypted = encrypted,
                indexedAt = now,
            )
        }
        if (rows.isNotEmpty()) {
            zipEntryDao.deleteForZip(chatId, zipMessageId)
            rows.chunked(250).forEach { zipEntryDao.upsertAll(it) }
            cloudSyncManager.schedulePushSearchIndex()
        }
    }

    suspend fun indexLocalEntries(
        chatId: Long,
        zipMessageId: Long,
        zipFileName: String,
        entries: List<ZipEntryInfo>,
    ) = withContext(dispatchers.io) {
        val now = System.currentTimeMillis()
        val rows = entries.filterNot { it.isDirectory }.mapNotNull { e ->
            val clean = e.name.trimEnd('/')
            if (clean.isEmpty()) return@mapNotNull null
            ZipEntryEntity(
                chatId = chatId,
                zipMessageId = zipMessageId,
                zipFileName = zipFileName,
                entryPath = e.name,
                entryName = clean.substringAfterLast('/'),
                entrySize = e.uncompressedSize.coerceAtLeast(0L),
                isEncrypted = e.isEncrypted,
                indexedAt = now,
            )
        }
        if (rows.isNotEmpty()) {
            zipEntryDao.deleteForZip(chatId, zipMessageId)
            rows.chunked(250).forEach { zipEntryDao.upsertAll(it) }
            cloudSyncManager.schedulePushSearchIndex()
        }
    }

    /**
     * Fetches only the ZIP Central Directory near the end of the remote file via TDLib
     * range download, indexes all entries into Room, and returns the parsed entries.
     */
    suspend fun peekRemoteEntries(zipFile: FileCacheEntity): List<ZipEntryInfo> = withContext(dispatchers.io) {
        if (zipFile.remoteId.isBlank()) return@withContext emptyList()
        try {
            val totalSize = if (zipFile.fileSize > 0L) {
                zipFile.fileSize
            } else {
                telegramClient.openStreamFile(zipFile.remoteId)?.size ?: 0L
            }
            if (totalSize < 22L) return@withContext emptyList()

            val tailLen = minOf(TAIL_PEEK_BYTES, totalSize)
            val tailOffset = (totalSize - tailLen).coerceAtLeast(0L)
            val tailBytes = telegramClient.downloadFileRangeBytes(zipFile.remoteId, tailOffset, tailLen)
                ?: return@withContext emptyList()

            var entries = ZipUploader.parseCentralDirectoryFromTail(tailBytes, tailOffset)
            if (entries == null) {
                val range = ZipUploader.findCentralDirectoryRange(tailBytes, tailOffset) ?: return@withContext emptyList()
                if (range.size <= 0L || range.size > MAX_REMOTE_CD_BYTES) {
                    Log.w("ZipIndexService: skipping oversized Central Directory (${range.size} bytes) for chat=${zipFile.chatId}, msg=${zipFile.messageId}")
                    return@withContext emptyList()
                }
                val cdBytes = telegramClient.downloadFileRangeBytes(zipFile.remoteId, range.offset, range.size)
                    ?: return@withContext emptyList()
                entries = ZipUploader.parseCentralDirectoryEntries(cdBytes)
            }

            if (entries.isEmpty()) return@withContext emptyList()
            indexLocalEntries(zipFile.chatId, zipFile.messageId, zipFile.fileName, entries)
            val nonDirCount = entries.count { !it.isDirectory }
            Log.i("ZipIndexService: remote-peeked $nonDirCount entries for chat=${zipFile.chatId}, msg=${zipFile.messageId}")
            entries
        } catch (e: CancellationException) {
            throw e
        } catch (t: Throwable) {
            Log.w("ZipIndexService: peekRemoteEntries failed for chat=${zipFile.chatId}, msg=${zipFile.messageId}", t)
            emptyList()
        }
    }

    suspend fun getCachedOrPeekRemoteEntries(zipFile: FileCacheEntity): List<ZipEntryInfo> = withContext(dispatchers.io) {
        val cached = runCatching { zipEntryDao.forZip(zipFile.chatId, zipFile.messageId) }.getOrDefault(emptyList())
        if (cached.isNotEmpty()) {
            return@withContext cached.map { row ->
                ZipEntryInfo(
                    name = row.entryPath,
                    isDirectory = row.entryPath.endsWith("/"),
                    compressedSize = row.entrySize,
                    uncompressedSize = row.entrySize,
                    isEncrypted = row.isEncrypted,
                )
            }
        }
        peekRemoteEntries(zipFile)
    }

    suspend fun peekRemoteZip(zipFile: FileCacheEntity): Int =
        peekRemoteEntries(zipFile).count { !it.isDirectory }

    suspend fun getUnindexedZips(): List<FileCacheEntity> = withContext(dispatchers.io) {
        val indexedKeys = zipEntryDao.indexedZipKeys()
            .mapTo(HashSet()) { it.chatId to it.zipMessageId }
        fileCacheDao.getAllZips()
            .filter { (it.chatId to it.messageId) !in indexedKeys && it.remoteId.isNotBlank() }
    }

    suspend fun indexAllUncachedZips(
        onProgress: (done: Int, total: Int) -> Unit = { _, _ -> },
    ): Int = withContext(dispatchers.io) {
        val targets = getUnindexedZips()
        if (targets.isEmpty()) return@withContext 0
        var totalIndexedEntries = 0
        targets.forEachIndexed { idx, zip ->
            totalIndexedEntries += peekRemoteZip(zip)
            onProgress(idx + 1, targets.size)
        }
        totalIndexedEntries
    }

    /**
     * Surgically extracts a single entry (`STORED` or `DEFLATED`, unencrypted or encrypted via
     * WinZip AES / ZipCrypto) from a remote ZIP via TDLib byte-range reads over its Central Directory
     * + Local File Header slice without downloading the entire archive.
     */
    suspend fun extractSingleEntrySurgical(
        zipFile: FileCacheEntity,
        entryPath: String,
        outputFile: File,
        password: String? = null,
    ): Boolean =
        extractSingleEntrySurgicalResult(zipFile, entryPath, outputFile, password) == SurgicalExtractResult.SUCCESS

    suspend fun extractSingleEntrySurgicalResult(
        zipFile: FileCacheEntity,
        entryPath: String,
        outputFile: File,
        password: String? = null,
    ): SurgicalExtractResult = withContext(dispatchers.io) {
        if (zipFile.remoteId.isBlank()) return@withContext SurgicalExtractResult.UNSUPPORTED
        var newlyDownloadedSliceFile: File? = null
        var keepSliceForRetry = false
        try {
            val totalSize = resolveRemoteSize(zipFile)
            if (totalSize < 22L) return@withContext SurgicalExtractResult.UNSUPPORTED

            val target = loadDetailedCentralDirectory(zipFile, totalSize)
                ?.let { findTargetEntry(it, entryPath) }
                ?: return@withContext SurgicalExtractResult.UNSUPPORTED

            if (target.localHeaderOffset < 0L || target.localHeaderOffset >= totalSize) {
                return@withContext SurgicalExtractResult.UNSUPPORTED
            }
            if (target.compressedSize < 0L || target.compressedSize > MAX_SURGICAL_ENTRY_BYTES) {
                return@withContext SurgicalExtractResult.UNSUPPORTED
            }
            if (target.uncompressedSize > MAX_SURGICAL_UNCOMPRESSED_BYTES) {
                return@withContext SurgicalExtractResult.UNSUPPORTED
            }
            if (!target.isSurgicallySupportedMethod) {
                return@withContext SurgicalExtractResult.UNSUPPORTED
            }
            if (target.isEncrypted && password.isNullOrEmpty()) {
                return@withContext SurgicalExtractResult.PASSWORD_REQUIRED
            }

            val retryKey = "${zipFile.chatId}:${zipFile.messageId}:${zipFile.remoteId}:$entryPath"
            val existingRetryFile = getValidRetrySliceFile(retryKey)
            if (existingRetryFile != null) {
                val res = existingRetryFile.inputStream().buffered().use { sliceIn ->
                    extractSliceStreamToOutput(sliceIn, target, outputFile, password)
                }
                if (res == SurgicalExtractResult.WRONG_PASSWORD && target.isEncrypted) {
                    return@withContext res
                }
                clearCachedRetrySlice()
                return@withContext res
            }

            clearCachedRetrySlice()
            val headerPad = 30L + target.name.toByteArray(Charsets.UTF_8).size + 4096L
            val initialMaxLen = minOf(totalSize - target.localHeaderOffset, headerPad + target.compressedSize)
            if (initialMaxLen <= 30L) return@withContext SurgicalExtractResult.UNSUPPORTED

            if (initialMaxLen <= IN_MEMORY_SLICE_LIMIT_BYTES) {
                var sliceBytes = telegramClient.downloadFileRangeBytes(
                    zipFile.remoteId,
                    target.localHeaderOffset,
                    initialMaxLen,
                ) ?: return@withContext SurgicalExtractResult.FAILED
                if (sliceBytes.size < 30) return@withContext SurgicalExtractResult.FAILED
                val exactLen = SurgicalZipExtractor.computeExactLocalSliceLength(sliceBytes, target.compressedSize)
                    ?: return@withContext SurgicalExtractResult.UNSUPPORTED
                val boundedExactLen = minOf(exactLen, totalSize - target.localHeaderOffset)
                if (boundedExactLen <= 30L || boundedExactLen > MAX_SURGICAL_SLICE_BYTES) {
                    return@withContext SurgicalExtractResult.UNSUPPORTED
                }
                if (boundedExactLen > sliceBytes.size) {
                    val assembled = java.io.ByteArrayOutputStream(boundedExactLen.toInt())
                    assembled.write(sliceBytes)
                    var downloaded = sliceBytes.size.toLong()
                    while (downloaded < boundedExactLen) {
                        val chunkLen = minOf(SURGICAL_CHUNK_BYTES, boundedExactLen - downloaded)
                        val chunk = telegramClient.downloadFileRangeBytes(
                            zipFile.remoteId,
                            target.localHeaderOffset + downloaded,
                            chunkLen,
                        ) ?: return@withContext SurgicalExtractResult.FAILED
                        if (chunk.isEmpty()) return@withContext SurgicalExtractResult.FAILED
                        val toWrite = minOf(chunk.size.toLong(), boundedExactLen - downloaded).toInt()
                        assembled.write(chunk, 0, toWrite)
                        downloaded += toWrite
                    }
                    sliceBytes = assembled.toByteArray()
                } else if (boundedExactLen < sliceBytes.size) {
                    sliceBytes = sliceBytes.copyOf(boundedExactLen.toInt())
                }

                val res = ByteArrayInputStream(sliceBytes).use { sliceIn ->
                    extractSliceStreamToOutput(sliceIn, target, outputFile, password)
                }
                if (res == SurgicalExtractResult.WRONG_PASSWORD && target.isEncrypted) {
                    val savedSlice = allocateRetrySliceFile(outputFile, zipFile.messageId, entryPath)
                    runCatching {
                        savedSlice.writeBytes(sliceBytes)
                        setCachedRetrySlice(retryKey, savedSlice)
                    }.onFailure {
                        runCatching { savedSlice.delete() }
                    }
                } else if (res == SurgicalExtractResult.SUCCESS) {
                    Log.i("ZipIndexService: surgically extracted '${target.name}' (${sliceBytes.size}B fetched)")
                }
                return@withContext res
            }

            val slicesDir = resolveSlicesDir(outputFile).apply { mkdirs() }
            val neededSpace = initialMaxLen + target.uncompressedSize.coerceAtLeast(0L) + 16L * 1024L * 1024L
            if (!ZipUploader.hasEnoughFreeSpace(slicesDir, neededSpace)) {
                Log.w("ZipIndexService: insufficient free cache space for surgical entry '${target.name}'")
                return@withContext SurgicalExtractResult.FAILED
            }

            val firstChunkLen = minOf(initialMaxLen, SURGICAL_CHUNK_BYTES)
            val firstChunk = telegramClient.downloadFileRangeBytes(
                zipFile.remoteId,
                target.localHeaderOffset,
                firstChunkLen,
            ) ?: return@withContext SurgicalExtractResult.FAILED
            if (firstChunk.size < 30) return@withContext SurgicalExtractResult.FAILED

            val exactLen = SurgicalZipExtractor.computeExactLocalSliceLength(firstChunk, target.compressedSize)
                ?: return@withContext SurgicalExtractResult.UNSUPPORTED
            val boundedExactLen = minOf(exactLen, totalSize - target.localHeaderOffset)
            if (boundedExactLen <= 30L || boundedExactLen > MAX_SURGICAL_SLICE_BYTES) {
                return@withContext SurgicalExtractResult.UNSUPPORTED
            }

            val sliceFile = allocateRetrySliceFile(outputFile, zipFile.messageId, entryPath)
            newlyDownloadedSliceFile = sliceFile
            sliceFile.outputStream().buffered().use { sliceOut ->
                val initialWrite = minOf(firstChunk.size.toLong(), boundedExactLen).toInt()
                sliceOut.write(firstChunk, 0, initialWrite)
                var downloaded = initialWrite.toLong()
                while (downloaded < boundedExactLen) {
                    val chunkLen = minOf(SURGICAL_CHUNK_BYTES, boundedExactLen - downloaded)
                    val chunk = telegramClient.downloadFileRangeBytes(
                        zipFile.remoteId,
                        target.localHeaderOffset + downloaded,
                        chunkLen,
                    ) ?: return@withContext SurgicalExtractResult.FAILED
                    if (chunk.isEmpty()) return@withContext SurgicalExtractResult.FAILED
                    val toWrite = minOf(chunk.size.toLong(), boundedExactLen - downloaded).toInt()
                    sliceOut.write(chunk, 0, toWrite)
                    downloaded += toWrite
                }
                sliceOut.flush()
            }

            val res = sliceFile.inputStream().buffered().use { sliceIn ->
                extractSliceStreamToOutput(sliceIn, target, outputFile, password)
            }
            if (res == SurgicalExtractResult.WRONG_PASSWORD && target.isEncrypted) {
                setCachedRetrySlice(retryKey, sliceFile)
                keepSliceForRetry = true
            } else if (res == SurgicalExtractResult.SUCCESS) {
                Log.i("ZipIndexService: surgically extracted '${target.name}' (${boundedExactLen}B fetched)")
            }
            res
        } catch (e: CancellationException) {
            runCatching { outputFile.delete() }
            throw e
        } catch (t: Throwable) {
            runCatching { outputFile.delete() }
            Log.w("ZipIndexService: extractSingleEntrySurgical failed", t)
            SurgicalExtractResult.FAILED
        } finally {
            if (!keepSliceForRetry) {
                newlyDownloadedSliceFile?.let { file ->
                    runCatching { file.delete() }
                }
            }
        }
    }

    /**
     * Surgically fetches a single entry (or an initial byte prefix when [prefixBytesWhenOversized] > 0
     * for oversized media such as videos) solely for thumbnail generation, without touching
     * interactive password-retry slice state.
     */
    suspend fun extractEntryForThumbnail(
        zipFile: FileCacheEntity,
        entryPath: String,
        outputFile: File,
        password: String? = null,
        maxCompressedBytes: Long,
        maxUncompressedBytes: Long,
        prefixBytesWhenOversized: Long = 0L,
    ): SurgicalExtractResult = withContext(dispatchers.io) {
        if (zipFile.remoteId.isBlank()) return@withContext SurgicalExtractResult.UNSUPPORTED
        var tempSliceFile: File? = null
        try {
            val totalSize = resolveRemoteSize(zipFile)
            if (totalSize < 22L) return@withContext SurgicalExtractResult.UNSUPPORTED

            val target = loadDetailedCentralDirectory(zipFile, totalSize)
                ?.let { findTargetEntry(it, entryPath) }
                ?: return@withContext SurgicalExtractResult.UNSUPPORTED

            if (target.localHeaderOffset < 0L || target.localHeaderOffset >= totalSize) {
                return@withContext SurgicalExtractResult.UNSUPPORTED
            }
            if (target.compressedSize < 0L || !target.isSurgicallySupportedMethod) {
                return@withContext SurgicalExtractResult.UNSUPPORTED
            }
            if (target.isEncrypted && password.isNullOrEmpty()) {
                return@withContext SurgicalExtractResult.PASSWORD_REQUIRED
            }

            val usePrefix = target.compressedSize > maxCompressedBytes ||
                target.uncompressedSize > maxUncompressedBytes
            if (usePrefix && prefixBytesWhenOversized <= 0L) {
                return@withContext SurgicalExtractResult.UNSUPPORTED
            }

            val headerPad = 30L + target.name.toByteArray(Charsets.UTF_8).size + 4096L
            val remainingArchive = totalSize - target.localHeaderOffset
            if (remainingArchive <= 30L) return@withContext SurgicalExtractResult.UNSUPPORTED

            if (usePrefix) {
                val fetchLen = minOf(remainingArchive, headerPad + prefixBytesWhenOversized + 65_536L)
                val headBytes = downloadRangeChunked(zipFile.remoteId, target.localHeaderOffset, fetchLen)
                    ?: return@withContext SurgicalExtractResult.FAILED
                if (SurgicalZipExtractor.computeExactLocalSliceLength(headBytes, target.compressedSize) == null) {
                    return@withContext SurgicalExtractResult.UNSUPPORTED
                }
                outputFile.parentFile?.mkdirs()
                var wroteCleanly = false
                return@withContext try {
                    val written = outputFile.outputStream().buffered().use { out ->
                        SurgicalZipExtractor.extractLocalSlicePrefixToStream(
                            sliceInput = ByteArrayInputStream(headBytes),
                            entry = target,
                            output = out,
                            password = password,
                            maxBytes = prefixBytesWhenOversized,
                        )
                    }
                    if (written > 0L) {
                        wroteCleanly = true
                        SurgicalExtractResult.SUCCESS
                    } else {
                        SurgicalExtractResult.FAILED
                    }
                } catch (_: SurgicalDecryptException.PasswordRequired) {
                    SurgicalExtractResult.PASSWORD_REQUIRED
                } catch (_: SurgicalDecryptException.WrongPassword) {
                    SurgicalExtractResult.WRONG_PASSWORD
                } finally {
                    if (!wroteCleanly) {
                        runCatching { outputFile.delete() }
                    }
                }
            }

            val initialMaxLen = minOf(remainingArchive, headerPad + target.compressedSize)
            if (initialMaxLen <= 30L) return@withContext SurgicalExtractResult.UNSUPPORTED

            if (initialMaxLen <= IN_MEMORY_SLICE_LIMIT_BYTES) {
                var sliceBytes = telegramClient.downloadFileRangeBytes(
                    zipFile.remoteId,
                    target.localHeaderOffset,
                    initialMaxLen,
                ) ?: return@withContext SurgicalExtractResult.FAILED
                if (sliceBytes.size < 30) return@withContext SurgicalExtractResult.FAILED
                val exactLen = SurgicalZipExtractor.computeExactLocalSliceLength(sliceBytes, target.compressedSize)
                    ?: return@withContext SurgicalExtractResult.UNSUPPORTED
                val boundedExactLen = minOf(exactLen, remainingArchive)
                if (boundedExactLen <= 30L || boundedExactLen > maxCompressedBytes + headerPad) {
                    return@withContext SurgicalExtractResult.UNSUPPORTED
                }
                if (boundedExactLen > sliceBytes.size) {
                    val extra = downloadRangeChunked(
                        remoteId = zipFile.remoteId,
                        offset = target.localHeaderOffset + sliceBytes.size,
                        totalLength = boundedExactLen - sliceBytes.size,
                    ) ?: return@withContext SurgicalExtractResult.FAILED
                    val assembled = ByteArrayOutputStream(boundedExactLen.toInt())
                    assembled.write(sliceBytes)
                    assembled.write(extra)
                    sliceBytes = assembled.toByteArray()
                } else if (boundedExactLen < sliceBytes.size) {
                    sliceBytes = sliceBytes.copyOf(boundedExactLen.toInt())
                }
                return@withContext ByteArrayInputStream(sliceBytes).use { sliceIn ->
                    extractSliceStreamToOutput(
                        sliceInput = sliceIn,
                        target = target,
                        outputFile = outputFile,
                        password = password,
                        maxOutputBytes = maxUncompressedBytes,
                    )
                }
            }

            val firstChunkLen = minOf(initialMaxLen, SURGICAL_CHUNK_BYTES)
            val firstChunk = telegramClient.downloadFileRangeBytes(
                zipFile.remoteId,
                target.localHeaderOffset,
                firstChunkLen,
            ) ?: return@withContext SurgicalExtractResult.FAILED
            if (firstChunk.size < 30) return@withContext SurgicalExtractResult.FAILED

            val exactLen = SurgicalZipExtractor.computeExactLocalSliceLength(firstChunk, target.compressedSize)
                ?: return@withContext SurgicalExtractResult.UNSUPPORTED
            val boundedExactLen = minOf(exactLen, remainingArchive)
            if (boundedExactLen <= 30L || boundedExactLen > maxCompressedBytes + headerPad) {
                return@withContext SurgicalExtractResult.UNSUPPORTED
            }

            val sliceDir = (outputFile.parentFile ?: File(".")).apply { mkdirs() }
            val sliceFile = File.createTempFile("thumb_slice_", ".bin", sliceDir)
            tempSliceFile = sliceFile
            sliceFile.outputStream().buffered().use { sliceOut ->
                val initialWrite = minOf(firstChunk.size.toLong(), boundedExactLen).toInt()
                sliceOut.write(firstChunk, 0, initialWrite)
                var downloaded = initialWrite.toLong()
                while (downloaded < boundedExactLen) {
                    val chunkLen = minOf(SURGICAL_CHUNK_BYTES, boundedExactLen - downloaded)
                    val chunk = telegramClient.downloadFileRangeBytes(
                        zipFile.remoteId,
                        target.localHeaderOffset + downloaded,
                        chunkLen,
                    ) ?: return@withContext SurgicalExtractResult.FAILED
                    if (chunk.isEmpty()) return@withContext SurgicalExtractResult.FAILED
                    val toWrite = minOf(chunk.size.toLong(), boundedExactLen - downloaded).toInt()
                    sliceOut.write(chunk, 0, toWrite)
                    downloaded += toWrite
                }
                sliceOut.flush()
            }
            sliceFile.inputStream().buffered().use { sliceIn ->
                extractSliceStreamToOutput(
                    sliceInput = sliceIn,
                    target = target,
                    outputFile = outputFile,
                    password = password,
                    maxOutputBytes = maxUncompressedBytes,
                )
            }
        } catch (e: CancellationException) {
            runCatching { outputFile.delete() }
            throw e
        } catch (t: Throwable) {
            runCatching { outputFile.delete() }
            Log.w("ZipIndexService: extractEntryForThumbnail failed", t)
            SurgicalExtractResult.FAILED
        } finally {
            runCatching { tempSliceFile?.delete() }
        }
    }

    /**
     * Verifies [password] against a remote encrypted ZIP by probing the smallest encrypted
     * entry via byte-range read without downloading the full archive.
     */
    suspend fun probeRemoteZipPassword(
        zipFile: FileCacheEntity,
        password: String,
    ): Boolean = withContext(dispatchers.io) {
        if (password.isBlank() || zipFile.remoteId.isBlank()) return@withContext false
        try {
            val totalSize = resolveRemoteSize(zipFile)
            if (totalSize < 22L) return@withContext false
            val entries = loadDetailedCentralDirectory(zipFile, totalSize) ?: return@withContext false
            val target = entries
                .filter { !it.isDirectory && it.isEncrypted && it.isSurgicallySupportedMethod && it.compressedSize >= 0L }
                .minByOrNull { it.compressedSize }
                ?: return@withContext false
            if (target.localHeaderOffset < 0L || target.localHeaderOffset >= totalSize) return@withContext false

            val headerPad = 30L + target.name.toByteArray(Charsets.UTF_8).size + 4096L
            if (target.compressedSize <= SMALL_PROBE_MAX_BYTES) {
                val sliceLen = minOf(totalSize - target.localHeaderOffset, headerPad + target.compressedSize)
                if (sliceLen <= 30L) return@withContext false
                val slice = telegramClient.downloadFileRangeBytes(
                    zipFile.remoteId,
                    target.localHeaderOffset,
                    sliceLen,
                ) ?: return@withContext false
                val exactLen = SurgicalZipExtractor.computeExactLocalSliceLength(slice, target.compressedSize)
                    ?: return@withContext false
                val bounded = minOf(exactLen, slice.size.toLong()).toInt()
                if (bounded <= 30) return@withContext false
                SurgicalZipExtractor.extractLocalSliceToStream(
                    sliceInput = ByteArrayInputStream(slice, 0, bounded),
                    entry = target,
                    output = DiscardOutputStream,
                    password = password,
                    maxOutputBytes = MAX_SURGICAL_UNCOMPRESSED_BYTES,
                )
                true
            } else {
                val headLen = minOf(totalSize - target.localHeaderOffset, headerPad + 128L)
                if (headLen <= 30L) return@withContext false
                val headSlice = telegramClient.downloadFileRangeBytes(
                    zipFile.remoteId,
                    target.localHeaderOffset,
                    headLen,
                ) ?: return@withContext false
                SurgicalZipExtractor.probeLocalHeaderPassword(headSlice, target, password)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Throwable) {
            false
        }
    }

    private suspend fun downloadRangeChunked(
        remoteId: String,
        offset: Long,
        totalLength: Long,
    ): ByteArray? {
        if (totalLength <= 0L) return ByteArray(0)
        val out = ByteArrayOutputStream(minOf(totalLength, IN_MEMORY_SLICE_LIMIT_BYTES).toInt())
        var downloaded = 0L
        while (downloaded < totalLength) {
            val chunkLen = minOf(SURGICAL_CHUNK_BYTES, totalLength - downloaded)
            val chunk = telegramClient.downloadFileRangeBytes(remoteId, offset + downloaded, chunkLen)
                ?: return null
            if (chunk.isEmpty()) return null
            val toWrite = minOf(chunk.size.toLong(), totalLength - downloaded).toInt()
            out.write(chunk, 0, toWrite)
            downloaded += toWrite
        }
        return out.toByteArray()
    }

    private fun findTargetEntry(
        entries: List<SurgicalZipEntry>,
        entryPath: String,
    ): SurgicalZipEntry? {
        entries.firstOrNull { it.name == entryPath && !it.isDirectory }?.let { return it }
        val normalized = entryPath.replace('\\', '/').trimStart('/')
        return entries.firstOrNull {
            !it.isDirectory && it.name.replace('\\', '/').trimStart('/') == normalized
        }
    }

    private fun extractSliceStreamToOutput(
        sliceInput: java.io.InputStream,
        target: SurgicalZipEntry,
        outputFile: File,
        password: String?,
        maxOutputBytes: Long = MAX_SURGICAL_UNCOMPRESSED_BYTES,
    ): SurgicalExtractResult {
        outputFile.parentFile?.mkdirs()
        var wroteCleanly = false
        return try {
            outputFile.outputStream().buffered().use { out ->
                SurgicalZipExtractor.extractLocalSliceToStream(
                    sliceInput = sliceInput,
                    entry = target,
                    output = out,
                    password = password,
                    maxOutputBytes = maxOutputBytes,
                )
            }
            wroteCleanly = true
            SurgicalExtractResult.SUCCESS
        } catch (_: SurgicalDecryptException.PasswordRequired) {
            SurgicalExtractResult.PASSWORD_REQUIRED
        } catch (_: SurgicalDecryptException.WrongPassword) {
            SurgicalExtractResult.WRONG_PASSWORD
        } catch (e: CancellationException) {
            throw e
        } catch (t: Throwable) {
            Log.w("ZipIndexService: extractSliceStreamToOutput failed", t)
            SurgicalExtractResult.FAILED
        } finally {
            if (!wroteCleanly) {
                runCatching { outputFile.delete() }
            }
        }
    }

    private suspend fun resolveRemoteSize(zipFile: FileCacheEntity): Long =
        if (zipFile.fileSize > 0L) {
            zipFile.fileSize
        } else {
            telegramClient.openStreamFile(zipFile.remoteId)?.size ?: 0L
        }

    private suspend fun loadDetailedCentralDirectory(
        zipFile: FileCacheEntity,
        totalSize: Long,
    ): List<SurgicalZipEntry>? {
        val cacheKey = "${zipFile.remoteId}:$totalSize"
        synchronized(cdCacheLock) {
            detailedCdCache[cacheKey]?.let { return it }
        }
        val mutex = cdFetchMutexes.computeIfAbsent(cacheKey) { Mutex() }
        return mutex.withLock {
            synchronized(cdCacheLock) {
                detailedCdCache[cacheKey]?.let { return@withLock it }
            }
            val tailLen = minOf(TAIL_PEEK_BYTES, totalSize)
            val tailOffset = (totalSize - tailLen).coerceAtLeast(0L)
            val tailBytes = telegramClient.downloadFileRangeBytes(zipFile.remoteId, tailOffset, tailLen)
                ?: return@withLock null
            val range = ZipUploader.findCentralDirectoryRange(tailBytes, tailOffset) ?: return@withLock null
            if (range.size <= 0L || range.size > MAX_REMOTE_CD_BYTES) return@withLock null
            val relStart = range.offset - tailOffset
            val cdBytes = if (relStart >= 0L && relStart + range.size <= tailBytes.size) {
                tailBytes.copyOfRange(relStart.toInt(), (relStart + range.size).toInt())
            } else {
                telegramClient.downloadFileRangeBytes(zipFile.remoteId, range.offset, range.size)
                    ?: return@withLock null
            }
            val parsed = SurgicalZipExtractor.parseCentralDirectoryDetailed(cdBytes)
            if (parsed.isNotEmpty()) {
                synchronized(cdCacheLock) {
                    detailedCdCache[cacheKey] = parsed
                }
            }
            parsed
        }
    }

    private fun resolveSlicesDir(outputFile: File): File {
        val parent = outputFile.parentFile
        return when {
            parent == null -> File(".slices")
            parent.name == "zip_extracts" -> File(parent, ".slices")
            parent.name == "swipe" && parent.parentFile?.name == "zip_extracts" ->
                File(parent.parentFile!!, ".slices")
            parent.parentFile?.name == "zip_single_save" && parent.parentFile?.parentFile != null ->
                File(File(parent.parentFile!!.parentFile!!, "zip_extracts"), ".slices")
            else -> File(parent, ".slices")
        }
    }

    private fun allocateRetrySliceFile(
        outputFile: File,
        messageId: Long,
        entryPath: String,
    ): File {
        val slicesDir = resolveSlicesDir(outputFile).apply { mkdirs() }
        val hashHex = entryPath.hashCode().toUInt().toString(16)
        return File(slicesDir, "slice_${messageId}_$hashHex.bin")
    }

    private fun getValidRetrySliceFile(retryKey: String): File? =
        synchronized(sliceCacheLock) {
            if (cachedRetrySliceKey == retryKey) {
                cachedRetrySliceFile?.takeIf { it.isFile && it.length() > 30L }
            } else {
                null
            }
        }

    private fun setCachedRetrySlice(retryKey: String, file: File) {
        synchronized(sliceCacheLock) {
            if (cachedRetrySliceFile != null && cachedRetrySliceFile != file) {
                runCatching { cachedRetrySliceFile?.delete() }
            }
            cachedRetrySliceKey = retryKey
            cachedRetrySliceFile = file
        }
    }

    private fun clearCachedRetrySlice() {
        synchronized(sliceCacheLock) {
            cachedRetrySliceFile?.let { f -> runCatching { f.delete() } }
            cachedRetrySliceKey = null
            cachedRetrySliceFile = null
        }
    }

    private object DiscardOutputStream : OutputStream() {
        override fun write(b: Int) = Unit
        override fun write(b: ByteArray, off: Int, len: Int) = Unit
    }

    companion object {
        private const val TAIL_PEEK_BYTES = 65_536L
        private const val MAX_REMOTE_CD_BYTES = 4L * 1024L * 1024L
        private const val MAX_SURGICAL_ENTRY_BYTES = 512L * 1024L * 1024L
        private const val MAX_SURGICAL_SLICE_BYTES = 512L * 1024L * 1024L + 1024L * 1024L
        private const val MAX_SURGICAL_UNCOMPRESSED_BYTES = 512L * 1024L * 1024L
        private const val IN_MEMORY_SLICE_LIMIT_BYTES = 2L * 1024L * 1024L
        private const val SURGICAL_CHUNK_BYTES = 4L * 1024L * 1024L
        private const val SMALL_PROBE_MAX_BYTES = 65_536L
        private const val MAX_CACHED_CD_ARCHIVES = 16
        const val THUMB_MAX_IMAGE_COMPRESSED_BYTES = 15L * 1024L * 1024L
        const val THUMB_MAX_IMAGE_UNCOMPRESSED_BYTES = 25L * 1024L * 1024L
        const val THUMB_MAX_PDF_COMPRESSED_BYTES = 12L * 1024L * 1024L
        const val THUMB_MAX_PDF_UNCOMPRESSED_BYTES = 25L * 1024L * 1024L
        const val THUMB_MAX_VIDEO_FULL_BYTES = 8L * 1024L * 1024L
        const val THUMB_VIDEO_PREFIX_BYTES = 2L * 1024L * 1024L
    }
}
