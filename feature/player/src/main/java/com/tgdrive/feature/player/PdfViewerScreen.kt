package com.tgdrive.feature.player

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectTapGestures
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
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.filled.Bookmark
import androidx.compose.material.icons.filled.BookmarkBorder
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.DarkMode
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PictureAsPdf
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.SaveAlt
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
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
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.tgdrive.core.common.Log
import com.tgdrive.core.db.entity.FileCacheEntity
import com.tgdrive.core.download.DownloadStatus
import com.tgdrive.designsystem.theme.TgShapes
import com.tgdrive.designsystem.theme.TgTypography
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File

private val PDF_CLOSE_SCOPE = CoroutineScope(SupervisorJob() + Dispatchers.IO)

private class PdfRendererSession(
    val fd: ParcelFileDescriptor,
    val renderer: PdfRenderer,
    val pageCount: Int,
    val mutex: Mutex = Mutex(),
) {
    @Volatile var isClosed = false

    fun closeAsync() {
        isClosed = true
        PDF_CLOSE_SCOPE.launch {
            mutex.withLock {
                runCatching { renderer.close() }
                runCatching { fd.close() }
            }
        }
    }
}

internal fun isLikelyPdfFile(file: File): Boolean {
    if (!file.isFile || file.length() < 5L) return false
    return runCatching {
        val buf = ByteArray(minOf(file.length(), 1024L).toInt())
        file.inputStream().use { input ->
            var readTotal = 0
            while (readTotal < buf.size) {
                val n = input.read(buf, readTotal, buf.size - readTotal)
                if (n <= 0) break
                readTotal += n
            }
            String(buf, 0, readTotal, Charsets.ISO_8859_1).contains("%PDF-")
        }
    }.getOrDefault(false)
}

/**
 * In-app PDF viewer with IO-threaded PdfRenderer, white page backing,
 * pinch/double-tap zoom, live page counter, download/retry/pause handling, and external fallback.
 */
