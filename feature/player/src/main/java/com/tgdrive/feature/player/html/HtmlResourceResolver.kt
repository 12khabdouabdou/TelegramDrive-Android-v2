package com.tgdrive.feature.player.html

import com.tgdrive.core.db.dao.FileCacheDao
import com.tgdrive.core.db.dao.TrashEntryDao
import com.tgdrive.core.db.entity.FileCacheEntity
import com.tgdrive.core.download.DownloadManager
import com.tgdrive.core.download.LocalFileResolver
import com.tgdrive.core.download.OfflinePinStore
import com.tgdrive.core.download.index.SurgicalExtractResult
import com.tgdrive.core.download.index.ZipIndexService
import com.tgdrive.core.download.sync.CloudSyncManager
import com.tgdrive.core.security.BackupCrypto
import com.tgdrive.core.telegram.TelegramClient
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import net.lingala.zip4j.ZipFile
import java.io.ByteArrayInputStream
import java.io.File
import java.io.FileInputStream
import java.io.InputStream
import java.net.URI
import java.net.URLDecoder
import java.net.URLEncoder
import java.security.MessageDigest
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import kotlin.coroutines.CoroutineContext

data class ByteRange(
    val start: Long,
    val endInclusive: Long,
    val totalSize: Long,
)

data class ResolvedHtmlResource(
    val statusCode: Int,
    val reasonPhrase: String,
    val mimeType: String,
    val encoding: String?,
    val headers: Map<String, String>,
    val openStream: () -> InputStream,
)

sealed interface HtmlSource {
    data class ChannelSite(
        val chatId: Long,
        val entryMessageId: Long,
        val entryPath: String,
        val baseDir: String,
        val entryTitle: String,
        val isEncryptedOrLocked: Boolean,
        val filesByExactPath: Map<String, FileCacheEntity>,
        val filesByLowerPath: Map<String, FileCacheEntity>,
        val allowLocked: Boolean = false,
        val allowEncrypted: Boolean = false,
    ) : HtmlSource

    data class ZipSite(
        val chatId: Long,
        val zipMessageId: Long,
        val zipEntity: FileCacheEntity?,
        val localZipPath: String?,
        val entryPath: String,
        val baseDir: String,
        val entryTitle: String,
        val isEncrypted: Boolean,
        val password: String?,
        val entriesByExactPath: Map<String, String>,
        val entriesByLowerPath: Map<String, String>,
    ) : HtmlSource

    data class LocalSingleFile(
        val file: File,
        val displayName: String,
        val isSecureContent: Boolean = false,
    ) : HtmlSource
}

/**
 * Resolves HTML pages and all linked sub-resources (CSS, JS, images, fonts, JSON, audio/video)
 * directly from Telegram channel/folder files or `.zip` archives under a virtual `https://tgdrive.local` origin.
 */
