package com.tgdrive.feature.browser

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.BarChart
import androidx.compose.material.icons.filled.Bookmark
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.CleaningServices
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.CloudQueue
import androidx.compose.material.icons.filled.CreateNewFolder
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.DocumentScanner
import androidx.compose.material.icons.filled.FolderZip
import androidx.compose.material.icons.filled.ForwardToInbox
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.PushPin
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.UploadFile
import androidx.compose.material.icons.filled.VerifiedUser
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.documentfile.provider.DocumentFile
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil.compose.AsyncImage
import coil.request.ImageRequest
import coil.size.Size
import com.tgdrive.core.common.FileBucket
import com.tgdrive.core.common.classifyFile
import com.tgdrive.core.common.toHumanSize
import com.tgdrive.core.common.toLocalShort
import com.tgdrive.core.datastore.FileFilter
import com.tgdrive.core.db.entity.FileCacheEntity
import com.tgdrive.core.ui.CreateFolderSheet
import com.tgdrive.core.ui.DecryptFileDialog
import com.tgdrive.core.ui.DocumentScannerDialog
import com.tgdrive.core.ui.FileUploadReviewDialog
import com.tgdrive.core.ui.ImageViewer
import com.tgdrive.core.ui.ZipUploadOptionsDialog
import com.tgdrive.core.ui.fileTypeVisual
import com.tgdrive.designsystem.components.AuroraFloatingActionButton
import com.tgdrive.designsystem.components.AuroraIconTile
import com.tgdrive.designsystem.components.AuroraProgressRing
import com.tgdrive.designsystem.components.AuroraSegmentedTabs
import com.tgdrive.designsystem.components.ErrorBanner
import com.tgdrive.designsystem.components.FileListSkeleton
import com.tgdrive.designsystem.components.GlassPanel
import com.tgdrive.designsystem.components.MidnightBrandEmblem
import com.tgdrive.designsystem.components.MidnightStatusPill
import com.tgdrive.designsystem.components.TgGlass
import com.tgdrive.designsystem.editorial.EditorialEmptyState
import com.tgdrive.designsystem.editorial.EditorialPillChip
import com.tgdrive.designsystem.theme.TgShapes
import com.tgdrive.designsystem.theme.TgTypography
import kotlinx.coroutines.launch
import java.io.File
import java.util.Calendar

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HomeScreen(
    onOpenFolder: (Long, String) -> Unit = { _, _ -> },
    onOpenVideo: (Long, Long) -> Unit = { _, _ -> },
    onOpenImage: (Long, Long) -> Unit = { _, _ -> },
    onOpenPdf: (Long, Long) -> Unit = { _, _ -> },
    onOpenZip: (Long, Long) -> Unit = { _, _ -> },
    onOpenText: (Long, Long) -> Unit = { _, _ -> },
    onOpenHtml: (Long, Long) -> Unit = { _, _ -> },
    onOpenLocalVideo: (String) -> Unit = {},
    onOpenLocalPdf: (String, String) -> Unit = { _, _ -> },
    onOpenLocalText: (String, String) -> Unit = { _, _ -> },
    onOpenLocalHtml: (String, String) -> Unit = { _, _ -> },
    onPlayLocalAudio: (String, String) -> Unit = { _, _ -> },
    onOpenAnalytics: () -> Unit = {},
    onOpenSearch: () -> Unit = {},
    onOpenCategory: (FileFilter) -> Unit = {},
    onOpenCategoryFolder: (Long, String, FileFilter) -> Unit = { _, _, _ -> },
    onOpenSettings: () -> Unit = {},
    onOpenTrash: () -> Unit = {},
    onOpenFreeUpSpace: () -> Unit = {},
    onOpenVault: () -> Unit = {},
    onOpenSmartRules: () -> Unit = {},
    onOpenSearchQuery: (String) -> Unit = { onOpenSearch() },
    vm: HomeViewModel = hiltViewModel(),
) {
    val state by vm.state.collectAsStateWithLifecycle()
    val pinnedSmartFolders by vm.pinnedSmartFolders.collectAsStateWithLifecycle()
    val snackbarMsg by vm.snackbar.collectAsStateWithLifecycle()
    val decryptDialog by vm.decryptDialog.collectAsStateWithLifecycle()
    val decryptedOpenEvent by vm.decryptedOpenEvent.collectAsStateWithLifecycle()
    val pendingReview by vm.pendingReviewFiles.collectAsStateWithLifecycle()
    val pendingZipFolder by vm.pendingZipFolder.collectAsStateWithLifecycle()
    val zipPreviewSummary by vm.zipPreviewSummary.collectAsStateWithLifecycle()
    val zipPreviewLoading by vm.zipPreviewLoading.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val haptics = LocalHapticFeedback.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val scope = rememberCoroutineScope()
    val snackbarHostState = remember { SnackbarHostState() }
    val noAppMsg = stringResource(R.string.browser_no_app_error)
    val connectingMsg = stringResource(R.string.browser_connecting)
    var showQuickCreate by remember { mutableStateOf(false) }
    var showCreateFolder by remember { mutableStateOf(false) }
    var showScannerDialog by remember { mutableStateOf(false) }
    var showForwardToDriveSheet by remember { mutableStateOf(false) }
    var selectedTargetChatId by remember { mutableLongStateOf(0L) }
    var detailsItem by remember { mutableStateOf<FileCacheEntity?>(null) }
    var selectedTab by rememberSaveable { mutableStateOf(HomeTab.SUGGESTED) }
    var decryptedImageViewerPath by remember { mutableStateOf<String?>(null) }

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
    var zipExcludesDraft by remember { mutableStateOf("") }
    var zipPartCapDraft by remember { mutableStateOf<Long?>(null) }

    LaunchedEffect(state.savedMessagesChatId) {
        if (selectedTargetChatId == 0L && state.savedMessagesChatId != 0L) {
            selectedTargetChatId = state.savedMessagesChatId
        }
    }

    LaunchedEffect(snackbarMsg?.id) {
        val event = snackbarMsg ?: return@LaunchedEffect
        snackbarHostState.showSnackbar(event.message)
        vm.clearSnackbar()
    }

    val multiFilePicker = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenMultipleDocuments(),
    ) { uris: List<Uri> ->
        if (uris.isNotEmpty()) {
            val target = selectedTargetChatId.takeIf { it != 0L } ?: state.savedMessagesChatId
            vm.prepareFileReview(target, uris)
        }
    }

    val zipFolderPicker = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocumentTree(),
    ) { uri: Uri? ->
        if (uri != null) {
            val target = selectedTargetChatId.takeIf { it != 0L } ?: state.savedMessagesChatId
            val folderName = runCatching { DocumentFile.fromTreeUri(context, uri)?.name }.getOrNull()
            zipExcludesDraft = ""
            zipPartCapDraft = null
            vm.onZipFolderPicked(target, uri, folderName)
        }
    }

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                vm.refreshDashboard()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    val savedTitle = stringResource(R.string.browser_saved_messages)

    Scaffold(
        containerColor = Color.Transparent,
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        snackbarHost = { SnackbarHost(snackbarHostState) },
        floatingActionButton = {
            AuroraFloatingActionButton(
                icon = Icons.Filled.Add,
                contentDescription = stringResource(R.string.home_quick_create_title),
                onClick = {
                    if (selectedTargetChatId == 0L) {
                        selectedTargetChatId = state.savedMessagesChatId
                    }
                    showQuickCreate = true
                },
            )
        },
    ) { scaffoldPad ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(scaffoldPad),
        ) {
            HomeGreetingHeader(
                cloudSyncing = state.cloudSyncing,
                onOpenAnalytics = onOpenAnalytics,
                onOpenSettings = onOpenSettings,
            )
            HomeSearchPill(onOpenSearch = onOpenSearch)

            PullToRefreshBox(
                isRefreshing = state.loading,
                onRefresh = { vm.refreshFolders() },
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f),
            ) {
                if (state.loading && state.folders.isEmpty() && state.recentFiles.isEmpty()) {
                    FileListSkeleton(count = 6)
                } else {
                    LazyColumn(
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(top = 8.dp, bottom = 96.dp),
                        verticalArrangement = Arrangement.spacedBy(14.dp),
                    ) {
                        // Dismissible error banner
                        state.error?.let { err ->
                            item {
                                ErrorBanner(
                                    error = err,
                                    onDismiss = vm::clearError,
                                    modifier = Modifier.padding(horizontal = 16.dp),
                                    dismissContentDescription = stringResource(R.string.browser_dismiss),
                                )
                            }
                        }

                        if (state.activeBulkDeletes.isNotEmpty()) {
                            item {
                                Column(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 16.dp)
                                        .clip(TgShapes.Large)
                                        .background(TgGlass.surfaceColor)
                                        .padding(horizontal = 14.dp, vertical = 10.dp),
                                    verticalArrangement = Arrangement.spacedBy(6.dp),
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
                        }

            // Storage status Aurora Ring hero (clickable -> Analytics)
            item { StorageStatusBento(state = state, onClick = onOpenAnalytics) }

            // Primary 4-tile Quick Actions bento row (Upload, New folder, Scan, Vault)
            item {
                HomeQuickActionsGrid(
                    encryptedVaultCount = state.encryptedVaultCount,
                    onUpload = {
                        if (selectedTargetChatId == 0L) {
                            selectedTargetChatId = state.savedMessagesChatId
                        }
                        multiFilePicker.launch(arrayOf("*/*"))
                    },
                    onNewFolder = { showCreateFolder = true },
                    onScan = { showScannerDialog = true },
                    onOpenVault = onOpenVault,
                )
            }

            // Secondary horizontal utility pills + pinned smart folders
            item {
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    LazyRow(
                        contentPadding = PaddingValues(horizontal = 16.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        item(key = "qa_free_space") {
                            QuickActionPill(
                                label = stringResource(R.string.home_free_up_space),
                                icon = Icons.Filled.CleaningServices,
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                onClick = onOpenFreeUpSpace,
                            )
                        }
                        item(key = "qa_trash") {
                            QuickActionPill(
                                label = if (state.trashCount > 0) {
                                    "${stringResource(R.string.home_trash)} (${state.trashCount})"
                                } else {
                                    stringResource(R.string.home_trash)
                                },
                                icon = Icons.Filled.DeleteOutline,
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                onClick = onOpenTrash,
                            )
                        }
                        item(key = "qa_import") {
                            QuickActionPill(
                                label = stringResource(R.string.home_import_from_chat),
                                icon = Icons.Filled.ForwardToInbox,
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                onClick = {
                                    val readyForImport = state.folders.any { !it.isVault } ||
                                        state.savedMessagesChatId != 0L
                                    if (readyForImport) {
                                        showForwardToDriveSheet = true
                                    } else {
                                        scope.launch { snackbarHostState.showSnackbar(connectingMsg) }
                                    }
                                },
                            )
                        }
                        item(key = "qa_rules") {
                            QuickActionPill(
                                label = stringResource(R.string.home_smart_rules),
                                icon = Icons.Filled.AutoAwesome,
                                tint = MaterialTheme.colorScheme.primary,
                                onClick = onOpenSmartRules,
                            )
                        }
                    }
                    if (pinnedSmartFolders.isNotEmpty()) {
                        LazyRow(
                            contentPadding = PaddingValues(horizontal = 16.dp),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            items(pinnedSmartFolders, key = { it.id }) { sf ->
                                Surface(
                                    shape = TgShapes.Medium,
                                    color = TgGlass.surfaceColor,
                                    border = BorderStroke(1.dp, TgGlass.borderBrush),
                                ) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        modifier = Modifier.heightIn(min = 48.dp),
                                    ) {
                                        Row(
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                                            modifier = Modifier
                                                .heightIn(min = 48.dp)
                                                .clickable { onOpenSearchQuery(sf.query) }
                                                .padding(start = 12.dp, end = 4.dp),
                                        ) {
                                            Icon(
                                                Icons.Filled.PushPin,
                                                contentDescription = null,
                                                tint = MaterialTheme.colorScheme.primary,
                                                modifier = Modifier.size(16.dp),
                                            )
                                            Text(
                                                sf.title,
                                                style = TgTypography.Display.bodySmall,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                            )
                                        }
                                        IconButton(
                                            onClick = { vm.deletePinnedSmartFolder(sf.id) },
                                            modifier = Modifier.size(48.dp),
                                        ) {
                                            Icon(
                                                Icons.Filled.Close,
                                                contentDescription = stringResource(R.string.home_unpin),
                                                modifier = Modifier.size(18.dp),
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }

            // 2x2 tinted Categories bento grid (+ compact Archives bar)
            item {
                CategoriesGrid(
                    counts = state.categoryCounts,
                    onPickCategory = { filter ->
                        onOpenCategory(filter)
                    },
                )
            }

            // Drive Home Tab Switcher (Aurora segmented pill)
            item {
                val tabs = listOf(
                    HomeTab.SUGGESTED to stringResource(R.string.home_tab_suggested),
                    HomeTab.ACTIVITY to stringResource(R.string.home_tab_activity),
                    HomeTab.OFFLINE to stringResource(R.string.home_tab_offline),
                    HomeTab.STARRED to stringResource(R.string.home_tab_starred),
                )
                val selectedIdx = tabs.indexOfFirst { it.first == selectedTab }.coerceAtLeast(0)
                AuroraSegmentedTabs(
                    labels = tabs.map { it.second },
                    selectedIndex = selectedIdx,
                    onSelect = { idx ->
                        haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        selectedTab = tabs[idx].first
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp),
                )
            }

            when (selectedTab) {
                HomeTab.SUGGESTED -> {
                    if (state.starredFiles.isEmpty() && state.recentFiles.isEmpty()) {
                        item {
                            EditorialEmptyState(
                                icon = Icons.Filled.CloudQueue,
                                title = stringResource(R.string.home_tab_empty_title),
                                description = stringResource(R.string.home_tab_empty_desc),
                                actionLabel = stringResource(R.string.home_upload_action),
                                onAction = { showQuickCreate = true },
                            )
                        }
                    }
                    if (state.recentFiles.isNotEmpty()) {
                        item {
                            SectionHeader(
                                title = stringResource(R.string.browser_recent_files),
                                actionLabel = stringResource(R.string.home_see_all),
                                onAction = { selectedTab = HomeTab.ACTIVITY },
                            )
                        }
                        item {
                            LazyRow(
                                contentPadding = PaddingValues(horizontal = 16.dp),
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                items(
                                    items = state.recentFiles.take(12),
                                    key = { "recent_card_${it.messageId}_${it.chatId}" },
                                    contentType = { "home_recent_card" },
                                ) { file ->
                                    RecentMediaCard(
                                        file = file,
                                        onClick = {
                                            vm.openOrPreviewFile(
                                                file = file,
                                                onOpenVideo = onOpenVideo,
                                                onOpenImage = onOpenImage,
                                                onOpenPdf = onOpenPdf,
                                                onOpenZip = onOpenZip,
                                                onOpenText = onOpenText,
                                                onOpenHtml = onOpenHtml,
                                                onOpenFolder = onOpenFolder,
                                            )
                                        },
                                        onLongClick = { detailsItem = file },
                                    )
                                }
                            }
                        }
                    }

                    if (state.starredFiles.isNotEmpty()) {
                        item {
                            SectionHeader(
                                title = stringResource(R.string.browser_starred_files),
                                actionLabel = stringResource(R.string.home_see_all),
                                onAction = { selectedTab = HomeTab.STARRED },
                            )
                        }
                        item {
                            LazyRow(
                                contentPadding = PaddingValues(horizontal = 16.dp),
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                items(
                                    items = state.starredFiles.take(15),
                                    key = { "star_${it.messageId}_${it.chatId}" },
                                    contentType = { "home_starred_card" },
                                ) { file ->
                                    StarredCard(
                                        file = file,
                                        onClick = {
                                            vm.openOrPreviewFile(
                                                file = file,
                                                onOpenVideo = onOpenVideo,
                                                onOpenImage = onOpenImage,
                                                onOpenPdf = onOpenPdf,
                                                onOpenZip = onOpenZip,
                                                onOpenText = onOpenText,
                                                onOpenHtml = onOpenHtml,
                                                onOpenFolder = onOpenFolder,
                                            )
                                        },
                                        onLongClick = { detailsItem = file },
                                    )
                                }
                            }
                        }
                    }
                }
                HomeTab.ACTIVITY -> {
                    if (state.recentFiles.isEmpty()) {
                        item {
                            EditorialEmptyState(
                                icon = Icons.Filled.CloudQueue,
                                title = stringResource(R.string.home_tab_empty_title),
                                description = stringResource(R.string.home_tab_empty_desc),
                                actionLabel = stringResource(R.string.home_upload_action),
                                onAction = { showQuickCreate = true },
                            )
                        }
                    } else {
                        item { SectionHeader(title = stringResource(R.string.browser_recent_files)) }
                        items(
                            items = state.recentFiles,
                            key = { "act_${it.messageId}_${it.chatId}" },
                            contentType = { "home_recent_row" },
                        ) { file ->
                            FileRow(
                                file = file,
                                onClick = {
                                    vm.openOrPreviewFile(
                                        file = file,
                                        onOpenVideo = onOpenVideo,
                                        onOpenImage = onOpenImage,
                                        onOpenPdf = onOpenPdf,
                                        onOpenZip = onOpenZip,
                                        onOpenText = onOpenText,
                                        onOpenHtml = onOpenHtml,
                                        onOpenFolder = onOpenFolder,
                                    )
                                },
                                onMore = { detailsItem = file },
                            )
                        }
                    }
                }
                HomeTab.OFFLINE -> {
                    item { SectionHeader(title = stringResource(R.string.home_tab_offline)) }
                    if (state.offlineFiles.isEmpty()) {
                        item {
                            Text(
                                text = stringResource(R.string.home_offline_empty),
                                style = TgTypography.Display.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(horizontal = 20.dp, vertical = 12.dp),
                            )
                        }
                    } else {
                        items(
                            items = state.offlineFiles,
                            key = { "off_${it.messageId}_${it.chatId}" },
                            contentType = { "home_recent_row" },
                        ) { file ->
                            FileRow(
                                file = file,
                                onClick = {
                                    vm.openOrPreviewFile(
                                        file = file,
                                        onOpenVideo = onOpenVideo,
                                        onOpenImage = onOpenImage,
                                        onOpenPdf = onOpenPdf,
                                        onOpenZip = onOpenZip,
                                        onOpenText = onOpenText,
                                        onOpenHtml = onOpenHtml,
                                        onOpenFolder = onOpenFolder,
                                    )
                                },
                                onMore = { detailsItem = file },
                            )
                        }
                    }
                }
                HomeTab.STARRED -> {
                    if (state.starredFiles.isEmpty()) {
                        item {
                            EditorialEmptyState(
                                icon = Icons.Filled.Star,
                                title = stringResource(R.string.home_tab_empty_title),
                                description = stringResource(R.string.home_tab_empty_desc),
                            )
                        }
                    } else {
                        item { SectionHeader(title = stringResource(R.string.browser_starred_files)) }
                        items(
                            items = state.starredFiles,
                            key = { "allstar_${it.messageId}_${it.chatId}" },
                            contentType = { "home_recent_row" },
                        ) { file ->
                            FileRow(
                                file = file,
                                onClick = {
                                    vm.openOrPreviewFile(
                                        file = file,
                                        onOpenVideo = onOpenVideo,
                                        onOpenImage = onOpenImage,
                                        onOpenPdf = onOpenPdf,
                                        onOpenZip = onOpenZip,
                                        onOpenText = onOpenText,
                                        onOpenHtml = onOpenHtml,
                                        onOpenFolder = onOpenFolder,
                                    )
                                },
                                onMore = { detailsItem = file },
                            )
                        }
                    }
                }
            }

            // Saved Messages
            item { SectionHeader(title = savedTitle) }
            item {
                val ready = state.savedMessagesChatId != 0L
                val savedSize = if (ready) state.folderSizes[state.savedMessagesChatId] ?: 0L else 0L
                FolderRow(
                    title = savedTitle,
                    subtitle = when {
                        !ready -> stringResource(R.string.browser_connecting)
                        savedSize > 0 -> "${savedSize.toHumanSize()} · ${stringResource(R.string.browser_saved_messages_subtitle)}"
                        else -> stringResource(R.string.browser_saved_messages_subtitle)
                    },
                    icon = Icons.Filled.Bookmark,
                    tint = MaterialTheme.colorScheme.primary,
                    isLocked = ready && state.savedMessagesChatId in state.lockedFolderChatIds,
                    enabled = ready,
                    onClick = { onOpenFolder(state.savedMessagesChatId, savedTitle) },
                )
            }
        }
                }
            }
        }
    }

    if (showQuickCreate) {
        ModalBottomSheet(
            onDismissRequest = { showQuickCreate = false },
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
            shape = TgShapes.BottomSheet,
            containerColor = MaterialTheme.colorScheme.surfaceContainer,
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .navigationBarsPadding()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 20.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Text(
                    text = stringResource(R.string.home_quick_create_title),
                    style = TgTypography.Display.titleLarge,
                    color = MaterialTheme.colorScheme.onSurface,
                    fontWeight = FontWeight.Bold,
                )
                Text(
                    text = stringResource(R.string.home_quick_target_label),
                    style = TgTypography.Display.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    if (state.savedMessagesChatId != 0L) {
                        EditorialPillChip(
                            selected = selectedTargetChatId == state.savedMessagesChatId || selectedTargetChatId == 0L,
                            onClick = { selectedTargetChatId = state.savedMessagesChatId },
                            label = savedTitle,
                        )
                    }
                    state.folders.forEach { folder ->
                        EditorialPillChip(
                            selected = selectedTargetChatId == folder.channelId,
                            onClick = { selectedTargetChatId = folder.channelId },
                            label = folder.title,
                        )
                    }
                }
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                QuickSheetActionRow(
                    icon = Icons.Filled.UploadFile,
                    title = stringResource(R.string.home_quick_upload_files),
                    subtitle = stringResource(R.string.home_quick_upload_files_desc),
                    onClick = {
                        showQuickCreate = false
                        multiFilePicker.launch(arrayOf("*/*"))
                    },
                )
                QuickSheetActionRow(
                    icon = Icons.Filled.DocumentScanner,
                    title = stringResource(R.string.home_quick_scan_pdf),
                    subtitle = stringResource(R.string.home_quick_scan_pdf_desc),
                    onClick = {
                        showQuickCreate = false
                        showScannerDialog = true
                    },
                )
                QuickSheetActionRow(
                    icon = Icons.Filled.FolderZip,
                    title = stringResource(R.string.home_quick_upload_zip),
                    subtitle = stringResource(R.string.home_quick_upload_zip_desc_direct),
                    onClick = {
                        showQuickCreate = false
                        zipFolderPicker.launch(null)
                    },
                )
                QuickSheetActionRow(
                    icon = Icons.Filled.CreateNewFolder,
                    title = stringResource(R.string.home_quick_new_folder),
                    subtitle = stringResource(R.string.home_quick_new_folder_desc),
                    onClick = {
                        showQuickCreate = false
                        showCreateFolder = true
                    },
                )
                Spacer(Modifier.height(12.dp))
            }
        }
    }

    if (showCreateFolder) {
        CreateFolderSheet(
            onDismiss = {
                showCreateFolder = false
                vm.refreshFolders()
            },
        )
    }

    if (showScannerDialog) {
        DocumentScannerDialog(
            onDismiss = { showScannerDialog = false },
            onPdfReady = { pdfUri ->
                showScannerDialog = false
                val target = selectedTargetChatId.takeIf { it != 0L } ?: state.savedMessagesChatId
                vm.prepareFileReview(target, listOf(pdfUri))
            },
        )
    }

    pendingReview?.let { (_, files) ->
        if (files.isNotEmpty()) {
            FileUploadReviewDialog(
                initialFiles = files,
                onDismiss = vm::dismissFileReview,
                onConfirm = vm::confirmFileReview,
                defaultWifiOnly = state.manualUploadWifiOnly,
                hasSavedPassphrase = state.hasSavedPassphrase,
                onSavePassphrase = vm::saveVaultPassphrase,
            )
        }
    }

    pendingZipFolder?.let { (_, treeUri, folderName) ->
        ZipUploadOptionsDialog(
            initialName = folderName,
            summary = zipPreviewSummary,
            summaryLoading = zipPreviewLoading,
            defaultWifiOnly = state.manualUploadWifiOnly,
            hasSavedPassphrase = state.hasSavedPassphrase,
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

    FileActionHost(
        detailsItem = detailsItem,
        onDismissDetails = { detailsItem = null },
        isDownloaded = vm::isDownloaded,
        onDownload = vm::downloadFile,
        onCopyToDownloads = vm::copyFileToDownloads,
        onDelete = vm::deleteFile,
        onToggleStar = vm::toggleStar,
        onTogglePinOffline = vm::togglePinOffline,
        onShareLink = vm::shareFileLink,
        onDecrypt = vm::startDecryptFlow,
        onSaveNote = vm::saveFileNote,
        onToggleLock = { item -> vm.setFileLocked(item, !item.isLocked) },
        onRename = vm::renameFileItem,
        onMoveToFolder = vm::moveFileToFolder,
        onCopyToFolder = vm::copyFileToFolder,
        loadFolders = vm::listFoldersForMove,
        loadSubfolders = vm::loadSubfoldersForChat,
        onCreateSubfolder = vm::createSubfolderInChat,
        onPinToHomeScreen = { item ->
            HomeShortcutHelper.pinFileShortcut(context, item.chatId, item.messageId, item.fileName)
        },
        onSendCopy = { item -> vm.sendFileCopy(item, context) },
        isShareLinkAvailable = { it.chatId != state.savedMessagesChatId },
    )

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

    if (showForwardToDriveSheet) {
        val nonVaultFolders = remember(state.folders) { state.folders.filter { !it.isVault } }
        val targetFolder = nonVaultFolders.firstOrNull()
        val targetChat = targetFolder?.channelId ?: state.savedMessagesChatId
        val targetTitle = targetFolder?.title ?: "Saved Messages"
        if (targetChat != 0L) {
            ForwardToDriveSheet(
                targetChatId = targetChat,
                targetFolderTitle = targetTitle,
                destinationFolders = nonVaultFolders,
                telegramClient = vm.clientForForward,
                onRunSavedMessagesInbox = vm::runSavedMessagesInbox,
                onCopiedMessages = vm::recordForwardedMessages,
                onDismiss = { showForwardToDriveSheet = false },
            )
        }
    }
}

@Composable
private fun QuickSheetActionRow(
    icon: ImageVector,
    title: String,
    subtitle: String,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 52.dp)
            .clip(TgShapes.Large)
            .clickable(onClick = onClick)
            .padding(horizontal = 8.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Surface(
            modifier = Modifier.size(40.dp),
            shape = TgShapes.Large,
            color = MaterialTheme.colorScheme.surfaceContainerHigh,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        ) {
            Box(contentAlignment = Alignment.Center) {
                Icon(icon, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
            }
        }
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                style = TgTypography.Display.bodyMedium,
                color = MaterialTheme.colorScheme.onSurface,
                fontWeight = FontWeight.SemiBold,
            )
            Text(
                text = subtitle,
                style = TgTypography.Display.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun StorageStatusBento(
    state: HomeUiState,
    onClick: () -> Unit,
) {
    val ringProgress = if (state.totalFiles > 0) {
        (state.totalFiles.coerceAtMost(500) / 500f).coerceIn(0.24f, 0.90f)
    } else {
        0.16f
    }
    val ringLabel = if (state.totalFiles > 0) "${state.totalFiles}" else "∞"
    val statusText = stringResource(
        if (state.cloudSyncing) R.string.home_status_syncing else R.string.home_status_synced,
    )
    val statusTint = if (state.cloudSyncing) {
        MaterialTheme.colorScheme.primary
    } else {
        MaterialTheme.colorScheme.tertiary
    }
    GlassPanel(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp)
            .clip(TgShapes.XLarge)
            .clickable(onClick = onClick),
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(3.dp)
                    .background(TgGlass.primaryGradientBrush),
            )
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(16.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                AuroraProgressRing(
                    progress = ringProgress,
                    centerLabel = ringLabel,
                    size = 66.dp,
                    strokeWidth = 6.dp,
                )
                Column(modifier = Modifier.weight(1f)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = stringResource(R.string.browser_storage_status),
                            style = TgTypography.Caption,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.primary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f).padding(end = 6.dp),
                        )
                        MidnightStatusPill(
                            text = statusText,
                            tint = statusTint,
                            icon = if (state.cloudSyncing) null else Icons.Filled.VerifiedUser,
                        )
                    }
                    Text(
                        text = if (state.totalFiles > 0) {
                            state.totalBytes.toHumanSize()
                        } else {
                            stringResource(R.string.browser_unlimited_storage)
                        },
                        style = TgTypography.Display.headlineMedium.copy(fontFeatureSettings = "tnum"),
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.padding(top = 4.dp),
                    )
                    Text(
                        text = when {
                            state.lastCloudSyncMs > 0L ->
                                "${stringResource(R.string.browser_storage_unlimited_badge)} · ${state.lastCloudSyncMs.toLocalShort()}"
                            state.totalFiles > 0 ->
                                stringResource(
                                    R.string.browser_storage_summary,
                                    state.totalBytes.toHumanSize(),
                                    state.totalFiles,
                                )
                            else -> stringResource(R.string.browser_storage_tagline)
                        },
                        style = TgTypography.Mono,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(top = 4.dp),
                    )
                }
            }
        }
    }
}

@Composable
private fun HomeQuickActionsGrid(
    encryptedVaultCount: Int,
    onUpload: () -> Unit,
    onNewFolder: () -> Unit,
    onScan: () -> Unit,
    onOpenVault: () -> Unit,
) {
    val vaultLabel = if (encryptedVaultCount > 0) {
        "${stringResource(R.string.home_vault)} ($encryptedVaultCount)"
    } else {
        stringResource(R.string.home_vault)
    }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        QuickActionTile(
            label = stringResource(R.string.home_qa_upload),
            icon = Icons.Filled.UploadFile,
            tint = MaterialTheme.colorScheme.primary,
            modifier = Modifier.weight(1f),
            onClick = onUpload,
        )
        QuickActionTile(
            label = stringResource(R.string.home_qa_new_folder),
            icon = Icons.Filled.CreateNewFolder,
            tint = MaterialTheme.colorScheme.secondary,
            modifier = Modifier.weight(1f),
            onClick = onNewFolder,
        )
        QuickActionTile(
            label = stringResource(R.string.home_qa_scan),
            icon = Icons.Filled.DocumentScanner,
            tint = Color(0xFFF59E0B),
            modifier = Modifier.weight(1f),
            onClick = onScan,
        )
        QuickActionTile(
            label = vaultLabel,
            icon = Icons.Filled.Lock,
            tint = MaterialTheme.colorScheme.tertiary,
            modifier = Modifier.weight(1f),
            onClick = onOpenVault,
        )
    }
}

