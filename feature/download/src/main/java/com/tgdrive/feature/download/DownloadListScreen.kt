package com.tgdrive.feature.download

import android.content.Intent
import android.webkit.MimeTypeMap
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Cancel
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.CloudDone
import androidx.compose.material.icons.filled.CloudUpload
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.DownloadDone
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.LockOpen
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.SaveAlt
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.tgdrive.core.common.DispatchersProvider
import com.tgdrive.core.common.Log
import com.tgdrive.core.common.isHtmlFile
import com.tgdrive.core.common.isTextPreviewable
import com.tgdrive.core.common.toHumanSize
import com.tgdrive.core.download.BatchExportErrorKind
import com.tgdrive.core.download.BatchExportManager
import com.tgdrive.core.download.BatchExportPhase
import com.tgdrive.core.download.BatchExportState
import com.tgdrive.core.download.DecryptOutcome
import com.tgdrive.core.download.DownloadItem
import com.tgdrive.core.download.DownloadManager
import com.tgdrive.core.download.DownloadStatus
import com.tgdrive.core.download.PassVaultPassphraseHelper
import com.tgdrive.core.download.ShareCopyHelper
import com.tgdrive.core.download.UploadItem
import com.tgdrive.core.download.UploadManager
import com.tgdrive.core.download.UploadStatus
import com.tgdrive.core.download.UploadTracker
import com.tgdrive.core.security.BackupCrypto
import com.tgdrive.core.security.EncryptedFileFormat
import com.tgdrive.core.ui.BatchExportResultDialog
import com.tgdrive.core.ui.DecryptFileDialog
import com.tgdrive.designsystem.components.AuroraGradientProgressBar
import com.tgdrive.designsystem.components.AuroraIconTile
import com.tgdrive.designsystem.components.AuroraProgressRing
import com.tgdrive.designsystem.components.AuroraSegmentedTabs
import com.tgdrive.designsystem.components.EmptyState
import com.tgdrive.designsystem.components.MidnightStatusPill
import com.tgdrive.designsystem.components.TgGlass
import com.tgdrive.designsystem.editorial.EditorialPillChip
import com.tgdrive.designsystem.theme.TgShapes
import com.tgdrive.designsystem.theme.TgTypography
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import javax.inject.Inject

@HiltViewModel
class DownloadListViewModel @Inject constructor(
    val downloadManager: DownloadManager,
    val uploadTracker: UploadTracker,
    val uploadManager: UploadManager,
    val batchExportManager: BatchExportManager,
    private val backupCrypto: BackupCrypto,
    private val dispatchers: DispatchersProvider,
) : ViewModel() {

    private val _hasSavedBackupPassphrase = MutableStateFlow(false)
    val hasSavedBackupPassphrase: StateFlow<Boolean> = _hasSavedBackupPassphrase.asStateFlow()

    init {
        refreshVaultPassphraseState()
    }

    fun refreshVaultPassphraseState() {
        viewModelScope.launch(dispatchers.io) {
            _hasSavedBackupPassphrase.value = backupCrypto.hasVaultPassphrase()
        }
    }

    fun saveVaultPassphrase(passphrase: String) {
        viewModelScope.launch(dispatchers.io) {
            if (PassVaultPassphraseHelper.savePassphraseLocally(passphrase, backupCrypto, mediaThumbnailCache = null)) {
                _hasSavedBackupPassphrase.value = backupCrypto.hasVaultPassphrase()
            }
        }
    }

    suspend fun saveToPublicDownloads(item: DownloadItem): File? = withContext(dispatchers.io) {
        downloadManager.saveCompletedToDownloads(item)
    }

    suspend fun detectEncryptedFormat(file: File): EncryptedFileFormat = withContext(dispatchers.io) {
        uploadManager.detectEncryptedFormat(file)
    }

    suspend fun decryptLocalFile(
        encryptedFile: File,
        originalDisplayName: String,
        passphrase: String?,
        saveToDownloads: Boolean,
        chatId: Long = 0L,
        messageId: Long = 0L,
    ): DecryptOutcome = uploadManager.decryptLocalFile(
        encryptedFile = encryptedFile,
        originalDisplayName = originalDisplayName,
        passphrase = passphrase,
        saveToDownloads = saveToDownloads,
        chatId = chatId,
        messageId = messageId,
    )
}

private enum class TransferTab {
    ACTIVE,
    COMPLETED,
    FAILED,
}

private enum class TransferTypeFilter(val labelRes: Int) {
    ALL(R.string.transfers_filter_all),
    UPLOADS(R.string.transfers_filter_uploads),
    DOWNLOADS(R.string.transfers_filter_downloads),
}

private sealed interface TransferRowUi {
    val stableKey: String
    val fileName: String
    val totalBytes: Long
    val transferredBytes: Long
    val progress: Float
    val speedBytesPerSec: Long
    val etaSeconds: Long?
    val isActive: Boolean
    val isFailed: Boolean

    data class Download(val item: DownloadItem) : TransferRowUi {
        override val stableKey: String = "dl_${item.chatId}_${item.id}"
        override val fileName: String = item.fileName
        override val totalBytes: Long = item.totalBytes
        override val transferredBytes: Long = item.downloadedBytes
        override val progress: Float = item.progress
        override val speedBytesPerSec: Long = item.speedBytesPerSec
        override val etaSeconds: Long? = item.etaSeconds
        override val isActive: Boolean =
            item.status == DownloadStatus.DOWNLOADING ||
                item.status == DownloadStatus.QUEUED ||
                item.status == DownloadStatus.PAUSED
        override val isFailed: Boolean = item.status == DownloadStatus.FAILED
    }

    data class Upload(val item: UploadItem) : TransferRowUi {
        override val stableKey: String = "ul_${item.id}"
        override val fileName: String = item.fileName
        override val totalBytes: Long = item.totalBytes
        override val transferredBytes: Long = item.uploadedBytes
        override val progress: Float = item.progress
        override val speedBytesPerSec: Long = item.speedBytesPerSec
        override val etaSeconds: Long? = item.etaSeconds
        override val isActive: Boolean = item.status.isInQueue
        override val isFailed: Boolean = item.status == UploadStatus.FAILED
    }
}

/**
 * Unified Transfers screen displaying active and completed uploads + downloads
 * with phase status, live transfer speed/ETA, cancel, retry, clear-completed,
 * `.tgenc` decryption, and tap-to-open via FileProvider.
 */