@Composable
fun PdfViewerScreen(
    messageId: Long,
    onBack: () -> Unit,
    chatId: Long = 0L,
    initialLocalPath: String? = null,
    initialTitle: String? = null,
    vm: VideoPlayerViewModel = hiltViewModel(),
) {
    var pageCount by remember(chatId, messageId, initialLocalPath) { mutableIntStateOf(0) }
    var session by remember(chatId, messageId, initialLocalPath) { mutableStateOf<PdfRendererSession?>(null) }
    var loading by remember(chatId, messageId, initialLocalPath) { mutableStateOf(true) }
    var error by remember(chatId, messageId, initialLocalPath) { mutableStateOf<String?>(null) }
    var cachedEntry by remember(chatId, messageId, initialLocalPath) { mutableStateOf<FileCacheEntity?>(null) }
    SecureWindowForSensitiveEntry(
        isSensitive = cachedEntry?.isLocked == true ||
            cachedEntry?.isEncryptedVault == true ||
            initialLocalPath?.contains("/decrypted/") == true,
    )
    var entryChecked by remember(chatId, messageId, initialLocalPath) { mutableStateOf(false) }
    var localPath by remember(chatId, messageId, initialLocalPath) {
        mutableStateOf<String?>(initialLocalPath?.takeIf { it.isNotBlank() } ?: vm.getLocalPath(messageId, chatId))
    }

    val downloadState by vm.downloadManager.state.collectAsStateWithLifecycle()
    val downloadItem = downloadState.items.find {
        it.id == messageId && (chatId == 0L || it.chatId == 0L || it.chatId == chatId)
    }
    val isDownloading =
        initialLocalPath.isNullOrBlank() && (
            downloadItem?.status == DownloadStatus.DOWNLOADING ||
                downloadItem?.status == DownloadStatus.QUEUED
            )
    val isPaused = initialLocalPath.isNullOrBlank() && downloadItem?.status == DownloadStatus.PAUSED
    val isFailed = initialLocalPath.isNullOrBlank() && (
        downloadItem?.status == DownloadStatus.FAILED ||
            downloadItem?.status == DownloadStatus.CANCELLED
        )

    LaunchedEffect(chatId, messageId, initialLocalPath) {
        if (!initialLocalPath.isNullOrBlank()) {
            entryChecked = true
            return@LaunchedEffect
        }
        val entry = vm.getCachedEntry(chatId, messageId)
        cachedEntry = entry
        entryChecked = true
        if (vm.getLocalPath(messageId, chatId) == null && entry != null && vm.downloadManager.findItem(chatId, messageId) == null) {
            vm.ensureDownloaded(entry)
        }
    }

    LaunchedEffect(chatId, messageId, initialLocalPath, downloadState.items) {
        if (!initialLocalPath.isNullOrBlank()) return@LaunchedEffect
        val path = vm.getLocalPath(messageId, chatId)
        if (path != null && path != localPath) {
            localPath = path
            error = null
        }
    }

    DisposableEffect(session) {
        val current = session
        onDispose { current?.closeAsync() }
    }

    val listState = rememberLazyListState()
    val currentPage by remember(pageCount) {
        derivedStateOf {
            if (pageCount <= 0) 0 else (listState.firstVisibleItemIndex + 1).coerceIn(1, pageCount)
        }
    }
    var scale by remember(chatId, messageId, initialLocalPath) { mutableFloatStateOf(1f) }
    var offset by remember(chatId, messageId, initialLocalPath) { mutableStateOf(Offset.Zero) }
    var containerSize by remember { mutableStateOf(IntSize.Zero) }
    var nightMode by remember { mutableStateOf(false) }
    var showJumpDialog by remember { mutableStateOf(false) }
    var showOcrSearch by remember { mutableStateOf(false) }
    var ocrQuery by remember { mutableStateOf("") }
    var ocrScanning by remember { mutableStateOf(false) }
    var ocrScannedCount by remember(chatId, messageId, initialLocalPath) { mutableIntStateOf(0) }
    val ocrTextByPage = remember(chatId, messageId, initialLocalPath) { mutableStateMapOf<Int, String>() }
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val snackbarHostState = remember { SnackbarHostState() }
    val bookmarkKey = remember(chatId, messageId, localPath) {
        if (messageId != 0L) "${chatId}_$messageId" else localPath.orEmpty().hashCode().toString()
    }
    val bookmarkPrefs = remember(ctx) {
        ctx.getSharedPreferences("tgdrive_pdf_bookmarks", Context.MODE_PRIVATE)
    }
    var bookmarkedPages by remember(bookmarkKey) {
        mutableStateOf(PdfBookmarkCodec.decode(bookmarkPrefs.getString(bookmarkKey, null)))
    }
    var restoredLastPage by remember(bookmarkKey) { mutableStateOf(false) }
    var renderScale by remember(chatId, messageId, initialLocalPath) { mutableFloatStateOf(1.5f) }

    LaunchedEffect(pageCount, bookmarkKey) {
        if (pageCount > 0 && !restoredLastPage) {
            restoredLastPage = true
            val savedIdx = bookmarkPrefs.getInt("last_page_$bookmarkKey", 0)
                .coerceIn(0, pageCount - 1)
            if (savedIdx > 0) {
                listState.scrollToItem(savedIdx)
            }
        }
    }

    LaunchedEffect(currentPage, pageCount, restoredLastPage, bookmarkKey) {
        if (restoredLastPage && pageCount > 0 && currentPage >= 1) {
            bookmarkPrefs.edit().putInt("last_page_$bookmarkKey", currentPage - 1).apply()
        }
    }

    LaunchedEffect(scale) {
        delay(180L)
        renderScale = when {
            scale >= 2.3f -> 3.0f
            scale >= 1.4f -> 2.25f
            else -> 1.5f
        }
    }
    val bottomNavPad = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    val displayTitle = initialTitle?.takeIf { it.isNotBlank() }
        ?: cachedEntry?.fileName
        ?: downloadItem?.fileName
        ?: localPath?.let { File(it).name }
        ?: "PDF"
    val savedMsg = stringResource(R.string.player_saved_downloads)
    val saveFailMsg = stringResource(R.string.player_save_failed)
    val invalidFileMsg = stringResource(R.string.player_pdf_invalid_file)
    val passwordProtectedMsg = stringResource(R.string.player_pdf_password_protected)
    val noExternalAppMsg = stringResource(R.string.player_pdf_no_external_app)

    LaunchedEffect(localPath) {
        val path = localPath ?: return@LaunchedEffect
        loading = true
        error = null
        session = null
        try {
            val file = File(path)
            if (!file.isFile || file.length() <= 0L) {
                error = invalidFileMsg
                loading = false
                return@LaunchedEffect
            }
            val validPdf = withContext(Dispatchers.IO) { isLikelyPdfFile(file) }
            if (!validPdf) {
                error = invalidFileMsg
                loading = false
                return@LaunchedEffect
            }
            val opened = withContext(Dispatchers.IO) {
                val fd = ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
                try {
                    val renderer = PdfRenderer(fd)
                    val count = renderer.pageCount
                    PdfRendererSession(fd = fd, renderer = renderer, pageCount = count)
                } catch (t: Throwable) {
                    runCatching { fd.close() }
                    throw t
                }
            }
            session = opened
            pageCount = opened.pageCount
            loading = false
            if (opened.pageCount > 0) {
                vm.ensurePdfThumbnail(chatId, messageId, path, displayTitle)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: SecurityException) {
            error = passwordProtectedMsg
            loading = false
        } catch (t: Throwable) {
            Log.w("PdfViewer: failed to open PDF", t)
            error = t.message
            loading = false
        }
    }

    fun openExternally(file: File) {
        if (!file.isFile || file.length() <= 0L) {
            scope.launch { snackbarHostState.showSnackbar(invalidFileMsg) }
            return
        }
        runCatching {
            val uri = FileProvider.getUriForFile(ctx, "${ctx.packageName}.fileprovider", file)
            val intent = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(uri, "application/pdf")
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            ctx.startActivity(intent)
        }.onFailure { t ->
            Log.w("PdfViewer: external viewer failed", t)
            scope.launch { snackbarHostState.showSnackbar(noExternalAppMsg) }
        }
    }
    val matchingPages = remember(ocrQuery, ocrTextByPage.toMap()) {
        val q = ocrQuery.trim()
        if (q.isBlank()) {
            emptyList()
        } else {
            ocrTextByPage.entries
                .filter { it.value.contains(q, ignoreCase = true) }
                .map { it.key }
                .sorted()
        }
    }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        snackbarHost = { SnackbarHost(snackbarHostState, modifier = Modifier.padding(bottom = bottomNavPad)) },
    ) { _ ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .background(MaterialTheme.colorScheme.background),
        ) {
            var showOverflowMenu by remember { mutableStateOf(false) }
            val currentLocalPath = localPath
            val hasPageActions = pageCount > 0 && session != null
            val hasFileActions = !currentLocalPath.isNullOrBlank()
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(MaterialTheme.colorScheme.surfaceContainer)
                    .statusBarsPadding()
                    .padding(horizontal = 8.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IconButton(
                    onClick = onBack,
                    modifier = Modifier.size(48.dp),
                ) {
                    Icon(
                        Icons.AutoMirrored.Filled.ArrowBack,
                        contentDescription = stringResource(R.string.player_back),
                        tint = MaterialTheme.colorScheme.onSurface,
                    )
                }
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 48.dp)
                        .clip(TgShapes.Medium)
                        .clickable(enabled = pageCount > 0) { showJumpDialog = true }
                        .padding(horizontal = 8.dp, vertical = 4.dp),
                    verticalArrangement = Arrangement.Center,
                ) {
                    Text(
                        text = displayTitle,
                        style = TgTypography.Display.titleMedium,
                        color = MaterialTheme.colorScheme.onSurface,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (pageCount > 0) {
                        Spacer(Modifier.height(2.dp))
                        Surface(
                            color = MaterialTheme.colorScheme.primaryContainer,
                            shape = TgShapes.Small,
                        ) {
                            Text(
                                text = stringResource(
                                    R.string.player_pdf_page_counter,
                                    currentPage,
                                    pageCount,
                                ),
                                style = TgTypography.Caption.copy(
                                    fontFeatureSettings = "tnum",
                                ),
                                color = MaterialTheme.colorScheme.onPrimaryContainer,
                                fontWeight = FontWeight.SemiBold,
                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                            )
                        }
                    }
                }
                if (hasPageActions) {
                    val isBookmarked = currentPage in bookmarkedPages
                    IconButton(
                        onClick = { showOcrSearch = !showOcrSearch },
                        modifier = Modifier.size(48.dp),
                    ) {
                        Icon(
                            imageVector = if (showOcrSearch) {
                                Icons.Filled.Close
                            } else {
                                Icons.Filled.Search
                            },
                            contentDescription = stringResource(R.string.player_pdf_ocr_search),
                            tint = if (showOcrSearch) {
                                MaterialTheme.colorScheme.primary
                            } else {
                                MaterialTheme.colorScheme.onSurface
                            },
                        )
                    }
                    IconButton(
                        onClick = {
                            val updated = if (isBookmarked) {
                                bookmarkedPages - currentPage
                            } else {
                                bookmarkedPages + currentPage
                            }
                            bookmarkedPages = updated
                            bookmarkPrefs
                                .edit()
                                .putString(bookmarkKey, PdfBookmarkCodec.encode(updated))
                                .apply()
                        },
                        modifier = Modifier.size(48.dp),
                    ) {
                        Icon(
                            imageVector = if (isBookmarked) {
                                Icons.Filled.Bookmark
                            } else {
                                Icons.Filled.BookmarkBorder
                            },
                            contentDescription = stringResource(
                                if (isBookmarked) {
                                    R.string.player_pdf_bookmark_remove
                                } else {
                                    R.string.player_pdf_bookmark_add
                                },
                            ),
                            tint = if (isBookmarked) {
                                MaterialTheme.colorScheme.primary
                            } else {
                                MaterialTheme.colorScheme.onSurface
                            },
                        )
                    }
                }
                if (hasPageActions || hasFileActions) {
                    Box {
                        IconButton(
                            onClick = { showOverflowMenu = true },
                            modifier = Modifier.size(48.dp),
                        ) {
                            Icon(
                                imageVector = Icons.Filled.MoreVert,
                                contentDescription = stringResource(R.string.player_more_actions),
                                tint = MaterialTheme.colorScheme.onSurface,
                            )
                        }
                        DropdownMenu(
                            expanded = showOverflowMenu,
                            onDismissRequest = { showOverflowMenu = false },
                            containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                        ) {
                            if (hasPageActions) {
                                DropdownMenuItem(
                                    text = { Text(stringResource(R.string.player_pdf_night_mode)) },
                                    leadingIcon = {
                                        Icon(
                                            imageVector = Icons.Filled.DarkMode,
                                            contentDescription = null,
                                            tint = if (nightMode) {
                                                MaterialTheme.colorScheme.primary
                                            } else {
                                                MaterialTheme.colorScheme.onSurfaceVariant
                                            },
                                        )
                                    },
                                    onClick = {
                                        nightMode = !nightMode
                                        showOverflowMenu = false
                                    },
                                )
                            }
                            if (hasPageActions && hasFileActions) {
                                HorizontalDivider(
                                    color = MaterialTheme.colorScheme.outlineVariant,
                                )
                            }
                            if (hasFileActions && currentLocalPath != null) {
                                DropdownMenuItem(
                                    text = {
                                        Text(stringResource(R.string.player_pdf_open_external))
                                    },
                                    leadingIcon = {
                                        Icon(
                                            imageVector = Icons.AutoMirrored.Filled.OpenInNew,
                                            contentDescription = null,
                                        )
                                    },
                                    onClick = {
                                        showOverflowMenu = false
                                        openExternally(File(currentLocalPath))
                                    },
                                )
                                DropdownMenuItem(
                                    text = {
                                        Text(stringResource(R.string.player_pdf_save_downloads))
                                    },
                                    leadingIcon = {
                                        Icon(
                                            imageVector = Icons.Filled.SaveAlt,
                                            contentDescription = null,
                                        )
                                    },
                                    onClick = {
                                        showOverflowMenu = false
                                        val src = File(currentLocalPath)
                                        val outName = displayTitle.let { title ->
                                            if (title.endsWith(".pdf", true)) title else "$title.pdf"
                                        }
                                        scope.launch {
                                            val saved = vm.saveFileToPublicDownloads(
                                                source = src,
                                                displayName = outName,
                                                mimeType = "application/pdf",
                                            )
                                            val msg = if (saved != null) savedMsg else saveFailMsg
                                            snackbarHostState.showSnackbar(msg)
                                        }
                                    },
                                )
                                DropdownMenuItem(
                                    text = { Text(stringResource(R.string.player_pdf_share)) },
                                    leadingIcon = {
                                        Icon(
                                            imageVector = Icons.Filled.Share,
                                            contentDescription = null,
                                        )
                                    },
                                    onClick = {
                                        showOverflowMenu = false
                                        val file = File(currentLocalPath)
                                        if (file.exists()) {
                                            runCatching {
                                                val auth = "${ctx.packageName}.fileprovider"
                                                val uri = FileProvider.getUriForFile(ctx, auth, file)
                                                val share = Intent(Intent.ACTION_SEND).apply {
                                                    type = "application/pdf"
                                                    putExtra(Intent.EXTRA_STREAM, uri)
                                                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                                                }
                                                ctx.startActivity(
                                                    Intent.createChooser(share, displayTitle),
                                                )
                                            }
                                        }
                                    },
                                )
                            }
                        }
                    }
                }
            }

            if (showOcrSearch && session != null && pageCount > 0) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(MaterialTheme.colorScheme.surfaceContainerLow)
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    OutlinedTextField(
                        value = ocrQuery,
                        onValueChange = { ocrQuery = it },
                        placeholder = { Text(stringResource(R.string.player_pdf_ocr_placeholder)) },
                        singleLine = true,
                        shape = TgShapes.Large,
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        FilterChip(
                            selected = ocrScanning,
                            shape = TgShapes.Pill,
                            modifier = Modifier.heightIn(min = 48.dp),
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = MaterialTheme.colorScheme.primaryContainer,
                                selectedLabelColor = MaterialTheme.colorScheme.onPrimaryContainer,
                                containerColor = MaterialTheme.colorScheme.surfaceContainer,
                                labelColor = MaterialTheme.colorScheme.onSurface,
                            ),
                            border = FilterChipDefaults.filterChipBorder(
                                enabled = true,
                                selected = ocrScanning,
                                borderColor = MaterialTheme.colorScheme.outlineVariant,
                                selectedBorderColor = MaterialTheme.colorScheme.primary,
                            ),
                            onClick = {
                                if (ocrScanning) return@FilterChip
                                val activeSession = session ?: return@FilterChip
                                ocrScanning = true
                                scope.launch {
                                    try {
                                        val limit = minOf(pageCount, 40)
                                        for (pIdx in 0 until limit) {
                                            if (ocrTextByPage.containsKey(pIdx)) continue
                                            val rendered = withContext(Dispatchers.IO) {
                                                activeSession.mutex.withLock {
                                                    if (activeSession.isClosed) {
                                                        return@withLock null
                                                    }
                                                    val p = activeSession.renderer.openPage(pIdx)
                                                    try {
                                                        val w = (p.width * 1.4f)
                                                            .toInt()
                                                            .coerceIn(1, 1600)
                                                        val aspect = p.height.toFloat() /
                                                            p.width.coerceAtLeast(1).toFloat()
                                                        val h = (w * aspect)
                                                            .toInt()
                                                            .coerceIn(1, 2200)
                                                        val bmp = Bitmap.createBitmap(
                                                            w,
                                                            h,
                                                            Bitmap.Config.ARGB_8888,
                                                        )
                                                        Canvas(bmp).drawColor(Color.WHITE)
                                                        p.render(
                                                            bmp,
                                                            null,
                                                            null,
                                                            PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY,
                                                        )
                                                        bmp
                                                    } finally {
                                                        p.close()
                                                    }
                                                }
                                            }
                                            if (rendered != null) {
                                                val txt = try {
                                                    vm.recognizeBitmapText(rendered)
                                                } finally {
                                                    if (!rendered.isRecycled) rendered.recycle()
                                                }
                                                ocrTextByPage[pIdx] = txt
                                                ocrScannedCount = ocrTextByPage.size
                                            }
                                        }
                                    } finally {
                                        ocrScanning = false
                                    }
                                }
                            },
                            label = {
                                Text(
                                    stringResource(
                                        R.string.player_pdf_ocr_scan_all,
                                        ocrScannedCount,
                                        minOf(pageCount, 40),
                                    ),
                                )
                            },
                        )
                        if (ocrQuery.isNotBlank()) {
                            Text(
                                text = if (matchingPages.isEmpty()) {
                                    stringResource(R.string.player_pdf_ocr_no_matches)
                                } else {
                                    "${matchingPages.size} page(s)"
                                },
                                style = TgTypography.Caption.copy(fontFeatureSettings = "tnum"),
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                    if (matchingPages.isNotEmpty()) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            for (pageIdx in matchingPages) {
                                AssistChip(
                                    shape = TgShapes.Pill,
                                    modifier = Modifier.heightIn(min = 48.dp),
                                    onClick = { scope.launch { listState.scrollToItem(pageIdx) } },
                                    label = {
                                        Text(
                                            text = "p.${pageIdx + 1}",
                                            style = TgTypography.Caption.copy(
                                                fontFeatureSettings = "tnum",
                                            ),
                                        )
                                    },
                                )
                            }
                        }
                    }
                }
            }

        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .clipToBounds()
                .onSizeChanged { containerSize = it },
            contentAlignment = Alignment.Center,
        ) {
            when {
                localPath == null && isPaused -> {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        modifier = Modifier.padding(24.dp),
                    ) {
                        Icon(
                            Icons.Filled.Pause,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.tertiary,
                            modifier = Modifier.size(48.dp),
                        )
                        Spacer(Modifier.height(12.dp))
                        Text(
                            text = downloadItem?.errorMessage ?: stringResource(R.string.player_pdf_paused),
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            style = TgTypography.Display.bodyMedium,
                        )
                        Spacer(Modifier.height(14.dp))
                        Button(
                            onClick = { downloadItem?.let { vm.downloadManager.resume(it.chatId, it.id) } },
                            shape = TgShapes.Large,
                            modifier = Modifier.heightIn(min = 48.dp),
                        ) {
                            Text(stringResource(R.string.player_pdf_resume_download))
                        }
                    }
                }
                localPath == null && isFailed -> {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        modifier = Modifier.padding(24.dp),
                    ) {
                        Icon(
                            Icons.Filled.ErrorOutline,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.error,
                            modifier = Modifier.size(48.dp),
                        )
                        Spacer(Modifier.height(12.dp))
                        Text(
                            text = downloadItem?.errorMessage ?: stringResource(R.string.player_download_failed),
                            color = MaterialTheme.colorScheme.error,
                            style = TgTypography.Display.bodyMedium,
                        )
                        Spacer(Modifier.height(14.dp))
                        Button(
                            onClick = {
                                downloadItem?.let { vm.downloadManager.enqueue(it) }
                                    ?: cachedEntry?.let { vm.ensureDownloaded(it) }
                            },
                            shape = TgShapes.Large,
                            modifier = Modifier.heightIn(min = 48.dp),
                        ) {
                            Text(stringResource(R.string.player_retry))
                        }
                    }
                }
                localPath == null && !isDownloading && entryChecked && downloadItem == null -> {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        modifier = Modifier.padding(24.dp),
                    ) {
                        Icon(
                            Icons.Filled.ErrorOutline,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.error,
                            modifier = Modifier.size(48.dp),
                        )
                        Spacer(Modifier.height(12.dp))
                        Text(
                            text = stringResource(R.string.player_pdf_missing_entry),
                            color = MaterialTheme.colorScheme.error,
                            style = TgTypography.Display.bodyMedium,
                        )
                        if (cachedEntry != null) {
                            Spacer(Modifier.height(14.dp))
                            Button(
                                onClick = { cachedEntry?.let(vm::ensureDownloaded) },
                                shape = TgShapes.Large,
                                modifier = Modifier.heightIn(min = 48.dp),
                            ) {
                                Text(stringResource(R.string.player_retry))
                            }
                        }
                    }
                }
                localPath == null || isDownloading -> {
                    val clamped = downloadItem?.progress?.takeIf { it.isFinite() }?.coerceIn(0f, 1f) ?: 0f
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        modifier = Modifier.padding(32.dp),
                    ) {
                        CircularProgressIndicator(color = MaterialTheme.colorScheme.primary)
                        Spacer(Modifier.height(12.dp))
                        Text(
                            text = stringResource(R.string.player_downloading_pct, (clamped * 100).toInt()),
                            style = TgTypography.Tabular,
                            color = MaterialTheme.colorScheme.onBackground,
                        )
                        Spacer(Modifier.height(12.dp))
                        LinearProgressIndicator(
                            progress = { clamped },
                            color = MaterialTheme.colorScheme.primary,
                            trackColor = MaterialTheme.colorScheme.surfaceContainerHighest,
                            strokeCap = StrokeCap.Round,
                            modifier = Modifier
                                .fillMaxWidth(0.7f)
                                .height(6.dp)
                                .clip(TgShapes.Pill),
                        )
                    }
                }
                loading -> {
                    CircularProgressIndicator(color = MaterialTheme.colorScheme.primary)
                }
                error != null -> {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        modifier = Modifier.padding(24.dp),
                    ) {
                        Icon(
                            Icons.Filled.PictureAsPdf,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.error,
                            modifier = Modifier.size(48.dp),
                        )
                        Spacer(Modifier.height(12.dp))
                        Text(
                            text = error ?: stringResource(R.string.player_pdf_error),
                            color = MaterialTheme.colorScheme.error,
                        )
                        Spacer(Modifier.height(16.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            localPath?.let { path ->
                                Button(
                                    onClick = { openExternally(File(path)) },
                                    shape = TgShapes.Large,
                                    modifier = Modifier.heightIn(min = 48.dp),
                                ) {
                                    Text(stringResource(R.string.player_pdf_open_external))
                                }
                            }
                            val canRedownload = initialLocalPath.isNullOrBlank() && (cachedEntry != null || downloadItem != null)
                            if (canRedownload) {
                                OutlinedButton(
                                    shape = TgShapes.Large,
                                    modifier = Modifier.heightIn(min = 48.dp),
                                    onClick = {
                                        val entry = cachedEntry
                                        val dl = downloadItem
                                        session = null
                                        localPath = null
                                        error = null
                                        if (entry != null) {
                                            vm.forceRedownload(entry)
                                        } else if (dl != null) {
                                            vm.downloadManager.forceRedownload(dl.copy(localPath = null))
                                        }
                                    },
                                ) {
                                    Icon(
                                        Icons.Filled.Refresh,
                                        contentDescription = null,
                                        modifier = Modifier.size(16.dp),
                                    )
                                    Spacer(Modifier.size(6.dp))
                                    Text(stringResource(R.string.player_pdf_redownload))
                                }
                            }
                        }
                    }
                }
                pageCount == 0 || session == null || localPath == null -> {
                    Text(
                        text = stringResource(R.string.player_pdf_empty),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                else -> {
                    val activeSession = session
                    val path = localPath
                    if (activeSession != null && path != null) {
                        LazyColumn(
                            state = listState,
                            userScrollEnabled = scale <= 1.02f,
                            modifier = Modifier
                                .fillMaxSize()
                                .pointerInput(messageId) {
                                    detectTapGestures(
                                        onDoubleTap = {
                                            if (scale > 1.05f) {
                                                scale = 1f
                                                offset = Offset.Zero
                                            } else {
                                                scale = 2f
                                            }
                                        },
                                    )
                                }
                                .pointerInput(messageId) {
                                    awaitEachGesture {
                                        awaitFirstDown(requireUnconsumed = false)
                                        do {
                                            val event = awaitPointerEvent()
                                            val pointerCount = event.changes.count { it.pressed }
                                            if (pointerCount >= 2 || scale > 1.02f) {
                                                val zoom = event.calculateZoom()
                                                val pan = event.calculatePan()
                                                val nextScale = (scale * zoom).coerceIn(1f, 4f)
                                                val maxX = ((containerSize.width * (nextScale - 1f)) / 2f).coerceAtLeast(0f)
                                                val maxY = ((containerSize.height * (nextScale - 1f)) / 2f).coerceAtLeast(0f)
                                                scale = nextScale
                                                offset = if (nextScale <= 1.02f) {
                                                    Offset.Zero
                                                } else {
                                                    val nextX = (offset.x + pan.x).coerceIn(-maxX, maxX)
                                                    val rawY = offset.y + pan.y
                                                    val clampedY = rawY.coerceIn(-maxY, maxY)
                                                    val overflowY = rawY - clampedY
                                                    if (pointerCount == 1 && kotlin.math.abs(overflowY) > 0.5f) {
                                                        listState.dispatchRawDelta(-overflowY)
                                                    }
                                                    Offset(x = nextX, y = clampedY)
                                                }
                                                if (pointerCount >= 2 ||
                                                    (scale > 1.02f && (pan.getDistanceSquared() > 0.5f || kotlin.math.abs(zoom - 1f) > 0.001f))
                                                ) {
                                                    event.changes.forEach { it.consume() }
                                                }
                                            }
                                        } while (event.changes.any { it.pressed })
                                    }
                                }
                                .graphicsLayer(
                                    scaleX = scale,
                                    scaleY = scale,
                                    translationX = offset.x,
                                    translationY = offset.y,
                                ),
                            verticalArrangement = Arrangement.spacedBy(10.dp),
                            contentPadding = PaddingValues(
                                start = 12.dp,
                                top = 12.dp,
                                end = 12.dp,
                                bottom = bottomNavPad + 16.dp,
                            ),
                        ) {
                            items(pageCount) { pageIndex ->
                                PdfPage(
                                    session = activeSession,
                                    path = path,
                                    pageIndex = pageIndex,
                                    renderScale = renderScale,
                                    nightMode = nightMode,
                                )
                            }
                        }
                    }
                }
            }
        }
        }

        if (showJumpDialog && pageCount > 0) {
            var jumpDraft by remember(currentPage) { mutableStateOf(currentPage.toString()) }
            val parsed = jumpDraft.trim().toIntOrNull()
            val validPage = parsed != null && parsed in 1..pageCount
            AlertDialog(
                onDismissRequest = { showJumpDialog = false },
                shape = TgShapes.XXLarge,
                containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                title = { Text(stringResource(R.string.player_pdf_jump_title)) },
                text = {
                    val validBookmarks = bookmarkedPages.filter { it in 1..pageCount }.sorted()
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        OutlinedTextField(
                            value = jumpDraft,
                            onValueChange = { jumpDraft = it.filter { ch -> ch.isDigit() } },
                            label = { Text(stringResource(R.string.player_pdf_jump_hint, pageCount)) },
                            singleLine = true,
                            shape = TgShapes.Large,
                            keyboardOptions = KeyboardOptions(
                                keyboardType = KeyboardType.Number,
                                imeAction = ImeAction.Done,
                            ),
                            modifier = Modifier.fillMaxWidth(),
                        )
                        if (validBookmarks.isNotEmpty()) {
                            Text(
                                text = stringResource(R.string.player_pdf_bookmarks_title),
                                style = TgTypography.Caption,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                fontWeight = FontWeight.SemiBold,
                            )
                            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                items(validBookmarks) { bmPage ->
                                    val selected = bmPage == currentPage
                                    FilterChip(
                                        selected = selected,
                                        shape = TgShapes.Pill,
                                        modifier = Modifier.heightIn(min = 48.dp),
                                        colors = FilterChipDefaults.filterChipColors(
                                            selectedContainerColor = MaterialTheme.colorScheme.primaryContainer,
                                            selectedLabelColor = MaterialTheme.colorScheme.onPrimaryContainer,
                                            containerColor = MaterialTheme.colorScheme.surfaceContainer,
                                            labelColor = MaterialTheme.colorScheme.onSurface,
                                        ),
                                        border = FilterChipDefaults.filterChipBorder(
                                            enabled = true,
                                            selected = selected,
                                            borderColor = MaterialTheme.colorScheme.outlineVariant,
                                            selectedBorderColor = MaterialTheme.colorScheme.primary,
                                        ),
                                        onClick = {
                                            val targetIdx = (bmPage - 1).coerceIn(0, pageCount - 1)
                                            showJumpDialog = false
                                            scope.launch { listState.scrollToItem(targetIdx) }
                                        },
                                        label = {
                                            Text(
                                                text = "p.$bmPage",
                                                style = TgTypography.Caption.copy(
                                                    fontFeatureSettings = "tnum",
                                                ),
                                            )
                                        },
                                    )
                                }
                            }
                        }
                    }
                },
                confirmButton = {
                    TextButton(
                        enabled = validPage,
                        modifier = Modifier.heightIn(min = 48.dp),
                        onClick = {
                            val targetIdx = (parsed!! - 1).coerceIn(0, pageCount - 1)
                            showJumpDialog = false
                            scope.launch { listState.scrollToItem(targetIdx) }
                        },
                    ) {
                        Text(stringResource(R.string.player_pdf_jump_go))
                    }
                },
                dismissButton = {
                    TextButton(
                        onClick = { showJumpDialog = false },
                        modifier = Modifier.heightIn(min = 48.dp),
                    ) {
                        Text(stringResource(R.string.player_back))
                    }
                },
            )
        }
    }
}

