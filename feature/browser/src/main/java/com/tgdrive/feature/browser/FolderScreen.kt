package com.tgdrive.feature.browser

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.CloudDone
import androidx.compose.material.icons.filled.CreateNewFolder
import androidx.compose.material.icons.filled.DocumentScanner
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.FolderZip
import androidx.compose.material.icons.filled.GridView
import androidx.compose.material.icons.filled.GroupAdd
import androidx.compose.material.icons.filled.InsertDriveFile
import androidx.compose.material.icons.filled.List
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.LockOpen
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.OfflinePin
import androidx.compose.material.icons.filled.PushPin
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.SelectAll
import androidx.compose.material.icons.filled.Sort
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.documentfile.provider.DocumentFile
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.tgdrive.core.datastore.FileFilter
import com.tgdrive.core.datastore.FileSort
import com.tgdrive.core.datastore.FileViewMode
import com.tgdrive.core.db.entity.FileCacheEntity
import com.tgdrive.core.download.BatchExportDraft
import com.tgdrive.core.security.BackupCrypto
import com.tgdrive.core.ui.BatchExportHost
import com.tgdrive.core.ui.DecryptFileDialog
import com.tgdrive.core.ui.DocumentScannerDialog
import com.tgdrive.core.ui.FileUploadReviewDialog
import com.tgdrive.core.ui.ImageViewer
import com.tgdrive.core.ui.SecureWindowEffect
import com.tgdrive.core.ui.ZipUploadOptionsDialog
import com.tgdrive.designsystem.components.AuroraFloatingActionButton
import com.tgdrive.designsystem.components.ErrorBanner
import com.tgdrive.designsystem.components.FileGridSkeleton
import com.tgdrive.designsystem.components.FileListSkeleton
import com.tgdrive.designsystem.components.TgGlass
import com.tgdrive.designsystem.editorial.EditorialEmptyState
import com.tgdrive.designsystem.theme.TgShapes
import com.tgdrive.designsystem.theme.TgTypography
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
fun FolderScreen(
    chatId: Long,
    title: String = "",
    initialFilter: FileFilter? = null,
    initialVirtualPath: String = "",
    onOpenVideo: (Long, Long) -> Unit,
    onOpenLocalVideo: (String) -> Unit = {},
    onOpenLocalPdf: (String, String) -> Unit = { _, _ -> },
    onOpenLocalText: (String, String) -> Unit = { _, _ -> },
    onOpenLocalHtml: (String, String) -> Unit = { _, _ -> },
    onPlayLocalAudio: (String, String) -> Unit = { _, _ -> },
    onOpenImage: (Long, Long) -> Unit = { _, _ -> },
    onOpenPdf: (Long, Long) -> Unit = { _, _ -> },
    onOpenZip: (Long, Long) -> Unit = { _, _ -> },
    onOpenText: (Long, Long) -> Unit = { _, _ -> },
    onOpenHtml: (Long, Long) -> Unit = { _, _ -> },
    onOpenTransfers: () -> Unit = {},
    onBack: () -> Unit,
    vm: FolderViewModel = hiltViewModel(),
) {
    LaunchedEffect(chatId) { vm.bind(chatId) }
    LaunchedEffect(chatId, initialFilter) {
        if (initialFilter != null) vm.setFileFilter(initialFilter)
    }
    LaunchedEffect(chatId, initialVirtualPath) {
        if (initialVirtualPath.isNotBlank()) {
            vm.openVirtualFolder(initialVirtualPath)
        }
    }

    val state by vm.state.collectAsStateWithLifecycle()
    val searchQuery by vm.searchQuery.collectAsStateWithLifecycle()
    val chatUploads by vm.chatUploads.collectAsStateWithLifecycle()
    val snackbarEvent by vm.snackbarEvent.collectAsStateWithLifecycle()
    val decryptedOpenEvent by vm.decryptedOpenEvent.collectAsStateWithLifecycle()
    val isSavedMessages by vm.isSavedMessages.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val focusManager = LocalFocusManager.current
    val haptics = LocalHapticFeedback.current
    val snackbarHostState = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    val undoLabel = stringResource(R.string.trash_undo)
    val noAppMsg = stringResource(R.string.browser_no_app_error)

    val selectionMode = state.selectedIds.isNotEmpty()
    var searchOpen by remember { mutableStateOf(false) }
    var detailsItem by remember { mutableStateOf<FileCacheEntity?>(null) }
    var showUploadMenu by remember { mutableStateOf(false) }
    var showSortMenu by remember { mutableStateOf(false) }
    var showOverflowMenu by remember { mutableStateOf(false) }
    var showMovePicker by remember { mutableStateOf(false) }
    var showCopyPicker by remember { mutableStateOf(false) }
    var moveFromDetails by remember { mutableStateOf(false) }
    var pendingNormalFolder by remember { mutableStateOf<Pair<Uri, String>?>(null) }
    var zipExcludesDraft by remember { mutableStateOf("") }
    var zipPartCapDraft by remember { mutableStateOf<Long?>(null) }
    var decryptedImageViewerPath by remember { mutableStateOf<String?>(null) }
    var batchExportDraft by remember { mutableStateOf<BatchExportDraft?>(null) }
    var showScannerDialog by remember { mutableStateOf(false) }
    var showNewSubfolderDialog by remember { mutableStateOf(false) }
    var renameFileTarget by remember { mutableStateOf<FileCacheEntity?>(null) }
    var deleteSubfolderTarget by remember { mutableStateOf<SubfolderDeleteStats?>(null) }
    var renameSubfolderTarget by remember { mutableStateOf<String?>(null) }
    var showSetFolderLockDialog by remember { mutableStateOf(false) }
    var showRemoveFolderLockDialog by remember { mutableStateOf(false) }
    var showShareFolderSheet by remember { mutableStateOf(false) }
    var removeFolderLockError by remember { mutableStateOf<String?>(null) }
    var lockPromptFired by remember(chatId) { mutableStateOf(false) }
    val lifecycleOwner = androidx.lifecycle.compose.LocalLifecycleOwner.current
    val folderLockTitle = stringResource(R.string.folders_lock_gate_title)
    val folderLockSubtitle = stringResource(R.string.folders_lock_gate_subtitle, title.ifBlank { stringResource(R.string.browser_folders) })

    SecureWindowEffect(enabled = state.isFolderLockedByPref)

    DisposableEffect(lifecycleOwner, state.isFolderLockRequired) {
        val observer = androidx.lifecycle.LifecycleEventObserver { _, event ->
            if (event == androidx.lifecycle.Lifecycle.Event.ON_STOP && state.isFolderLockRequired) {
                lockPromptFired = false
                vm.lockFolderView()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    LaunchedEffect(state.folderLockReady, state.isFolderLockRequired, state.isFolderUnlocked, state.canUseBiometricLock) {
        if (state.folderLockReady && state.isFolderLockRequired && !state.isFolderUnlocked && state.canUseBiometricLock && !lockPromptFired) {
            lockPromptFired = true
            context.findFolderFragmentActivity()?.let { activity ->
                vm.authenticateFolder(activity, folderLockTitle, folderLockSubtitle)
            }
        }
    }

    LaunchedEffect(snackbarEvent?.id) {
        val ev = snackbarEvent ?: return@LaunchedEffect
        val result = snackbarHostState.showSnackbar(
            message = ev.message,
            actionLabel = if (ev.canUndoTrash) undoLabel else null,
            duration = if (ev.canUndoTrash) SnackbarDuration.Long else SnackbarDuration.Short,
        )
        if (result == SnackbarResult.ActionPerformed && ev.canUndoTrash) {
            vm.undoLastTrash()
        }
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
        onNoAppFound = { vm.showSnackbar(noAppMsg) },
    )

    BackHandler(enabled = selectionMode || searchOpen || state.currentVirtualPath.isNotEmpty()) {
        when {
            selectionMode -> vm.clearSelection()
            searchOpen -> {
                searchOpen = false
                vm.setSearch("")
            }
            state.currentVirtualPath.isNotEmpty() -> {
                vm.navigateUpVirtualFolder()
            }
        }
    }

    val pickFilesLauncher =
        rememberLauncherForActivityResult(
            contract = ActivityResultContracts.OpenMultipleDocuments(),
        ) { uris: List<Uri> ->
            if (uris.isNotEmpty()) {
                uris.forEach { uri ->
                    try {
                        context.contentResolver.takePersistableUriPermission(
                            uri,
                            Intent.FLAG_GRANT_READ_URI_PERMISSION,
                        )
                    } catch (_: Throwable) {}
                }
                vm.prepareFileUploadReview(uris)
            }
        }

    val pickNormalFolderLauncher =
        rememberLauncherForActivityResult(
            contract = ActivityResultContracts.OpenDocumentTree(),
        ) { uri ->
            if (uri != null) {
                try {
                    context.contentResolver.takePersistableUriPermission(
                        uri,
                        Intent.FLAG_GRANT_READ_URI_PERMISSION,
                    )
                } catch (_: Throwable) {}
                val folderName = runCatching { DocumentFile.fromTreeUri(context, uri)?.name }.getOrNull()
                    ?: Uri.decode(uri.toString()).substringAfterLast(':').substringAfterLast('/').ifBlank { "Folder" }
                pendingNormalFolder = uri to folderName
            }
        }

    val pickZipFolderLauncher =
        rememberLauncherForActivityResult(
            contract = ActivityResultContracts.OpenDocumentTree(),
        ) { uri ->
            if (uri != null) {
                try {
                    context.contentResolver.takePersistableUriPermission(
                        uri,
                        Intent.FLAG_GRANT_READ_URI_PERMISSION,
                    )
                } catch (_: Throwable) {}
                val folderName = runCatching { DocumentFile.fromTreeUri(context, uri)?.name }.getOrNull()
                zipExcludesDraft = ""
                zipPartCapDraft = null
                vm.onZipFolderPicked(uri, folderName)
            }
        }

    Scaffold(
        containerColor = androidx.compose.ui.graphics.Color.Transparent,
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        snackbarHost = { SnackbarHost(snackbarHostState) },
        topBar = {
            TopAppBar(
                windowInsets = WindowInsets(0, 0, 0, 0),
                title = {
                    when {
                        selectionMode -> {
                            Text(
                                text = stringResource(R.string.browser_selected_count, state.selectedIds.size),
                                color = MaterialTheme.colorScheme.onSurface,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        searchOpen -> {
                            OutlinedTextField(
                                value = searchQuery,
                                onValueChange = vm::setSearch,
                                placeholder = { Text(stringResource(R.string.browser_search)) },
                                leadingIcon = { Icon(Icons.Filled.Search, contentDescription = null) },
                                trailingIcon = {
                                    if (searchQuery.isNotEmpty()) {
                                        IconButton(
                                            onClick = { vm.setSearch("") },
                                            modifier = Modifier.size(48.dp),
                                        ) {
                                            Icon(
                                                Icons.Filled.Close,
                                                contentDescription = stringResource(R.string.browser_clear),
                                            )
                                        }
                                    }
                                },
                                singleLine = true,
                                shape = TgShapes.Large,
                                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                                keyboardActions = KeyboardActions(onSearch = { focusManager.clearFocus() }),
                                modifier = Modifier.fillMaxWidth(),
                            )
                        }
                        else -> {
                            Text(
                                text = title.ifBlank { stringResource(R.string.browser_folders) },
                                color = MaterialTheme.colorScheme.onSurface,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                },
                navigationIcon = {
                    IconButton(
                        onClick = {
                            when {
                                selectionMode -> vm.clearSelection()
                                searchOpen -> {
                                    searchOpen = false
                                    vm.setSearch("")
                                }
                                else -> onBack()
                            }
                        },
                    ) {
                        Icon(
                            imageVector = if (selectionMode) Icons.Filled.Close else Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = stringResource(
                                if (selectionMode) R.string.browser_action_clear_selection else R.string.browser_back,
                            ),
                            tint = MaterialTheme.colorScheme.onSurface,
                        )
                    }
                },
                actions = {
                    if (selectionMode) {
                        IconButton(onClick = { vm.selectAll() }) {
                            Icon(
                                Icons.Filled.SelectAll,
                                contentDescription = stringResource(R.string.browser_action_select_all),
                                tint = MaterialTheme.colorScheme.onSurface,
                            )
                        }
                    } else {
                        if (!searchOpen) {
                            IconButton(onClick = { searchOpen = true }) {
                                Icon(
                                    Icons.Filled.Search,
                                    contentDescription = stringResource(R.string.browser_search),
                                    tint = MaterialTheme.colorScheme.onSurface,
                                )
                            }
                        }
                        Box {
                            IconButton(onClick = { showSortMenu = true }) {
                                Icon(
                                    Icons.Filled.Sort,
                                    contentDescription = stringResource(R.string.browser_action_sort),
                                    tint = MaterialTheme.colorScheme.onSurface,
                                )
                            }
                            DropdownMenu(expanded = showSortMenu, onDismissRequest = { showSortMenu = false }) {
                                FileSort.entries.forEach { sort ->
                                    DropdownMenuItem(
                                        text = { Text(sortLabel(sort)) },
                                        trailingIcon = {
                                            if (state.fileSort == sort) {
                                                Icon(
                                                    Icons.Filled.Check,
                                                    contentDescription = null,
                                                    tint = MaterialTheme.colorScheme.primary,
                                                )
                                            }
                                        },
                                        onClick = {
                                            vm.setFileSort(sort)
                                            showSortMenu = false
                                        },
                                    )
                                }
                            }
                        }
                        Box {
                            IconButton(onClick = { showOverflowMenu = true }) {
                                Icon(
                                    Icons.Filled.MoreVert,
                                    contentDescription = stringResource(R.string.browser_action_more),
                                    tint = MaterialTheme.colorScheme.onSurface,
                                )
                            }
                            DropdownMenu(expanded = showOverflowMenu, onDismissRequest = { showOverflowMenu = false }) {
                                DropdownMenuItem(
                                    text = {
                                        Text(
                                            stringResource(
                                                if (state.viewMode == FileViewMode.GRID) {
                                                    R.string.browser_view_list
                                                } else {
                                                    R.string.browser_view_grid
                                                },
                                            ),
                                        )
                                    },
                                    leadingIcon = {
                                        Icon(
                                            imageVector = if (state.viewMode == FileViewMode.GRID) {
                                                Icons.Filled.List
                                            } else {
                                                Icons.Filled.GridView
                                            },
                                            contentDescription = null,
                                        )
                                    },
                                    onClick = {
                                        showOverflowMenu = false
                                        vm.setViewMode(other(state.viewMode))
                                    },
                                )
                                DropdownMenuItem(
                                    text = { Text(stringResource(R.string.browser_action_refresh)) },
                                    leadingIcon = { Icon(Icons.Filled.Refresh, contentDescription = null) },
                                    onClick = {
                                        showOverflowMenu = false
                                        vm.refresh()
                                    },
                                )
                                DropdownMenuItem(
                                    text = {
                                        Text(
                                            stringResource(
                                                if (state.currentVirtualPath.isNotEmpty()) {
                                                    R.string.browser_export_subfolder_action
                                                } else {
                                                    R.string.browser_export_folder_action
                                                },
                                            ),
                                        )
                                    },
                                    leadingIcon = { Icon(Icons.Filled.Download, contentDescription = null) },
                                    onClick = {
                                        showOverflowMenu = false
                                        batchExportDraft = vm.prepareExportForFolder(title)
                                    },
                                )
                                DropdownMenuItem(
                                    text = {
                                        Text(
                                            stringResource(
                                                if (state.isFolderPinnedOffline) {
                                                    R.string.browser_unpin_folder_offline
                                                } else {
                                                    R.string.browser_pin_folder_offline
                                                },
                                            ),
                                        )
                                    },
                                    leadingIcon = {
                                        Icon(
                                            imageVector = if (state.isFolderPinnedOffline) {
                                                Icons.Filled.CloudDone
                                            } else {
                                                Icons.Filled.OfflinePin
                                            },
                                            contentDescription = null,
                                        )
                                    },
                                    onClick = {
                                        showOverflowMenu = false
                                        vm.toggleFolderPinnedOffline()
                                    },
                                )
                                DropdownMenuItem(
                                    text = { Text(stringResource(R.string.details_pin_home)) },
                                    leadingIcon = { Icon(Icons.Filled.PushPin, contentDescription = null) },
                                    onClick = {
                                        showOverflowMenu = false
                                        HomeShortcutHelper.pinFolderShortcut(
                                            context,
                                            chatId,
                                            title.ifBlank { "Folder $chatId" },
                                        )
                                    },
                                )
                                if (!isSavedMessages && !state.isReadOnlyMember) {
                                    DropdownMenuItem(
                                        text = { Text(stringResource(R.string.folder_share_team_drive)) },
                                        leadingIcon = { Icon(Icons.Filled.GroupAdd, contentDescription = null) },
                                        onClick = {
                                            showOverflowMenu = false
                                            showShareFolderSheet = true
                                        },
                                    )
                                }
                                if (state.folderLockReady) {
                                    DropdownMenuItem(
                                        text = {
                                            Text(
                                                stringResource(
                                                    if (state.isFolderLockedByPref) {
                                                        R.string.folders_unlock_remove
                                                    } else {
                                                        R.string.folders_lock
                                                    },
                                                ),
                                            )
                                        },
                                        leadingIcon = {
                                            Icon(
                                                imageVector = if (state.isFolderLockedByPref) {
                                                    Icons.Filled.Lock
                                                } else {
                                                    Icons.Filled.LockOpen
                                                },
                                                contentDescription = null,
                                            )
                                        },
                                        onClick = {
                                            showOverflowMenu = false
                                            if (state.isFolderLockedByPref) {
                                                removeFolderLockError = null
                                                showRemoveFolderLockDialog = true
                                            } else if (
                                                state.hasAccessPassword ||
                                                (state.accessLockBiometricEnabled && state.biometricAvailable)
                                            ) {
                                                vm.setCurrentFolderLocked(true)
                                            } else {
                                                showSetFolderLockDialog = true
                                            }
                                        },
                                    )
                                }
                            }
                        }
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = androidx.compose.ui.graphics.Color.Transparent, scrolledContainerColor = com.tgdrive.designsystem.components.TgGlass.elevatedSurfaceColor,
                    titleContentColor = MaterialTheme.colorScheme.onSurface,
                    navigationIconContentColor = MaterialTheme.colorScheme.onSurface,
                    actionIconContentColor = MaterialTheme.colorScheme.onSurface,
                ),
            )
        },
        bottomBar = {
            if (selectionMode) {
                val hasSelectedEncrypted = state.items.any {
                    it.messageId in state.selectedIds && BackupCrypto.isEncryptedFileName(it.fileName)
                }
                val ro = state.isReadOnlyMember
                FolderMultiSelectBottomBar(
                    hasSelectedEncrypted = hasSelectedEncrypted,
                    onDownload = { vm.downloadAllSelected() },
                    onSaveToFolder = {
                        batchExportDraft = vm.prepareExportForSelection(title)
                    },
                    onDecrypt = {
                        batchExportDraft = vm.prepareExportForSelection(title)
                    },
                    onStar = if (ro) null else ({ vm.starSelected() }),
                    onPinOffline = { vm.pinSelectedOffline() },
                    onExportZip = { vm.exportSelectedAsLocalZip() },
                    onMove = if (ro) {
                        null
                    } else {
                        {
                            moveFromDetails = false
                            showMovePicker = true
                        }
                    },
                    onDelete = if (ro) null else ({ vm.deleteSelected() }),
                )
            }
        },
        floatingActionButton = {
            if (!selectionMode && !state.isReadOnlyMember && state.folderLockReady && (!state.isFolderLockRequired || state.isFolderUnlocked)) {
                Box {
                    AuroraFloatingActionButton(
                        icon = Icons.Filled.Add,
                        contentDescription = stringResource(R.string.browser_action_upload),
                        onClick = { showUploadMenu = true },
                    )
                    DropdownMenu(expanded = showUploadMenu, onDismissRequest = { showUploadMenu = false }) {
                        DropdownMenuItem(
                            text = { Text(stringResource(R.string.browser_upload_files)) },
                            onClick = {
                                showUploadMenu = false
                                pickFilesLauncher.launch(arrayOf("*/*"))
                            },
                            leadingIcon = { Icon(Icons.Filled.InsertDriveFile, contentDescription = null) },
                        )
                        DropdownMenuItem(
                            text = { Text(stringResource(R.string.browser_scan_document)) },
                            onClick = {
                                showUploadMenu = false
                                showScannerDialog = true
                            },
                            leadingIcon = { Icon(Icons.Filled.DocumentScanner, contentDescription = null) },
                        )
                        DropdownMenuItem(
                            text = { Text(stringResource(R.string.browser_upload_folder)) },
                            onClick = {
                                showUploadMenu = false
                                pickNormalFolderLauncher.launch(null)
                            },
                            leadingIcon = { Icon(Icons.Filled.CreateNewFolder, contentDescription = null) },
                        )
                        DropdownMenuItem(
                            text = { Text(stringResource(R.string.browser_upload_zip)) },
                            onClick = {
                                showUploadMenu = false
                                pickZipFolderLauncher.launch(null)
                            },
                            leadingIcon = { Icon(Icons.Filled.FolderZip, contentDescription = null) },
                        )
                        DropdownMenuItem(
                            text = { Text(stringResource(R.string.browser_new_subfolder)) },
                            onClick = {
                                showUploadMenu = false
                                showNewSubfolderDialog = true
                            },
                            leadingIcon = { Icon(Icons.Filled.CreateNewFolder, contentDescription = null) },
                        )
                    }
                }
            }
        },
    ) { padding ->
        if (!state.folderLockReady) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(padding),
                contentAlignment = Alignment.Center,
            ) {
                CircularProgressIndicator()
            }
        } else if (state.isFolderLockRequired && !state.isFolderUnlocked) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(padding)
            ) {
                AccessLockGate(
                    title = folderLockTitle,
                    subtitle = folderLockSubtitle,
                    hasPassword = state.hasAccessPassword,
                    canUseBiometric = state.canUseBiometricLock,
                    error = state.lockError,
                    onVerifyPassword = vm::unlockFolderWithPassword,
                    onUseBiometric = {
                        vm.clearLockError()
                        context.findFolderFragmentActivity()?.let { activity ->
                            vm.authenticateFolder(activity, folderLockTitle, folderLockSubtitle)
                        }
                    },
                )
            }
        } else {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
        ) {
            if (state.isReadOnlyMember) {
                Surface(
                    color = MaterialTheme.colorScheme.secondaryContainer,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(
                        text = stringResource(R.string.folder_read_only_member_banner),
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSecondaryContainer,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                    )
                }
            }
            val gridState = rememberLazyGridState()
            val listState = rememberLazyListState()
            var prevViewMode by remember(chatId) { mutableStateOf(state.viewMode) }

            LaunchedEffect(state.viewMode) {
                if (prevViewMode != state.viewMode) {
                    val targetIdx = if (state.viewMode == FileViewMode.LIST) {
                        gridState.firstVisibleItemIndex
                    } else {
                        listState.firstVisibleItemIndex
                    }
                    if (targetIdx > 0) {
                        if (state.viewMode == FileViewMode.LIST) {
                            listState.scrollToItem(targetIdx)
                        } else {
                            gridState.scrollToItem(targetIdx)
                        }
                    }
                    prevViewMode = state.viewMode
                }
            }

            if (chatUploads.isNotEmpty()) {
                UploadsStrip(
                    uploads = chatUploads,
                    onPause = vm::pauseUpload,
                    onResume = vm::resumeUpload,
                    onCancel = vm::cancelUpload,
                    onRetry = vm::retryUpload,
                    onClear = vm::clearFinishedUploads,
                    onOpenTransfers = onOpenTransfers,
                )
            }

            state.batchDecryptProgress?.let { (done, total) ->
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(MaterialTheme.colorScheme.surfaceContainer)
                        .padding(horizontal = 16.dp, vertical = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Text(
                        text = stringResource(R.string.browser_batch_decrypt_progress, done, total),
                        style = TgTypography.Caption,
                        color = MaterialTheme.colorScheme.primary,
                    )
                    LinearProgressIndicator(
                        progress = { if (total > 0) (done.toFloat() / total.toFloat()).coerceIn(0f, 1f) else 0f },
                        modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(4.dp)),
                    )
                }
            }

            state.error?.let { err ->
                ErrorBanner(
                    error = err,
                    onDismiss = vm::clearError,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                    dismissContentDescription = stringResource(R.string.browser_dismiss),
                )
            }

            if (!selectionMode) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    // Segmented Grid / List glass toggle pill
                    Surface(
                        shape = TgShapes.Pill,
                        color = TgGlass.surfaceColor,
                        border = BorderStroke(1.dp, TgGlass.borderBrush),
                    ) {
                        Row(
                            modifier = Modifier.padding(3.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            val isGrid = state.viewMode == FileViewMode.GRID
                            Box(
                                modifier = Modifier
                                    .size(40.dp)
                                    .clip(CircleShape)
                                    .background(
                                        if (isGrid) TgGlass.primaryGradientBrush else SolidColor(Color.Transparent),
                                    )
                                    .clickable(role = Role.Tab) { vm.setViewMode(FileViewMode.GRID) },
                                contentAlignment = Alignment.Center,
                            ) {
                                Icon(
                                    Icons.Filled.GridView,
                                    contentDescription = stringResource(R.string.browser_view_grid),
                                    tint = if (isGrid) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.size(18.dp),
                                )
                            }
                            Box(
                                modifier = Modifier
                                    .size(40.dp)
                                    .clip(CircleShape)
                                    .background(
                                        if (!isGrid) TgGlass.primaryGradientBrush else SolidColor(Color.Transparent),
                                    )
                                    .clickable(role = Role.Tab) { vm.setViewMode(FileViewMode.LIST) },
                                contentAlignment = Alignment.Center,
                            ) {
                                Icon(
                                    Icons.Filled.List,
                                    contentDescription = stringResource(R.string.browser_view_list),
                                    tint = if (!isGrid) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.size(18.dp),
                                )
                            }
                        }
                    }
                    // Frosted Sort Pill
                    Surface(
                        shape = TgShapes.Pill,
                        color = TgGlass.surfaceColor,
                        border = BorderStroke(1.dp, TgGlass.borderBrush),
                        modifier = Modifier
                            .heightIn(min = 46.dp)
                            .clip(TgShapes.Pill)
                            .clickable(role = Role.Button) { showSortMenu = true },
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Icon(
                                Icons.Filled.Sort,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(16.dp),
                            )
                            Text(
                                text = sortLabel(state.fileSort),
                                style = TgTypography.Display.labelMedium,
                                color = MaterialTheme.colorScheme.onSurface,
                                fontWeight = FontWeight.Medium,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                    Spacer(Modifier.weight(1f))
                    if (!searchOpen) {
                        Surface(
                            shape = CircleShape,
                            color = TgGlass.surfaceColor,
                            border = BorderStroke(1.dp, TgGlass.borderBrush),
                        ) {
                            IconButton(
                                onClick = { searchOpen = true },
                                modifier = Modifier.size(48.dp),
                            ) {
                                Icon(
                                    Icons.Filled.Search,
                                    contentDescription = stringResource(R.string.browser_search),
                                    tint = MaterialTheme.colorScheme.onSurface,
                                    modifier = Modifier.size(19.dp),
                                )
                            }
                        }
                    }
                }
                FilterChipsRow(current = state.fileFilter, onPick = vm::setFileFilter)
            }

            if (state.currentVirtualPath.isNotEmpty()) {
                val ro = state.isReadOnlyMember
                VirtualBreadcrumbBar(
                    virtualPath = state.currentVirtualPath,
                    onNavigate = vm::openVirtualFolder,
                    onRefresh = vm::refresh,
                    onExportCurrent = {
                        batchExportDraft = vm.prepareExportForSubfolder(state.currentVirtualPath)
                    },
                    onRenameCurrent = if (ro) null else ({ renameSubfolderTarget = state.currentVirtualPath }),
                    onDeleteCurrent = if (ro) {
                        null
                    } else {
                        { deleteSubfolderTarget = vm.computeSubfolderStats(state.currentVirtualPath) }
                    },
                )
            }

            if (state.syncingHistory) {
                LinearProgressIndicator(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(2.dp),
                    color = MaterialTheme.colorScheme.primary,
                    trackColor = MaterialTheme.colorScheme.surfaceContainer,
                )
            }

            if (state.activeBulkDeletes.isNotEmpty()) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 4.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .background(MaterialTheme.colorScheme.surfaceContainer)
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    for (job in state.activeBulkDeletes) {
                        val verb = stringResource(
                            if (job.permanent) {
                                R.string.bulk_delete_verb_permanent
                            } else {
                                R.string.bulk_delete_verb_trash
                            },
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = "$verb \"${job.label}\": ${job.completed} / ${job.total}",
                                style = TgTypography.Display.bodySmall,
                                color = MaterialTheme.colorScheme.onSurface,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f),
                            )
                            IconButton(
                                onClick = { vm.cancelBulkDelete(job.id) },
                                modifier = Modifier.size(48.dp),
                            ) {
                                Icon(
                                    imageVector = Icons.Filled.Close,
                                    contentDescription = stringResource(R.string.browser_upload_stop),
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.size(18.dp),
                                )
                            }
                        }
                        val frac = (job.completed.toFloat() / job.total.coerceAtLeast(1)).coerceIn(0f, 1f)
                        LinearProgressIndicator(
                            progress = { frac },
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                }
            }

            if (state.childVirtualFolders.isNotEmpty()) {
                val ro = state.isReadOnlyMember
                VirtualSubfoldersRow(
                    currentVirtualPath = state.currentVirtualPath,
                    subfolders = state.childVirtualFolders,
                    thumbItemsByFolder = state.childVirtualFolderThumbs,
                    encryptedPreviewFingerprint = state.encryptedPreviewFingerprint,
                    thumbRefreshNonce = state.thumbRefreshNonce,
                    thumbReadyVersions = state.thumbReadyVersions,
                    onOpenSubfolder = vm::openVirtualFolder,
                    onExportSubfolder = { path -> batchExportDraft = vm.prepareExportForSubfolder(path) },
                    onRenameSubfolder = if (ro) null else ({ path -> renameSubfolderTarget = path }),
                    onDeleteSubfolder = if (ro) {
                        null
                    } else {
                        { path -> deleteSubfolderTarget = vm.computeSubfolderStats(path) }
                    },
                    onRetryThumb = vm::requestSubfolderThumb,
                )
            }

            PullToRefreshBox(
                isRefreshing = state.refreshing,
                onRefresh = { vm.refresh() },
                modifier = Modifier.weight(1f),
            ) {
                if (state.items.isEmpty() && (state.loading || state.refreshing)) {
                    if (state.viewMode == FileViewMode.GRID) {
                        FileGridSkeleton()
                    } else {
                        FileListSkeleton()
                    }
                } else if (state.items.isEmpty()) {
                    val hasFilter = state.search.isNotBlank() || state.fileFilter != FileFilter.ALL
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .verticalScroll(rememberScrollState()),
                        contentAlignment = Alignment.Center,
                    ) {
                        if (hasFilter) {
                            EditorialEmptyState(
                                icon = Icons.Filled.Search,
                                title = stringResource(R.string.browser_empty_filtered),
                                description = stringResource(R.string.browser_empty_filtered_desc),
                                actionLabel = stringResource(R.string.browser_clear_filters),
                                onAction = {
                                    searchOpen = false
                                    vm.setSearch("")
                                    vm.setFileFilter(FileFilter.ALL)
                                },
                            )
                        } else if (state.childVirtualFolders.isNotEmpty()) {
                            Column(
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(8.dp),
                                modifier = Modifier.padding(horizontal = 24.dp),
                            ) {
                                Text(
                                    text = stringResource(R.string.browser_subfolder_empty_files_hint),
                                    style = TgTypography.Display.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                                if (state.hasMoreMessages) {
                                    TextButton(
                                        onClick = { vm.loadMore() },
                                        enabled = !state.loading,
                                    ) {
                                        Text(stringResource(R.string.browser_load_older_files))
                                    }
                                }
                            }
                        } else {
                            EditorialEmptyState(
                                icon = Icons.Filled.InsertDriveFile,
                                title = stringResource(R.string.browser_empty_folder),
                                description = stringResource(R.string.browser_empty_folder_desc),
                            )
                        }
                    }
                } else {
                    when (state.viewMode) {
                        FileViewMode.GRID ->
                            FileGrid(
                                items = state.items,
                                encryptedPreviewFingerprint = state.encryptedPreviewFingerprint,
                                thumbRefreshNonce = state.thumbRefreshNonce,
                                thumbReadyVersions = state.thumbReadyVersions,
                                cachedMessageIds = state.cachedMessageIds,
                                selectedIds = state.selectedIds,
                                gridState = gridState,
                                onRequestThumbnail = vm::requestThumbnail,
                                onLongClick = { id ->
                                    haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                                    vm.toggleSelection(id)
                                },
                                onClick = { id ->
                                    if (selectionMode) {
                                        vm.toggleSelection(id)
                                    } else {
                                        handleFileTap(
                                            messageId = id,
                                            items = state.items,
                                            vm = vm,
                                            onOpenVideo = onOpenVideo,
                                            onOpenImage = onOpenImage,
                                            onOpenPdf = onOpenPdf,
                                            onOpenZip = onOpenZip,
                                            onOpenText = onOpenText,
                                            onOpenHtml = onOpenHtml,
                                            context = context,
                                            noAppMessage = noAppMsg,
                                        )
                                    }
                                },
                                onMoreClick = { id ->
                                    state.items.find { it.messageId == id }?.let { detailsItem = it }
                                },
                                onLoadMore = { vm.loadMore() },
                                isLoadingMore = state.loading,
                            )
                        FileViewMode.LIST ->
                            FileList(
                                items = state.items,
                                encryptedPreviewFingerprint = state.encryptedPreviewFingerprint,
                                thumbRefreshNonce = state.thumbRefreshNonce,
                                thumbReadyVersions = state.thumbReadyVersions,
                                cachedMessageIds = state.cachedMessageIds,
                                selectedIds = state.selectedIds,
                                listState = listState,
                                onRequestThumbnail = vm::requestThumbnail,
                                onLongClick = { id ->
                                    haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                                    vm.toggleSelection(id)
                                },
                                onClick = { id ->
                                    if (selectionMode) {
                                        vm.toggleSelection(id)
                                    } else {
                                        handleFileTap(
                                            messageId = id,
                                            items = state.items,
                                            vm = vm,
                                            onOpenVideo = onOpenVideo,
                                            onOpenImage = onOpenImage,
                                            onOpenPdf = onOpenPdf,
                                            onOpenZip = onOpenZip,
                                            onOpenText = onOpenText,
                                            onOpenHtml = onOpenHtml,
                                            context = context,
                                            noAppMessage = noAppMsg,
                                        )
                                    }
                                },
                                onMoreClick = { id ->
                                    state.items.find { it.messageId == id }?.let { detailsItem = it }
                                },
                                onLoadMore = { vm.loadMore() },
                                isLoadingMore = state.loading,
                            )
                    }
                }
            }
        }
        }
    }

    if (showScannerDialog) {
        DocumentScannerDialog(
            onDismiss = { showScannerDialog = false },
            onPdfReady = { pdfUri ->
                showScannerDialog = false
                vm.prepareFileUploadReview(listOf(pdfUri))
            },
        )
    }

    if (state.pendingReviewFiles.isNotEmpty()) {
        FileUploadReviewDialog(
            initialFiles = state.pendingReviewFiles,
            onDismiss = vm::dismissFileUploadReview,
            onConfirm = vm::confirmFileReview,
            defaultWifiOnly = state.manualUploadWifiOnly,
            hasSavedPassphrase = state.hasSavedBackupPassphrase,
            onSavePassphrase = vm::saveVaultPassphrase,
        )
    }

    pendingNormalFolder?.let { (folderUri, folderName) ->
        FolderNormalUploadDialog(
            folderName = folderName,
            defaultWifiOnly = state.manualUploadWifiOnly,
            hasSavedPassphrase = state.hasSavedBackupPassphrase,
            onSavePassphrase = vm::saveVaultPassphrase,
            onDismiss = { pendingNormalFolder = null },
            onConfirm = { options ->
                pendingNormalFolder = null
                vm.uploadFolderAsNormal(folderUri, options)
            },
        )
    }

    state.pendingZipTreeUri?.let { treeUri ->
        ZipUploadOptionsDialog(
            initialName = state.pendingZipFolderName,
            summary = state.zipPreviewSummary,
            summaryLoading = state.zipPreviewLoading,
            defaultWifiOnly = state.manualUploadWifiOnly,
            hasSavedPassphrase = state.hasSavedBackupPassphrase,
            onSavePassphrase = vm::saveVaultPassphrase,
            onExcludePatternsChanged = { pat ->
                zipExcludesDraft = pat
                vm.inspectZipFolder(treeUri, pat, zipPartCapDraft)
            },
            onMaxPartSizeChanged = { cap ->
                zipPartCapDraft = cap
                vm.inspectZipFolder(treeUri, zipExcludesDraft, cap)
            },
            onDismiss = vm::dismissZipDialog,
            onConfirm = vm::confirmZipFolderUpload,
        )
    }

    BatchExportHost(
        draft = batchExportDraft,
        batchExportManager = vm.batchExportManager,
        onClearDraft = { batchExportDraft = null },
        onExportStarted = { vm.clearSelection() },
    )

    state.decryptDialog?.let { dlg ->
        DecryptFileDialog(
            fileName = dlg.item.fileName,
            detectedFormat = dlg.format,
            hasSavedBackupPassphrase = state.hasSavedBackupPassphrase,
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

    detailsItem?.let { item ->
        val isEncryptedTgenc = BackupCrypto.isEncryptedFileName(item.fileName)
        val ro = state.isReadOnlyMember
        FileDetailsSheet(
            item = item,
            isDownloaded = vm.getLocalPath(item.messageId) != null,
            isPinnedOffline = item.isPinnedOffline,
            onDownload = {
                vm.downloadFile(item)
                vm.showSnackbar(context.getString(R.string.browser_downloading_file, item.fileName))
            },
            onCopyToDownloads = { vm.copyToDownloads(item.messageId) },
            onMove = if (ro) {
                null
            } else {
                {
                    vm.clearSelection()
                    vm.toggleSelection(item.messageId)
                    moveFromDetails = true
                    showMovePicker = true
                }
            },
            onDelete = if (ro) null else ({ vm.deleteSingle(item.messageId) }),
            onToggleStar = if (ro) null else ({ vm.toggleStar(item.messageId) }),
            onTogglePinOffline = { vm.togglePinOffline(item) },
            onShareLink = if (isSavedMessages) null else ({ vm.shareLink(item) }),
            onDecrypt = if (isEncryptedTgenc) ({ vm.startDecryptFlow(item) }) else null,
            onSaveNote = if (ro) null else ({ note -> vm.updateUserNote(item, note) }),
            onToggleLock = if (ro) null else ({ vm.setItemLocked(item, !item.isLocked) }),
            onRename = if (ro) null else ({ renameFileTarget = item }),
            onMoveSubfolder = if (ro) {
                null
            } else {
                {
                    vm.clearSelection()
                    vm.toggleSelection(item.messageId)
                    moveFromDetails = true
                    showMovePicker = true
                }
            },
            onMakeCopy = if (ro) {
                null
            } else {
                {
                    vm.clearSelection()
                    vm.toggleSelection(item.messageId)
                    moveFromDetails = true
                    showCopyPicker = true
                }
            },
            onPinToHomeScreen = {
                HomeShortcutHelper.pinFileShortcut(context, item.chatId, item.messageId, item.fileName)
            },
            onSendCopy = if (isEncryptedTgenc) null else ({ vm.sendCopy(item, context) }),
            onDismiss = { detailsItem = null },
        )
    }

    if (showNewSubfolderDialog) {
        var folderNameDraft by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { showNewSubfolderDialog = false },
            shape = TgShapes.XXLarge,
            containerColor = MaterialTheme.colorScheme.surfaceContainer,
            title = { Text(stringResource(R.string.browser_new_subfolder)) },
            text = {
                OutlinedTextField(
                    value = folderNameDraft,
                    onValueChange = { folderNameDraft = it },
                    label = { Text(stringResource(R.string.browser_new_subfolder_hint)) },
                    singleLine = true,
                    shape = TgShapes.Large,
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                    keyboardActions = KeyboardActions(
                        onDone = {
                            if (folderNameDraft.isNotBlank()) {
                                vm.createVirtualFolder(folderNameDraft)
                                showNewSubfolderDialog = false
                            }
                        },
                    ),
                    modifier = Modifier.fillMaxWidth(),
                )
            },
            confirmButton = {
                TextButton(
                    enabled = folderNameDraft.isNotBlank(),
                    modifier = Modifier.heightIn(min = 48.dp),
                    onClick = {
                        vm.createVirtualFolder(folderNameDraft)
                        showNewSubfolderDialog = false
                    },
                ) {
                    Text(stringResource(R.string.folders_create_action))
                }
            },
            dismissButton = {
                TextButton(
                    onClick = { showNewSubfolderDialog = false },
                    modifier = Modifier.heightIn(min = 48.dp),
                ) {
                    Text(stringResource(R.string.browser_cancel))
                }
            },
        )
    }

    renameSubfolderTarget?.let { oldPath ->
        val oldLeaf = oldPath.substringAfterLast('/')
        var draft by remember(oldPath) { mutableStateOf(oldLeaf) }
        val trimmed = draft.trim()
        AlertDialog(
            onDismissRequest = { renameSubfolderTarget = null },
            shape = TgShapes.XXLarge,
            containerColor = MaterialTheme.colorScheme.surfaceContainer,
            title = { Text(stringResource(R.string.browser_subfolder_rename_title)) },
            text = {
                OutlinedTextField(
                    value = draft,
                    onValueChange = { draft = it },
                    label = { Text(stringResource(R.string.browser_new_subfolder_hint)) },
                    singleLine = true,
                    shape = TgShapes.Large,
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                    keyboardActions = KeyboardActions(
                        onDone = {
                            if (trimmed.isNotEmpty() && trimmed != oldLeaf) {
                                vm.renameVirtualFolder(oldPath, trimmed)
                                renameSubfolderTarget = null
                            }
                        },
                    ),
                    modifier = Modifier.fillMaxWidth(),
                )
            },
            confirmButton = {
                TextButton(
                    enabled = trimmed.isNotEmpty() && trimmed != oldLeaf,
                    modifier = Modifier.heightIn(min = 48.dp),
                    onClick = {
                        vm.renameVirtualFolder(oldPath, trimmed)
                        renameSubfolderTarget = null
                    },
                ) {
                    Text(stringResource(R.string.folders_rename))
                }
            },
            dismissButton = {
                TextButton(
                    onClick = { renameSubfolderTarget = null },
                    modifier = Modifier.heightIn(min = 48.dp),
                ) {
                    Text(stringResource(R.string.browser_cancel))
                }
            },
        )
    }

    deleteSubfolderTarget?.let { stats ->
        AlertDialog(
            onDismissRequest = { deleteSubfolderTarget = null },
            shape = TgShapes.XXLarge,
            containerColor = MaterialTheme.colorScheme.surfaceContainer,
            title = { Text(stringResource(R.string.browser_subfolder_delete_title, stats.displayName)) },
            text = {
                Text(
                    if (stats.fileCount == 0 && stats.nestedSubfolderCount == 0) {
                        stringResource(R.string.browser_subfolder_delete_empty_desc)
                    } else {
                        stringResource(
                            R.string.browser_subfolder_delete_desc,
                            stats.fileCount,
                            stats.nestedSubfolderCount,
                        )
                    },
                )
            },
            confirmButton = {
                Column(horizontalAlignment = Alignment.End) {
                    if (stats.fileCount > 0) {
                        TextButton(
                            modifier = Modifier.heightIn(min = 48.dp),
                            onClick = {
                                val targetPath = stats.virtualPath
                                deleteSubfolderTarget = null
                                vm.deleteVirtualFolder(targetPath, permanent = false)
                            },
                        ) {
                            Text(stringResource(R.string.browser_subfolder_move_trash))
                        }
                        TextButton(
                            modifier = Modifier.heightIn(min = 48.dp),
                            onClick = {
                                val targetPath = stats.virtualPath
                                deleteSubfolderTarget = null
                                vm.deleteVirtualFolder(targetPath, permanent = true)
                            },
                        ) {
                            Text(
                                text = stringResource(R.string.browser_subfolder_delete_forever),
                                color = MaterialTheme.colorScheme.error,
                            )
                        }
                    } else {
                        TextButton(
                            onClick = {
                                val targetPath = stats.virtualPath
                                deleteSubfolderTarget = null
                                vm.deleteVirtualFolder(targetPath, permanent = false)
                            },
                        ) {
                            Text(
                                text = stringResource(R.string.browser_subfolder_remove_empty),
                                color = MaterialTheme.colorScheme.error,
                            )
                        }
                    }
                }
            },
            dismissButton = {
                TextButton(onClick = { deleteSubfolderTarget = null }) {
                    Text(stringResource(R.string.browser_cancel))
                }
            },
        )
    }

    renameFileTarget?.let { target ->
        FileRenameDialog(
            currentName = target.fileName,
            confirmLabel = stringResource(R.string.folders_rename),
            onDismiss = { renameFileTarget = null },
            onConfirm = { trimmed ->
                vm.renameFile(target.messageId, trimmed)
                renameFileTarget = null
            },
        )
    }

    if (showMovePicker) {
        MoveToFolderSheet(
            isCopy = false,
            initialChatId = chatId,
            loadFolders = { vm.listFoldersForMove() },
            loadSubfolders = { targetCid -> vm.loadSubfoldersForChat(targetCid) },
            onCreateSubfolder = { targetCid, fullPath -> vm.createSubfolderInChat(targetCid, fullPath) },
            onConfirm = { targetCid, targetVpath ->
                showMovePicker = false
                moveFromDetails = false
                vm.moveSelectedToTarget(targetCid, targetVpath)
            },
            onDismiss = {
                showMovePicker = false
                if (moveFromDetails) {
                    vm.clearSelection()
                    moveFromDetails = false
                }
            },
        )
    }

    if (showCopyPicker) {
        MoveToFolderSheet(
            isCopy = true,
            initialChatId = chatId,
            loadFolders = { vm.listFoldersForMove() },
            loadSubfolders = { targetCid -> vm.loadSubfoldersForChat(targetCid) },
            onCreateSubfolder = { targetCid, fullPath -> vm.createSubfolderInChat(targetCid, fullPath) },
            onConfirm = { targetCid, targetVpath ->
                showCopyPicker = false
                moveFromDetails = false
                vm.copySelectedToTarget(targetCid, targetVpath)
            },
            onDismiss = {
                showCopyPicker = false
                if (moveFromDetails) {
                    vm.clearSelection()
                    moveFromDetails = false
                }
            },
        )
    }

    if (showSetFolderLockDialog) {
        SetAccessPasswordDialog(
            title = stringResource(R.string.access_lock_setup_title),
            subtitle = stringResource(R.string.access_lock_setup_subtitle),
            hasExistingPassword = state.hasAccessPassword,
            biometricAvailable = state.biometricAvailable,
            biometricEnabled = state.accessLockBiometricEnabled,
            onSave = { newPass, bioEnabled ->
                vm.configureFolderAccessLock(
                    newPassword = newPass,
                    biometricEnabled = bioEnabled,
                    lockCurrentFolder = true,
                )
                showSetFolderLockDialog = false
            },
            onDismiss = { showSetFolderLockDialog = false },
        )
    }

    if (showRemoveFolderLockDialog) {
        val folderDisplayTitle = title.ifBlank { stringResource(R.string.browser_folders) }
        val wrongPwdMsg = stringResource(R.string.access_lock_wrong_password)
        ConfirmAccessUnlockDialog(
            title = stringResource(R.string.folders_lock_remove_title),
            subtitle = stringResource(R.string.folders_lock_remove_subtitle, folderDisplayTitle),
            hasPassword = state.hasAccessPassword,
            canUseBiometric = state.canUseBiometricLock,
            error = removeFolderLockError,
            onVerifyPassword = { candidate ->
                scope.launch {
                    if (vm.verifyAccessPassword(candidate)) {
                        vm.setCurrentFolderLocked(false)
                        showRemoveFolderLockDialog = false
                        removeFolderLockError = null
                    } else {
                        val remMs = vm.accessLockoutRemainingMs()
                        removeFolderLockError = if (remMs > 0L) {
                            val secs = ((remMs + 999L) / 1000L).coerceAtLeast(1L)
                            context.getString(R.string.access_lock_locked_out, secs)
                        } else {
                            wrongPwdMsg
                        }
                    }
                }
            },
            onUseBiometric = {
                context.findFolderFragmentActivity()?.let { act ->
                    vm.authenticateRemoveLock(
                        activity = act,
                        title = context.getString(R.string.folders_lock_remove_title),
                        subtitle = context.getString(R.string.folders_lock_remove_subtitle, folderDisplayTitle),
                        onSuccess = {
                            vm.setCurrentFolderLocked(false)
                            showRemoveFolderLockDialog = false
                            removeFolderLockError = null
                        },
                        onError = { msg -> removeFolderLockError = msg },
                    )
                }
            },
            onDismiss = {
                showRemoveFolderLockDialog = false
                removeFolderLockError = null
            },
        )
    }

    if (showShareFolderSheet) {
        ShareFolderSheet(
            folderName = title.ifBlank { "Folder $chatId" },
            accessRole = state.folderAccessRole,
            inviteLink = state.folderInviteLink,
            computeDispatcher = vm.defaultDispatcher,
            onGenerateInviteLink = vm::generateFolderInviteLink,
            onDismiss = { showShareFolderSheet = false },
        )
    }
}

private tailrec fun Context.findFolderFragmentActivity(): androidx.fragment.app.FragmentActivity? = when (this) {
    is androidx.fragment.app.FragmentActivity -> this
    is android.content.ContextWrapper -> baseContext.findFolderFragmentActivity()
    else -> null
}

