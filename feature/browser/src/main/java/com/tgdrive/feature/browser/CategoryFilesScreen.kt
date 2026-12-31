package com.tgdrive.feature.browser

import android.content.Context
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Sort
import androidx.compose.material.icons.automirrored.filled.ViewList
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.GridView
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.SelectAll
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.tgdrive.core.common.DispatchersProvider
import com.tgdrive.core.common.SnackbarEvent
import com.tgdrive.core.common.FileBucket
import com.tgdrive.core.common.classifyFile
import com.tgdrive.core.common.isHtmlFile
import com.tgdrive.core.common.isTextPreviewable
import com.tgdrive.core.common.toHumanSize
import com.tgdrive.core.common.toLocalShort
import com.tgdrive.core.datastore.AppPreferences
import com.tgdrive.core.datastore.FileFilter
import com.tgdrive.core.datastore.FileSort
import com.tgdrive.core.datastore.FileViewMode
import com.tgdrive.core.db.dao.FileCacheDao
import com.tgdrive.core.db.dao.FolderDao
import com.tgdrive.core.db.entity.FileCacheEntity
import com.tgdrive.core.download.BatchExportDraft
import com.tgdrive.core.download.BatchExportManager
import com.tgdrive.core.download.DownloadItem
import com.tgdrive.core.download.DownloadManager
import com.tgdrive.core.download.MediaThumbnailCache
import com.tgdrive.core.download.PassVaultPassphraseHelper
import com.tgdrive.core.download.UploadManager
import com.tgdrive.core.security.BackupCrypto
import com.tgdrive.core.telegram.TelegramClient
import com.tgdrive.core.ui.BatchExportHost
import com.tgdrive.core.ui.DecryptFileDialog
import com.tgdrive.core.ui.ImageViewer
import com.tgdrive.designsystem.editorial.EditorialEmptyState
import com.tgdrive.designsystem.components.TgGlass
import com.tgdrive.designsystem.theme.TgShapes
import com.tgdrive.designsystem.theme.TgTypography
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import java.io.File
import java.util.Collections
import javax.inject.Inject

@Immutable
data class CategoryFilesUiState(
    val filter: FileFilter = FileFilter.VIDEOS,
    val items: List<FileCacheEntity> = emptyList(),
    val folderNames: Map<Long, String> = emptyMap(),
    val query: String = "",
    val sort: FileSort = FileSort.DATE_DESC,
    val viewMode: FileViewMode = FileViewMode.GRID,
    val selectedIds: Set<Pair<Long, Long>> = emptySet(),
    val hasSavedPassphrase: Boolean = false,
)

