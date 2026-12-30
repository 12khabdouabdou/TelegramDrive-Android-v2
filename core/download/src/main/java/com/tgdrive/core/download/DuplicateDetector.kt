package com.tgdrive.core.download

import android.content.Context
import android.net.Uri
import com.tgdrive.core.common.DispatchersProvider
import com.tgdrive.core.common.Log
import com.tgdrive.core.common.classifyFile
import com.tgdrive.core.db.dao.FileCacheDao
import com.tgdrive.core.db.dao.TrashEntryDao
import com.tgdrive.core.db.entity.FileCacheEntity
import com.tgdrive.core.download.sync.CloudSyncManager
import com.tgdrive.core.security.BackupCrypto
import com.tgdrive.core.telegram.TelegramClient
import com.tgdrive.core.telegram.TelegramMessage
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileInputStream
import java.io.InputStream
import java.security.MessageDigest
import java.util.Collections
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Shared duplicate-detection engine for both Normal Upload ([UploadManager]) and
 * AutoBackup ([com.tgdrive.feature.autobackup.BackupOrchestrator]).
 *
 * Guarantees consistent deduplication across plaintext files, encrypted `.tgenc` files,
 * subfolders (`virtualPath`), Storage Saver `.jpg` conversions, legacy UUID/timestamp-prefixed
 * remote filenames, oversized split archives, and cold-cache / fresh-reinstall state.
 */
