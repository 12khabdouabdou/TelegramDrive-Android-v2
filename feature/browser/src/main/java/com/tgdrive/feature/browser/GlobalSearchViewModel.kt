package com.tgdrive.feature.browser

import android.content.Context
import androidx.compose.runtime.Immutable
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import coil.annotation.ExperimentalCoilApi
import coil.imageLoader
import com.tgdrive.core.audio.AudioPlayerController
import com.tgdrive.core.common.DispatchersProvider
import com.tgdrive.core.common.SnackbarEvent
import com.tgdrive.core.common.FileBucket
import com.tgdrive.core.common.Log
import com.tgdrive.core.common.classifyFile
import com.tgdrive.core.common.isHtmlFile
import com.tgdrive.core.common.isTextPreviewable
import com.tgdrive.core.datastore.AppPreferences
import com.tgdrive.core.db.dao.FaceClusterDao
import com.tgdrive.core.db.dao.FileCacheDao
import com.tgdrive.core.db.dao.FolderDao
import com.tgdrive.core.db.dao.PinnedSmartFolderDao
import com.tgdrive.core.db.dao.TrashEntryDao
import com.tgdrive.core.db.dao.ZipEntryDao
import com.tgdrive.core.db.entity.FileCacheEntity
import com.tgdrive.core.db.entity.PinnedSmartFolderEntity
import com.tgdrive.core.db.entity.ZipEntryEntity
import com.tgdrive.core.download.DownloadItem
import com.tgdrive.core.download.DownloadManager
import com.tgdrive.core.download.DownloadStatus
import com.tgdrive.core.download.MediaThumbnailCache
import com.tgdrive.core.download.OfflinePinStore
import com.tgdrive.core.download.PassVaultPassphraseHelper
import com.tgdrive.core.download.UploadManager
import com.tgdrive.core.download.ai.MediaAiIndexWorker
import com.tgdrive.core.download.ai.MediaAiIndexer
import com.tgdrive.core.download.index.ZipIndexService
import com.tgdrive.core.security.BackupCrypto
import com.tgdrive.core.telegram.TelegramClient
import com.tgdrive.feature.browser.search.SearchConcepts
import com.tgdrive.feature.browser.search.SearchFilterCriteria
import com.tgdrive.feature.browser.search.SearchScopeFilter
import com.tgdrive.feature.browser.search.SearchSortOrder
import com.tgdrive.feature.browser.search.SmartSearchEngine
import com.tgdrive.feature.browser.search.SmartSearchHit
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import javax.inject.Inject

private val FTS_TOKEN_REGEX = Regex("""[\p{L}\p{N}]+""")

internal fun buildFtsPrefixQuery(raw: String): String? {
    val tokens = FTS_TOKEN_REGEX.findAll(raw)
        .map { "${it.value}*" }
        .toList()
    return if (tokens.isEmpty()) null else tokens.joinToString(" ")
}

@Immutable
sealed class GlobalSearchUiState {
    data object Idle : GlobalSearchUiState()
    data object Searching : GlobalSearchUiState()
    data class Results(val hits: List<SmartSearchHit>) : GlobalSearchUiState()
    data class Error(val message: String) : GlobalSearchUiState()
}

data class ZipIndexingProgress(
    val running: Boolean = false,
    val unindexedCount: Int = 0,
    val done: Int = 0,
    val total: Int = 0,
)

data class AiIndexingProgress(
    val running: Boolean = false,
    val unindexedCount: Int = 0,
    val done: Int = 0,
    val total: Int = 0,
)

