package com.tgdrive.feature.browser

import android.content.Intent
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items as gridItems
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.InsertDriveFile
import androidx.compose.material.icons.automirrored.filled.ViewList
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.GridView
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.LockOpen
import androidx.compose.material.icons.filled.PauseCircleOutline
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.tgdrive.core.common.Log
import com.tgdrive.core.common.isHtmlFile
import com.tgdrive.core.common.toHumanSize
import com.tgdrive.core.download.DownloadStatus
import com.tgdrive.core.zip.ZipEntryInfo
import com.tgdrive.designsystem.components.EmptyState as DsEmptyState
import com.tgdrive.designsystem.theme.TgShapes
import com.tgdrive.designsystem.theme.TgTypography
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import java.io.File

private sealed interface ZipBrowserItem {
    val sortKey: String

    data class FolderNode(
        val name: String,
        val fullPrefix: String,
        val descendantCount: Int,
        val encrypted: Boolean,
    ) : ZipBrowserItem {
        override val sortKey: String = name.lowercase()
    }

    data class FileNode(
        val displayName: String,
        val entry: ZipEntryInfo,
    ) : ZipBrowserItem {
        override val sortKey: String = displayName.lowercase()
    }
}

/**
 * In-app ZIP file browser with hierarchical folder navigation, entry previews,
 * in-session password memory, and FileProvider handoff.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ZipBrowserScreen(
    messageId: Long,
    onBack: () -> Unit,
    chatId: Long = 0L,
    initialEntryPath: String = "",
    onOpenLocalVideo: (String) -> Unit = {},
    onOpenLocalPdf: (String, String) -> Unit = { _, _ -> },
    onOpenLocalText: (String, String) -> Unit = { _, _ -> },
    onOpenLocalHtml: (String, String) -> Unit = { _, _ -> },
    onOpenZipHtml: (Long, Long, String, String?) -> Unit = { _, _, _, _ -> },
    onPlayLocalAudio: (String, String) -> Unit = { _, _ -> },
    vm: ZipBrowserViewModel = hiltViewModel(),
) {
    val state by vm.state.collectAsStateWithLifecycle()
    val downloadState by vm.downloadManager.state.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val focusManager = LocalFocusManager.current
    val snackbarHostState = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()

    val downloadItem =
        remember(chatId, messageId, downloadState.items) {
            downloadState.items.find {
                it.id == messageId && (chatId == 0L || it.chatId == 0L || it.chatId == chatId)
            }
        }
    val localPath =
        remember(state.resolvedLocalPath, downloadItem) {
            state.resolvedLocalPath
                ?: downloadItem?.takeIf { it.status == DownloadStatus.DONE }?.localPath
        }

    var currentPath by remember(chatId, messageId, initialEntryPath) {
        val norm = initialEntryPath.replace('\\', '/').trimStart('/')
        val prefix = norm.substringBeforeLast('/', "")
        mutableStateOf(if (prefix.isNotEmpty()) "$prefix/" else "")
    }
    var searchQuery by remember { mutableStateOf("") }
    var isGridView by remember { mutableStateOf(false) }
    var passwordInput by remember { mutableStateOf("") }
    var showPasswordDialog by remember { mutableStateOf<String?>(null) }
    var passwordForExtractAll by remember { mutableStateOf(false) }
    var passwordForSaveEntry by remember { mutableStateOf(false) }
    var passwordForPreviewsOnly by remember { mutableStateOf(false) }
    var pendingHtmlEntry by remember { mutableStateOf<String?>(null) }
    var imageViewerPaths by remember { mutableStateOf<List<String>>(emptyList()) }
    var imageViewerInitialIndex by remember { mutableStateOf(0) }

    val noViewerMsg = stringResource(R.string.zip_browser_no_viewer)

    BackHandler(enabled = (searchQuery.isNotEmpty() || currentPath.isNotEmpty()) && imageViewerPaths.isEmpty()) {
        if (searchQuery.isNotEmpty()) {
            searchQuery = ""
        } else {
            currentPath = parentZipPrefix(currentPath)
        }
    }

    LaunchedEffect(chatId, messageId) {
        vm.ensureArchiveQueued(chatId, messageId)
    }

    LaunchedEffect(localPath) {
        if (localPath != null && (localPath != state.loadedLocalPath || !state.zipReady)) {
            vm.load(
                zipPath = localPath,
                chatId = chatId,
                messageId = messageId,
                zipFileName = downloadItem?.fileName.orEmpty(),
            )
        }
    }

    // Show extraction failures or status messages as snackbars while keeping the entry list intact.
    LaunchedEffect(state.error, state.zipReady) {
        val err = state.error ?: return@LaunchedEffect
        if (state.zipReady) {
            vm.clearError()
            snackbarHostState.showSnackbar(err)
        }
    }

    LaunchedEffect(state.statusMessage) {
        val msg = state.statusMessage ?: return@LaunchedEffect
        vm.clearStatusMessage()
        snackbarHostState.showSnackbar(msg)
    }

    LaunchedEffect(state.extractedPath) {
        val path = state.extractedPath ?: return@LaunchedEffect
        vm.clearExtractedPath()
        val file = File(path)
        when (val route = routeForExtractedFile(file.name, path)) {
            is ExtractedFileRoute.ImageView -> {
                imageViewerPaths = listOf(route.localPath)
                imageViewerInitialIndex = 0
            }
            is ExtractedFileRoute.VideoView -> onOpenLocalVideo(route.localPath)
            is ExtractedFileRoute.AudioPlay -> onPlayLocalAudio(route.localPath, route.fileName)
            is ExtractedFileRoute.PdfView -> onOpenLocalPdf(route.localPath, route.fileName)
            is ExtractedFileRoute.TextView -> onOpenLocalText(route.localPath, route.fileName)
            is ExtractedFileRoute.HtmlView -> onOpenLocalHtml(route.localPath, route.fileName)
            is ExtractedFileRoute.External -> {
                if (!openExternal(context, file, route.mimeType)) {
                    scope.launch { snackbarHostState.showSnackbar(noViewerMsg) }
                }
            }
        }
    }

    LaunchedEffect(state.imageViewerData) {
        val data = state.imageViewerData ?: return@LaunchedEffect
        vm.clearImageViewerData()
        imageViewerPaths = data.paths
        imageViewerInitialIndex = data.initialIndex
    }

    LaunchedEffect(state.unlockedPassword, pendingHtmlEntry) {
        val htmlEntry = pendingHtmlEntry ?: return@LaunchedEffect
        if (state.unlockedPassword != null) {
            pendingHtmlEntry = null
            showPasswordDialog = null
            passwordForPreviewsOnly = false
            val resolvedChat = state.resolvedChatId.takeIf { it != 0L } ?: chatId
            onOpenZipHtml(resolvedChat, messageId, htmlEntry, localPath)
        }
    }

    val visibleItems =
        remember(state.entries, currentPath, searchQuery) {
            val q = searchQuery.trim()
            if (q.isBlank()) {
                buildDirectoryItems(state.entries, currentPath)
            } else {
                val tokens = com.tgdrive.feature.browser.search.SmartSearchEngine.tokenize(q)
                state.entries
                    .filter { !it.isDirectory }
                    .filter { entry ->
                        val lower = entry.name.lowercase()
                        lower.contains(q.lowercase()) ||
                            (tokens.isNotEmpty() && tokens.all { lower.contains(it) })
                    }
                    .map { entry ->
                        ZipBrowserItem.FileNode(
                            displayName = entry.name,
                            entry = entry,
                        )
                    }
                    .sortedBy { it.sortKey }
            }
        }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        snackbarHost = {
            SnackbarHost(
                hostState = snackbarHostState,
                modifier = Modifier.padding(
                    bottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding(),
                ),
            )
        },
    ) { _ ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(MaterialTheme.colorScheme.background),
        ) {
            Column(modifier = Modifier.fillMaxSize()) {
                TopAppBar(
                    colors = TopAppBarDefaults.topAppBarColors(
                        containerColor = MaterialTheme.colorScheme.background,
                    ),
                    navigationIcon = {
                        IconButton(
                            onClick = onBack,
                            modifier = Modifier.size(48.dp),
                        ) {
                            Icon(
                                Icons.AutoMirrored.Filled.ArrowBack,
                                contentDescription = stringResource(R.string.zip_browser_back),
                                tint = MaterialTheme.colorScheme.onBackground,
                            )
                        }
                    },
                    title = {
                        Column {
                            Text(
                                text = state.archiveFileName
                                    .ifBlank { downloadItem?.fileName.orEmpty() }
                                    .ifBlank { stringResource(R.string.zip_browser_title) },
                                style = TgTypography.Display.titleLarge,
                                color = MaterialTheme.colorScheme.onBackground,
                                fontWeight = FontWeight.Bold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text(
                                text = stringResource(R.string.zip_browser_entries_count, state.entries.size),
                                style = TgTypography.Tabular,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    },
                    actions = {
                        if (state.zipReady && state.entries.isNotEmpty()) {
                            IconButton(
                                onClick = { isGridView = !isGridView },
                                modifier = Modifier.size(48.dp),
                            ) {
                                Icon(
                                    imageVector = if (isGridView) Icons.AutoMirrored.Filled.ViewList else Icons.Filled.GridView,
                                    contentDescription = stringResource(
                                        if (isGridView) R.string.zip_browser_toggle_list else R.string.zip_browser_toggle_grid,
                                    ),
                                    tint = MaterialTheme.colorScheme.onBackground,
                                )
                            }
                            if (state.extractingAll) {
                                CircularProgressIndicator(
                                    modifier = Modifier.padding(end = 12.dp).size(22.dp),
                                    color = MaterialTheme.colorScheme.primary,
                                    strokeWidth = 2.dp,
                                )
                            } else {
                                IconButton(
                                    onClick = {
                                        passwordForExtractAll = false
                                        pendingHtmlEntry = null
                                        vm.extractAllToDownloads(
                                            onNeedPassword = {
                                                passwordForExtractAll = true
                                                showPasswordDialog = currentPath.ifBlank {
                                                    downloadItem?.fileName ?: "archive.zip"
                                                }
                                            },
                                        )
                                    },
                                    modifier = Modifier.size(48.dp),
                                ) {
                                    Icon(
                                        Icons.Filled.Download,
                                        contentDescription = stringResource(R.string.zip_browser_extract_all),
                                        tint = MaterialTheme.colorScheme.primary,
                                    )
                                }
                            }
                        }
                    },
                )

                // In-ZIP live search bar
                if (state.zipReady) {
                    OutlinedTextField(
                        value = searchQuery,
                        onValueChange = { searchQuery = it },
                        placeholder = { Text(stringResource(R.string.zip_browser_search_hint)) },
                        leadingIcon = { Icon(Icons.Filled.Search, contentDescription = null) },
                        trailingIcon = {
                            if (searchQuery.isNotEmpty()) {
                                IconButton(
                                    onClick = { searchQuery = "" },
                                    modifier = Modifier.size(48.dp),
                                ) {
                                    Icon(Icons.Filled.Close, contentDescription = stringResource(R.string.browser_clear))
                                }
                            }
                        },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                        keyboardActions = KeyboardActions(onSearch = { focusManager.clearFocus() }),
                        shape = TgShapes.Large,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 4.dp),
                    )
                }

                // Unlock previews banner for password-protected archives
                if (state.zipReady && state.passwordRequired && state.unlockedPassword == null) {
                    Surface(
                        shape = TgShapes.XLarge,
                        color = MaterialTheme.colorScheme.surfaceContainer,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 4.dp),
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Icon(
                                Icons.Filled.Lock,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(18.dp),
                            )
                            Column(modifier = Modifier.weight(1f).padding(horizontal = 10.dp)) {
                                Text(
                                    text = stringResource(R.string.zip_unlock_previews_title),
                                    style = TgTypography.Display.bodySmall,
                                    fontWeight = FontWeight.SemiBold,
                                    color = MaterialTheme.colorScheme.onSurface,
                                )
                                Text(
                                    text = stringResource(R.string.zip_unlock_previews_desc),
                                    style = TgTypography.Caption,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                            if (state.hasSavedBackupPassphrase) {
                                TextButton(
                                    onClick = { vm.unlockPreviewsWithSavedPassphrase() },
                                    modifier = Modifier.heightIn(min = 48.dp),
                                ) {
                                    Text(
                                        stringResource(R.string.zip_unlock_previews_vault),
                                        fontWeight = FontWeight.Bold,
                                    )
                                }
                            }
                            TextButton(
                                onClick = {
                                    passwordForExtractAll = false
                                    passwordForPreviewsOnly = true
                                    pendingHtmlEntry = null
                                    showPasswordDialog = downloadItem?.fileName ?: "archive.zip"
                                },
                                modifier = Modifier.heightIn(min = 48.dp),
                            ) {
                                Text(stringResource(R.string.zip_unlock_previews_password))
                            }
                        }
                    }
                }

                // Multi-part split archive banner (.z01/.z02/.. + .zip)
                if (state.zipReady && state.splitPartsTotal > 1 && state.splitMergedPath == null) {
                    Surface(
                        shape = TgShapes.XLarge,
                        color = MaterialTheme.colorScheme.surfaceContainer,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 4.dp),
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = if (state.reassemblingSplit) {
                                        stringResource(
                                            R.string.zip_split_banner_progress,
                                            state.splitPartsDownloaded,
                                            state.splitPartsTotal,
                                        )
                                    } else {
                                        stringResource(R.string.zip_split_banner_title, state.splitPartsTotal)
                                    },
                                    style = TgTypography.Display.bodySmall.copy(fontFeatureSettings = "tnum"),
                                    fontWeight = FontWeight.SemiBold,
                                    color = MaterialTheme.colorScheme.onSurface,
                                )
                                if (state.reassemblingSplit && state.splitPartsTotal > 0) {
                                    LinearProgressIndicator(
                                        progress = {
                                            (state.splitPartsDownloaded.toFloat() / state.splitPartsTotal.toFloat())
                                                .coerceIn(0f, 1f)
                                        },
                                        strokeCap = StrokeCap.Round,
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(top = 6.dp),
                                    )
                                }
                            }
                            if (!state.reassemblingSplit) {
                                TextButton(
                                    onClick = { vm.downloadAndReassembleSplitArchive() },
                                    modifier = Modifier.heightIn(min = 48.dp),
                                ) {
                                    Text(
                                        stringResource(R.string.zip_split_banner_action),
                                        fontWeight = FontWeight.Bold,
                                    )
                                }
                            }
                        }
                    }
                }

                // Remote surgical-peek banner before full download
                if (state.zipReady && state.remotePreviewOnly && localPath == null) {
                    Surface(
                        shape = TgShapes.XLarge,
                        color = MaterialTheme.colorScheme.surfaceContainer,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 4.dp),
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = stringResource(R.string.zip_remote_preview_title),
                                    style = TgTypography.Display.bodySmall,
                                    fontWeight = FontWeight.SemiBold,
                                    color = MaterialTheme.colorScheme.onSurface,
                                )
                                Text(
                                    text = stringResource(R.string.zip_remote_preview_desc),
                                    style = TgTypography.Caption,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                            TextButton(
                                onClick = { vm.downloadFullArchive() },
                                modifier = Modifier.heightIn(min = 48.dp),
                            ) {
                                Text(
                                    stringResource(R.string.zip_remote_preview_action),
                                    fontWeight = FontWeight.Bold,
                                )
                            }
                        }
                    }
                }

                // Breadcrumbs when inside a subfolder (and not searching)
                if (state.zipReady && currentPath.isNotEmpty() && searchQuery.isBlank()) {
                    BreadcrumbBar(
                        currentPath = currentPath,
                        onSelectPrefix = { currentPath = it },
                    )
                }

                val loadError = state.error
                when {
                    state.loading -> LoadingState()
                    !state.zipReady && loadError != null ->
                        LoadErrorState(
                            error = loadError,
                            onRetry = if (localPath != null) {
                                {
                                    vm.load(
                                        zipPath = localPath,
                                        chatId = chatId,
                                        messageId = messageId,
                                        zipFileName = downloadItem?.fileName.orEmpty(),
                                    )
                                }
                            } else {
                                null
                            },
                            onRedownload = if (chatId != 0L || messageId != 0L) {
                                { vm.forceRedownloadArchive() }
                            } else {
                                null
                            },
                            onDismiss = {
                                vm.clearError()
                                onBack()
                            },
                        )
                    !state.zipReady && localPath == null && downloadItem?.status == DownloadStatus.FAILED ->
                        DownloadFailedState(
                            error = downloadItem.errorMessage,
                            onRetry = { vm.downloadManager.enqueue(downloadItem) },
                        )
                    !state.zipReady && localPath == null && downloadItem?.status == DownloadStatus.PAUSED ->
                        DownloadInactiveState(
                            title = stringResource(R.string.zip_browser_paused),
                            detail = downloadItem.errorMessage,
                            actionLabel = stringResource(R.string.zip_browser_resume_download),
                            onAction = { vm.downloadManager.resume(downloadItem.chatId, downloadItem.id) },
                        )
                    !state.zipReady && localPath == null && downloadItem?.status == DownloadStatus.CANCELLED ->
                        DownloadInactiveState(
                            title = stringResource(R.string.zip_browser_cancelled),
                            detail = downloadItem.errorMessage,
                            actionLabel = stringResource(R.string.zip_browser_retry),
                            onAction = { vm.downloadManager.enqueue(downloadItem) },
                        )
                    !state.zipReady && localPath == null -> {
                        val clamped = downloadItem?.progress?.takeIf { it.isFinite() }?.coerceIn(0f, 1f) ?: 0f
                        DownloadingState(
                            fileName = downloadItem?.fileName ?: "#$messageId",
                            progress = clamped,
                            hasKnownSize = (downloadItem?.totalBytes ?: 0L) > 0L,
                        )
                    }
                    state.entries.isEmpty() && state.zipReady ->
                        ArchiveEmptyState(
                            message = stringResource(R.string.zip_browser_empty),
                            actionLabel = stringResource(R.string.zip_browser_redownload),
                            onAction = { vm.forceRedownloadArchive() },
                        )
                    visibleItems.isEmpty() && state.zipReady ->
                        when {
                            searchQuery.isNotBlank() -> ArchiveEmptyState(
                                message = stringResource(R.string.zip_browser_folder_empty),
                                actionLabel = stringResource(R.string.zip_browser_clear_search),
                                onAction = { searchQuery = "" },
                            )
                            currentPath.isNotEmpty() -> ArchiveEmptyState(
                                message = stringResource(R.string.zip_browser_folder_empty),
                                actionLabel = stringResource(R.string.zip_browser_back_to_root),
                                onAction = { currentPath = "" },
                            )
                            else -> ArchiveEmptyState(
                                message = stringResource(R.string.zip_browser_folder_empty),
                            )
                        }
                    else ->
                        EntriesContent(
                            currentPath = currentPath,
                            items = visibleItems,
                            allEntries = state.entries,
                            isGridView = isGridView,
                            extractingEntry = state.extractingEntry,
                            zipPath = localPath,
                            remoteArchiveKey = if (localPath == null && state.remotePreviewOnly) state.remoteArchiveKey else null,
                            unlockedPassword = state.unlockedPassword,
                            backupCrypto = vm.backupCrypto,
                            onFetchRemoteEntry = vm::fetchRemoteEntryForThumbnail,
                            onFolderClick = { folder -> currentPath = folder.fullPrefix },
                            onFileClick = { fileNode ->
                                val entry = fileNode.entry
                                passwordForExtractAll = false
                                passwordForSaveEntry = false
                                passwordForPreviewsOnly = false
                                pendingHtmlEntry = null
                                val ext = entry.name.substringAfterLast('.', "").lowercase()
                                val imageExts = setOf(
                                    "jpg", "jpeg", "png", "gif", "webp", "bmp", "heic", "heif", "avif",
                                )
                                val canOpenZipHtml = !entry.isEncrypted ||
                                    state.unlockedPassword != null ||
                                    vm.hasCachedPassword()
                                if (isHtmlFile(null, entry.name)) {
                                    if (canOpenZipHtml) {
                                        val resolvedChat = state.resolvedChatId.takeIf { it != 0L } ?: chatId
                                        onOpenZipHtml(resolvedChat, messageId, entry.name, localPath)
                                    } else {
                                        pendingHtmlEntry = entry.name
                                        passwordForPreviewsOnly = true
                                        showPasswordDialog = entry.name
                                    }
                                } else if (ext in imageExts) {
                                    val siblingImages = visibleItems
                                        .filterIsInstance<ZipBrowserItem.FileNode>()
                                        .map { it.entry }
                                        .filter {
                                            it.name.substringAfterLast('.', "").lowercase() in
                                                setOf("jpg", "jpeg", "png", "gif", "webp", "bmp", "heic", "heif", "avif")
                                        }
                                    vm.openImageEntryWithSiblings(entry, siblingImages) {
                                        showPasswordDialog = entry.name
                                    }
                                } else {
                                    vm.openOrPromptEntry(entry) {
                                        showPasswordDialog = entry.name
                                    }
                                }
                            },
                            onSaveFileClick = { fileNode ->
                                val entry = fileNode.entry
                                passwordForExtractAll = false
                                passwordForPreviewsOnly = false
                                passwordForSaveEntry = false
                                pendingHtmlEntry = null
                                vm.extractSingleEntryToDownloads(entry.name) {
                                    passwordForSaveEntry = true
                                    showPasswordDialog = entry.name
                                }
                            },
                        )
                }
            }

            if (imageViewerPaths.isNotEmpty()) {
                com.tgdrive.core.ui.ImageViewer(
                    imagePaths = imageViewerPaths,
                    initialPage = imageViewerInitialIndex,
                    onDismiss = { imageViewerPaths = emptyList() },
                )
            }

            showPasswordDialog?.let { entryName ->
                PasswordDialog(
                    entryName = entryName,
                    password = passwordInput,
                    hasSavedBackupPassphrase = state.hasSavedBackupPassphrase,
                    onPasswordChange = { passwordInput = it },
                    onUnlockWithSavedPassphrase = {
                        showPasswordDialog = null
                        passwordInput = ""
                        if (passwordForPreviewsOnly) {
                            passwordForPreviewsOnly = false
                            vm.unlockPreviewsWithSavedPassphrase()
                        } else if (passwordForExtractAll) {
                            passwordForExtractAll = false
                            vm.unlockWithSavedPassphrase(
                                entryName = null,
                                onUnlocked = { vm.extractAllToDownloads() },
                            )
                        } else if (passwordForSaveEntry) {
                            passwordForSaveEntry = false
                            vm.unlockWithSavedPassphrase(
                                entryName = null,
                                onUnlocked = { vm.extractSingleEntryToDownloads(entryName) },
                            )
                        } else {
                            vm.unlockWithSavedPassphrase(entryName = entryName)
                        }
                    },
                    onConfirm = {
                        val pwd = passwordInput.ifBlank { null }
                        passwordInput = ""
                        showPasswordDialog = null
                        if (passwordForPreviewsOnly) {
                            passwordForPreviewsOnly = false
                            if (pwd != null) vm.unlockPreviews(pwd) else pendingHtmlEntry = null
                        } else if (passwordForExtractAll) {
                            passwordForExtractAll = false
                            vm.extractAllToDownloads(pwd)
                        } else if (passwordForSaveEntry) {
                            passwordForSaveEntry = false
                            vm.extractSingleEntryToDownloads(entryName, pwd)
                        } else {
                            vm.extractEntry(entryName, pwd)
                        }
                    },
                    onDismiss = {
                        passwordInput = ""
                        passwordForExtractAll = false
                        passwordForSaveEntry = false
                        passwordForPreviewsOnly = false
                        pendingHtmlEntry = null
                        showPasswordDialog = null
                    },
                )
            }
        }
    }
}

private fun parentZipPrefix(prefix: String): String {
    val trimmed = prefix.trimEnd('/')
    val idx = trimmed.lastIndexOf('/')
    return if (idx < 0) "" else trimmed.substring(0, idx + 1)
}

private fun buildDirectoryItems(
    entries: List<ZipEntryInfo>,
    currentPrefix: String,
): List<ZipBrowserItem> {
    val folders = linkedMapOf<String, MutableList<ZipEntryInfo>>()
    val explicitFolderMeta = mutableMapOf<String, ZipEntryInfo>()
    val files = mutableListOf<ZipBrowserItem.FileNode>()

    for (entry in entries) {
        val norm = entry.name.replace('\\', '/').trimStart('/')
        if (norm.isEmpty()) continue
        if (currentPrefix.isNotEmpty() && !norm.startsWith(currentPrefix)) continue
        val rel = norm.removePrefix(currentPrefix).trimEnd('/')
        if (rel.isEmpty()) continue

        val slashIdx = rel.indexOf('/')
        if (slashIdx >= 0) {
            val childName = rel.substring(0, slashIdx)
            val childPrefix = "$currentPrefix$childName/"
            folders.getOrPut(childPrefix) { mutableListOf() }.add(entry)
        } else if (entry.isDirectory) {
            val childPrefix = "$currentPrefix$rel/"
            explicitFolderMeta[childPrefix] = entry
            folders.getOrPut(childPrefix) { mutableListOf() }
        } else {
            files.add(ZipBrowserItem.FileNode(displayName = rel, entry = entry))
        }
    }

    val folderNodes =
        folders.entries.map { (prefix, descendants) ->
            val display = prefix.trimEnd('/').substringAfterLast('/')
            val meta = explicitFolderMeta[prefix]
            val itemCount = descendants.count { !it.isDirectory }
            ZipBrowserItem.FolderNode(
                name = display,
                fullPrefix = prefix,
                descendantCount = itemCount,
                encrypted = meta?.isEncrypted == true || descendants.any { it.isEncrypted },
            )
        }.sortedBy { it.sortKey }

    val sortedFiles = files.sortedBy { it.sortKey }
    return folderNodes + sortedFiles
}

@Composable
private fun BreadcrumbBar(
    currentPath: String,
    onSelectPrefix: (String) -> Unit,
) {
    val segments = remember(currentPath) {
        currentPath.trimEnd('/').split('/').filter { it.isNotEmpty() }
    }
    val scrollState = rememberScrollState()
    LaunchedEffect(currentPath) {
        scrollState.animateScrollTo(scrollState.maxValue)
    }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .horizontalScroll(scrollState)
            .padding(horizontal = 20.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier
                .heightIn(min = 48.dp)
                .clip(TgShapes.Medium)
                .clickable { onSelectPrefix("") }
                .padding(horizontal = 8.dp),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = stringResource(R.string.zip_browser_root),
                style = TgTypography.Caption,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.primary,
            )
        }
        var acc = ""
        segments.forEachIndexed { idx, seg ->
            acc += "$seg/"
            val targetPrefix = acc
            val isLast = idx == segments.lastIndex
            Icon(
                Icons.Filled.ChevronRight,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(16.dp),
            )
            Box(
                modifier = Modifier
                    .heightIn(min = 48.dp)
                    .clip(TgShapes.Medium)
                    .clickable(enabled = !isLast) { onSelectPrefix(targetPrefix) }
                    .padding(horizontal = 8.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = seg,
                    style = TgTypography.Caption,
                    fontWeight = if (isLast) FontWeight.Bold else FontWeight.SemiBold,
                    color = if (isLast) MaterialTheme.colorScheme.onBackground else MaterialTheme.colorScheme.primary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

private fun openExternal(
    context: android.content.Context,
    file: File,
    mimeType: String,
): Boolean {
    return try {
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
        val intent =
            Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(uri, mimeType)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
        context.startActivity(intent)
        true
    } catch (t: Throwable) {
        Log.w("ZipBrowser: failed to launch external viewer for ${file.name}", t)
        false
    }
}

@Composable
private fun LoadingState() {
    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            CircularProgressIndicator(color = MaterialTheme.colorScheme.primary)
            Text(
                text = stringResource(R.string.zip_browser_reading),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 12.dp),
            )
        }
    }
}

@Composable
private fun DownloadingState(
    fileName: String,
    progress: Float,
    hasKnownSize: Boolean,
) {
    Box(modifier = Modifier.fillMaxSize().padding(32.dp), contentAlignment = Alignment.Center) {
        Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.fillMaxWidth()) {
            CircularProgressIndicator(color = MaterialTheme.colorScheme.primary)
            Spacer(Modifier.height(14.dp))
            Text(
                text = stringResource(R.string.zip_browser_downloading, fileName),
                color = MaterialTheme.colorScheme.onBackground,
                fontWeight = FontWeight.Medium,
            )
            if (hasKnownSize || progress > 0f) {
                Spacer(Modifier.height(12.dp))
                LinearProgressIndicator(
                    progress = { progress },
                    strokeCap = StrokeCap.Round,
                    color = MaterialTheme.colorScheme.primary,
                    trackColor = MaterialTheme.colorScheme.surfaceContainerHighest,
                    modifier = Modifier.fillMaxWidth(0.7f),
                )
                Spacer(Modifier.height(6.dp))
                Text(
                    text = "${(progress * 100).toInt()}%",
                    style = TgTypography.Tabular,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Text(
                text = stringResource(R.string.zip_browser_download_hint),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                style = TgTypography.Caption,
                modifier = Modifier.padding(top = 6.dp),
            )
        }
    }
}

@Composable
private fun DownloadFailedState(
    error: String?,
    onRetry: () -> Unit,
) {
    Box(modifier = Modifier.fillMaxSize().padding(24.dp), contentAlignment = Alignment.Center) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Icon(
                Icons.Filled.ErrorOutline,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.error,
                modifier = Modifier.size(48.dp),
            )
            Spacer(Modifier.height(12.dp))
            Text(
                text = stringResource(R.string.zip_browser_download_failed),
                color = MaterialTheme.colorScheme.error,
                fontWeight = FontWeight.Bold,
            )
            if (!error.isNullOrBlank()) {
                Spacer(Modifier.height(6.dp))
                Text(
                    text = error,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    style = TgTypography.Display.bodySmall,
                )
            }
            Spacer(Modifier.height(14.dp))
            Button(
                onClick = onRetry,
                shape = TgShapes.Large,
                modifier = Modifier.heightIn(min = 48.dp),
            ) {
                Text(stringResource(R.string.zip_browser_retry))
            }
        }
    }
}

@Composable
private fun DownloadInactiveState(
    title: String,
    detail: String?,
    actionLabel: String,
    onAction: () -> Unit,
) {
    Box(modifier = Modifier.fillMaxSize().padding(24.dp), contentAlignment = Alignment.Center) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Icon(
                Icons.Filled.PauseCircleOutline,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(48.dp),
            )
            Spacer(Modifier.height(12.dp))
            Text(
                text = title,
                color = MaterialTheme.colorScheme.onBackground,
                fontWeight = FontWeight.Bold,
            )
            if (!detail.isNullOrBlank()) {
                Spacer(Modifier.height(6.dp))
                Text(
                    text = detail,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    style = TgTypography.Display.bodySmall,
                )
            }
            Spacer(Modifier.height(14.dp))
            Button(
                onClick = onAction,
                shape = TgShapes.Large,
                modifier = Modifier.heightIn(min = 48.dp),
            ) {
                Text(actionLabel)
            }
        }
    }
}

@Composable
private fun LoadErrorState(
    error: String,
    onRetry: (() -> Unit)?,
    onRedownload: (() -> Unit)?,
    onDismiss: () -> Unit,
) {
    Box(modifier = Modifier.fillMaxSize().padding(24.dp), contentAlignment = Alignment.Center) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text(
                text = stringResource(R.string.zip_browser_error_title),
                color = MaterialTheme.colorScheme.error,
                fontWeight = FontWeight.Bold,
            )
            Text(
                text = error,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 8.dp),
            )
            Row(
                modifier = Modifier.padding(top = 16.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                OutlinedButton(
                    onClick = onDismiss,
                    shape = TgShapes.Large,
                    modifier = Modifier.heightIn(min = 48.dp),
                ) {
                    Text(stringResource(R.string.zip_browser_dismiss_button))
                }
                if (onRedownload != null) {
                    OutlinedButton(
                        onClick = onRedownload,
                        shape = TgShapes.Large,
                        modifier = Modifier.heightIn(min = 48.dp),
                    ) {
                        Text(stringResource(R.string.zip_browser_redownload))
                    }
                }
                if (onRetry != null) {
                    Button(
                        onClick = onRetry,
                        shape = TgShapes.Large,
                        modifier = Modifier.heightIn(min = 48.dp),
                    ) {
                        Text(stringResource(R.string.zip_browser_retry))
                    }
                }
            }
        }
    }
}

@Composable
private fun ArchiveEmptyState(
    message: String,
    actionLabel: String? = null,
    onAction: (() -> Unit)? = null,
) {
    Box(modifier = Modifier.fillMaxSize().padding(24.dp), contentAlignment = Alignment.Center) {
        DsEmptyState(
            icon = Icons.Filled.FolderOpen,
            title = message,
            description = "",
            actionLabel = actionLabel,
            onAction = onAction,
        )
    }
}

@Composable
private fun EntriesContent(
    currentPath: String,
    items: List<ZipBrowserItem>,
    allEntries: List<ZipEntryInfo>,
    isGridView: Boolean,
    extractingEntry: String?,
    zipPath: String?,
    remoteArchiveKey: String?,
    unlockedPassword: String?,
    backupCrypto: com.tgdrive.core.security.BackupCrypto,
    onFetchRemoteEntry: suspend (String, File, String?) -> Boolean,
    onFolderClick: (ZipBrowserItem.FolderNode) -> Unit,
    onFileClick: (ZipBrowserItem.FileNode) -> Unit,
    onSaveFileClick: (ZipBrowserItem.FileNode) -> Unit,
) {
    val context = LocalContext.current
    val thumbnailGenerator = remember(context, backupCrypto) {
        ZipThumbnailGenerator(
            cacheDir = context.cacheDir,
            diskCacheDir = File(context.cacheDir, "zip_thumbs"),
            backupCrypto = backupCrypto,
        )
    }
    val thumbSemaphore = remember { Semaphore(3) }
    val remoteThumbSemaphore = remember { Semaphore(2) }
    val gridState = rememberLazyGridState()
    val listState = rememberLazyListState()
    var prevGridView by remember { mutableStateOf(isGridView) }
    LaunchedEffect(currentPath) {
        gridState.scrollToItem(0)
        listState.scrollToItem(0)
    }
    LaunchedEffect(isGridView) {
        if (prevGridView != isGridView) {
            val targetIdx = if (isGridView) listState.firstVisibleItemIndex else gridState.firstVisibleItemIndex
            if (targetIdx > 0) {
                if (isGridView) gridState.scrollToItem(targetIdx) else listState.scrollToItem(targetIdx)
            }
            prevGridView = isGridView
        }
    }
    val bottomNavPad = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    val childEntriesByPrefix = remember(allEntries) {
        val map = LinkedHashMap<String, MutableList<ZipEntryInfo>>()
        for (e in allEntries) {
            if (e.isDirectory) continue
            val norm = e.name.replace('\\', '/').trimStart('/')
            var slash = norm.indexOf('/')
            while (slash > 0) {
                val pref = norm.substring(0, slash + 1)
                map.getOrPut(pref) { ArrayList() }.add(e)
                slash = norm.indexOf('/', slash + 1)
            }
        }
        map
    }
    DisposableEffect(thumbnailGenerator) {
        onDispose { thumbnailGenerator.clear() }
    }

    if (isGridView) {
        LazyVerticalGrid(
            state = gridState,
            columns = GridCells.Adaptive(112.dp),
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(start = 16.dp, top = 8.dp, end = 16.dp, bottom = bottomNavPad + 24.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            gridItems(items, key = { item ->
                when (item) {
                    is ZipBrowserItem.FolderNode -> "dir:${item.fullPrefix}"
                    is ZipBrowserItem.FileNode -> "file:${item.entry.name}"
                }
            }) { item ->
                when (item) {
                    is ZipBrowserItem.FolderNode ->
                        ZipFolderGridTile(
                            folder = item,
                            zipPath = zipPath,
                            remoteArchiveKey = remoteArchiveKey,
                            childEntries = childEntriesByPrefix[item.fullPrefix].orEmpty(),
                            password = unlockedPassword,
                            thumbnailGenerator = thumbnailGenerator,
                            thumbSemaphore = thumbSemaphore,
                            remoteThumbSemaphore = remoteThumbSemaphore,
                            onFetchRemoteEntry = onFetchRemoteEntry,
                            onClick = { onFolderClick(item) },
                        )
                    is ZipBrowserItem.FileNode ->
                        ZipEntryGridTile(
                            displayName = item.displayName,
                            entry = item.entry,
                            isExtracting = extractingEntry == item.entry.name,
                            zipPath = zipPath,
                            remoteArchiveKey = remoteArchiveKey,
                            password = unlockedPassword,
                            showThumbnail = !item.entry.isEncrypted || unlockedPassword != null,
                            thumbnailGenerator = thumbnailGenerator,
                            thumbSemaphore = thumbSemaphore,
                            remoteThumbSemaphore = remoteThumbSemaphore,
                            onFetchRemoteEntry = onFetchRemoteEntry,
                            onClick = { onFileClick(item) },
                            onSaveClick = { onSaveFileClick(item) },
                        )
                }
            }
        }
    } else {
        LazyColumn(
            state = listState,
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(start = 16.dp, top = 8.dp, end = 16.dp, bottom = bottomNavPad + 24.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            items(items, key = { item ->
                when (item) {
                    is ZipBrowserItem.FolderNode -> "dir:${item.fullPrefix}"
                    is ZipBrowserItem.FileNode -> "file:${item.entry.name}"
                }
            }) { item ->
                when (item) {
                    is ZipBrowserItem.FolderNode ->
                        ZipFolderRow(
                            folder = item,
                            zipPath = zipPath,
                            remoteArchiveKey = remoteArchiveKey,
                            childEntries = childEntriesByPrefix[item.fullPrefix].orEmpty(),
                            password = unlockedPassword,
                            thumbnailGenerator = thumbnailGenerator,
                            thumbSemaphore = thumbSemaphore,
                            remoteThumbSemaphore = remoteThumbSemaphore,
                            onFetchRemoteEntry = onFetchRemoteEntry,
                            onClick = { onFolderClick(item) },
                        )
                    is ZipBrowserItem.FileNode ->
                        ZipEntryRow(
                            displayName = item.displayName,
                            entry = item.entry,
                            isExtracting = extractingEntry == item.entry.name,
                            zipPath = zipPath,
                            remoteArchiveKey = remoteArchiveKey,
                            password = unlockedPassword,
                            showThumbnail = !item.entry.isEncrypted || unlockedPassword != null,
                            thumbnailGenerator = thumbnailGenerator,
                            thumbSemaphore = thumbSemaphore,
                            remoteThumbSemaphore = remoteThumbSemaphore,
                            onFetchRemoteEntry = onFetchRemoteEntry,
                            onClick = { onFileClick(item) },
                            onSaveClick = { onSaveFileClick(item) },
                        )
                }
            }
        }
    }
}

@Composable
private fun ZipFolderRow(
    folder: ZipBrowserItem.FolderNode,
    zipPath: String?,
    remoteArchiveKey: String?,
    childEntries: List<ZipEntryInfo>,
    password: String?,
    thumbnailGenerator: ZipThumbnailGenerator,
    thumbSemaphore: Semaphore,
    remoteThumbSemaphore: Semaphore,
    onFetchRemoteEntry: suspend (String, File, String?) -> Boolean,
    onClick: () -> Unit,
) {
    var collage by remember(folder.fullPrefix, zipPath, remoteArchiveKey, password) {
        mutableStateOf<android.graphics.Bitmap?>(null)
    }
    val canPreview = !folder.encrypted || password != null
    LaunchedEffect(folder.fullPrefix, zipPath, remoteArchiveKey, password, canPreview) {
        if (!canPreview || (zipPath == null && remoteArchiveKey == null) || childEntries.isEmpty()) return@LaunchedEffect
        collage = withContext(kotlinx.coroutines.Dispatchers.IO) {
            try {
                if (zipPath != null) {
                    thumbSemaphore.withPermit {
                        thumbnailGenerator.getFolderCollage(
                            zipPath = zipPath,
                            folderPrefix = folder.fullPrefix,
                            entryNames = childEntries.map { it.name },
                            password = password,
                        )
                    }
                } else {
                    remoteThumbSemaphore.withPermit {
                        thumbnailGenerator.getRemoteFolderCollage(
                            remoteArchiveKey = remoteArchiveKey!!,
                            folderPrefix = folder.fullPrefix,
                            entries = childEntries,
                            password = password,
                            fetchEntryToFile = onFetchRemoteEntry,
                        )
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Throwable) {
                null
            }
        }
    }

    Surface(
        shape = TgShapes.XLarge,
        color = MaterialTheme.colorScheme.surfaceContainer,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        modifier = Modifier
            .fillMaxWidth()
            .clip(TgShapes.XLarge)
            .clickable(onClick = onClick),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Box(
                modifier = Modifier
                    .size(48.dp)
                    .clip(TgShapes.Large)
                    .background(MaterialTheme.colorScheme.surfaceContainerHigh),
                contentAlignment = Alignment.Center,
            ) {
                val bmp = collage
                val imageBmp = remember(bmp) { bmp?.asImageBitmap() }
                if (imageBmp != null) {
                    Image(
                        bitmap = imageBmp,
                        contentDescription = null,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize(),
                    )
                } else {
                    Icon(
                        Icons.Filled.Folder,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                    )
                }
            }
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = folder.name,
                    color = MaterialTheme.colorScheme.onSurface,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = stringResource(R.string.zip_browser_folder_items, folder.descendantCount),
                    style = TgTypography.Tabular,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            if (folder.encrypted) {
                Icon(
                    Icons.Filled.Lock,
                    contentDescription = stringResource(R.string.zip_browser_encrypted_icon),
                    tint = MaterialTheme.colorScheme.tertiary,
                    modifier = Modifier.size(16.dp),
                )
            }
            Icon(
                Icons.Filled.ChevronRight,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun ZipFolderGridTile(
    folder: ZipBrowserItem.FolderNode,
    zipPath: String?,
    remoteArchiveKey: String?,
    childEntries: List<ZipEntryInfo>,
    password: String?,
    thumbnailGenerator: ZipThumbnailGenerator,
    thumbSemaphore: Semaphore,
    remoteThumbSemaphore: Semaphore,
    onFetchRemoteEntry: suspend (String, File, String?) -> Boolean,
    onClick: () -> Unit,
) {
    var collage by remember(folder.fullPrefix, zipPath, remoteArchiveKey, password) {
        mutableStateOf<android.graphics.Bitmap?>(null)
    }
    val canPreview = !folder.encrypted || password != null
    LaunchedEffect(folder.fullPrefix, zipPath, remoteArchiveKey, password, canPreview) {
        if (!canPreview || (zipPath == null && remoteArchiveKey == null) || childEntries.isEmpty()) return@LaunchedEffect
        collage = withContext(kotlinx.coroutines.Dispatchers.IO) {
            try {
                if (zipPath != null) {
                    thumbSemaphore.withPermit {
                        thumbnailGenerator.getFolderCollage(
                            zipPath = zipPath,
                            folderPrefix = folder.fullPrefix,
                            entryNames = childEntries.map { it.name },
                            password = password,
                        )
                    }
                } else {
                    remoteThumbSemaphore.withPermit {
                        thumbnailGenerator.getRemoteFolderCollage(
                            remoteArchiveKey = remoteArchiveKey!!,
                            folderPrefix = folder.fullPrefix,
                            entries = childEntries,
                            password = password,
                            fetchEntryToFile = onFetchRemoteEntry,
                        )
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Throwable) {
                null
            }
        }
    }

    Surface(
        shape = TgShapes.XLarge,
        color = MaterialTheme.colorScheme.surfaceContainer,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        modifier = Modifier
            .fillMaxWidth()
            .clip(TgShapes.XLarge)
            .clickable(onClick = onClick),
    ) {
        Column(modifier = Modifier.padding(8.dp)) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(92.dp)
                    .clip(TgShapes.Large)
                    .background(MaterialTheme.colorScheme.surfaceContainerHigh),
                contentAlignment = Alignment.Center,
            ) {
                val bmp = collage
                val imageBmp = remember(bmp) { bmp?.asImageBitmap() }
                if (imageBmp != null) {
                    Image(
                        bitmap = imageBmp,
                        contentDescription = null,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize(),
                    )
                } else {
                    Icon(
                        Icons.Filled.Folder,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(32.dp),
                    )
                }
            }
            Spacer(Modifier.height(6.dp))
            Text(
                text = folder.name,
                style = TgTypography.Caption,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = stringResource(R.string.zip_browser_folder_items, folder.descendantCount),
                style = TgTypography.Tabular,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
            )
        }
    }
}

@Composable
private fun ZipEntryGridTile(
    displayName: String,
    entry: ZipEntryInfo,
    isExtracting: Boolean,
    zipPath: String?,
    remoteArchiveKey: String?,
    password: String?,
    showThumbnail: Boolean,
    thumbnailGenerator: ZipThumbnailGenerator,
    thumbSemaphore: Semaphore,
    remoteThumbSemaphore: Semaphore,
    onFetchRemoteEntry: suspend (String, File, String?) -> Boolean,
    onClick: () -> Unit,
    onSaveClick: () -> Unit,
) {
    var thumbnail by remember(entry.name, zipPath, remoteArchiveKey, password) {
        mutableStateOf<android.graphics.Bitmap?>(null)
    }
    var thumbnailTried by remember(entry.name, zipPath, remoteArchiveKey, password) {
        mutableStateOf(false)
    }

    LaunchedEffect(entry.name, zipPath, remoteArchiveKey, showThumbnail, password) {
        if (!showThumbnail || (zipPath == null && remoteArchiveKey == null) || thumbnailTried) return@LaunchedEffect
        thumbnailTried = true
        thumbnail = withContext(kotlinx.coroutines.Dispatchers.IO) {
            try {
                if (zipPath != null) {
                    thumbSemaphore.withPermit {
                        thumbnailGenerator.getThumbnail(zipPath, entry.name, password)
                    }
                } else {
                    remoteThumbSemaphore.withPermit {
                        thumbnailGenerator.getRemoteThumbnail(
                            remoteArchiveKey = remoteArchiveKey!!,
                            entryName = entry.name,
                            password = password,
                            fetchEntryToFile = onFetchRemoteEntry,
                        )
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (t: Throwable) {
                Log.w("ZipBrowser: grid thumbnail decode failed", t)
                null
            }
        }
    }

    val ext = remember(entry.name) { entry.name.substringAfterLast('.', "").lowercase() }
    val isVideo = ext in ZipThumbnailGenerator.VIDEO_EXTS
    val isPdf = ext in ZipThumbnailGenerator.PDF_EXTS

    Surface(
        shape = TgShapes.XLarge,
        color = MaterialTheme.colorScheme.surfaceContainer,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        modifier = Modifier
            .fillMaxWidth()
            .clip(TgShapes.XLarge)
            .clickable(onClick = onClick),
    ) {
        Column(modifier = Modifier.padding(8.dp)) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(92.dp)
                    .clip(TgShapes.Large)
                    .background(MaterialTheme.colorScheme.surfaceContainerHighest),
                contentAlignment = Alignment.Center,
            ) {
                val bmp = thumbnail
                val imageBmp = remember(bmp) { bmp?.asImageBitmap() }
                if (imageBmp != null) {
                    Image(
                        bitmap = imageBmp,
                        contentDescription = null,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize(),
                    )
                } else {
                    Icon(
                        Icons.AutoMirrored.Filled.InsertDriveFile,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                    )
                }
                if (isVideo && bmp != null) {
                    Box(
                        modifier = Modifier
                            .size(26.dp)
                            .clip(CircleShape)
                            .background(Color.Black.copy(alpha = 0.6f)),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            Icons.Filled.PlayArrow,
                            contentDescription = null,
                            tint = Color.White,
                            modifier = Modifier.size(16.dp),
                        )
                    }
                } else if (isPdf && bmp != null) {
                    Box(
                        modifier = Modifier
                            .align(Alignment.BottomEnd)
                            .padding(4.dp)
                            .clip(TgShapes.Small)
                            .background(MaterialTheme.colorScheme.primaryContainer)
                            .padding(horizontal = 4.dp, vertical = 1.dp),
                    ) {
                        Text(
                            text = "PDF",
                            style = TgTypography.Caption,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onPrimaryContainer,
                        )
                    }
                }
                if (isExtracting) {
                    CircularProgressIndicator(modifier = Modifier.size(24.dp), strokeWidth = 2.dp)
                }
            }
            Spacer(Modifier.height(6.dp))
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = displayName,
                        style = TgTypography.Caption,
                        color = MaterialTheme.colorScheme.onSurface,
                        fontWeight = FontWeight.Medium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = entry.uncompressedSize.toHumanSize(),
                        style = TgTypography.Tabular,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                    )
                }
                IconButton(
                    onClick = onSaveClick,
                    enabled = !isExtracting,
                    modifier = Modifier.size(48.dp),
                ) {
                    Icon(
                        imageVector = Icons.Filled.Download,
                        contentDescription = stringResource(R.string.zip_browser_save_entry),
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(18.dp),
                    )
                }
            }
        }
    }
}

@Composable
private fun ZipEntryRow(
    displayName: String,
    entry: ZipEntryInfo,
    isExtracting: Boolean,
    zipPath: String?,
    remoteArchiveKey: String?,
    password: String?,
    showThumbnail: Boolean,
    thumbnailGenerator: ZipThumbnailGenerator,
    thumbSemaphore: Semaphore,
    remoteThumbSemaphore: Semaphore,
    onFetchRemoteEntry: suspend (String, File, String?) -> Boolean,
    onClick: () -> Unit,
    onSaveClick: () -> Unit,
) {
    Surface(
        shape = TgShapes.XLarge,
        color = MaterialTheme.colorScheme.surfaceContainer,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        modifier = Modifier
            .fillMaxWidth()
            .clip(TgShapes.XLarge)
            .clickable(onClick = onClick),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 12.dp, end = 4.dp, top = 10.dp, bottom = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            EntryLeading(
                entry = entry,
                zipPath = zipPath,
                remoteArchiveKey = remoteArchiveKey,
                password = password,
                showThumbnail = showThumbnail,
                thumbnailGenerator = thumbnailGenerator,
                thumbSemaphore = thumbSemaphore,
                remoteThumbSemaphore = remoteThumbSemaphore,
                onFetchRemoteEntry = onFetchRemoteEntry,
            )

            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = displayName,
                    color = MaterialTheme.colorScheme.onSurface,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                val subtitle = buildString {
                    append(entry.uncompressedSize.toHumanSize())
                    if (entry.compressedSize > 0 && entry.uncompressedSize > 0) {
                        val ratio = 100 - (entry.compressedSize * 100 / entry.uncompressedSize).toInt()
                        if (ratio in 1..99) append(" · −$ratio%")
                    }
                }
                Text(
                    text = subtitle,
                    style = TgTypography.Tabular,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }

            if (entry.isEncrypted) {
                Icon(
                    Icons.Filled.Lock,
                    contentDescription = stringResource(R.string.zip_browser_encrypted_icon),
                    tint = MaterialTheme.colorScheme.tertiary,
                    modifier = Modifier.size(16.dp),
                )
            }
            if (isExtracting) {
                CircularProgressIndicator(
                    modifier = Modifier.padding(end = 12.dp).size(20.dp),
                    color = MaterialTheme.colorScheme.primary,
                    strokeWidth = 2.dp,
                )
            } else {
                IconButton(
                    onClick = onSaveClick,
                    modifier = Modifier.size(48.dp),
                ) {
                    Icon(
                        imageVector = Icons.Filled.Download,
                        contentDescription = stringResource(R.string.zip_browser_save_entry),
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(20.dp),
                    )
                }
            }
        }
    }
}

@Composable
private fun EntryLeading(
    entry: ZipEntryInfo,
    zipPath: String?,
    remoteArchiveKey: String?,
    password: String?,
    showThumbnail: Boolean,
    thumbnailGenerator: ZipThumbnailGenerator,
    thumbSemaphore: Semaphore,
    remoteThumbSemaphore: Semaphore,
    onFetchRemoteEntry: suspend (String, File, String?) -> Boolean,
) {
    var thumbnail by remember(entry.name, zipPath, remoteArchiveKey, password) {
        mutableStateOf<android.graphics.Bitmap?>(null)
    }
    var thumbnailTried by remember(entry.name, zipPath, remoteArchiveKey, password) {
        mutableStateOf(false)
    }

    LaunchedEffect(entry.name, zipPath, remoteArchiveKey, showThumbnail, password) {
        if (!showThumbnail || (zipPath == null && remoteArchiveKey == null) || thumbnailTried) return@LaunchedEffect
        thumbnailTried = true
        val bmp = withContext(kotlinx.coroutines.Dispatchers.IO) {
            try {
                if (zipPath != null) {
                    thumbSemaphore.withPermit {
                        thumbnailGenerator.getThumbnail(zipPath, entry.name, password)
                    }
                } else {
                    remoteThumbSemaphore.withPermit {
                        thumbnailGenerator.getRemoteThumbnail(
                            remoteArchiveKey = remoteArchiveKey!!,
                            entryName = entry.name,
                            password = password,
                            fetchEntryToFile = onFetchRemoteEntry,
                        )
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (t: Throwable) {
                Log.w("ZipBrowser: thumbnail decode failed", t)
                null
            }
        }
        thumbnail = bmp
    }

    val ext = remember(entry.name) {
        entry.name.substringAfterLast('.', "").lowercase()
    }
    val isVideo = ext in ZipThumbnailGenerator.VIDEO_EXTS
    val isPdf = ext in ZipThumbnailGenerator.PDF_EXTS

    Box(
        modifier = Modifier
            .size(52.dp)
            .clip(TgShapes.Large)
            .background(MaterialTheme.colorScheme.surfaceContainerHighest),
        contentAlignment = Alignment.Center,
    ) {
        val bmp = thumbnail
        val imageBmp = remember(bmp) { bmp?.asImageBitmap() }
        when {
            imageBmp != null -> {
                Image(
                    bitmap = imageBmp,
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize(),
                )
                if (isVideo) {
                    Box(
                        modifier = Modifier
                            .size(22.dp)
                            .clip(CircleShape)
                            .background(Color.Black.copy(alpha = 0.6f)),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            Icons.Filled.PlayArrow,
                            contentDescription = null,
                            tint = Color.White,
                            modifier = Modifier.size(14.dp),
                        )
                    }
                } else if (isPdf) {
                    Box(
                        modifier = Modifier
                            .align(Alignment.BottomEnd)
                            .padding(2.dp)
                            .clip(TgShapes.Small)
                            .background(MaterialTheme.colorScheme.primaryContainer)
                            .padding(horizontal = 3.dp, vertical = 1.dp),
                    ) {
                        Text(
                            text = "PDF",
                            style = TgTypography.Caption,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onPrimaryContainer,
                        )
                    }
                }
            }
            else ->
                Icon(
                    Icons.AutoMirrored.Filled.InsertDriveFile,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                )
        }
    }
}

@Composable
private fun PasswordDialog(
    entryName: String,
    password: String,
    hasSavedBackupPassphrase: Boolean = false,
    onPasswordChange: (String) -> Unit,
    onUnlockWithSavedPassphrase: () -> Unit = {},
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    var reveal by remember { mutableStateOf(false) }

    AlertDialog(
        onDismissRequest = onDismiss,
        shape = TgShapes.XXLarge,
        containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
        title = {
            Text(
                stringResource(R.string.zip_browser_password_required_title),
                color = MaterialTheme.colorScheme.onSurface,
            )
        },
        text = {
            Column(
                modifier = Modifier
                    .verticalScroll(rememberScrollState())
                    .imePadding(),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Text(
                    text = stringResource(
                        R.string.zip_browser_password_required_desc,
                        entryName.substringAfterLast('/'),
                    ),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    style = TgTypography.Display.bodySmall,
                )
                if (hasSavedBackupPassphrase) {
                    OutlinedButton(
                        onClick = onUnlockWithSavedPassphrase,
                        shape = TgShapes.Large,
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 48.dp),
                    ) {
                        Icon(
                            Icons.Filled.LockOpen,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp),
                        )
                        Spacer(Modifier.size(8.dp))
                        Text(stringResource(R.string.zip_browser_unlock_vault))
                    }
                }
                OutlinedTextField(
                    value = password,
                    onValueChange = onPasswordChange,
                    label = { Text(stringResource(R.string.zip_browser_password_label)) },
                    singleLine = true,
                    shape = TgShapes.Large,
                    visualTransformation = if (reveal) VisualTransformation.None else PasswordVisualTransformation(),
                    trailingIcon = {
                        IconButton(
                            onClick = { reveal = !reveal },
                            modifier = Modifier.size(48.dp),
                        ) {
                            Icon(
                                imageVector = if (reveal) Icons.Filled.VisibilityOff else Icons.Filled.Visibility,
                                contentDescription = stringResource(
                                    if (reveal) R.string.zip_browser_password_hide else R.string.zip_browser_password_show,
                                ),
                            )
                        }
                    },
                    keyboardOptions = KeyboardOptions(
                        keyboardType = KeyboardType.Password,
                        autoCorrectEnabled = false,
                        imeAction = ImeAction.Done,
                    ),
                    keyboardActions = KeyboardActions(
                        onDone = { if (password.isNotBlank()) onConfirm() },
                    ),
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        },
        confirmButton = {
            Button(
                onClick = onConfirm,
                enabled = password.isNotBlank(),
                shape = TgShapes.Large,
                modifier = Modifier.heightIn(min = 48.dp),
            ) { Text(stringResource(R.string.zip_browser_extract_button)) }
        },
        dismissButton = {
            TextButton(
                onClick = onDismiss,
                modifier = Modifier.heightIn(min = 48.dp),
            ) { Text(stringResource(R.string.zip_browser_cancel_button)) }
        },
    )
}
