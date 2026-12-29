package com.tgdrive.feature.player

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.filled.Bookmark
import androidx.compose.material.icons.filled.BookmarkBorder
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.DarkMode
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PictureAsPdf
import androidx.compose.material.icons.filled.SaveAlt
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.ZoomOutMap
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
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
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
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
import com.tgdrive.core.ui.SecureWindowEffect
import com.tgdrive.designsystem.components.AuroraGradientProgressBar
import com.tgdrive.designsystem.components.GlassPanel
import com.tgdrive.designsystem.components.MidnightGlassStateCard
import com.tgdrive.designsystem.components.MidnightGradientButton
import com.tgdrive.designsystem.components.MidnightStatusPill
import com.tgdrive.designsystem.components.MidnightViewerTopBar
import com.tgdrive.designsystem.components.TgGlass
import com.tgdrive.designsystem.editorial.EditorialPillChip
import com.tgdrive.designsystem.theme.TgShapes
import com.tgdrive.designsystem.theme.TgTypography
import java.util.Locale
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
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
    SecureWindowEffect(
        enabled = cachedEntry?.isLocked == true ||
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
    var ocrJob by remember(chatId, messageId, initialLocalPath) { mutableStateOf<Job?>(null) }

    DisposableEffect(chatId, messageId, initialLocalPath) {
        onDispose {
            ocrJob?.cancel()
            ocrJob = null
        }
    }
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

    var isScrubbingPage by remember { mutableStateOf(false) }
    var scrubPage by remember { mutableFloatStateOf(1f) }

    Scaffold(
        containerColor = androidx.compose.ui.graphics.Color.Transparent,
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        snackbarHost = { SnackbarHost(snackbarHostState, modifier = Modifier.padding(bottom = bottomNavPad)) },
    ) { _ ->
        Column(
            modifier = Modifier
                .fillMaxSize(),
        ) {
            var showOverflowMenu by remember { mutableStateOf(false) }
            val currentLocalPath = localPath
            val hasPageActions = pageCount > 0 && session != null
            val hasFileActions = !currentLocalPath.isNullOrBlank()
            val displayedPage = if (isScrubbingPage) {
                scrubPage.toInt().coerceIn(1, pageCount.coerceAtLeast(1))
            } else {
                currentPage
            }

            MidnightViewerTopBar(
                title = displayTitle,
                onBack = onBack,
                backContentDescription = stringResource(R.string.player_back),
                onTitleClick = if (pageCount > 0) ({ showJumpDialog = true }) else null,
                badge = if (pageCount > 0) {
                    {
                        MidnightStatusPill(
                            text = stringResource(
                                R.string.player_pdf_page_counter,
                                displayedPage,
                                pageCount,
                            ),
                            tint = MaterialTheme.colorScheme.primary,
                        )
                    }
                } else {
                    null
                },
                actions = {
                    if (hasPageActions) {
                        val isBookmarked = currentPage in bookmarkedPages
                        IconButton(
                            onClick = { nightMode = !nightMode },
                            modifier = Modifier.size(48.dp),
                        ) {
                            Icon(
                                imageVector = Icons.Filled.DarkMode,
                                contentDescription = stringResource(R.string.player_pdf_night_mode),
                                tint = if (nightMode) {
                                    MaterialTheme.colorScheme.primary
                                } else {
                                    MaterialTheme.colorScheme.onSurface
                                },
                            )
                        }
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
                    if (hasFileActions && currentLocalPath != null) {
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
                                containerColor = TgGlass.elevatedSurfaceColor,
                            ) {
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
                                HorizontalDivider(
                                    color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f),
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
                },
            )

            if (showOcrSearch && session != null && pageCount > 0) {
                val scanLimit = minOf(pageCount, 40)
                GlassPanel(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(12.dp),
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
                        if (ocrScanning) {
                            AuroraGradientProgressBar(
                                progress = ocrScannedCount.toFloat() / scanLimit.coerceAtLeast(1).toFloat(),
                                height = 4.dp,
                            )
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            EditorialPillChip(
                                selected = ocrScanning,
                                onClick = {
                                    if (ocrScanning) {
                                        ocrJob?.cancel()
                                        ocrJob = null
                                        return@EditorialPillChip
                                    }
                                    val activeSession = session ?: return@EditorialPillChip
                                    ocrScanning = true
                                    ocrJob = scope.launch {
                                        try {
                                            for (pIdx in 0 until scanLimit) {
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
                                label = if (ocrScanning) {
                                    stringResource(R.string.player_pdf_ocr_cancel)
                                } else {
                                    stringResource(
                                        R.string.player_pdf_ocr_scan_all,
                                        ocrScannedCount,
                                        scanLimit,
                                    )
                                },
                            )
                            if (ocrQuery.isNotBlank()) {
                                MidnightStatusPill(
                                    text = if (matchingPages.isEmpty()) {
                                        stringResource(R.string.player_pdf_ocr_no_matches)
                                    } else {
                                        "${matchingPages.size} page(s)"
                                    },
                                    tint = if (matchingPages.isEmpty()) {
                                        MaterialTheme.colorScheme.onSurfaceVariant
                                    } else {
                                        MaterialTheme.colorScheme.primary
                                    },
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
                                    EditorialPillChip(
                                        selected = pageIdx + 1 == currentPage,
                                        onClick = { scope.launch { listState.scrollToItem(pageIdx) } },
                                        label = "p.${pageIdx + 1}",
                                    )
                                }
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
                        MidnightGlassStateCard(
                            icon = Icons.Filled.Pause,
                            title = stringResource(R.string.player_pdf_paused),
                            subtitle = downloadItem?.errorMessage,
                            tint = MaterialTheme.colorScheme.tertiary,
                            actionLabel = stringResource(R.string.player_pdf_resume_download),
                            onAction = {
                                downloadItem?.let { vm.downloadManager.resume(it.chatId, it.id) }
                            },
                        )
                    }
                    localPath == null && isFailed -> {
                        MidnightGlassStateCard(
                            icon = Icons.Filled.ErrorOutline,
                            title = stringResource(R.string.player_download_failed),
                            subtitle = downloadItem?.errorMessage,
                            tint = MaterialTheme.colorScheme.error,
                            actionLabel = stringResource(R.string.player_retry),
                            onAction = {
                                downloadItem?.let { vm.downloadManager.enqueue(it) }
                                    ?: cachedEntry?.let { vm.ensureDownloaded(it) }
                            },
                        )
                    }
                    localPath == null && !isDownloading && entryChecked && downloadItem == null -> {
                        MidnightGlassStateCard(
                            icon = Icons.Filled.ErrorOutline,
                            title = stringResource(R.string.player_pdf_missing_entry),
                            tint = MaterialTheme.colorScheme.error,
                            actionLabel = if (cachedEntry != null) stringResource(R.string.player_retry) else null,
                            onAction = if (cachedEntry != null) {
                                { cachedEntry?.let(vm::ensureDownloaded) }
                            } else {
                                null
                            },
                        )
                    }
                    localPath == null || isDownloading -> {
                        val clamped = downloadItem?.progress?.takeIf { it.isFinite() }?.coerceIn(0f, 1f) ?: 0f
                        MidnightGlassStateCard(
                            icon = Icons.Filled.PictureAsPdf,
                            title = stringResource(R.string.player_downloading_pct, (clamped * 100).toInt()),
                            progress = clamped,
                        )
                    }
                    loading -> {
                        MidnightGlassStateCard(
                            icon = Icons.Filled.PictureAsPdf,
                            title = stringResource(R.string.player_pdf_opening),
                            indeterminate = true,
                        )
                    }
                    error != null -> {
                        val canRedownload = initialLocalPath.isNullOrBlank() &&
                            (cachedEntry != null || downloadItem != null)
                        val openPath = localPath
                        val triggerRedownload: () -> Unit = {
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
                        }
                        MidnightGlassStateCard(
                            icon = Icons.Filled.PictureAsPdf,
                            title = error ?: stringResource(R.string.player_pdf_error),
                            tint = MaterialTheme.colorScheme.error,
                            actionLabel = when {
                                openPath != null -> stringResource(R.string.player_pdf_open_external)
                                canRedownload -> stringResource(R.string.player_pdf_redownload)
                                else -> null
                            },
                            onAction = when {
                                openPath != null -> ({ openExternally(File(openPath)) })
                                canRedownload -> triggerRedownload
                                else -> null
                            },
                            secondaryActionLabel = if (openPath != null && canRedownload) {
                                stringResource(R.string.player_pdf_redownload)
                            } else {
                                null
                            },
                            onSecondaryAction = if (openPath != null && canRedownload) {
                                triggerRedownload
                            } else {
                                null
                            },
                        )
                    }
                    pageCount == 0 || session == null || localPath == null -> {
                        MidnightGlassStateCard(
                            icon = Icons.Filled.PictureAsPdf,
                            title = stringResource(R.string.player_pdf_empty),
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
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
                                verticalArrangement = Arrangement.spacedBy(12.dp),
                                contentPadding = PaddingValues(
                                    start = 12.dp,
                                    top = 12.dp,
                                    end = 12.dp,
                                    bottom = bottomNavPad + 88.dp,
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

                            if (!loading && error == null) {
                                val sliderCd = stringResource(R.string.player_pdf_page_slider)
                                val resetZoomCd = stringResource(R.string.player_pdf_reset_zoom)
                                Surface(
                                    modifier = Modifier
                                        .align(Alignment.BottomCenter)
                                        .navigationBarsPadding()
                                        .padding(horizontal = 12.dp, vertical = 12.dp)
                                        .fillMaxWidth(),
                                    shape = TgShapes.XXLarge,
                                    color = TgGlass.elevatedSurfaceColor,
                                    border = BorderStroke(1.dp, TgGlass.borderBrush),
                                    shadowElevation = 8.dp,
                                ) {
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(horizontal = 8.dp, vertical = 4.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                                    ) {
                                        IconButton(
                                            enabled = currentPage > 1,
                                            modifier = Modifier.size(48.dp),
                                            onClick = {
                                                val target = (currentPage - 2).coerceAtLeast(0)
                                                scope.launch { listState.animateScrollToItem(target) }
                                            },
                                        ) {
                                            Icon(
                                                imageVector = Icons.AutoMirrored.Filled.KeyboardArrowLeft,
                                                contentDescription = stringResource(R.string.player_pdf_prev_page),
                                            )
                                        }
                                        if (pageCount > 1) {
                                            Slider(
                                                value = if (isScrubbingPage) {
                                                    scrubPage.coerceIn(1f, pageCount.toFloat())
                                                } else {
                                                    currentPage.coerceIn(1, pageCount).toFloat()
                                                },
                                                onValueChange = {
                                                    isScrubbingPage = true
                                                    scrubPage = it
                                                },
                                                onValueChangeFinished = {
                                                    val target = (scrubPage.toInt() - 1).coerceIn(0, pageCount - 1)
                                                    isScrubbingPage = false
                                                    scope.launch { listState.scrollToItem(target) }
                                                },
                                                valueRange = 1f..pageCount.toFloat(),
                                                colors = SliderDefaults.colors(
                                                    thumbColor = MaterialTheme.colorScheme.primary,
                                                    activeTrackColor = MaterialTheme.colorScheme.primary,
                                                    inactiveTrackColor = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f),
                                                ),
                                                modifier = Modifier
                                                    .weight(1f)
                                                    .semantics { contentDescription = sliderCd },
                                            )
                                        } else {
                                            Box(
                                                modifier = Modifier.weight(1f),
                                                contentAlignment = Alignment.Center,
                                            ) {
                                                MidnightStatusPill(
                                                    text = stringResource(
                                                        R.string.player_pdf_page_counter,
                                                        1,
                                                        1,
                                                    ),
                                                    tint = MaterialTheme.colorScheme.primary,
                                                )
                                            }
                                        }
                                        IconButton(
                                            enabled = currentPage < pageCount,
                                            modifier = Modifier.size(48.dp),
                                            onClick = {
                                                val target = currentPage.coerceAtMost(pageCount - 1)
                                                scope.launch { listState.animateScrollToItem(target) }
                                            },
                                        ) {
                                            Icon(
                                                imageVector = Icons.AutoMirrored.Filled.KeyboardArrowRight,
                                                contentDescription = stringResource(R.string.player_pdf_next_page),
                                            )
                                        }
                                        if (scale > 1.05f) {
                                            Surface(
                                                shape = TgShapes.Pill,
                                                color = MaterialTheme.colorScheme.primary.copy(alpha = 0.14f),
                                                border = BorderStroke(
                                                    1.dp,
                                                    MaterialTheme.colorScheme.primary.copy(alpha = 0.34f),
                                                ),
                                                modifier = Modifier
                                                    .heightIn(min = 48.dp)
                                                    .clip(TgShapes.Pill)
                                                    .clickable {
                                                        scale = 1f
                                                        offset = Offset.Zero
                                                    }
                                                    .semantics { contentDescription = resetZoomCd },
                                            ) {
                                                Row(
                                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                                                    verticalAlignment = Alignment.CenterVertically,
                                                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                                                ) {
                                                    Icon(
                                                        imageVector = Icons.Filled.ZoomOutMap,
                                                        contentDescription = null,
                                                        tint = MaterialTheme.colorScheme.primary,
                                                        modifier = Modifier.size(16.dp),
                                                    )
                                                    Text(
                                                        text = String.format(Locale.US, "%.1f×", scale),
                                                        style = TgTypography.Display.labelSmall.copy(
                                                            fontFeatureSettings = "tnum",
                                                        ),
                                                        fontWeight = FontWeight.Bold,
                                                        color = MaterialTheme.colorScheme.primary,
                                                        maxLines = 1,
                                                    )
                                                }
                                            }
                                        }
                                    }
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
                containerColor = TgGlass.sheetContainerColor,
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
                                    EditorialPillChip(
                                        selected = bmPage == currentPage,
                                        onClick = {
                                            val targetIdx = (bmPage - 1).coerceIn(0, pageCount - 1)
                                            showJumpDialog = false
                                            scope.launch { listState.scrollToItem(targetIdx) }
                                        },
                                        label = "p.$bmPage",
                                    )
                                }
                            }
                        }
                    }
                },
                confirmButton = {
                    MidnightGradientButton(
                        text = stringResource(R.string.player_pdf_jump_go),
                        enabled = validPage,
                        onClick = {
                            val targetIdx = (parsed!! - 1).coerceIn(0, pageCount - 1)
                            showJumpDialog = false
                            scope.launch { listState.scrollToItem(targetIdx) }
                        },
                    )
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
            val prev = bitmap
            bitmap = null
            if (prev != null && !prev.isRecycled) {
                prev.recycle()
            }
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
        val prev = bitmap
        if (bmp != null) {
            bitmap = bmp
            renderFailed = false
            if (prev != null && prev !== bmp && !prev.isRecycled) {
                prev.recycle()
            }
        } else {
            renderFailed = true
        }
    }

    val bmp = bitmap
    if (bmp != null && !bmp.isRecycled) {
        val imageBitmap = remember(bmp) { bmp.asImageBitmap() }
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .clip(TgShapes.Large)
                .border(1.dp, TgGlass.borderBrush, TgShapes.Large)
                .background(
                    if (nightMode) {
                        MaterialTheme.colorScheme.surfaceContainerLowest
                    } else {
                        androidx.compose.ui.graphics.Color.White
                    },
                ),
        ) {
            Image(
                bitmap = imageBitmap,
                contentDescription = stringResource(R.string.player_pdf_page_desc, pageIndex + 1),
                contentScale = ContentScale.FillWidth,
                colorFilter = if (nightMode) NIGHT_INVERT_COLOR_FILTER else null,
                modifier = Modifier.fillMaxWidth(),
            )
            Surface(
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .padding(8.dp),
                shape = TgShapes.Pill,
                color = TgGlass.elevatedSurfaceColor,
                border = BorderStroke(1.dp, TgGlass.borderBrush),
            ) {
                Text(
                    text = "${pageIndex + 1}",
                    style = TgTypography.Caption.copy(fontFeatureSettings = "tnum"),
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                )
            }
        }
    } else if (renderFailed) {
        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .height(260.dp),
            shape = TgShapes.Large,
            color = TgGlass.surfaceColor,
            border = BorderStroke(1.dp, TgGlass.borderBrush),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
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
        }
    } else {
        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .height(260.dp),
            shape = TgShapes.Large,
            color = TgGlass.surfaceColor,
            border = BorderStroke(1.dp, TgGlass.borderBrush),
        ) {
            Box(contentAlignment = Alignment.Center) {
                CircularProgressIndicator(
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(28.dp),
                )
            }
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
