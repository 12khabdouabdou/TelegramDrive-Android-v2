package com.tgdrive.core.download.index

import com.tgdrive.core.common.DispatchersProvider
import com.tgdrive.core.common.Log
import com.tgdrive.core.db.dao.FileCacheDao
import com.tgdrive.core.db.dao.ZipEntryDao
import com.tgdrive.core.db.entity.FileCacheEntity
import com.tgdrive.core.db.entity.ZipEntryEntity
import com.tgdrive.core.download.sync.CloudSyncManager
import com.tgdrive.core.telegram.TelegramClient
import com.tgdrive.core.zip.SurgicalZipExtractor
import com.tgdrive.core.zip.ZipEntryInfo
import com.tgdrive.core.zip.ZipUploader
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.withContext
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Indexes internal entries of `.zip` archives into Room ([ZipEntryDao]) and triggers
 * cloud index sync without downloading entire multi-gigabyte archives:
 *
 * 1. Immediate indexing on upload (`indexPartEntries`).
 * 2. Local archive listing when already downloaded (`indexLocalEntries`).
 * 3. Remote Central Directory tail-peek (<64 KB typically) via TDLib byte-range reads (`peekRemoteZip`).
 */
@Singleton
class ZipIndexService @Inject constructor(
    private val telegramClient: TelegramClient,
    private val zipEntryDao: ZipEntryDao,
    private val fileCacheDao: FileCacheDao,
    private val cloudSyncManager: CloudSyncManager,
    private val dispatchers: DispatchersProvider,
) {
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
                    Log.w("ZipIndexService: skipping oversized Central Directory (${range.size} bytes) for ${zipFile.fileName}")
                    return@withContext emptyList()
                }
                val cdBytes = telegramClient.downloadFileRangeBytes(zipFile.remoteId, range.offset, range.size)
                    ?: return@withContext emptyList()
                entries = ZipUploader.parseCentralDirectoryEntries(cdBytes)
            }

            if (entries.isEmpty()) return@withContext emptyList()
            indexLocalEntries(zipFile.chatId, zipFile.messageId, zipFile.fileName, entries)
            val nonDirCount = entries.count { !it.isDirectory }
            Log.i("ZipIndexService: remote-peeked $nonDirCount entries in ${zipFile.fileName}")
            entries
        } catch (e: CancellationException) {
            throw e
        } catch (t: Throwable) {
            Log.w("ZipIndexService: peekRemoteEntries failed for ${zipFile.fileName}", t)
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
     * Surgically extracts a single unencrypted entry (`STORED` or `DEFLATED`) from a remote ZIP
     * via TDLib byte-range reads over its Central Directory + Local File Header slice without
     * downloading the entire archive.
     */
    suspend fun extractSingleEntrySurgical(
        zipFile: FileCacheEntity,
        entryPath: String,
        outputFile: File,
    ): Boolean = withContext(dispatchers.io) {
        if (zipFile.remoteId.isBlank()) return@withContext false
        try {
            val totalSize = if (zipFile.fileSize > 0L) {
                zipFile.fileSize
            } else {
                telegramClient.openStreamFile(zipFile.remoteId)?.size ?: 0L
            }
            if (totalSize < 22L) return@withContext false

            val tailLen = minOf(TAIL_PEEK_BYTES, totalSize)
            val tailOffset = (totalSize - tailLen).coerceAtLeast(0L)
            val tailBytes = telegramClient.downloadFileRangeBytes(zipFile.remoteId, tailOffset, tailLen)
                ?: return@withContext false
            val range = ZipUploader.findCentralDirectoryRange(tailBytes, tailOffset) ?: return@withContext false
            if (range.size <= 0L || range.size > MAX_REMOTE_CD_BYTES) return@withContext false
            val relStart = range.offset - tailOffset
            val cdBytes = if (relStart >= 0L && relStart + range.size <= tailBytes.size) {
                tailBytes.copyOfRange(relStart.toInt(), (relStart + range.size).toInt())
            } else {
                telegramClient.downloadFileRangeBytes(zipFile.remoteId, range.offset, range.size)
                    ?: return@withContext false
            }
            val target = SurgicalZipExtractor.parseCentralDirectoryDetailed(cdBytes)
                .firstOrNull { it.name == entryPath && !it.isDirectory }
                ?: return@withContext false

            if (target.isEncrypted) return@withContext false
            if (target.localHeaderOffset < 0L || target.localHeaderOffset >= totalSize) return@withContext false
            if (target.compressedSize < 0L || target.compressedSize > MAX_SURGICAL_ENTRY_BYTES) return@withContext false
            if (target.compressionMethod != SurgicalZipExtractor.METHOD_STORED &&
                target.compressionMethod != SurgicalZipExtractor.METHOD_DEFLATED
            ) {
                return@withContext false
            }

            val maxHeaderPad = 30L + target.name.toByteArray(Charsets.UTF_8).size + 1024L
            val sliceLen = minOf(totalSize - target.localHeaderOffset, maxHeaderPad + target.compressedSize)
            if (sliceLen <= 30L) return@withContext false
            val localSlice = telegramClient.downloadFileRangeBytes(
                zipFile.remoteId,
                target.localHeaderOffset,
                sliceLen,
            ) ?: return@withContext false

            outputFile.parentFile?.mkdirs()
            var wroteCleanly = false
            try {
                outputFile.outputStream().buffered().use { out ->
                    SurgicalZipExtractor.inflateLocalFileHeaderToStream(
                        localSlice = localSlice,
                        compressionMethod = target.compressionMethod,
                        expectedCompressedSize = target.compressedSize,
                        output = out,
                        expectedCrc32 = target.crc32,
                        maxOutputBytes = MAX_SURGICAL_UNCOMPRESSED_BYTES,
                    )
                }
                wroteCleanly = true
            } finally {
                if (!wroteCleanly) {
                    runCatching { outputFile.delete() }
                }
            }
            Log.i("ZipIndexService: surgically extracted '${target.name}' (${sliceLen}B fetched)")
            true
        } catch (e: CancellationException) {
            runCatching { outputFile.delete() }
            throw e
        } catch (t: Throwable) {
            runCatching { outputFile.delete() }
            Log.w("ZipIndexService: extractSingleEntrySurgical failed for '$entryPath'", t)
            false
        }
    }

    companion object {
        private const val TAIL_PEEK_BYTES = 65_536L
        private const val MAX_REMOTE_CD_BYTES = 4L * 1024L * 1024L
        private const val MAX_SURGICAL_ENTRY_BYTES = 64L * 1024L * 1024L
        private const val MAX_SURGICAL_UNCOMPRESSED_BYTES = 128L * 1024L * 1024L
    }
}
