package com.tgdrive.feature.player

import android.content.ClipData
import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.PersistableBundle
import androidx.activity.compose.BackHandler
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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.CloudUpload
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.SaveAlt
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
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
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.FileProvider
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.tgdrive.core.common.Log
import com.tgdrive.core.common.toHumanSize
import com.tgdrive.core.db.entity.FileCacheEntity
import com.tgdrive.core.download.DownloadStatus
import com.tgdrive.core.ui.SecureWindowEffect
import com.tgdrive.designsystem.components.GlassPanel
import com.tgdrive.designsystem.components.MidnightGlassStateCard
import com.tgdrive.designsystem.components.MidnightGradientButton
import com.tgdrive.designsystem.components.MidnightStatusPill
import com.tgdrive.designsystem.components.MidnightViewerTopBar
import com.tgdrive.designsystem.components.TgGlass
import com.tgdrive.designsystem.editorial.EditorialPillChip
import com.tgdrive.designsystem.theme.TgShapes
import com.tgdrive.designsystem.theme.TgTypography
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.RandomAccessFile

private const val MAX_INLINE_TEXT_BYTES = 1024 * 1024

private data class LoadedTextContent(
    val lines: List<String>,
    val fullText: String,
    val totalFileBytes: Long,
    val truncated: Boolean,
)

/**
 * In-app viewer for plain text, Markdown, JSON, logs, CSV, YAML, and source code files
 * with line-number toggle, horizontal scroll / line wrap toggle, in-file search, copy, and share.
 */