@OptIn(ExperimentalCoroutinesApi::class)
@HiltViewModel
class CategoryFilesViewModel @Inject constructor(
    private val fileCacheDao: FileCacheDao,
    private val folderDao: FolderDao,
    private val telegramClient: TelegramClient,
    private val downloadManager: DownloadManager,
    private val uploadManager: UploadManager,
    private val backupCrypto: BackupCrypto,
    private val mediaThumbnailCache: MediaThumbnailCache,
    private val quickFileActions: QuickFileActions,
    val batchExportManager: BatchExportManager,
    private val preferences: AppPreferences,
    private val dispatchers: DispatchersProvider,
    @ApplicationContext private val appContext: Context,
) : ViewModel() {

    private val _filter = MutableStateFlow(FileFilter.VIDEOS)
    private val _query = MutableStateFlow("")
    private val _selected = MutableStateFlow<Set<Pair<Long, Long>>>(emptySet())
    private val _systemChatId = MutableStateFlow<Long?>(null)
    private val _savedChatId = MutableStateFlow(0L)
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
    internal val decryptDialog: StateFlow<DecryptDialogState?> = decryptFlow.dialog
    internal val decryptedOpenEvent: StateFlow<DecryptedOpenEvent?> = decryptFlow.openEvent
    private val attemptedThumbKeys = Collections.synchronizedSet(HashSet<Pair<Long, Long>>())
    private val thumbChannel = Channel<FileCacheEntity>(capacity = 64)
    private val thumbSemaphore = Semaphore(2)

    init {
        viewModelScope.launch(dispatchers.io) {
            _systemChatId.value = runCatching { telegramClient.getOrCreateSystemChannel() }.getOrNull()
            _savedChatId.value = runCatching { telegramClient.myUserId() }.getOrDefault(0L)
        }
        viewModelScope.launch(dispatchers.io) {
            for (item in thumbChannel) {
                launch {
                    thumbSemaphore.withPermit {
                        if (!mediaThumbnailCache.needsThumbnailUpgrade(item.thumbnailPath)) {
                            return@withPermit
                        }
                        try {
                            mediaThumbnailCache.ensureThumbnail(item)
                        } catch (e: CancellationException) {
                            throw e
                        } catch (_: Throwable) {
                        }
                    }
                }
            }
        }
    }

    fun requestThumbnail(item: FileCacheEntity) {
        val key = item.chatId to item.messageId
        if (attemptedThumbKeys.add(key)) {
            if (!thumbChannel.trySend(item).isSuccess) {
                attemptedThumbKeys.remove(key)
            }
        }
    }

    private val activeCategoryFilesFlow = combine(_filter, _systemChatId) { filter, sysId ->
        filter to (sysId ?: 0L)
    }.flatMapLatest { (filter, excludedId) ->
        when (filter) {
            FileFilter.ALL -> fileCacheDao.observeActiveUnlocked(excludedId)
            FileFilter.IMAGES -> fileCacheDao.observeActiveByBuckets(listOf("IMAGES"), excludedId)
            FileFilter.VIDEOS -> fileCacheDao.observeActiveByBuckets(listOf("VIDEOS"), excludedId)
            FileFilter.AUDIO -> fileCacheDao.observeActiveByBuckets(listOf("AUDIO"), excludedId)
            FileFilter.DOCUMENTS -> fileCacheDao.observeActiveByBuckets(listOf("PDF", "DOCUMENTS"), excludedId)
            FileFilter.ARCHIVES -> fileCacheDao.observeActiveByBuckets(listOf("ARCHIVES"), excludedId)
        }
    }

    private data class CategoryControls(
        val filter: FileFilter,
        val query: String,
        val sort: FileSort,
        val viewMode: FileViewMode,
        val lockedFolderIds: Set<Long>,
    )

    val state: StateFlow<CategoryFilesUiState> = combine(
        combine(
            activeCategoryFilesFlow,
            folderDao.observeAll(),
            _selected,
        ) { files, folders, selected -> Triple(files, folders, selected) },
        combine(
            _filter,
            _query,
            preferences.data,
        ) { filter, query, prefs ->
            CategoryControls(filter, query, prefs.fileSort, prefs.fileViewMode, prefs.lockedFolderIdsAsLong())
        },
        _savedChatId,
    ) { (files, folders, selected), controls, savedId ->
        val q = controls.query.trim().lowercase()
        val lockedFolders = controls.lockedFolderIds
        val filtered = files
            .asSequence()
            .filter { it.chatId !in lockedFolders }
            .filter { q.isEmpty() || it.fileName.lowercase().contains(q) }
            .toList()
            .let { list -> sortCategoryItems(list, controls.sort) }

        val names = buildMap {
            if (savedId != 0L) put(savedId, "Saved Messages")
            folders.forEach { put(it.channelId, it.title) }
        }
        CategoryFilesUiState(
            filter = controls.filter,
            items = filtered,
            folderNames = names,
            query = controls.query,
            sort = controls.sort,
            viewMode = controls.viewMode,
            selectedIds = selected,
            hasSavedPassphrase = backupCrypto.hasVaultPassphrase(),
        )
    }.flowOn(dispatchers.default)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), CategoryFilesUiState())

    fun setFilter(filter: FileFilter) {
        _selected.value = emptySet()
        _filter.value = filter
    }

    fun setQuery(query: String) {
        _query.value = query
    }

    fun setSort(sort: FileSort) {
        viewModelScope.launch(dispatchers.io) {
            preferences.update { it.copy(fileSort = sort) }
        }
    }

    fun toggleSelection(chatId: Long, messageId: Long) {
        val key = chatId to messageId
        _selected.value = if (key in _selected.value) _selected.value - key else _selected.value + key
    }

    fun selectAll() {
        val visible = state.value.items.mapTo(mutableSetOf()) { it.chatId to it.messageId }
        _selected.value = if (_selected.value.size == visible.size && visible.isNotEmpty()) emptySet() else visible
    }

    fun clearSelection() {
        _selected.value = emptySet()
    }

    fun downloadSelected() {
        val selected = _selected.value
        val targets = state.value.items.filter { (it.chatId to it.messageId) in selected }
        if (targets.isEmpty()) return
        targets.forEach { quickFileActions.downloadFile(it) }
        _selected.value = emptySet()
        postSnackbar(appContext.getString(R.string.vault_download_enqueued_count, targets.size))
    }

    fun prepareExportForSelection(categoryTitle: String): BatchExportDraft? {
        val selected = _selected.value
        val targets = state.value.items.filter { (it.chatId to it.messageId) in selected }
        if (targets.isEmpty()) {
            postSnackbar(appContext.getString(R.string.browser_export_empty))
            return null
        }
        return BatchExportDraft(
            title = if (targets.size == 1) targets.first().fileName else "${targets.size} selected files",
            items = targets,
            baseVirtualPath = "",
            defaultSubfolderName = categoryTitle.ifBlank { "TelegramDrive" },
        )
    }

    fun starSelected() {
        val selected = _selected.value
        val targets = state.value.items.filter { (it.chatId to it.messageId) in selected }
        if (targets.isEmpty()) return
        viewModelScope.launch {
            targets.forEach { quickFileActions.toggleStar(it) }
            _selected.value = emptySet()
            postSnackbar(appContext.getString(R.string.browser_starred_count, targets.size))
        }
    }

    fun pinSelectedOffline() {
        val selected = _selected.value
        val targets = state.value.items.filter { (it.chatId to it.messageId) in selected }
        if (targets.isEmpty()) return
        viewModelScope.launch {
            targets.forEach { quickFileActions.togglePinOffline(it) }
            _selected.value = emptySet()
            postSnackbar(appContext.getString(R.string.browser_pinned_offline_count, targets.size))
        }
    }

    fun trashSelected() {
        val selected = _selected.value
        val targets = state.value.items.filter { (it.chatId to it.messageId) in selected }
        if (targets.isEmpty()) return
        viewModelScope.launch {
            targets.forEach { quickFileActions.trashItem(it) }
            _selected.value = emptySet()
            postSnackbar(appContext.getString(R.string.trash_moved_snackbar, targets.size))
        }
    }

    fun moveSelectedToFolder(targetChatId: Long, targetVirtualPath: String) {
        val selected = _selected.value
        val targets = state.value.items.filter { (it.chatId to it.messageId) in selected }
        if (targets.isEmpty()) return
        viewModelScope.launch {
            var lastMsg: String? = null
            targets.forEach { lastMsg = quickFileActions.moveItemToChat(it, targetChatId, targetVirtualPath) }
            _selected.value = emptySet()
            postSnackbar(lastMsg)
        }
    }

    fun toggleViewMode() {
        viewModelScope.launch(dispatchers.io) {
            val next = if (state.value.viewMode == FileViewMode.GRID) FileViewMode.LIST else FileViewMode.GRID
            preferences.update { it.copy(fileViewMode = next) }
        }
    }

    fun openFile(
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
        viewModelScope.launch(dispatchers.io) {
            runCatching { fileCacheDao.updateLastAccessed(file.chatId, file.messageId, System.currentTimeMillis()) }
        }
        val bucket = classifyFile(file.mimeType, file.fileName)
        val isZipArchive = !BackupCrypto.isEncryptedFileName(file.fileName) &&
            bucket == FileBucket.ARCHIVES &&
            file.fileName.endsWith(".zip", ignoreCase = true)
        if (!isZipArchive && (file.isEncryptedVault || BackupCrypto.isEncryptedFileName(file.fileName))) {
            val logicalPlain = BackupCrypto.stripEncryptedExtension(file.fileName)
            if (isHtmlFile(null, logicalPlain) && backupCrypto.hasVaultPassphrase()) {
                onOpenHtml(file.chatId, file.messageId)
            } else {
                startDecryptFlow(file)
            }
            return
        }
        val needsDownload = quickFileActions.resolveLocalPath(file) == null
        fun enqueueIfNeeded() {
            if (needsDownload && file.remoteId.isNotEmpty()) {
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
        when {
            bucket == FileBucket.ARCHIVES && file.fileName.lowercase().endsWith(".zip") -> {
                onOpenZip(file.chatId, file.messageId)
            }
            bucket == FileBucket.VIDEOS -> onOpenVideo(file.chatId, file.messageId)
            bucket == FileBucket.IMAGES -> {
                enqueueIfNeeded()
                onOpenImage(file.chatId, file.messageId)
            }
            bucket == FileBucket.AUDIO -> {
                viewModelScope.launch {
                    quickFileActions.playAudio(file)?.let { postSnackbar(it) }
                }
            }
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

    fun isDownloaded(item: FileCacheEntity): Boolean = quickFileActions.isDownloaded(item)

    fun startDecryptFlow(item: FileCacheEntity) {
        decryptFlow.start(
            item = item,
            resolveLocalFile = { quickFileActions.resolveLocalPath(item)?.let(::File) },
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
    fun dismissDecryptDialog() = decryptFlow.dismiss()
    fun clearDecryptedOpenEvent() = decryptFlow.clearOpenEvent()
    fun clearSnackbar() { _snackbar.value = null }
    fun showMessage(msg: String) { postSnackbar(msg) }
    fun saveVaultPassphrase(passphrase: String) {
        viewModelScope.launch(dispatchers.io) {
            PassVaultPassphraseHelper.savePassphraseLocally(passphrase, backupCrypto, mediaThumbnailCache)
        }
    }
    fun downloadFile(item: FileCacheEntity) { postSnackbar(quickFileActions.downloadFile(item)) }
    fun toggleStar(item: FileCacheEntity) { viewModelScope.launch { postSnackbar(quickFileActions.toggleStar(item)) } }
    fun togglePinOffline(item: FileCacheEntity) { viewModelScope.launch { postSnackbar(quickFileActions.togglePinOffline(item)) } }
    fun copyToDownloads(item: FileCacheEntity) { viewModelScope.launch { postSnackbar(quickFileActions.copyToDownloads(item)) } }
    fun sendCopy(item: FileCacheEntity, uiContext: Context) { viewModelScope.launch { quickFileActions.sendCopy(item, uiContext) { postSnackbar(it) } } }
    fun deleteFile(item: FileCacheEntity) { viewModelScope.launch { postSnackbar(quickFileActions.trashItem(item)) } }
    fun saveNote(item: FileCacheEntity, note: String) { viewModelScope.launch { postSnackbar(quickFileActions.saveNote(item, note)) } }
    fun setLocked(item: FileCacheEntity, locked: Boolean) { viewModelScope.launch { postSnackbar(quickFileActions.setLocked(item, locked)) } }
    fun renameFile(item: FileCacheEntity, newName: String) { viewModelScope.launch { postSnackbar(quickFileActions.renameFile(item, newName)) } }
    fun moveFileToFolder(
        item: FileCacheEntity,
        targetChatId: Long,
        targetVirtualPath: String = "",
    ) {
        viewModelScope.launch {
            postSnackbar(quickFileActions.moveItemToChat(item, targetChatId, targetVirtualPath))
        }
    }
    fun copyFileToFolder(
        item: FileCacheEntity,
        targetChatId: Long,
        targetVirtualPath: String = "",
    ) {
        viewModelScope.launch {
            postSnackbar(quickFileActions.copyItemToChat(item, targetChatId, targetVirtualPath))
        }
    }
    suspend fun loadSubfoldersForChat(chatId: Long): List<String> =
        quickFileActions.loadSubfoldersForChat(chatId)
    fun createSubfolderInChat(chatId: Long, fullVirtualPath: String) {
        quickFileActions.createSubfolderInChat(chatId, fullVirtualPath)
    }
    fun shareLink(item: FileCacheEntity) { viewModelScope.launch { postSnackbar(quickFileActions.shareLink(item)) } }
    suspend fun listFoldersForMove(): List<com.tgdrive.core.telegram.TelegramFolder> =
        runCatching { telegramClient.listFolders() }.getOrDefault(emptyList())

    private fun matchesFilter(entity: FileCacheEntity, filter: FileFilter): Boolean {
        val bucket = classifyFile(entity.mimeType, entity.fileName)
        return when (filter) {
            FileFilter.ALL -> true
            FileFilter.IMAGES -> bucket == FileBucket.IMAGES
            FileFilter.VIDEOS -> bucket == FileBucket.VIDEOS
            FileFilter.AUDIO -> bucket == FileBucket.AUDIO
            FileFilter.DOCUMENTS -> bucket == FileBucket.PDF || bucket == FileBucket.DOCUMENTS
            FileFilter.ARCHIVES -> bucket == FileBucket.ARCHIVES
        }
    }

    private fun sortCategoryItems(list: List<FileCacheEntity>, sort: FileSort): List<FileCacheEntity> =
        when (sort) {
            FileSort.DATE_DESC -> list.sortedByDescending { it.date }
            FileSort.DATE_ASC -> list.sortedBy { it.date }
            FileSort.NAME_ASC -> list.sortedBy { it.fileName.lowercase() }
            FileSort.NAME_DESC -> list.sortedByDescending { it.fileName.lowercase() }
            FileSort.SIZE_DESC -> list.sortedByDescending { it.fileSize }
            FileSort.SIZE_ASC -> list.sortedBy { it.fileSize }
        }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CategoryFilesScreen(
    filter: FileFilter,
    onBack: () -> Unit,
    onOpenVideo: (Long, Long) -> Unit,
    onOpenImage: (Long, Long) -> Unit,
    onOpenPdf: (Long, Long) -> Unit,
    onOpenZip: (Long, Long) -> Unit,
    onOpenText: (Long, Long) -> Unit,
    onOpenHtml: (Long, Long) -> Unit = { _, _ -> },
    onOpenFolder: (Long, String) -> Unit,
    onOpenLocalVideo: (String) -> Unit = {},
    onOpenLocalPdf: (String, String) -> Unit = { _, _ -> },
    onOpenLocalText: (String, String) -> Unit = { _, _ -> },
    onOpenLocalHtml: (String, String) -> Unit = { _, _ -> },
    onPlayLocalAudio: (String, String) -> Unit = { _, _ -> },
    vm: CategoryFilesViewModel = hiltViewModel(),
) {
    LaunchedEffect(filter) { vm.setFilter(filter) }

    val state by vm.state.collectAsStateWithLifecycle()
    val snackbarMsg by vm.snackbar.collectAsStateWithLifecycle()
    val decryptDialog by vm.decryptDialog.collectAsStateWithLifecycle()
    val decryptedOpenEvent by vm.decryptedOpenEvent.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val focusManager = LocalFocusManager.current
    val haptics = LocalHapticFeedback.current
    val snackbarHostState = remember { SnackbarHostState() }
    val noAppMsg = stringResource(R.string.browser_no_app_error)
    var searchExpanded by remember { mutableStateOf(false) }
    var showSortMenu by remember { mutableStateOf(false) }
    var showMultiMoveSheet by remember { mutableStateOf(false) }
    var detailsItem by remember { mutableStateOf<FileCacheEntity?>(null) }
    var decryptedImageViewerPath by remember { mutableStateOf<String?>(null) }
    var batchExportDraft by remember { mutableStateOf<BatchExportDraft?>(null) }
    val savedTitle = stringResource(R.string.browser_saved_messages)
    val selectionMode = state.selectedIds.isNotEmpty()

    BackHandler(enabled = selectionMode || searchExpanded) {
        when {
            selectionMode -> vm.clearSelection()
            searchExpanded -> {
                searchExpanded = false
                vm.setQuery("")
            }
        }
    }

    LaunchedEffect(snackbarMsg?.id) {
        val event = snackbarMsg ?: return@LaunchedEffect
        snackbarHostState.showSnackbar(event.message)
        vm.clearSnackbar()
    }

    DecryptedFileOpenEffect(
        event = decryptedOpenEvent,
        onClearEvent = vm::clearDecryptedOpenEvent,
        onOpenImagePath = { decryptedImageViewerPath = it },
        onOpenLocalVideo = onOpenLocalVideo,
        onPlayLocalAudio = onPlayLocalAudio,
        onOpenLocalPdf = onOpenLocalPdf,
        onOpenLocalText = onOpenLocalText,
        onOpenLocalHtml = onOpenLocalHtml,
        onNoAppFound = { vm.showMessage(noAppMsg) },
    )

    val titleRes = when (state.filter) {
        FileFilter.VIDEOS -> R.string.category_title_videos
        FileFilter.DOCUMENTS -> R.string.category_title_docs
        FileFilter.AUDIO -> R.string.category_title_audio
        FileFilter.ARCHIVES -> R.string.category_title_archives
        FileFilter.IMAGES -> R.string.browser_cat_photos
        FileFilter.ALL -> R.string.browser_home
    }

    Scaffold(
        containerColor = androidx.compose.ui.graphics.Color.Transparent,
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        snackbarHost = { SnackbarHost(snackbarHostState) },
        topBar = {
            TopAppBar(
                title = {
                    when {
                        selectionMode -> Text(
                            text = stringResource(R.string.browser_selected_count, state.selectedIds.size),
                            color = MaterialTheme.colorScheme.onBackground,
                            fontWeight = FontWeight.SemiBold,
                        )
                        searchExpanded -> OutlinedTextField(
                            value = state.query,
                            onValueChange = vm::setQuery,
                            placeholder = { Text(stringResource(R.string.browser_search)) },
                            singleLine = true,
                            shape = TgShapes.Large,
                            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                            keyboardActions = KeyboardActions(onSearch = { focusManager.clearFocus() }),
                            trailingIcon = {
                                if (state.query.isNotEmpty()) {
                                    IconButton(
                                        onClick = { vm.setQuery("") },
                                        modifier = Modifier.size(48.dp),
                                    ) {
                                        Icon(
                                            Icons.Filled.Close,
                                            contentDescription = stringResource(R.string.browser_clear),
                                        )
                                    }
                                }
                            },
                            modifier = Modifier.fillMaxWidth(),
                        )
                        else -> Text(
                            text = stringResource(titleRes),
                            style = TgTypography.Display.titleLarge,
                            color = MaterialTheme.colorScheme.onBackground,
                        )
                    }
                },
                navigationIcon = {
                    IconButton(
                        onClick = {
                            when {
                                selectionMode -> vm.clearSelection()
                                searchExpanded -> {
                                    searchExpanded = false
                                    vm.setQuery("")
                                }
                                else -> onBack()
                            }
                        },
                        modifier = Modifier.size(48.dp),
                    ) {
                        Icon(
                            if (selectionMode) Icons.Filled.Close else Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = stringResource(R.string.browser_back),
                        )
                    }
                },
                actions = {
                    if (selectionMode) {
                        IconButton(
                            onClick = vm::selectAll,
                            modifier = Modifier.size(48.dp),
                        ) {
                            Icon(
                                Icons.Filled.SelectAll,
                                contentDescription = stringResource(R.string.browser_action_select_all),
                            )
                        }
                    } else {
                        if (!searchExpanded) {
                            IconButton(
                                onClick = { searchExpanded = true },
                                modifier = Modifier.size(48.dp),
                            ) {
                                Icon(
                                    Icons.Filled.Search,
                                    contentDescription = stringResource(R.string.browser_search),
                                )
                            }
                        }
                        Box {
                            IconButton(
                                onClick = { showSortMenu = true },
                                modifier = Modifier.size(48.dp),
                            ) {
                                Icon(
                                    Icons.AutoMirrored.Filled.Sort,
                                    contentDescription = stringResource(R.string.browser_action_sort),
                                )
                            }
                            DropdownMenu(
                                expanded = showSortMenu,
                                onDismissRequest = { showSortMenu = false },
                                containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                            ) {
                                listOf(
                                    FileSort.DATE_DESC to R.string.browser_sort_date_desc,
                                    FileSort.DATE_ASC to R.string.browser_sort_date_asc,
                                    FileSort.NAME_ASC to R.string.browser_sort_name_asc,
                                    FileSort.NAME_DESC to R.string.browser_sort_name_desc,
                                    FileSort.SIZE_DESC to R.string.browser_sort_size_desc,
                                    FileSort.SIZE_ASC to R.string.browser_sort_size_asc,
                                ).forEach { (sortOpt, labelId) ->
                                    DropdownMenuItem(
                                        text = { Text(stringResource(labelId)) },
                                        trailingIcon = if (state.sort == sortOpt) {
                                            { Icon(Icons.Filled.Check, contentDescription = null) }
                                        } else {
                                            null
                                        },
                                        onClick = {
                                            vm.setSort(sortOpt)
                                            showSortMenu = false
                                        },
                                    )
                                }
                            }
                        }
                        IconButton(
                            onClick = vm::toggleViewMode,
                            modifier = Modifier.size(48.dp),
                        ) {
                            Icon(
                                imageVector = if (state.viewMode == FileViewMode.GRID) {
                                    Icons.AutoMirrored.Filled.ViewList
                                } else {
                                    Icons.Filled.GridView
                                },
                                contentDescription = stringResource(
                                    if (state.viewMode == FileViewMode.GRID) {
                                        R.string.browser_view_list
                                    } else {
                                        R.string.browser_view_grid
                                    },
                                ),
                            )
                        }
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = androidx.compose.ui.graphics.Color.Transparent, scrolledContainerColor = com.tgdrive.designsystem.components.TgGlass.elevatedSurfaceColor,
                ),
            )
        },
        bottomBar = {
            if (selectionMode) {
                val hasSelectedEncrypted = state.items.any {
                    (it.chatId to it.messageId) in state.selectedIds && BackupCrypto.isEncryptedFileName(it.fileName)
                }
                val categoryTitle = stringResource(titleRes)
                FolderMultiSelectBottomBar(
                    hasSelectedEncrypted = hasSelectedEncrypted,
                    onDownload = vm::downloadSelected,
                    onSaveToFolder = {
                        batchExportDraft = vm.prepareExportForSelection(categoryTitle)
                    },
                    onDecrypt = {
                        batchExportDraft = vm.prepareExportForSelection(categoryTitle)
                    },
                    onStar = vm::starSelected,
                    onPinOffline = vm::pinSelectedOffline,
                    onMove = { showMultiMoveSheet = true },
                    onDelete = vm::trashSelected,
                )
            }
        },
    ) { pad ->
        if (state.items.isEmpty()) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(pad)
                    .navigationBarsPadding(),
                contentAlignment = Alignment.Center,
            ) {
                EditorialEmptyState(
                    icon = fileFilterIcon(state.filter),
                    title = stringResource(R.string.category_empty_title),
                    description = stringResource(R.string.category_empty_desc),
                )
            }
        } else if (state.viewMode == FileViewMode.GRID) {
            LazyVerticalGrid(
                columns = GridCells.Adaptive(minSize = 156.dp),
                contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 28.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier
                    .fillMaxSize()
                    .padding(pad)
                    .navigationBarsPadding(),
            ) {
                items(state.items, key = { "${it.chatId}_${it.messageId}" }, contentType = { "category_grid_item" }) { item ->
                    val folderTitle = state.folderNames[item.chatId] ?: savedTitle
                    val isSelected = (item.chatId to item.messageId) in state.selectedIds
                    LaunchedEffect(item.chatId, item.messageId) { vm.requestThumbnail(item) }
                    CategoryGridItem(
                        item = item,
                        folderTitle = folderTitle,
                        isSelected = isSelected,
                        onClick = {
                            if (selectionMode) {
                                vm.toggleSelection(item.chatId, item.messageId)
                            } else {
                                vm.openFile(
                                    file = item,
                                    folderTitle = folderTitle,
                                    onOpenVideo = onOpenVideo,
                                    onOpenImage = onOpenImage,
                                    onOpenPdf = onOpenPdf,
                                    onOpenZip = onOpenZip,
                                    onOpenText = onOpenText,
                                    onOpenHtml = onOpenHtml,
                                    onOpenFolder = onOpenFolder,
                                )
                            }
                        },
                        onLongClick = {
                            haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                            vm.toggleSelection(item.chatId, item.messageId)
                        },
                        onMore = { detailsItem = item },
                    )
                }
            }
        } else {
            LazyColumn(
                contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 10.dp, bottom = 28.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier
                    .fillMaxSize()
                    .padding(pad)
                    .navigationBarsPadding(),
            ) {
                items(
                    items = state.items,
                    key = { "${it.chatId}_${it.messageId}" },
                    contentType = { "category_list_item" },
                ) { item ->
                    val folderTitle = state.folderNames[item.chatId] ?: savedTitle
                    val isSelected = (item.chatId to item.messageId) in state.selectedIds
                    LaunchedEffect(item.chatId, item.messageId) { vm.requestThumbnail(item) }
                    CategoryListItem(
                        item = item,
                        folderTitle = folderTitle,
                        isSelected = isSelected,
                        onClick = {
                            if (selectionMode) {
                                vm.toggleSelection(item.chatId, item.messageId)
                            } else {
                                vm.openFile(
                                    file = item,
                                    folderTitle = folderTitle,
                                    onOpenVideo = onOpenVideo,
                                    onOpenImage = onOpenImage,
                                    onOpenPdf = onOpenPdf,
                                    onOpenZip = onOpenZip,
                                    onOpenText = onOpenText,
                                    onOpenHtml = onOpenHtml,
                                    onOpenFolder = onOpenFolder,
                                )
                            }
                        },
                        onLongClick = {
                            haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                            vm.toggleSelection(item.chatId, item.messageId)
                        },
                        onMore = { detailsItem = item },
                    )
                }
            }
        }
    }

    FileActionHost(
        detailsItem = detailsItem,
        onDismissDetails = { detailsItem = null },
        isDownloaded = vm::isDownloaded,
        onDownload = vm::downloadFile,
        onCopyToDownloads = vm::copyToDownloads,
        onDelete = vm::deleteFile,
        onToggleStar = vm::toggleStar,
        onTogglePinOffline = vm::togglePinOffline,
        onShareLink = vm::shareLink,
        onDecrypt = vm::startDecryptFlow,
        onSaveNote = vm::saveNote,
        onToggleLock = { item -> vm.setLocked(item, !item.isLocked) },
        onRename = vm::renameFile,
        onMoveToFolder = vm::moveFileToFolder,
        onCopyToFolder = vm::copyFileToFolder,
        loadFolders = vm::listFoldersForMove,
        loadSubfolders = vm::loadSubfoldersForChat,
        onCreateSubfolder = vm::createSubfolderInChat,
        onSendCopy = { item -> vm.sendCopy(item, context) },
    )

    if (showMultiMoveSheet) {
        MoveToFolderSheet(
            isCopy = false,
            initialChatId = null,
            loadFolders = vm::listFoldersForMove,
            loadSubfolders = vm::loadSubfoldersForChat,
            onCreateSubfolder = vm::createSubfolderInChat,
            onConfirm = { targetChatId, targetVirtualPath ->
                showMultiMoveSheet = false
                vm.moveSelectedToFolder(targetChatId, targetVirtualPath)
            },
            onDismiss = { showMultiMoveSheet = false },
        )
    }

    decryptDialog?.let { dlg ->
        DecryptFileDialog(
            fileName = dlg.item.fileName,
            detectedFormat = dlg.format,
            hasSavedBackupPassphrase = state.hasSavedPassphrase,
            inProgress = dlg.downloading || dlg.decrypting,
            progressMessage = if (dlg.downloading) {
                stringResource(R.string.browser_downloading_file, dlg.item.fileName)
            } else {
                null
            },
            errorMessage = dlg.error,
            onDecryptAndOpen = { pwd, saveToVault -> vm.decryptTarget(pwd, saveToDownloads = false, saveToVault = saveToVault) },
            onDecryptAndSave = { pwd, saveToVault -> vm.decryptTarget(pwd, saveToDownloads = true, saveToVault = saveToVault) },
            onDismiss = vm::dismissDecryptDialog,
        )
    }

    decryptedImageViewerPath?.let { path ->
        ImageViewer(
            imagePaths = listOf(path),
            onDismiss = { decryptedImageViewerPath = null },
        )
    }

    BatchExportHost(
        draft = batchExportDraft,
        batchExportManager = vm.batchExportManager,
        onClearDraft = { batchExportDraft = null },
        onExportStarted = { vm.clearSelection() },
    )
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun CategoryGridItem(
    item: FileCacheEntity,
    folderTitle: String,
    isSelected: Boolean = false,
    onClick: () -> Unit,
    onLongClick: () -> Unit = {},
    onMore: () -> Unit = {},
) {
    val (icon, tint) = com.tgdrive.core.ui.fileTypeVisual(classifyFile(item.mimeType, item.fileName))
    Surface(
        shape = TgShapes.XLarge,
        color = if (isSelected) {
            MaterialTheme.colorScheme.primaryContainer
        } else {
            TgGlass.surfaceColor
        },
        border = if (isSelected) {
            BorderStroke(1.5.dp, MaterialTheme.colorScheme.primary)
        } else {
            BorderStroke(1.dp, TgGlass.borderBrush)
        },
        modifier = Modifier
            .clip(TgShapes.XLarge)
            .combinedClickable(onClick = onClick, onLongClick = onLongClick),
    ) {
        Column(modifier = Modifier.padding(10.dp)) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(96.dp)
                    .clip(TgShapes.Large)
                    .background(tint.copy(alpha = 0.14f)),
                contentAlignment = Alignment.Center,
            ) {
                FileThumbnail(
                    item = item,
                    fallbackIcon = icon,
                    fallbackTint = tint,
                    sizePx = 360,
                    encryptedPreviewFingerprint = null,
                    fallbackIconSize = 28.dp,
                )
                if (isSelected) {
                    Surface(
                        shape = CircleShape,
                        color = MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.92f),
                        modifier = Modifier
                            .align(Alignment.TopEnd)
                            .padding(6.dp),
                    ) {
                        Icon(
                            Icons.Filled.CheckCircle,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier
                                .padding(3.dp)
                                .size(16.dp),
                        )
                    }
                } else {
                    IconButton(
                        onClick = onMore,
                        modifier = Modifier
                            .align(Alignment.TopEnd)
                            .size(48.dp),
                    ) {
                        Surface(
                            shape = CircleShape,
                            color = MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.88f),
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                            modifier = Modifier.size(28.dp),
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Icon(
                                    Icons.Filled.MoreVert,
                                    contentDescription = stringResource(R.string.browser_action_more),
                                    tint = MaterialTheme.colorScheme.onSurface,
                                    modifier = Modifier.size(16.dp),
                                )
                            }
                        }
                    }
                }
            }
            Spacer(Modifier.height(8.dp))
            Text(
                text = item.fileName,
                style = TgTypography.Display.bodySmall,
                color = MaterialTheme.colorScheme.onSurface,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = "${item.fileSize.toHumanSize()} · $folderTitle",
                style = TgTypography.Mono,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun CategoryListItem(
    item: FileCacheEntity,
    folderTitle: String,
    isSelected: Boolean = false,
    onClick: () -> Unit,
    onLongClick: () -> Unit = {},
    onMore: () -> Unit = {},
) {
    val (icon, tint) = com.tgdrive.core.ui.fileTypeVisual(classifyFile(item.mimeType, item.fileName))
    Surface(
        shape = TgShapes.XLarge,
        color = if (isSelected) {
            MaterialTheme.colorScheme.primaryContainer
        } else {
            TgGlass.surfaceColor
        },
        border = if (isSelected) {
            BorderStroke(1.5.dp, MaterialTheme.colorScheme.primary)
        } else {
            BorderStroke(1.dp, TgGlass.borderBrush)
        },
        modifier = Modifier
            .fillMaxWidth()
            .clip(TgShapes.XLarge)
            .combinedClickable(onClick = onClick, onLongClick = onLongClick),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 14.dp, end = 4.dp, top = 10.dp, bottom = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                modifier = Modifier
                    .size(44.dp)
                    .clip(TgShapes.Large)
                    .background(tint.copy(alpha = 0.14f)),
                contentAlignment = Alignment.Center,
            ) {
                if (isSelected) {
                    Icon(
                        Icons.Filled.CheckCircle,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(22.dp),
                    )
                } else {
                    FileThumbnail(
                        item = item,
                        fallbackIcon = icon,
                        fallbackTint = tint,
                        sizePx = 160,
                        encryptedPreviewFingerprint = null,
                        fallbackIconSize = 20.dp,
                    )
                }
            }
            Column(
                modifier = Modifier
                    .weight(1f)
                    .padding(start = 12.dp),
            ) {
                Text(
                    text = item.fileName,
                    style = TgTypography.Display.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = "${item.fileSize.toHumanSize()} · ${item.date.toLocalShort()} · $folderTitle",
                    style = TgTypography.Mono,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            IconButton(
                onClick = onMore,
                modifier = Modifier.size(48.dp),
            ) {
                Icon(
                    Icons.Filled.MoreVert,
                    contentDescription = stringResource(R.string.browser_action_more),
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(18.dp),
                )
            }
        }
    }
}

internal fun fileFilterIcon(filter: com.tgdrive.core.datastore.FileFilter): androidx.compose.ui.graphics.vector.ImageVector {
    val bucket = when (filter) {
        com.tgdrive.core.datastore.FileFilter.IMAGES -> com.tgdrive.core.common.FileBucket.IMAGES
        com.tgdrive.core.datastore.FileFilter.VIDEOS -> com.tgdrive.core.common.FileBucket.VIDEOS
        com.tgdrive.core.datastore.FileFilter.AUDIO -> com.tgdrive.core.common.FileBucket.AUDIO
        com.tgdrive.core.datastore.FileFilter.DOCUMENTS -> com.tgdrive.core.common.FileBucket.DOCUMENTS
        com.tgdrive.core.datastore.FileFilter.ARCHIVES -> com.tgdrive.core.common.FileBucket.ARCHIVES
        com.tgdrive.core.datastore.FileFilter.ALL -> com.tgdrive.core.common.FileBucket.OTHER
    }
    return com.tgdrive.core.ui.fileTypeIcon(bucket)
}
