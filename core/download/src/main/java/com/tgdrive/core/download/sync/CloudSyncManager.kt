package com.tgdrive.core.download.sync

import android.content.Context
import androidx.room.withTransaction
import com.tgdrive.core.common.DispatchersProvider
import com.tgdrive.core.common.Log
import com.tgdrive.core.datastore.AppPreferences
import com.tgdrive.core.db.TgDriveDatabase
import com.tgdrive.core.db.dao.AlbumDao
import com.tgdrive.core.db.dao.FileCacheDao
import com.tgdrive.core.db.dao.FolderDao
import com.tgdrive.core.db.dao.SyncOutboxDao
import com.tgdrive.core.db.dao.SyncedFileDao
import com.tgdrive.core.db.dao.TrashEntryDao
import com.tgdrive.core.db.dao.ZipEntryDao
import com.tgdrive.core.db.entity.AlbumEntity
import com.tgdrive.core.db.entity.AlbumItemEntity
import com.tgdrive.core.db.entity.FileCacheEntity
import com.tgdrive.core.db.entity.SyncOutboxEntity
import com.tgdrive.core.db.entity.SyncedFileEntity
import com.tgdrive.core.db.entity.TrashEntryEntity
import com.tgdrive.core.db.entity.ZipEntryEntity
import com.tgdrive.core.security.BackupCrypto
import com.tgdrive.core.telegram.DownloadUpdate
import com.tgdrive.core.telegram.TelegramClient
import com.tgdrive.core.telegram.TelegramConnectionState
import com.tgdrive.core.telegram.TelegramMessage
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Syncs local-only metadata (starred files, renames, folder colors, 30-day Trash bin,
 * AutoBackup synced-file ledger, and ZIP search catalog) to the hidden private
 * `"TelegramDrive System"` channel on Telegram using compact gzipped JSON snapshots.
 */
