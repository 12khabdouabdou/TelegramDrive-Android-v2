package com.tgdrive.feature.browser

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.compose.runtime.Immutable
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import coil.annotation.ExperimentalCoilApi
import coil.imageLoader
import com.tgdrive.core.audio.AudioPlayerController
import com.tgdrive.core.common.DispatchersProvider
import com.tgdrive.core.common.SnackbarEvent
import com.tgdrive.core.common.FileBucket
import com.tgdrive.core.common.FolderAccessRole
import com.tgdrive.core.common.Log
import com.tgdrive.core.common.classifyFile
import com.tgdrive.core.common.isHtmlFile
import com.tgdrive.core.common.isTextPreviewable
import com.tgdrive.core.datastore.AppPreferences
import com.tgdrive.core.datastore.FileSort
import com.tgdrive.core.datastore.FileViewMode
import com.tgdrive.core.db.dao.FileCacheDao
import com.tgdrive.core.db.dao.FolderDao
import com.tgdrive.core.db.dao.TrashEntryDao
import com.tgdrive.core.db.entity.FileCacheEntity
import com.tgdrive.core.db.entity.TrashEntryEntity
import com.tgdrive.core.download.BatchExportDraft
import com.tgdrive.core.download.BatchExportManager
import com.tgdrive.core.download.BatchExportRequest
import com.tgdrive.core.download.DownloadItem
import com.tgdrive.core.download.DownloadManager
import com.tgdrive.core.download.DownloadStatus
import com.tgdrive.core.download.ExportDestination
import com.tgdrive.core.download.MediaThumbnailCache
import com.tgdrive.core.download.OfflinePinStore
import com.tgdrive.core.download.PassVaultCloudVerifier
import com.tgdrive.core.download.PassVaultPassphraseHelper
import com.tgdrive.core.download.UploadManager
import com.tgdrive.core.download.ai.MediaAiIndexWorker
import com.tgdrive.core.download.ai.MediaAiIndexer
import com.tgdrive.core.download.sync.CloudSyncManager
import com.tgdrive.core.security.AccessLockManager
import com.tgdrive.core.security.BackupCrypto
import com.tgdrive.core.security.BiometricHelper
import com.tgdrive.core.telegram.TelegramFolder
import com.tgdrive.feature.browser.search.SearchFilterCriteria
import com.tgdrive.feature.browser.search.SmartSearchEngine
import com.tgdrive.feature.browser.search.SmartSearchHit
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import javax.inject.Inject

data class VaultExternalOpenEvent(
    val id: Long,
    val file: File,
    val mimeType: String,
)

@Immutable
data class VaultUiState(
    val items: List<FileCacheEntity> = emptyList(),
    val filteredItems: List<FileCacheEntity> = emptyList(),
    val searchQuery: String = "",
    val interpretedChips: List<String> = emptyList(),
    val matchHints: Map<Pair<Long, Long>, String> = emptyMap(),
    val unindexedAiCount: Int = 0,
    val aiIndexingProgress: Pair<Int, Int>? = null,
    val selectedIds: Set<Pair<Long, Long>> = emptySet(),
    val biometricRequired: Boolean = false,
    val isUnlocked: Boolean = false,
    val ready: Boolean = false,
    val passphraseFingerprint: String? = null,
    val decryptDialog: DecryptDialogState? = null,
    val hasVaultPassphrase: Boolean = false,
    val hasCloudVerifier: Boolean = false,
    val passphraseBusy: Boolean = false,
    val batchProgress: Pair<Int, Int>? = null,
    val vaultAccessLockEnabled: Boolean = false,
    val hasAccessPassword: Boolean = false,
    val canUseBiometricLock: Boolean = false,
    val accessLockBiometricEnabled: Boolean = true,
    val biometricAvailable: Boolean = false,
    val error: String? = null,
    val thumbRefreshNonce: Int = 0,
    val thumbReadyVersions: Map<Pair<Long, Long>, Int> = emptyMap(),
    val fileSort: FileSort = FileSort.DATE_DESC,
    val viewMode: FileViewMode = FileViewMode.GRID,
)

enum class VaultPassphraseSaveStatus {
    SAVED,
    CLOUD_MISMATCH,
}