@Composable
fun TextViewerScreen(
    messageId: Long,
    onBack: () -> Unit,
    chatId: Long = 0L,
    initialLocalPath: String? = null,
    initialTitle: String? = null,
    vm: VideoPlayerViewModel = hiltViewModel(),
) {
    val ctx = LocalContext.current
    val snackbarHostState = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()

    val downloadState by vm.downloadManager.state.collectAsStateWithLifecycle()
    var cachedEntry by remember(chatId, messageId) { mutableStateOf<FileCacheEntity?>(null) }
    val isEncryptedSource = cachedEntry?.isEncryptedVault == true ||
        cachedEntry?.fileName?.endsWith(".tgenc", ignoreCase = true) == true ||
        initialLocalPath?.contains("/decrypted/") == true
    SecureWindowEffect(
        enabled = cachedEntry?.isLocked == true || isEncryptedSource,
    )
    var localPath by remember(chatId, messageId, initialLocalPath) {
        mutableStateOf<String?>(initialLocalPath?.takeIf { it.isNotBlank() } ?: vm.getLocalPath(messageId, chatId))
    }
    var content by remember(chatId, messageId, initialLocalPath) { mutableStateOf<LoadedTextContent?>(null) }
    var readError by remember(chatId, messageId, initialLocalPath) { mutableStateOf<String?>(null) }
    var showSearch by remember { mutableStateOf(false) }
    var query by remember { mutableStateOf("") }
    var showLineNumbers by remember { mutableStateOf(true) }
    var wrapLines by remember { mutableStateOf(false) }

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
    val downloadProgress = downloadItem?.progress?.takeIf { it.isFinite() }?.coerceIn(0f, 1f) ?: 0f

    LaunchedEffect(chatId, messageId, initialLocalPath) {
        if (!initialLocalPath.isNullOrBlank()) return@LaunchedEffect
        val entry = vm.getCachedEntry(chatId, messageId)
        cachedEntry = entry
        if (vm.getLocalPath(messageId, chatId) == null && entry != null && vm.downloadManager.findItem(chatId, messageId) == null) {
            vm.ensureDownloaded(entry)
        }
    }

    LaunchedEffect(chatId, messageId, initialLocalPath, downloadState.items) {
        if (!initialLocalPath.isNullOrBlank()) return@LaunchedEffect
        val path = vm.getLocalPath(messageId, chatId)
        if (path != null && path != localPath) {
            localPath = path
            readError = null
        }
    }

    LaunchedEffect(localPath) {
        val path = localPath ?: return@LaunchedEffect
        readError = null
        val loaded = withContext(Dispatchers.IO) {
            runCatching {
                val file = File(path)
                val totalLen = file.length()
                val readCap = minOf(totalLen, MAX_INLINE_TEXT_BYTES.toLong()).toInt()
                val bytes = ByteArray(readCap)
                RandomAccessFile(file, "r").use { raf ->
                    raf.readFully(bytes)
                }
                val isTruncated = totalLen > MAX_INLINE_TEXT_BYTES
                val text = decodeUtf8Safe(bytes, truncated = isTruncated)
                LoadedTextContent(
                    lines = text.split('\n'),
                    fullText = text,
                    totalFileBytes = totalLen,
                    truncated = isTruncated,
                )
            }
        }
        loaded.onSuccess { content = it }
            .onFailure { err ->
                Log.w("TextViewerScreen: failed to read text document", err)
                readError = err.message ?: "Read error"
            }
    }

    val copiedMsg = stringResource(R.string.player_text_copied)
    val savedMsg = stringResource(R.string.player_saved_downloads)
    val saveFailMsg = stringResource(R.string.player_save_failed)
    val uploadQueuedMsg = stringResource(R.string.player_text_upload_queued)
    val resolvedTitle = initialTitle?.takeIf { it.isNotBlank() }
        ?: cachedEntry?.fileName
        ?: downloadItem?.fileName
        ?: localPath?.let { File(it).name }
        ?: "Document.txt"
    val ext = remember(resolvedTitle) { resolvedTitle.substringAfterLast('.', "").lowercase() }
    val isMarkdown = ext == "md" || ext == "markdown"
    val isJson = ext == "json"
    var fontSizeSp by remember { mutableFloatStateOf(13f) }
    var markdownMode by remember(resolvedTitle) { mutableStateOf(isMarkdown) }
    var jsonPrettyMode by remember(resolvedTitle) { mutableStateOf(isJson) }
    var editMode by remember { mutableStateOf(false) }
    var editDraft by remember(content) { mutableStateOf(content?.fullText.orEmpty()) }
    var showDiscardEditDialog by remember { mutableStateOf(false) }
    var discardShouldLeave by remember { mutableStateOf(false) }
    val hasUnsavedEdits = editMode && editDraft != content?.fullText.orEmpty()
    BackHandler(enabled = hasUnsavedEdits) {
        discardShouldLeave = true
        showDiscardEditDialog = true
    }
    val navPad = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    val listState = rememberLazyListState()
    val trimmedQuery = query.trim()

    val markdownParagraphs by produceState<List<AnnotatedString>>(
        initialValue = emptyList(),
        key1 = content?.fullText,
        key2 = isMarkdown && markdownMode,
    ) {
        val text = content?.fullText
        value = if (text != null && isMarkdown && markdownMode) {
            withContext(Dispatchers.Default) {
                splitMarkdownParagraphs(text).map(::renderSimpleMarkdown)
            }
        } else {
            emptyList()
        }
    }

    val keyColor = MaterialTheme.colorScheme.primary
    val strColor = MaterialTheme.colorScheme.tertiary
    val numColor = MaterialTheme.colorScheme.secondary
    val prettyJsonLines by produceState<List<AnnotatedString>>(
        initialValue = emptyList(),
        key1 = content?.fullText,
        key2 = isJson && jsonPrettyMode,
        key3 = keyColor,
    ) {
        val text = content?.fullText
        value = if (text != null && isJson && jsonPrettyMode) {
            withContext(Dispatchers.Default) {
                prettyPrintJson(text).lines().map { line ->
                    highlightJsonText(line, keyColor, strColor, numColor)
                }
            }
        } else {
            emptyList()
        }
    }

    val activeSearchLines = remember(
        content,
        markdownParagraphs,
        prettyJsonLines,
        isMarkdown,
        markdownMode,
        isJson,
        jsonPrettyMode,
    ) {
        when {
            isMarkdown && markdownMode -> markdownParagraphs.map { it.text }
            isJson && jsonPrettyMode -> prettyJsonLines.map { it.text }
            else -> content?.lines.orEmpty()
        }
    }
    val matchIndices = remember(activeSearchLines, trimmedQuery) {
        if (trimmedQuery.isEmpty()) {
            emptyList()
        } else {
            activeSearchLines.mapIndexedNotNull { idx, text ->
                if (text.contains(trimmedQuery, ignoreCase = true)) idx else null
            }
        }
    }
    var activeMatchCursor by remember(trimmedQuery, matchIndices) { mutableIntStateOf(0) }
    val activeMatchItemIdx = matchIndices.getOrNull(activeMatchCursor)

    LaunchedEffect(trimmedQuery, matchIndices) {
        val first = matchIndices.firstOrNull()
        if (first != null && trimmedQuery.isNotEmpty()) {
            listState.animateScrollToItem(first)
        }
    }

    Scaffold(
        containerColor = androidx.compose.ui.graphics.Color.Transparent,
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        snackbarHost = { SnackbarHost(snackbarHostState, modifier = Modifier.padding(bottom = navPad)) },
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding),
        ) {
            var showOverflowMenu by remember { mutableStateOf(false) }
            val resolvedHeaderTitle = initialTitle?.takeIf { it.isNotBlank() }
                ?: cachedEntry?.fileName
                ?: downloadItem?.fileName
                ?: localPath?.let { File(it).name }
                ?: "Document"
            val modeLabel = when {
                editMode -> stringResource(R.string.player_text_editing)
                isMarkdown && markdownMode -> stringResource(R.string.player_text_markdown)
                isJson && jsonPrettyMode -> "JSON"
                else -> stringResource(R.string.player_text_plain)
            }
            val modeTint = when {
                editMode -> MaterialTheme.colorScheme.tertiary
                isMarkdown && markdownMode -> MaterialTheme.colorScheme.primary
                isJson && jsonPrettyMode -> MaterialTheme.colorScheme.secondary
                else -> MaterialTheme.colorScheme.onSurfaceVariant
            }

            MidnightViewerTopBar(
                title = resolvedHeaderTitle,
                onBack = {
                    if (hasUnsavedEdits) {
                        discardShouldLeave = true
                        showDiscardEditDialog = true
                    } else {
                        onBack()
                    }
                },
                backContentDescription = stringResource(R.string.player_back),
                badge = {
                    MidnightStatusPill(
                        text = modeLabel,
                        tint = modeTint,
                    )
                },
                actions = {
                    IconButton(
                        onClick = {
                            showSearch = !showSearch
                            if (!showSearch) query = ""
                        },
                        modifier = Modifier.size(48.dp),
                    ) {
                        Icon(
                            imageVector = if (showSearch) Icons.Filled.Close else Icons.Filled.Search,
                            contentDescription = stringResource(R.string.player_text_search_hint),
                            tint = if (showSearch) {
                                MaterialTheme.colorScheme.primary
                            } else {
                                MaterialTheme.colorScheme.onSurface
                            },
                        )
                    }
                    if (content != null && !content!!.truncated) {
                        IconButton(
                            onClick = {
                                if (!editMode) {
                                    editDraft = content!!.fullText
                                    editMode = true
                                } else if (hasUnsavedEdits) {
                                    discardShouldLeave = false
                                    showDiscardEditDialog = true
                                } else {
                                    editMode = false
                                }
                            },
                            modifier = Modifier.size(48.dp),
                        ) {
                            Icon(
                                imageVector = Icons.Filled.Edit,
                                contentDescription = stringResource(R.string.player_text_edit),
                                tint = if (editMode) {
                                    MaterialTheme.colorScheme.primary
                                } else {
                                    MaterialTheme.colorScheme.onSurface
                                },
                            )
                        }
                    }
                    if (content != null || localPath != null) {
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
                                if (content != null) {
                                    DropdownMenuItem(
                                        text = { Text(stringResource(R.string.player_text_smaller)) },
                                        leadingIcon = {
                                            Text(
                                                text = "A-",
                                                style = TgTypography.Caption,
                                                fontWeight = FontWeight.Bold,
                                            )
                                        },
                                        onClick = {
                                            fontSizeSp = (fontSizeSp - 2f).coerceAtLeast(11f)
                                            showOverflowMenu = false
                                        },
                                    )
                                    DropdownMenuItem(
                                        text = { Text(stringResource(R.string.player_text_larger)) },
                                        leadingIcon = {
                                            Text(
                                                text = "A+",
                                                style = TgTypography.Caption,
                                                fontWeight = FontWeight.Bold,
                                            )
                                        },
                                        onClick = {
                                            fontSizeSp = (fontSizeSp + 2f).coerceAtMost(24f)
                                            showOverflowMenu = false
                                        },
                                    )
                                    DropdownMenuItem(
                                        text = { Text(stringResource(R.string.player_text_copy)) },
                                        leadingIcon = {
                                            Icon(
                                                Icons.Filled.ContentCopy,
                                                contentDescription = null,
                                            )
                                        },
                                        onClick = {
                                            showOverflowMenu = false
                                            val copyText = if (editMode) editDraft else content!!.fullText
                                            val cm = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                                            val clip = ClipData.newPlainText("text", copyText)
                                            if (
                                                (isEncryptedSource || cachedEntry?.isLocked == true) &&
                                                Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU
                                            ) {
                                                clip.description.extras = PersistableBundle().apply {
                                                    putBoolean(ClipDescription.EXTRA_IS_SENSITIVE, true)
                                                }
                                            }
                                            cm.setPrimaryClip(clip)
                                            scope.launch { snackbarHostState.showSnackbar(copiedMsg) }
                                        },
                                    )
                                }
                                if (content != null && localPath != null) {
                                    HorizontalDivider(
                                        color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f),
                                    )
                                }
                                if (localPath != null) {
                                    DropdownMenuItem(
                                        text = { Text(stringResource(R.string.player_text_share)) },
                                        leadingIcon = {
                                            Icon(
                                                Icons.Filled.Share,
                                                contentDescription = null,
                                            )
                                        },
                                        onClick = {
                                            showOverflowMenu = false
                                            val file = File(localPath!!)
                                            if (file.exists()) {
                                                runCatching {
                                                    val auth = "${ctx.packageName}.fileprovider"
                                                    val uri = FileProvider.getUriForFile(ctx, auth, file)
                                                    val intent = Intent(Intent.ACTION_SEND).apply {
                                                        type = cachedEntry?.mimeType ?: "text/plain"
                                                        putExtra(Intent.EXTRA_STREAM, uri)
                                                        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                                                    }
                                                    ctx.startActivity(
                                                        Intent.createChooser(intent, resolvedHeaderTitle),
                                                    )
                                                }
                                            }
                                        },
                                    )
                                }
                            }
                        }
                    }
                },
            )

            if (showSearch) {
                GlassPanel(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 6.dp),
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 10.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        OutlinedTextField(
                            value = query,
                            onValueChange = { query = it },
                            placeholder = { Text(stringResource(R.string.player_text_search_hint)) },
                            singleLine = true,
                            shape = TgShapes.Large,
                            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                            modifier = Modifier.weight(1f),
                        )
                        if (query.isNotEmpty()) {
                            MidnightStatusPill(
                                text = if (matchIndices.isNotEmpty()) {
                                    stringResource(
                                        R.string.player_text_match_position,
                                        activeMatchCursor + 1,
                                        matchIndices.size,
                                    )
                                } else {
                                    stringResource(R.string.player_text_matches, 0)
                                },
                                tint = if (matchIndices.isNotEmpty()) {
                                    MaterialTheme.colorScheme.primary
                                } else {
                                    MaterialTheme.colorScheme.onSurfaceVariant
                                },
                            )
                            IconButton(
                                enabled = matchIndices.size > 1,
                                modifier = Modifier.size(48.dp),
                                onClick = {
                                    val prev = (activeMatchCursor - 1 + matchIndices.size) %
                                        matchIndices.size
                                    activeMatchCursor = prev
                                    scope.launch {
                                        listState.animateScrollToItem(matchIndices[prev])
                                    }
                                },
                            ) {
                                Icon(
                                    Icons.Filled.KeyboardArrowUp,
                                    contentDescription = stringResource(R.string.player_pdf_prev_match),
                                )
                            }
                            IconButton(
                                enabled = matchIndices.size > 1,
                                modifier = Modifier.size(48.dp),
                                onClick = {
                                    val next = (activeMatchCursor + 1) % matchIndices.size
                                    activeMatchCursor = next
                                    scope.launch {
                                        listState.animateScrollToItem(matchIndices[next])
                                    }
                                },
                            ) {
                                Icon(
                                    Icons.Filled.KeyboardArrowDown,
                                    contentDescription = stringResource(R.string.player_pdf_next_match),
                                )
                            }
                        }
                    }
                }
            }

            if (content != null) {
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    color = TgGlass.surfaceColor.copy(alpha = 0.72f),
                ) {
                    Column(modifier = Modifier.fillMaxWidth()) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .horizontalScroll(rememberScrollState())
                                .padding(horizontal = 12.dp, vertical = 6.dp),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            if (!editMode) {
                                EditorialPillChip(
                                    selected = showLineNumbers,
                                    onClick = { showLineNumbers = !showLineNumbers },
                                    label = stringResource(R.string.player_text_line_numbers),
                                )
                                EditorialPillChip(
                                    selected = wrapLines,
                                    onClick = { wrapLines = !wrapLines },
                                    label = stringResource(R.string.player_text_wrap),
                                )
                                if (isMarkdown) {
                                    EditorialPillChip(
                                        selected = markdownMode,
                                        onClick = { markdownMode = !markdownMode },
                                        label = stringResource(R.string.player_text_markdown),
                                    )
                                }
                                if (isJson) {
                                    EditorialPillChip(
                                        selected = jsonPrettyMode,
                                        onClick = { jsonPrettyMode = !jsonPrettyMode },
                                        label = stringResource(R.string.player_text_json_pretty),
                                    )
                                }
                            } else {
                                OutlinedButton(
                                    shape = TgShapes.Large,
                                    modifier = Modifier.heightIn(min = 48.dp),
                                    onClick = {
                                        scope.launch {
                                            val ok = vm.saveEditedTextToDownloads(resolvedTitle, editDraft)
                                            snackbarHostState.showSnackbar(if (ok) savedMsg else saveFailMsg)
                                        }
                                    },
                                ) {
                                    Icon(
                                        Icons.Filled.SaveAlt,
                                        contentDescription = null,
                                        modifier = Modifier.size(16.dp),
                                    )
                                    Spacer(Modifier.size(6.dp))
                                    Text(stringResource(R.string.player_text_save_copy))
                                }
                                val targetChatId = cachedEntry?.chatId ?: chatId
                                if (targetChatId != 0L) {
                                    MidnightGradientButton(
                                        text = stringResource(R.string.player_text_reupload),
                                        leadingIcon = Icons.Filled.CloudUpload,
                                        onClick = {
                                            vm.reuploadEditedText(
                                                chatId = targetChatId,
                                                fileName = resolvedTitle,
                                                text = editDraft,
                                                virtualPath = cachedEntry?.virtualPath.orEmpty(),
                                                mimeType = cachedEntry?.mimeType,
                                                encryptWithPassVault = isEncryptedSource,
                                            )
                                            val updatedText = editDraft
                                            content = content?.let { cur ->
                                                cur.copy(
                                                    lines = updatedText.split('\n'),
                                                    fullText = updatedText,
                                                )
                                            }
                                            editMode = false
                                            scope.launch { snackbarHostState.showSnackbar(uploadQueuedMsg) }
                                        },
                                    )
                                }
                            }
                            if (content!!.truncated) {
                                MidnightStatusPill(
                                    text = stringResource(
                                        R.string.player_text_truncated,
                                        MAX_INLINE_TEXT_BYTES / 1024,
                                        content!!.totalFileBytes.toHumanSize(),
                                    ),
                                    tint = MaterialTheme.colorScheme.tertiary,
                                )
                            }
                        }
                        HorizontalDivider(
                            thickness = 1.dp,
                            color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f),
                        )
                    }
                }
            }

            Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
                val loaded = content
                when {
                    loaded != null && editMode -> {
                        GlassPanel(
                            modifier = Modifier
                                .fillMaxSize()
                                .imePadding()
                                .padding(
                                    start = 12.dp,
                                    end = 12.dp,
                                    top = 8.dp,
                                    bottom = navPad + 12.dp,
                                ),
                                ) {
                            OutlinedTextField(
                                value = editDraft,
                                onValueChange = { editDraft = it },
                                shape = TgShapes.XLarge,
                                textStyle = androidx.compose.ui.text.TextStyle(
                                    fontFamily = FontFamily.Monospace,
                                    fontSize = fontSizeSp.sp,
                                    lineHeight = (fontSizeSp + 6f).sp,
                                ),
                                modifier = Modifier
                                    .fillMaxSize()
                                    .padding(6.dp),
                            )
                        }
                    }
                    loaded != null && isMarkdown && markdownMode -> {
                        if (markdownParagraphs.isEmpty() && loaded.fullText.isNotEmpty()) {
                            MidnightGlassStateCard(
                                icon = Icons.Filled.Description,
                                title = stringResource(R.string.player_text_loading),
                                indeterminate = true,
                                modifier = Modifier.align(Alignment.Center),
                            )
                        } else {
                            val matchBg = MaterialTheme.colorScheme.tertiaryContainer
                            val activeBg = MaterialTheme.colorScheme.primaryContainer
                            GlassPanel(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .padding(
                                        start = 12.dp,
                                        end = 12.dp,
                                        top = 8.dp,
                                        bottom = navPad + 12.dp,
                                    ),
                                        ) {
                                SelectionContainer {
                                    LazyColumn(
                                        state = listState,
                                        modifier = Modifier.fillMaxSize().padding(horizontal = 14.dp),
                                        contentPadding = PaddingValues(
                                            top = 12.dp,
                                            bottom = 20.dp,
                                        ),
                                        verticalArrangement = Arrangement.spacedBy(8.dp),
                                    ) {
                                        itemsIndexed(markdownParagraphs, key = { idx, _ -> "md_$idx" }) { idx, para ->
                                            val styledPara = remember(para, trimmedQuery, activeMatchItemIdx == idx) {
                                                applyQueryHighlight(
                                                    source = para,
                                                    query = trimmedQuery,
                                                    highlightColor = if (activeMatchItemIdx == idx) activeBg else matchBg,
                                                )
                                            }
                                            Text(
                                                text = styledPara,
                                                fontSize = fontSizeSp.sp,
                                                lineHeight = (fontSizeSp + 7f).sp,
                                                color = MaterialTheme.colorScheme.onSurface,
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                    loaded != null && isJson && jsonPrettyMode -> {
                        if (prettyJsonLines.isEmpty() && loaded.fullText.isNotEmpty()) {
                            MidnightGlassStateCard(
                                icon = Icons.Filled.Description,
                                title = stringResource(R.string.player_text_loading),
                                indeterminate = true,
                                modifier = Modifier.align(Alignment.Center),
                            )
                        } else {
                            val matchBg = MaterialTheme.colorScheme.tertiaryContainer
                            val activeBg = MaterialTheme.colorScheme.primaryContainer
                            val hScroll = rememberScrollState()
                            val jsonModifier = if (wrapLines) {
                                Modifier.fillMaxSize().padding(horizontal = 14.dp)
                            } else {
                                Modifier.fillMaxSize().horizontalScroll(hScroll).padding(horizontal = 14.dp)
                            }
                            GlassPanel(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .padding(
                                        start = 12.dp,
                                        end = 12.dp,
                                        top = 8.dp,
                                        bottom = navPad + 12.dp,
                                    ),
                                        ) {
                                SelectionContainer {
                                    LazyColumn(
                                        state = listState,
                                        modifier = jsonModifier,
                                        contentPadding = PaddingValues(
                                            top = 12.dp,
                                            bottom = 20.dp,
                                        ),
                                    ) {
                                        itemsIndexed(prettyJsonLines, key = { idx, _ -> "json_$idx" }) { idx, line ->
                                            val styledLine = remember(line, trimmedQuery, activeMatchItemIdx == idx) {
                                                applyQueryHighlight(
                                                    source = line,
                                                    query = trimmedQuery,
                                                    highlightColor = if (activeMatchItemIdx == idx) activeBg else matchBg,
                                                )
                                            }
                                            Row(modifier = Modifier.padding(vertical = 1.dp)) {
                                                if (showLineNumbers) {
                                                    Text(
                                                        text = (idx + 1).toString().padStart(4, ' '),
                                                        fontFamily = FontFamily.Monospace,
                                                        fontSize = (fontSizeSp - 1f).coerceAtLeast(10f).sp,
                                                        color = MaterialTheme.colorScheme
                                                            .onSurfaceVariant
                                                            .copy(alpha = 0.6f),
                                                        modifier = Modifier.padding(end = 10.dp),
                                                    )
                                                }
                                                Text(
                                                    text = styledLine,
                                                    fontFamily = FontFamily.Monospace,
                                                    fontSize = fontSizeSp.sp,
                                                    lineHeight = (fontSizeSp + 6f).sp,
                                                    softWrap = wrapLines,
                                                    color = MaterialTheme.colorScheme.onSurface,
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                    loaded != null -> {
                        val hScroll = rememberScrollState()
                        val matchBg = MaterialTheme.colorScheme.tertiaryContainer
                        val activeBg = MaterialTheme.colorScheme.primaryContainer
                        val listModifier = if (wrapLines) {
                            Modifier.fillMaxSize().padding(horizontal = 14.dp)
                        } else {
                            Modifier.fillMaxSize().horizontalScroll(hScroll).padding(horizontal = 14.dp)
                        }
                        GlassPanel(
                            modifier = Modifier
                                .fillMaxSize()
                                .padding(
                                    start = 12.dp,
                                    end = 12.dp,
                                    top = 8.dp,
                                    bottom = navPad + 12.dp,
                                ),
                                ) {
                            SelectionContainer {
                                LazyColumn(
                                    state = listState,
                                    modifier = listModifier,
                                    contentPadding = PaddingValues(
                                        top = 12.dp,
                                        bottom = 20.dp,
                                    ),
                                ) {
                                    itemsIndexed(loaded.lines, key = { idx, _ -> "raw_$idx" }) { idx, lineText ->
                                        val styledLine = remember(lineText, trimmedQuery, activeMatchItemIdx == idx) {
                                            applyQueryHighlight(
                                                source = AnnotatedString(lineText),
                                                query = trimmedQuery,
                                                highlightColor = if (activeMatchItemIdx == idx) activeBg else matchBg,
                                            )
                                        }
                                        Row(
                                            modifier = Modifier.padding(vertical = 1.dp),
                                            verticalAlignment = Alignment.Top,
                                        ) {
                                            if (showLineNumbers) {
                                                Text(
                                                    text = (idx + 1).toString().padStart(4, ' '),
                                                    fontFamily = FontFamily.Monospace,
                                                    fontSize = (fontSizeSp - 1f).coerceAtLeast(10f).sp,
                                                    color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f),
                                                    modifier = Modifier.padding(end = 10.dp),
                                                )
                                            }
                                            Text(
                                                text = styledLine,
                                                fontFamily = FontFamily.Monospace,
                                                fontSize = fontSizeSp.sp,
                                                lineHeight = (fontSizeSp + 6f).sp,
                                                softWrap = wrapLines,
                                                color = MaterialTheme.colorScheme.onSurface,
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                    readError != null -> {
                        MidnightGlassStateCard(
                            icon = Icons.Filled.ErrorOutline,
                            title = stringResource(R.string.player_text_error),
                            subtitle = readError,
                            tint = MaterialTheme.colorScheme.error,
                            modifier = Modifier.align(Alignment.Center),
                        )
                    }
                    isPaused -> {
                        MidnightGlassStateCard(
                            icon = Icons.Filled.Pause,
                            title = stringResource(R.string.player_download_paused),
                            tint = MaterialTheme.colorScheme.tertiary,
                            actionLabel = stringResource(R.string.player_download_resume),
                            onAction = { downloadItem?.let { vm.downloadManager.enqueue(it) } },
                            modifier = Modifier.align(Alignment.Center),
                        )
                    }
                    isFailed -> {
                        MidnightGlassStateCard(
                            icon = Icons.Filled.ErrorOutline,
                            title = stringResource(R.string.player_download_failed),
                            subtitle = downloadItem?.errorMessage,
                            tint = MaterialTheme.colorScheme.error,
                            actionLabel = stringResource(R.string.player_retry),
                            onAction = { downloadItem?.let { vm.downloadManager.enqueue(it) } },
                            modifier = Modifier.align(Alignment.Center),
                        )
                    }
                    isDownloading -> {
                        MidnightGlassStateCard(
                            icon = Icons.Filled.Description,
                            title = stringResource(
                                R.string.player_downloading_pct,
                                (downloadProgress * 100).toInt(),
                            ),
                            progress = downloadProgress,
                            modifier = Modifier.align(Alignment.Center),
                        )
                    }
                    else -> {
                        MidnightGlassStateCard(
                            icon = Icons.Filled.Description,
                            title = stringResource(R.string.player_text_loading),
                            indeterminate = true,
                            modifier = Modifier.align(Alignment.Center),
                        )
                    }
                }
            }
        }
    }

    if (showDiscardEditDialog) {
        AlertDialog(
            onDismissRequest = { showDiscardEditDialog = false },
            shape = TgShapes.XXLarge,
            containerColor = TgGlass.sheetContainerColor,
            title = { Text(stringResource(R.string.player_text_discard_title)) },
            text = { Text(stringResource(R.string.player_text_discard_message)) },
            confirmButton = {
                TextButton(
                    modifier = Modifier.heightIn(min = 48.dp),
                    onClick = {
                        showDiscardEditDialog = false
                        val leaveAfter = discardShouldLeave
                        discardShouldLeave = false
                        editDraft = content?.fullText.orEmpty()
                        editMode = false
                        if (leaveAfter) onBack()
                    },
                ) {
                    Text(
                        stringResource(R.string.player_text_discard_confirm),
                        color = MaterialTheme.colorScheme.error,
                    )
                }
            },
            dismissButton = {
                TextButton(
                    modifier = Modifier.heightIn(min = 48.dp),
                    onClick = { showDiscardEditDialog = false },
                ) {
                    Text(stringResource(R.string.player_text_keep_editing))
                }
            },
        )
    }
}

internal fun decodeUtf8Safe(bytes: ByteArray, truncated: Boolean): String {
    if (!truncated || bytes.isEmpty()) return bytes.decodeToString()
    var end = bytes.size
    var i = end - 1
    while (i >= 0 && (end - i) <= 4 && (bytes[i].toInt() and 0xC0) == 0x80) {
        i--
    }
    if (i >= 0 && (end - i) <= 4 && (bytes[i].toInt() and 0x80) != 0) {
        val lead = bytes[i].toInt() and 0xFF
        val expectedLen = when {
            (lead and 0xE0) == 0xC0 -> 2
            (lead and 0xF0) == 0xE0 -> 3
            (lead and 0xF8) == 0xF0 -> 4
            else -> 1
        }
        val actualLen = end - i
        if (expectedLen > 1 && actualLen < expectedLen) {
            end = i
        }
    }
    return bytes.decodeToString(0, end)
}

internal fun prettyPrintJson(raw: String): String = runCatching {
    val t = raw.trimStart('\uFEFF').trim()
    when {
        t.startsWith("{") -> org.json.JSONObject(t).toString(2)
        t.startsWith("[") -> org.json.JSONArray(t).toString(2)
        else -> raw
    }
}.getOrDefault(raw)

private val JSON_TOKEN_REGEX = Regex(
    """("(?:\\.|[^"\\])*")\s*:|("(?:\\.|[^"\\])*")|(\b-?\d+(?:\.\d+)?(?:[eE][+-]?\d+)?\b|\btrue\b|\bfalse\b|\bnull\b)""",
)
private val INLINE_MARKDOWN_REGEX = Regex("""(\*\*[^*]+\*\*|`[^`]+`)""")

private fun highlightJsonText(
    pretty: String,
    keyColor: Color,
    stringColor: Color,
    numberColor: Color,
): AnnotatedString = buildAnnotatedString {
    var cursor = 0
    for (m in JSON_TOKEN_REGEX.findAll(pretty)) {
        if (m.range.first > cursor) append(pretty.substring(cursor, m.range.first))
        when {
            m.groups[1] != null -> {
                val key = m.groups[1]!!.value
                withStyle(SpanStyle(color = keyColor, fontWeight = FontWeight.SemiBold)) { append(key) }
                append(m.value.removePrefix(key))
            }
            m.groups[2] != null -> {
                withStyle(SpanStyle(color = stringColor)) { append(m.value) }
            }
            else -> {
                withStyle(SpanStyle(color = numberColor)) { append(m.value) }
            }
        }
        cursor = m.range.last + 1
    }
    if (cursor < pretty.length) append(pretty.substring(cursor))
}

private fun renderSimpleMarkdown(md: String): AnnotatedString = buildAnnotatedString {
    val lines = md.lines()
    for ((idx, rawLine) in lines.withIndex()) {
        val trimmed = rawLine.trimStart()
        when {
            trimmed.startsWith("### ") -> {
                withStyle(SpanStyle(fontWeight = FontWeight.Bold, fontStyle = FontStyle.Normal)) {
                    append(trimmed.removePrefix("### "))
                }
            }
            trimmed.startsWith("## ") -> {
                withStyle(SpanStyle(fontWeight = FontWeight.Bold)) {
                    append(trimmed.removePrefix("## "))
                }
            }
            trimmed.startsWith("# ") -> {
                withStyle(SpanStyle(fontWeight = FontWeight.ExtraBold)) {
                    append(trimmed.removePrefix("# "))
                }
            }
            trimmed.startsWith("- ") || trimmed.startsWith("* ") -> {
                append("• ")
                appendInlineMarkdown(trimmed.drop(2))
            }
            else -> appendInlineMarkdown(rawLine)
        }
        if (idx < lines.lastIndex) append('\n')
    }
}

private fun AnnotatedString.Builder.appendInlineMarkdown(line: String) {
    var cursor = 0
    for (m in INLINE_MARKDOWN_REGEX.findAll(line)) {
        if (m.range.first > cursor) append(line.substring(cursor, m.range.first))
        val tok = m.value
        if (tok.startsWith("**") && tok.endsWith("**") && tok.length >= 4) {
            withStyle(SpanStyle(fontWeight = FontWeight.Bold)) { append(tok.substring(2, tok.length - 2)) }
        } else if (tok.startsWith("`") && tok.endsWith("`") && tok.length >= 2) {
            withStyle(SpanStyle(fontFamily = FontFamily.Monospace)) { append(tok.substring(1, tok.length - 1)) }
        } else {
            append(tok)
        }
        cursor = m.range.last + 1
    }
    if (cursor < line.length) append(line.substring(cursor))
}

private fun splitMarkdownParagraphs(md: String): List<String> {
    val lines = md.lines()
    val chunks = ArrayList<String>()
    val current = ArrayList<String>()
    for (line in lines) {
        if (line.isBlank()) {
            if (current.isNotEmpty()) {
                chunks += current.joinToString("\n")
                current.clear()
            }
        } else {
            current += line
            if (current.size >= 16) {
                chunks += current.joinToString("\n")
                current.clear()
            }
        }
    }
    if (current.isNotEmpty()) chunks += current.joinToString("\n")
    return chunks.ifEmpty { listOf("") }
}

private fun applyQueryHighlight(
    source: AnnotatedString,
    query: String,
    highlightColor: Color,
): AnnotatedString {
    if (query.isBlank() || source.isEmpty()) return source
    val lower = source.text.lowercase()
    val needle = query.lowercase()
    var idx = lower.indexOf(needle)
    if (idx < 0) return source
    val builder = AnnotatedString.Builder(source)
    while (idx >= 0) {
        builder.addStyle(
            style = SpanStyle(background = highlightColor, fontWeight = FontWeight.Bold),
            start = idx,
            end = (idx + needle.length).coerceAtMost(source.length),
        )
        idx = lower.indexOf(needle, startIndex = idx + needle.length.coerceAtLeast(1))
    }
    return builder.toAnnotatedString()
}