@Singleton
class DuplicateDetector @Inject constructor(
    @ApplicationContext private val ctx: Context,
    private val telegramClient: TelegramClient,
    private val fileCacheDao: FileCacheDao,
    private val trashEntryDao: TrashEntryDao,
    private val cloudSyncManager: CloudSyncManager,
    private val backupCrypto: BackupCrypto,
    private val dispatchers: DispatchersProvider,
) {
    enum class MatchReason {
        NAME_AND_FOLDER,
        BLINDED_PATH_AND_NAME,
        STORAGE_SAVER_STEM,
        SPLIT_ARCHIVE,
        CONTENT_HASH,
        IN_FLIGHT,
    }

    data class Candidate(
        val chatId: Long,
        val virtualPath: String,
        val displayName: String,
        val plaintextSize: Long,
        val lastModifiedMs: Long = 0L,
        val uri: Uri? = null,
        val isEncrypted: Boolean = false,
        val customPassphrase: String? = null,
        val isStorageSaver: Boolean = false,
        val precomputedSha256: String? = null,
    )

    data class DuplicateCheckResult(
        val isDuplicate: Boolean,
        val reason: MatchReason? = null,
        val matchedEntity: FileCacheEntity? = null,
        val computedSha256: String? = null,
        val computedBlindedHash: String? = null,
    )

    data class InFlightReservation(
        val chatId: Long,
        val folderNameKey: Pair<String, String>?,
        val contentHashes: Set<String>,
        val normVpath: String = folderNameKey?.first ?: "",
    )

    class ChatDuplicateIndex internal constructor(
        val chatId: Long,
        val allRows: List<FileCacheEntity>,
        internal val byFolderAndName: ConcurrentHashMap<Pair<String, String>, MutableList<FileCacheEntity>>,
        internal val byFolderAndStem: ConcurrentHashMap<Pair<String, String>, MutableList<FileCacheEntity>>,
        internal val byBlindedPathAndName: ConcurrentHashMap<Pair<String, String>, MutableList<FileCacheEntity>>,
        internal val byFolderAndSplitBase: ConcurrentHashMap<Pair<String, String>, FileCacheEntity>,
        internal val byFolderAndContentHash: ConcurrentHashMap<Pair<String, String>, MutableList<FileCacheEntity>>,
        internal val byBlindedPathAndContentHash: ConcurrentHashMap<Pair<String, String>, MutableList<FileCacheEntity>>,
        val trashedMessageIds: Set<Long> = emptySet(),
    )

    private val chatHydrateMutexes = ConcurrentHashMap<Long, Mutex>()
    private val hydratedChats = ConcurrentHashMap.newKeySet<Long>()
    private val confirmedRemoteScanChats = ConcurrentHashMap.newKeySet<Long>()
    private val blindedPathTagsByMsgKey = ConcurrentHashMap<Pair<Long, Long>, String>()

    fun isChatHydrated(chatId: Long): Boolean = chatId in hydratedChats

    fun hasConfirmedRemoteScan(chatId: Long): Boolean = chatId in confirmedRemoteScanChats

    private val inFlightLock = Any()
    private val inFlightFolderNameKeys = ConcurrentHashMap<Long, MutableSet<Pair<String, String>>>()
    private val inFlightHashes = ConcurrentHashMap<Long, MutableSet<Pair<String, String>>>()

    private val shaCache = object : LinkedHashMap<String, String>(256, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, String>?): Boolean =
            size > SHA_CACHE_MAX_ENTRIES
    }

    /**
     * Ensures Telegram chat history and [CloudSyncManager] metadata are hydrated in Room
     * for [chatId] before running duplicate checks. Safe to call concurrently.
     */
    suspend fun ensureChatIndexed(
        chatId: Long,
        forceRefresh: Boolean = false,
    ): Unit = withContext(dispatchers.io) {
        if (chatId == 0L) return@withContext
        val mutex = chatHydrateMutexes.computeIfAbsent(chatId) { Mutex() }
        mutex.withLock {
            runCatching { cloudSyncManager.syncFromCloudIfNeeded() }
            val existingCount = runCatching { fileCacheDao.countForChat(chatId) }.getOrDefault(0)
            if (!forceRefresh && chatId in hydratedChats && existingCount > 0) {
                return@withLock
            }
            val hadExistingRows = existingCount > 0
            val existingIds = if (hadExistingRows) {
                runCatching { fileCacheDao.forChat(chatId).mapTo(HashSet()) { it.messageId } }
                    .getOrDefault(HashSet())
            } else {
                HashSet()
            }
            val trashedIds = runCatching {
                trashEntryDao.getMessageIdsForChat(chatId).toHashSet()
            }.getOrDefault(emptySet())

            try {
                var cursor = 0L
                var pages = 0
                var consecutiveKnownPages = 0
                var reachedRemoteEnd = false
                val maxPages = if (hadExistingRows && !forceRefresh) INCREMENTAL_HYDRATE_PAGES else MAX_HYDRATE_PAGES
                while (pages < maxPages) {
                    currentCoroutineContext().ensureActive()
                    pages++
                    val page = telegramClient.fetchMessagesPage(chatId, cursor, HYDRATE_PAGE_SIZE)
                    val msgs = page.messages
                    if (msgs.isNotEmpty()) {
                        var pageHasNew = false
                        val entities = ArrayList<FileCacheEntity>(msgs.size)
                        for (msg in msgs) {
                            if (msg.id in trashedIds) continue
                            if (msg.blindedPathHashFromCaption.isNotBlank()) {
                                blindedPathTagsByMsgKey[chatId to msg.id] = msg.blindedPathHashFromCaption
                            }
                            if (msg.id !in existingIds) {
                                pageHasNew = true
                                existingIds.add(msg.id)
                            }
                            entities += msg.toCacheEntity(chatId)
                        }
                        if (entities.isNotEmpty()) {
                            fileCacheDao.upsertAll(entities)
                        }
                        if (hadExistingRows && !forceRefresh && !pageHasNew) {
                            consecutiveKnownPages++
                            if (consecutiveKnownPages >= 2) break
                        } else {
                            consecutiveKnownPages = 0
                        }
                    }
                    if (page.reachedEnd) {
                        reachedRemoteEnd = true
                    }
                    if (page.reachedEnd || page.nextFromMessageId == 0L || page.nextFromMessageId == cursor) {
                        break
                    }
                    cursor = page.nextFromMessageId
                }
                hydratedChats.add(chatId)
                if (reachedRemoteEnd) {
                    confirmedRemoteScanChats.add(chatId)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (t: Throwable) {
                Log.w("DuplicateDetector: chat hydration failed for chatId=$chatId", t)
            }
        }
    }

    /** Builds a searchable index of every non-trashed item currently stored in [chatId]. */
    suspend fun buildIndex(
        chatId: Long,
        hydrateRemote: Boolean = true,
    ): ChatDuplicateIndex = withContext(dispatchers.io) {
        if (hydrateRemote) {
            ensureChatIndexed(chatId)
        }
        val trashedIds = runCatching {
            trashEntryDao.getMessageIdsForChat(chatId).toHashSet()
        }.getOrDefault(emptySet())

        val rawRows = runCatching { fileCacheDao.forChat(chatId) }.getOrDefault(emptyList())
        val resolvedRows = ArrayList<FileCacheEntity>(rawRows.size)
        val byFolderAndName = ConcurrentHashMap<Pair<String, String>, MutableList<FileCacheEntity>>()
        val byFolderAndStem = ConcurrentHashMap<Pair<String, String>, MutableList<FileCacheEntity>>()
        val byBlindedPathAndName = ConcurrentHashMap<Pair<String, String>, MutableList<FileCacheEntity>>()
        val byFolderAndSplitBase = ConcurrentHashMap<Pair<String, String>, FileCacheEntity>()
        val byFolderAndContentHash = ConcurrentHashMap<Pair<String, String>, MutableList<FileCacheEntity>>()
        val byBlindedPathAndContentHash = ConcurrentHashMap<Pair<String, String>, MutableList<FileCacheEntity>>()

        for (rawRow in rawRows) {
            if (rawRow.messageId in trashedIds) continue
            val cloudVpath = runCatching { cloudSyncManager.getCloudVirtualPath(chatId, rawRow.messageId) }.getOrNull()
            val vpath = rawRow.virtualPath.ifBlank { cloudVpath.orEmpty() }
            val cloudHashVal = runCatching { cloudSyncManager.getCloudContentHash(chatId, rawRow.messageId) }.getOrNull()
            val cloudSha = cloudHashVal?.sha256
            val rawSha = rawRow.contentSha256
            val resolvedSha = when {
                !cloudSha.isNullOrBlank() &&
                    (rawSha.isNullOrBlank() || rawSha.startsWith(BackupCrypto.BLINDED_HASH_PREFIX)) ->
                    cloudSha
                !rawSha.isNullOrBlank() -> rawSha
                else -> null
            }
            val resolvedOrigSize = rawRow.originalSize.takeIf { it > 0L }
                ?: cloudHashVal?.originalSize?.takeIf { it > 0L }
                ?: if (BackupCrypto.isEncryptedFileName(rawRow.fileName) || rawRow.isEncryptedVault) 0L else rawRow.fileSize

            val row = if (vpath == rawRow.virtualPath &&
                resolvedSha == rawRow.contentSha256 &&
                resolvedOrigSize == rawRow.originalSize
            ) {
                rawRow
            } else {
                rawRow.copy(
                    virtualPath = vpath,
                    contentSha256 = resolvedSha,
                    originalSize = resolvedOrigSize,
                )
            }
            resolvedRows.add(row)
            indexRow(
                row = row,
                byFolderAndName = byFolderAndName,
                byFolderAndStem = byFolderAndStem,
                byBlindedPathAndName = byBlindedPathAndName,
                byFolderAndSplitBase = byFolderAndSplitBase,
                byFolderAndContentHash = byFolderAndContentHash,
                byBlindedPathAndContentHash = byBlindedPathAndContentHash,
            )
        }

        ChatDuplicateIndex(
            chatId = chatId,
            allRows = resolvedRows,
            byFolderAndName = byFolderAndName,
            byFolderAndStem = byFolderAndStem,
            byBlindedPathAndName = byBlindedPathAndName,
            byFolderAndSplitBase = byFolderAndSplitBase,
            byFolderAndContentHash = byFolderAndContentHash,
            byBlindedPathAndContentHash = byBlindedPathAndContentHash,
            trashedMessageIds = trashedIds,
        )
    }

    /**
     * Checks whether [candidate] already exists in [index] (or in active in-flight uploads).
     * Reuses computed SHA-256 / blinded HMAC tags so callers never hash the same file twice.
     */
    suspend fun checkDuplicate(
        index: ChatDuplicateIndex,
        candidate: Candidate,
    ): DuplicateCheckResult {
        val normVpath = normalizeVpath(candidate.virtualPath)
        val logicalName = canonicalLogicalName(candidate.displayName)
        val folderKey = normVpath to logicalName

        // Check in-flight folder+name first so parallel batches don't race.
        val inFlightFolderClaimed = synchronized(inFlightLock) {
            folderKey in inFlightFolderNameKeys[index.chatId].orEmpty()
        }
        if (inFlightFolderClaimed) {
            return DuplicateCheckResult(
                isDuplicate = true,
                reason = MatchReason.IN_FLIGHT,
                computedSha256 = candidate.precomputedSha256,
            )
        }

        var sha256: String? = candidate.precomputedSha256?.trim()?.lowercase(Locale.US)?.takeIf { it.isNotEmpty() }
        suspend fun resolveSha(): String? {
            if (sha256 != null) return sha256
            val uri = candidate.uri ?: return null
            sha256 = computeSha256Cached(uri, candidate.plaintextSize, candidate.lastModifiedMs)
            return sha256
        }

        fun resolveBlindedHash(plainSha: String?): String? {
            val s = plainSha ?: return null
            val tag = backupCrypto.computeBlindedContentTag(s, candidate.customPassphrase) ?: return null
            return BackupCrypto.formatBlindedContentHash(tag)
        }

        // 1. Same folder/subfolder + canonical logical name
        val blindedPathTag = if (normVpath.isNotEmpty()) {
            backupCrypto.computeBlindedPathTag(normVpath, candidate.customPassphrase)
        } else {
            null
        }
        val sameFolderCandidates = ArrayList<FileCacheEntity>(2)
        index.byFolderAndName[folderKey]?.let { list ->
            synchronized(list) { sameFolderCandidates.addAll(list) }
        }
        if (blindedPathTag != null) {
            index.byBlindedPathAndName[blindedPathTag to logicalName]?.let { matches ->
                synchronized(matches) {
                    for (m in matches) {
                        if (m !in sameFolderCandidates) sameFolderCandidates.add(m)
                    }
                }
            }
        }

        for (existing in sameFolderCandidates) {
            val existingEnc = isEntityEncrypted(existing)
            if (existingEnc || candidate.isEncrypted || candidate.isStorageSaver) {
                val reason = if (normalizeVpath(existing.virtualPath).isEmpty() && normVpath.isNotEmpty()) {
                    MatchReason.BLINDED_PATH_AND_NAME
                } else {
                    MatchReason.NAME_AND_FOLDER
                }
                return DuplicateCheckResult(
                    isDuplicate = true,
                    reason = reason,
                    matchedEntity = existing,
                    computedSha256 = sha256,
                    computedBlindedHash = resolveBlindedHash(sha256),
                )
            }
            val knownPlainSize = existing.originalSize.takeIf { it > 0L } ?: existing.fileSize
            if (knownPlainSize <= 0L || candidate.plaintextSize <= 0L || knownPlainSize == candidate.plaintextSize) {
                return DuplicateCheckResult(
                    isDuplicate = true,
                    reason = MatchReason.NAME_AND_FOLDER,
                    matchedEntity = existing,
                    computedSha256 = sha256,
                    computedBlindedHash = resolveBlindedHash(sha256),
                )
            }
            // Same folder + same name + unencrypted + different size: check content hash before assuming modified.
            val candSha = resolveSha()
            if (candSha != null && existing.contentSha256.equals(candSha, ignoreCase = true)) {
                return DuplicateCheckResult(
                    isDuplicate = true,
                    reason = MatchReason.CONTENT_HASH,
                    matchedEntity = existing,
                    computedSha256 = candSha,
                    computedBlindedHash = resolveBlindedHash(candSha),
                )
            }
        }

        // 2. Storage Saver stem match (.heic/.png/.webp -> .jpg / .jpg.tgenc in same folder/subfolder)
        if (isStorageSaverImageCandidate(candidate.displayName)) {
            val stemKey = normVpath to canonicalStem(candidate.displayName)
            val stemMatches = index.byFolderAndStem[stemKey]?.let { list ->
                synchronized(list) { list.toList() }
            }.orEmpty()
            val matchedStem = stemMatches.firstOrNull { existing ->
                val ext = BackupCrypto.stripEncryptedExtension(existing.fileName)
                    .substringAfterLast('.', "")
                    .lowercase(Locale.US)
                candidate.isStorageSaver || ext == "jpg" || ext == "jpeg"
            }
            if (matchedStem != null) {
                return DuplicateCheckResult(
                    isDuplicate = true,
                    reason = MatchReason.STORAGE_SAVER_STEM,
                    matchedEntity = matchedStem,
                    computedSha256 = sha256,
                    computedBlindedHash = resolveBlindedHash(sha256),
                )
            }
        }

        // 3. Oversized split archive match (e.g. movie.mkv <-> movie.mkv.zip / movie.mkv.z01)
        index.byFolderAndSplitBase[folderKey]?.let { splitMatch ->
            return DuplicateCheckResult(
                isDuplicate = true,
                reason = MatchReason.SPLIT_ARCHIVE,
                matchedEntity = splitMatch,
                computedSha256 = sha256,
                computedBlindedHash = resolveBlindedHash(sha256),
            )
        }

        // 4. Content SHA-256 (plaintext + zero-knowledge blinded HMAC) scoped to target subfolder only
        val resolvedSha = resolveSha()
        val blindedHash = resolveBlindedHash(resolvedSha)
        if (resolvedSha != null) {
            val hashMatch = firstScopedHashMatch(index.byFolderAndContentHash, normVpath, resolvedSha, blindedHash)
                ?: blindedPathTag?.let { bp ->
                    firstScopedHashMatch(index.byBlindedPathAndContentHash, bp, resolvedSha, blindedHash)
                }
            if (hashMatch != null) {
                return DuplicateCheckResult(
                    isDuplicate = true,
                    reason = MatchReason.CONTENT_HASH,
                    matchedEntity = hashMatch,
                    computedSha256 = resolvedSha,
                    computedBlindedHash = blindedHash,
                )
            }
            val inFlightHashMatch = synchronized(inFlightLock) {
                val active = inFlightHashes[index.chatId].orEmpty()
                (normVpath to resolvedSha) in active ||
                    (blindedHash != null && (normVpath to blindedHash) in active)
            }
            if (inFlightHashMatch) {
                return DuplicateCheckResult(
                    isDuplicate = true,
                    reason = MatchReason.IN_FLIGHT,
                    computedSha256 = resolvedSha,
                    computedBlindedHash = blindedHash,
                )
            }
        }

        return DuplicateCheckResult(
            isDuplicate = false,
            computedSha256 = resolvedSha,
            computedBlindedHash = blindedHash,
        )
    }

    /** Finds all existing rows in [index] matching the same folder+name or same-folder content hash (for REPLACE). */
    fun findAllMatchesForReplace(
        index: ChatDuplicateIndex,
        virtualPath: String,
        displayName: String,
        plaintextSha256: String?,
        blindedHash: String?,
        customPassphrase: String? = null,
    ): List<FileCacheEntity> {
        val normVpath = normalizeVpath(virtualPath)
        val logicalName = canonicalLogicalName(displayName)
        val blindedPathTag = if (normVpath.isNotEmpty()) {
            backupCrypto.computeBlindedPathTag(normVpath, customPassphrase)
        } else {
            null
        }
        val matches = LinkedHashSet<FileCacheEntity>()
        index.byFolderAndName[normVpath to logicalName]?.let { list ->
            synchronized(list) { matches.addAll(list) }
        }
        if (blindedPathTag != null) {
            index.byBlindedPathAndName[blindedPathTag to logicalName]?.let { list ->
                synchronized(list) { matches.addAll(list) }
            }
        }
        if (!plaintextSha256.isNullOrBlank()) {
            val shaLower = plaintextSha256.lowercase(Locale.US)
            index.byFolderAndContentHash[normVpath to shaLower]?.let { list ->
                synchronized(list) { matches.addAll(list) }
            }
            if (blindedPathTag != null) {
                index.byBlindedPathAndContentHash[blindedPathTag to shaLower]?.let { list ->
                    synchronized(list) { matches.addAll(list) }
                }
            }
        }
        if (!blindedHash.isNullOrBlank()) {
            val blindedLower = blindedHash.lowercase(Locale.US)
            index.byFolderAndContentHash[normVpath to blindedLower]?.let { list ->
                synchronized(list) { matches.addAll(list) }
            }
            if (blindedPathTag != null) {
                index.byBlindedPathAndContentHash[blindedPathTag to blindedLower]?.let { list ->
                    synchronized(list) { matches.addAll(list) }
                }
            }
        }
        return matches.toList()
    }

    /**
     * Atomically reserves `(chatId, virtualPath, canonicalName)` and folder-scoped content hashes
     * for an active upload. Returns `null` if another active upload in that same folder owns any key.
     */
    fun reserveInFlight(
        chatId: Long,
        virtualPath: String,
        displayName: String,
        plaintextSha256: String?,
        blindedHash: String?,
    ): InFlightReservation? {
        val normVpath = normalizeVpath(virtualPath)
        val folderKey = normVpath to canonicalLogicalName(displayName)
        val hashSet = buildSet {
            plaintextSha256?.trim()?.lowercase(Locale.US)?.takeIf { it.isNotEmpty() }?.let(::add)
            blindedHash?.trim()?.lowercase(Locale.US)?.takeIf { it.isNotEmpty() }?.let(::add)
        }
        val scopedHashes = hashSet.map { normVpath to it }
        synchronized(inFlightLock) {
            val chatFolderKeys = inFlightFolderNameKeys.computeIfAbsent(chatId) { HashSet() }
            if (folderKey in chatFolderKeys) return null
            val chatHashSet = inFlightHashes.computeIfAbsent(chatId) { HashSet() }
            if (scopedHashes.any { it in chatHashSet }) return null
            chatFolderKeys.add(folderKey)
            chatHashSet.addAll(scopedHashes)
            return InFlightReservation(chatId, folderKey, hashSet, normVpath)
        }
    }

    fun releaseInFlight(reservation: InFlightReservation?) {
        if (reservation == null) return
        synchronized(inFlightLock) {
            reservation.folderNameKey?.let { key ->
                inFlightFolderNameKeys[reservation.chatId]?.remove(key)
            }
            if (reservation.contentHashes.isNotEmpty()) {
                val active = inFlightHashes[reservation.chatId]
                if (active != null) {
                    for (h in reservation.contentHashes) {
                        active.remove(reservation.normVpath to h)
                    }
                }
            }
        }
    }

    /** Updates an existing [ChatDuplicateIndex] in-place after an upload finishes. */
    fun recordUploaded(
        index: ChatDuplicateIndex,
        entity: FileCacheEntity,
        plaintextSha256: String? = null,
        blindedHash: String? = null,
        blindedPathTag: String? = null,
    ) {
        if (!blindedPathTag.isNullOrBlank()) {
            blindedPathTagsByMsgKey[entity.chatId to entity.messageId] = blindedPathTag
        }
        indexRow(
            row = entity,
            byFolderAndName = index.byFolderAndName,
            byFolderAndStem = index.byFolderAndStem,
            byBlindedPathAndName = index.byBlindedPathAndName,
            byFolderAndSplitBase = index.byFolderAndSplitBase,
            byFolderAndContentHash = index.byFolderAndContentHash,
            byBlindedPathAndContentHash = index.byBlindedPathAndContentHash,
            extraSha = plaintextSha256,
            extraBlindedSha = blindedHash,
        )
    }

    suspend fun computeSha256Cached(
        uri: Uri,
        sizeBytes: Long,
        lastModifiedMs: Long,
    ): String? = withContext(dispatchers.io) {
        val cacheKey = runCatching {
            if (sizeBytes > 0L && lastModifiedMs > 0L) "$uri|$sizeBytes|$lastModifiedMs" else null
        }.getOrNull()
        if (cacheKey != null) {
            synchronized(shaCache) { shaCache[cacheKey] }?.let { return@withContext it }
        }
        val computed = try {
            val stream: InputStream? = if (uri.scheme == "file") {
                val p = uri.path?.let(::File)?.takeIf { it.isFile }
                p?.let(::FileInputStream)
            } else {
                ctx.contentResolver.openInputStream(uri)
            }
            stream?.use { input ->
                val md = MessageDigest.getInstance("SHA-256")
                val buf = ByteArray(HASH_BUFFER_BYTES)
                while (true) {
                    currentCoroutineContext().ensureActive()
                    val n = input.read(buf)
                    if (n <= 0) break
                    md.update(buf, 0, n)
                }
                toHex(md.digest())
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Throwable) {
            null
        }
        if (computed != null && cacheKey != null) {
            synchronized(shaCache) { shaCache[cacheKey] = computed }
        }
        computed
    }

    private fun firstScopedHashMatch(
        map: ConcurrentHashMap<Pair<String, String>, MutableList<FileCacheEntity>>,
        scopeKey: String,
        resolvedSha: String,
        blindedHash: String?,
    ): FileCacheEntity? {
        map[scopeKey to resolvedSha]?.let { list ->
            synchronized(list) { list.firstOrNull() }?.let { return it }
        }
        if (blindedHash != null) {
            map[scopeKey to blindedHash]?.let { list ->
                synchronized(list) { list.firstOrNull() }?.let { return it }
            }
        }
        return null
    }

    private fun indexRow(
        row: FileCacheEntity,
        byFolderAndName: ConcurrentHashMap<Pair<String, String>, MutableList<FileCacheEntity>>,
        byFolderAndStem: ConcurrentHashMap<Pair<String, String>, MutableList<FileCacheEntity>>,
        byBlindedPathAndName: ConcurrentHashMap<Pair<String, String>, MutableList<FileCacheEntity>>,
        byFolderAndSplitBase: ConcurrentHashMap<Pair<String, String>, FileCacheEntity>,
        byFolderAndContentHash: ConcurrentHashMap<Pair<String, String>, MutableList<FileCacheEntity>>,
        byBlindedPathAndContentHash: ConcurrentHashMap<Pair<String, String>, MutableList<FileCacheEntity>>,
        extraSha: String? = null,
        extraBlindedSha: String? = null,
    ) {
        val normVpath = normalizeVpath(row.virtualPath)
        val logicalName = canonicalLogicalName(row.fileName)
        val blindedPath = blindedPathTagsByMsgKey[row.chatId to row.messageId]
        if (normVpath.isNotEmpty() || blindedPath.isNullOrBlank()) {
            byFolderAndName.computeIfAbsent(normVpath to logicalName) {
                Collections.synchronizedList(mutableListOf())
            }.add(row)
        }

        if (isStorageSaverImageCandidate(row.fileName)) {
            val stem = canonicalStem(row.fileName)
            if (stem.isNotEmpty()) {
                byFolderAndStem.computeIfAbsent(normVpath to stem) {
                    Collections.synchronizedList(mutableListOf())
                }.add(row)
            }
        }

        if (!blindedPath.isNullOrBlank()) {
            byBlindedPathAndName.computeIfAbsent(blindedPath to logicalName) {
                Collections.synchronizedList(mutableListOf())
            }.add(row)
        }

        splitArchiveBase(row.fileName)?.let { splitBase ->
            byFolderAndSplitBase.putIfAbsent(normVpath to splitBase, row)
        }

        val hashes = buildSet {
            val rawSha = row.contentSha256?.trim()?.lowercase(Locale.US)?.takeIf { it.isNotEmpty() }
            if (rawSha != null) {
                add(rawSha)
                if (!rawSha.startsWith(BackupCrypto.BLINDED_HASH_PREFIX) && isEntityEncrypted(row)) {
                    backupCrypto.computeBlindedContentTag(rawSha)?.let { tag ->
                        add(BackupCrypto.formatBlindedContentHash(tag).lowercase(Locale.US))
                    }
                }
            }
            extraSha?.trim()?.lowercase(Locale.US)?.takeIf { it.isNotEmpty() }?.let { h ->
                add(h)
                if (!h.startsWith(BackupCrypto.BLINDED_HASH_PREFIX) && isEntityEncrypted(row)) {
                    backupCrypto.computeBlindedContentTag(h)?.let { tag ->
                        add(BackupCrypto.formatBlindedContentHash(tag).lowercase(Locale.US))
                    }
                }
            }
            extraBlindedSha?.trim()?.lowercase(Locale.US)?.takeIf { it.isNotEmpty() }?.let(::add)
        }
        for (h in hashes) {
            if (normVpath.isNotEmpty() || blindedPath.isNullOrBlank()) {
                byFolderAndContentHash.computeIfAbsent(normVpath to h) {
                    Collections.synchronizedList(mutableListOf())
                }.add(row)
            }
            if (!blindedPath.isNullOrBlank()) {
                byBlindedPathAndContentHash.computeIfAbsent(blindedPath to h) {
                    Collections.synchronizedList(mutableListOf())
                }.add(row)
            }
        }
    }

    private fun TelegramMessage.toCacheEntity(chatId: Long): FileCacheEntity {
        val cloudVpath = runCatching { cloudSyncManager.getCloudVirtualPath(chatId, id) }.getOrNull()
        val resolvedVpath = when {
            !cloudVpath.isNullOrBlank() -> cloudVpath
            virtualPathFromCaption.isNotBlank() -> virtualPathFromCaption
            else -> ""
        }
        val cloudHash = runCatching { cloudSyncManager.getCloudContentHash(chatId, id) }.getOrNull()
        val isEnc = BackupCrypto.isEncryptedFileName(fileName) ||
            contentHashFromCaption.startsWith(BackupCrypto.BLINDED_HASH_PREFIX)
        val resolvedSha = cloudHash?.sha256?.takeIf { it.isNotBlank() }
            ?: contentHashFromCaption.takeIf { it.isNotBlank() }
        val resolvedOrigSize = cloudHash?.originalSize?.takeIf { it > 0L }
            ?: if (isEnc) 0L else fileSize
        return FileCacheEntity(
            messageId = id,
            chatId = chatId,
            fileName = fileName,
            fileSize = fileSize,
            mimeType = mimeType,
            thumbnailPath = thumbnailPath,
            remoteId = fileRemoteId,
            date = date,
            virtualPath = resolvedVpath,
            isEncryptedVault = isEnc,
            bucket = classifyFile(mimeType, fileName).name,
            contentSha256 = resolvedSha,
            originalSize = resolvedOrigSize,
        )
    }

    companion object {
        private const val HYDRATE_PAGE_SIZE = 100
        private const val INCREMENTAL_HYDRATE_PAGES = 5
        private const val MAX_HYDRATE_PAGES = 40
        private const val SHA_CACHE_MAX_ENTRIES = 5_000
        private const val HASH_BUFFER_BYTES = 64 * 1024
        private val HEX = "0123456789abcdef".toCharArray()

        private val LEGACY_STAGING_PREFIX_REGEX = Regex("^1\\d{12}_[0-9a-fA-F]{8}_(.+)$")
        private val LEGACY_UPLOAD_UUID_PREFIX_REGEX = Regex("^(?=[0-9a-f]{8}_)(?=.*[a-f])[0-9a-f]{8}_(.+)$")
        private val SPLIT_ARCHIVE_REGEX = Regex("^(.+\\.[A-Za-z0-9]{1,8})\\.(zip|z\\d{2})$", RegexOption.IGNORE_CASE)
        private val STORAGE_SAVER_IMAGE_EXTS = setOf("jpg", "jpeg", "png", "webp", "heic", "heif")

        fun normalizeVpath(raw: String?): String =
            raw.orEmpty()
                .trim()
                .trim('/')
                .split('/')
                .map { it.trim() }
                .filter { it.isNotEmpty() && it != "." && it != ".." }
                .joinToString("/")
                .lowercase(Locale.US)

        /**
         * Strips randomized prefixes produced by older versions of `StagingManager`
         * (`1732882200000_a1b2c3d4_name`) and `UploadManager` (`a1b2c3d4_name`).
         */
        fun stripLegacyStagingPrefix(rawName: String): String {
            val leaf = rawName.substringAfterLast('/').substringAfterLast('\\').trim()
            val afterStaging = LEGACY_STAGING_PREFIX_REGEX.matchEntire(leaf)?.groupValues?.getOrNull(1) ?: leaf
            return LEGACY_UPLOAD_UUID_PREFIX_REGEX.matchEntire(afterStaging)?.groupValues?.getOrNull(1) ?: afterStaging
        }

        fun canonicalLogicalName(fileName: String): String {
            val strippedEnc = BackupCrypto.stripEncryptedExtension(fileName.substringAfterLast('/').substringAfterLast('\\').trim())
            return stripLegacyStagingPrefix(strippedEnc).trim().lowercase(Locale.US)
        }

        fun canonicalStem(fileName: String): String {
            val logical = canonicalLogicalName(fileName)
            val dot = logical.lastIndexOf('.')
            return if (dot > 0) logical.substring(0, dot) else logical
        }

        fun isStorageSaverImageCandidate(fileName: String): Boolean {
            val logical = canonicalLogicalName(fileName)
            val ext = logical.substringAfterLast('.', "").lowercase(Locale.US)
            return ext in STORAGE_SAVER_IMAGE_EXTS
        }

        fun splitArchiveBase(fileName: String): String? {
            val logical = canonicalLogicalName(fileName)
            return SPLIT_ARCHIVE_REGEX.matchEntire(logical)?.groupValues?.getOrNull(1)?.lowercase(Locale.US)
        }

        fun isEntityEncrypted(entity: FileCacheEntity): Boolean =
            entity.isEncryptedVault || BackupCrypto.isEncryptedFileName(entity.fileName)

        fun toHex(bytes: ByteArray): String {
            val sb = StringBuilder(bytes.size * 2)
            for (b in bytes) {
                val i = b.toInt() and 0xFF
                sb.append(HEX[(i ushr 4) and 0x0F])
                sb.append(HEX[i and 0x0F])
            }
            return sb.toString()
        }
    }
}
