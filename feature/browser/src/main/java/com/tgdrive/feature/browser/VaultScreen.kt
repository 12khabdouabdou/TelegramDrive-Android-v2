package com.tgdrive.feature.browser

import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items as lazyListItems
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Sort
import androidx.compose.material.icons.automirrored.filled.ViewList
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.FolderZip
import androidx.compose.material.icons.filled.GridView
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.InsertDriveFile
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.LockOpen
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Movie
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.PictureAsPdf
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Security
import androidx.compose.material.icons.filled.SelectAll
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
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
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import androidx.fragment.app.FragmentActivity
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.tgdrive.core.common.FileBucket
import com.tgdrive.core.common.Log
import com.tgdrive.core.common.classifyFile
import com.tgdrive.core.common.toHumanSize
import com.tgdrive.core.common.toLocalShort
import com.tgdrive.core.datastore.FileSort
import com.tgdrive.core.datastore.FileViewMode
import com.tgdrive.core.db.entity.FileCacheEntity
import com.tgdrive.core.security.BackupCrypto
import com.tgdrive.core.ui.DecryptFileDialog
import com.tgdrive.core.ui.ImageViewer
import com.tgdrive.core.ui.SecureWindowEffect
import com.tgdrive.designsystem.editorial.EditorialEmptyState
import com.tgdrive.designsystem.theme.TgShapes
import com.tgdrive.designsystem.theme.TgTypography
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
fun VaultScreen(
    onBack: () -> Unit,
    onOpenZip: (Long) -> Unit = {},
    onOpenVideo: (Long, Long) -> Unit = { _, _ -> },
    onOpenImage: (Long, Long) -> Unit = { _, _ -> },
    onOpenPdf: (Long, Long) -> Unit = { _, _ -> },
    onOpenText: (Long, Long) -> Unit = { _, _ -> },
    onOpenLocalVideo: (String) -> Unit = {},
    onOpenLocalPdf: (String, String) -> Unit = { _, _ -> },
    onOpenLocalText: (String, String) -> Unit = { _, _ -> },
    onPlayLocalAudio: (String, String) -> Unit = { _, _ -> },
    vm: VaultViewModel = hiltViewModel(),
) {
    val state by vm.state.collectAsStateWithLifecycle()
    val searchQuery by vm.searchQuery.collectAsStateWithLifecycle()
    val snackbarMsg by vm.snackbar.collectAsStateWithLifecycle()
    val decryptedOpenEvent by vm.decryptedOpenEvent.collectAsStateWithLifecycle()
    val externalOpenEvent by vm.externalOpenEvent.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val haptics = LocalHapticFeedback.current
    val snackbarHostState = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    val selectionMode = state.selectedIds.isNotEmpty()
    var decryptedImageViewerPath by remember { mutableStateOf<String?>(null) }
    var showBatchDecryptDialog by remember { mutableStateOf(false) }
    var showPassphraseDialog by remember { mutableStateOf(false) }
    var showVaultLockDialog by remember { mutableStateOf(false) }
    var showRamGallery by remember { mutableStateOf(false) }
    var showDeleteSelectedConfirm by remember { mutableStateOf(false) }
    var showSortMenu by remember { mutableStateOf(false) }
    var detailsItem by remember { mutableStateOf<FileCacheEntity?>(null) }
    var promptFired by remember { mutableStateOf(false) }

    val bioTitle = stringResource(R.string.vault_biometric_title)
    val bioSubtitle = stringResource(R.string.vault_biometric_subtitle)
    val noAppMsg = stringResource(R.string.browser_no_app_error)

    DisposableEffect(lifecycleOwner, state.biometricRequired) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_STOP && state.biometricRequired) {
                promptFired = false
                vm.lock()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
        }
    }

    LaunchedEffect(externalOpenEvent?.id) {
        val ev = externalOpenEvent ?: return@LaunchedEffect
        vm.clearExternalOpenEvent()
        try {
            val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", ev.file)
            val intent = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(uri, ev.mimeType)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
        } catch (t: Throwable) {
            Log.w("VaultScreen: failed opening hidden file", t)
            snackbarHostState.showSnackbar(noAppMsg)
        }
    }

    SecureWindowEffect(enabled = true)

    LaunchedEffect(state.ready, state.biometricRequired, state.isUnlocked, state.canUseBiometricLock) {
        if (state.ready && state.biometricRequired && !state.isUnlocked && state.canUseBiometricLock && !promptFired) {
            promptFired = true
            context.findFragmentActivity()?.let { activity ->
                vm.authenticate(activity, bioTitle, bioSubtitle)
            }
        }
    }

    LaunchedEffect(snackbarMsg) {
        val msg = snackbarMsg ?: return@LaunchedEffect
        snackbarHostState.showSnackbar(msg)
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
        onNoAppFound = { snackbarHostState.showSnackbar(noAppMsg) },
    )

    BackHandler(enabled = selectionMode || decryptedImageViewerPath != null || showRamGallery) {
        when {
            showRamGallery -> showRamGallery = false
            decryptedImageViewerPath != null -> decryptedImageViewerPath = null
            selectionMode -> vm.clearSelection()
        }
    }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        snackbarHost = { SnackbarHost(snackbarHostState) },
        topBar = {
            TopAppBar(
                title = {
                    if (selectionMode) {
                        Text(
                            text = stringResource(R.string.browser_selected_count, state.selectedIds.size),
                            color = MaterialTheme.colorScheme.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    } else {
                        Column {
                            Text(
                                text = stringResource(R.string.vault_title),
                                color = MaterialTheme.colorScheme.onSurface,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            if (state.isUnlocked && state.items.isNotEmpty()) {
                                Text(
                                    text = stringResource(R.string.vault_items_count, state.items.size),
                                    style = TgTypography.Caption,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                    }
                },
                navigationIcon = {
                    IconButton(onClick = { if (selectionMode) vm.clearSelection() else onBack() }) {
                        Icon(
                            imageVector = if (selectionMode) Icons.Filled.Close else Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = stringResource(R.string.browser_back),
                            tint = MaterialTheme.colorScheme.onSurface,
                        )
                    }
                },
                actions = {
                    if (state.isUnlocked) {
                        if (selectionMode) {
                            IconButton(onClick = vm::selectAll) {
                                Icon(
                                    Icons.Filled.SelectAll,
                                    contentDescription = stringResource(R.string.browser_action_select_all),
                                    tint = MaterialTheme.colorScheme.onSurface,
                                )
                            }
                            val hasLocked = state.items.any {
                                (it.chatId to it.messageId) in state.selectedIds && it.isLocked
                            }
                            if (hasLocked) {
                                IconButton(onClick = vm::unhideSelected) {
                                    Icon(
                                        Icons.Filled.Visibility,
                                        contentDescription = stringResource(R.string.vault_unhide_selected),
                                        tint = MaterialTheme.colorScheme.secondary,
                                    )
                                }
                            }
                            val hasTgenc = state.items.any {
                                (it.chatId to it.messageId) in state.selectedIds && BackupCrypto.isEncryptedFileName(it.fileName)
                            }
                            if (hasTgenc) {
                                IconButton(onClick = { showBatchDecryptDialog = true }) {
                                    Icon(
                                        Icons.Filled.LockOpen,
                                        contentDescription = stringResource(R.string.browser_batch_decrypt),
                                        tint = MaterialTheme.colorScheme.primary,
                                    )
                                }
                            }
                            IconButton(onClick = vm::downloadSelected) {
                                Icon(
                                    Icons.Filled.Download,
                                    contentDescription = stringResource(R.string.vault_download_selected),
                                    tint = MaterialTheme.colorScheme.onSurface,
                                )
                            }
                            IconButton(onClick = { showDeleteSelectedConfirm = true }) {
                                Icon(
                                    Icons.Filled.Delete,
                                    contentDescription = stringResource(R.string.vault_delete_selected),
                                    tint = MaterialTheme.colorScheme.error,
                                )
                            }
                        } else {
                            val galleryImages = remember(state.filteredItems) {
                                state.filteredItems.filter {
                                    classifyFile(
                                        it.mimeType,
                                        BackupCrypto.stripEncryptedExtension(it.fileName),
                                    ) == FileBucket.IMAGES
                                }
                            }
                            if (galleryImages.isNotEmpty()) {
                                IconButton(onClick = { showRamGallery = true }) {
                                    Icon(
                                        Icons.Filled.Image,
                                        contentDescription = "RAM-only Secure Gallery",
                                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                            }
                            Box {
                                IconButton(onClick = { showSortMenu = true }) {
                                    Icon(
                                        Icons.AutoMirrored.Filled.Sort,
                                        contentDescription = stringResource(R.string.browser_action_sort),
                                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                                DropdownMenu(
                                    expanded = showSortMenu,
                                    onDismissRequest = { showSortMenu = false },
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
                                            trailingIcon = if (state.fileSort == sortOpt) {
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
                            IconButton(onClick = vm::toggleViewMode) {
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
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            IconButton(onClick = { showVaultLockDialog = true }) {
                                Icon(
                                    Icons.Filled.Security,
                                    contentDescription = stringResource(R.string.vault_lock_settings),
                                    tint = if (state.vaultAccessLockEnabled || state.biometricRequired) {
                                        MaterialTheme.colorScheme.primary
                                    } else {
                                        MaterialTheme.colorScheme.onSurfaceVariant
                                    },
                                )
                            }
                            if (state.biometricRequired) {
                                IconButton(onClick = { vm.lock() }) {
                                    Icon(
                                        Icons.Filled.Lock,
                                        contentDescription = stringResource(R.string.vault_lock),
                                        tint = MaterialTheme.colorScheme.primary,
                                    )
                                }
                            }
                        }
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.surface),
            )
        },
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .background(MaterialTheme.colorScheme.background),
        ) {
            state.batchProgress?.let { (done, total) ->
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(MaterialTheme.colorScheme.surfaceContainer)
                        .padding(horizontal = 16.dp, vertical = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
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

            when {
                !state.ready -> {
                    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        CircularProgressIndicator(color = MaterialTheme.colorScheme.primary)
                    }
                }
                state.biometricRequired && !state.isUnlocked -> {
                    AccessLockGate(
                        title = stringResource(R.string.vault_locked_title),
                        subtitle = stringResource(R.string.vault_lock_subtitle),
                        hasPassword = state.hasAccessPassword,
                        canUseBiometric = state.canUseBiometricLock,
                        error = state.error,
                        onVerifyPassword = vm::unlockWithPassword,
                        onUseBiometric = {
                            vm.clearError()
                            context.findFragmentActivity()?.let { activity ->
                                vm.authenticate(activity, bioTitle, bioSubtitle)
                            }
                        },
                    )
                }
                state.items.isEmpty() -> {
                    if (!state.hasVaultPassphrase) {
                        VaultNoPassphraseBanner(
                            onConfigureClick = { showPassphraseDialog = true },
                        )
                    }
                    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        EditorialEmptyState(
                            icon = Icons.Filled.Lock,
                            title = stringResource(R.string.vault_empty_title),
                            description = stringResource(R.string.vault_empty_desc),
                        )
                    }
                }
                else -> {
                    if (!state.hasVaultPassphrase) {
                        VaultNoPassphraseBanner(
                            onConfigureClick = { showPassphraseDialog = true },
                        )
                    } else if (state.aiIndexingProgress != null || state.unindexedAiCount > 0) {
                        VaultAiIndexBanner(
                            unindexedCount = state.unindexedAiCount,
                            progress = state.aiIndexingProgress,
                            onIndexClick = vm::indexVaultAi,
                        )
                    }
                    OutlinedTextField(
                        value = searchQuery,
                        onValueChange = vm::setSearchQuery,
                        placeholder = {
                            Text(
                                stringResource(R.string.vault_search_hint),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        },
                        leadingIcon = { Icon(Icons.Filled.Search, contentDescription = null) },
                        trailingIcon = {
                            if (searchQuery.isNotEmpty()) {
                                IconButton(onClick = { vm.setSearchQuery("") }) {
                                    Icon(Icons.Filled.Close, contentDescription = stringResource(R.string.browser_clear))
                                }
                            }
                        },
                        singleLine = true,
                        shape = RoundedCornerShape(18.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp, vertical = 6.dp),
                    )
                    if (state.interpretedChips.isNotEmpty()) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .horizontalScroll(rememberScrollState())
                                .padding(horizontal = 12.dp, vertical = 2.dp),
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Icon(
                                Icons.Filled.AutoAwesome,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(14.dp),
                            )
                            Text(
                                text = stringResource(R.string.search_understood_as),
                                style = TgTypography.Mono,
                                color = MaterialTheme.colorScheme.primary,
                            )
                            state.interpretedChips.forEach { chipLabel ->
                                Surface(
                                    color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.72f),
                                    shape = RoundedCornerShape(8.dp),
                                ) {
                                    Text(
                                        text = chipLabel,
                                        style = TgTypography.Mono,
                                        color = MaterialTheme.colorScheme.onPrimaryContainer,
                                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                                    )
                                }
                            }
                        }
                    }
                    if (state.filteredItems.isEmpty()) {
                        Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                            EditorialEmptyState(
                                icon = Icons.Filled.Search,
                                title = stringResource(R.string.browser_empty_filtered),
                                description = stringResource(R.string.browser_search_empty, searchQuery),
                            )
                        }
                    } else if (state.viewMode == FileViewMode.LIST) {
                        LazyColumn(
                            contentPadding = PaddingValues(start = 12.dp, end = 12.dp, top = 8.dp, bottom = 32.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                            modifier = Modifier.fillMaxSize(),
                        ) {
                            lazyListItems(
                                items = state.filteredItems,
                                key = { "${it.chatId}_${it.messageId}" },
                                contentType = { "vault_list_row" },
                            ) { item ->
                                val matchHint = state.matchHints[item.chatId to item.messageId]
                                VaultListRow(
                                    item = item,
                                    passphraseFingerprint = state.passphraseFingerprint,
                                    thumbRefreshNonce = state.thumbRefreshNonce,
                                    thumbVersion = state.thumbReadyVersions[item.chatId to item.messageId] ?: 0,
                                    matchHint = matchHint,
                                    isSelected = (item.chatId to item.messageId) in state.selectedIds,
                                    onRequestThumbnail = { force -> vm.requestThumbnail(item, force) },
                                    onClick = {
                                        if (selectionMode) {
                                            vm.toggleSelection(item.chatId, item.messageId)
                                        } else {
                                            vm.openUnlockedVaultItem(
                                                item = item,
                                                onOpenZip = onOpenZip,
                                                onOpenVideo = onOpenVideo,
                                                onOpenImage = onOpenImage,
                                                onOpenPdf = onOpenPdf,
                                                onOpenText = onOpenText,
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
                        LazyVerticalGrid(
                            columns = GridCells.Adaptive(minSize = 156.dp),
                            contentPadding = PaddingValues(start = 12.dp, end = 12.dp, top = 8.dp, bottom = 32.dp),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                            modifier = Modifier.fillMaxSize(),
                        ) {
                            items(
                                items = state.filteredItems,
                                key = { "${it.chatId}_${it.messageId}" },
                                contentType = { "vault_grid_card" },
                            ) { item ->
                                val matchHint = state.matchHints[item.chatId to item.messageId]
                                VaultGridCard(
                                    item = item,
                                    passphraseFingerprint = state.passphraseFingerprint,
                                    thumbRefreshNonce = state.thumbRefreshNonce,
                                    thumbVersion = state.thumbReadyVersions[item.chatId to item.messageId] ?: 0,
                                    matchHint = matchHint,
                                    isSelected = (item.chatId to item.messageId) in state.selectedIds,
                                    onRequestThumbnail = { force -> vm.requestThumbnail(item, force) },
                                    onClick = {
                                        if (selectionMode) {
                                            vm.toggleSelection(item.chatId, item.messageId)
                                        } else {
                                            vm.openUnlockedVaultItem(
                                                item = item,
                                                onOpenZip = onOpenZip,
                                                onOpenVideo = onOpenVideo,
                                                onOpenImage = onOpenImage,
                                                onOpenPdf = onOpenPdf,
                                                onOpenText = onOpenText,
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
            }
        }
    }

    state.decryptDialog?.let { dlg ->
        DecryptFileDialog(
            fileName = dlg.item.fileName,
            detectedFormat = dlg.format,
            hasSavedBackupPassphrase = state.hasVaultPassphrase,
            inProgress = dlg.downloading || dlg.decrypting,
            progressMessage = if (dlg.downloading) {
                stringResource(R.string.browser_downloading_file, dlg.item.fileName)
            } else {
                null
            },
            errorMessage = dlg.error,
            onDecryptAndOpen = { pwd -> vm.decryptTarget(pwd, saveToDownloads = false) },
            onDecryptAndSave = { pwd -> vm.decryptTarget(pwd, saveToDownloads = true) },
            onDismiss = vm::dismissDecryptDialog,
            onSaveAsVaultPassphrase = vm::saveVaultPassphraseQuietly,
        )
    }

    if (showPassphraseDialog) {
        var passInput by remember { mutableStateOf("") }
        var confirmInput by remember { mutableStateOf("") }
        var showPass by remember { mutableStateOf(false) }
        var errMsg by remember { mutableStateOf<String?>(null) }
        var mismatchDetected by remember { mutableStateOf(false) }
        val mismatchText = stringResource(R.string.vault_passphrase_cloud_mismatch)
        val shortPassErr = stringResource(R.string.vault_passphrase_short_err)
        val mismatchPassErr = stringResource(R.string.vault_passphrase_mismatch_err)
        val savePassErr = stringResource(R.string.vault_passphrase_save_err)

        AlertDialog(
            onDismissRequest = { if (!state.passphraseBusy) showPassphraseDialog = false },
            containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
            title = {
                Text(
                    stringResource(R.string.vault_passphrase_dialog_title),
                    color = MaterialTheme.colorScheme.onSurface,
                    fontWeight = FontWeight.Bold,
                )
            },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        stringResource(R.string.vault_passphrase_dialog_desc),
                        style = TgTypography.Display.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    OutlinedTextField(
                        value = passInput,
                        onValueChange = {
                            passInput = it
                            errMsg = null
                            mismatchDetected = false
                        },
                        label = { Text(stringResource(R.string.vault_passphrase_dialog_title)) },
                        singleLine = true,
                        enabled = !state.passphraseBusy,
                        visualTransformation = if (showPass) VisualTransformation.None else PasswordVisualTransformation(),
                        trailingIcon = {
                            IconButton(onClick = { showPass = !showPass }) {
                                Icon(
                                    if (showPass) Icons.Filled.VisibilityOff else Icons.Filled.Visibility,
                                    contentDescription = null,
                                )
                            }
                        },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                        modifier = Modifier.fillMaxWidth(),
                    )
                    OutlinedTextField(
                        value = confirmInput,
                        onValueChange = {
                            confirmInput = it
                            errMsg = null
                        },
                        label = { Text(stringResource(R.string.vault_passphrase_confirm_label)) },
                        singleLine = true,
                        enabled = !state.passphraseBusy,
                        visualTransformation = if (showPass) VisualTransformation.None else PasswordVisualTransformation(),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                        modifier = Modifier.fillMaxWidth(),
                    )
                    if (state.passphraseBusy) {
                        LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                    }
                    errMsg?.let { msg ->
                        Text(msg, style = TgTypography.Caption, color = MaterialTheme.colorScheme.error)
                    }
                }
            },
            confirmButton = {
                Button(
                    enabled = !state.passphraseBusy,
                    onClick = {
                        val trimmed = passInput.trim()
                        when {
                            trimmed.length < 8 -> errMsg = shortPassErr
                            trimmed != confirmInput.trim() -> errMsg = mismatchPassErr
                            else -> {
                                scope.launch {
                                    vm.setAndVerifyVaultPassphrase(trimmed, forceReplace = false)
                                        .onSuccess { status ->
                                            if (status == VaultPassphraseSaveStatus.CLOUD_MISMATCH) {
                                                mismatchDetected = true
                                                errMsg = mismatchText
                                            } else {
                                                showPassphraseDialog = false
                                            }
                                        }
                                        .onFailure { t ->
                                            errMsg = t.message ?: savePassErr
                                        }
                                }
                            }
                        }
                    },
                ) {
                    Text(stringResource(R.string.vault_passphrase_save))
                }
            },
            dismissButton = {
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    if (mismatchDetected) {
                        TextButton(
                            enabled = !state.passphraseBusy,
                            onClick = {
                                val trimmed = passInput.trim()
                                scope.launch {
                                    vm.setAndVerifyVaultPassphrase(trimmed, forceReplace = true)
                                        .onSuccess { showPassphraseDialog = false }
                                        .onFailure { t -> errMsg = t.message ?: savePassErr }
                                }
                            },
                        ) {
                            Text(
                                stringResource(R.string.vault_passphrase_replace_action),
                                color = MaterialTheme.colorScheme.error,
                            )
                        }
                    }
                    TextButton(
                        enabled = !state.passphraseBusy,
                        onClick = { showPassphraseDialog = false },
                    ) {
                        Text(stringResource(R.string.browser_cancel))
                    }
                }
            },
        )
    }

    if (showBatchDecryptDialog) {
        val tgencCount = state.items.count {
            (it.chatId to it.messageId) in state.selectedIds && BackupCrypto.isEncryptedFileName(it.fileName)
        }
        BatchDecryptPassphraseDialog(
            count = tgencCount,
            onConfirm = { pwd ->
                showBatchDecryptDialog = false
                vm.batchDecryptSelected(pwd)
            },
            onDismiss = { showBatchDecryptDialog = false },
        )
    }

    decryptedImageViewerPath?.let { path ->
        ImageViewer(
            imagePaths = listOf(path),
            onDismiss = { decryptedImageViewerPath = null },
        )
    }

    if (showVaultLockDialog) {
        var enableVaultLock by remember(state.vaultAccessLockEnabled) {
            mutableStateOf(state.vaultAccessLockEnabled)
        }
        var showPasswordEditor by remember { mutableStateOf(false) }

        if (showPasswordEditor) {
            SetAccessPasswordDialog(
                title = stringResource(R.string.access_lock_setup_title),
                subtitle = stringResource(R.string.access_lock_setup_subtitle),
                hasExistingPassword = state.hasAccessPassword,
                biometricAvailable = state.biometricAvailable,
                biometricEnabled = state.accessLockBiometricEnabled,
                onSave = { newPass, bioEnabled ->
                    vm.configureVaultLock(
                        enableVaultLock = true,
                        newPassword = newPass,
                        biometricEnabled = bioEnabled,
                    )
                    showPasswordEditor = false
                    showVaultLockDialog = false
                },
                onRemovePassword = if (state.hasAccessPassword) {
                    {
                        val keepLock = state.accessLockBiometricEnabled && state.biometricAvailable
                        vm.configureVaultLock(
                            enableVaultLock = keepLock && enableVaultLock,
                            newPassword = null,
                            biometricEnabled = state.accessLockBiometricEnabled,
                            removePassword = true,
                        )
                        showPasswordEditor = false
                        showVaultLockDialog = false
                    }
                } else {
                    null
                },
                onDismiss = { showPasswordEditor = false },
            )
        } else {
            AlertDialog(
                onDismissRequest = { showVaultLockDialog = false },
                containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                title = {
                    Text(
                        stringResource(R.string.vault_lock_settings),
                        color = MaterialTheme.colorScheme.onSurface,
                        fontWeight = FontWeight.Bold,
                    )
                },
                text = {
                    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Text(
                                text = stringResource(R.string.vault_lock_toggle_label),
                                style = TgTypography.Display.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurface,
                                modifier = Modifier.weight(1f).padding(end = 8.dp),
                            )
                            androidx.compose.material3.Switch(
                                checked = enableVaultLock,
                                onCheckedChange = { next ->
                                    if (next && !state.hasAccessPassword && !(state.accessLockBiometricEnabled && state.biometricAvailable)) {
                                        showPasswordEditor = true
                                    } else {
                                        enableVaultLock = next
                                    }
                                },
                            )
                        }
                        OutlinedButton(
                            onClick = { showPasswordEditor = true },
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Text(stringResource(R.string.access_lock_setup_title))
                        }
                    }
                },
                confirmButton = {
                    Button(
                        onClick = {
                            if (enableVaultLock && !state.hasAccessPassword && !(state.accessLockBiometricEnabled && state.biometricAvailable)) {
                                showPasswordEditor = true
                            } else {
                                vm.configureVaultLock(
                                    enableVaultLock = enableVaultLock,
                                    newPassword = null,
                                    biometricEnabled = state.accessLockBiometricEnabled,
                                )
                                showVaultLockDialog = false
                            }
                        },
                    ) {
                        Text(stringResource(R.string.access_lock_save))
                    }
                },
                dismissButton = {
                    TextButton(onClick = { showVaultLockDialog = false }) {
                        Text(stringResource(R.string.browser_cancel))
                    }
                },
            )
        }
    }

    if (showDeleteSelectedConfirm) {
        AlertDialog(
            onDismissRequest = { showDeleteSelectedConfirm = false },
            containerColor = MaterialTheme.colorScheme.surfaceContainer,
            title = {
                Text(
                    stringResource(R.string.vault_delete_selected_confirm_title, state.selectedIds.size),
                    color = MaterialTheme.colorScheme.onSurface,
                )
            },
            text = {
                Text(
                    stringResource(R.string.vault_delete_selected_confirm_msg),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        showDeleteSelectedConfirm = false
                        vm.deleteSelected()
                    },
                ) {
                    Text(
                        stringResource(R.string.vault_delete_selected),
                        color = MaterialTheme.colorScheme.error,
                        fontWeight = FontWeight.Bold,
                    )
                }
            },
            dismissButton = {
                TextButton(onClick = { showDeleteSelectedConfirm = false }) {
                    Text(stringResource(R.string.browser_cancel))
                }
            },
        )
    }

    FileActionHost(
        detailsItem = detailsItem,
        onDismissDetails = { detailsItem = null },
        isDownloaded = vm::isDownloaded,
        onDownload = vm::downloadFile,
        onCopyToDownloads = vm::copyToDownloads,
        onDelete = vm::deleteItem,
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

    if (showRamGallery) {
        val galleryImages = remember(state.filteredItems) {
            state.filteredItems.filter {
                classifyFile(
                    it.mimeType,
                    BackupCrypto.stripEncryptedExtension(it.fileName),
                ) == FileBucket.IMAGES
            }
        }
        if (galleryImages.isNotEmpty()) {
            VaultGalleryScreen(
                items = galleryImages,
                decryptToBitmap = vm::decryptItemThumbnailToBitmap,
                onClose = { showRamGallery = false },
            )
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun VaultGridCard(
    item: FileCacheEntity,
    passphraseFingerprint: String?,
    thumbRefreshNonce: Int,
    thumbVersion: Int,
    matchHint: String?,
    isSelected: Boolean,
    onRequestThumbnail: (Boolean) -> Unit = {},
    onClick: () -> Unit,
    onLongClick: () -> Unit,
    onMore: (() -> Unit)? = null,
) {
    val innerName = remember(item.fileName) { BackupCrypto.stripEncryptedExtension(item.fileName) }
    val bucket = remember(innerName) { classifyFile(null, innerName) }
    val (icon, tint) = when (bucket) {
        FileBucket.IMAGES -> Icons.Filled.Image to MaterialTheme.colorScheme.secondary
        FileBucket.VIDEOS -> Icons.Filled.Movie to MaterialTheme.colorScheme.tertiary
        FileBucket.AUDIO -> Icons.Filled.MusicNote to MaterialTheme.colorScheme.tertiary
        FileBucket.PDF -> Icons.Filled.PictureAsPdf to MaterialTheme.colorScheme.error
        FileBucket.ARCHIVES -> Icons.Filled.FolderZip to MaterialTheme.colorScheme.tertiary
        else -> Icons.Filled.InsertDriveFile to MaterialTheme.colorScheme.primary
    }

    Box(
        modifier = Modifier
            .aspectRatio(0.78f)
            .clip(RoundedCornerShape(20.dp))
            .background(
                if (isSelected) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainer,
            )
            .then(
                if (isSelected) {
                    Modifier.border(2.dp, MaterialTheme.colorScheme.primary, RoundedCornerShape(20.dp))
                } else {
                    Modifier
                },
            )
            .combinedClickable(onClick = onClick, onLongClick = onLongClick)
            .padding(10.dp),
    ) {
        Column {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(104.dp)
                    .clip(RoundedCornerShape(14.dp))
                    .background(MaterialTheme.colorScheme.surfaceContainerLow),
                contentAlignment = Alignment.Center,
            ) {
                FileThumbnail(
                    item = item,
                    fallbackIcon = icon,
                    fallbackTint = tint,
                    sizePx = 360,
                    encryptedPreviewFingerprint = passphraseFingerprint,
                    thumbRefreshNonce = thumbRefreshNonce,
                    thumbVersion = thumbVersion,
                    fallbackIconSize = 26.dp,
                    contentDescription = innerName,
                    onRequestThumbnail = onRequestThumbnail,
                )
                if (item.isLocked && !item.isEncryptedVault && !BackupCrypto.isEncryptedFileName(item.fileName)) {
                    Icon(
                        Icons.Filled.VisibilityOff,
                        contentDescription = stringResource(R.string.vault_hidden_badge),
                        tint = MaterialTheme.colorScheme.secondary,
                        modifier = Modifier
                            .align(Alignment.TopStart)
                            .padding(6.dp)
                            .size(16.dp),
                    )
                }
                if (isSelected) {
                    Box(
                        modifier = Modifier
                            .align(Alignment.TopEnd)
                            .padding(6.dp)
                            .clip(CircleShape)
                            .background(MaterialTheme.colorScheme.surfaceContainer.copy(alpha = 0.9f))
                            .padding(4.dp),
                    ) {
                        Icon(
                            Icons.Filled.CheckCircle,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(14.dp),
                        )
                    }
                } else {
                    Box(
                        modifier = Modifier
                            .align(Alignment.BottomEnd)
                            .padding(6.dp)
                            .clip(CircleShape)
                            .background(MaterialTheme.colorScheme.surfaceContainer.copy(alpha = 0.9f))
                            .padding(4.dp),
                    ) {
                        Icon(
                            Icons.Filled.Lock,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.tertiary,
                            modifier = Modifier.size(13.dp),
                        )
                    }
                    if (onMore != null) {
                        IconButton(
                            onClick = onMore,
                            modifier = Modifier
                                .align(Alignment.TopEnd)
                                .size(38.dp),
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
            Spacer(Modifier.height(8.dp))
            Text(
                text = innerName,
                style = TgTypography.Display.bodySmall,
                color = MaterialTheme.colorScheme.onSurface,
                fontWeight = FontWeight.SemiBold,
                maxLines = if (matchHint != null) 1 else 2,
                overflow = TextOverflow.Ellipsis,
            )
            if (!matchHint.isNullOrBlank()) {
                Surface(
                    color = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.7f),
                    shape = RoundedCornerShape(6.dp),
                    modifier = Modifier.padding(top = 3.dp),
                ) {
                    Text(
                        text = matchHint,
                        style = TgTypography.Mono,
                        color = MaterialTheme.colorScheme.onSecondaryContainer,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(horizontal = 5.dp, vertical = 1.dp),
                    )
                }
            }
            Spacer(Modifier.weight(1f))
            Text(
                text = item.fileSize.toHumanSize(),
                style = TgTypography.Mono,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
            )
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun VaultListRow(
    item: FileCacheEntity,
    passphraseFingerprint: String?,
    thumbRefreshNonce: Int,
    thumbVersion: Int,
    matchHint: String?,
    isSelected: Boolean,
    onRequestThumbnail: (Boolean) -> Unit = {},
    onClick: () -> Unit,
    onLongClick: () -> Unit,
    onMore: () -> Unit,
) {
    val innerName = remember(item.fileName) { BackupCrypto.stripEncryptedExtension(item.fileName) }
    val bucket = remember(innerName) { classifyFile(null, innerName) }
    val (icon, tint) = when (bucket) {
        FileBucket.IMAGES -> Icons.Filled.Image to MaterialTheme.colorScheme.secondary
        FileBucket.VIDEOS -> Icons.Filled.Movie to MaterialTheme.colorScheme.tertiary
        FileBucket.AUDIO -> Icons.Filled.MusicNote to MaterialTheme.colorScheme.tertiary
        FileBucket.PDF -> Icons.Filled.PictureAsPdf to MaterialTheme.colorScheme.error
        FileBucket.ARCHIVES -> Icons.Filled.FolderZip to MaterialTheme.colorScheme.tertiary
        else -> Icons.Filled.InsertDriveFile to MaterialTheme.colorScheme.primary
    }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(
                if (isSelected) {
                    MaterialTheme.colorScheme.primaryContainer
                } else {
                    MaterialTheme.colorScheme.surfaceContainer
                },
            )
            .then(
                if (isSelected) {
                    Modifier.border(1.5.dp, MaterialTheme.colorScheme.primary, RoundedCornerShape(16.dp))
                } else {
                    Modifier
                },
            )
            .combinedClickable(onClick = onClick, onLongClick = onLongClick)
            .padding(start = 14.dp, end = 4.dp, top = 10.dp, bottom = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier
                .size(44.dp)
                .clip(TgShapes.Large)
                .background(tint.copy(alpha = 0.15f)),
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
                    encryptedPreviewFingerprint = passphraseFingerprint,
                    thumbRefreshNonce = thumbRefreshNonce,
                    thumbVersion = thumbVersion,
                    fallbackIconSize = 20.dp,
                    contentDescription = innerName,
                    onRequestThumbnail = onRequestThumbnail,
                )
            }
        }
        Column(
            modifier = Modifier
                .weight(1f)
                .padding(start = 12.dp),
        ) {
            Text(
                text = innerName,
                style = TgTypography.Display.bodyMedium,
                color = MaterialTheme.colorScheme.onSurface,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            val meta = "${item.fileSize.toHumanSize()} · ${item.date.toLocalShort()}"
            Text(
                text = if (!matchHint.isNullOrBlank()) "$meta · $matchHint" else meta,
                style = TgTypography.Mono,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        IconButton(onClick = onMore) {
            Icon(
                Icons.Filled.MoreVert,
                contentDescription = stringResource(R.string.browser_action_more),
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(18.dp),
            )
        }
    }
}

@Composable
private fun VaultAiIndexBanner(
    unindexedCount: Int,
    progress: Pair<Int, Int>?,
    onIndexClick: () -> Unit,
) {
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.tertiaryContainer.copy(alpha = 0.72f),
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 4.dp),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 8.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    Icons.Filled.AutoAwesome,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onTertiaryContainer,
                    modifier = Modifier.size(18.dp),
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    text = if (progress != null) {
                        stringResource(R.string.vault_index_ai_progress, progress.first, progress.second)
                    } else {
                        stringResource(R.string.vault_index_ai_banner, unindexedCount)
                    },
                    style = TgTypography.Display.bodySmall,
                    color = MaterialTheme.colorScheme.onTertiaryContainer,
                    modifier = Modifier.weight(1f),
                )
                if (progress == null) {
                    TextButton(onClick = onIndexClick) {
                        Text(stringResource(R.string.search_index_ai_action), fontWeight = FontWeight.Bold)
                    }
                }
            }
            if (progress != null && progress.second > 0) {
                LinearProgressIndicator(
                    progress = { progress.first.toFloat() / progress.second.toFloat() },
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 4.dp),
                )
            }
        }
    }
}

@Composable
private fun VaultNoPassphraseBanner(
    onConfigureClick: () -> Unit,
) {
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.secondaryContainer,
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 8.dp),
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                text = stringResource(R.string.vault_no_passphrase_title),
                style = TgTypography.Display.titleSmall,
                color = MaterialTheme.colorScheme.onSecondaryContainer,
                fontWeight = FontWeight.Bold,
            )
            Text(
                text = stringResource(R.string.vault_no_passphrase_desc),
                style = TgTypography.Display.bodySmall,
                color = MaterialTheme.colorScheme.onSecondaryContainer,
            )
            OutlinedButton(onClick = onConfigureClick) {
                Icon(Icons.Filled.LockOpen, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(6.dp))
                Text(stringResource(R.string.vault_enter_passphrase_action))
            }
        }
    }
}

@Composable
internal fun BatchDecryptPassphraseDialog(
    count: Int,
    onConfirm: (String?) -> Unit,
    onDismiss: () -> Unit,
) {
    var passphrase by remember { mutableStateOf("") }
    var showPass by remember { mutableStateOf(false) }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
        title = {
            Text(
                text = stringResource(R.string.browser_batch_decrypt_title, count),
                color = MaterialTheme.colorScheme.onSurface,
                fontWeight = FontWeight.Bold,
            )
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    text = stringResource(R.string.browser_batch_decrypt_desc),
                    style = TgTypography.Display.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                OutlinedTextField(
                    value = passphrase,
                    onValueChange = { passphrase = it },
                    label = { Text(stringResource(R.string.browser_batch_decrypt_passphrase_hint)) },
                    singleLine = true,
                    visualTransformation = if (showPass) VisualTransformation.None else PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                    trailingIcon = {
                        IconButton(onClick = { showPass = !showPass }) {
                            Icon(
                                if (showPass) Icons.Filled.VisibilityOff else Icons.Filled.Visibility,
                                contentDescription = null,
                            )
                        }
                    },
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        },
        confirmButton = {
            Button(onClick = { onConfirm(passphrase.trim().ifBlank { null }) }) {
                Text(stringResource(R.string.browser_batch_decrypt_action))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.browser_cancel))
            }
        },
    )
}

private tailrec fun Context.findFragmentActivity(): FragmentActivity? = when (this) {
    is FragmentActivity -> this
    is ContextWrapper -> baseContext.findFragmentActivity()
    else -> null
}