@Composable
private fun QuickActionTile(
    label: String,
    icon: ImageVector,
    tint: Color,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    GlassPanel(
        modifier = modifier
            .heightIn(min = 78.dp)
            .clip(TgShapes.XLarge)
            .clickable(onClick = onClick),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 6.dp, vertical = 12.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            AuroraIconTile(
                icon = icon,
                tint = tint,
                size = 36.dp,
                iconSize = 18.dp,
            )
            Text(
                text = label,
                style = TgTypography.Caption,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun CategoriesGrid(
    counts: Map<FileFilter, Int>,
    onPickCategory: (FileFilter) -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            CategoryCard(
                label = stringResource(R.string.browser_cat_photos),
                count = counts[FileFilter.IMAGES] ?: 0,
                icon = fileFilterIcon(FileFilter.IMAGES),
                tint = fileTypeVisual(FileBucket.IMAGES).tint,
                modifier = Modifier.weight(1f),
                onClick = { onPickCategory(FileFilter.IMAGES) },
            )
            CategoryCard(
                label = stringResource(R.string.browser_cat_videos),
                count = counts[FileFilter.VIDEOS] ?: 0,
                icon = fileFilterIcon(FileFilter.VIDEOS),
                tint = fileTypeVisual(FileBucket.VIDEOS).tint,
                modifier = Modifier.weight(1f),
                onClick = { onPickCategory(FileFilter.VIDEOS) },
            )
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            CategoryCard(
                label = stringResource(R.string.browser_cat_docs),
                count = counts[FileFilter.DOCUMENTS] ?: 0,
                icon = fileFilterIcon(FileFilter.DOCUMENTS),
                tint = fileTypeVisual(FileBucket.DOCUMENTS).tint,
                modifier = Modifier.weight(1f),
                onClick = { onPickCategory(FileFilter.DOCUMENTS) },
            )
            CategoryCard(
                label = stringResource(R.string.browser_cat_audio),
                count = counts[FileFilter.AUDIO] ?: 0,
                icon = fileFilterIcon(FileFilter.AUDIO),
                tint = fileTypeVisual(FileBucket.AUDIO).tint,
                modifier = Modifier.weight(1f),
                onClick = { onPickCategory(FileFilter.AUDIO) },
            )
        }
        // Compact Archives bar keeps all 5 file categories 1-tap reachable
        val archiveCount = counts[FileFilter.ARCHIVES] ?: 0
        val archiveTint = fileTypeVisual(FileBucket.ARCHIVES).tint
        GlassPanel(
            modifier = Modifier
                .fillMaxWidth()
                .clip(TgShapes.XLarge)
                .clickable { onPickCategory(FileFilter.ARCHIVES) },
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                AuroraIconTile(
                    icon = fileFilterIcon(FileFilter.ARCHIVES),
                    tint = archiveTint,
                    size = 34.dp,
                    iconSize = 18.dp,
                )
                Text(
                    text = stringResource(R.string.browser_cat_archives),
                    style = TgTypography.Display.bodyMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.weight(1f),
                )
                Text(
                    text = stringResource(R.string.home_cat_files_count, archiveCount),
                    style = TgTypography.Mono,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Icon(
                    Icons.Filled.ChevronRight,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(18.dp),
                )
            }
        }
    }
}

@Composable
private fun CategoryCard(
    label: String,
    count: Int,
    icon: ImageVector,
    tint: Color,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    GlassPanel(
        modifier = modifier
            .clip(TgShapes.XLarge)
            .clickable(onClick = onClick),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            AuroraIconTile(
                icon = icon,
                tint = tint,
                size = 42.dp,
                iconSize = 20.dp,
            )
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = label,
                    style = TgTypography.Display.bodyMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = stringResource(R.string.home_cat_files_count, count),
                    style = TgTypography.Mono,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun StarredCard(
    file: FileCacheEntity,
    onClick: () -> Unit,
    onLongClick: () -> Unit = {},
) {
    val context = LocalContext.current
    val (icon, tint) = fileTypeVisual(classifyFile(file.mimeType, file.fileName))
    var loadFailed by remember(file.thumbnailPath) { mutableStateOf(false) }
    val thumbRequest = remember(file.thumbnailPath, context) {
        file.thumbnailPath
            ?.takeIf { it.isNotBlank() && !it.endsWith(".tgethumb", ignoreCase = true) }
            ?.let { path ->
                ImageRequest.Builder(context)
                    .data(File(path))
                    .size(Size(360, 360))
                    .crossfade(false)
                    .build()
            }
    }
    GlassPanel(
        modifier = Modifier
            .width(156.dp)
            .clip(TgShapes.XLarge)
            .combinedClickable(onClick = onClick, onLongClick = onLongClick),
    ) {
        Column(modifier = Modifier.padding(12.dp)) {
            if (!loadFailed && thumbRequest != null) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(72.dp)
                        .clip(TgShapes.Large)
                        .background(MaterialTheme.colorScheme.surfaceContainerLow),
                ) {
                    AsyncImage(
                        model = thumbRequest,
                        contentDescription = file.fileName,
                        contentScale = ContentScale.Crop,
                        onError = { loadFailed = true },
                        modifier = Modifier.fillMaxSize(),
                    )
                    Box(
                        modifier = Modifier
                            .align(Alignment.TopEnd)
                            .padding(6.dp)
                            .size(22.dp)
                            .clip(CircleShape)
                            .background(Color.Black.copy(alpha = 0.55f)),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            Icons.Filled.Star,
                            contentDescription = stringResource(R.string.browser_starred_badge),
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(13.dp),
                        )
                    }
                }
            } else {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(
                        modifier = Modifier
                            .size(34.dp)
                            .clip(TgShapes.Large)
                            .background(tint.copy(alpha = 0.15f)),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(icon, contentDescription = null, tint = tint, modifier = Modifier.size(18.dp))
                    }
                    Icon(
                        Icons.Filled.Star,
                        contentDescription = stringResource(R.string.browser_starred_badge),
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(16.dp),
                    )
                }
            }
            Text(
                file.fileName,
                style = TgTypography.Display.bodySmall,
                color = MaterialTheme.colorScheme.onSurface,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(top = 10.dp),
            )
            Text(
                file.fileSize.toHumanSize(),
                style = TgTypography.Mono,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
            )
        }
    }
}