@Composable
fun DownloadListScreen(
    showBack: Boolean = false,
    onBack: () -> Unit = {},
    onOpenLocalVideo: ((String) -> Unit)? = null,
    onOpenLocalPdf: ((String, String) -> Unit)? = null,
    onOpenLocalText: ((String, String) -> Unit)? = null,
    onOpenLocalHtml: ((String, String) -> Unit)? = null,
    onPlayLocalAudio: ((String, String) -> Unit)? = null,
    vm: DownloadListViewModel = hiltViewModel(),
) {
    val downloadState by vm.downloadManager.state.collectAsStateWithLifecycle()
    val uploadState by vm.uploadTracker.state.collectAsStateWithLifecycle()
    val batchExportState by vm.batchExportManager.state.collectAsStateWithLifecycle()
    val hasSavedPassphrase by vm.hasSavedBackupPassphrase.collectAsStateWithLifecycle()
    val lifecycleOwner = LocalLifecycleOwner.current
    val context = LocalContext.current
    val focusManager = LocalFocusManager.current
    val snackbarHostState = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    var selectedTab by rememberSaveable { mutableStateOf(TransferTab.ACTIVE) }
    var typeFilter by rememberSaveable { mutableStateOf(TransferTypeFilter.ALL) }
    var searchOpen by rememberSaveable { mutableStateOf(false) }
    var searchQuery by rememberSaveable { mutableStateOf("") }
    var overflowOpen by remember { mutableStateOf(false) }
    var showStopAllConfirm by remember { mutableStateOf(false) }
    var showBatchResultDialog by remember { mutableStateOf(false) }

    var decryptTarget by remember { mutableStateOf<DownloadItem?>(null) }
    var decryptInProgress by remember { mutableStateOf(false) }
    var decryptError by remember { mutableStateOf<String?>(null) }

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                vm.refreshVaultPassphraseState()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    val allRows = remember(uploadState.items, downloadState.items) {
        uploadState.items.map { TransferRowUi.Upload(it) } +
            downloadState.items.map { TransferRowUi.Download(it) }
    }
    val active = remember(allRows) { allRows.filter { it.isActive } }
    val failed = remember(allRows) { allRows.filter { it.isFailed } }
    val completed = remember(allRows) { allRows.filter { !it.isActive && !it.isFailed } }
    val hasClearable = completed.isNotEmpty() || failed.isNotEmpty()
    val hasRetryableFailedUploads = remember(allRows) {
        allRows.any { it is TransferRowUi.Upload && it.isFailed && it.item.canRetry }
    }
    val hasRetryableFailedDownloads = remember(allRows) {
        allRows.any { it is TransferRowUi.Download && (it.isFailed || it.item.status == DownloadStatus.CANCELLED) }
    }
    val hasRetryableFailed = hasRetryableFailedUploads || hasRetryableFailedDownloads
    val hasRunningUploads = remember(active) {
        active.any { it is TransferRowUi.Upload && it.item.status.isActive }
    }
    val hasRunningDownloads = remember(active) {
        active.any {
            it is TransferRowUi.Download &&
                (it.item.status == DownloadStatus.DOWNLOADING || it.item.status == DownloadStatus.QUEUED)
        }
    }
    val hasRunningTransfers = hasRunningUploads || hasRunningDownloads
    val hasPausedUploads = remember(active) {
        active.any { it is TransferRowUi.Upload && it.item.status == UploadStatus.PAUSED }
    }
    val hasPausedDownloads = remember(active) {
        active.any { it is TransferRowUi.Download && it.item.status == DownloadStatus.PAUSED }
    }
    val hasPausedTransfers = hasPausedUploads || hasPausedDownloads
    val baseRows = remember(active, completed, failed, selectedTab, typeFilter) {
        val tabRows = when (selectedTab) {
            TransferTab.ACTIVE -> active
            TransferTab.COMPLETED -> completed
            TransferTab.FAILED -> failed
        }
        when (typeFilter) {
            TransferTypeFilter.ALL -> tabRows
            TransferTypeFilter.UPLOADS -> tabRows.filter { it is TransferRowUi.Upload }
            TransferTypeFilter.DOWNLOADS -> tabRows.filter { it is TransferRowUi.Download }
        }
    }
    val list = remember(baseRows, searchQuery) {
        val q = searchQuery.trim()
        if (q.isEmpty()) baseRows else baseRows.filter { it.fileName.contains(q, ignoreCase = true) }
    }
    val openFailedMsg = stringResource(R.string.transfers_open_failed)
    val savedDecryptedMsg = stringResource(R.string.transfers_decrypted_saved)
    val savedDownloadsMsg = stringResource(R.string.transfers_saved_to_downloads)
    val activeTabCount = active.size + if (batchExportState.isRunning) 1 else 0

    fun resumeAllTransfers() {
        vm.uploadManager.resumeAll()
        val result = vm.downloadManager.resumeAll()
        if (result.skippedWifiCount > 0) {
            scope.launch {
                snackbarHostState.showSnackbar(
                    context.getString(R.string.transfers_resume_wifi_skipped, result.skippedWifiCount),
                )
            }
        }
    }

    fun shareLocalFile(file: File, mimeType: String?) {
        val shared = ShareCopyHelper.shareFiles(
            uiContext = context,
            files = listOf(file to mimeType),
            chooserTitle = file.name,
        )
        if (!shared) {
            scope.launch { snackbarHostState.showSnackbar(openFailedMsg) }
        }
    }

    fun openLocalFile(
        file: File,
        mimeType: String?,
        displayName: String = file.name,
    ) {
        if (!file.exists()) {
            scope.launch { snackbarHostState.showSnackbar(openFailedMsg) }
            return
        }
        val ext = displayName.substringAfterLast('.', "")
            .ifBlank { file.extension }
            .lowercase()
        val resolvedMime = mimeType?.takeIf { it.isNotBlank() }
            ?: when (ext) {
                "pdf" -> "application/pdf"
                else -> runCatching { MimeTypeMap.getSingleton()?.getMimeTypeFromExtension(ext) }.getOrNull()
            }
            ?: "*/*"
        val isVideo = resolvedMime.startsWith("video/", ignoreCase = true) ||
            ext in setOf("mp4", "m4v", "mkv", "mov", "webm", "avi", "3gp", "ts", "flv")
        val isAudio = resolvedMime.startsWith("audio/", ignoreCase = true) ||
            ext in setOf("mp3", "m4a", "aac", "wav", "flac", "ogg", "opus", "wma", "aiff")
        val isPdf = resolvedMime.equals("application/pdf", ignoreCase = true) || ext == "pdf"
        val isHtml = isHtmlFile(resolvedMime, displayName)
        val isText = isTextPreviewable(resolvedMime, displayName)
        when {
            isVideo && onOpenLocalVideo != null -> {
                onOpenLocalVideo(file.absolutePath)
                return
            }
            isAudio && onPlayLocalAudio != null -> {
                onPlayLocalAudio(file.absolutePath, displayName)
                return
            }
            isPdf && onOpenLocalPdf != null -> {
                onOpenLocalPdf(file.absolutePath, displayName)
                return
            }
            isHtml && onOpenLocalHtml != null -> {
                onOpenLocalHtml(file.absolutePath, displayName)
                return
            }
            isText && onOpenLocalText != null -> {
                onOpenLocalText(file.absolutePath, displayName)
                return
            }
        }
        try {
            val uri = FileProvider.getUriForFile(
                context,
                "${context.packageName}.fileprovider",
                file,
            )
            val intent = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(uri, resolvedMime)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
        } catch (t: Throwable) {
            Log.w("DownloadListScreen: open failed for ${file.name}", t)
            scope.launch { snackbarHostState.showSnackbar(openFailedMsg) }
        }
    }

    Scaffold(
        containerColor = androidx.compose.ui.graphics.Color.Transparent,
        contentWindowInsets = if (showBack) {
            WindowInsets.navigationBars.only(WindowInsetsSides.Bottom)
        } else {
            WindowInsets(0, 0, 0, 0)
        },
        snackbarHost = {
            SnackbarHost(hostState = snackbarHostState)
        },
    ) { innerPadding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .consumeWindowInsets(innerPadding)
                .imePadding(),
        ) {
            Column(
                modifier = Modifier.fillMaxSize(),
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .then(if (showBack) Modifier.statusBarsPadding() else Modifier)
                        .padding(horizontal = 16.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (showBack) {
                        IconButton(
                            onClick = onBack,
                            modifier = Modifier.size(48.dp),
                        ) {
                            Icon(
                                Icons.AutoMirrored.Filled.ArrowBack,
                                contentDescription = stringResource(R.string.transfers_back),
                                tint = MaterialTheme.colorScheme.onBackground,
                            )
                        }
                    }
                    Text(
                        text = stringResource(R.string.transfers_title),
                        style = TgTypography.Display.displayMedium,
                        color = MaterialTheme.colorScheme.onBackground,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f).padding(start = 4.dp),
                    )
                    IconButton(
                        onClick = {
                            if (searchOpen) {
                                searchOpen = false
                                searchQuery = ""
                                focusManager.clearFocus()
                            } else {
                                searchOpen = true
                            }
                        },
                        modifier = Modifier.size(48.dp),
                    ) {
                        Icon(
                            imageVector = if (searchOpen) Icons.Filled.Close else Icons.Filled.Search,
                            contentDescription = stringResource(
                                if (searchOpen) R.string.transfers_clear_search else R.string.transfers_search_hint,
                            ),
                            tint = if (searchOpen || searchQuery.isNotEmpty()) {
                                MaterialTheme.colorScheme.primary
                            } else {
                                MaterialTheme.colorScheme.onBackground
                            },
                        )
                    }
                    if (hasRunningTransfers) {
                        IconButton(
                            onClick = {
                                vm.uploadManager.pauseAll()
                                vm.downloadManager.pauseAll()
                            },
                            modifier = Modifier.size(48.dp),
                        ) {
                            Icon(
                                Icons.Filled.Pause,
                                contentDescription = stringResource(R.string.transfers_pause_all),
                                tint = MaterialTheme.colorScheme.primary,
                            )
                        }
                    } else if (hasPausedTransfers) {
                        IconButton(
                            onClick = ::resumeAllTransfers,
                            modifier = Modifier.size(48.dp),
                        ) {
                            Icon(
                                Icons.Filled.PlayArrow,
                                contentDescription = stringResource(R.string.transfers_resume_all),
                                tint = MaterialTheme.colorScheme.primary,
                            )
                        }
                    }
                    val hasOverflowActions = hasRunningTransfers || hasPausedTransfers ||
                        hasRetryableFailed || hasClearable
                    if (hasOverflowActions) {
                        Box {
                            IconButton(
                                onClick = { overflowOpen = true },
                                modifier = Modifier.size(48.dp),
                            ) {
                                Icon(
                                    Icons.Filled.MoreVert,
                                    contentDescription = stringResource(R.string.transfers_more_actions),
                                    tint = MaterialTheme.colorScheme.onBackground,
                                )
                            }
                            DropdownMenu(
                                expanded = overflowOpen,
                                onDismissRequest = { overflowOpen = false },
                            ) {
                                if (hasRunningTransfers) {
                                    DropdownMenuItem(
                                        text = { Text(stringResource(R.string.transfers_pause_all)) },
                                        onClick = {
                                            overflowOpen = false
                                            vm.uploadManager.pauseAll()
                                            vm.downloadManager.pauseAll()
                                        },
                                    )
                                }
                                if (hasPausedTransfers) {
                                    DropdownMenuItem(
                                        text = { Text(stringResource(R.string.transfers_resume_all)) },
                                        onClick = {
                                            overflowOpen = false
                                            resumeAllTransfers()
                                        },
                                    )
                                }
                                if (hasRunningTransfers || hasPausedTransfers) {
                                    DropdownMenuItem(
                                        text = {
                                            Text(
                                                text = stringResource(R.string.transfers_stop_all),
                                                color = MaterialTheme.colorScheme.error,
                                            )
                                        },
                                        onClick = {
                                            overflowOpen = false
                                            showStopAllConfirm = true
                                        },
                                    )
                                }
                                if (hasRetryableFailed) {
                                    DropdownMenuItem(
                                        text = { Text(stringResource(R.string.transfers_retry_failed)) },
                                        onClick = {
                                            overflowOpen = false
                                            vm.uploadManager.retryAllFailed()
                                            vm.downloadManager.retryAllFailed()
                                        },
                                    )
                                }
                                if (hasClearable) {
                                    DropdownMenuItem(
                                        text = { Text(stringResource(R.string.transfers_clear_completed)) },
                                        onClick = {
                                            overflowOpen = false
                                            vm.downloadManager.clearCompleted()
                                            vm.uploadManager.clearCompletedUploads()
                                        },
                                    )
                                }
                            }
                        }
                    }
                }

                if (searchOpen || searchQuery.isNotEmpty()) {
                    OutlinedTextField(
                        value = searchQuery,
                        onValueChange = { searchQuery = it },
                        placeholder = { Text(stringResource(R.string.transfers_search_hint)) },
                        leadingIcon = { Icon(Icons.Filled.Search, contentDescription = null) },
                        trailingIcon = {
                            if (searchQuery.isNotEmpty()) {
                                IconButton(
                                    onClick = { searchQuery = "" },
                                    modifier = Modifier.size(48.dp),
                                ) {
                                    Icon(
                                        Icons.Filled.Close,
                                        contentDescription = stringResource(R.string.transfers_clear_search),
                                    )
                                }
                            }
                        },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                        keyboardActions = KeyboardActions(onSearch = { focusManager.clearFocus() }),
                        shape = TgShapes.Pill,
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedContainerColor = TgGlass.surfaceColor,
                            unfocusedContainerColor = TgGlass.surfaceColor,
                            focusedBorderColor = MaterialTheme.colorScheme.primary,
                            unfocusedBorderColor = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f),
                        ),
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 4.dp),
                    )
                }

                val tabs = TransferTab.entries
                AuroraSegmentedTabs(
                    labels = listOf(
                        stringResource(R.string.transfers_tab_active_count, activeTabCount),
                        stringResource(R.string.transfers_tab_completed_count, completed.size),
                        stringResource(R.string.transfers_tab_failed_count, failed.size),
                    ),
                    selectedIndex = tabs.indexOf(selectedTab).coerceAtLeast(0),
                    onSelect = { idx -> selectedTab = tabs[idx] },
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 4.dp),
                )

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState())
                        .padding(horizontal = 16.dp, vertical = 6.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    TransferTypeFilter.entries.forEach { filter ->
                        EditorialPillChip(
                            selected = typeFilter == filter,
                            onClick = { typeFilter = filter },
                            label = stringResource(filter.labelRes),
                        )
                    }
                }

                val showExportCard = batchExportState.phase != BatchExportPhase.IDLE &&
                    (selectedTab == TransferTab.ACTIVE || batchExportState.phase == BatchExportPhase.DONE)
                if (showExportCard) {
                    val hasWrongPass = batchExportState.failures.any {
                        it.kind == BatchExportErrorKind.WRONG_PASSPHRASE
                    }
                    ActiveBatchExportCard(
                        state = batchExportState,
                        needsPassphraseToRetry = hasWrongPass && !hasSavedPassphrase,
                        onCancel = { vm.batchExportManager.cancel() },
                        onRetryFailed = {
                            if (hasWrongPass) {
                                showBatchResultDialog = true
                            } else {
                                vm.batchExportManager.retryFailed()
                            }
                        },
                        onDismiss = { vm.batchExportManager.dismissResult() },
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp),
                    )
                }

                val isFiltered = searchQuery.isNotBlank() || typeFilter != TransferTypeFilter.ALL
                if (list.isEmpty() && isFiltered) {
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(horizontal = 32.dp, vertical = 48.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.Center,
                    ) {
                        Text(
                            text = stringResource(R.string.transfers_empty_filtered),
                            style = TgTypography.Display.titleMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onBackground,
                            textAlign = TextAlign.Center,
                        )
                        Spacer(Modifier.height(6.dp))
                        Text(
                            text = stringResource(R.string.transfers_empty_filtered_hint),
                            style = TgTypography.Display.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            textAlign = TextAlign.Center,
                        )
                        Spacer(Modifier.height(16.dp))
                        OutlinedButton(
                            onClick = {
                                searchQuery = ""
                                typeFilter = TransferTypeFilter.ALL
                            },
                            shape = TgShapes.Large,
                            modifier = Modifier.heightIn(min = 48.dp),
                        ) {
                            Text(stringResource(R.string.transfers_clear_filters))
                        }
                    }
                } else if (list.isEmpty() && !showExportCard) {
                    EmptyState(
                        icon = Icons.Filled.DownloadDone,
                        title = stringResource(
                            when (selectedTab) {
                                TransferTab.ACTIVE -> R.string.transfers_empty_active
                                TransferTab.COMPLETED -> R.string.transfers_empty_completed
                                TransferTab.FAILED -> R.string.transfers_empty_failed
                            },
                        ),
                        description = stringResource(R.string.transfers_empty_hint),
                    )
                } else {
                    val showFloatingAction = hasRunningTransfers || hasPausedTransfers
                    LazyColumn(
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(
                            start = 16.dp,
                            top = 4.dp,
                            end = 16.dp,
                            bottom = if (showFloatingAction) 88.dp else 24.dp,
                        ),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        if (selectedTab == TransferTab.ACTIVE && active.isNotEmpty()) {
                            item(key = "transfers_summary") {
                                TransfersSummaryCard(activeRows = active)
                            }
                        }
                        items(list, key = { it.stableKey }) { row ->
                            when (row) {
                                is TransferRowUi.Download -> {
                                    val item = row.item
                                    DownloadTransferRow(
                                        item = item,
                                        onOpen = {
                                            val path = item.localPath ?: return@DownloadTransferRow
                                            val file = File(path)
                                            if (!file.exists()) {
                                                scope.launch { snackbarHostState.showSnackbar(openFailedMsg) }
                                                return@DownloadTransferRow
                                            }
                                            if (BackupCrypto.isEncryptedFileName(item.fileName)) {
                                                decryptError = null
                                                decryptTarget = item
                                            } else {
                                                openLocalFile(file, null, item.fileName)
                                            }
                                        },
                                        onDecrypt = {
                                            decryptError = null
                                            decryptTarget = item
                                        },
                                        onPause = { vm.downloadManager.pause(item.chatId, item.id) },
                                        onResume = { vm.downloadManager.resume(item.chatId, item.id) },
                                        onSaveToDownloads = {
                                            scope.launch {
                                                val saved = vm.saveToPublicDownloads(item)
                                                snackbarHostState.showSnackbar(
                                                    if (saved != null) savedDownloadsMsg else openFailedMsg,
                                                )
                                            }
                                        },
                                        onShare = {
                                            val path = item.localPath ?: return@DownloadTransferRow
                                            shareLocalFile(File(path), null)
                                        },
                                        onCancel = { vm.downloadManager.cancel(item.chatId, item.id) },
                                        onRetry = { vm.downloadManager.enqueue(item) },
                                        onDismiss = { vm.downloadManager.dismiss(item.chatId, item.id) },
                                    )
                                }
                                is TransferRowUi.Upload -> {
                                    val item = row.item
                                    UploadTransferRow(
                                        item = item,
                                        onPause = { vm.uploadManager.pause(item.id) },
                                        onResume = { vm.uploadManager.resume(item.id) },
                                        onCancel = { vm.uploadManager.cancel(item.id) },
                                        onRetry = { vm.uploadManager.retry(item.id) },
                                        onDismiss = { vm.uploadManager.dismissUpload(item.id) },
                                    )
                                }
                            }
                        }
                    }
                }
            }

            if (hasRunningTransfers || hasPausedTransfers) {
                Surface(
                    shape = TgShapes.Pill,
                    color = TgGlass.elevatedSurfaceColor,
                    border = BorderStroke(1.dp, TgGlass.borderBrush),
                    shadowElevation = 8.dp,
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .padding(bottom = 16.dp)
                        .heightIn(min = 48.dp)
                        .clip(TgShapes.Pill)
                        .clickable(role = Role.Button) {
                            if (hasRunningTransfers) {
                                vm.uploadManager.pauseAll()
                                vm.downloadManager.pauseAll()
                            } else {
                                resumeAllTransfers()
                            }
                        },
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 20.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Icon(
                            imageVector = if (hasRunningTransfers) Icons.Filled.Pause else Icons.Filled.PlayArrow,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(18.dp),
                        )
                        Text(
                            text = stringResource(
                                if (hasRunningTransfers) R.string.transfers_pause_all else R.string.transfers_resume_all,
                            ),
                            style = TgTypography.Display.labelLarge,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                    }
                }
            }
        }
    }

    if (showStopAllConfirm) {
        AlertDialog(
            onDismissRequest = { showStopAllConfirm = false },
            shape = TgShapes.XXLarge,
            containerColor = MaterialTheme.colorScheme.surfaceContainer,
            title = { Text(stringResource(R.string.transfers_stop_all_title)) },
            text = { Text(stringResource(R.string.transfers_stop_all_body)) },
            confirmButton = {
                TextButton(
                    onClick = {
                        showStopAllConfirm = false
                        vm.uploadManager.cancelAll()
                        vm.downloadManager.cancelAll()
                    },
                    colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error),
                    modifier = Modifier.heightIn(min = 48.dp),
                ) {
                    Text(stringResource(R.string.transfers_stop_all_confirm))
                }
            },
            dismissButton = {
                TextButton(
                    onClick = { showStopAllConfirm = false },
                    modifier = Modifier.heightIn(min = 48.dp),
                ) {
                    Text(stringResource(R.string.transfers_cancel_dialog))
                }
            },
        )
    }

    if (showBatchResultDialog && batchExportState.phase == BatchExportPhase.DONE) {
        BatchExportResultDialog(
            state = batchExportState,
            onRetryFailed = { overridePass ->
                showBatchResultDialog = false
                vm.batchExportManager.retryFailed(overridePass)
            },
            onDismiss = {
                showBatchResultDialog = false
                vm.batchExportManager.dismissResult()
            },
        )
    }

    decryptTarget?.let { target ->
        val localPath = target.localPath
        val localFile = localPath?.let(::File)
        var detectedFmt by remember(target.id, localPath) { mutableStateOf<EncryptedFileFormat?>(null) }
        LaunchedEffect(target.id, localPath) {
            detectedFmt = localFile?.let { vm.detectEncryptedFormat(it) }
        }
        DecryptFileDialog(
            fileName = target.fileName,
            detectedFormat = detectedFmt,
            hasSavedBackupPassphrase = hasSavedPassphrase,
            inProgress = decryptInProgress,
            errorMessage = decryptError,
            onDecryptAndOpen = { passphrase, saveToVault ->
                if (localFile == null || !localFile.isFile) {
                    decryptError = openFailedMsg
                    return@DecryptFileDialog
                }
                scope.launch {
                    decryptInProgress = true
                    decryptError = null
                    when (val outcome = vm.decryptLocalFile(localFile, target.fileName, passphrase, false, target.chatId, target.id)) {
                        is DecryptOutcome.Success -> {
                            if (saveToVault && passphrase != null && passphrase.length >= 8) {
                                vm.saveVaultPassphrase(passphrase)
                            }
                            decryptInProgress = false
                            decryptTarget = null
                            openLocalFile(outcome.file, outcome.mimeType, outcome.displayName)
                        }
                        is DecryptOutcome.WrongPassphrase -> {
                            decryptInProgress = false
                            decryptError = outcome.message
                        }
                        is DecryptOutcome.Failed -> {
                            decryptInProgress = false
                            decryptError = outcome.message
                        }
                    }
                }
            },
            onDecryptAndSave = { passphrase, saveToVault ->
                if (localFile == null || !localFile.isFile) {
                    decryptError = openFailedMsg
                    return@DecryptFileDialog
                }
                scope.launch {
                    decryptInProgress = true
                    decryptError = null
                    when (val outcome = vm.decryptLocalFile(localFile, target.fileName, passphrase, true, target.chatId, target.id)) {
                        is DecryptOutcome.Success -> {
                            if (saveToVault && passphrase != null && passphrase.length >= 8) {
                                vm.saveVaultPassphrase(passphrase)
                            }
                            decryptInProgress = false
                            decryptTarget = null
                            snackbarHostState.showSnackbar("$savedDecryptedMsg: ${outcome.displayName}")
                        }
                        is DecryptOutcome.WrongPassphrase -> {
                            decryptInProgress = false
                            decryptError = outcome.message
                        }
                        is DecryptOutcome.Failed -> {
                            decryptInProgress = false
                            decryptError = outcome.message
                        }
                    }
                }
            },
            onDismiss = {
                if (!decryptInProgress) {
                    decryptTarget = null
                    decryptError = null
                }
            },
        )
    }
}