@Singleton
class CloudSyncManager private constructor(
    private val ctx: Context,
    private val telegramClient: TelegramClient,
    private val fileCacheDao: FileCacheDao,
    private val folderDao: FolderDao,
    private val zipEntryDao: ZipEntryDao,
    private val trashEntryDao: TrashEntryDao,
    private val syncedFileDao: SyncedFileDao,
    private val albumDao: AlbumDao,
    private val preferences: AppPreferences,
    private val backupCrypto: BackupCrypto,
    private val dispatchers: DispatchersProvider,
    private val syncOutboxDao: SyncOutboxDao?,
    private val database: TgDriveDatabase?,
    @Suppress("UNUSED_PARAMETER") marker: Byte,
) {
    @Inject
    constructor(
        @ApplicationContext ctx: Context,
        telegramClient: TelegramClient,
        fileCacheDao: FileCacheDao,
        folderDao: FolderDao,
        zipEntryDao: ZipEntryDao,
        trashEntryDao: TrashEntryDao,
        syncedFileDao: SyncedFileDao,
        albumDao: AlbumDao,
        preferences: AppPreferences,
        backupCrypto: BackupCrypto,
        dispatchers: DispatchersProvider,
        syncOutboxDao: SyncOutboxDao,
        database: TgDriveDatabase,
    ) : this(
        ctx = ctx,
        telegramClient = telegramClient,
        fileCacheDao = fileCacheDao,
        folderDao = folderDao,
        zipEntryDao = zipEntryDao,
        trashEntryDao = trashEntryDao,
        syncedFileDao = syncedFileDao,
        albumDao = albumDao,
        preferences = preferences,
        backupCrypto = backupCrypto,
        dispatchers = dispatchers,
        syncOutboxDao = syncOutboxDao,
        database = database,
        marker = 0,
    )

    constructor(
        ctx: Context,
        telegramClient: TelegramClient,
        fileCacheDao: FileCacheDao,
        folderDao: FolderDao,
        zipEntryDao: ZipEntryDao,
        trashEntryDao: TrashEntryDao,
        syncedFileDao: SyncedFileDao,
        albumDao: AlbumDao,
        preferences: AppPreferences,
        backupCrypto: BackupCrypto,
        dispatchers: DispatchersProvider,
    ) : this(
        ctx = ctx,
        telegramClient = telegramClient,
        fileCacheDao = fileCacheDao,
        folderDao = folderDao,
        zipEntryDao = zipEntryDao,
        trashEntryDao = trashEntryDao,
        syncedFileDao = syncedFileDao,
        albumDao = albumDao,
        preferences = preferences,
        backupCrypto = backupCrypto,
        dispatchers = dispatchers,
        syncOutboxDao = null,
        database = null,
        marker = 0,
    )

    private suspend fun <T> runInTransaction(block: suspend () -> T): T =
        if (database != null) database.withTransaction(block) else block()

    private val scope = CoroutineScope(SupervisorJob() + dispatchers.io)
    private val mutex = Mutex()

    private val _syncing = MutableStateFlow(false)
    val syncing: StateFlow<Boolean> = _syncing.asStateFlow()

    private val _cloudMetaVersion = MutableStateFlow(0)
    val cloudMetaVersion: StateFlow<Int> = _cloudMetaVersion.asStateFlow()

    @Volatile private var pushMetaJob: Job? = null
    @Volatile private var pushSearchJob: Job? = null
    @Volatile private var pushVaultJob: Job? = null
    @Volatile private var lastSessionSyncMs: Long = 0L
    @Volatile private var lastSessionVaultSynced: Boolean = false
    @Volatile private var cachedSystemChatId: Long = 0L
    private val knownSystemChatIds = ConcurrentHashMap.newKeySet<Long>()
    private val recentlyUploadedSnapshotIds = LinkedHashSet<Long>()

    internal fun registerSystemChatId(chatId: Long) {
        if (chatId == 0L) return
        cachedSystemChatId = chatId
        knownSystemChatIds.add(chatId)
    }

    internal fun isSystemChat(chatId: Long): Boolean =
        chatId != 0L && (chatId == cachedSystemChatId || chatId in knownSystemChatIds)

    internal fun recordUploadedSnapshotId(messageId: Long) {
        if (messageId == 0L) return
        synchronized(recentlyUploadedSnapshotIds) {
            recentlyUploadedSnapshotIds.remove(messageId)
            recentlyUploadedSnapshotIds.add(messageId)
            val it = recentlyUploadedSnapshotIds.iterator()
            while (recentlyUploadedSnapshotIds.size > MAX_TRACKED_SNAPSHOT_IDS && it.hasNext()) {
                it.next()
                it.remove()
            }
        }
    }

    internal fun isRecentlyUploadedSnapshotId(messageId: Long): Boolean =
        synchronized(recentlyUploadedSnapshotIds) { messageId in recentlyUploadedSnapshotIds }

    private val localStarTimestamps = ConcurrentHashMap<Pair<Long, Long>, CloudSyncCodec.CloudStarRecord>()
    private val localRenameTimestamps = ConcurrentHashMap<Pair<Long, Long>, CloudSyncCodec.CloudRenameRecord>()
    private val localColorTimestamps = ConcurrentHashMap<Long, CloudSyncCodec.CloudFolderColorRecord>()
    private val localPinnedFolderTimestamps = ConcurrentHashMap<Long, CloudSyncCodec.CloudFolderFlagRecord>()
    private val localLockedFolderTimestamps = ConcurrentHashMap<Long, CloudSyncCodec.CloudFolderFlagRecord>()
    private val localCustomVirtualFolders =
        ConcurrentHashMap<Pair<Long, String>, CloudSyncCodec.CloudCustomFolderRecord>()
    private val localTrashTombstones = ConcurrentHashMap<Pair<Long, Long>, Long>()
    private val localPlaybackTimestamps =
        ConcurrentHashMap<Pair<Long, Long>, CloudSyncCodec.CloudPlaybackPositionRecord>()
    private val localVirtualPathTimestamps =
        ConcurrentHashMap<Pair<Long, Long>, CloudSyncCodec.CloudVirtualPathRecord>()
    private val localLockTimestamps =
        ConcurrentHashMap<Pair<Long, Long>, CloudSyncCodec.CloudLockRecord>()
    private val localNoteTimestamps =
        ConcurrentHashMap<Pair<Long, Long>, CloudSyncCodec.CloudNoteRecord>()
    private val localAlbumTimestamps =
        ConcurrentHashMap<String, CloudSyncCodec.CloudAlbumRecord>()
    private val localAlbumItemTimestamps =
        ConcurrentHashMap<Triple<String, Long, Long>, CloudSyncCodec.CloudAlbumItemRecord>()
    private val localAiTimestamps =
        ConcurrentHashMap<Pair<Long, Long>, CloudSyncCodec.CloudAiIndexRecord>()
    private val localVaultAiTimestamps =
        ConcurrentHashMap<Pair<Long, Long>, CloudSyncCodec.CloudAiIndexRecord>()
    private val localEncryptedThumbTimestamps =
        ConcurrentHashMap<Pair<Long, Long>, CloudSyncCodec.CloudEncryptedThumbRecord>()
    private val localContentHashTimestamps =
        ConcurrentHashMap<Pair<Long, Long>, CloudSyncCodec.CloudContentHashRecord>()
    private val localVaultContentHashTimestamps =
        ConcurrentHashMap<Pair<Long, Long>, CloudSyncCodec.CloudContentHashRecord>()
    private val localChunkManifests =
        ConcurrentHashMap<Pair<Long, Long>, CloudSyncCodec.CloudChunkManifestRecord>()

    private val syncDir: File
        get() = File(ctx.cacheDir, "cloud_sync").apply { mkdirs() }

    private val virtualPathOverlayStore = VirtualPathOverlayStore {
        File(ctx.filesDir, VIRTUAL_PATH_OVERLAY_FILE)
    }

    init {
        virtualPathOverlayStore.loadInto(localVirtualPathTimestamps)
        startRealtimeListeners()
    }

    private fun startRealtimeListeners() {
        scope.launch {
            runCatching {
                telegramClient.newMessages.collect { msg ->
                    if (isSystemChat(msg.chatId) && !isRecentlyUploadedSnapshotId(msg.id)) {
                        val isSnap = msg.fileName == CloudSyncCodec.META_SNAPSHOT_FILE ||
                            msg.fileName == CloudSyncCodec.SEARCH_INDEX_FILE ||
                            msg.fileName == CloudSyncCodec.VAULT_INDEX_FILE
                        if (isSnap) {
                            syncFromCloud()
                        }
                    }
                }
            }
        }
        scope.launch {
            runCatching {
                telegramClient.deletedMessages.collect { ev ->
                    if (ev.chatId != 0L && ev.messageIds.isNotEmpty() && !isSystemChat(ev.chatId)) {
                        runCatching { fileCacheDao.deleteByIds(ev.chatId, ev.messageIds) }
                        onFilesDeleted(ev.chatId, ev.messageIds, permanent = true)
                        _cloudMetaVersion.value += 1
                    }
                }
            }
        }
        scope.launch {
            runCatching {
                telegramClient.chatTitleUpdates.collect { upd ->
                    val existing = runCatching { folderDao.getByChannelId(upd.chatId) }.getOrNull()
                    if (existing != null && existing.title != upd.title) {
                        runCatching { folderDao.update(existing.copy(title = upd.title)) }
                        _cloudMetaVersion.value += 1
                    }
                }
            }
        }
        scope.launch {
            runCatching {
                var prevReady = false
                telegramClient.connectionState.collect { st ->
                    val nowReady = st == TelegramConnectionState.READY
                    if (nowReady && !prevReady && syncOutboxDao != null) {
                        flushOutbox()
                    }
                    prevReady = nowReady
                }
            }
        }
    }

    fun noteFolderPinnedOfflineChanged(channelId: Long, enabled: Boolean) {
        val now = System.currentTimeMillis()
        localPinnedFolderTimestamps[channelId] = CloudSyncCodec.CloudFolderFlagRecord(channelId, enabled, now)
        schedulePushMetadata()
    }

    fun noteFolderLockedChanged(channelId: Long, enabled: Boolean) {
        val now = System.currentTimeMillis()
        localLockedFolderTimestamps[channelId] = CloudSyncCodec.CloudFolderFlagRecord(channelId, enabled, now)
        schedulePushMetadata()
    }

    fun noteCustomVirtualFolderChanged(chatId: Long, virtualPath: String, deleted: Boolean = false) {
        val clean = virtualPath.trim('/')
        if (clean.isEmpty()) return
        val now = System.currentTimeMillis()
        localCustomVirtualFolders[chatId to clean] = CloudSyncCodec.CloudCustomFolderRecord(
            chatId = chatId,
            virtualPath = clean,
            updatedAtMs = now,
            deleted = deleted,
        )
        _cloudMetaVersion.value += 1
        schedulePushMetadata()
    }

    fun getCustomVirtualFolders(chatId: Long): List<String> =
        localCustomVirtualFolders.values
            .filter { it.chatId == chatId && !it.deleted && it.virtualPath.isNotBlank() }
            .map { it.virtualPath }
            .sorted()

    suspend fun isFolderPinnedOffline(channelId: Long): Boolean = withContext(dispatchers.io) {
        folderDao.getByChannelId(channelId)?.isPinnedOffline == true
    }

    suspend fun toggleFolderPinnedOffline(channelId: Long): Boolean = withContext(dispatchers.io) {
        val current = folderDao.getByChannelId(channelId)?.isPinnedOffline ?: false
        val next = !current
        runCatching { folderDao.setPinnedOffline(channelId, next) }
        noteFolderPinnedOfflineChanged(channelId, next)
        next
    }

    suspend fun getVirtualPathsInChat(chatId: Long): List<String> = withContext(dispatchers.io) {
        val fromFiles = runCatching { fileCacheDao.forChat(chatId) }.getOrDefault(emptyList())
            .mapNotNull { it.virtualPath.trim('/').takeIf(String::isNotBlank) }
        (fromFiles + getCustomVirtualFolders(chatId)).distinct().sorted()
    }

    private suspend fun recordOutboxFailure(id: String, kind: String, error: String?) {
        val dao = syncOutboxDao ?: return
        runCatching {
            val existing = dao.getAll().firstOrNull { it.id == id }
            if (existing == null) {
                dao.upsert(
                    SyncOutboxEntity(
                        id = id,
                        kind = kind,
                        payloadJson = "{}",
                        attempts = 1,
                        lastAttemptMs = System.currentTimeMillis(),
                        lastError = error,
                    ),
                )
            } else {
                dao.recordAttempt(id, System.currentTimeMillis(), error)
            }
            CloudSyncFlushWorker.enqueue(ctx)
        }
    }

    private suspend fun clearOutboxItem(id: String) {
        val dao = syncOutboxDao ?: return
        runCatching { dao.deleteById(id) }
    }

    suspend fun flushOutbox(): Boolean = withContext(dispatchers.io) {
        val dao = syncOutboxDao ?: return@withContext true
        val pending = runCatching { dao.getAll() }.getOrDefault(emptyList())
        if (pending.isEmpty()) return@withContext true
        var allOk = true
        for (item in pending) {
            val ok = when (item.kind) {
                OUTBOX_KIND_META -> pushMetadataOnly()
                OUTBOX_KIND_SEARCH -> pushSearchIndexOnly()
                OUTBOX_KIND_VAULT -> pushVaultIndexOnly()
                else -> true
            }
            if (ok) {
                clearOutboxItem(item.id)
            } else {
                allOk = false
                runCatching { dao.recordAttempt(item.id, System.currentTimeMillis(), "Sync retry pending") }
            }
        }
        allOk
    }

    fun noteStarChanged(chatId: Long, messageId: Long, isStarred: Boolean) {
        val now = System.currentTimeMillis()
        localStarTimestamps[chatId to messageId] =
            CloudSyncCodec.CloudStarRecord(chatId, messageId, isStarred, now)
        schedulePushMetadata()
    }

    fun noteFileRenamed(chatId: Long, messageId: Long, newName: String) {
        val now = System.currentTimeMillis()
        localRenameTimestamps[chatId to messageId] =
            CloudSyncCodec.CloudRenameRecord(chatId, messageId, newName, now)
        schedulePushMetadata()
    }

    fun noteFolderColorChanged(channelId: Long, color: Int) {
        val now = System.currentTimeMillis()
        localColorTimestamps[channelId] =
            CloudSyncCodec.CloudFolderColorRecord(channelId, color, now)
        schedulePushMetadata()
    }

    fun noteTrashRemoved(chatId: Long, messageId: Long) {
        localTrashTombstones[chatId to messageId] = System.currentTimeMillis()
        schedulePushMetadata()
    }

    fun notePlaybackPositionChanged(chatId: Long, messageId: Long, positionMs: Long) {
        localPlaybackTimestamps[chatId to messageId] = CloudSyncCodec.CloudPlaybackPositionRecord(
            chatId = chatId,
            messageId = messageId,
            positionMs = positionMs.coerceAtLeast(0L),
            updatedAtMs = System.currentTimeMillis(),
        )
        schedulePushMetadata()
    }

    fun noteVirtualPathChanged(
        chatId: Long,
        messageId: Long,
        virtualPath: String,
        schedulePush: Boolean = true,
    ) {
        val clean = virtualPath.trim('/')
        localVirtualPathTimestamps[chatId to messageId] = CloudSyncCodec.CloudVirtualPathRecord(
            chatId = chatId,
            messageId = messageId,
            virtualPath = clean,
            updatedAtMs = System.currentTimeMillis(),
        )
        virtualPathOverlayStore.persist(localVirtualPathTimestamps.values)
        if (schedulePush) {
            schedulePushMetadata()
        }
    }

    fun getCloudVirtualPath(chatId: Long, messageId: Long): String? =
        localVirtualPathTimestamps[chatId to messageId]?.virtualPath?.takeIf { it.isNotBlank() }

    fun noteLockChanged(chatId: Long, messageId: Long, isLocked: Boolean) {
        localLockTimestamps[chatId to messageId] = CloudSyncCodec.CloudLockRecord(
            chatId = chatId,
            messageId = messageId,
            isLocked = isLocked,
            updatedAtMs = System.currentTimeMillis(),
        )
        schedulePushMetadata()
    }

    fun noteUserNoteChanged(chatId: Long, messageId: Long, note: String?) {
        localNoteTimestamps[chatId to messageId] = CloudSyncCodec.CloudNoteRecord(
            chatId = chatId,
            messageId = messageId,
            note = note,
            updatedAtMs = System.currentTimeMillis(),
        )
        schedulePushMetadata()
    }

    fun noteAlbumUpserted(album: AlbumEntity) {
        localAlbumTimestamps[album.id] = CloudSyncCodec.CloudAlbumRecord(
            id = album.id,
            name = album.name,
            coverChatId = album.coverChatId,
            coverMessageId = album.coverMessageId,
            createdAt = album.createdAt,
            updatedAtMs = maxOf(album.updatedAt, System.currentTimeMillis()),
            deleted = false,
        )
        schedulePushMetadata()
    }

    fun noteAlbumDeleted(albumId: String) {
        localAlbumTimestamps[albumId] = CloudSyncCodec.CloudAlbumRecord(
            id = albumId,
            name = "",
            createdAt = 0L,
            updatedAtMs = System.currentTimeMillis(),
            deleted = true,
        )
        schedulePushMetadata()
    }

    fun noteAlbumItemChanged(albumId: String, chatId: Long, messageId: Long, added: Boolean) {
        localAlbumItemTimestamps[Triple(albumId, chatId, messageId)] = CloudSyncCodec.CloudAlbumItemRecord(
            albumId = albumId,
            chatId = chatId,
            messageId = messageId,
            addedAt = System.currentTimeMillis(),
            removed = !added,
        )
        schedulePushMetadata()
    }

    fun noteAiIndexChanged(
        chatId: Long,
        messageId: Long,
        ocrText: String?,
        aiTags: String?,
        exifLat: Double?,
        exifLng: Double?,
    ) {
        localAiTimestamps[chatId to messageId] = CloudSyncCodec.CloudAiIndexRecord(
            chatId = chatId,
            messageId = messageId,
            ocrText = ocrText,
            aiTags = aiTags,
            exifLat = exifLat,
            exifLng = exifLng,
            updatedAtMs = System.currentTimeMillis(),
        )
        schedulePushSearchIndex()
    }

    /**
     * Records AI index updates for PassVault/locked items and schedules an AES-256-GCM
     * encrypted (`tgdrive_vault_index_v1.tgenc`) push when a PassVault passphrase is active.
     */
    fun noteVaultAiIndexChanged(
        chatId: Long,
        messageId: Long,
        ocrText: String?,
        aiTags: String?,
    ) {
        localVaultAiTimestamps[chatId to messageId] = CloudSyncCodec.CloudAiIndexRecord(
            chatId = chatId,
            messageId = messageId,
            ocrText = ocrText,
            aiTags = aiTags,
            updatedAtMs = System.currentTimeMillis(),
        )
        schedulePushVaultIndex()
    }

    fun noteEncryptedThumbChanged(chatId: Long, messageId: Long, thumbRemoteId: String) {
        if (thumbRemoteId.isBlank()) return
        localEncryptedThumbTimestamps[chatId to messageId] = CloudSyncCodec.CloudEncryptedThumbRecord(
            chatId = chatId,
            messageId = messageId,
            thumbRemoteId = thumbRemoteId,
            updatedAtMs = System.currentTimeMillis(),
        )
        schedulePushMetadata()
    }

    fun getCloudEncryptedThumbRemoteId(chatId: Long, messageId: Long): String? =
        localEncryptedThumbTimestamps[chatId to messageId]?.thumbRemoteId

    fun getAllCloudEncryptedThumbs(): List<CloudSyncCodec.CloudEncryptedThumbRecord> =
        localEncryptedThumbTimestamps.values.toList()

    /**
     * Records a file's plaintext content hash (plus original unencrypted byte size).
     * Encrypted/locked files are routed strictly to the AES-256-GCM encrypted vault index;
     * plaintext files go to the standard metadata snapshot.
     */
    fun noteContentHashRecorded(
        chatId: Long,
        messageId: Long,
        sha256: String,
        originalSize: Long,
        isPrivateOrEncrypted: Boolean,
        schedulePush: Boolean = false,
    ) {
        val clean = sha256.trim().lowercase(java.util.Locale.US)
        if (clean.isEmpty()) return
        val rec = CloudSyncCodec.CloudContentHashRecord(
            chatId = chatId,
            messageId = messageId,
            sha256 = clean,
            originalSize = originalSize.coerceAtLeast(0L),
            updatedAtMs = System.currentTimeMillis(),
        )
        if (isPrivateOrEncrypted) {
            localVaultContentHashTimestamps[chatId to messageId] = rec
            if (schedulePush) schedulePushVaultIndex()
        } else {
            localContentHashTimestamps[chatId to messageId] = rec
            if (schedulePush) schedulePushMetadata()
        }
    }

    data class CloudContentHashValue(
        val sha256: String,
        val originalSize: Long,
    )

    fun getCloudContentHash(chatId: Long, messageId: Long): CloudContentHashValue? {
        val rec = localVaultContentHashTimestamps[chatId to messageId]
            ?: localContentHashTimestamps[chatId to messageId]
            ?: return null
        return CloudContentHashValue(rec.sha256, rec.originalSize)
    }

    fun noteChunkManifestRecorded(
        chatId: Long,
        messageId: Long,
        manifestJson: String,
        cryptoVersion: Int = 0,
        schedulePush: Boolean = true,
    ) {
        val clean = manifestJson.trim()
        if (clean.isEmpty()) return
        localChunkManifests[chatId to messageId] = CloudSyncCodec.CloudChunkManifestRecord(
            chatId = chatId,
            messageId = messageId,
            manifestJson = clean,
            cryptoVersion = cryptoVersion,
            updatedAtMs = System.currentTimeMillis(),
        )
        if (schedulePush) schedulePushMetadata()
    }

    fun getCloudChunkManifest(chatId: Long, messageId: Long): Pair<String, Int>? {
        val rec = localChunkManifests[chatId to messageId] ?: return null
        return rec.manifestJson to rec.cryptoVersion
    }

    private suspend fun resolveSystemChatId(): Long? {
        val cached = cachedSystemChatId
        if (cached != 0L) return cached
        val resolved = runCatching { telegramClient.getOrCreateSystemChannel() }
            .getOrNull()
            ?.takeIf { it != 0L }
            ?: return null
        registerSystemChatId(resolved)
        return resolved
    }

    /**
     * Uploads an encrypted `.tgethumb` blob to `"TelegramDrive System"` and indexes its
     * `remoteId` in the LWW metadata snapshot so thumbnails follow across installs/devices.
     */
    suspend fun uploadEncryptedThumbBytes(
        chatId: Long,
        messageId: Long,
        bytes: ByteArray,
    ): String? = withContext(dispatchers.io) {
        if (bytes.isEmpty()) return@withContext null
        val systemChatId = resolveSystemChatId() ?: return@withContext null
        val fileName = "${chatId}_${messageId}.tgethumb"
        val tmpFile = File(syncDir, "up_$fileName")
        try {
            tmpFile.writeBytes(bytes)
            val res = telegramClient.uploadFile(
                chatId = systemChatId,
                localPath = tmpFile.absolutePath,
                fileName = fileName,
                mimeType = "application/octet-stream",
            ) { _, _ -> }
            if (res.remoteId.isNotBlank()) {
                noteEncryptedThumbChanged(chatId, messageId, res.remoteId)
                res.remoteId
            } else {
                null
            }
        } catch (e: CancellationException) {
            throw e
        } catch (t: Throwable) {
            Log.w("CloudSyncManager: uploadEncryptedThumbBytes failed for ${chatId}_$messageId", t)
            null
        } finally {
            runCatching { tmpFile.delete() }
        }
    }

    /**
     * Downloads an encrypted `.tgethumb` blob from `"TelegramDrive System"`, falling back to
     * searching `"${chatId}_${messageId}.tgethumb"` in the System channel if the LWW remoteId is
     * missing or stale.
     */
    suspend fun restoreEncryptedThumbBytes(chatId: Long, messageId: Long): ByteArray? = withContext(dispatchers.io) {
        suspend fun downloadRemoteThumbBytes(remoteId: String): ByteArray? {
            if (remoteId.isBlank()) return null
            val terminal = withTimeoutOrNull(15_000L) {
                telegramClient.downloadFile(remoteId, "")
                    .filter { it is DownloadUpdate.Done || it is DownloadUpdate.Failed }
                    .first()
            } ?: return null
            if (terminal !is DownloadUpdate.Done) return null
            val f = File(terminal.localPath)
            return if (f.isFile && f.length() > 0L) f.readBytes() else null
        }

        try {
            val knownRemoteId = getCloudEncryptedThumbRemoteId(chatId, messageId)
            if (!knownRemoteId.isNullOrBlank()) {
                downloadRemoteThumbBytes(knownRemoteId)?.let { return@withContext it }
            }
            val systemChatId = resolveSystemChatId() ?: return@withContext null
            val fileName = "${chatId}_${messageId}.tgethumb"
            val match = runCatching {
                telegramClient.searchMessages(systemChatId, fileName, 10)
                    .firstOrNull { it.fileName == fileName && it.fileRemoteId.isNotBlank() }
            }.getOrNull() ?: return@withContext null
            val bytes = downloadRemoteThumbBytes(match.fileRemoteId) ?: return@withContext null
            localEncryptedThumbTimestamps[chatId to messageId] = CloudSyncCodec.CloudEncryptedThumbRecord(
                chatId = chatId,
                messageId = messageId,
                thumbRemoteId = match.fileRemoteId,
                updatedAtMs = System.currentTimeMillis(),
            )
            bytes
        } catch (e: CancellationException) {
            throw e
        } catch (t: Throwable) {
            Log.w("CloudSyncManager: restoreEncryptedThumbBytes failed for ${chatId}_$messageId", t)
            null
        }
    }

    /**
     * Cleans local AutoBackup synced tracking rows whenever files are trashed or deleted,
     * and when [permanent] is true also deletes local/remote encrypted `.tgethumb` thumbnails
     * and records LWW tombstones so deleted thumbnails are never resurrected.
     */
    suspend fun onFilesDeleted(
        chatId: Long,
        messageIds: List<Long>,
        permanent: Boolean,
    ) = withContext(dispatchers.io) {
        if (messageIds.isEmpty() || isSystemChat(chatId)) return@withContext
        val distinctIds = messageIds.distinct()
        for (chunk in distinctIds.chunked(250)) {
            runCatching { syncedFileDao.deleteByMessageIds(chunk) }
        }
        if (!permanent) return@withContext

        distinctIds.forEach { localChunkManifests.remove(chatId to it) }
        val now = System.currentTimeMillis()
        val encDir = File(ctx.cacheDir, "encrypted_thumbs")
        val plainDir = File(ctx.cacheDir, "media_thumbs")
        val remoteNames = HashSet<String>()
        for (msgId in distinctIds) {
            val fileName = "${chatId}_${msgId}.tgethumb"
            val encFile = File(encDir, fileName)
            val hasEncryptedThumb =
                localEncryptedThumbTimestamps[chatId to msgId]?.thumbRemoteId?.isNotBlank() == true ||
                    encFile.exists()
            if (hasEncryptedThumb) {
                remoteNames.add(fileName)
            }
            runCatching { encFile.delete() }
            runCatching {
                plainDir.listFiles { _, name ->
                    name.startsWith("${chatId}_${msgId}.") || name.startsWith("${chatId}_${msgId}_")
                }?.forEach { runCatching { it.delete() } }
            }
            localEncryptedThumbTimestamps[chatId to msgId] =
                CloudSyncCodec.CloudEncryptedThumbRecord(
                    chatId = chatId,
                    messageId = msgId,
                    thumbRemoteId = "",
                    updatedAtMs = now,
                )
        }

        val systemChatId = if (remoteNames.isNotEmpty()) resolveSystemChatId() ?: 0L else 0L
        if (systemChatId != 0L) {
            val sysIdsToDelete = ArrayList<Long>()
            for (name in remoteNames) {
                runCatching {
                    telegramClient.searchMessages(systemChatId, name, 20)
                        .filter { it.fileName == name }
                        .forEach { sysIdsToDelete += it.id }
                }
            }
            if (sysIdsToDelete.isNotEmpty()) {
                for (chunk in sysIdsToDelete.distinct().chunked(100)) {
                    runCatching { telegramClient.deleteMessages(systemChatId, chunk) }
                }
            }
        }
        schedulePushMetadata()
    }

    fun schedulePushMetadata() {
        pushMetaJob?.cancel()
        pushMetaJob = scope.launch {
            delay(PUSH_DEBOUNCE_MS)
            runCatching { pushMetadataOnly() }
                .onFailure { t ->
                    if (t is CancellationException) throw t
                    Log.w("CloudSyncManager: debounced meta push failed", t)
                }
        }
    }

    fun schedulePushSearchIndex() {
        pushSearchJob?.cancel()
        pushSearchJob = scope.launch {
            delay(PUSH_DEBOUNCE_MS)
            runCatching { pushSearchIndexOnly() }
                .onFailure { t ->
                    if (t is CancellationException) throw t
                    Log.w("CloudSyncManager: debounced search push failed", t)
                }
        }
    }

    fun schedulePushVaultIndex() {
        if (!backupCrypto.hasVaultPassphrase()) return
        pushVaultJob?.cancel()
        pushVaultJob = scope.launch {
            delay(PUSH_DEBOUNCE_MS)
            runCatching { pushVaultIndexOnly() }
                .onFailure { t ->
                    if (t is CancellationException) throw t
                    Log.w("CloudSyncManager: debounced vault index push failed", t)
                }
        }
    }

    suspend fun purgeExpiredTrashNow() = withContext(dispatchers.io) {
        mutex.withLock {
            purgeExpiredTrashLocked()
        }
    }

    private sealed class SnapshotPull<out T> {
        data object NoRemote : SnapshotPull<Nothing>()
        data class Unchanged(val messageId: Long) : SnapshotPull<Nothing>()
        data class Loaded<T>(val messageId: Long, val value: T) : SnapshotPull<T>()
        data class Error(val cause: Throwable? = null) : SnapshotPull<Nothing>()
    }

    suspend fun syncFromCloudIfNeeded(maxAgeMs: Long = 60_000L): Boolean {
        val now = System.currentTimeMillis()
        val vaultSatisfied = !backupCrypto.hasVaultPassphrase() || lastSessionVaultSynced
        if (lastSessionSyncMs > 0L && now - lastSessionSyncMs < maxAgeMs && vaultSatisfied) {
            return true
        }
        return syncFromCloud()
    }

    /**
     * Pull remote snapshots from `"TelegramDrive System"`, merge with local DB using LWW,
     * apply updates into Room, and auto-purge Trash entries older than 30 days.
     */
    suspend fun syncFromCloud(): Boolean = withContext(dispatchers.io) {
        mutex.withLock {
            _syncing.value = true
            try {
                val systemChatId = resolveSystemChatId() ?: return@withLock false
                val prefs = preferences.data.first()
                var newMetaId = prefs.lastSyncedMetaMessageId
                var newSearchId = prefs.lastSyncedSearchMessageId
                var newVaultId = prefs.lastSyncedVaultIndexMessageId

                when (
                    val metaPull = downloadSnapshotIfChanged(
                        systemChatId = systemChatId,
                        fileName = CloudSyncCodec.META_SNAPSHOT_FILE,
                        lastSeenMessageId = prefs.lastSyncedMetaMessageId,
                    ) { bytes -> CloudSyncCodec.decodeMetaGzip(bytes) }
                ) {
                    is SnapshotPull.Loaded -> {
                        newMetaId = metaPull.messageId
                        val localMeta = buildLocalMetaSnapshot()
                        val merged = CloudSyncCodec.mergeMeta(localMeta, metaPull.value)
                        applyMergedMeta(merged)
                    }
                    is SnapshotPull.Unchanged -> newMetaId = metaPull.messageId
                    SnapshotPull.NoRemote -> {}
                    is SnapshotPull.Error -> Log.w("CloudSyncManager: meta pull error", metaPull.cause)
                }

                when (
                    val searchPull = downloadSnapshotIfChanged(
                        systemChatId = systemChatId,
                        fileName = CloudSyncCodec.SEARCH_INDEX_FILE,
                        lastSeenMessageId = prefs.lastSyncedSearchMessageId,
                    ) { bytes -> CloudSyncCodec.decodeSearchIndexGzip(bytes) }
                ) {
                    is SnapshotPull.Loaded -> {
                        newSearchId = searchPull.messageId
                        val localSearch = buildLocalSearchSnapshot()
                        val mergedSearch = CloudSyncCodec.mergeSearchIndex(localSearch, searchPull.value)
                        applyMergedSearchIndex(mergedSearch)
                    }
                    is SnapshotPull.Unchanged -> newSearchId = searchPull.messageId
                    SnapshotPull.NoRemote -> {}
                    is SnapshotPull.Error -> Log.w("CloudSyncManager: search pull error", searchPull.cause)
                }

                if (backupCrypto.hasVaultPassphrase()) {
                    when (
                        val vaultPull = downloadSnapshotIfChanged(
                            systemChatId = systemChatId,
                            fileName = CloudSyncCodec.VAULT_INDEX_FILE,
                            lastSeenMessageId = prefs.lastSyncedVaultIndexMessageId,
                        ) { encBytes ->
                            backupCrypto.decryptVaultBlob(encBytes)?.let { CloudSyncCodec.decodeVaultIndexGzip(it) }
                        }
                    ) {
                        is SnapshotPull.Loaded -> {
                            newVaultId = vaultPull.messageId
                            val localVault = buildLocalVaultIndexSnapshot()
                            val mergedVault = CloudSyncCodec.mergeVaultIndex(localVault, vaultPull.value)
                            applyMergedVaultIndex(mergedVault)
                        }
                        is SnapshotPull.Unchanged -> newVaultId = vaultPull.messageId
                        SnapshotPull.NoRemote -> {}
                        is SnapshotPull.Error -> Log.w("CloudSyncManager: vault pull error", vaultPull.cause)
                    }
                }

                purgeExpiredTrashLocked()
                preferences.update {
                    it.copy(
                        lastCloudSyncMs = System.currentTimeMillis(),
                        lastSyncedMetaMessageId = newMetaId,
                        lastSyncedSearchMessageId = newSearchId,
                        lastSyncedVaultIndexMessageId = newVaultId,
                    )
                }
                lastSessionSyncMs = System.currentTimeMillis()
                lastSessionVaultSynced = backupCrypto.hasVaultPassphrase()
                Log.i("CloudSyncManager: syncFromCloud complete")
                true
            } catch (e: CancellationException) {
                throw e
            } catch (t: Throwable) {
                Log.w("CloudSyncManager: syncFromCloud failed", t)
                false
            } finally {
                _syncing.value = false
            }
        }
    }

    /**
     * Full two-way sync: pulls and merges remote state first, then uploads updated snapshots.
     */
    suspend fun syncNow(): Boolean = withContext(dispatchers.io) {
        mutex.withLock {
            _syncing.value = true
            try {
                val systemChatId = resolveSystemChatId() ?: return@withLock false
                val prefsSnap = runCatching { preferences.data.first() }.getOrNull()
                val preloadedFiles = fileCacheDao.getAll()

                val metaPull = downloadSnapshotIfChanged(
                    systemChatId = systemChatId,
                    fileName = CloudSyncCodec.META_SNAPSHOT_FILE,
                    lastSeenMessageId = prefsSnap?.lastSyncedMetaMessageId ?: 0L,
                ) {
                    CloudSyncCodec.decodeMetaGzip(it)
                }
                if (metaPull is SnapshotPull.Error) {
                    Log.w("CloudSyncManager: syncNow aborted — meta pull failed", metaPull.cause)
                    return@withLock false
                }
                val mergedMeta = when (metaPull) {
                    is SnapshotPull.Loaded -> {
                        CloudSyncCodec.mergeMeta(buildLocalMetaSnapshot(preloadedFiles), metaPull.value).also {
                            applyMergedMeta(it, preloadedFiles)
                        }
                    }
                    else -> buildLocalMetaSnapshot(preloadedFiles)
                }
                val purgedTrash = purgeExpiredTrashLocked()
                val snapshotToUpload = if (purgedTrash) buildLocalMetaSnapshot(preloadedFiles) else mergedMeta
                val uploadedMetaId = uploadSnapshot(
                    systemChatId = systemChatId,
                    fileName = CloudSyncCodec.META_SNAPSHOT_FILE,
                    bytes = CloudSyncCodec.encodeMetaGzip(snapshotToUpload),
                )

                val searchPull = downloadSnapshotIfChanged(
                    systemChatId = systemChatId,
                    fileName = CloudSyncCodec.SEARCH_INDEX_FILE,
                    lastSeenMessageId = prefsSnap?.lastSyncedSearchMessageId ?: 0L,
                ) {
                    CloudSyncCodec.decodeSearchIndexGzip(it)
                }
                if (searchPull is SnapshotPull.Error) {
                    Log.w("CloudSyncManager: syncNow aborted — search pull failed", searchPull.cause)
                    return@withLock false
                }
                val mergedSearch = when (searchPull) {
                    is SnapshotPull.Loaded -> {
                        CloudSyncCodec.mergeSearchIndex(buildLocalSearchSnapshot(preloadedFiles), searchPull.value).also {
                            applyMergedSearchIndex(it, preloadedFiles)
                        }
                    }
                    else -> buildLocalSearchSnapshot(preloadedFiles)
                }
                val uploadedSearchId = uploadSnapshot(
                    systemChatId = systemChatId,
                    fileName = CloudSyncCodec.SEARCH_INDEX_FILE,
                    bytes = CloudSyncCodec.encodeSearchIndexGzip(mergedSearch),
                )

                var uploadedVaultId: Long? = null
                if (backupCrypto.hasVaultPassphrase()) {
                    val vaultPull = downloadSnapshotIfChanged(
                        systemChatId = systemChatId,
                        fileName = CloudSyncCodec.VAULT_INDEX_FILE,
                        lastSeenMessageId = prefsSnap?.lastSyncedVaultIndexMessageId ?: 0L,
                    ) { enc ->
                        backupCrypto.decryptVaultBlob(enc)?.let { CloudSyncCodec.decodeVaultIndexGzip(it) }
                    }
                    if (vaultPull is SnapshotPull.Error) {
                        Log.w("CloudSyncManager: syncNow aborted — vault pull failed", vaultPull.cause)
                        return@withLock false
                    }
                    val mergedVault = when (vaultPull) {
                        is SnapshotPull.Loaded -> {
                            CloudSyncCodec.mergeVaultIndex(buildLocalVaultIndexSnapshot(preloadedFiles), vaultPull.value).also {
                                applyMergedVaultIndex(it, preloadedFiles)
                            }
                        }
                        else -> buildLocalVaultIndexSnapshot(preloadedFiles)
                    }
                    val encBytes = backupCrypto.encryptVaultBlob(CloudSyncCodec.encodeVaultIndexGzip(mergedVault))
                    if (encBytes != null && encBytes.isNotEmpty()) {
                        uploadedVaultId = uploadSnapshot(
                            systemChatId = systemChatId,
                            fileName = CloudSyncCodec.VAULT_INDEX_FILE,
                            bytes = encBytes,
                            mimeType = "application/octet-stream",
                        )
                    }
                }

                preferences.update { cur ->
                    cur.copy(
                        lastCloudSyncMs = System.currentTimeMillis(),
                        lastSyncedMetaMessageId = uploadedMetaId ?: cur.lastSyncedMetaMessageId,
                        lastSyncedSearchMessageId = uploadedSearchId ?: cur.lastSyncedSearchMessageId,
                        lastSyncedVaultIndexMessageId = uploadedVaultId ?: cur.lastSyncedVaultIndexMessageId,
                    )
                }
                Log.i("CloudSyncManager: full syncNow complete")
                true
            } catch (e: CancellationException) {
                throw e
            } catch (t: Throwable) {
                Log.w("CloudSyncManager: syncNow failed", t)
                false
            } finally {
                _syncing.value = false
            }
        }
    }

    private suspend fun pushMetadataOnly(): Boolean {
        return mutex.withLock {
            _syncing.value = true
            try {
                val systemChatId = resolveSystemChatId()
                if (systemChatId == null) {
                    recordOutboxFailure(OUTBOX_ID_META, OUTBOX_KIND_META, "No system channel")
                    return@withLock false
                }
                val prefsSnap = runCatching { preferences.data.first() }.getOrNull()
                val pull = downloadSnapshotIfChanged(
                    systemChatId = systemChatId,
                    fileName = CloudSyncCodec.META_SNAPSHOT_FILE,
                    lastSeenMessageId = prefsSnap?.lastSyncedMetaMessageId ?: 0L,
                ) {
                    CloudSyncCodec.decodeMetaGzip(it)
                }
                if (pull is SnapshotPull.Error) {
                    Log.w("CloudSyncManager: aborting pushMetadataOnly due to pull failure", pull.cause)
                    recordOutboxFailure(OUTBOX_ID_META, OUTBOX_KIND_META, pull.cause?.message)
                    return@withLock false
                }
                val merged = when (pull) {
                    is SnapshotPull.Loaded -> {
                        CloudSyncCodec.mergeMeta(buildLocalMetaSnapshot(), pull.value).also {
                            applyMergedMeta(it)
                        }
                    }
                    else -> buildLocalMetaSnapshot()
                }
                val purgedTrash = purgeExpiredTrashLocked()
                val snapshotToUpload = if (purgedTrash) buildLocalMetaSnapshot() else merged
                val uploadedMetaId = uploadSnapshot(
                    systemChatId = systemChatId,
                    fileName = CloudSyncCodec.META_SNAPSHOT_FILE,
                    bytes = CloudSyncCodec.encodeMetaGzip(snapshotToUpload),
                )
                if (uploadedMetaId != null) {
                    recordUploadedSnapshotId(uploadedMetaId)
                    lastSessionSyncMs = System.currentTimeMillis()
                    clearOutboxItem(OUTBOX_ID_META)
                }
                preferences.update { cur ->
                    cur.copy(
                        lastCloudSyncMs = System.currentTimeMillis(),
                        lastSyncedMetaMessageId = uploadedMetaId ?: cur.lastSyncedMetaMessageId,
                    )
                }
                uploadedMetaId != null
            } catch (e: CancellationException) {
                throw e
            } catch (t: Throwable) {
                recordOutboxFailure(OUTBOX_ID_META, OUTBOX_KIND_META, t.message)
                false
            } finally {
                _syncing.value = false
            }
        }
    }

    private suspend fun pushSearchIndexOnly(): Boolean {
        return mutex.withLock {
            _syncing.value = true
            try {
                val systemChatId = resolveSystemChatId()
                if (systemChatId == null) {
                    recordOutboxFailure(OUTBOX_ID_SEARCH, OUTBOX_KIND_SEARCH, "No system channel")
                    return@withLock false
                }
                val prefsSnap = runCatching { preferences.data.first() }.getOrNull()
                val pull = downloadSnapshotIfChanged(
                    systemChatId = systemChatId,
                    fileName = CloudSyncCodec.SEARCH_INDEX_FILE,
                    lastSeenMessageId = prefsSnap?.lastSyncedSearchMessageId ?: 0L,
                ) {
                    CloudSyncCodec.decodeSearchIndexGzip(it)
                }
                if (pull is SnapshotPull.Error) {
                    Log.w("CloudSyncManager: aborting pushSearchIndexOnly due to pull failure", pull.cause)
                    recordOutboxFailure(OUTBOX_ID_SEARCH, OUTBOX_KIND_SEARCH, pull.cause?.message)
                    return@withLock false
                }
                val merged = when (pull) {
                    is SnapshotPull.Loaded -> {
                        CloudSyncCodec.mergeSearchIndex(buildLocalSearchSnapshot(), pull.value).also {
                            applyMergedSearchIndex(it)
                        }
                    }
                    else -> buildLocalSearchSnapshot()
                }
                val uploadedSearchId = uploadSnapshot(
                    systemChatId = systemChatId,
                    fileName = CloudSyncCodec.SEARCH_INDEX_FILE,
                    bytes = CloudSyncCodec.encodeSearchIndexGzip(merged),
                )
                if (uploadedSearchId != null) {
                    recordUploadedSnapshotId(uploadedSearchId)
                    clearOutboxItem(OUTBOX_ID_SEARCH)
                }
                preferences.update { cur ->
                    cur.copy(
                        lastCloudSyncMs = System.currentTimeMillis(),
                        lastSyncedSearchMessageId = uploadedSearchId ?: cur.lastSyncedSearchMessageId,
                    )
                }
                uploadedSearchId != null
            } catch (e: CancellationException) {
                throw e
            } catch (t: Throwable) {
                recordOutboxFailure(OUTBOX_ID_SEARCH, OUTBOX_KIND_SEARCH, t.message)
                false
            } finally {
                _syncing.value = false
            }
        }
    }

    private suspend fun pushVaultIndexOnly(): Boolean {
        if (!backupCrypto.hasVaultPassphrase()) return true
        return mutex.withLock {
            _syncing.value = true
            try {
                val systemChatId = resolveSystemChatId()
                if (systemChatId == null) {
                    recordOutboxFailure(OUTBOX_ID_VAULT, OUTBOX_KIND_VAULT, "No system channel")
                    return@withLock false
                }
                val prefsSnap = runCatching { preferences.data.first() }.getOrNull()
                val pull = downloadSnapshotIfChanged(
                    systemChatId = systemChatId,
                    fileName = CloudSyncCodec.VAULT_INDEX_FILE,
                    lastSeenMessageId = prefsSnap?.lastSyncedVaultIndexMessageId ?: 0L,
                ) { enc ->
                    backupCrypto.decryptVaultBlob(enc)?.let { CloudSyncCodec.decodeVaultIndexGzip(it) }
                }
                if (pull is SnapshotPull.Error) {
                    Log.w("CloudSyncManager: aborting pushVaultIndexOnly due to pull failure", pull.cause)
                    recordOutboxFailure(OUTBOX_ID_VAULT, OUTBOX_KIND_VAULT, pull.cause?.message)
                    return@withLock false
                }
                val merged = when (pull) {
                    is SnapshotPull.Loaded -> {
                        CloudSyncCodec.mergeVaultIndex(buildLocalVaultIndexSnapshot(), pull.value).also {
                            applyMergedVaultIndex(it)
                        }
                    }
                    else -> buildLocalVaultIndexSnapshot()
                }
                val encBytes = backupCrypto.encryptVaultBlob(CloudSyncCodec.encodeVaultIndexGzip(merged))
                    ?: return@withLock false
                val uploadedVaultId = uploadSnapshot(
                    systemChatId = systemChatId,
                    fileName = CloudSyncCodec.VAULT_INDEX_FILE,
                    bytes = encBytes,
                    mimeType = "application/octet-stream",
                )
                if (uploadedVaultId != null) {
                    recordUploadedSnapshotId(uploadedVaultId)
                    clearOutboxItem(OUTBOX_ID_VAULT)
                }
                preferences.update { cur ->
                    cur.copy(
                        lastCloudSyncMs = System.currentTimeMillis(),
                        lastSyncedVaultIndexMessageId = uploadedVaultId ?: cur.lastSyncedVaultIndexMessageId,
                    )
                }
                uploadedVaultId != null
            } catch (e: CancellationException) {
                throw e
            } catch (t: Throwable) {
                recordOutboxFailure(OUTBOX_ID_VAULT, OUTBOX_KIND_VAULT, t.message)
                false
            } finally {
                _syncing.value = false
            }
        }
    }

    private suspend fun buildLocalMetaSnapshot(
        preloadedFiles: List<FileCacheEntity>? = null,
    ): CloudSyncCodec.CloudMetaSnapshot {
        val files = preloadedFiles ?: fileCacheDao.getAll()
        val filesByKey = files.associateBy { it.chatId to it.messageId }
        val stars = files.filter { it.isStarred }.map { f ->
            localStarTimestamps[f.chatId to f.messageId]
                ?: CloudSyncCodec.CloudStarRecord(f.chatId, f.messageId, true, 0L)
        } + localStarTimestamps.values.filter { !it.isStarred || (it.chatId to it.messageId) !in filesByKey }

        // Only serialize user-renamed files (80-90% smaller metadata snapshots)
        val renamesMap = LinkedHashMap<Pair<Long, Long>, CloudSyncCodec.CloudRenameRecord>()
        filterRenamedFilesForSync(files).forEach { entity ->
            renamesMap[entity.chatId to entity.messageId] =
                CloudSyncCodec.CloudRenameRecord(entity.chatId, entity.messageId, entity.fileName, entity.date)
        }
        localRenameTimestamps.forEach { (key, rec) -> renamesMap[key] = rec }
        val renames = renamesMap.values.toList()

        val folders = folderDao.getAll()
        val foldersById = folders.associateBy { it.id }
        val colors = folders.map { folder ->
            localColorTimestamps[folder.channelId]
                ?: CloudSyncCodec.CloudFolderColorRecord(folder.channelId, folder.color, folder.createdAt)
        }

        val trashRows = trashEntryDao.getAll()
        val activeTrashKeys = trashRows.mapTo(HashSet()) { it.chatId to it.messageId }
        val trash = trashRows.map { t ->
            CloudSyncCodec.CloudTrashRecord(
                messageId = t.messageId,
                chatId = t.chatId,
                fileName = t.fileName,
                fileSize = t.fileSize,
                mimeType = t.mimeType,
                thumbnailPath = t.thumbnailPath,
                remoteId = t.remoteId,
                originalDate = t.originalDate,
                isStarred = t.isStarred,
                deletedAt = t.deletedAt,
                purged = false,
            )
        } + localTrashTombstones.entries
            .filter { (key, _) -> key !in activeTrashKeys }
            .map { (key, ts) ->
                CloudSyncCodec.CloudTrashRecord(
                    messageId = key.second,
                    chatId = key.first,
                    fileName = "",
                    fileSize = 0L,
                    mimeType = null,
                    thumbnailPath = null,
                    remoteId = "",
                    originalDate = 0L,
                    isStarred = false,
                    deletedAt = ts,
                    purged = true,
                )
            }

        val synced = syncedFileDao.getAll().map { s ->
            val channelId = s.folderId?.let { foldersById[it]?.channelId }
            CloudSyncCodec.CloudSyncedFileRecord(
                localPath = s.localPath,
                telegramMessageId = s.telegramMessageId,
                sha256 = s.sha256,
                size = s.size,
                syncedAt = s.syncedAt,
                channelId = channelId,
            )
        }

        val playbackPositions = LinkedHashMap<Pair<Long, Long>, CloudSyncCodec.CloudPlaybackPositionRecord>()
        files.filter { it.playbackPositionMs > 0L }.forEach { f ->
            val key = f.chatId to f.messageId
            playbackPositions[key] = localPlaybackTimestamps[key]
                ?: CloudSyncCodec.CloudPlaybackPositionRecord(
                    chatId = f.chatId,
                    messageId = f.messageId,
                    positionMs = f.playbackPositionMs,
                    updatedAtMs = f.lastAccessed.takeIf { it > 0L } ?: 1L,
                )
        }
        localPlaybackTimestamps.forEach { (key, rec) ->
            playbackPositions[key] = rec
        }

        val virtualPaths = LinkedHashMap<Pair<Long, Long>, CloudSyncCodec.CloudVirtualPathRecord>()
        files.filter { it.virtualPath.isNotEmpty() }.forEach { f ->
            val key = f.chatId to f.messageId
            virtualPaths[key] = localVirtualPathTimestamps[key]
                ?: CloudSyncCodec.CloudVirtualPathRecord(f.chatId, f.messageId, f.virtualPath, f.date)
        }
        localVirtualPathTimestamps.forEach { (key, rec) -> virtualPaths[key] = rec }

        val lockedFlags = LinkedHashMap<Pair<Long, Long>, CloudSyncCodec.CloudLockRecord>()
        files.filter { it.isLocked }.forEach { f ->
            val key = f.chatId to f.messageId
            lockedFlags[key] = localLockTimestamps[key]
                ?: CloudSyncCodec.CloudLockRecord(f.chatId, f.messageId, true, f.date)
        }
        localLockTimestamps.forEach { (key, rec) -> lockedFlags[key] = rec }

        val notes = LinkedHashMap<Pair<Long, Long>, CloudSyncCodec.CloudNoteRecord>()
        files.filter { !it.userNote.isNullOrBlank() }.forEach { f ->
            val key = f.chatId to f.messageId
            notes[key] = localNoteTimestamps[key]
                ?: CloudSyncCodec.CloudNoteRecord(f.chatId, f.messageId, f.userNote, f.date)
        }
        localNoteTimestamps.forEach { (key, rec) -> notes[key] = rec }

        val albumsMap = LinkedHashMap<String, CloudSyncCodec.CloudAlbumRecord>()
        albumDao.getAll().forEach { a ->
            albumsMap[a.id] = localAlbumTimestamps[a.id]
                ?: CloudSyncCodec.CloudAlbumRecord(
                    id = a.id,
                    name = a.name,
                    coverChatId = a.coverChatId,
                    coverMessageId = a.coverMessageId,
                    createdAt = a.createdAt,
                    updatedAtMs = a.updatedAt,
                    deleted = false,
                )
        }
        localAlbumTimestamps.forEach { (id, rec) -> albumsMap[id] = rec }

        val albumItemsMap = LinkedHashMap<Triple<String, Long, Long>, CloudSyncCodec.CloudAlbumItemRecord>()
        albumDao.getAllItems().forEach { itx ->
            val key = Triple(itx.albumId, itx.chatId, itx.messageId)
            albumItemsMap[key] = localAlbumItemTimestamps[key]
                ?: CloudSyncCodec.CloudAlbumItemRecord(itx.albumId, itx.chatId, itx.messageId, itx.addedAt, false)
        }
        localAlbumItemTimestamps.forEach { (key, rec) -> albumItemsMap[key] = rec }

        val privateKeys = files
            .filter { isPrivateOrEncryptedForSync(it) }
            .mapTo(HashSet()) { it.chatId to it.messageId }
        val publicContentHashes = LinkedHashMap<Pair<Long, Long>, CloudSyncCodec.CloudContentHashRecord>()
        filterPublicContentHashFiles(files).forEach { f ->
            val sha = f.contentSha256?.takeIf { it.isNotBlank() } ?: return@forEach
            val key = f.chatId to f.messageId
            publicContentHashes[key] = localContentHashTimestamps[key]
                ?: CloudSyncCodec.CloudContentHashRecord(
                    chatId = f.chatId,
                    messageId = f.messageId,
                    sha256 = sha,
                    originalSize = f.originalSize.takeIf { it > 0L } ?: f.fileSize,
                    updatedAtMs = maxOf(f.date, f.lastAccessed),
                )
        }
        localContentHashTimestamps.forEach { (key, rec) ->
            if (key !in privateKeys) publicContentHashes[key] = rec
        }

        val pinnedFoldersMap = LinkedHashMap<Long, CloudSyncCodec.CloudFolderFlagRecord>()
        folders.forEach { folder ->
            pinnedFoldersMap[folder.channelId] = localPinnedFolderTimestamps[folder.channelId]
                ?: CloudSyncCodec.CloudFolderFlagRecord(folder.channelId, folder.isPinnedOffline, folder.createdAt)
        }
        localPinnedFolderTimestamps.forEach { (id, rec) -> pinnedFoldersMap[id] = rec }

        val lockedFoldersMap = LinkedHashMap<Long, CloudSyncCodec.CloudFolderFlagRecord>()
        runCatching { preferences.data.first() }.getOrNull()?.lockedFolderIdsAsLong()?.forEach { id ->
            lockedFoldersMap[id] = localLockedFolderTimestamps[id]
                ?: CloudSyncCodec.CloudFolderFlagRecord(id, true, 0L)
        }
        localLockedFolderTimestamps.forEach { (id, rec) -> lockedFoldersMap[id] = rec }

        val chunkManifestsMap = LinkedHashMap<Pair<Long, Long>, CloudSyncCodec.CloudChunkManifestRecord>()
        files.forEach { f ->
            val manifest = f.chunkManifestJson?.takeIf { it.isNotBlank() } ?: return@forEach
            val key = f.chatId to f.messageId
            chunkManifestsMap[key] = localChunkManifests[key]
                ?: CloudSyncCodec.CloudChunkManifestRecord(
                    chatId = f.chatId,
                    messageId = f.messageId,
                    manifestJson = manifest,
                    cryptoVersion = f.cryptoVersion,
                    updatedAtMs = maxOf(f.date, f.lastAccessed),
                )
        }
        localChunkManifests.forEach { (key, rec) -> chunkManifestsMap[key] = rec }

        return CloudSyncCodec.CloudMetaSnapshot(
            version = 1,
            updatedAtMs = System.currentTimeMillis(),
            stars = stars,
            renames = renames,
            folderColors = colors,
            trash = trash,
            syncedFiles = synced,
            playbackPositions = playbackPositions.values.toList(),
            virtualPaths = virtualPaths.values.toList(),
            lockedFlags = lockedFlags.values.toList(),
            notes = notes.values.toList(),
            albums = albumsMap.values.toList(),
            albumItems = albumItemsMap.values.toList(),
            encryptedThumbs = localEncryptedThumbTimestamps.values.toList(),
            contentHashes = publicContentHashes.values.toList(),
            pinnedOfflineFolders = pinnedFoldersMap.values.toList(),
            lockedFolders = lockedFoldersMap.values.toList(),
            customVirtualFolders = localCustomVirtualFolders.values.toList(),
            chunkManifests = chunkManifestsMap.values.toList(),
        )
    }

    private suspend fun buildLocalSearchSnapshot(
        preloadedFiles: List<FileCacheEntity>? = null,
    ): CloudSyncCodec.CloudSearchIndexSnapshot {
        val entries = zipEntryDao.getAll().map { e ->
            CloudSyncCodec.CloudZipEntryRecord(
                chatId = e.chatId,
                zipMessageId = e.zipMessageId,
                zipFileName = e.zipFileName,
                entryPath = e.entryPath,
                entryName = e.entryName,
                entrySize = e.entrySize,
                isEncrypted = e.isEncrypted,
                indexedAt = e.indexedAt,
            )
        }
        val aiEntries = LinkedHashMap<Pair<Long, Long>, CloudSyncCodec.CloudAiIndexRecord>()
        val allFiles = preloadedFiles ?: fileCacheDao.getAll()
        val privateKeys = allFiles
            .filter { isPrivateOrEncryptedForSync(it) }
            .mapTo(HashSet()) { it.chatId to it.messageId }
        filterPublicAiFiles(allFiles).forEach { f ->
            if (f.ocrText != null || f.aiTags != null || f.exifLat != null || f.exifLng != null) {
                val key = f.chatId to f.messageId
                aiEntries[key] = localAiTimestamps[key]
                    ?: CloudSyncCodec.CloudAiIndexRecord(
                        chatId = f.chatId,
                        messageId = f.messageId,
                        ocrText = f.ocrText,
                        aiTags = f.aiTags,
                        exifLat = f.exifLat,
                        exifLng = f.exifLng,
                        updatedAtMs = maxOf(f.date, f.lastAccessed),
                    )
            }
        }
        localAiTimestamps.forEach { (key, rec) ->
            if (key !in privateKeys) aiEntries[key] = rec
        }
        return CloudSyncCodec.CloudSearchIndexSnapshot(
            version = 1,
            updatedAtMs = System.currentTimeMillis(),
            zipEntries = entries,
            aiEntries = aiEntries.values.toList(),
        )
    }

    private suspend fun applyMergedMeta(
        merged: CloudSyncCodec.CloudMetaSnapshot,
        preloadedFiles: List<FileCacheEntity>? = null,
    ) {
        val existingByKey = (preloadedFiles ?: fileCacheDao.getAll()).associateBy { it.chatId to it.messageId }
        runInTransaction {
            merged.stars.forEach { star ->
                localStarTimestamps[star.chatId to star.messageId] = star
                val local = existingByKey[star.chatId to star.messageId]
                if (local != null && local.isStarred != star.isStarred) {
                    runCatching { fileCacheDao.setStarred(star.chatId, star.messageId, star.isStarred) }
                }
            }

            merged.renames.forEach { ren ->
                localRenameTimestamps[ren.chatId to ren.messageId] = ren
                val local = existingByKey[ren.chatId to ren.messageId]
                if (local != null && local.fileName != ren.fileName) {
                    runCatching { fileCacheDao.updateFileName(ren.chatId, ren.messageId, ren.fileName) }
                }
            }

            val foldersByChannel = folderDao.getAll().associateBy { it.channelId }
            merged.folderColors.forEach { fc ->
                localColorTimestamps[fc.channelId] = fc
                val folder = foldersByChannel[fc.channelId]
                if (folder != null && folder.color != fc.color) {
                    runCatching { folderDao.updateColor(folder.id, fc.color) }
                }
            }

            val activeTrash = mutableListOf<TrashEntryEntity>()
            val trashedIdsByChat = HashMap<Long, MutableList<Long>>()
            merged.trash.forEach { tr ->
                if (tr.purged || tr.fileName.isBlank()) {
                    localTrashTombstones[tr.chatId to tr.messageId] = tr.deletedAt
                    runCatching { trashEntryDao.deleteById(tr.chatId, tr.messageId) }
                } else {
                    activeTrash += TrashEntryEntity(
                        messageId = tr.messageId,
                        chatId = tr.chatId,
                        fileName = tr.fileName,
                        fileSize = tr.fileSize,
                        mimeType = tr.mimeType,
                        thumbnailPath = tr.thumbnailPath,
                        remoteId = tr.remoteId,
                        originalDate = tr.originalDate,
                        isStarred = tr.isStarred,
                        deletedAt = tr.deletedAt,
                    )
                    trashedIdsByChat.getOrPut(tr.chatId) { ArrayList() }.add(tr.messageId)
                }
            }
            if (activeTrash.isNotEmpty()) {
                runCatching { trashEntryDao.upsertAll(activeTrash) }
            }
            for ((trashChatId, ids) in trashedIdsByChat) {
                for (chunk in ids.chunked(250)) {
                    runCatching { fileCacheDao.deleteByIds(trashChatId, chunk) }
                }
            }

            val allTrashedMsgIds = trashedIdsByChat.values.flatten().toHashSet()
            val existingSyncedKeys = runCatching {
                syncedFileDao.getAll().mapTo(HashSet()) { Triple(it.folderId, it.localPath, it.size) }
            }.getOrDefault(HashSet())
            val syncedToInsert = ArrayList<SyncedFileEntity>()
            merged.syncedFiles.forEach { sf ->
                if (sf.telegramMessageId in allTrashedMsgIds) return@forEach
                val folderDbId = if (sf.channelId != null) {
                    foldersByChannel[sf.channelId]?.id ?: return@forEach
                } else {
                    null
                }
                val key = Triple(folderDbId, sf.localPath, sf.size)
                if (existingSyncedKeys.add(key)) {
                    syncedToInsert.add(
                        SyncedFileEntity(
                            localPath = sf.localPath,
                            telegramMessageId = sf.telegramMessageId,
                            sha256 = sf.sha256,
                            size = sf.size,
                            syncedAt = sf.syncedAt,
                            folderId = folderDbId,
                        ),
                    )
                }
            }
            if (syncedToInsert.isNotEmpty()) {
                for (chunk in syncedToInsert.chunked(250)) {
                    runCatching { syncedFileDao.upsertAll(chunk) }
                }
            }

            val playbackUpdates = ArrayList<FileCacheDao.PlaybackPositionUpdate>()
            merged.playbackPositions.forEach { pos ->
                localPlaybackTimestamps[pos.chatId to pos.messageId] = pos
                val local = existingByKey[pos.chatId to pos.messageId]
                if (local != null && local.playbackPositionMs != pos.positionMs) {
                    playbackUpdates.add(FileCacheDao.PlaybackPositionUpdate(pos.chatId, pos.messageId, pos.positionMs))
                }
            }
            if (playbackUpdates.isNotEmpty()) {
                runCatching { fileCacheDao.updatePlaybackPositions(playbackUpdates) }
            }

            val virtualPathUpdates = ArrayList<FileCacheDao.VirtualPathUpdate>()
            merged.virtualPaths.forEach { vp ->
                localVirtualPathTimestamps[vp.chatId to vp.messageId] = vp
                val local = existingByKey[vp.chatId to vp.messageId]
                if (local != null && local.virtualPath != vp.virtualPath) {
                    virtualPathUpdates.add(FileCacheDao.VirtualPathUpdate(vp.chatId, vp.messageId, vp.virtualPath))
                }
            }
            if (virtualPathUpdates.isNotEmpty()) {
                runCatching { fileCacheDao.updateVirtualPaths(virtualPathUpdates) }
            }

            val lockUpdates = ArrayList<FileCacheDao.LockUpdate>()
            merged.lockedFlags.forEach { lk ->
                localLockTimestamps[lk.chatId to lk.messageId] = lk
                val local = existingByKey[lk.chatId to lk.messageId]
                if (local != null && local.isLocked != lk.isLocked) {
                    lockUpdates.add(FileCacheDao.LockUpdate(lk.chatId, lk.messageId, lk.isLocked))
                }
            }
            if (lockUpdates.isNotEmpty()) {
                runCatching { fileCacheDao.setLockedBatch(lockUpdates) }
            }

            val noteUpdates = ArrayList<FileCacheDao.UserNoteUpdate>()
            merged.notes.forEach { nt ->
                localNoteTimestamps[nt.chatId to nt.messageId] = nt
                val local = existingByKey[nt.chatId to nt.messageId]
                if (local != null && local.userNote != nt.note) {
                    noteUpdates.add(FileCacheDao.UserNoteUpdate(nt.chatId, nt.messageId, nt.note))
                }
            }
            if (noteUpdates.isNotEmpty()) {
                runCatching { fileCacheDao.updateUserNotes(noteUpdates) }
            }

            val activeAlbumIds = HashSet<String>()
            merged.albums.forEach { al ->
                localAlbumTimestamps[al.id] = al
                if (al.deleted) {
                    runCatching { albumDao.deleteById(al.id) }
                } else {
                    activeAlbumIds += al.id
                    runCatching {
                        albumDao.upsert(
                            AlbumEntity(
                                id = al.id,
                                name = al.name,
                                coverChatId = al.coverChatId,
                                coverMessageId = al.coverMessageId,
                                createdAt = al.createdAt,
                                updatedAt = al.updatedAtMs,
                            ),
                        )
                    }
                }
            }

            merged.albumItems.forEach { item ->
                localAlbumItemTimestamps[Triple(item.albumId, item.chatId, item.messageId)] = item
                if (item.removed) {
                    runCatching { albumDao.removeItem(item.albumId, item.chatId, item.messageId) }
                } else if (item.albumId in activeAlbumIds || albumDao.getById(item.albumId) != null) {
                    runCatching {
                        albumDao.addItem(
                            AlbumItemEntity(
                                albumId = item.albumId,
                                chatId = item.chatId,
                                messageId = item.messageId,
                                addedAt = item.addedAt,
                            ),
                        )
                    }
                }
            }

            merged.encryptedThumbs.forEach { rec ->
                localEncryptedThumbTimestamps[rec.chatId to rec.messageId] = rec
            }

            val contentHashUpdates = ArrayList<FileCacheDao.ContentHashUpdate>()
            merged.contentHashes.forEach { rec ->
                localContentHashTimestamps[rec.chatId to rec.messageId] = rec
                val local = existingByKey[rec.chatId to rec.messageId]
                if (local != null &&
                    !isPrivateOrEncryptedForSync(local) &&
                    (local.contentSha256.isNullOrBlank() || (rec.originalSize > 0L && local.originalSize <= 0L))
                ) {
                    contentHashUpdates.add(
                        FileCacheDao.ContentHashUpdate(
                            chatId = rec.chatId,
                            messageId = rec.messageId,
                            contentSha256 = rec.sha256,
                            originalSize = rec.originalSize,
                        ),
                    )
                }
            }
            if (contentHashUpdates.isNotEmpty()) {
                runCatching { fileCacheDao.updateContentHashes(contentHashUpdates) }
            }
            merged.chunkManifests.forEach { rec ->
                localChunkManifests[rec.chatId to rec.messageId] = rec
                val local = existingByKey[rec.chatId to rec.messageId]
                if (local != null && local.chunkManifestJson != rec.manifestJson) {
                    runCatching {
                        fileCacheDao.updateChunkManifest(rec.chatId, rec.messageId, rec.manifestJson, rec.cryptoVersion)
                    }
                }
            }
            merged.pinnedOfflineFolders.forEach { pf ->
                localPinnedFolderTimestamps[pf.channelId] = pf
                val folder = foldersByChannel[pf.channelId]
                if (folder != null && folder.isPinnedOffline != pf.enabled) {
                    runCatching { folderDao.setPinnedOffline(pf.channelId, pf.enabled) }
                }
            }
        }
        virtualPathOverlayStore.persist(localVirtualPathTimestamps.values)
        if (merged.lockedFolders.isNotEmpty()) {
            runCatching {
                preferences.update { cur ->
                    var next = cur
                    merged.lockedFolders.forEach { lf ->
                        localLockedFolderTimestamps[lf.channelId] = lf
                        next = next.withFolderLocked(lf.channelId, lf.enabled)
                    }
                    next
                }
            }
        }
        merged.customVirtualFolders.forEach { cv ->
            val clean = cv.virtualPath.trim('/')
            if (clean.isNotEmpty()) {
                localCustomVirtualFolders[cv.chatId to clean] = cv.copy(virtualPath = clean)
            }
        }
        pruneLwwCaches()
        _cloudMetaVersion.value += 1
    }

    private suspend fun applyMergedSearchIndex(
        merged: CloudSyncCodec.CloudSearchIndexSnapshot,
        preloadedFiles: List<FileCacheEntity>? = null,
    ) {
        val existingByKey = if (merged.aiEntries.isNotEmpty()) {
            (preloadedFiles ?: fileCacheDao.getAll()).associateBy { it.chatId to it.messageId }
        } else {
            emptyMap()
        }
        runInTransaction {
            if (merged.zipEntries.isNotEmpty()) {
                val entities = merged.zipEntries.map { e ->
                    ZipEntryEntity(
                        chatId = e.chatId,
                        zipMessageId = e.zipMessageId,
                        zipFileName = e.zipFileName,
                        entryPath = e.entryPath,
                        entryName = e.entryName,
                        entrySize = e.entrySize,
                        isEncrypted = e.isEncrypted,
                        indexedAt = e.indexedAt,
                    )
                }
                entities.chunked(250).forEach { batch ->
                    runCatching { zipEntryDao.upsertAll(batch) }
                }
            }
            if (merged.aiEntries.isNotEmpty()) {
                merged.aiEntries.forEach { ai ->
                    localAiTimestamps[ai.chatId to ai.messageId] = ai
                    val local = existingByKey[ai.chatId to ai.messageId]
                    if (local != null) {
                        if (local.ocrText != ai.ocrText || local.aiTags != ai.aiTags) {
                            runCatching { fileCacheDao.updateAiIndex(ai.chatId, ai.messageId, ai.ocrText, ai.aiTags) }
                        }
                        if ((ai.exifLat != null && ai.exifLng != null) &&
                            (local.exifLat != ai.exifLat || local.exifLng != ai.exifLng)
                        ) {
                            runCatching { fileCacheDao.updateExifLocation(ai.chatId, ai.messageId, ai.exifLat, ai.exifLng) }
                        }
                    }
                }
            }
        }
        pruneLwwCaches()
    }

    private suspend fun purgeExpiredTrashLocked(): Boolean {
        val cutoff = System.currentTimeMillis() - TRASH_RETENTION_MS
        val expired = runCatching { trashEntryDao.getOlderThan(cutoff) }.getOrDefault(emptyList())
        var anyPurged = false
        for (item in expired) {
            var deletedRemotely = false
            try {
                telegramClient.deleteMessage(item.chatId, item.messageId)
                deletedRemotely = true
            } catch (e: CancellationException) {
                throw e
            } catch (t: Throwable) {
                val msg = t.message.orEmpty()
                if (msg.contains("not found", ignoreCase = true) ||
                    msg.contains("MESSAGE_ID_INVALID", ignoreCase = true) ||
                    msg.contains("400")
                ) {
                    deletedRemotely = true
                } else {
                    Log.w("CloudSyncManager: failed deleting expired trash msg ${item.messageId}", t)
                }
            }
            if (deletedRemotely) {
                anyPurged = true
                runCatching { trashEntryDao.deleteById(item.chatId, item.messageId) }
                localTrashTombstones[item.chatId to item.messageId] = System.currentTimeMillis()
                runCatching { onFilesDeleted(item.chatId, listOf(item.messageId), permanent = true) }
            }
        }
        return anyPurged
    }

    private suspend fun findSystemMessages(
        systemChatId: Long,
        fileName: String,
        stopOnFirstPageMatch: Boolean,
        maxPages: Int = 10,
        pageSize: Int = 100,
    ): List<TelegramMessage> {
        val searched = runCatching {
            telegramClient.searchMessages(systemChatId, fileName, 20)
                .filter { it.fileName == fileName }
        }.getOrNull()
        if (!searched.isNullOrEmpty()) return searched

        val matches = mutableListOf<TelegramMessage>()
        var fromMessageId = 0L
        repeat(maxPages) {
            val page = telegramClient.fetchMessages(systemChatId, fromMessageId, pageSize)
            if (page.isEmpty()) return matches
            matches += page.filter { it.fileName == fileName }
            if (stopOnFirstPageMatch && matches.isNotEmpty()) return matches
            val oldestId = page.minOfOrNull { it.id } ?: return matches
            if (page.size < pageSize || oldestId == fromMessageId) return matches
            fromMessageId = oldestId
        }
        return matches
    }

    private suspend fun buildLocalVaultIndexSnapshot(
        preloadedFiles: List<FileCacheEntity>? = null,
    ): CloudSyncCodec.CloudVaultIndexSnapshot {
        val entries = LinkedHashMap<Pair<Long, Long>, CloudSyncCodec.CloudAiIndexRecord>()
        val contentHashes = LinkedHashMap<Pair<Long, Long>, CloudSyncCodec.CloudContentHashRecord>()
        val allFiles = preloadedFiles ?: fileCacheDao.getAll()
        val privateFiles = allFiles.filter { isPrivateOrEncryptedForSync(it) }
        val privateKeys = privateFiles.mapTo(HashSet()) { it.chatId to it.messageId }
        privateFiles.forEach { f ->
            val key = f.chatId to f.messageId
            if (f.ocrText != null || f.aiTags != null) {
                entries[key] = localVaultAiTimestamps[key]
                    ?: CloudSyncCodec.CloudAiIndexRecord(
                        chatId = f.chatId,
                        messageId = f.messageId,
                        ocrText = f.ocrText,
                        aiTags = f.aiTags,
                        updatedAtMs = maxOf(f.date, f.lastAccessed),
                    )
            }
            val sha = f.contentSha256?.takeIf { it.isNotBlank() }
            if (sha != null) {
                contentHashes[key] = localVaultContentHashTimestamps[key]
                    ?: CloudSyncCodec.CloudContentHashRecord(
                        chatId = f.chatId,
                        messageId = f.messageId,
                        sha256 = sha,
                        originalSize = f.originalSize,
                        updatedAtMs = maxOf(f.date, f.lastAccessed),
                    )
            }
        }
        localVaultAiTimestamps.forEach { (key, rec) ->
            if (key in privateKeys || !localAiTimestamps.containsKey(key)) {
                entries[key] = rec
            }
        }
        localVaultContentHashTimestamps.forEach { (key, rec) ->
            if (key in privateKeys || !localContentHashTimestamps.containsKey(key)) {
                contentHashes[key] = rec
            }
        }
        return CloudSyncCodec.CloudVaultIndexSnapshot(
            version = 1,
            updatedAtMs = System.currentTimeMillis(),
            entries = entries.values.toList(),
            contentHashes = contentHashes.values.toList(),
        )
    }

    private suspend fun applyMergedVaultIndex(
        merged: CloudSyncCodec.CloudVaultIndexSnapshot,
        preloadedFiles: List<FileCacheEntity>? = null,
    ) {
        if (merged.entries.isEmpty() && merged.contentHashes.isEmpty()) return
        val existingByKey = (preloadedFiles ?: fileCacheDao.getAll()).associateBy { it.chatId to it.messageId }
        runInTransaction {
            merged.entries.forEach { ai ->
                localVaultAiTimestamps[ai.chatId to ai.messageId] = ai
                val local = existingByKey[ai.chatId to ai.messageId]
                if (local != null && (local.ocrText != ai.ocrText || local.aiTags != ai.aiTags)) {
                    runCatching { fileCacheDao.updateAiIndex(ai.chatId, ai.messageId, ai.ocrText, ai.aiTags) }
                }
            }
            val hashUpdates = ArrayList<FileCacheDao.ContentHashUpdate>()
            merged.contentHashes.forEach { rec ->
                localVaultContentHashTimestamps[rec.chatId to rec.messageId] = rec
                val local = existingByKey[rec.chatId to rec.messageId]
                val localSha = local?.contentSha256
                if (local != null &&
                    (localSha.isNullOrBlank() ||
                        localSha.startsWith(BackupCrypto.BLINDED_HASH_PREFIX) ||
                        (rec.originalSize > 0L && local.originalSize <= 0L))
                ) {
                    hashUpdates.add(
                        FileCacheDao.ContentHashUpdate(
                            chatId = rec.chatId,
                            messageId = rec.messageId,
                            contentSha256 = rec.sha256,
                            originalSize = rec.originalSize,
                        ),
                    )
                }
            }
            if (hashUpdates.isNotEmpty()) {
                runCatching { fileCacheDao.updateContentHashes(hashUpdates) }
            }
        }
        pruneLwwCaches()
    }

    private fun pruneLwwCaches() {
        trimMapByTimestamp(localStarTimestamps) { it.updatedAtMs }
        trimMapByTimestamp(localRenameTimestamps) { it.updatedAtMs }
        trimMapByTimestamp(localColorTimestamps) { it.updatedAtMs }
        trimMapByTimestamp(localPinnedFolderTimestamps) { it.updatedAtMs }
        trimMapByTimestamp(localLockedFolderTimestamps) { it.updatedAtMs }
        trimMapByTimestamp(localCustomVirtualFolders) { it.updatedAtMs }
        trimMapByTimestamp(localTrashTombstones) { it }
        trimMapByTimestamp(localPlaybackTimestamps) { it.updatedAtMs }
        trimMapByTimestamp(localVirtualPathTimestamps) { it.updatedAtMs }
        trimMapByTimestamp(localLockTimestamps) { it.updatedAtMs }
        trimMapByTimestamp(localNoteTimestamps) { it.updatedAtMs }
        trimMapByTimestamp(localAlbumTimestamps) { it.updatedAtMs }
        trimMapByTimestamp(localAlbumItemTimestamps) { it.addedAt }
        trimMapByTimestamp(localAiTimestamps) { it.updatedAtMs }
        trimMapByTimestamp(localVaultAiTimestamps) { it.updatedAtMs }
        trimMapByTimestamp(localEncryptedThumbTimestamps) { it.updatedAtMs }
        trimMapByTimestamp(localContentHashTimestamps) { it.updatedAtMs }
        trimMapByTimestamp(localVaultContentHashTimestamps) { it.updatedAtMs }
        trimMapByTimestamp(localChunkManifests) { it.updatedAtMs }
    }

    private suspend fun <T> downloadSnapshotIfChanged(
        systemChatId: Long,
        fileName: String,
        lastSeenMessageId: Long,
        decode: (ByteArray) -> T?,
    ): SnapshotPull<T> = try {
        val match = findSystemMessages(systemChatId, fileName, stopOnFirstPageMatch = true)
            .filter { it.fileRemoteId.isNotEmpty() }
            .maxByOrNull { it.date } ?: return SnapshotPull.NoRemote
        if (lastSeenMessageId != 0L && match.id == lastSeenMessageId) {
            SnapshotPull.Unchanged(match.id)
        } else {
            val terminal = telegramClient.downloadFile(match.fileRemoteId, "")
                .filter { it is DownloadUpdate.Done || it is DownloadUpdate.Failed }
                .first()
            if (terminal !is DownloadUpdate.Done) {
                SnapshotPull.Error(IllegalStateException("Download failed for $fileName"))
            } else {
                val file = File(terminal.localPath)
                if (!file.isFile) {
                    SnapshotPull.Error(IllegalStateException("Downloaded snapshot missing for $fileName"))
                } else {
                    val decoded = decode(file.readBytes())
                    if (decoded == null) {
                        SnapshotPull.Error(IllegalStateException("Snapshot decode returned null for $fileName"))
                    } else {
                        SnapshotPull.Loaded(match.id, decoded)
                    }
                }
            }
        }
    } catch (e: CancellationException) {
        throw e
    } catch (t: Throwable) {
        SnapshotPull.Error(t)
    }

    private suspend fun uploadSnapshot(
        systemChatId: Long,
        fileName: String,
        bytes: ByteArray,
        mimeType: String = "application/gzip",
    ): Long? {
        val oldMsgs = findSystemMessages(systemChatId, fileName, stopOnFirstPageMatch = false)

        val outFile = File(syncDir, fileName)
        return try {
            outFile.writeBytes(bytes)
            val res = telegramClient.uploadFile(
                chatId = systemChatId,
                localPath = outFile.absolutePath,
                fileName = fileName,
                mimeType = mimeType,
            ) { _, _ -> }

            val uploadedId = res.messageId.takeIf { it != 0L }
            if (uploadedId != null) {
                recordUploadedSnapshotId(uploadedId)
            }
            oldMsgs.forEach { old ->
                runCatching { telegramClient.deleteMessage(systemChatId, old.id) }
            }
            uploadedId
        } finally {
            runCatching { outFile.delete() }
        }
    }

    fun clearInMemoryState() {
        pushMetaJob?.cancel()
        pushMetaJob = null
        pushSearchJob?.cancel()
        pushSearchJob = null
        pushVaultJob?.cancel()
        pushVaultJob = null
        localStarTimestamps.clear()
        localRenameTimestamps.clear()
        localColorTimestamps.clear()
        localPinnedFolderTimestamps.clear()
        localLockedFolderTimestamps.clear()
        localCustomVirtualFolders.clear()
        localTrashTombstones.clear()
        cachedSystemChatId = 0L
        knownSystemChatIds.clear()
        synchronized(recentlyUploadedSnapshotIds) { recentlyUploadedSnapshotIds.clear() }
        localPlaybackTimestamps.clear()
        localVirtualPathTimestamps.clear()
        localLockTimestamps.clear()
        localNoteTimestamps.clear()
        localAlbumTimestamps.clear()
        localAlbumItemTimestamps.clear()
        localAiTimestamps.clear()
        localVaultAiTimestamps.clear()
        localEncryptedThumbTimestamps.clear()
        localContentHashTimestamps.clear()
        localVaultContentHashTimestamps.clear()
        localChunkManifests.clear()
        lastSessionSyncMs = 0L
        lastSessionVaultSynced = false
        virtualPathOverlayStore.clear()
    }

    companion object {
        private const val VIRTUAL_PATH_OVERLAY_FILE = "cloud_virtual_paths_overlay.tsv"
        private const val OUTBOX_ID_META = "outbox_meta"
        private const val OUTBOX_ID_SEARCH = "outbox_search"
        private const val OUTBOX_ID_VAULT = "outbox_vault"
        private const val OUTBOX_KIND_META = "META"
        private const val OUTBOX_KIND_SEARCH = "SEARCH"
        private const val OUTBOX_KIND_VAULT = "VAULT"
        private const val PUSH_DEBOUNCE_MS = 8_000L
        private const val MAX_LWW_ENTRIES = 10_000
        private const val MAX_TRACKED_SNAPSHOT_IDS = 128
        const val TRASH_RETENTION_MS = 30L * 24L * 60L * 60L * 1000L

        internal fun isPrivateOrEncryptedForSync(file: FileCacheEntity): Boolean =
            file.isLocked || file.isEncryptedVault || BackupCrypto.isEncryptedFileName(file.fileName)

        internal fun filterPublicAiFiles(files: List<FileCacheEntity>): List<FileCacheEntity> =
            files.filterNot(::isPrivateOrEncryptedForSync)

        internal fun filterPublicContentHashFiles(files: List<FileCacheEntity>): List<FileCacheEntity> =
            files.filterNot(::isPrivateOrEncryptedForSync)

        internal fun filterRenamedFilesForSync(files: List<FileCacheEntity>): List<FileCacheEntity> =
            files.filter { it.isRenamed }

        internal fun <K : Any, V : Any> trimMapByTimestamp(
            map: ConcurrentHashMap<K, V>,
            maxSize: Int = MAX_LWW_ENTRIES,
            timestampOf: (V) -> Long,
        ) {
            val excess = map.size - maxSize
            if (excess <= 0) return
            val oldest = map.entries
                .asSequence()
                .map { it.key to timestampOf(it.value) }
                .sortedBy { it.second }
                .take(excess)
                .toList()
            for ((key, _) in oldest) {
                map.remove(key)
            }
        }
    }
}