@Composable
private fun SectionHeader(
    title: String,
    actionLabel: String? = null,
    onAction: (() -> Unit)? = null,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Text(
            text = title,
            style = TgTypography.Display.titleMedium,
            fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.colorScheme.onBackground,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        if (actionLabel != null && onAction != null) {
            Box(
                modifier = Modifier
                    .heightIn(min = 48.dp)
                    .clip(TgShapes.Pill)
                    .clickable(onClick = onAction)
                    .padding(horizontal = 10.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = actionLabel,
                    style = TgTypography.Display.labelMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.primary,
                )
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun RecentMediaCard(
    file: FileCacheEntity,
    onClick: () -> Unit,
    onLongClick: () -> Unit = {},
) {
    val context = LocalContext.current
    val (icon, tint) = fileTypeVisual(classifyFile(file.mimeType, file.fileName))
    var loadFailed by remember(file.thumbnailPath) { mutableStateOf(false) }
    val thumbRequest = remember(file.thumbnailPath, context) {
        file.thumbnailPath
            ?.takeIf { it.isNotBlank() && !it.endsWith(".tgethumb", ignoreCase = true) }
            ?.let { path ->
                ImageRequest.Builder(context)
                    .data(File(path))
                    .size(Size(360, 360))
                    .crossfade(false)
                    .build()
            }
    }
    GlassPanel(
        modifier = Modifier
            .width(156.dp)
            .clip(TgShapes.XLarge)
            .combinedClickable(onClick = onClick, onLongClick = onLongClick),
    ) {
        Column(modifier = Modifier.padding(10.dp)) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(84.dp)
                    .clip(TgShapes.Large)
                    .background(tint.copy(alpha = 0.10f)),
                contentAlignment = Alignment.Center,
            ) {
                if (!loadFailed && thumbRequest != null) {
                    AsyncImage(
                        model = thumbRequest,
                        contentDescription = file.fileName,
                        contentScale = ContentScale.Crop,
                        onError = { loadFailed = true },
                        modifier = Modifier.fillMaxSize(),
                    )
                } else {
                    AuroraIconTile(
                        icon = icon,
                        tint = tint,
                        size = 44.dp,
                        iconSize = 22.dp,
                    )
                }
            }
            Text(
                text = file.fileName,
                style = TgTypography.Display.bodySmall,
                color = MaterialTheme.colorScheme.onSurface,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(top = 8.dp),
            )
            Text(
                text = "${file.fileSize.toHumanSize()} · ${file.date.toLocalShort()}",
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
private fun FileRow(
    file: FileCacheEntity,
    onClick: () -> Unit,
    onMore: () -> Unit = {},
) {
    val (icon, tint) = fileTypeVisual(classifyFile(file.mimeType, file.fileName))
    GlassPanel(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp)
            .clip(TgShapes.XLarge)
            .combinedClickable(onClick = onClick, onLongClick = onMore),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                modifier = Modifier
                    .size(44.dp)
                    .clip(TgShapes.Large)
                    .background(tint.copy(alpha = 0.15f)),
                contentAlignment = Alignment.Center,
            ) {
                FileThumbnail(
                    item = file,
                    fallbackIcon = icon,
                    fallbackTint = tint,
                    sizePx = 160,
                    encryptedPreviewFingerprint = null,
                    fallbackIconSize = 20.dp,
                )
            }
            Column(
                modifier = Modifier
                    .weight(1f)
                    .padding(horizontal = 12.dp),
            ) {
                Text(
                    file.fileName,
                    style = TgTypography.Display.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    "${file.fileSize.toHumanSize()} · ${file.date.toLocalShort()}",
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
private fun FolderRow(
    title: String,
    subtitle: String,
    icon: ImageVector,
    tint: Color,
    isLocked: Boolean = false,
    enabled: Boolean = true,
    onClick: () -> Unit,
) {
    GlassPanel(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp)
            .clip(TgShapes.XLarge)
            .clickable(enabled = enabled, onClick = onClick),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                modifier = Modifier
                    .size(40.dp)
                    .clip(TgShapes.Large)
                    .background(tint.copy(alpha = 0.15f)),
                contentAlignment = Alignment.Center,
            ) {
                Icon(icon, contentDescription = null, tint = tint, modifier = Modifier.size(20.dp))
            }
            Column(
                modifier = Modifier
                    .weight(1f)
                    .padding(horizontal = 12.dp),
            ) {
                Text(
                    title,
                    style = TgTypography.Display.titleMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    subtitle,
                    style = TgTypography.Mono,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            if (isLocked) {
                Icon(
                    Icons.Filled.Lock,
                    contentDescription = stringResource(R.string.folders_locked_badge),
                    tint = MaterialTheme.colorScheme.tertiary,
                    modifier = Modifier
                        .padding(end = 6.dp)
                        .size(16.dp),
                )
            }
            Icon(
                Icons.Filled.ChevronRight,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(20.dp),
            )
        }
    }
}

@Composable
private fun QuickActionPill(
    label: String,
    icon: ImageVector,
    tint: Color,
    modifier: Modifier = Modifier,
    isPrimary: Boolean = false,
    onClick: () -> Unit,
) {
    Surface(
        shape = TgShapes.Pill,
        color = if (isPrimary) {
            MaterialTheme.colorScheme.primaryContainer
        } else {
            com.tgdrive.designsystem.components.TgGlass.surfaceColor
        },
        border = if (isPrimary) {
            BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.55f))
        } else {
            BorderStroke(1.dp, com.tgdrive.designsystem.components.TgGlass.borderBrush)
        },
        modifier = modifier
            .heightIn(min = 48.dp)
            .clip(TgShapes.Pill)
            .clickable(onClick = onClick),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Surface(
                modifier = Modifier.size(32.dp),
                shape = CircleShape,
                color = tint.copy(alpha = 0.14f),
                border = BorderStroke(1.dp, tint.copy(alpha = 0.28f)),
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(icon, contentDescription = null, tint = tint, modifier = Modifier.size(18.dp))
                }
            }
            Text(
                text = label,
                style = TgTypography.Display.bodySmall.copy(fontFeatureSettings = "tnum"),
                color = if (isPrimary) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurface,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun HomeGreetingHeader(
    cloudSyncing: Boolean,
    onOpenAnalytics: () -> Unit,
    onOpenSettings: () -> Unit,
) {
    val greetingRes = remember {
        when (Calendar.getInstance().get(Calendar.HOUR_OF_DAY)) {
            in 5..11 -> R.string.home_greeting_morning
            in 12..17 -> R.string.home_greeting_afternoon
            else -> R.string.home_greeting_evening
        }
    }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 16.dp, end = 8.dp, top = 10.dp, bottom = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        MidnightBrandEmblem(size = 38.dp, showAura = false)
        Column(
            modifier = Modifier
                .weight(1f)
                .padding(horizontal = 12.dp),
        ) {
            Text(
                text = stringResource(greetingRes),
                style = TgTypography.Caption,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = stringResource(R.string.browser_brand_name),
                style = TgTypography.Display.headlineSmall,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onBackground,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        val analyticsDesc = stringResource(R.string.analytics_entry_title)
        IconButton(
            onClick = onOpenAnalytics,
            modifier = Modifier
                .size(48.dp)
                .semantics { contentDescription = analyticsDesc },
        ) {
            Surface(
                modifier = Modifier.size(38.dp),
                shape = CircleShape,
                color = TgGlass.surfaceColor,
                border = BorderStroke(1.dp, TgGlass.borderBrush),
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        imageVector = Icons.Filled.BarChart,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.size(19.dp),
                    )
                }
            }
        }
        val syncSettingsDesc = stringResource(R.string.home_sync_settings)
        IconButton(
            onClick = onOpenSettings,
            modifier = Modifier
                .size(48.dp)
                .semantics { contentDescription = syncSettingsDesc },
        ) {
            Surface(
                modifier = Modifier.size(38.dp),
                shape = CircleShape,
                color = TgGlass.surfaceColor,
                border = BorderStroke(1.dp, TgGlass.borderBrush),
            ) {
                Box(contentAlignment = Alignment.Center) {
                    if (cloudSyncing) {
                        CircularProgressIndicator(
                            strokeWidth = 2.dp,
                            color = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(18.dp),
                        )
                    } else {
                        Icon(
                            imageVector = Icons.Filled.Settings,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(19.dp),
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun HomeSearchPill(
    onOpenSearch: () -> Unit,
) {
    Surface(
        shape = TgShapes.Pill,
        color = TgGlass.surfaceColor,
        border = BorderStroke(1.dp, TgGlass.borderBrush),
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 6.dp)
            .heightIn(min = 50.dp)
            .clip(TgShapes.Pill)
            .clickable(onClick = onOpenSearch),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                imageVector = Icons.Filled.Search,
                contentDescription = stringResource(R.string.browser_search),
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(20.dp),
            )
            Spacer(Modifier.width(12.dp))
            Text(
                text = stringResource(R.string.home_search_placeholder),
                style = TgTypography.Display.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}