@HiltViewModel
class GlobalSearchViewModel
    @Inject
    constructor(
        private val telegramClient: TelegramClient,
        private val folderDao: FolderDao,
        private val fileCacheDao: FileCacheDao,
        private val faceClusterDao: FaceClusterDao,
        private val zipEntryDao: ZipEntryDao,
        private val trashEntryDao: TrashEntryDao,
        private val pinnedSmartFolderDao: PinnedSmartFolderDao,
        private val zipIndexService: ZipIndexService,
        private val mediaAiIndexer: MediaAiIndexer,
        private val downloadManager: DownloadManager,
        private val offlinePinStore: OfflinePinStore,
        private val uploadManager: UploadManager,
        private val backupCrypto: BackupCrypto,
        private val audioPlayerController: AudioPlayerController,
        private val mediaThumbnailCache: MediaThumbnailCache,
        private val quickFileActions: QuickFileActions,
        private val preferences: AppPreferences,
        private val dispatchers: DispatchersProvider,
        @ApplicationContext private val appContext: Context,
    ) : ViewModel() {

        private val _state = MutableStateFlow<GlobalSearchUiState>(GlobalSearchUiState.Idle)
        val state: StateFlow<GlobalSearchUiState> = _state.asStateFlow()

        private val _query = MutableStateFlow("")
        val query: StateFlow<String> = _query.asStateFlow()

        private val _scope = MutableStateFlow(SearchScopeFilter.ALL)
        val scopeFilter: StateFlow<SearchScopeFilter> = _scope.asStateFlow()

        private val _filterCriteria = MutableStateFlow(SearchFilterCriteria())
        val filterCriteria: StateFlow<SearchFilterCriteria> = _filterCriteria.asStateFlow()

        private val _recentQueries = MutableStateFlow<List<String>>(emptyList())
        val recentQueries: StateFlow<List<String>> = _recentQueries.asStateFlow()

        private val _folderNames = MutableStateFlow<Map<Long, String>>(emptyMap())
        val folderNames: StateFlow<Map<Long, String>> = _folderNames.asStateFlow()

        private val _zipIndexing = MutableStateFlow(ZipIndexingProgress())
        val zipIndexing: StateFlow<ZipIndexingProgress> = _zipIndexing.asStateFlow()

        private val _aiIndexing = MutableStateFlow(AiIndexingProgress())
        val aiIndexing: StateFlow<AiIndexingProgress> = _aiIndexing.asStateFlow()

        private val _hasSavedBackupPassphrase = MutableStateFlow(false)
        val hasSavedBackupPassphrase: StateFlow<Boolean> = _hasSavedBackupPassphrase.asStateFlow()

        private val _passphraseFingerprint = MutableStateFlow<String?>(null)
        val passphraseFingerprint: StateFlow<String?> = _passphraseFingerprint.asStateFlow()

        private val _snackbar = MutableStateFlow<SnackbarEvent?>(null)
        val snackbar: StateFlow<SnackbarEvent?> = _snackbar.asStateFlow()
        private fun postSnackbar(message: String?) { _snackbar.value = message?.let(::SnackbarEvent) }

        private val decryptFlow = DecryptFlowCoordinator(
            scope = viewModelScope,
            ioDispatcher = dispatchers.io,
            downloadState = downloadManager.state,
            detectFormat = { file -> uploadManager.detectEncryptedFormat(file) },
            hasSavedPassphrase = { backupCrypto.hasVaultPassphrase() },
            decryptFile = { encryptedFile, originalDisplayName, passphrase, saveToDownloads, chatId, messageId ->
                uploadManager.decryptLocalFile(
                    encryptedFile = encryptedFile,
                    originalDisplayName = originalDisplayName,
                    passphrase = passphrase,
                    saveToDownloads = saveToDownloads,
                    chatId = chatId,
                    messageId = messageId,
                )
            },
            onSavedMessage = { msg -> postSnackbar(msg) },
            onMissingRemoteId = { postSnackbar("File has no remote ID") },
        )
        val decryptDialog: StateFlow<DecryptDialogState?> = decryptFlow.dialog
        val decryptedOpenEvent: StateFlow<DecryptedOpenEvent?> = decryptFlow.openEvent

        @Volatile private var systemChannelId: Long? = null
        @Volatile private var lockedFolderIds: Set<Long> = emptySet()
        @Volatile private var cachedFiles: List<FileCacheEntity> = emptyList()
        @Volatile private var cachedZipEntries: List<ZipEntryEntity> = emptyList()
        @Volatile private var cachedTrashedKeys: Set<Pair<Long, Long>> = emptySet()
        @Volatile private var snapshotTimestampMs: Long = 0L

        private var searchJob: Job? = null
        private var audioWaitJob: Job? = null
        private val snapshotMutex = kotlinx.coroutines.sync.Mutex()
        private val attemptedThumbKeys = java.util.concurrent.ConcurrentHashMap.newKeySet<Pair<Long, Long>>()

        init {
            viewModelScope.launch(dispatchers.io) {
                try {
                    val map = mutableMapOf<Long, String>()
                    folderDao.getAll().forEach { map[it.channelId] = it.title }
                    val myId = runCatching { telegramClient.myUserId() }.getOrDefault(0L)
                    if (myId != 0L) map[myId] = "Saved Messages"
                    _folderNames.value = map
                    _filterCriteria.update { it.copy(folderNames = map) }
                    systemChannelId = runCatching { telegramClient.getOrCreateSystemChannel() }.getOrNull()
                    _hasSavedBackupPassphrase.value = runCatching {
                        backupCrypto.hasVaultPassphrase()
                    }.getOrDefault(false)
                    _passphraseFingerprint.value = runCatching {
                        backupCrypto.passphraseFingerprint()
                    }.getOrNull()
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Throwable) {}
                refreshUnindexedCount()
                refreshUnindexedAiCount()
            }
            viewModelScope.launch(dispatchers.io) {
                preferences.data.collect { prefs ->
                    _recentQueries.value = prefs.recentSearches()
                    lockedFolderIds = prefs.lockedFolderIdsAsLong()
                }
            }
        }

        fun hasSavedPassphrase(): Boolean = backupCrypto.hasVaultPassphrase()

        fun pinCurrentSearchAsSmartFolder(title: String = _query.value) {
            val q = _query.value.trim()
            if (q.isEmpty()) return
            val label = title.trim().ifBlank { q }.take(40)
            viewModelScope.launch(dispatchers.io) {
                pinnedSmartFolderDao.upsert(
                    PinnedSmartFolderEntity(
                        id = java.util.UUID.randomUUID().toString(),
                        title = label,
                        query = q,
                        createdAtMs = System.currentTimeMillis(),
                    ),
                )
                postSnackbar("Pinned smart folder '$label'")
            }
        }

        @OptIn(ExperimentalCoilApi::class)
        fun saveVaultPassphrase(passphrase: String) {
            viewModelScope.launch(dispatchers.io) {
                if (PassVaultPassphraseHelper.savePassphraseLocally(passphrase, backupCrypto, mediaThumbnailCache)) {
                    _hasSavedBackupPassphrase.value = true
                    _passphraseFingerprint.value = backupCrypto.passphraseFingerprint()
                    runCatching { appContext.imageLoader.memoryCache?.clear() }
                    MediaAiIndexWorker.enqueueSoon(appContext)
                    refreshUnindexedAiCount()
                }
            }
        }

        private suspend fun refreshLocalSnapshot() = snapshotMutex.withLock {
            val trashedKeys = runCatching {
                trashEntryDao.getAll().mapTo(HashSet()) { it.chatId to it.messageId }
            }.getOrDefault(emptySet())
            cachedTrashedKeys = trashedKeys
            cachedFiles = runCatching { fileCacheDao.getAll() }
                .getOrDefault(emptyList())
                .filterNot { (it.chatId to it.messageId) in trashedKeys }
            cachedZipEntries = runCatching { zipEntryDao.getAll() }
                .getOrDefault(emptyList())
                .filterNot { (it.chatId to it.zipMessageId) in trashedKeys }
            val namedFaces = runCatching { faceClusterDao.getAll() }.getOrDefault(emptyList())
                .filter { it.clusterName.isNotBlank() && (it.chatId to it.messageId) !in trashedKeys }
            cachedFaceClustersByMedia = namedFaces
                .groupBy { it.chatId to it.messageId }
                .mapValues { (_, rows) -> rows.map { it.clusterName.trim() }.distinct() }
            snapshotTimestampMs = System.currentTimeMillis()
        }

        private var cachedFaceClustersByMedia: Map<Pair<Long, Long>, List<String>> = emptyMap()

        private suspend fun ensureFreshSnapshot() {
            val now = System.currentTimeMillis()
            if (snapshotTimestampMs == 0L || now - snapshotTimestampMs > 15_000L) {
                refreshLocalSnapshot()
            }
        }

        private suspend fun refreshUnindexedCount() {
            val sysId = systemChannelId
            val count = runCatching {
                zipIndexService.getUnindexedZips().count { it.chatId != sysId }
            }.getOrDefault(0)
            _zipIndexing.update { it.copy(unindexedCount = count) }
        }

        private suspend fun refreshUnindexedAiCount() {
            val excluded = systemChannelId?.let { setOf(it) } ?: emptySet()
            val count = runCatching { mediaAiIndexer.countUnindexed(excluded) }.getOrDefault(0)
            _aiIndexing.update { it.copy(unindexedCount = count) }
        }

        fun indexUncachedZips() {
            if (_zipIndexing.value.running) return
            viewModelScope.launch(dispatchers.io) {
                val targets = runCatching {
                    val sysId = systemChannelId
                    zipIndexService.getUnindexedZips().filter { it.chatId != sysId }
                }.getOrDefault(emptyList())
                if (targets.isEmpty()) {
                    _zipIndexing.value = ZipIndexingProgress(running = false, unindexedCount = 0)
                    return@launch
                }
                _zipIndexing.value = ZipIndexingProgress(
                    running = true,
                    unindexedCount = targets.size,
                    done = 0,
                    total = targets.size,
                )
                try {
                    targets.forEachIndexed { idx, zip ->
                        zipIndexService.peekRemoteZip(zip)
                        _zipIndexing.value = ZipIndexingProgress(
                            running = true,
                            unindexedCount = (targets.size - idx - 1).coerceAtLeast(0),
                            done = idx + 1,
                            total = targets.size,
                        )
                    }
                } finally {
                    _zipIndexing.value = ZipIndexingProgress(running = false, unindexedCount = 0)
                    refreshLocalSnapshot()
                    refreshUnindexedCount()
                    if (_query.value.isNotBlank() || _scope.value != SearchScopeFilter.ALL || _filterCriteria.value.hasUiFilters) {
                        search(_query.value, immediate = true)
                    }
                }
            }
        }

        fun indexMediaAi() {
            if (_aiIndexing.value.running) return
            viewModelScope.launch(dispatchers.io) {
                val excluded = systemChannelId?.let { setOf(it) } ?: emptySet()
                val pending = runCatching { mediaAiIndexer.countUnindexed(excluded) }.getOrDefault(0)
                if (pending == 0) {
                    _aiIndexing.value = AiIndexingProgress(running = false, unindexedCount = 0)
                    return@launch
                }
                _aiIndexing.value = AiIndexingProgress(running = true, unindexedCount = pending, done = 0, total = pending.coerceAtMost(50))
                try {
                    runCatching { mediaAiIndexer.scanLocalExifLocations(excluded) }
                    mediaAiIndexer.indexUnindexedBatch(
                        excludedChatIds = excluded,
                        maxCount = 50,
                    ) { done, total ->
                        _aiIndexing.value = AiIndexingProgress(
                            running = true,
                            unindexedCount = (pending - done).coerceAtLeast(0),
                            done = done,
                            total = total,
                        )
                    }
                } finally {
                    _aiIndexing.value = AiIndexingProgress(running = false, unindexedCount = 0)
                    refreshLocalSnapshot()
                    refreshUnindexedAiCount()
                    if (_query.value.isNotBlank() || _scope.value != SearchScopeFilter.ALL || _filterCriteria.value.hasUiFilters) {
                        search(_query.value, immediate = true)
                    }
                }
            }
        }

        fun setScope(filter: SearchScopeFilter) {
            _scope.value = filter
            search(_query.value, immediate = true)
        }

        fun setFolderFilter(chatId: Long?) {
            _filterCriteria.update { it.copy(folderChatId = chatId) }
            search(_query.value, immediate = true)
        }

        fun setSortOrder(order: SearchSortOrder) {
            _filterCriteria.update { it.copy(sortOrder = order) }
            search(_query.value, immediate = true)
        }

        fun setMinSizePreset(minSizeBytes: Long?) {
            _filterCriteria.update { it.copy(minSizeBytes = minSizeBytes) }
            search(_query.value, immediate = true)
        }

        fun setAfterDatePreset(afterEpochMs: Long?) {
            _filterCriteria.update { it.copy(afterEpochMs = afterEpochMs) }
            search(_query.value, immediate = true)
        }

        fun clearAdvancedFilters() {
            _filterCriteria.update {
                SearchFilterCriteria(folderNames = it.folderNames)
            }
            search(_query.value, immediate = true)
        }

        fun removeRecentSearch(query: String) {
            viewModelScope.launch(dispatchers.io) {
                preferences.update { it.withoutRecentSearch(query) }
            }
        }

        fun clearRecentSearches() {
            viewModelScope.launch(dispatchers.io) {
                preferences.update { it.clearRecentSearches() }
            }
        }

        private fun persistRecentIfNonBlank(q: String) {
            val cleaned = q.trim()
            if (cleaned.isEmpty()) return
            viewModelScope.launch(dispatchers.io) {
                runCatching { preferences.update { it.withRecentSearch(cleaned) } }
            }
        }

        fun search(query: String, immediate: Boolean = false) {
            _query.value = query
            searchJob?.cancel()
            val activeScope = _scope.value
            val activeCriteria = _filterCriteria.value
            val parsed = SmartSearchEngine.parseQuery(
                rawQuery = query,
                knownFolderNames = activeCriteria.folderNames.values,
            )
            if (query.isBlank() && activeScope == SearchScopeFilter.ALL && !activeCriteria.hasUiFilters) {
                _state.value = GlobalSearchUiState.Idle
                return
            }
            searchJob = viewModelScope.launch(dispatchers.io) {
                if (!immediate) delay(220L)
                val trimmed = query.trim()
                val excludedIds = (systemChannelId?.let { setOf(it) } ?: emptySet()) + lockedFolderIds
                val queryTokens = SmartSearchEngine.tokenize(parsed.textQuery)
                val hasConceptExpansion = queryTokens.any { SearchConcepts.expandConcepts(it).isNotEmpty() }
                val knownPeopleNames = cachedFaceClustersByMedia.values.flatten().map { it.lowercase() }.toSet()
                val mentionsKnownPerson = queryTokens.any { tok -> knownPeopleNames.any { it.contains(tok) } }
                val canTryFts = parsed.textQuery.isNotBlank() &&
                    !parsed.hasOperators &&
                    !parsed.hasNaturalIntents &&
                    !hasConceptExpansion &&
                    !mentionsKnownPerson &&
                    activeScope == SearchScopeFilter.ALL &&
                    !activeCriteria.hasUiFilters

                val ftsQuery = if (canTryFts) buildFtsPrefixQuery(parsed.textQuery) else null
                var ftsZips: List<ZipEntryEntity>? = null
                val ftsHits = if (ftsQuery != null) {
                    val trashed = runCatching {
                        trashEntryDao.getAll().mapTo(HashSet()) { it.chatId to it.messageId }
                    }.getOrDefault(emptySet())
                    cachedTrashedKeys = trashed
                    val fileMatches = runCatching { fileCacheDao.searchFts(ftsQuery, limit = 500) }
                        .getOrNull()
                        ?.filterNot { (it.chatId to it.messageId) in trashed }
                    if (fileMatches != null && fileMatches.isNotEmpty()) {
                        ftsZips = runCatching { zipEntryDao.searchFts(ftsQuery, limit = 500) }
                            .getOrNull()
                            ?.filterNot { (it.chatId to it.zipMessageId) in trashed }
                            ?: emptyList()
                        fileMatches
                    } else {
                        null
                    }
                } else {
                    null
                }

                if (ftsHits == null) {
                    ensureFreshSnapshot()
                }
                val localFiles = ftsHits ?: cachedFiles
                val localZips = ftsZips ?: cachedZipEntries
                val trashedKeys = cachedTrashedKeys

                val effectiveCriteria = activeCriteria.copy(faceClustersByMedia = cachedFaceClustersByMedia)
                val localHits = SmartSearchEngine.search(
                    query = trimmed,
                    files = localFiles,
                    zipEntries = localZips,
                    scope = activeScope,
                    excludedChatIds = excludedIds,
                    criteria = effectiveCriteria,
                )

                val remoteText = parsed.textQuery
                if (localHits.isNotEmpty() || remoteText.length < 2) {
                    _state.value = GlobalSearchUiState.Results(localHits)
                    warmSearchThumbnails(localHits)
                } else {
                    _state.value = GlobalSearchUiState.Searching
                }

                if (trimmed.isNotEmpty() && immediate) {
                    runCatching { preferences.update { it.withRecentSearch(trimmed) } }
                }

                if (remoteText.length >= 2 && activeScope != SearchScopeFilter.IN_ZIPS) {
                    try {
                        val remoteMsgs = telegramClient.searchMessagesGlobal(remoteText, limit = 50)
                            .filterNot { it.chatId in excludedIds || (it.chatId to it.id) in trashedKeys }
                        val existingKeys = localFiles.mapTo(HashSet()) { it.chatId to it.messageId }
                        val remoteAsEntities = remoteMsgs
                            .filterNot { (it.chatId to it.id) in existingKeys }
                            .map { msg ->
                                FileCacheEntity(
                                    messageId = msg.id,
                                    chatId = msg.chatId,
                                    fileName = msg.fileName,
                                    fileSize = msg.fileSize,
                                    mimeType = msg.mimeType,
                                    thumbnailPath = msg.thumbnailPath,
                                    remoteId = msg.fileRemoteId,
                                    date = msg.date,
                                )
                            }
                        if (remoteAsEntities.isNotEmpty()) {
                            val mergedHits = SmartSearchEngine.search(
                                query = trimmed,
                                files = localFiles + remoteAsEntities,
                                zipEntries = localZips,
                                scope = activeScope,
                                excludedChatIds = excludedIds,
                                criteria = effectiveCriteria,
                            )
                            _state.value = GlobalSearchUiState.Results(mergedHits)
                            warmSearchThumbnails(mergedHits)
                        } else if (_state.value is GlobalSearchUiState.Searching) {
                            _state.value = GlobalSearchUiState.Results(localHits)
                        }
                    } catch (e: CancellationException) {
                        throw e
                    } catch (t: Throwable) {
                        Log.w("GlobalSearchVM: remote search failed", t)
                        if (_state.value is GlobalSearchUiState.Searching) {
                            _state.value = GlobalSearchUiState.Results(localHits)
                        }
                    }
                }
            }
        }

        private fun warmSearchThumbnails(hits: List<SmartSearchHit>) {
            if (attemptedThumbKeys.size > 2_000) {
                attemptedThumbKeys.clear()
            }
            val candidates = hits
                .filterIsInstance<SmartSearchHit.CloudFileHit>()
                .map { it.entity }
                .filter { mediaThumbnailCache.needsThumbnailUpgrade(it.thumbnailPath) }
                .filter { attemptedThumbKeys.add(it.chatId to it.messageId) }
                .take(20)
            for (entity in candidates) {
                viewModelScope.launch(dispatchers.io) {
                    try {
                        val path = mediaThumbnailCache.ensureThumbnail(entity) ?: return@launch
                        val cur = _state.value as? GlobalSearchUiState.Results ?: return@launch
                        _state.value = GlobalSearchUiState.Results(
                            cur.hits.map { hit ->
                                if (hit is SmartSearchHit.CloudFileHit &&
                                    hit.entity.chatId == entity.chatId &&
                                    hit.entity.messageId == entity.messageId
                                ) {
                                    hit.copy(entity = hit.entity.copy(thumbnailPath = path))
                                } else {
                                    hit
                                }
                            },
                        )
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Throwable) {}
                }
            }
        }

        private fun resolveLocalPath(file: FileCacheEntity): String? =
            com.tgdrive.core.download.LocalFileResolver.resolve(
                offlinePinStore = offlinePinStore,
                downloadManager = downloadManager,
                chatId = file.chatId,
                messageId = file.messageId,
            )

        fun openCloudFile(
            file: FileCacheEntity,
            folderTitle: String,
            onOpenVideo: (Long, Long) -> Unit,
            onOpenImage: (Long, Long) -> Unit,
            onOpenPdf: (Long, Long) -> Unit,
            onOpenZip: (Long, Long) -> Unit,
            onOpenText: (Long, Long) -> Unit,
            onOpenHtml: (Long, Long) -> Unit = { _, _ -> },
            onOpenFolder: (Long, String) -> Unit,
        ) {
            persistRecentIfNonBlank(_query.value)
            viewModelScope.launch(dispatchers.io) {
                runCatching { fileCacheDao.updateLastAccessed(file.chatId, file.messageId, System.currentTimeMillis()) }
            }

            if (BackupCrypto.isEncryptedFileName(file.fileName)) {
                val logicalPlain = BackupCrypto.stripEncryptedExtension(file.fileName)
                if (isHtmlFile(null, logicalPlain) && backupCrypto.hasVaultPassphrase()) {
                    onOpenHtml(file.chatId, file.messageId)
                } else {
                    startDecryptFlow(file)
                }
                return
            }

            val localPath = resolveLocalPath(file)
            fun enqueueIfNeeded() {
                if (localPath == null && file.remoteId.isNotEmpty()) {
                    downloadManager.enqueue(
                        DownloadItem(
                            id = file.messageId,
                            chatId = file.chatId,
                            remoteId = file.remoteId,
                            fileName = file.fileName,
                            totalBytes = file.fileSize,
                        ),
                    )
                }
            }

            val bucket = classifyFile(file.mimeType, file.fileName)
            when {
                bucket == FileBucket.ARCHIVES && file.fileName.lowercase().endsWith(".zip") -> {
                    onOpenZip(file.chatId, file.messageId)
                }
                bucket == FileBucket.VIDEOS -> onOpenVideo(file.chatId, file.messageId)
                bucket == FileBucket.IMAGES -> {
                    enqueueIfNeeded()
                    onOpenImage(file.chatId, file.messageId)
                }
                bucket == FileBucket.AUDIO -> downloadAndPlayAudio(file, localPath)
                bucket == FileBucket.PDF -> {
                    enqueueIfNeeded()
                    onOpenPdf(file.chatId, file.messageId)
                }
                isHtmlFile(file.mimeType, file.fileName) -> {
                    onOpenHtml(file.chatId, file.messageId)
                }
                isTextPreviewable(file.mimeType, file.fileName) -> {
                    enqueueIfNeeded()
                    onOpenText(file.chatId, file.messageId)
                }
                else -> onOpenFolder(file.chatId, folderTitle)
            }
        }

        fun onZipMemberClicked() {
            persistRecentIfNonBlank(_query.value)
        }

        private fun downloadAndPlayAudio(item: FileCacheEntity, existingLocalPath: String?) {
            if (existingLocalPath != null) {
                audioPlayerController.playAudio(existingLocalPath, item.fileName)
                return
            }
            if (item.remoteId.isEmpty()) {
                postSnackbar("File has no remote ID")
                return
            }
            downloadManager.enqueue(
                DownloadItem(
                    id = item.messageId,
                    chatId = item.chatId,
                    remoteId = item.remoteId,
                    fileName = item.fileName,
                    totalBytes = item.fileSize,
                ),
            )
            audioWaitJob?.cancel()
            audioWaitJob = viewModelScope.launch(dispatchers.io) {
                val terminal = downloadManager.state
                    .map { st ->
                        st.items.find { it.id == item.messageId && (it.chatId == 0L || it.chatId == item.chatId) }
                    }
                    .first { dl ->
                        dl == null ||
                            dl.status == DownloadStatus.DONE ||
                            dl.status == DownloadStatus.FAILED ||
                            dl.status == DownloadStatus.PAUSED ||
                            dl.status == DownloadStatus.CANCELLED
                    }
                if (terminal?.status == DownloadStatus.DONE) {
                    val path = terminal.localPath
                    if (path != null && File(path).exists()) {
                        withContext(dispatchers.main) {
                            audioPlayerController.playAudio(path, item.fileName)
                        }
                    }
                } else if (terminal?.status == DownloadStatus.FAILED) {
                    postSnackbar(terminal.errorMessage ?: "Audio download failed")
                } else if (terminal?.status == DownloadStatus.PAUSED) {
                    postSnackbar(terminal.errorMessage ?: "Download paused (waiting for Wi-Fi)")
                }
            }
        }

        private fun startDecryptFlow(item: FileCacheEntity) {
            decryptFlow.start(
                item = item,
                resolveLocalFile = { resolveLocalPath(item)?.let(::File) },
                enqueueDownload = {
                    downloadManager.enqueue(
                        DownloadItem(
                            id = item.messageId,
                            chatId = item.chatId,
                            remoteId = item.remoteId,
                            fileName = item.fileName,
                            totalBytes = item.fileSize,
                        ),
                    )
                },
            )
        }

        fun decryptTarget(
            passphrase: String?,
            saveToDownloads: Boolean,
            saveToVault: Boolean = false,
        ) {
            decryptFlow.decrypt(
                passphrase = passphrase,
                saveToDownloads = saveToDownloads,
                onSuccess = if (saveToVault && passphrase != null && passphrase.length >= 8) {
                    { saveVaultPassphrase(passphrase) }
                } else {
                    null
                },
            )
        }

        fun dismissDecryptDialog() {
            decryptFlow.dismiss()
        }

        fun clearDecryptedOpenEvent() {
            decryptFlow.clearOpenEvent()
        }

        fun clearSnackbar() {
            _snackbar.value = null
        }

        fun showMessage(msg: String) {
            postSnackbar(msg)
        }

        fun isDownloaded(item: FileCacheEntity): Boolean = quickFileActions.isDownloaded(item)
        fun downloadFile(item: FileCacheEntity) { postSnackbar(quickFileActions.downloadFile(item)) }
        fun toggleStar(item: FileCacheEntity) { viewModelScope.launch { postSnackbar(quickFileActions.toggleStar(item)); retry() } }
        fun togglePinOffline(item: FileCacheEntity) { viewModelScope.launch { postSnackbar(quickFileActions.togglePinOffline(item)); retry() } }
        fun copyToDownloads(item: FileCacheEntity) { viewModelScope.launch { postSnackbar(quickFileActions.copyToDownloads(item)) } }
        fun sendCopy(item: FileCacheEntity, uiContext: Context) { viewModelScope.launch { quickFileActions.sendCopy(item, uiContext) { postSnackbar(it) } } }
        fun deleteFile(item: FileCacheEntity) { viewModelScope.launch { postSnackbar(quickFileActions.trashItem(item)); retry() } }
        fun saveNote(item: FileCacheEntity, note: String) { viewModelScope.launch { postSnackbar(quickFileActions.saveNote(item, note)); retry() } }
        fun setLocked(item: FileCacheEntity, locked: Boolean) { viewModelScope.launch { postSnackbar(quickFileActions.setLocked(item, locked)); retry() } }
        fun renameFile(item: FileCacheEntity, newName: String) { viewModelScope.launch { postSnackbar(quickFileActions.renameFile(item, newName)); retry() } }
        fun moveFileToFolder(
            item: FileCacheEntity,
            targetChatId: Long,
            targetVirtualPath: String = "",
        ) {
            viewModelScope.launch {
                postSnackbar(quickFileActions.moveItemToChat(item, targetChatId, targetVirtualPath))
                retry()
            }
        }
        fun copyFileToFolder(
            item: FileCacheEntity,
            targetChatId: Long,
            targetVirtualPath: String = "",
        ) {
            viewModelScope.launch {
                postSnackbar(quickFileActions.copyItemToChat(item, targetChatId, targetVirtualPath))
                retry()
            }
        }
        suspend fun loadSubfoldersForChat(chatId: Long): List<String> =
            quickFileActions.loadSubfoldersForChat(chatId)
        fun createSubfolderInChat(chatId: Long, fullVirtualPath: String) {
            quickFileActions.createSubfolderInChat(chatId, fullVirtualPath)
        }
        fun shareLink(item: FileCacheEntity) { viewModelScope.launch { postSnackbar(quickFileActions.shareLink(item)) } }
        fun startDecryptItem(item: FileCacheEntity) = startDecryptFlow(item)
        suspend fun listFoldersForMove(): List<com.tgdrive.core.telegram.TelegramFolder> =
            runCatching { telegramClient.listFolders() }.getOrDefault(emptyList())

        fun retry() {
            search(_query.value, immediate = true)
        }

        override fun onCleared() {
            super.onCleared()
            mediaThumbnailCache.clearDecryptedMemoryCache()
        }
    }