class HtmlResourceResolver(
    private val telegramClient: TelegramClient,
    private val fileCacheDao: FileCacheDao,
    private val trashEntryDao: TrashEntryDao,
    private val cloudSyncManager: CloudSyncManager,
    private val downloadManager: DownloadManager,
    private val offlinePinStore: OfflinePinStore?,
    private val zipIndexService: ZipIndexService,
    private val backupCrypto: BackupCrypto,
    cacheRootDir: File,
    private val ioContext: CoroutineContext,
    private val maxLocalZipEntryBytes: Long = MAX_LOCAL_ZIP_ENTRY_BYTES,
) {
    private val sessionCacheDir = File(cacheRootDir, "html_preview_${System.nanoTime()}").apply { mkdirs() }
    private val assetMutexes = ConcurrentHashMap<String, Mutex>()

    suspend fun prepareChannelSite(
        chatId: Long,
        messageId: Long,
    ): HtmlSource.ChannelSite? {
        if (messageId == 0L) return null
        val target = resolveChannelEntity(chatId, messageId) ?: return null
        val resolvedChatId = target.chatId
        val trashedIds = runCatching { trashEntryDao.getMessageIdsForChat(resolvedChatId).toHashSet() }
            .getOrDefault(emptySet())
        if (target.messageId in trashedIds) return null

        val targetIsEncrypted = BackupCrypto.isEncryptedFileName(target.fileName) || target.isEncryptedVault
        val targetIsLocked = target.isLocked
        val hasVaultKey = backupCrypto.hasVaultPassphrase()

        val targetLogicalName = if (targetIsEncrypted && hasVaultKey) {
            BackupCrypto.stripEncryptedExtension(target.fileName)
        } else {
            target.fileName
        }.replace('\\', '/').trim('/')
        val targetCloudVpath = runCatching {
            cloudSyncManager.getCloudVirtualPath(resolvedChatId, target.messageId)
        }.getOrNull().orEmpty()
        val targetVpath = target.virtualPath.ifBlank { targetCloudVpath }
            .replace('\\', '/')
            .trim('/')
        val entryFullPath = combinePath(targetVpath, targetLogicalName)
        val baseDir = entryFullPath.substringBeforeLast('/', "")

        val allRows = runCatching { fileCacheDao.forChat(resolvedChatId) }.getOrDefault(listOf(target))
        val exactMap = LinkedHashMap<String, FileCacheEntity>(allRows.size * 2)
        val lowerMap = LinkedHashMap<String, FileCacheEntity>(allRows.size * 2)

        for (row in allRows) {
            if (row.messageId in trashedIds) continue
            val isTargetRow = row.messageId == target.messageId
            val rowIsEncrypted = BackupCrypto.isEncryptedFileName(row.fileName) || row.isEncryptedVault
            if (!isTargetRow && row.isLocked && !targetIsLocked) continue
            if (!isTargetRow && rowIsEncrypted && !targetIsEncrypted) continue

            val logicalName = if (rowIsEncrypted && hasVaultKey) {
                BackupCrypto.stripEncryptedExtension(row.fileName)
            } else {
                row.fileName
            }
            val cleanName = logicalName.replace('\\', '/').trim('/')
            if (cleanName.isEmpty()) continue
            val cloudVpath = runCatching {
                cloudSyncManager.getCloudVirtualPath(resolvedChatId, row.messageId)
            }.getOrNull().orEmpty()
            val vpath = row.virtualPath.ifBlank { cloudVpath }
                .replace('\\', '/')
                .trim('/')
            val fullPath = combinePath(vpath, cleanName)
            if (!isTargetRow && !isWithinBaseDir(baseDir, fullPath)) continue

            exactMap.putIfAbsent(fullPath, row)
            lowerMap.putIfAbsent(fullPath.lowercase(Locale.US), row)
        }

        if (entryFullPath.isNotEmpty()) {
            exactMap.putIfAbsent(entryFullPath, target)
            lowerMap.putIfAbsent(entryFullPath.lowercase(Locale.US), target)
        }

        val displayTitle = BackupCrypto.stripEncryptedExtension(target.fileName).substringAfterLast('/')
        return HtmlSource.ChannelSite(
            chatId = resolvedChatId,
            entryMessageId = target.messageId,
            entryPath = entryFullPath,
            baseDir = baseDir,
            entryTitle = displayTitle,
            isEncryptedOrLocked = targetIsLocked || targetIsEncrypted,
            filesByExactPath = exactMap,
            filesByLowerPath = lowerMap,
            allowLocked = targetIsLocked,
            allowEncrypted = targetIsEncrypted,
        )
    }

    suspend fun prepareZipSite(
        chatId: Long,
        zipMessageId: Long,
        entryPath: String,
        localZipPath: String?,
        password: String?,
    ): HtmlSource.ZipSite? {
        val normEntry = normalizeRelativePath(entryPath.replace('\\', '/').trimStart('/')) ?: return null
        val localFile = localZipPath?.let(::File)?.takeIf { it.isFile && it.length() > 0L }
        val zipEntity = if (zipMessageId != 0L) resolveZipEntity(chatId, zipMessageId) else null
        val resolvedChatId = zipEntity?.chatId?.takeIf { it != 0L } ?: chatId

        val exactMap = LinkedHashMap<String, String>()
        val lowerMap = LinkedHashMap<String, String>()
        var anyEncrypted = false
        var entryIsEncrypted = false

        if (localFile != null) {
            runCatching {
                ZipFile(localFile).use { zip ->
                    for (header in zip.fileHeaders) {
                        if (header.isDirectory) continue
                        if (header.isEncrypted) anyEncrypted = true
                        val norm = header.fileName.replace('\\', '/').trimStart('/')
                        if (norm.isEmpty()) continue
                        if (norm == normEntry || norm.equals(normEntry, ignoreCase = true)) {
                            entryIsEncrypted = header.isEncrypted
                        }
                        exactMap.putIfAbsent(norm, header.fileName)
                        lowerMap.putIfAbsent(norm.lowercase(Locale.US), header.fileName)
                    }
                }
            }
        } else if (zipEntity != null) {
            val entries = runCatching { zipIndexService.getCachedOrPeekRemoteEntries(zipEntity) }
                .getOrDefault(emptyList())
            for (e in entries) {
                if (e.isDirectory) continue
                if (e.isEncrypted) anyEncrypted = true
                val norm = e.name.replace('\\', '/').trimStart('/')
                if (norm.isEmpty()) continue
                if (norm == normEntry || norm.equals(normEntry, ignoreCase = true)) {
                    entryIsEncrypted = e.isEncrypted
                }
                exactMap.putIfAbsent(norm, e.name)
                lowerMap.putIfAbsent(norm.lowercase(Locale.US), e.name)
            }
        }

        val resolvedEntry = exactMap[normEntry] ?: lowerMap[normEntry.lowercase(Locale.US)] ?: return null
        val resolvedNormEntry = resolvedEntry.replace('\\', '/').trimStart('/')
        val baseDir = resolvedNormEntry.substringBeforeLast('/', "")
        val displayTitle = resolvedNormEntry.substringAfterLast('/')
        return HtmlSource.ZipSite(
            chatId = resolvedChatId,
            zipMessageId = zipMessageId,
            zipEntity = zipEntity,
            localZipPath = localFile?.absolutePath,
            entryPath = resolvedNormEntry,
            baseDir = baseDir,
            entryTitle = displayTitle,
            isEncrypted = entryIsEncrypted || anyEncrypted,
            password = password,
            entriesByExactPath = exactMap,
            entriesByLowerPath = lowerMap,
        )
    }

    suspend fun ensureZipEntryExtracted(
        site: HtmlSource.ZipSite,
        entryName: String = site.entryPath,
    ): File? {
        val resolvedName = site.entriesByExactPath[entryName]
            ?: site.entriesByLowerPath[entryName.lowercase(Locale.US)]
            ?: entryName
        val key = "zip:${site.chatId}:${site.zipMessageId}:$resolvedName:${site.localZipPath.orEmpty()}"
        val cacheFile = File(sessionCacheDir, "z_${shaHex(key)}_${safeLeafName(resolvedName)}")
        if (cacheFile.isFile && cacheFile.length() > 0L) return cacheFile

        val mutex = assetMutexes.computeIfAbsent(key) { Mutex() }
        return mutex.withLock {
            if (cacheFile.isFile && cacheFile.length() > 0L) return@withLock cacheFile
            sessionCacheDir.mkdirs()
            val localZip = site.localZipPath?.let(::File)?.takeIf { it.isFile }
            if (localZip != null) {
                val ok = runCatching {
                    val zip = if (!site.password.isNullOrEmpty()) {
                        ZipFile(localZip, site.password.toCharArray())
                    } else {
                        ZipFile(localZip)
                    }
                    zip.use { zf ->
                        val header = zf.getFileHeader(resolvedName)
                            ?: zf.fileHeaders.firstOrNull {
                                !it.isDirectory && it.fileName.replace('\\', '/').trimStart('/') ==
                                    resolvedName.replace('\\', '/').trimStart('/')
                            }
                            ?: return@runCatching false
                        val tmp = File(sessionCacheDir, ".tmp_${shaHex(key)}_${System.nanoTime()}")
                        try {
                            val copied = zf.getInputStream(header).use { input ->
                                tmp.outputStream().buffered().use { out ->
                                    copyBounded(
                                        input = input,
                                        out = out,
                                        maxBytes = maxLocalZipEntryBytes,
                                        compressedSize = header.compressedSize,
                                    )
                                }
                            }
                            if (!copied) return@runCatching false
                            if (!tmp.renameTo(cacheFile)) {
                                tmp.copyTo(cacheFile, overwrite = true)
                            }
                            true
                        } finally {
                            runCatching { tmp.delete() }
                        }
                    }
                }.getOrDefault(false)
                if (ok && cacheFile.isFile) cacheFile else null
            } else {
                val entity = site.zipEntity ?: return@withLock null
                val tmp = File(sessionCacheDir, ".tmp_${shaHex(key)}_${System.nanoTime()}")
                try {
                    val res = zipIndexService.extractSingleEntrySurgicalResult(
                        zipFile = entity,
                        entryPath = resolvedName,
                        outputFile = tmp,
                        password = site.password,
                    )
                    if (res == SurgicalExtractResult.SUCCESS && tmp.isFile) {
                        if (!tmp.renameTo(cacheFile)) {
                            tmp.copyTo(cacheFile, overwrite = true)
                        }
                        if (cacheFile.isFile) cacheFile else null
                    } else {
                        null
                    }
                } finally {
                    runCatching { tmp.delete() }
                }
            }
        }
    }

    suspend fun resolveRequest(
        source: HtmlSource,
        requestUrl: String,
        rangeHeader: String? = null,
        allowExternalNetwork: Boolean = false,
    ): ResolvedHtmlResource {
        val uri = try {
            URI(requestUrl)
        } catch (_: Throwable) {
            return errorResponse(400, "Bad Request")
        }
        if (!uri.host.equals(VIRTUAL_HOST, ignoreCase = true)) {
            return errorResponse(403, "Forbidden")
        }
        val rawPath = uri.rawPath.orEmpty()
        val normalized = normalizeRelativePath(rawPath) ?: return errorResponse(403, "Forbidden")

        return when (source) {
            is HtmlSource.ChannelSite -> resolveChannelRequest(source, normalized, rangeHeader, allowExternalNetwork)
            is HtmlSource.ZipSite -> resolveZipRequest(source, normalized, rangeHeader, allowExternalNetwork)
            is HtmlSource.LocalSingleFile -> resolveLocalSingleRequest(source, normalized, rangeHeader, allowExternalNetwork)
        }
    }

    suspend fun ensureDecryptedChannelEntry(site: HtmlSource.ChannelSite): File? {
        val entry = site.filesByExactPath[site.entryPath] ?: return null
        val isEncrypted = BackupCrypto.isEncryptedFileName(entry.fileName) || entry.isEncryptedVault
        if (!isEncrypted || !site.allowEncrypted) return null
        return getOrDecryptChannelEntity(entry)
    }

    fun copyToSessionTemp(
        sourceFile: File,
        displayName: String,
    ): File? {
        if (!sourceFile.isFile) return null
        return runCatching {
            sessionCacheDir.mkdirs()
            val copy = File(sessionCacheDir, "src_${System.nanoTime()}_${safeLeafName(displayName)}")
            sourceFile.copyTo(copy, overwrite = true)
            copy
        }.getOrNull()
    }

    fun clearSessionCache() {
        runCatching { sessionCacheDir.deleteRecursively() }
    }

    private suspend fun resolveChannelRequest(
        site: HtmlSource.ChannelSite,
        normalizedPath: String,
        rangeHeader: String?,
        allowExternalNetwork: Boolean,
    ): ResolvedHtmlResource {
        val prefix = "chat/${site.chatId}/"
        val candidateEntity = when {
            normalizedPath == "chat/${site.chatId}" -> findChannelFile(site, site.entryPath)
            normalizedPath.startsWith(prefix) -> {
                val rel = normalizedPath.removePrefix(prefix)
                if (!isWithinBaseDir(site.baseDir, rel)) return errorResponse(403, "Forbidden")
                findChannelFileWithIndex(site, rel)
            }
            else -> {
                val underBase = combinePath(site.baseDir, normalizedPath)
                if (!isWithinBaseDir(site.baseDir, underBase)) return errorResponse(403, "Forbidden")
                findChannelFileWithIndex(site, underBase)
            }
        } ?: return errorResponse(404, "Not Found")

        val isTarget = candidateEntity.messageId == site.entryMessageId
        if (!isTarget && candidateEntity.isLocked && !site.allowLocked) {
            return errorResponse(403, "Forbidden")
        }
        val isEncrypted = BackupCrypto.isEncryptedFileName(candidateEntity.fileName) || candidateEntity.isEncryptedVault
        if (!isTarget && isEncrypted && !site.allowEncrypted) {
            return errorResponse(403, "Forbidden")
        }
        val logicalName = if (isEncrypted) {
            BackupCrypto.stripEncryptedExtension(candidateEntity.fileName)
        } else {
            candidateEntity.fileName
        }
        val (mime, encoding) = guessWebMimeType(logicalName)

        if (isEncrypted) {
            val plainFile = getOrDecryptChannelEntity(candidateEntity)
                ?: return errorResponse(404, "Encrypted resource unavailable")
            return serveLocalFile(plainFile, mime, encoding, rangeHeader, isSecure = true, allowExternalNetwork = allowExternalNetwork)
        }

        val readyLocal = LocalFileResolver.resolve(
            offlinePinStore = offlinePinStore,
            downloadManager = downloadManager,
            chatId = candidateEntity.chatId,
            messageId = candidateEntity.messageId,
        )?.let(::File)?.takeIf { it.isFile && it.length() > 0L }
        if (readyLocal != null) {
            return serveLocalFile(readyLocal, mime, encoding, rangeHeader, isSecure = site.isEncryptedOrLocked, allowExternalNetwork = allowExternalNetwork)
        }

        val cached = File(sessionCacheDir, "c_${candidateEntity.chatId}_${candidateEntity.messageId}")
        if (cached.isFile && cached.length() > 0L) {
            return serveLocalFile(cached, mime, encoding, rangeHeader, isSecure = site.isEncryptedOrLocked, allowExternalNetwork = allowExternalNetwork)
        }

        val info = openStreamInfoWithRefresh(
            telegramClient = telegramClient,
            chatId = candidateEntity.chatId,
            messageId = candidateEntity.messageId,
            remoteId = candidateEntity.remoteId,
        ) ?: return errorResponse(404, "Remote Telegram stream unavailable")

        if (info.isCompleted && info.localPath.isNotBlank()) {
            val completedFile = File(info.localPath)
            if (completedFile.isFile && completedFile.length() > 0L) {
                return serveLocalFile(completedFile, mime, encoding, rangeHeader, isSecure = site.isEncryptedOrLocked, allowExternalNetwork = allowExternalNetwork)
            }
        }

        val totalSize = if (info.size > 0L) info.size else candidateEntity.fileSize.coerceAtLeast(0L)
        if (!rangeHeader.isNullOrBlank() || totalSize > MAX_CACHEABLE_ASSET_BYTES || totalSize <= 0L) {
            if (!rangeHeader.isNullOrBlank()) {
                val parsedRange = parseByteRange(rangeHeader, totalSize)
                    ?: return rangeNotSatisfiableResponse(totalSize)
                val sliceLen = parsedRange.endInclusive - parsedRange.start + 1L
                return ResolvedHtmlResource(
                    statusCode = 206,
                    reasonPhrase = "Partial Content",
                    mimeType = mime,
                    encoding = encoding,
                    headers = baseHeaders(
                        contentLength = sliceLen,
                        isSecure = site.isEncryptedOrLocked,
                        contentRange = "bytes ${parsedRange.start}-${parsedRange.endInclusive}/$totalSize",
                        allowExternalNetwork = allowExternalNetwork,
                    ),
                    openStream = {
                        TdLibRangeInputStream(
                            telegramClient = telegramClient,
                            streamInfo = info,
                            startOffset = parsedRange.start,
                            endInclusive = parsedRange.endInclusive,
                            ioContext = ioContext,
                        )
                    },
                )
            }
            val streamEnd = if (totalSize > 0L) totalSize - 1L else Long.MAX_VALUE / 2L
            return ResolvedHtmlResource(
                statusCode = 200,
                reasonPhrase = "OK",
                mimeType = mime,
                encoding = encoding,
                headers = baseHeaders(
                    contentLength = totalSize.takeIf { it > 0L },
                    isSecure = site.isEncryptedOrLocked,
                    allowExternalNetwork = allowExternalNetwork,
                ),
                openStream = {
                    TdLibRangeInputStream(
                        telegramClient = telegramClient,
                        streamInfo = info,
                        startOffset = 0L,
                        endInclusive = streamEnd,
                        ioContext = ioContext,
                    )
                },
            )
        }

        val materialized = materializeTelegramAssetToCache(candidateEntity, info, totalSize, cached)
            ?: return errorResponse(502, "Failed to stream asset from Telegram")
        return serveLocalFile(materialized, mime, encoding, rangeHeader, isSecure = site.isEncryptedOrLocked, allowExternalNetwork = allowExternalNetwork)
    }

    private suspend fun resolveZipRequest(
        site: HtmlSource.ZipSite,
        normalizedPath: String,
        rangeHeader: String?,
        allowExternalNetwork: Boolean,
    ): ResolvedHtmlResource {
        val prefix = "zip/${site.chatId}/${site.zipMessageId}/"
        val realEntry = when {
            normalizedPath == "zip/${site.chatId}/${site.zipMessageId}" -> site.entriesByExactPath[site.entryPath]
            normalizedPath.startsWith(prefix) -> {
                val rel = normalizedPath.removePrefix(prefix)
                findZipEntryWithIndex(site, rel)
            }
            else -> {
                val underBase = combinePath(site.baseDir, normalizedPath)
                findZipEntryWithIndex(site, underBase) ?: findZipEntryWithIndex(site, normalizedPath)
            }
        } ?: return errorResponse(404, "Not Found")

        val extracted = ensureZipEntryExtracted(site, realEntry)
            ?: return errorResponse(404, "ZIP entry unavailable")
        val (mime, encoding) = guessWebMimeType(realEntry)
        return serveLocalFile(extracted, mime, encoding, rangeHeader, isSecure = site.isEncrypted, allowExternalNetwork = allowExternalNetwork)
    }

    private fun resolveLocalSingleRequest(
        source: HtmlSource.LocalSingleFile,
        normalizedPath: String,
        rangeHeader: String?,
        allowExternalNetwork: Boolean,
    ): ResolvedHtmlResource {
        val expected = "local/${source.displayName.replace('\\', '/').trim('/')}"
        if (!normalizedPath.equals(expected, ignoreCase = true) || !source.file.isFile) {
            return errorResponse(404, "Not Found")
        }
        val (mime, encoding) = guessWebMimeType(source.displayName)
        return serveLocalFile(source.file, mime, encoding, rangeHeader, isSecure = source.isSecureContent, allowExternalNetwork = allowExternalNetwork)
    }

    private suspend fun getOrDecryptChannelEntity(entity: FileCacheEntity): File? {
        val key = "dec:${entity.chatId}:${entity.messageId}"
        val decFile = File(sessionCacheDir, "dec_${entity.chatId}_${entity.messageId}")
        if (decFile.isFile && decFile.length() > 0L) return decFile

        val mutex = assetMutexes.computeIfAbsent(key) { Mutex() }
        return mutex.withLock {
            if (decFile.isFile && decFile.length() > 0L) return@withLock decFile
            sessionCacheDir.mkdirs()

            val localEnc = LocalFileResolver.resolve(
                offlinePinStore = offlinePinStore,
                downloadManager = downloadManager,
                chatId = entity.chatId,
                messageId = entity.messageId,
            )?.let(::File)?.takeIf { it.isFile && it.length() > 0L }

            var tempDownloadedEnc: File? = null
            val encSource = if (localEnc != null) {
                localEnc
            } else {
                val info = openStreamInfoWithRefresh(
                    telegramClient = telegramClient,
                    chatId = entity.chatId,
                    messageId = entity.messageId,
                    remoteId = entity.remoteId,
                ) ?: return@withLock null
                val encSize = if (info.size > 0L) info.size else entity.fileSize
                if (encSize <= 0L || encSize > MAX_CACHEABLE_ASSET_BYTES) return@withLock null
                val tmpEnc = File(sessionCacheDir, ".enc_${entity.chatId}_${entity.messageId}_${System.nanoTime()}")
                tempDownloadedEnc = tmpEnc
                downloadWholeStreamToFile(info, encSize, tmpEnc) ?: return@withLock null
            }

            val tmpPlain = File(sessionCacheDir, ".dec_${entity.chatId}_${entity.messageId}_${System.nanoTime()}")
            try {
                backupCrypto.decryptFile(
                    inputFile = encSource,
                    outputFile = tmpPlain,
                    passphrase = null,
                )
                if (!tmpPlain.renameTo(decFile)) {
                    tmpPlain.copyTo(decFile, overwrite = true)
                }
                if (decFile.isFile) decFile else null
            } catch (e: CancellationException) {
                throw e
            } catch (_: Throwable) {
                null
            } finally {
                runCatching { tmpPlain.delete() }
                runCatching { tempDownloadedEnc?.delete() }
            }
        }
    }

    private suspend fun materializeTelegramAssetToCache(
        entity: FileCacheEntity,
        info: com.tgdrive.core.telegram.StreamFileInfo,
        totalSize: Long,
        destFile: File,
    ): File? {
        val key = "chat:${entity.chatId}:${entity.messageId}"
        val mutex = assetMutexes.computeIfAbsent(key) { Mutex() }
        return mutex.withLock {
            if (destFile.isFile && destFile.length() > 0L) return@withLock destFile
            sessionCacheDir.mkdirs()
            val tmp = File(sessionCacheDir, ".tmp_${entity.chatId}_${entity.messageId}_${System.nanoTime()}")
            try {
                val downloaded = downloadWholeStreamToFile(info, totalSize, tmp) ?: return@withLock null
                if (downloaded != tmp) {
                    return@withLock downloaded
                }
                if (!tmp.renameTo(destFile)) {
                    tmp.copyTo(destFile, overwrite = true)
                }
                if (destFile.isFile && destFile.length() > 0L) destFile else null
            } finally {
                runCatching { tmp.delete() }
            }
        }
    }

    private suspend fun downloadWholeStreamToFile(
        info: com.tgdrive.core.telegram.StreamFileInfo,
        totalSize: Long,
        destFile: File,
    ): File? {
        if (totalSize <= 0L) return null
        val step = 512L * 1024L
        destFile.outputStream().buffered().use { out ->
            val buf = ByteArray(64 * 1024)
            var offset = 0L
            while (offset < totalSize) {
                val want = minOf(step, totalSize - offset)
                val state = telegramClient.ensureFileRangeDownloaded(info.fileId, offset, want) ?: return null
                if (state.isCompleted && offset == 0L && state.localPath.isNotBlank()) {
                    val completeFile = File(state.localPath)
                    if (completeFile.isFile && completeFile.length() >= totalSize) {
                        return completeFile
                    }
                }
                val availEnd = if (state.isCompleted) totalSize else state.downloadOffset + state.downloadedPrefixSize
                val toReadTotal = minOf(want, (availEnd - offset).coerceAtLeast(0L))
                if (toReadTotal <= 0L) return null
                java.io.RandomAccessFile(state.localPath, "r").use { raf ->
                    raf.seek(offset)
                    var copied = 0L
                    while (copied < toReadTotal) {
                        val n = raf.read(buf, 0, minOf(buf.size.toLong(), toReadTotal - copied).toInt())
                        if (n <= 0) break
                        out.write(buf, 0, n)
                        copied += n
                    }
                    if (copied == 0L) return null
                    offset += copied
                }
            }
            out.flush()
        }
        return if (destFile.isFile && destFile.length() > 0L) destFile else null
    }

    private fun serveLocalFile(
        file: File,
        mime: String,
        encoding: String?,
        rangeHeader: String?,
        isSecure: Boolean,
        allowExternalNetwork: Boolean = false,
    ): ResolvedHtmlResource {
        val total = file.length()
        if (!rangeHeader.isNullOrBlank()) {
            val range = parseByteRange(rangeHeader, total) ?: return rangeNotSatisfiableResponse(total)
            val sliceLen = range.endInclusive - range.start + 1L
            return ResolvedHtmlResource(
                statusCode = 206,
                reasonPhrase = "Partial Content",
                mimeType = mime,
                encoding = encoding,
                headers = baseHeaders(
                    contentLength = sliceLen,
                    isSecure = isSecure,
                    contentRange = "bytes ${range.start}-${range.endInclusive}/$total",
                    allowExternalNetwork = allowExternalNetwork,
                ),
                openStream = { BoundedFileInputStream(file, range.start, sliceLen) },
            )
        }
        return ResolvedHtmlResource(
            statusCode = 200,
            reasonPhrase = "OK",
            mimeType = mime,
            encoding = encoding,
            headers = baseHeaders(
                contentLength = total,
                isSecure = isSecure,
                allowExternalNetwork = allowExternalNetwork,
            ),
            openStream = { FileInputStream(file) },
        )
    }

    private suspend fun resolveChannelEntity(chatId: Long, messageId: Long): FileCacheEntity? {
        if (chatId != 0L) {
            runCatching { fileCacheDao.getById(chatId, messageId) }.getOrNull()?.let { return it }
        }
        val chatIds = runCatching { fileCacheDao.getAllChatIds() }.getOrDefault(emptyList())
        for (cid in chatIds) {
            runCatching { fileCacheDao.getById(cid, messageId) }.getOrNull()?.let { return it }
        }
        return null
    }

    private suspend fun resolveZipEntity(chatId: Long, zipMessageId: Long): FileCacheEntity? {
        if (chatId != 0L) {
            runCatching { fileCacheDao.getById(chatId, zipMessageId) }.getOrNull()?.let { return it }
        }
        return runCatching {
            fileCacheDao.getAllZips().firstOrNull { it.messageId == zipMessageId }
        }.getOrNull()
    }

    private fun findChannelFile(site: HtmlSource.ChannelSite, path: String): FileCacheEntity? {
        val clean = path.trim('/')
        if (clean.isEmpty()) return null
        return site.filesByExactPath[clean] ?: site.filesByLowerPath[clean.lowercase(Locale.US)]
    }

    private fun findChannelFileWithIndex(site: HtmlSource.ChannelSite, path: String): FileCacheEntity? {
        val clean = path.trim('/')
        if (clean.isEmpty()) {
            return findChannelFile(site, "index.html") ?: findChannelFile(site, "index.htm")
        }
        return findChannelFile(site, clean)
            ?: findChannelFile(site, "$clean/index.html")
            ?: findChannelFile(site, "$clean/index.htm")
    }

    private fun findZipEntryWithIndex(site: HtmlSource.ZipSite, path: String): String? {
        val clean = path.trim('/')
        if (clean.isEmpty()) {
            return site.entriesByExactPath["index.html"]
                ?: site.entriesByLowerPath["index.html"]
                ?: site.entriesByExactPath["index.htm"]
                ?: site.entriesByLowerPath["index.htm"]
        }
        return site.entriesByExactPath[clean]
            ?: site.entriesByLowerPath[clean.lowercase(Locale.US)]
            ?: site.entriesByExactPath["$clean/index.html"]
            ?: site.entriesByLowerPath["$clean/index.html".lowercase(Locale.US)]
            ?: site.entriesByExactPath["$clean/index.htm"]
            ?: site.entriesByLowerPath["$clean/index.htm".lowercase(Locale.US)]
    }

    companion object {
        const val VIRTUAL_HOST = "tgdrive.local"
        const val VIRTUAL_ORIGIN = "https://$VIRTUAL_HOST"
        const val MAX_CACHEABLE_ASSET_BYTES = 16L * 1024L * 1024L
        const val MAX_LOCAL_ZIP_ENTRY_BYTES = 50L * 1024L * 1024L
        private const val ZIP_RATIO_CHECK_THRESHOLD_BYTES = 10L * 1024L * 1024L
        private const val MAX_ZIP_COMPRESSION_RATIO = 100L

        fun buildEntryUrl(source: HtmlSource): String =
            when (source) {
                is HtmlSource.ChannelSite ->
                    "$VIRTUAL_ORIGIN/chat/${source.chatId}/${encodePathSegments(source.entryPath)}"
                is HtmlSource.ZipSite -> {
                    val encoded = encodePathSegments(source.entryPath)
                    "$VIRTUAL_ORIGIN/zip/${source.chatId}/${source.zipMessageId}/$encoded"
                }
                is HtmlSource.LocalSingleFile ->
                    "$VIRTUAL_ORIGIN/local/${encodePathSegments(source.displayName)}"
            }

        fun normalizeRelativePath(rawPath: String): String? {
            val safeEncoded = rawPath.replace("+", "%2B")
            val decoded = runCatching { URLDecoder.decode(safeEncoded, "UTF-8") }.getOrDefault(rawPath)
            val segments = ArrayList<String>()
            for (part in decoded.replace('\\', '/').split('/')) {
                when {
                    part.isEmpty() || part == "." -> Unit
                    part == ".." -> {
                        if (segments.isEmpty()) return null
                        segments.removeAt(segments.lastIndex)
                    }
                    else -> segments.add(part)
                }
            }
            return segments.joinToString("/")
        }

        fun parseByteRange(rangeHeader: String?, totalSize: Long): ByteRange? {
            if (rangeHeader.isNullOrBlank() || totalSize <= 0L) return null
            val trimmed = rangeHeader.trim()
            if (!trimmed.startsWith("bytes=", ignoreCase = true)) return null
            val spec = trimmed.substringAfter('=').substringBefore(',').trim()
            val dash = spec.indexOf('-')
            if (dash < 0) return null
            val left = spec.substring(0, dash).trim()
            val right = spec.substring(dash + 1).trim()
            if (left.isEmpty() && right.isEmpty()) return null

            val start: Long
            val end: Long
            if (left.isEmpty()) {
                val suffix = right.toLongOrNull()?.takeIf { it > 0L } ?: return null
                start = (totalSize - suffix).coerceAtLeast(0L)
                end = totalSize - 1L
            } else {
                start = left.toLongOrNull()?.takeIf { it >= 0L } ?: return null
                end = if (right.isEmpty()) {
                    totalSize - 1L
                } else {
                    right.toLongOrNull()?.coerceAtMost(totalSize - 1L) ?: return null
                }
            }
            if (start >= totalSize || start > end) return null
            return ByteRange(start = start, endInclusive = end, totalSize = totalSize)
        }

        fun guessWebMimeType(fileName: String): Pair<String, String?> {
            val ext = fileName.substringAfterLast('.', "").lowercase(Locale.US)
            return when (ext) {
                "html", "htm" -> "text/html" to "UTF-8"
                "xhtml" -> "application/xhtml+xml" to "UTF-8"
                "css" -> "text/css" to "UTF-8"
                "js", "mjs", "cjs" -> "application/javascript" to "UTF-8"
                "json", "map", "webmanifest" -> "application/json" to "UTF-8"
                "xml" -> "application/xml" to "UTF-8"
                "svg" -> "image/svg+xml" to "UTF-8"
                "txt", "md", "markdown", "csv", "vtt" -> "text/plain" to "UTF-8"
                "png" -> "image/png" to null
                "jpg", "jpeg" -> "image/jpeg" to null
                "gif" -> "image/gif" to null
                "webp" -> "image/webp" to null
                "avif" -> "image/avif" to null
                "bmp" -> "image/bmp" to null
                "ico" -> "image/x-icon" to null
                "woff" -> "font/woff" to null
                "woff2" -> "font/woff2" to null
                "ttf" -> "font/ttf" to null
                "otf" -> "font/otf" to null
                "eot" -> "application/vnd.ms-fontobject" to null
                "wasm" -> "application/wasm" to null
                "mp4", "m4v" -> "video/mp4" to null
                "webm" -> "video/webm" to null
                "ogv" -> "video/ogg" to null
                "mp3" -> "audio/mpeg" to null
                "wav" -> "audio/wav" to null
                "ogg", "opus" -> "audio/ogg" to null
                "m4a" -> "audio/mp4" to null
                "flac" -> "audio/flac" to null
                "pdf" -> "application/pdf" to null
                else -> "application/octet-stream" to null
            }
        }

        fun errorResponse(code: Int, reason: String): ResolvedHtmlResource =
            ResolvedHtmlResource(
                statusCode = code,
                reasonPhrase = reason,
                mimeType = "text/plain",
                encoding = "UTF-8",
                headers = mapOf(
                    "Access-Control-Allow-Origin" to VIRTUAL_ORIGIN,
                    "Cache-Control" to "no-store",
                    "X-Content-Type-Options" to "nosniff",
                ),
                openStream = { ByteArrayInputStream(ByteArray(0)) },
            )

        private fun rangeNotSatisfiableResponse(totalSize: Long): ResolvedHtmlResource =
            ResolvedHtmlResource(
                statusCode = 416,
                reasonPhrase = "Range Not Satisfiable",
                mimeType = "text/plain",
                encoding = "UTF-8",
                headers = mapOf(
                    "Content-Range" to "bytes */$totalSize",
                    "Access-Control-Allow-Origin" to VIRTUAL_ORIGIN,
                    "Cache-Control" to "no-store",
                    "X-Content-Type-Options" to "nosniff",
                ),
                openStream = { ByteArrayInputStream(ByteArray(0)) },
            )

        private fun baseHeaders(
            contentLength: Long?,
            isSecure: Boolean,
            contentRange: String? = null,
            allowExternalNetwork: Boolean = false,
        ): Map<String, String> =
            buildMap {
                put("Access-Control-Allow-Origin", VIRTUAL_ORIGIN)
                put("Accept-Ranges", "bytes")
                put("X-Content-Type-Options", "nosniff")
                put(
                    "Content-Security-Policy",
                    if (allowExternalNetwork) {
                        "frame-ancestors 'none'; object-src 'none'; base-uri 'self'"
                    } else {
                        "default-src 'self' data: blob:; script-src 'self' 'unsafe-inline'; " +
                            "style-src 'self' 'unsafe-inline'; img-src 'self' data: blob:; " +
                            "media-src 'self' data: blob:; font-src 'self' data: blob:; " +
                            "connect-src 'self'; frame-ancestors 'none'; object-src 'none'; base-uri 'self'"
                    },
                )
                put("Cache-Control", if (isSecure) "no-store" else "private, max-age=300")
                if (contentLength != null && contentLength >= 0L) {
                    put("Content-Length", contentLength.toString())
                }
                if (contentRange != null) {
                    put("Content-Range", contentRange)
                }
            }

        private fun isWithinBaseDir(baseDir: String, candidatePath: String): Boolean {
            val cleanBase = baseDir.trim('/')
            if (cleanBase.isEmpty()) return true
            val cleanCandidate = candidatePath.trim('/')
            return cleanCandidate.equals(cleanBase, ignoreCase = true) ||
                cleanCandidate.startsWith("$cleanBase/", ignoreCase = true)
        }

        private fun copyBounded(
            input: InputStream,
            out: java.io.OutputStream,
            maxBytes: Long,
            compressedSize: Long,
        ): Boolean {
            val buf = ByteArray(16 * 1024)
            var written = 0L
            while (true) {
                val n = input.read(buf)
                if (n < 0) break
                if (n == 0) continue
                written += n
                if (written > maxBytes) return false
                if (compressedSize > 0L &&
                    written > ZIP_RATIO_CHECK_THRESHOLD_BYTES &&
                    written / compressedSize > MAX_ZIP_COMPRESSION_RATIO
                ) {
                    return false
                }
                out.write(buf, 0, n)
            }
            out.flush()
            return true
        }

        private fun combinePath(dir: String, rel: String): String {
            val cleanDir = dir.trim('/')
            val cleanRel = rel.trim('/')
            return when {
                cleanDir.isEmpty() -> cleanRel
                cleanRel.isEmpty() -> cleanDir
                else -> "$cleanDir/$cleanRel"
            }
        }

        private fun encodePathSegments(path: String): String =
            path.split('/')
                .filter { it.isNotEmpty() }
                .joinToString("/") { seg ->
                    URLEncoder.encode(seg, "UTF-8").replace("+", "%20")
                }

        private fun safeLeafName(path: String): String =
            path.substringAfterLast('/')
                .replace(Regex("[^A-Za-z0-9._-]"), "_")
                .ifBlank { "asset.bin" }

        private fun shaHex(value: String): String =
            MessageDigest.getInstance("SHA-256")
                .digest(value.toByteArray(Charsets.UTF_8))
                .joinToString("") { "%02x".format(it) }
                .take(16)
    }

    private class BoundedFileInputStream(
        file: File,
        startOffset: Long,
        private var remaining: Long,
    ) : InputStream() {
        private val raf = java.io.RandomAccessFile(file, "r").apply {
            seek(startOffset)
        }
        private val single = ByteArray(1)

        override fun read(): Int {
            val n = read(single, 0, 1)
            return if (n <= 0) -1 else single[0].toInt() and 0xFF
        }

        override fun read(b: ByteArray, off: Int, len: Int): Int {
            if (remaining <= 0L) return -1
            val maxRead = minOf(len.toLong(), remaining).toInt()
            if (maxRead <= 0) return -1
            val n = raf.read(b, off, maxRead)
            if (n > 0) remaining -= n
            return n
        }

        override fun close() {
            runCatching { raf.close() }
        }
    }
}
