package com.tgdrive.feature.browser

import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items as lazyListItems
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Sort
import androidx.compose.material.icons.automirrored.filled.ViewList
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.GridView
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.LockOpen
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Security
import androidx.compose.material.icons.filled.SelectAll
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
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
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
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
import com.tgdrive.core.download.BatchExportDraft
import com.tgdrive.core.security.BackupCrypto
import com.tgdrive.core.ui.BatchExportHost
import com.tgdrive.core.ui.DecryptFileDialog
import com.tgdrive.core.ui.ImageViewer
import com.tgdrive.core.ui.SecureWindowEffect
import com.tgdrive.core.ui.fileTypeVisual
import com.tgdrive.designsystem.components.AuroraGradientProgressBar
import com.tgdrive.designsystem.components.AuroraIconTile
import com.tgdrive.designsystem.components.GlassPanel
import com.tgdrive.designsystem.components.MidnightGradientButton
import com.tgdrive.designsystem.components.TgGlass
import com.tgdrive.designsystem.components.TintedGlassPanel
import com.tgdrive.designsystem.editorial.EditorialEmptyState
import com.tgdrive.designsystem.theme.TgShapes
import com.tgdrive.designsystem.theme.TgTypography
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
fun VaultScreen(
    onBack: () -> Unit,
    onOpenZip: (Long, Long) -> Unit = { _, _ -> },
    onOpenVideo: (Long, Long) -> Unit = { _, _ -> },
    onOpenImage: (Long, Long) -> Unit = { _, _ -> },
    onOpenPdf: (Long, Long) -> Unit = { _, _ -> },
    onOpenText: (Long, Long) -> Unit = { _, _ -> },
    onOpenHtml: (Long, Long) -> Unit = { _, _ -> },
    onOpenLocalVideo: (String) -> Unit = {},
    onOpenLocalPdf: (String, String) -> Unit = { _, _ -> },
    onOpenLocalText: (String, String) -> Unit = { _, _ -> },
    onOpenLocalHtml: (String, String) -> Unit = { _, _ -> },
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
    val focusManager = LocalFocusManager.current
    val snackbarHostState = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    val selectionMode = state.selectedIds.isNotEmpty()
    var decryptedImageViewerPath by remember { mutableStateOf<String?>(null) }
    var batchExportDraft by remember { mutableStateOf<BatchExportDraft?>(null) }
    var showPassphraseDialog by remember { mutableStateOf(false) }
    var showVaultLockDialog by remember { mutableStateOf(false) }
    var showRamGallery by remember { mutableStateOf(false) }
    var showDeleteSelectedConfirm by remember { mutableStateOf(false) }
    var showSortMenu by remember { mutableStateOf(false) }
    var showOverflowMenu by remember { mutableStateOf(false) }
    var showSelectionMenu by remember { mutableStateOf(false) }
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
        onNoAppFound = { snackbarHostState.showSnackbar(noAppMsg) },
    )

    BackHandler(enabled = selectionMode || decryptedImageViewerPath != null || showRamGallery) {
        when {
            showRamGallery -> showRamGallery = false
            decryptedImageViewerPath != null -> decryptedImageViewerPath = null
            selectionMode -> vm.clearSelection()
        }
    }

    com.tgdrive.designsystem.components.MidnightBackdrop(
        modifier = Modifier.fillMaxSize(),
        accentTint = MaterialTheme.colorScheme.tertiary,
    ) {
    Scaffold(
        containerColor = androidx.compose.ui.graphics.Color.Transparent,
        snackbarHost = { SnackbarHost(snackbarHostState) },
        topBar = {
            TopAppBar(
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = androidx.compose.ui.graphics.Color.Transparent,
                    scrolledContainerColor = com.tgdrive.designsystem.components.TgGlass.elevatedSurfaceColor,
                ),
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
                            IconButton(
                                onClick = vm::selectAll,
                                modifier = Modifier.size(48.dp),
                            ) {
                                Icon(
                                    Icons.Filled.SelectAll,
                                    contentDescription = stringResource(R.string.browser_action_select_all),
                                    tint = MaterialTheme.colorScheme.onSurface,
                                )
                            }
                            IconButton(
                                onClick = { batchExportDraft = vm.prepareExportForSelection() },
                                modifier = Modifier.size(48.dp),
                            ) {
                                Icon(
                                    Icons.Filled.LockOpen,
                                    contentDescription = stringResource(R.string.browser_export_decrypt_save_selected),
                                    tint = MaterialTheme.colorScheme.primary,
                                )
                            }
                            val hasLocked = state.items.any {
                                (it.chatId to it.messageId) in state.selectedIds && it.isLocked
                            }
                            Box {
                                IconButton(
                                    onClick = { showSelectionMenu = true },
                                    modifier = Modifier.size(48.dp),
                                ) {
                                    Icon(
                                        Icons.Filled.MoreVert,
                                        contentDescription = stringResource(R.string.browser_action_more),
                                        tint = MaterialTheme.colorScheme.onSurface,
                                    )
                                }
                                DropdownMenu(
                                    expanded = showSelectionMenu,
                                    onDismissRequest = { showSelectionMenu = false },
                                    containerColor = TgGlass.elevatedSurfaceColor,
                                ) {
                                    if (hasLocked) {
                                        DropdownMenuItem(
                                            text = { Text(stringResource(R.string.vault_unhide_selected)) },
                                            leadingIcon = { Icon(Icons.Filled.Visibility, contentDescription = null) },
                                            onClick = {
                                                showSelectionMenu = false
                                                vm.unhideSelected()
                                            },
                                        )
                                    }
                                    DropdownMenuItem(
                                        text = { Text(stringResource(R.string.vault_download_selected)) },
                                        leadingIcon = { Icon(Icons.Filled.Download, contentDescription = null) },
                                        onClick = {
                                            showSelectionMenu = false
                                            vm.downloadSelected()
                                        },
                                    )
                                    DropdownMenuItem(
                                        text = {
                                            Text(
                                                stringResource(R.string.vault_delete_selected),
                                                color = MaterialTheme.colorScheme.error,
                                            )
                                        },
                                        leadingIcon = {
                                            Icon(
                                                Icons.Filled.Delete,
                                                contentDescription = null,
                                                tint = MaterialTheme.colorScheme.error,
                                            )
                                        },
                                        onClick = {
                                            showSelectionMenu = false
                                            showDeleteSelectedConfirm = true
                                        },
                                    )
                                }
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
                            Box {
                                IconButton(
                                    onClick = { showSortMenu = true },
                                    modifier = Modifier.size(48.dp),
                                ) {
                                    Icon(
                                        Icons.AutoMirrored.Filled.Sort,
                                        contentDescription = stringResource(R.string.browser_action_sort),
                                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                                DropdownMenu(
                                    expanded = showSortMenu,
                                    onDismissRequest = { showSortMenu = false },
                                    containerColor = TgGlass.elevatedSurfaceColor,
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
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            Box {
                                IconButton(
                                    onClick = { showOverflowMenu = true },
                                    modifier = Modifier.size(48.dp),
                                ) {
                                    Icon(
                                        Icons.Filled.MoreVert,
                                        contentDescription = stringResource(R.string.browser_action_more),
                                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                                DropdownMenu(
                                    expanded = showOverflowMenu,
                                    onDismissRequest = { showOverflowMenu = false },
                                    containerColor = TgGlass.elevatedSurfaceColor,
                                ) {
                                    if (galleryImages.isNotEmpty()) {
                                        DropdownMenuItem(
                                            text = { Text(stringResource(R.string.vault_ram_gallery_open)) },
                                            leadingIcon = { Icon(Icons.Filled.Image, contentDescription = null) },
                                            onClick = {
                                                showOverflowMenu = false
                                                showRamGallery = true
                                            },
                                        )
                                    }
                                    if (state.items.isNotEmpty()) {
                                        DropdownMenuItem(
                                            text = { Text(stringResource(R.string.vault_export_all)) },
                                            leadingIcon = {
                                                Icon(
                                                    Icons.Filled.Download,
                                                    contentDescription = null,
                                                    tint = MaterialTheme.colorScheme.primary,
                                                )
                                            },
                                            onClick = {
                                                showOverflowMenu = false
                                                batchExportDraft = vm.prepareExportAllVault()
                                            },
                                        )
                                    }
                                    DropdownMenuItem(
                                        text = { Text(stringResource(R.string.vault_lock_settings)) },
                                        leadingIcon = {
                                            Icon(
                                                Icons.Filled.Security,
                                                contentDescription = null,
                                                tint = if (state.vaultAccessLockEnabled || state.biometricRequired) {
                                                    MaterialTheme.colorScheme.primary
                                                } else {
                                                    MaterialTheme.colorScheme.onSurfaceVariant
                                                },
                                            )
                                        },
                                        onClick = {
                                            showOverflowMenu = false
                                            showVaultLockDialog = true
                                        },
                                    )
                                    if (state.biometricRequired) {
                                        DropdownMenuItem(
                                            text = { Text(stringResource(R.string.vault_lock)) },
                                            leadingIcon = {
                                                Icon(
                                                    Icons.Filled.Lock,
                                                    contentDescription = null,
                                                    tint = MaterialTheme.colorScheme.primary,
                                                )
                                            },
                                            onClick = {
                                                showOverflowMenu = false
                                                vm.lock()
                                            },
                                        )
                                    }
                                }
                            }
                        }
                    }
                },
            )
        },
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
        ) {
            state.batchProgress?.let { (done, total) ->
                TintedGlassPanel(
                    tint = MaterialTheme.colorScheme.tertiary,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 6.dp),
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 14.dp, vertical = 12.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Text(
                            text = stringResource(R.string.browser_batch_decrypt_progress, done, total),
                            style = TgTypography.Tabular,
                            color = MaterialTheme.colorScheme.tertiary,
                            fontWeight = FontWeight.SemiBold,
                        )
                        AuroraGradientProgressBar(
                            progress = if (total > 0) (done.toFloat() / total.toFloat()).coerceIn(0f, 1f) else 0f,
                            height = 6.dp,
                            solidTint = MaterialTheme.colorScheme.tertiary,
                        )
                    }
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
                    val ramGalleryImages = remember(state.filteredItems) {
                        state.filteredItems.filter {
                            classifyFile(
                                it.mimeType,
                                BackupCrypto.stripEncryptedExtension(it.fileName),
                            ) == FileBucket.IMAGES
                        }
                    }
                    if (ramGalleryImages.isNotEmpty() && !selectionMode && searchQuery.isBlank()) {
                        TintedGlassPanel(
                            tint = MaterialTheme.colorScheme.tertiary,
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 12.dp, vertical = 4.dp)
                                .clip(TgShapes.XLarge)
                                .clickable { showRamGallery = true },
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .heightIn(min = 56.dp)
                                    .padding(horizontal = 14.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(12.dp),
                            ) {
                                AuroraIconTile(
                                    icon = Icons.Filled.Image,
                                    tint = MaterialTheme.colorScheme.tertiary,
                                    size = 40.dp,
                                    iconSize = 20.dp,
                                )
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = stringResource(R.string.vault_gallery_quick_title),
                                        style = TgTypography.Display.bodyMedium,
                                        color = MaterialTheme.colorScheme.onSurface,
                                        fontWeight = FontWeight.SemiBold,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    Text(
                                        text = stringResource(R.string.vault_gallery_quick_desc, ramGalleryImages.size),
                                        style = TgTypography.Caption.copy(fontFeatureSettings = "tnum"),
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                                Icon(
                                    imageVector = Icons.Filled.ChevronRight,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.tertiary,
                                )
                            }
                        }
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
                                IconButton(
                                    onClick = { vm.setSearchQuery("") },
                                    modifier = Modifier.size(48.dp),
                                ) {
                                    Icon(Icons.Filled.Close, contentDescription = stringResource(R.string.browser_clear))
                                }
                            }
                        },
                        singleLine = true,
                        shape = TgShapes.Large,
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                        keyboardActions = KeyboardActions(onSearch = { focusManager.clearFocus() }),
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
                                    color = MaterialTheme.colorScheme.surfaceContainerHigh,
                                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                                    shape = TgShapes.Medium,
                                ) {
                                    Text(
                                        text = chipLabel,
                                        style = TgTypography.Mono,
                                        color = MaterialTheme.colorScheme.onSurface,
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
                                                onOpenHtml = onOpenHtml,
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
                                                onOpenHtml = onOpenHtml,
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
            onDecryptAndOpen = { pwd, saveToVault -> vm.decryptTarget(pwd, saveToDownloads = false, saveToVault = saveToVault) },
            onDecryptAndSave = { pwd, saveToVault -> vm.decryptTarget(pwd, saveToDownloads = true, saveToVault = saveToVault) },
            onDismiss = vm::dismissDecryptDialog,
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
            shape = TgShapes.XXLarge,
            containerColor = TgGlass.sheetContainerColor,
            title = {
                Text(
                    stringResource(R.string.vault_passphrase_dialog_title),
                    color = MaterialTheme.colorScheme.onSurface,
                    fontWeight = FontWeight.Bold,
                )
            },
            text = {
                Column(
                    modifier = Modifier
                        .verticalScroll(rememberScrollState())
                        .imePadding(),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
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
                        shape = TgShapes.Large,
                        enabled = !state.passphraseBusy,
                        visualTransformation = if (showPass) VisualTransformation.None else PasswordVisualTransformation(),
                        trailingIcon = {
                            IconButton(
                                onClick = { showPass = !showPass },
                                modifier = Modifier.size(48.dp),
                            ) {
                                Icon(
                                    if (showPass) Icons.Filled.VisibilityOff else Icons.Filled.Visibility,
                                    contentDescription = stringResource(
                                        if (showPass) R.string.zip_browser_hide_password
                                        else R.string.zip_browser_show_password,
                                    ),
                                )
                            }
                        },
                        keyboardOptions = KeyboardOptions(
                            keyboardType = KeyboardType.Password,
                            autoCorrectEnabled = false,
                            imeAction = ImeAction.Next,
                        ),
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
                        shape = TgShapes.Large,
                        enabled = !state.passphraseBusy,
                        visualTransformation = if (showPass) VisualTransformation.None else PasswordVisualTransformation(),
                        keyboardOptions = KeyboardOptions(
                            keyboardType = KeyboardType.Password,
                            autoCorrectEnabled = false,
                            imeAction = ImeAction.Done,
                        ),
                        modifier = Modifier.fillMaxWidth(),
                    )
                    if (state.passphraseBusy) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(18.dp),
                                strokeWidth = 2.dp,
                                color = MaterialTheme.colorScheme.primary,
                            )
                            AuroraGradientProgressBar(
                                progress = 0.35f,
                                height = 4.dp,
                                modifier = Modifier.weight(1f),
                            )
                        }
                    }
                    errMsg?.let { msg ->
                        Text(msg, style = TgTypography.Caption, color = MaterialTheme.colorScheme.error)
                    }
                }
            },
            confirmButton = {
                MidnightGradientButton(
                    text = stringResource(R.string.vault_passphrase_save),
                    enabled = !state.passphraseBusy,
                    loading = state.passphraseBusy,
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
                )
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
                            modifier = Modifier.heightIn(min = 48.dp),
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
                        modifier = Modifier.heightIn(min = 48.dp),
                    ) {
                        Text(stringResource(R.string.browser_cancel))
                    }
                }
            },
        )
    }

    BatchExportHost(
        draft = batchExportDraft,
        batchExportManager = vm.batchExportManager,
        onClearDraft = { batchExportDraft = null },
        onExportStarted = { vm.clearSelection() },
    )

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
                shape = TgShapes.XXLarge,
                containerColor = TgGlass.sheetContainerColor,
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
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 48.dp)
                                .clip(TgShapes.Medium)
                                .toggleable(
                                    value = enableVaultLock,
                                    role = Role.Switch,
                                    onValueChange = { next ->
                                        if (next && !state.hasAccessPassword && !(state.accessLockBiometricEnabled && state.biometricAvailable)) {
                                            showPasswordEditor = true
                                        } else {
                                            enableVaultLock = next
                                        }
                                    },
                                )
                                .padding(horizontal = 4.dp),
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
                                onCheckedChange = null,
                            )
                        }
                        OutlinedButton(
                            onClick = { showPasswordEditor = true },
                            shape = TgShapes.Large,
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 48.dp),
                        ) {
                            Text(stringResource(R.string.access_lock_setup_title))
                        }
                    }
                },
                confirmButton = {
                    MidnightGradientButton(
                        text = stringResource(R.string.access_lock_save),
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
                    )
                },
                dismissButton = {
                    TextButton(
                        onClick = { showVaultLockDialog = false },
                        modifier = Modifier.heightIn(min = 48.dp),
                    ) {
                        Text(stringResource(R.string.browser_cancel))
                    }
                },
            )
        }
    }

    if (showDeleteSelectedConfirm) {
        AlertDialog(
            onDismissRequest = { showDeleteSelectedConfirm = false },
            shape = TgShapes.XXLarge,
            containerColor = TgGlass.sheetContainerColor,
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
                    modifier = Modifier.heightIn(min = 48.dp),
                ) {
                    Text(
                        stringResource(R.string.vault_delete_selected),
                        color = MaterialTheme.colorScheme.error,
                        fontWeight = FontWeight.Bold,
                    )
                }
            },
            dismissButton = {
                TextButton(
                    onClick = { showDeleteSelectedConfirm = false },
                    modifier = Modifier.heightIn(min = 48.dp),
                ) {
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
    val (icon, tint) = fileTypeVisual(bucket)

    Surface(
        shape = TgShapes.XLarge,
        color = if (isSelected) MaterialTheme.colorScheme.primaryContainer else TgGlass.surfaceColor,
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
        Column(modifier = Modifier.padding(10.dp)) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .aspectRatio(1f)
                    .clip(TgShapes.Large)
                    .background(MaterialTheme.colorScheme.surfaceContainerLow)
                    .border(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f), TgShapes.Large),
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
                                .padding(4.dp)
                                .size(16.dp),
                        )
                    }
                } else {
                    Surface(
                        shape = CircleShape,
                        color = MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.9f),
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                        modifier = Modifier
                            .align(Alignment.BottomEnd)
                            .padding(6.dp),
                    ) {
                        Icon(
                            Icons.Filled.Lock,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.tertiary,
                            modifier = Modifier
                                .padding(4.dp)
                                .size(13.dp),
                        )
                    }
                    if (onMore != null) {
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
                    color = MaterialTheme.colorScheme.surfaceContainerHigh,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                    shape = TgShapes.Small,
                    modifier = Modifier.padding(top = 4.dp),
                ) {
                    Text(
                        text = matchHint,
                        style = TgTypography.Mono,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                    )
                }
            }
            Spacer(Modifier.height(4.dp))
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
    val (icon, tint) = fileTypeVisual(bucket)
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