@Composable
private fun TransfersSummaryCard(
    activeRows: List<TransferRowUi>,
    modifier: Modifier = Modifier,
) {
    val totalBytes = activeRows.sumOf { it.totalBytes.coerceAtLeast(0L) }
    val transferredBytes = activeRows.sumOf { it.transferredBytes.coerceAtLeast(0L) }
    val totalSpeed = activeRows.sumOf { it.speedBytesPerSec.coerceAtLeast(0L) }
    val overallProgress = if (totalBytes > 0L) {
        (transferredBytes.toFloat() / totalBytes.toFloat()).coerceIn(0f, 1f)
    } else if (activeRows.isNotEmpty()) {
        activeRows.map { it.progress.takeIf(Float::isFinite)?.coerceIn(0f, 1f) ?: 0f }
            .average()
            .toFloat()
            .coerceIn(0f, 1f)
    } else {
        0f
    }
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = TgShapes.XLarge,
        color = TgGlass.surfaceColor,
        border = BorderStroke(1.5.dp, TgGlass.primaryGradientBrush),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            AuroraProgressRing(
                progress = overallProgress,
                centerLabel = "${(overallProgress * 100).toInt()}%",
                size = 56.dp,
                strokeWidth = 5.dp,
            )
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = stringResource(R.string.transfers_summary_active_label),
                        style = TgTypography.Display.titleSmall,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false),
                    )
                    if (totalSpeed > 0L) {
                        MidnightStatusPill(
                            text = stringResource(R.string.transfers_speed_bps, totalSpeed.toHumanSize()),
                            tint = MaterialTheme.colorScheme.primary,
                        )
                    }
                }
                Text(
                    text = stringResource(
                        R.string.transfers_summary_active_items,
                        activeRows.size,
                        transferredBytes.toHumanSize(),
                        totalBytes.toHumanSize(),
                    ),
                    style = TgTypography.Mono.copy(
                        fontSize = TgTypography.Caption.fontSize,
                        fontFeatureSettings = "tnum",
                    ),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@Composable
private fun ActiveBatchExportCard(
    state: BatchExportState,
    needsPassphraseToRetry: Boolean,
    onCancel: () -> Unit,
    onRetryFailed: () -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val total = state.totalCount.coerceAtLeast(1)
    val overallFraction = ((state.completedCount.toFloat() + state.currentItemProgress) / total.toFloat())
        .coerceIn(0f, 1f)
    val isDone = state.phase == BatchExportPhase.DONE
    val hasFailures = state.failedCount > 0
    val phaseLabel = when (state.phase) {
        BatchExportPhase.DECRYPTING -> stringResource(R.string.transfers_export_decrypting)
        BatchExportPhase.SAVING -> stringResource(R.string.transfers_export_saving)
        else -> stringResource(R.string.transfers_export_downloading)
    }
    val statusIcon = when {
        isDone && hasFailures -> Icons.Filled.ErrorOutline
        isDone -> Icons.Filled.CheckCircle
        else -> Icons.Filled.SaveAlt
    }
    val statusTint = when {
        isDone && hasFailures -> MaterialTheme.colorScheme.error
        isDone -> MaterialTheme.colorScheme.tertiary
        else -> MaterialTheme.colorScheme.primary
    }
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = TgShapes.XLarge,
        color = TgGlass.surfaceColor,
        border = BorderStroke(
            width = 1.dp,
            brush = if (isDone && hasFailures) {
                SolidColor(MaterialTheme.colorScheme.error.copy(alpha = 0.45f))
            } else {
                TgGlass.borderBrush
            },
        ),
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                AuroraIconTile(
                    icon = statusIcon,
                    tint = statusTint,
                    size = 42.dp,
                )
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = stringResource(
                            R.string.transfers_export_title,
                            state.title.ifBlank { state.destinationLabel },
                        ),
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    val subtitle = if (isDone) {
                        if (hasFailures) {
                            stringResource(
                                R.string.transfers_export_failed_summary,
                                state.failedCount,
                                state.destinationLabel,
                            )
                        } else {
                            stringResource(
                                R.string.transfers_export_done_summary,
                                state.succeededCount,
                                state.totalCount,
                                state.destinationLabel,
                            )
                        }
                    } else {
                        val step = (state.completedCount + 1).coerceAtMost(total)
                        "$phaseLabel · $step/${state.totalCount} · ${state.destinationLabel}"
                    }
                    Text(
                        text = subtitle,
                        style = TgTypography.Mono.copy(
                            fontSize = TgTypography.Caption.fontSize,
                            fontFeatureSettings = "tnum",
                        ),
                        color = if (isDone && hasFailures) {
                            MaterialTheme.colorScheme.error
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        },
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                IconButton(
                    onClick = if (isDone) onDismiss else onCancel,
                    modifier = Modifier.size(48.dp),
                ) {
                    Icon(
                        imageVector = Icons.Filled.Close,
                        contentDescription = stringResource(
                            if (isDone) R.string.transfers_dismiss else R.string.transfers_cancel,
                        ),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            if (isDone) {
                val firstFailure = state.failures.firstOrNull()
                if (firstFailure != null) {
                    Text(
                        text = "${firstFailure.relativePath.ifBlank { firstFailure.fileName }}: ${firstFailure.detail}",
                        style = TgTypography.Caption,
                        color = MaterialTheme.colorScheme.error,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                if (state.failedItems.isNotEmpty()) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
                    ) {
                        OutlinedButton(
                            onClick = onRetryFailed,
                            shape = TgShapes.Large,
                            modifier = Modifier.heightIn(min = 48.dp),
                        ) {
                            Text(
                                stringResource(
                                    if (needsPassphraseToRetry) {
                                        R.string.transfers_export_details
                                    } else {
                                        R.string.transfers_export_retry_failed
                                    },
                                ),
                            )
                        }
                    }
                }
            } else {
                if (state.currentRelativePath.isNotBlank()) {
                    Text(
                        text = state.currentRelativePath,
                        style = TgTypography.Caption,
                        color = MaterialTheme.colorScheme.primary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                AuroraGradientProgressBar(progress = overallFraction)
            }
        }
    }
}

@Composable
private fun DownloadTransferRow(
    item: DownloadItem,
    onOpen: () -> Unit,
    onDecrypt: () -> Unit,
    onPause: () -> Unit,
    onResume: () -> Unit,
    onSaveToDownloads: () -> Unit,
    onShare: () -> Unit,
    onCancel: () -> Unit,
    onRetry: () -> Unit,
    onDismiss: () -> Unit,
) {
    val canOpen = item.status == DownloadStatus.DONE && !item.localPath.isNullOrBlank()
    val isEncrypted = BackupCrypto.isEncryptedFileName(item.fileName)
    val iconTint = when (item.status) {
        DownloadStatus.DOWNLOADING -> MaterialTheme.colorScheme.primary
        DownloadStatus.QUEUED -> MaterialTheme.colorScheme.onSurfaceVariant
        DownloadStatus.PAUSED -> MaterialTheme.colorScheme.onSurfaceVariant
        DownloadStatus.DONE -> MaterialTheme.colorScheme.tertiary
        DownloadStatus.FAILED -> MaterialTheme.colorScheme.error
        DownloadStatus.CANCELLED -> MaterialTheme.colorScheme.onSurfaceVariant
    }
    val statusIcon = when (item.status) {
        DownloadStatus.DOWNLOADING -> Icons.Filled.Download
        DownloadStatus.QUEUED -> Icons.Filled.Schedule
        DownloadStatus.PAUSED -> Icons.Filled.Pause
        DownloadStatus.DONE -> Icons.Filled.CheckCircle
        DownloadStatus.FAILED -> Icons.Filled.ErrorOutline
        DownloadStatus.CANCELLED -> Icons.Filled.Cancel
    }
    val statusText = when (item.status) {
        DownloadStatus.QUEUED -> stringResource(R.string.transfers_status_queued)
        DownloadStatus.DOWNLOADING -> stringResource(R.string.transfers_status_downloading)
        DownloadStatus.PAUSED -> item.errorMessage?.takeIf { it.isNotBlank() }
            ?: stringResource(R.string.transfers_status_paused)
        DownloadStatus.DONE -> stringResource(R.string.transfers_status_done)
        DownloadStatus.FAILED -> item.errorMessage?.takeIf { it.isNotBlank() }
            ?: stringResource(R.string.transfers_status_failed)
        DownloadStatus.CANCELLED -> stringResource(R.string.transfers_status_cancelled)
    }

    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .then(if (canOpen) Modifier.clickable(onClick = onOpen) else Modifier),
        shape = TgShapes.XLarge,
        color = TgGlass.surfaceColor,
        border = BorderStroke(
            width = 1.dp,
            brush = if (item.status == DownloadStatus.FAILED) {
                SolidColor(MaterialTheme.colorScheme.error.copy(alpha = 0.45f))
            } else {
                TgGlass.borderBrush
            },
        ),
    ) {
        Column(modifier = Modifier.fillMaxWidth().padding(start = 14.dp, end = 6.dp, top = 12.dp, bottom = 12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                AuroraIconTile(
                    icon = statusIcon,
                    tint = iconTint,
                    size = 42.dp,
                )

                Column(
                    modifier = Modifier
                        .weight(1f)
                        .padding(horizontal = 12.dp),
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(
                            text = item.fileName,
                            color = MaterialTheme.colorScheme.onSurface,
                            fontWeight = FontWeight.Medium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f, fill = false),
                        )
                        if (isEncrypted) {
                            Icon(
                                Icons.Filled.Lock,
                                contentDescription = stringResource(R.string.transfers_encrypted),
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(14.dp),
                            )
                        }
                    }
                    val meta = buildString {
                        append(statusText)
                        if (item.totalBytes > 0L) {
                            append(" · ")
                            append(item.totalBytes.toHumanSize())
                        }
                    }
                    Text(
                        text = meta,
                        style = TgTypography.Mono.copy(fontSize = TgTypography.Caption.fontSize),
                        color = if (item.status == DownloadStatus.FAILED) {
                            MaterialTheme.colorScheme.error
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        },
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }

                when (item.status) {
                    DownloadStatus.DOWNLOADING, DownloadStatus.QUEUED -> {
                        IconButton(onClick = onPause, modifier = Modifier.size(48.dp)) {
                            Icon(
                                Icons.Filled.Pause,
                                contentDescription = stringResource(R.string.transfers_pause_download),
                                tint = MaterialTheme.colorScheme.primary,
                            )
                        }
                        IconButton(onClick = onCancel, modifier = Modifier.size(48.dp)) {
                            Icon(
                                Icons.Filled.Close,
                                contentDescription = stringResource(R.string.transfers_cancel),
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                    DownloadStatus.PAUSED -> {
                        IconButton(onClick = onResume, modifier = Modifier.size(48.dp)) {
                            Icon(
                                Icons.Filled.PlayArrow,
                                contentDescription = stringResource(R.string.transfers_resume_download),
                                tint = MaterialTheme.colorScheme.primary,
                            )
                        }
                        IconButton(onClick = onCancel, modifier = Modifier.size(48.dp)) {
                            Icon(
                                Icons.Filled.Close,
                                contentDescription = stringResource(R.string.transfers_cancel),
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                    DownloadStatus.FAILED, DownloadStatus.CANCELLED -> {
                        IconButton(onClick = onRetry, modifier = Modifier.size(48.dp)) {
                            Icon(
                                Icons.Filled.Refresh,
                                contentDescription = stringResource(R.string.transfers_retry),
                                tint = MaterialTheme.colorScheme.primary,
                            )
                        }
                        IconButton(onClick = onDismiss, modifier = Modifier.size(48.dp)) {
                            Icon(
                                Icons.Filled.Close,
                                contentDescription = stringResource(R.string.transfers_dismiss),
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                    DownloadStatus.DONE -> {
                        var doneMenuOpen by remember(item.chatId, item.id) { mutableStateOf(false) }
                        if (isEncrypted && canOpen) {
                            IconButton(onClick = onDecrypt, modifier = Modifier.size(48.dp)) {
                                Icon(
                                    Icons.Filled.LockOpen,
                                    contentDescription = stringResource(R.string.transfers_decrypt),
                                    tint = MaterialTheme.colorScheme.primary,
                                )
                            }
                        } else if (canOpen) {
                            IconButton(onClick = onSaveToDownloads, modifier = Modifier.size(48.dp)) {
                                Icon(
                                    Icons.Filled.SaveAlt,
                                    contentDescription = stringResource(R.string.transfers_save_downloads),
                                    tint = MaterialTheme.colorScheme.primary,
                                )
                            }
                        }
                        Box {
                            IconButton(
                                onClick = { doneMenuOpen = true },
                                modifier = Modifier.size(48.dp),
                            ) {
                                Icon(
                                    Icons.Filled.MoreVert,
                                    contentDescription = stringResource(R.string.transfers_more_actions),
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            DropdownMenu(
                                expanded = doneMenuOpen,
                                onDismissRequest = { doneMenuOpen = false },
                            ) {
                                if (canOpen && !isEncrypted) {
                                    DropdownMenuItem(
                                        text = { Text(stringResource(R.string.transfers_share_file)) },
                                        onClick = {
                                            doneMenuOpen = false
                                            onShare()
                                        },
                                    )
                                }
                                DropdownMenuItem(
                                    text = { Text(stringResource(R.string.transfers_dismiss)) },
                                    onClick = {
                                        doneMenuOpen = false
                                        onDismiss()
                                    },
                                )
                            }
                        }
                    }
                }
            }

            if (item.status == DownloadStatus.DOWNLOADING ||
                (item.status == DownloadStatus.PAUSED && item.progress > 0f)
            ) {
                TransferProgressBar(
                    progress = item.progress,
                    transferredBytes = item.downloadedBytes,
                    totalBytes = item.totalBytes,
                    speedBytesPerSec = item.speedBytesPerSec,
                    etaSeconds = item.etaSeconds,
                    solidTint = when (item.status) {
                        DownloadStatus.DONE -> MaterialTheme.colorScheme.tertiary
                        DownloadStatus.FAILED -> MaterialTheme.colorScheme.error
                        else -> null
                    },
                    modifier = Modifier.padding(end = 8.dp),
                )
            }
        }
    }
}

@Composable
private fun UploadTransferRow(
    item: UploadItem,
    onPause: () -> Unit,
    onResume: () -> Unit,
    onCancel: () -> Unit,
    onRetry: () -> Unit,
    onDismiss: () -> Unit,
) {
    val iconTint = when (item.status) {
        UploadStatus.QUEUED,
        UploadStatus.PREPARING,
        UploadStatus.PACKING,
        UploadStatus.ENCRYPTING,
        UploadStatus.UPLOADING,
        -> MaterialTheme.colorScheme.primary
        UploadStatus.PAUSED -> MaterialTheme.colorScheme.onSurfaceVariant
        UploadStatus.DONE -> MaterialTheme.colorScheme.tertiary
        UploadStatus.FAILED -> MaterialTheme.colorScheme.error
        UploadStatus.CANCELLED -> MaterialTheme.colorScheme.onSurfaceVariant
    }
    val statusIcon = when (item.status) {
        UploadStatus.QUEUED -> Icons.Filled.Schedule
        UploadStatus.PREPARING,
        UploadStatus.PACKING,
        UploadStatus.UPLOADING,
        -> Icons.Filled.CloudUpload
        UploadStatus.PAUSED -> Icons.Filled.Pause
        UploadStatus.ENCRYPTING -> Icons.Filled.Lock
        UploadStatus.DONE -> Icons.Filled.CloudDone
        UploadStatus.FAILED -> Icons.Filled.ErrorOutline
        UploadStatus.CANCELLED -> Icons.Filled.Cancel
    }
    val defaultStatusText = when (item.status) {
        UploadStatus.QUEUED -> stringResource(R.string.transfers_status_queued)
        UploadStatus.PREPARING -> stringResource(R.string.transfers_status_preparing)
        UploadStatus.PACKING -> stringResource(R.string.transfers_status_packing)
        UploadStatus.ENCRYPTING -> stringResource(R.string.transfers_status_encrypting)
        UploadStatus.UPLOADING -> stringResource(R.string.transfers_status_uploading)
        UploadStatus.PAUSED -> stringResource(R.string.transfers_status_paused)
        UploadStatus.DONE -> stringResource(R.string.transfers_upload_done)
        UploadStatus.FAILED -> item.errorMessage?.takeIf { it.isNotBlank() }
            ?: stringResource(R.string.transfers_status_failed)
        UploadStatus.CANCELLED -> stringResource(R.string.transfers_status_cancelled)
    }
    val statusText = when {
        item.status == UploadStatus.FAILED -> item.errorMessage?.takeIf { it.isNotBlank() } ?: defaultStatusText
        !item.statusDetail.isNullOrBlank() -> item.statusDetail!!
        else -> defaultStatusText
    }

    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = TgShapes.XLarge,
        color = TgGlass.surfaceColor,
        border = BorderStroke(
            width = 1.dp,
            brush = if (item.status == UploadStatus.FAILED) {
                SolidColor(MaterialTheme.colorScheme.error.copy(alpha = 0.45f))
            } else {
                TgGlass.borderBrush
            },
        ),
    ) {
        Column(modifier = Modifier.fillMaxWidth().padding(start = 14.dp, end = 6.dp, top = 12.dp, bottom = 12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                AuroraIconTile(
                    icon = statusIcon,
                    tint = iconTint,
                    size = 42.dp,
                )

                Column(
                    modifier = Modifier
                        .weight(1f)
                        .padding(horizontal = 12.dp),
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(
                            text = item.fileName,
                            color = MaterialTheme.colorScheme.onSurface,
                            fontWeight = FontWeight.Medium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f, fill = false),
                        )
                        if (item.isEncrypted) {
                            Icon(
                                Icons.Filled.Lock,
                                contentDescription = stringResource(R.string.transfers_encrypted),
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(14.dp),
                            )
                        }
                    }
                    val meta = buildString {
                        append(statusText)
                        if (item.totalBytes > 0L) {
                            append(" · ")
                            append(item.totalBytes.toHumanSize())
                        }
                    }
                    Text(
                        text = meta,
                        style = TgTypography.Mono.copy(fontSize = TgTypography.Caption.fontSize),
                        color = if (item.status == UploadStatus.FAILED) {
                            MaterialTheme.colorScheme.error
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        },
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }

                if (item.status.isActive) {
                    IconButton(onClick = onPause, modifier = Modifier.size(48.dp)) {
                        Icon(
                            Icons.Filled.Pause,
                            contentDescription = stringResource(R.string.transfers_pause_upload),
                            tint = MaterialTheme.colorScheme.primary,
                        )
                    }
                    IconButton(onClick = onCancel, modifier = Modifier.size(48.dp)) {
                        Icon(
                            Icons.Filled.Stop,
                            contentDescription = stringResource(R.string.transfers_cancel_upload),
                            tint = MaterialTheme.colorScheme.error,
                        )
                    }
                } else if (item.status == UploadStatus.PAUSED) {
                    IconButton(onClick = onResume, modifier = Modifier.size(48.dp)) {
                        Icon(
                            Icons.Filled.PlayArrow,
                            contentDescription = stringResource(R.string.transfers_resume_upload),
                            tint = MaterialTheme.colorScheme.primary,
                        )
                    }
                    IconButton(onClick = onCancel, modifier = Modifier.size(48.dp)) {
                        Icon(
                            Icons.Filled.Stop,
                            contentDescription = stringResource(R.string.transfers_cancel_upload),
                            tint = MaterialTheme.colorScheme.error,
                        )
                    }
                } else {
                    if ((item.status == UploadStatus.FAILED || item.status == UploadStatus.CANCELLED) && item.canRetry) {
                        IconButton(onClick = onRetry, modifier = Modifier.size(48.dp)) {
                            Icon(
                                Icons.Filled.Refresh,
                                contentDescription = stringResource(R.string.transfers_retry),
                                tint = MaterialTheme.colorScheme.primary,
                            )
                        }
                    }
                    IconButton(onClick = onDismiss, modifier = Modifier.size(48.dp)) {
                        Icon(
                            Icons.Filled.Close,
                            contentDescription = stringResource(R.string.transfers_dismiss),
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }

            if ((item.status.isActive || item.status == UploadStatus.PAUSED) &&
                item.status != UploadStatus.QUEUED
            ) {
                TransferProgressBar(
                    progress = item.progress,
                    transferredBytes = item.uploadedBytes,
                    totalBytes = item.totalBytes,
                    speedBytesPerSec = item.speedBytesPerSec,
                    etaSeconds = item.etaSeconds,
                    solidTint = when (item.status) {
                        UploadStatus.DONE -> MaterialTheme.colorScheme.tertiary
                        UploadStatus.FAILED -> MaterialTheme.colorScheme.error
                        else -> null
                    },
                    modifier = Modifier.padding(end = 8.dp),
                )
            }
        }
    }
}

@Composable
private fun TransferProgressBar(
    progress: Float,
    transferredBytes: Long,
    totalBytes: Long,
    speedBytesPerSec: Long,
    etaSeconds: Long?,
    modifier: Modifier = Modifier,
    solidTint: androidx.compose.ui.graphics.Color? = null,
) {
    val clamped = progress.takeIf { it.isFinite() }?.coerceIn(0f, 1f) ?: 0f
    Column(modifier = modifier) {
        Spacer(Modifier.height(10.dp))
        if (totalBytes > 0L || clamped > 0f) {
            AuroraGradientProgressBar(
                progress = clamped,
                solidTint = solidTint,
            )
            Spacer(Modifier.height(6.dp))
            val speedText = if (speedBytesPerSec > 0L) {
                stringResource(R.string.transfers_speed_bps, speedBytesPerSec.toHumanSize())
            } else {
                null
            }
            val etaFormatted = etaSeconds?.takeIf { it > 0L }?.let { formatTransferEta(it) }
            val etaText = etaFormatted?.let { stringResource(R.string.transfers_export_eta_prefix, it) }
            val text = buildString {
                append("${transferredBytes.toHumanSize()} / ${totalBytes.toHumanSize()} · ${(clamped * 100).toInt()}%")
                if (speedText != null) {
                    append(" · ")
                    append(speedText)
                }
                if (etaText != null) {
                    append(" · ")
                    append(etaText)
                }
            }
            Text(
                text = text,
                style = TgTypography.Mono.copy(fontFeatureSettings = "tnum"),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        } else {
            LinearProgressIndicator(
                color = MaterialTheme.colorScheme.primary,
                trackColor = MaterialTheme.colorScheme.surfaceContainerHighest,
                strokeCap = StrokeCap.Round,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(6.dp)
                    .clip(TgShapes.Pill),
            )
        }
    }
}

@Composable
private fun formatTransferEta(seconds: Long): String {
    val hrs = seconds / 3600L
    val mins = (seconds % 3600L) / 60L
    val secs = seconds % 60L
    return when {
        hrs > 0L -> stringResource(R.string.transfers_eta_hm, hrs, mins)
        mins > 0L -> stringResource(R.string.transfers_eta_ms, mins, secs)
        else -> stringResource(R.string.transfers_eta_s, secs)
    }
}