@HiltViewModel
class VaultViewModel @Inject constructor(
    private val fileCacheDao: FileCacheDao,
    private val folderDao: FolderDao,
    private val trashEntryDao: TrashEntryDao,
    private val preferences: AppPreferences,
    private val biometricHelper: BiometricHelper,
    private val accessLockManager: AccessLockManager,
    private val mediaThumbnailCache: MediaThumbnailCache,
    val downloadManager: DownloadManager,
    private val offlinePinStore: OfflinePinStore,
    private val uploadManager: UploadManager,
    private val backupCrypto: BackupCrypto,
    private val passVaultCloudVerifier: PassVaultCloudVerifier,
    private val cloudSyncManager: CloudSyncManager,
    private val mediaAiIndexer: MediaAiIndexer,
    private val audioPlayerController: AudioPlayerController,
    private val quickFileActions: QuickFileActions,
    val batchExportManager: BatchExportManager,
    private val dispatchers: DispatchersProvider,
    @ApplicationContext private val appContext: Context,
) : ViewModel() {

    private val _selected = MutableStateFlow<Set<Pair<Long, Long>>>(emptySet())
    private val _biometricRequired = MutableStateFlow(false)
    private val _isUnlocked = MutableStateFlow(false)
    private val _ready = MutableStateFlow(false)
    private val _passphraseFingerprint = MutableStateFlow<String?>(null)
    private val _hasVaultPassphrase = MutableStateFlow(false)
    private val _hasCloudVerifier = MutableStateFlow(false)
    private val _passphraseBusy = MutableStateFlow(false)
    private val _batchProgress = MutableStateFlow<Pair<Int, Int>?>(null)
    private val _searchQuery = MutableStateFlow("")
    private val _unindexedAiCount = MutableStateFlow(0)
    private val _aiIndexingProgress = MutableStateFlow<Pair<Int, Int>?>(null)
    private val _lockConfigVersion = MutableStateFlow(0)
    private val _thumbRefreshNonce = MutableStateFlow(0)
    private val _thumbReadyVersions = MutableStateFlow<Map<Pair<Long, Long>, Int>>(emptyMap())
    private val _error = MutableStateFlow<String?>(null)
    private val _snackbar = MutableStateFlow<SnackbarEvent?>(null)
    val snackbar: StateFlow<SnackbarEvent?> = _snackbar.asStateFlow()
        private fun postSnackbar(message: String?) { _snackbar.value = message?.let(::SnackbarEvent) }
    val searchQuery: StateFlow<String> = _searchQuery.asStateFlow()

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
        onMissingRemoteId = { msg -> _error.value = msg },
    )
    val decryptedOpenEvent: StateFlow<DecryptedOpenEvent?> = decryptFlow.openEvent

    private val _externalOpenEvent = MutableStateFlow<VaultExternalOpenEvent?>(null)
    val externalOpenEvent: StateFlow<VaultExternalOpenEvent?> = _externalOpenEvent.asStateFlow()

    private var initialLockEvaluated = false

    private data class VaultAiSearchState(
        val searchQuery: String,
        val unindexedAiCount: Int,
        val aiIndexingProgress: Pair<Int, Int>?,
        val passphraseFingerprint: String?,
        val thumbRefreshNonce: Int,
        val thumbReadyVersions: Map<Pair<Long, Long>, Int>,
        val folderNames: Map<Long, String>,
    )

    private data class VaultLockMeta(
        val vaultAccessLockEnabled: Boolean,
        val hasAccessPassword: Boolean,
        val canUseBiometric: Boolean,
        val accessLockBiometricEnabled: Boolean,
        val biometricAvailable: Boolean,
        val fileSort: FileSort,
        val viewMode: FileViewMode,
    )

    private val lockMetaFlow = combine(preferences.data, _lockConfigVersion) { prefs, _ ->
        val bioAvail = biometricHelper.availability() == BiometricHelper.Availability.AVAILABLE
        val hasPass = accessLockManager.hasPassword()
        VaultLockMeta(
            vaultAccessLockEnabled = prefs.vaultAccessLockEnabled,
            hasAccessPassword = hasPass,
            canUseBiometric = bioAvail && (prefs.biometricLockEnabled || (prefs.vaultAccessLockEnabled && prefs.accessLockBiometricEnabled)),
            accessLockBiometricEnabled = prefs.accessLockBiometricEnabled,
            biometricAvailable = bioAvail,
            fileSort = prefs.fileSort,
            viewMode = prefs.fileViewMode,
        )
    }

    @OptIn(FlowPreview::class)
    val state: StateFlow<VaultUiState> = combine(
        combine(
            fileCacheDao.observeEncryptedVaultFiles(),
            _selected,
            _biometricRequired,
            _isUnlocked,
            _ready,
        ) { items, selected, bioReq, unlocked, ready ->
            listOf(items, selected, bioReq, unlocked, ready)
        },
        combine(
            decryptFlow.dialog,
            _batchProgress,
            _error,
            combine(_hasVaultPassphrase, _hasCloudVerifier, _passphraseBusy) { hasPass, hasVer, busy ->
                Triple(hasPass, hasVer, busy)
            },
            lockMetaFlow,
        ) { dialog, batch, err, passTuple, lockMeta ->
            listOf(dialog, batch, err, passTuple, lockMeta)
        },
        combine(
            _searchQuery
                .debounce { if (it.isBlank()) 0L else 120L }
                .distinctUntilChanged(),
            _unindexedAiCount,
            _aiIndexingProgress,
            combine(_passphraseFingerprint, _thumbRefreshNonce, _thumbReadyVersions) { fp, nonce, versions ->
                Triple(fp, nonce, versions)
            },
            folderDao.observeAll(),
        ) { sq, unindexed, aiProg, thumbTuple, folders ->
            val folderNames = folders.associate { it.channelId to it.title }
            VaultAiSearchState(
                searchQuery = sq,
                unindexedAiCount = unindexed,
                aiIndexingProgress = aiProg,
                passphraseFingerprint = thumbTuple.first,
                thumbRefreshNonce = thumbTuple.second,
                thumbReadyVersions = thumbTuple.third,
                folderNames = folderNames,
            )
        },
    ) { core, aux, aiSearch ->
        @Suppress("UNCHECKED_CAST")
        val items = core[0] as List<FileCacheEntity>
        @Suppress("UNCHECKED_CAST")
        val selected = core[1] as Set<Pair<Long, Long>>
        val bioReq = core[2] as Boolean
        val unlocked = core[3] as Boolean
        val ready = core[4] as Boolean

        val dialog = aux[0] as DecryptDialogState?
        @Suppress("UNCHECKED_CAST")
        val batch = aux[1] as Pair<Int, Int>?
        val err = aux[2] as String?
        @Suppress("UNCHECKED_CAST")
        val passTuple = aux[3] as Triple<Boolean, Boolean, Boolean>
        val lockMeta = aux[4] as VaultLockMeta

        val q = aiSearch.searchQuery
        val parsedQuery = if (q.isBlank()) {
            null
        } else {
            SmartSearchEngine.parseQuery(q, knownFolderNames = aiSearch.folderNames.values)
        }
        val criteria = SearchFilterCriteria(folderNames = aiSearch.folderNames)
        val searchHits = if (q.isBlank()) {
            null
        } else {
            SmartSearchEngine.search(
                query = q,
                files = items,
                zipEntries = emptyList(),
                criteria = criteria,
                includeLocked = true,
            ).filterIsInstance<SmartSearchHit.CloudFileHit>()
        }
        val sortedItems = when (lockMeta.fileSort) {
            FileSort.DATE_DESC -> items.sortedByDescending { it.date }
            FileSort.DATE_ASC -> items.sortedBy { it.date }
            FileSort.NAME_ASC -> items.sortedBy { BackupCrypto.stripEncryptedExtension(it.fileName).lowercase() }
            FileSort.NAME_DESC -> items.sortedByDescending {
                BackupCrypto.stripEncryptedExtension(it.fileName).lowercase()
            }
            FileSort.SIZE_DESC -> items.sortedByDescending { it.fileSize }
            FileSort.SIZE_ASC -> items.sortedBy { it.fileSize }
        }
        val filtered = searchHits?.map { it.entity } ?: sortedItems
        val hints = searchHits
            ?.mapNotNull { hit -> hit.matchHint?.let { (hit.entity.chatId to hit.entity.messageId) to it } }
            ?.toMap()
            ?: emptyMap()

        VaultUiState(
            items = items,
            filteredItems = filtered,
            searchQuery = q,
            interpretedChips = parsedQuery?.interpretedChips ?: emptyList(),
            matchHints = hints,
            unindexedAiCount = aiSearch.unindexedAiCount,
            aiIndexingProgress = aiSearch.aiIndexingProgress,
            selectedIds = selected,
            biometricRequired = bioReq,
            isUnlocked = unlocked,
            ready = ready,
            passphraseFingerprint = if (unlocked) aiSearch.passphraseFingerprint else null,
            decryptDialog = dialog,
            hasVaultPassphrase = passTuple.first,
            hasCloudVerifier = passTuple.second,
            passphraseBusy = passTuple.third,
            batchProgress = batch,
            vaultAccessLockEnabled = lockMeta.vaultAccessLockEnabled,
            hasAccessPassword = lockMeta.hasAccessPassword,
            canUseBiometricLock = lockMeta.canUseBiometric,
            accessLockBiometricEnabled = lockMeta.accessLockBiometricEnabled,
            biometricAvailable = lockMeta.biometricAvailable,
            error = err,
            thumbRefreshNonce = aiSearch.thumbRefreshNonce,
            thumbReadyVersions = aiSearch.thumbReadyVersions,
            fileSort = lockMeta.fileSort,
            viewMode = lockMeta.viewMode,
        )
    }.flowOn(dispatchers.default)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), VaultUiState())

    init {
        viewModelScope.launch(dispatchers.io) {
            mediaThumbnailCache.thumbnailReady.collect { key ->
                _thumbReadyVersions.update { cur ->
                    cur + (key to ((cur[key] ?: 0) + 1))
                }
            }
        }
        viewModelScope.launch(dispatchers.io) {
            cloudSyncManager.cloudMetaVersion.drop(1).collect {
                _thumbRefreshNonce.value += 1
            }
        }
        viewModelScope.launch(dispatchers.io) {
            _hasVaultPassphrase.value = runCatching { backupCrypto.hasVaultPassphrase() }.getOrDefault(false)
            _passphraseFingerprint.value = runCatching { backupCrypto.passphraseFingerprint() }.getOrNull()
            _hasCloudVerifier.value = runCatching { passVaultCloudVerifier.hasCloudVerifier() }.getOrDefault(false)
            refreshUnindexedAiCount()
        }
        viewModelScope.launch(dispatchers.io) {
            combine(
                fileCacheDao.observeEncryptedVaultCount().distinctUntilChanged(),
                _isUnlocked,
                _hasVaultPassphrase,
            ) { _, unlocked, hasPass -> unlocked && hasPass }
                .distinctUntilChanged()
                .collect {
                    refreshUnindexedAiCount()
                }
        }
        viewModelScope.launch(dispatchers.io) {
            combine(preferences.data, _lockConfigVersion) { prefs, _ -> prefs }.collect { prefs ->
                val bioAvail = biometricHelper.availability() == BiometricHelper.Availability.AVAILABLE
                val hasPass = accessLockManager.hasPassword()
                val required = prefs.vaultAccessLockEnabled || prefs.biometricLockEnabled
                _biometricRequired.value = required
                if (!initialLockEvaluated) {
                    initialLockEvaluated = true
                    _isUnlocked.value = !required
                    _ready.value = true
                } else if (!required) {
                    _isUnlocked.value = true
                }
            }
        }
    }

    fun authenticate(
        activity: FragmentActivity,
        title: String,
        subtitle: String,
    ) {
        if (biometricHelper.availability() != BiometricHelper.Availability.AVAILABLE) {
            _error.value = appContext.getString(R.string.access_lock_biometric_unavailable_fallback)
            return
        }
        biometricHelper.authenticate(
            activity = activity,
            title = title,
            subtitle = subtitle,
            onSuccess = {
                _error.value = null
                _isUnlocked.value = true
            },
            onError = { msg -> _error.value = msg },
        )
    }

    fun unlockWithPassword(candidate: String) {
        viewModelScope.launch(dispatchers.default) {
            val ok = accessLockManager.verifyPassword(candidate)
            if (ok) {
                _error.value = null
                _isUnlocked.value = true
            } else {
                val remMs = accessLockManager.lockoutRemainingMs()
                _error.value = if (remMs > 0L) {
                    val secs = ((remMs + 999L) / 1000L).coerceAtLeast(1L)
                    appContext.getString(R.string.access_lock_locked_out, secs)
                } else {
                    appContext.getString(R.string.access_lock_wrong_password)
                }
            }
        }
    }

    fun configureVaultLock(
        enableVaultLock: Boolean,
        newPassword: String?,
        biometricEnabled: Boolean,
        removePassword: Boolean = false,
    ) {
        viewModelScope.launch(dispatchers.io) {
            if (removePassword) {
                accessLockManager.clearPassword()
            } else if (!newPassword.isNullOrBlank()) {
                accessLockManager.setPassword(newPassword)
            }
            preferences.update { prefs ->
                prefs.copy(
                    vaultAccessLockEnabled = enableVaultLock,
                    accessLockBiometricEnabled = biometricEnabled,
                )
            }
            _lockConfigVersion.value += 1
        }
    }

    @OptIn(ExperimentalCoilApi::class)
    fun lock() {
        _isUnlocked.value = false
        _selected.value = emptySet()
        mediaThumbnailCache.clearDecryptedMemoryCache()
        runCatching { appContext.imageLoader.memoryCache?.clear() }
    }

    fun toggleSelection(chatId: Long, messageId: Long) {
        val key = chatId to messageId
        _selected.update { cur -> if (key in cur) cur - key else cur + key }
    }

    fun selectAll() {
        val visible = state.value.filteredItems.mapTo(mutableSetOf()) { it.chatId to it.messageId }
        _selected.value = if (_selected.value.size == visible.size && visible.isNotEmpty()) emptySet() else visible
    }

    fun setSearchQuery(query: String) {
        _searchQuery.value = query
    }

    fun setSort(sort: FileSort) {
        viewModelScope.launch(dispatchers.io) {
            preferences.update { it.copy(fileSort = sort) }
        }
    }

    fun toggleViewMode() {
        viewModelScope.launch(dispatchers.io) {
            val next = if (state.value.viewMode == FileViewMode.GRID) FileViewMode.LIST else FileViewMode.GRID
            preferences.update { it.copy(fileViewMode = next) }
        }
    }

    fun isDownloaded(item: FileCacheEntity): Boolean = quickFileActions.isDownloaded(item)
    fun downloadFile(item: FileCacheEntity) { postSnackbar(quickFileActions.downloadFile(item)) }
    fun copyToDownloads(item: FileCacheEntity) {
        viewModelScope.launch { postSnackbar(quickFileActions.copyToDownloads(item)) }
    }
    fun sendCopy(item: FileCacheEntity, uiContext: Context) {
        viewModelScope.launch { quickFileActions.sendCopy(item, uiContext) { postSnackbar(it) } }
    }
    fun toggleStar(item: FileCacheEntity) {
        viewModelScope.launch { postSnackbar(quickFileActions.toggleStar(item)) }
    }
    fun togglePinOffline(item: FileCacheEntity) {
        viewModelScope.launch { postSnackbar(quickFileActions.togglePinOffline(item)) }
    }
    fun saveNote(item: FileCacheEntity, note: String) {
        viewModelScope.launch { postSnackbar(quickFileActions.saveNote(item, note)) }
    }
    fun renameFile(item: FileCacheEntity, newName: String) {
        viewModelScope.launch { postSnackbar(quickFileActions.renameFile(item, newName)) }
    }
    fun shareLink(item: FileCacheEntity) {
        viewModelScope.launch { postSnackbar(quickFileActions.shareLink(item)) }
    }
    fun setLocked(item: FileCacheEntity, locked: Boolean) {
        viewModelScope.launch { postSnackbar(quickFileActions.setLocked(item, locked)) }
    }
    fun deleteItem(item: FileCacheEntity) {
        viewModelScope.launch { postSnackbar(quickFileActions.trashItem(item)) }
    }
    fun moveFileToFolder(item: FileCacheEntity, targetChatId: Long, targetVirtualPath: String = "") {
        viewModelScope.launch {
            postSnackbar(quickFileActions.moveItemToChat(item, targetChatId, targetVirtualPath))
        }
    }
    fun copyFileToFolder(item: FileCacheEntity, targetChatId: Long, targetVirtualPath: String = "") {
        viewModelScope.launch {
            postSnackbar(quickFileActions.copyItemToChat(item, targetChatId, targetVirtualPath))
        }
    }
    suspend fun listFoldersForMove(): List<TelegramFolder> = quickFileActions.listFoldersForMove()
    suspend fun loadSubfoldersForChat(chatId: Long): List<String> = quickFileActions.loadSubfoldersForChat(chatId)
    fun createSubfolderInChat(chatId: Long, fullVirtualPath: String) =
        quickFileActions.createSubfolderInChat(chatId, fullVirtualPath)

    fun requestThumbnail(item: FileCacheEntity, force: Boolean = false) {
        if (!_isUnlocked.value || !backupCrypto.hasVaultPassphrase()) return
        val isEncrypted = item.isEncryptedVault ||
            BackupCrypto.isEncryptedFileName(item.fileName) ||
            item.thumbnailPath?.endsWith(MediaThumbnailCache.ENCRYPTED_THUMB_EXT, ignoreCase = true) == true
        if (!isEncrypted) return
        viewModelScope.launch(dispatchers.io) {
            mediaThumbnailCache.ensureEncryptedThumbnail(item, force = force)
        }
    }

    fun indexVaultAi() {
        if (_aiIndexingProgress.value != null || !backupCrypto.hasVaultPassphrase()) return
        viewModelScope.launch(dispatchers.io) {
            val pending = runCatching {
                mediaAiIndexer.countUnindexed(includeLocked = true, vaultOnly = true)
            }.getOrDefault(0)
            if (pending == 0) {
                _unindexedAiCount.value = 0
                return@launch
            }
            _aiIndexingProgress.value = 0 to pending.coerceAtMost(50)
            try {
                mediaAiIndexer.indexUnindexedBatch(
                    maxCount = 50,
                    includeLocked = true,
                    vaultOnly = true,
                ) { done, total ->
                    _aiIndexingProgress.value = done to total
                }
            } finally {
                _aiIndexingProgress.value = null
                refreshUnindexedAiCount()
            }
        }
    }

    private suspend fun refreshUnindexedAiCount() {
        val pending = if (backupCrypto.hasVaultPassphrase()) {
            runCatching { mediaAiIndexer.countUnindexed(includeLocked = true, vaultOnly = true) }.getOrDefault(0)
        } else {
            0
        }
        _unindexedAiCount.value = pending
    }

    fun clearSelection() {
        _selected.value = emptySet()
    }

    fun unhideSelected() {
        val selectedKeys = _selected.value
        val targets = state.value.items.filter { (it.chatId to it.messageId) in selectedKeys && it.isLocked }
        if (targets.isEmpty()) return
        viewModelScope.launch(dispatchers.io) {
            for (item in targets) {
                try {
                    fileCacheDao.setLocked(item.chatId, item.messageId, false)
                    cloudSyncManager.noteLockChanged(item.chatId, item.messageId, false)
                } catch (e: CancellationException) {
                    throw e
                } catch (t: Throwable) {
                    Log.w("VaultViewModel: failed to unhide ${item.chatId}/${item.messageId}", t)
                }
            }
            _selected.value = emptySet()
            postSnackbar(appContext.getString(R.string.vault_unhidden_count, targets.size))
        }
    }

    fun downloadSelected() {
        val selectedKeys = _selected.value
        val targets = state.value.items.filter {
            (it.chatId to it.messageId) in selectedKeys && it.remoteId.isNotBlank()
        }
        if (targets.isEmpty()) return
        targets.forEach(::enqueueDownload)
        _selected.value = emptySet()
        postSnackbar(appContext.getString(R.string.vault_download_enqueued_count, targets.size))
    }

    fun deleteSelected() {
        val selectedKeys = _selected.value
        val targets = state.value.items.filter { (it.chatId to it.messageId) in selectedKeys }
        if (targets.isEmpty()) return
        viewModelScope.launch(dispatchers.io) {
            val readOnlyChats = targets
                .map { it.chatId }
                .distinct()
                .filter { chatId ->
                    chatId != 0L && runCatching {
                        val folder = folderDao.getByChannelId(chatId)
                        folder != null && FolderAccessRole.fromRaw(folder.accessRole).isReadOnly
                    }.getOrDefault(false)
                }
                .toSet()
            val writable = targets.filterNot { it.chatId in readOnlyChats }
            if (writable.isEmpty()) return@launch
            val now = System.currentTimeMillis()
            val entries = writable.map { item ->
                TrashEntryEntity(
                    messageId = item.messageId,
                    chatId = item.chatId,
                    fileName = item.fileName,
                    fileSize = item.fileSize,
                    mimeType = item.mimeType,
                    thumbnailPath = item.thumbnailPath,
                    remoteId = item.remoteId,
                    originalDate = item.date,
                    isStarred = item.isStarred,
                    deletedAt = now,
                )
            }
            trashEntryDao.upsertAll(entries)
            for (item in writable) {
                fileCacheDao.deleteById(item.chatId, item.messageId)
            }
            writable.groupBy { it.chatId }.forEach { (chatId, chatItems) ->
                runCatching {
                    cloudSyncManager.onFilesDeleted(chatId, chatItems.map { it.messageId }, permanent = false)
                }
            }
            cloudSyncManager.schedulePushMetadata()
            _selected.value = emptySet()
            postSnackbar(appContext.getString(R.string.vault_deleted_count, entries.size))
        }
    }

    fun openUnlockedVaultItem(
        item: FileCacheEntity,
        onOpenZip: (Long, Long) -> Unit,
        onOpenVideo: (Long, Long) -> Unit,
        onOpenImage: (Long, Long) -> Unit,
        onOpenPdf: (Long, Long) -> Unit,
        onOpenText: (Long, Long) -> Unit,
        onOpenHtml: (Long, Long) -> Unit = { _, _ -> },
    ) {
        val bucket = classifyFile(item.mimeType, item.fileName)
        val isZipArchive = !BackupCrypto.isEncryptedFileName(item.fileName) &&
            bucket == FileBucket.ARCHIVES &&
            item.fileName.endsWith(".zip", ignoreCase = true)
        if (!isZipArchive && (item.isEncryptedVault || BackupCrypto.isEncryptedFileName(item.fileName))) {
            val logicalPlain = BackupCrypto.stripEncryptedExtension(item.fileName)
            if (isHtmlFile(null, logicalPlain) && backupCrypto.hasVaultPassphrase()) {
                onOpenHtml(item.chatId, item.messageId)
            } else {
                startDecryptFlow(item)
            }
            return
        }
        val local = getLocalPath(item.chatId, item.messageId)
        fun enqueueIfMissing() {
            if (local == null && item.remoteId.isNotEmpty()) {
                enqueueDownload(item)
            }
        }
        when {
            bucket == FileBucket.ARCHIVES && item.fileName.endsWith(".zip", ignoreCase = true) -> {
                onOpenZip(item.chatId, item.messageId)
            }
            bucket == FileBucket.VIDEOS -> onOpenVideo(item.chatId, item.messageId)
            bucket == FileBucket.IMAGES -> {
                enqueueIfMissing()
                onOpenImage(item.chatId, item.messageId)
            }
            bucket == FileBucket.PDF -> {
                enqueueIfMissing()
                onOpenPdf(item.chatId, item.messageId)
            }
            isHtmlFile(item.mimeType, item.fileName) -> {
                onOpenHtml(item.chatId, item.messageId)
            }
            isTextPreviewable(item.mimeType, item.fileName) -> {
                enqueueIfMissing()
                onOpenText(item.chatId, item.messageId)
            }
            bucket == FileBucket.AUDIO -> {
                if (local != null) {
                    audioPlayerController.playAudio(local, item.fileName)
                } else {
                    viewModelScope.launch(dispatchers.io) {
                        val downloaded = ensureLocalFile(item)
                        if (downloaded != null) {
                            withContext(dispatchers.main) {
                                audioPlayerController.playAudio(downloaded.absolutePath, item.fileName)
                            }
                        } else {
                            _error.value = "Failed to download audio"
                        }
                    }
                }
            }
            else -> {
                val mime = item.mimeType?.takeIf { it.isNotBlank() } ?: "application/octet-stream"
                if (local != null) {
                    _externalOpenEvent.value = VaultExternalOpenEvent(System.nanoTime(), File(local), mime)
                } else {
                    viewModelScope.launch(dispatchers.io) {
                        val downloaded = ensureLocalFile(item)
                        if (downloaded != null) {
                            _externalOpenEvent.value = VaultExternalOpenEvent(System.nanoTime(), downloaded, mime)
                        } else {
                            _error.value = "Failed to download file"
                        }
                    }
                }
            }
        }
    }

    fun clearExternalOpenEvent() {
        _externalOpenEvent.value = null
    }

    fun clearError() {
        _error.value = null
    }

    fun clearSnackbar() {
        _snackbar.value = null
    }

    fun clearDecryptedOpenEvent() {
        decryptFlow.clearOpenEvent()
    }

    fun getLocalPath(chatId: Long, messageId: Long): String? =
        com.tgdrive.core.download.LocalFileResolver.resolve(
            offlinePinStore = offlinePinStore,
            downloadManager = downloadManager,
            chatId = chatId,
            messageId = messageId,
        )

    @OptIn(ExperimentalCoilApi::class)
    fun saveVaultPassphraseQuietly(passphrase: String) {
        viewModelScope.launch(dispatchers.io) {
            if (PassVaultPassphraseHelper.savePassphraseLocally(passphrase, backupCrypto, mediaThumbnailCache)) {
                runCatching { appContext.imageLoader.memoryCache?.clear() }
                _hasVaultPassphrase.value = true
                _passphraseFingerprint.value = backupCrypto.passphraseFingerprint()
                _thumbRefreshNonce.value += 1
                MediaAiIndexWorker.enqueueSoon(appContext)
                refreshUnindexedAiCount()
            }
        }
    }

    @OptIn(ExperimentalCoilApi::class)
    suspend fun setAndVerifyVaultPassphrase(
        passphrase: String,
        forceReplace: Boolean = false,
    ): Result<VaultPassphraseSaveStatus> = withContext(dispatchers.io) {
        require(passphrase.trim().length >= PassVaultPassphraseHelper.MIN_PASSPHRASE_LENGTH) {
            "Passphrase must be at least 8 characters"
        }
        _passphraseBusy.value = true
        try {
            val res = PassVaultPassphraseHelper.saveVerifiedPassphrase(
                passphrase = passphrase,
                forceReplace = forceReplace,
                backupCrypto = backupCrypto,
                passVaultCloudVerifier = passVaultCloudVerifier,
                mediaThumbnailCache = mediaThumbnailCache,
            )
            when (res.outcome) {
                PassVaultPassphraseHelper.VerifiedSaveOutcome.CLOUD_MISMATCH -> {
                    _hasCloudVerifier.value = true
                    Result.success(VaultPassphraseSaveStatus.CLOUD_MISMATCH)
                }
                PassVaultPassphraseHelper.VerifiedSaveOutcome.INVALID_LENGTH ->
                    Result.failure(IllegalArgumentException("Passphrase must be at least 8 characters"))
                PassVaultPassphraseHelper.VerifiedSaveOutcome.SAVED -> {
                    runCatching { appContext.imageLoader.memoryCache?.clear() }
                    _hasVaultPassphrase.value = true
                    _passphraseFingerprint.value = backupCrypto.passphraseFingerprint()
                    _thumbRefreshNonce.value += 1
                    if (res.hasCloudVerifier) {
                        _hasCloudVerifier.value = true
                    }
                    MediaAiIndexWorker.enqueueSoon(appContext)
                    refreshUnindexedAiCount()
                    Result.success(VaultPassphraseSaveStatus.SAVED)
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (t: Throwable) {
            Result.failure(t)
        } finally {
            _passphraseBusy.value = false
        }
    }

    fun startDecryptFlow(item: FileCacheEntity) {
        decryptFlow.start(
            item = item,
            resolveLocalFile = { getLocalPath(item.chatId, item.messageId)?.let(::File) },
            enqueueDownload = { enqueueDownload(item) },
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
                { saveVaultPassphraseQuietly(passphrase) }
            } else {
                null
            },
        )
    }

    fun dismissDecryptDialog() {
        decryptFlow.dismiss()
    }

    fun batchDecryptSelected(passphrase: String? = null) {
        val draft = prepareExportForSelection() ?: return
        batchExportManager.startBatchExport(
            BatchExportRequest(
                title = draft.title,
                items = draft.items,
                baseVirtualPath = draft.baseVirtualPath,
                destination = ExportDestination.PublicDownloadsSubfolder(draft.defaultSubfolderName),
                passphrase = passphrase,
                decryptEncrypted = true,
                preserveSubfolders = true,
            ),
        )
        _selected.value = emptySet()
    }

    fun prepareExportForSelection(): BatchExportDraft? {
        val selectedKeys = _selected.value
        val targets = state.value.items.filter { (it.chatId to it.messageId) in selectedKeys }
        if (targets.isEmpty()) {
            postSnackbar(appContext.getString(R.string.browser_export_empty))
            return null
        }
        return BatchExportDraft(
            title = if (targets.size == 1) targets.first().fileName else "${targets.size} Vault items",
            items = targets,
            baseVirtualPath = "",
            defaultSubfolderName = "Vault",
        )
    }

    fun prepareExportAllVault(): BatchExportDraft? {
        val targets = state.value.items
        if (targets.isEmpty()) {
            postSnackbar(appContext.getString(R.string.browser_export_empty))
            return null
        }
        return BatchExportDraft(
            title = appContext.getString(R.string.vault_title),
            items = targets,
            baseVirtualPath = "",
            defaultSubfolderName = "Vault",
        )
    }

    private suspend fun ensureLocalFile(item: FileCacheEntity): File? {
        getLocalPath(item.chatId, item.messageId)?.let(::File)?.let { return it }
        if (item.remoteId.isBlank()) return null
        enqueueDownload(item)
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
        return when (terminal?.status) {
            DownloadStatus.DONE -> terminal.localPath?.let(::File)?.takeIf { it.isFile }
            DownloadStatus.PAUSED -> {
                _error.value = terminal.errorMessage ?: "Download paused (waiting for Wi-Fi)"
                null
            }
            DownloadStatus.FAILED -> {
                _error.value = terminal.errorMessage ?: "Download failed"
                null
            }
            else -> null
        }
    }

    private fun enqueueDownload(item: FileCacheEntity) {
        downloadManager.enqueue(
            DownloadItem(
                id = item.messageId,
                chatId = item.chatId,
                remoteId = item.remoteId,
                fileName = item.fileName,
                totalBytes = item.fileSize,
            ),
        )
    }

    suspend fun decryptItemThumbnailToBitmap(entity: FileCacheEntity): Bitmap? = withContext(dispatchers.io) {
        val local = getLocalPath(entity.chatId, entity.messageId)?.let(::File)?.takeIf { it.isFile }
        val plainBytes: ByteArray? = when {
            local != null && !BackupCrypto.isEncryptedFileName(entity.fileName) -> {
                decodeDownsampledBitmapFromFile(local, maxSide = 1600)?.let { return@withContext it }
                null
            }
            local != null && BackupCrypto.isEncryptedFileName(entity.fileName) && local.length() <= 24L * 1024L * 1024L -> {
                val pass = backupCrypto.getVaultPassphrase()
                if (pass != null) {
                    val passChars = pass.toCharArray()
                    try {
                        val out = java.io.ByteArrayOutputStream()
                        local.inputStream().buffered().use { ins ->
                            BackupCrypto.decryptStreamWithPassphrase(passChars, ins, out)
                        }
                        out.toByteArray()
                    } catch (_: Throwable) {
                        null
                    } finally {
                        passChars.fill('\u0000')
                    }
                } else {
                    null
                }
            }
            else -> null
        } ?: run {
            val thumbPath = mediaThumbnailCache.restoreEncryptedThumbFromCloud(entity.chatId, entity.messageId)
                ?: return@withContext null
            mediaThumbnailCache.decryptThumbnailToBytes(thumbPath)
        }
        val raw = plainBytes ?: return@withContext null
        try {
            decodeDownsampledBitmapFromBytes(raw, maxSide = 1600)
        } finally {
            raw.fill(0)
        }
    }

    private fun decodeDownsampledBitmapFromBytes(bytes: ByteArray, maxSide: Int): Bitmap? {
        if (bytes.isEmpty()) return null
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        val sample = computeInSampleSize(bounds.outWidth, bounds.outHeight, maxSide)
        return BitmapFactory.decodeByteArray(
            bytes,
            0,
            bytes.size,
            BitmapFactory.Options().apply { inSampleSize = sample },
        )
    }

    private fun decodeDownsampledBitmapFromFile(file: File, maxSide: Int): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.absolutePath, bounds)
        val sample = computeInSampleSize(bounds.outWidth, bounds.outHeight, maxSide)
        return BitmapFactory.decodeFile(
            file.absolutePath,
            BitmapFactory.Options().apply { inSampleSize = sample },
        )
    }

    private fun computeInSampleSize(width: Int, height: Int, maxSide: Int): Int {
        var sample = 1
        val maxDim = maxOf(width, height)
        if (maxDim > maxSide) {
            while (maxDim / sample > maxSide * 2) sample *= 2
            if (maxDim / sample > maxSide) sample *= 2
        }
        return sample.coerceAtLeast(1)
    }

    override fun onCleared() {
        super.onCleared()
        mediaThumbnailCache.clearDecryptedMemoryCache()
    }
}