@Composable
private fun VaultAiIndexBanner(
    unindexedCount: Int,
    progress: Pair<Int, Int>?,
    onIndexClick: () -> Unit,
) {
    GlassPanel(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 4.dp),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                AuroraIconTile(
                    icon = Icons.Filled.AutoAwesome,
                    tint = MaterialTheme.colorScheme.primary,
                    size = 38.dp,
                    iconSize = 18.dp,
                    shape = TgShapes.Medium,
                )
                Text(
                    text = if (progress != null) {
                        stringResource(R.string.vault_index_ai_progress, progress.first, progress.second)
                    } else {
                        stringResource(R.string.vault_index_ai_banner, unindexedCount)
                    },
                    style = TgTypography.Tabular,
                    color = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.weight(1f),
                )
                if (progress == null) {
                    TextButton(
                        onClick = onIndexClick,
                        modifier = Modifier.heightIn(min = 48.dp),
                    ) {
                        Text(stringResource(R.string.search_index_ai_action), fontWeight = FontWeight.Bold)
                    }
                }
            }
            if (progress != null && progress.second > 0) {
                AuroraGradientProgressBar(
                    progress = progress.first.toFloat() / progress.second.toFloat(),
                    height = 5.dp,
                )
            }
        }
    }
}

@Composable
private fun VaultNoPassphraseBanner(
    onConfigureClick: () -> Unit,
) {
    TintedGlassPanel(
        tint = MaterialTheme.colorScheme.tertiary,
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 8.dp),
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                AuroraIconTile(
                    icon = Icons.Filled.LockOpen,
                    tint = MaterialTheme.colorScheme.tertiary,
                    size = 40.dp,
                    iconSize = 20.dp,
                )
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = stringResource(R.string.vault_no_passphrase_title),
                        style = TgTypography.Display.titleSmall,
                        color = MaterialTheme.colorScheme.onSurface,
                        fontWeight = FontWeight.Bold,
                    )
                    Text(
                        text = stringResource(R.string.vault_no_passphrase_desc),
                        style = TgTypography.Display.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            MidnightGradientButton(
                text = stringResource(R.string.vault_enter_passphrase_action),
                leadingIcon = Icons.Filled.LockOpen,
                onClick = onConfigureClick,
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
}

private tailrec fun Context.findFragmentActivity(): FragmentActivity? = when (this) {
    is FragmentActivity -> this
    is ContextWrapper -> baseContext.findFragmentActivity()
    else -> null
}
