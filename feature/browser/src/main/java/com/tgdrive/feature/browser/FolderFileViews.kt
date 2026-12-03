package com.tgdrive.feature.browser

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.FolderZip
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.InsertDriveFile
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.OfflinePin
import androidx.compose.material.icons.filled.PictureAsPdf
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.VideoFile
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import coil.memory.MemoryCache
import coil.request.CachePolicy
import coil.request.ImageRequest
import coil.size.Size
import com.tgdrive.core.common.FileBucket
import com.tgdrive.core.common.classifyFile
import com.tgdrive.core.common.toHumanSize
import com.tgdrive.core.common.toLocalShort
import com.tgdrive.core.db.entity.FileCacheEntity
import com.tgdrive.core.download.EncryptedThumbRequest
import com.tgdrive.core.security.BackupCrypto
import com.tgdrive.designsystem.theme.TgTypography
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filter
import java.io.File

internal val PART_ZIP_REGEX = Regex("_part(\\d+)\\.zip$", RegexOption.IGNORE_CASE)

@Composable
internal fun FileGrid(
    items: List<FileCacheEntity>,
    encryptedPreviewFingerprint: String? = null,
    thumbRefreshNonce: Int = 0,
    thumbReadyVersions: Map<Long, Int> = emptyMap(),
    selectedIds: Set<Long>,
    onRequestThumbnail: (FileCacheEntity, Boolean) -> Unit = { _, _ -> },
    onClick: (Long) -> Unit,
    onLongClick: (Long) -> Unit,
    onMoreClick: ((Long) -> Unit)? = null,
    onLoadMore: () -> Unit = {},
    isLoadingMore: Boolean = false,
) {
    val gridState = rememberLazyGridState()

    LaunchedEffect(gridState, items.size, isLoadingMore) {
        snapshotFlow {
            val total = gridState.layoutInfo.totalItemsCount
            val last = gridState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0
            total > 0 && last >= total - 4
        }
            .distinctUntilChanged()
            .filter { it }
            .collect {
                if (!isLoadingMore) onLoadMore()
            }
    }

    LazyVerticalGrid(
        state = gridState,
        modifier = Modifier.fillMaxSize(),
        columns = GridCells.Adaptive(minSize = 156.dp),
        contentPadding = PaddingValues(start = 12.dp, end = 12.dp, top = 12.dp, bottom = 96.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        items(items, key = { it.messageId }, contentType = { "file_grid_cell" }) { item ->
            FileGridCell(
                item = item,
                encryptedPreviewFingerprint = encryptedPreviewFingerprint,
                thumbRefreshNonce = thumbRefreshNonce,
                thumbVersion = thumbReadyVersions[item.messageId] ?: 0,
                isSelected = item.messageId in selectedIds,
                onRequestThumbnail = { force -> onRequestThumbnail(item, force) },
                onClick = { onClick(item.messageId) },
                onLongClick = { onLongClick(item.messageId) },
                onMoreClick = onMoreClick?.let { { it(item.messageId) } },
            )
        }
        if (isLoadingMore) {
            item(span = { GridItemSpan(maxLineSpan) }, contentType = "loading_footer") {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(16.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    CircularProgressIndicator(
                        color = MaterialTheme.colorScheme.tertiary,
                        strokeWidth = 2.dp,
                        modifier = Modifier.size(24.dp),
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun FileGridCell(
    item: FileCacheEntity,
    encryptedPreviewFingerprint: String? = null,
    thumbRefreshNonce: Int = 0,
    thumbVersion: Int = 0,
    isSelected: Boolean,
    onRequestThumbnail: (Boolean) -> Unit = {},
    onClick: () -> Unit,
    onLongClick: () -> Unit,
    onMoreClick: (() -> Unit)? = null,
) {
    val context = LocalContext.current
    val tint = tintFor(item.mimeType, item.fileName)
    val isEnc = remember(item) {
        item.isEncryptedVault ||
            BackupCrypto.isEncryptedFileName(item.fileName) ||
            item.thumbnailPath?.endsWith(".tgethumb", ignoreCase = true) == true
    }
    val needsInitialThumb = remember(item.thumbnailPath, isEnc, encryptedPreviewFingerprint) {
        val p = item.thumbnailPath
        if (isEnc) {
            encryptedPreviewFingerprint != null &&
                (p.isNullOrBlank() || !p.endsWith(".tgethumb", ignoreCase = true))
        } else {
            p.isNullOrBlank() || p.contains("/minithumbs/")
        }
    }
    LaunchedEffect(
        item.chatId,
        item.messageId,
        item.thumbnailPath,
        encryptedPreviewFingerprint,
        thumbRefreshNonce,
        needsInitialThumb,
    ) {
        if (needsInitialThumb || (thumbRefreshNonce > 0 && (!isEnc || encryptedPreviewFingerprint != null))) {
            onRequestThumbnail(thumbRefreshNonce > 0 && isEnc)
        }
    }
    var loadFailed by remember(
        item.chatId,
        item.messageId,
        item.thumbnailPath,
        encryptedPreviewFingerprint,
        thumbRefreshNonce,
        thumbVersion,
    ) { mutableStateOf(false) }
    var lastGoodMemoryKey by remember(item.chatId, item.messageId) {
        mutableStateOf<MemoryCache.Key?>(null)
    }
    val encThumbRequest =
        remember(
            item.chatId,
            item.messageId,
            item.thumbnailPath,
            isEnc,
            encryptedPreviewFingerprint,
            thumbRefreshNonce,
            thumbVersion,
            context,
        ) {
            if (isEnc && encryptedPreviewFingerprint != null) {
                val data = EncryptedThumbRequest(
                    chatId = item.chatId,
                    messageId = item.messageId,
                    localPath = item.thumbnailPath,
                    passphraseFingerprint = encryptedPreviewFingerprint,
                    retryVersion = thumbRefreshNonce + thumbVersion,
                    remoteId = item.remoteId,
                    fileName = item.fileName,
                    fileSize = item.fileSize,
                )
                ImageRequest.Builder(context)
                    .data(data)
                    .size(Size(360, 360))
                    .diskCachePolicy(CachePolicy.DISABLED)
                    .crossfade(false)
                    .build()
            } else {
                null
            }
        }
    val thumbRequest = remember(item.thumbnailPath, isEnc, thumbVersion, lastGoodMemoryKey, context) {
        if (isEnc) {
            null
        } else {
            item.thumbnailPath
                ?.takeIf { it.isNotBlank() && !it.endsWith(".tgethumb", ignoreCase = true) }
                ?.let { path ->
                    ImageRequest.Builder(context)
                        .data(File(path))
                        .size(Size(360, 360))
                        .diskCachePolicy(CachePolicy.DISABLED)
                        .apply {
                            if (thumbVersion > 0) {
                                memoryCacheKey("$path#v$thumbVersion")
                            }
                            lastGoodMemoryKey?.let { placeholderMemoryCacheKey(it) }
                        }
                        .crossfade(false)
                        .build()
                }
        }
    }
    val hasImage = !loadFailed && (encThumbRequest != null || thumbRequest != null)
    val partBadge = remember(item.fileName) {
        PART_ZIP_REGEX.find(item.fileName)?.groupValues?.getOrNull(1)?.let { "P$it" }
    }
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(20.dp))
            .background(
                if (isSelected) {
                    MaterialTheme.colorScheme.primaryContainer
                } else {
                    MaterialTheme.colorScheme.surfaceContainer
                },
            )
            .then(
                if (isSelected) {
                    Modifier.border(2.dp, MaterialTheme.colorScheme.primary, RoundedCornerShape(20.dp))
                } else {
                    Modifier
                },
            )
            .semantics { selected = isSelected }
            .combinedClickable(onClick = onClick, onLongClick = onLongClick)
            .padding(10.dp),
    ) {
        Column {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .aspectRatio(1.15f)
                    .clip(RoundedCornerShape(14.dp))
                    .background(MaterialTheme.colorScheme.surfaceContainerLow),
                contentAlignment = Alignment.Center,
            ) {
                val model: Any? = if (loadFailed) null else (encThumbRequest ?: thumbRequest)
                if (model != null) {
                    AsyncImage(
                        model = model,
                        contentDescription = item.fileName,
                        contentScale = ContentScale.Crop,
                        onSuccess = { res -> lastGoodMemoryKey = res.result.memoryCacheKey },
                        onError = {
                            loadFailed = true
                            onRequestThumbnail(true)
                        },
                        modifier = Modifier.fillMaxSize(),
                    )
                } else {
                    Box(
                        modifier = Modifier
                            .size(48.dp)
                            .clip(RoundedCornerShape(12.dp))
                            .background(tint.copy(alpha = 0.15f)),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            imageVector = iconFor(item.mimeType, item.fileName),
                            contentDescription = null,
                            tint = tint,
                            modifier = Modifier.size(24.dp),
                        )
                    }
                }
                if (item.isStarred) {
                    Box(
                        modifier = Modifier
                            .align(Alignment.TopStart)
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
                            modifier = Modifier.size(14.dp),
                        )
                    }
                }
                if (item.isPinnedOffline) {
                    Box(
                        modifier = Modifier
                            .align(Alignment.BottomStart)
                            .padding(6.dp)
                            .size(22.dp)
                            .clip(CircleShape)
                            .background(Color.Black.copy(alpha = 0.6f)),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            Icons.Filled.OfflinePin,
                            contentDescription = stringResource(R.string.details_pin_offline),
                            tint = MaterialTheme.colorScheme.tertiary,
                            modifier = Modifier.size(14.dp),
                        )
                    }
                } else if (item.isEncryptedVault || BackupCrypto.isEncryptedFileName(item.fileName)) {
                    Box(
                        modifier = Modifier
                            .align(Alignment.BottomStart)
                            .padding(6.dp)
                            .size(22.dp)
                            .clip(CircleShape)
                            .background(Color.Black.copy(alpha = 0.6f)),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            Icons.Filled.Lock,
                            contentDescription = stringResource(R.string.browser_encrypted_badge),
                            tint = MaterialTheme.colorScheme.tertiary,
                            modifier = Modifier.size(13.dp),
                        )
                    }
                }
                if (partBadge != null) {
                    Text(
                        text = partBadge,
                        fontSize = 10.sp,
                        fontWeight = FontWeight.Bold,
                        color = Color.White,
                        modifier = Modifier
                            .align(Alignment.BottomEnd)
                            .padding(6.dp)
                            .clip(RoundedCornerShape(6.dp))
                            .background(Color.Black.copy(alpha = 0.65f))
                            .padding(horizontal = 6.dp, vertical = 2.dp),
                    )
                }
                if (isSelected) {
                    Icon(
                        Icons.Filled.CheckCircle,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier
                            .align(Alignment.TopEnd)
                            .padding(6.dp)
                            .size(22.dp),
                    )
                } else if (onMoreClick != null) {
                    IconButton(
                        onClick = onMoreClick,
                        modifier = Modifier
                            .align(Alignment.TopEnd)
                            .size(48.dp),
                    ) {
                        Box(
                            modifier = Modifier
                                .size(28.dp)
                                .clip(CircleShape)
                                .background(
                                    if (hasImage) Color.Black.copy(alpha = 0.50f) else Color.Transparent,
                                ),
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(
                                Icons.Filled.MoreVert,
                                contentDescription = stringResource(R.string.browser_more),
                                tint = if (hasImage) Color.White else MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(18.dp),
                            )
                        }
                    }
                }
            }
            Text(
                text = item.fileName,
                style = TgTypography.Display.bodySmall,
                color = MaterialTheme.colorScheme.onSurface,
                fontWeight = FontWeight.SemiBold,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(top = 8.dp),
            )
            Text(
                text = item.fileSize.toHumanSize(),
                style = TgTypography.Mono,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
internal fun FileList(
    items: List<FileCacheEntity>,
    encryptedPreviewFingerprint: String? = null,
    thumbRefreshNonce: Int = 0,
    thumbReadyVersions: Map<Long, Int> = emptyMap(),
    selectedIds: Set<Long>,
    onRequestThumbnail: (FileCacheEntity, Boolean) -> Unit = { _, _ -> },
    onClick: (Long) -> Unit,
    onLongClick: (Long) -> Unit,
    onMoreClick: ((Long) -> Unit)? = null,
    onLoadMore: () -> Unit = {},
    isLoadingMore: Boolean = false,
) {
    val listState = rememberLazyListState()

    LaunchedEffect(listState, items.size, isLoadingMore) {
        snapshotFlow {
            val total = listState.layoutInfo.totalItemsCount
            val last = listState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0
            total > 0 && last >= total - 5
        }
            .distinctUntilChanged()
            .filter { it }
            .collect {
                if (!isLoadingMore) onLoadMore()
            }
    }

    LazyColumn(
        state = listState,
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 12.dp, end = 12.dp, top = 12.dp, bottom = 96.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        items(items, key = { it.messageId }, contentType = { "file_list_row" }) { item ->
            FileListRow(
                item = item,
                encryptedPreviewFingerprint = encryptedPreviewFingerprint,
                thumbRefreshNonce = thumbRefreshNonce,
                thumbVersion = thumbReadyVersions[item.messageId] ?: 0,
                isSelected = item.messageId in selectedIds,
                onRequestThumbnail = { force -> onRequestThumbnail(item, force) },
                onClick = { onClick(item.messageId) },
                onLongClick = { onLongClick(item.messageId) },
                onMoreClick = onMoreClick?.let { { it(item.messageId) } },
            )
        }
        if (isLoadingMore) {
            item(contentType = "loading_footer") {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(16.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    CircularProgressIndicator(
                        color = MaterialTheme.colorScheme.tertiary,
                        strokeWidth = 2.dp,
                        modifier = Modifier.size(24.dp),
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun FileListRow(
    item: FileCacheEntity,
    encryptedPreviewFingerprint: String? = null,
    thumbRefreshNonce: Int = 0,
    thumbVersion: Int = 0,
    isSelected: Boolean,
    onRequestThumbnail: (Boolean) -> Unit = {},
    onClick: () -> Unit,
    onLongClick: () -> Unit,
    onMoreClick: (() -> Unit)? = null,
) {
    val context = LocalContext.current
    val tint = tintFor(item.mimeType, item.fileName)
    val isEnc = remember(item) {
        item.isEncryptedVault ||
            BackupCrypto.isEncryptedFileName(item.fileName) ||
            item.thumbnailPath?.endsWith(".tgethumb", ignoreCase = true) == true
    }
    val needsInitialThumb = remember(item.thumbnailPath, isEnc, encryptedPreviewFingerprint) {
        val p = item.thumbnailPath
        if (isEnc) {
            encryptedPreviewFingerprint != null &&
                (p.isNullOrBlank() || !p.endsWith(".tgethumb", ignoreCase = true))
        } else {
            p.isNullOrBlank() || p.contains("/minithumbs/")
        }
    }
    LaunchedEffect(
        item.chatId,
        item.messageId,
        item.thumbnailPath,
        encryptedPreviewFingerprint,
        thumbRefreshNonce,
        needsInitialThumb,
    ) {
        if (needsInitialThumb || (thumbRefreshNonce > 0 && (!isEnc || encryptedPreviewFingerprint != null))) {
            onRequestThumbnail(thumbRefreshNonce > 0 && isEnc)
        }
    }
    var loadFailed by remember(
        item.chatId,
        item.messageId,
        item.thumbnailPath,
        encryptedPreviewFingerprint,
        thumbRefreshNonce,
        thumbVersion,
    ) { mutableStateOf(false) }
    val encThumbRequest =
        remember(
            item.chatId,
            item.messageId,
            item.thumbnailPath,
            isEnc,
            encryptedPreviewFingerprint,
            thumbRefreshNonce,
            thumbVersion,
            context,
        ) {
            if (isEnc && encryptedPreviewFingerprint != null) {
                val data = EncryptedThumbRequest(
                    chatId = item.chatId,
                    messageId = item.messageId,
                    localPath = item.thumbnailPath,
                    passphraseFingerprint = encryptedPreviewFingerprint,
                    retryVersion = thumbRefreshNonce + thumbVersion,
                    remoteId = item.remoteId,
                    fileName = item.fileName,
                    fileSize = item.fileSize,
                )
                ImageRequest.Builder(context)
                    .data(data)
                    .size(Size(160, 160))
                    .diskCachePolicy(CachePolicy.DISABLED)
                    .crossfade(false)
                    .build()
            } else {
                null
            }
        }
    val thumbRequest = remember(item.thumbnailPath, isEnc, thumbVersion, context) {
        if (isEnc) {
            null
        } else {
            item.thumbnailPath
                ?.takeIf { it.isNotBlank() && !it.endsWith(".tgethumb", ignoreCase = true) }
                ?.let { path ->
                    ImageRequest.Builder(context)
                        .data(File(path))
                        .size(Size(160, 160))
                        .diskCachePolicy(CachePolicy.DISABLED)
                        .apply {
                            if (thumbVersion > 0) {
                                memoryCacheKey("$path#v$thumbVersion")
                            }
                        }
                        .crossfade(false)
                        .build()
                }
        }
    }
    val partBadge = remember(item.fileName) {
        PART_ZIP_REGEX.find(item.fileName)?.groupValues?.getOrNull(1)?.let { "P$it" }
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
            .semantics { selected = isSelected }
            .combinedClickable(onClick = onClick, onLongClick = onLongClick)
            .padding(start = 14.dp, end = 4.dp, top = 10.dp, bottom = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier
                .size(44.dp)
                .clip(RoundedCornerShape(12.dp))
                .background(tint.copy(alpha = 0.15f)),
            contentAlignment = Alignment.Center,
        ) {
            val rowThumbModel: Any? = if (loadFailed) null else (encThumbRequest ?: thumbRequest)
            if (isSelected) {
                Icon(
                    Icons.Filled.CheckCircle,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(24.dp),
                )
            } else if (rowThumbModel != null) {
                AsyncImage(
                    model = rowThumbModel,
                    contentDescription = item.fileName,
                    contentScale = ContentScale.Crop,
                    onError = {
                        loadFailed = true
                        onRequestThumbnail(true)
                    },
                    modifier = Modifier
                        .fillMaxSize()
                        .clip(RoundedCornerShape(12.dp)),
                )
            } else {
                Icon(
                    imageVector = iconFor(item.mimeType, item.fileName),
                    contentDescription = null,
                    tint = tint,
                    modifier = Modifier.size(22.dp),
                )
            }
        }
        Column(
            modifier = Modifier
                .weight(1f)
                .padding(horizontal = 12.dp),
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
                text = "${item.fileSize.toHumanSize()} · ${item.date.toLocalShort()}",
                style = TgTypography.Mono,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        if (partBadge != null) {
            Text(
                text = partBadge,
                fontSize = 10.sp,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.tertiary,
                modifier = Modifier
                    .padding(end = 6.dp)
                    .clip(RoundedCornerShape(6.dp))
                    .background(MaterialTheme.colorScheme.tertiary.copy(alpha = 0.15f))
                    .padding(horizontal = 6.dp, vertical = 2.dp),
            )
        }
        if (item.isEncryptedVault || BackupCrypto.isEncryptedFileName(item.fileName)) {
            Icon(
                Icons.Filled.Lock,
                contentDescription = stringResource(R.string.browser_encrypted_badge),
                tint = MaterialTheme.colorScheme.tertiary,
                modifier = Modifier
                    .padding(end = 4.dp)
                    .size(16.dp),
            )
        }
        if (item.isPinnedOffline) {
            Icon(
                Icons.Filled.OfflinePin,
                contentDescription = stringResource(R.string.details_pin_offline),
                tint = MaterialTheme.colorScheme.tertiary,
                modifier = Modifier
                    .padding(end = 4.dp)
                    .size(16.dp),
            )
        }
        if (item.isStarred) {
            Icon(
                Icons.Filled.Star,
                contentDescription = stringResource(R.string.browser_starred_badge),
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(16.dp),
            )
        }
        if (onMoreClick != null) {
            IconButton(onClick = onMoreClick) {
                Icon(
                    Icons.Filled.MoreVert,
                    contentDescription = stringResource(R.string.browser_more),
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(20.dp),
                )
            }
        }
    }
}

internal fun iconFor(mime: String?, fileName: String): ImageVector =
    when (classifyFile(mime, fileName)) {
        FileBucket.IMAGES -> Icons.Filled.Image
        FileBucket.VIDEOS -> Icons.Filled.VideoFile
        FileBucket.AUDIO -> Icons.Filled.MusicNote
        FileBucket.PDF -> Icons.Filled.PictureAsPdf
        FileBucket.ARCHIVES -> Icons.Filled.FolderZip
        else -> Icons.Filled.InsertDriveFile
    }

@Composable
internal fun tintFor(mime: String?, fileName: String): Color =
    when (classifyFile(mime, fileName)) {
        FileBucket.IMAGES -> MaterialTheme.colorScheme.secondary
        FileBucket.VIDEOS -> MaterialTheme.colorScheme.primary
        FileBucket.AUDIO -> MaterialTheme.colorScheme.tertiary
        FileBucket.PDF -> MaterialTheme.colorScheme.error
        FileBucket.ARCHIVES -> MaterialTheme.colorScheme.tertiary
        else -> MaterialTheme.colorScheme.onSurfaceVariant
    }