private val NIGHT_INVERT_COLOR_FILTER by lazy {
    ColorFilter.colorMatrix(
        ColorMatrix(
            floatArrayOf(
                -1f, 0f, 0f, 0f, 255f,
                0f, -1f, 0f, 0f, 255f,
                0f, 0f, -1f, 0f, 255f,
                0f, 0f, 0f, 1f, 0f,
            ),
        ),
    )
}

@Composable
private fun PdfPage(
    session: PdfRendererSession,
    path: String,
    pageIndex: Int,
    renderScale: Float = 1.5f,
    nightMode: Boolean = false,
) {
    var bitmap by remember(session, path, pageIndex) { mutableStateOf<Bitmap?>(null) }
    var renderFailed by remember(session, path, pageIndex, renderScale) { mutableStateOf(false) }
    var retryNonce by remember(session, path, pageIndex) { mutableIntStateOf(0) }

    DisposableEffect(session, path, pageIndex) {
        onDispose {
            bitmap = null
        }
    }

    LaunchedEffect(session, path, pageIndex, renderScale, retryNonce) {
        renderFailed = false
        val bmp = withContext(Dispatchers.IO) {
            try {
                session.mutex.withLock {
                    if (session.isClosed) return@withContext null
                    val page = session.renderer.openPage(pageIndex)
                    try {
                        val targetW = (page.width * renderScale).toInt().coerceIn(1, 3072)
                        val aspect = page.height.toFloat() / page.width.coerceAtLeast(1).toFloat()
                        val targetH = (targetW * aspect).toInt().coerceIn(1, 4096)
                        val b = Bitmap.createBitmap(targetW, targetH, Bitmap.Config.ARGB_8888)
                        Canvas(b).drawColor(Color.WHITE)
                        page.render(b, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                        b
                    } finally {
                        page.close()
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (t: Throwable) {
                Log.w("PdfPage: render error on page $pageIndex", t)
                null
            }
        }
        if (bmp != null) {
            bitmap = bmp
            renderFailed = false
        } else {
            renderFailed = true
        }
    }

    val bmp = bitmap
    if (bmp != null && !bmp.isRecycled) {
        Image(
            bitmap = bmp.asImageBitmap(),
            contentDescription = stringResource(R.string.player_pdf_page_desc, pageIndex + 1),
            contentScale = ContentScale.FillWidth,
            colorFilter = if (nightMode) NIGHT_INVERT_COLOR_FILTER else null,
            modifier = Modifier
                .fillMaxWidth()
                .clip(TgShapes.Medium)
                .background(
                    if (nightMode) {
                        MaterialTheme.colorScheme.surfaceContainerLowest
                    } else {
                        androidx.compose.ui.graphics.Color.White
                    },
                ),
        )
    } else if (renderFailed) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .height(260.dp)
                .clip(TgShapes.Medium)
                .background(MaterialTheme.colorScheme.surfaceContainer)
                .padding(24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
        ) {
            Icon(
                imageVector = Icons.Filled.ErrorOutline,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.error,
                modifier = Modifier.size(32.dp),
            )
            Spacer(Modifier.height(8.dp))
            Text(
                text = stringResource(R.string.player_pdf_page_render_error),
                style = TgTypography.Display.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(12.dp))
            OutlinedButton(
                onClick = { retryNonce++ },
                shape = TgShapes.Large,
                modifier = Modifier.heightIn(min = 48.dp),
            ) {
                Text(stringResource(R.string.player_retry))
            }
        }
    } else {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(260.dp)
                .clip(TgShapes.Medium)
                .background(MaterialTheme.colorScheme.surfaceContainer),
            contentAlignment = Alignment.Center,
        ) {
            CircularProgressIndicator(
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(28.dp),
            )
        }
    }
}

internal object PdfBookmarkCodec {
    fun encode(pages: Set<Int>): String =
        pages.asSequence()
            .filter { it > 0 }
            .distinct()
            .sorted()
            .joinToString(",")

    fun decode(raw: String?): Set<Int> {
        if (raw.isNullOrBlank()) return emptySet()
        return raw.split(',')
            .asSequence()
            .mapNotNull { it.trim().toIntOrNull() }
            .filter { it > 0 }
            .toSortedSet()
    }
}
