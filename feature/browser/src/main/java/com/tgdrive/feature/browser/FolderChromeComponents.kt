package com.tgdrive.feature.browser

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
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.CreateNewFolder
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.DriveFileMove
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.FolderZip
import androidx.compose.material.icons.filled.LockOpen
import androidx.compose.material.icons.filled.MoreHoriz
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.OfflinePin
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Star
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import coil.request.CachePolicy
import coil.request.ImageRequest
import coil.size.Size
import com.tgdrive.core.datastore.FileFilter
import com.tgdrive.core.download.EncryptedThumbRequest
import com.tgdrive.designsystem.components.TgGlass
import com.tgdrive.designsystem.editorial.EditorialPillChip
import com.tgdrive.designsystem.theme.TgShapes
import com.tgdrive.designsystem.theme.TgTypography
import java.io.File

@Composable
internal fun FilterChipsRow(
    current: FileFilter,
    onPick: (FileFilter) -> Unit,
) {
    LazyRow(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        contentPadding = PaddingValues(vertical = 4.dp),
    ) {
        items(FileFilter.entries, key = { it.name }) { filter ->
            EditorialPillChip(
                selected = current == filter,
                onClick = { onPick(filter) },
                label = stringResource(
                    when (filter) {
                        FileFilter.ALL -> R.string.browser_filter_all
                        FileFilter.IMAGES -> R.string.browser_filter_images
                        FileFilter.VIDEOS -> R.string.browser_filter_videos
                        FileFilter.AUDIO -> R.string.browser_filter_audio
                        FileFilter.DOCUMENTS -> R.string.browser_filter_docs
                        FileFilter.ARCHIVES -> R.string.browser_filter_archives
                    },
                ),
            )
        }
    }
}

@Composable
internal fun VirtualBreadcrumbBar(
    virtualPath: String,
    onNavigate: (String) -> Unit,
    onRefresh: () -> Unit = {},
    onExportCurrent: (() -> Unit)? = null,
    onRenameCurrent: (() -> Unit)? = null,
    onDeleteCurrent: (() -> Unit)? = null,
) {
    val segments = virtualPath.split('/').filter { it.isNotEmpty() }
    var menuOpen by remember { mutableStateOf(false) }
    val scrollState = rememberScrollState()
    LaunchedEffect(virtualPath) {
        scrollState.animateScrollTo(scrollState.maxValue)
    }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 16.dp, end = 8.dp, top = 4.dp, bottom = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Row(
            modifier = Modifier
                .weight(1f)
                .horizontalScroll(scrollState),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Surface(
                shape = TgShapes.Pill,
                color = TgGlass.surfaceColor,
                border = BorderStroke(1.dp, TgGlass.borderBrush),
                modifier = Modifier
                    .heightIn(min = 36.dp)
                    .clip(TgShapes.Pill)
                    .clickable { onNavigate("") },
            ) {
                Box(
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = stringResource(R.string.browser_root_folder),
                        style = TgTypography.Display.labelMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                    )
                }
            }
            var cumulative = ""
            for ((idx, seg) in segments.withIndex()) {
                cumulative = if (cumulative.isEmpty()) seg else "$cumulative/$seg"
                val targetPath = cumulative
                val isLast = idx == segments.lastIndex
                Icon(
                    Icons.Filled.ChevronRight,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(16.dp),
                )
                Surface(
                    shape = TgShapes.Pill,
                    color = if (isLast) {
                        MaterialTheme.colorScheme.primary.copy(alpha = 0.16f)
                    } else {
                        TgGlass.surfaceColor
                    },
                    border = if (isLast) {
                        BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.55f))
                    } else {
                        BorderStroke(1.dp, TgGlass.borderBrush)
                    },
                    modifier = Modifier
                        .heightIn(min = 36.dp)
                        .clip(TgShapes.Pill)
                        .clickable(enabled = !isLast) { onNavigate(targetPath) },
                ) {
                    Box(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = seg,
                            style = TgTypography.Display.labelMedium,
                            fontWeight = if (isLast) FontWeight.Bold else FontWeight.Medium,
                            color = if (isLast) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
        }
        Box {
            IconButton(
                onClick = { menuOpen = true },
                modifier = Modifier.size(48.dp),
            ) {
                Icon(
                    Icons.Filled.MoreVert,
                    contentDescription = stringResource(R.string.browser_action_more),
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(20.dp),
                )
            }
            DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                DropdownMenuItem(
                    text = { Text(stringResource(R.string.browser_action_refresh)) },
                    leadingIcon = { Icon(Icons.Filled.Refresh, contentDescription = null) },
                    onClick = {
                        menuOpen = false
                        onRefresh()
                    },
                )
                if (onExportCurrent != null) {
                    DropdownMenuItem(
                        text = { Text(stringResource(R.string.browser_export_subfolder_action)) },
                        leadingIcon = { Icon(Icons.Filled.Download, contentDescription = null) },
                        onClick = {
                            menuOpen = false
                            onExportCurrent()
                        },
                    )
                }
                if (onRenameCurrent != null) {
                    DropdownMenuItem(
                        text = { Text(stringResource(R.string.browser_subfolder_rename)) },
                        leadingIcon = { Icon(Icons.Filled.CreateNewFolder, contentDescription = null) },
                        onClick = {
                            menuOpen = false
                            onRenameCurrent()
                        },
                    )
                }
                if (onDeleteCurrent != null) {
                    DropdownMenuItem(
                        text = {
                            Text(
                                text = stringResource(R.string.browser_subfolder_delete),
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
                            menuOpen = false
                            onDeleteCurrent()
                        },
                    )
                }
            }
        }
    }
}

@Composable
internal fun SubfolderCoverTile(
    thumb: SubfolderThumbItem,
    encryptedPreviewFingerprint: String?,
    thumbRefreshNonce: Int,
    thumbVersion: Int = 0,
    onRetryThumb: (SubfolderThumbItem) -> Unit = {},
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    var loadFailed by remember(
        thumb,
        encryptedPreviewFingerprint,
        thumbRefreshNonce,
        thumbVersion,
    ) { mutableStateOf(false) }
    val model = remember(
        thumb,
        encryptedPreviewFingerprint,
        thumbRefreshNonce,
        thumbVersion,
        loadFailed,
        context,
    ) {
        if (loadFailed) {
            null
        } else if (thumb.isEncrypted) {
            if (encryptedPreviewFingerprint != null) {
                val req = EncryptedThumbRequest(
                    chatId = thumb.chatId,
                    messageId = thumb.messageId,
                    localPath = thumb.localPath,
                    passphraseFingerprint = encryptedPreviewFingerprint,
                    retryVersion = thumbRefreshNonce + thumbVersion,
                )
                ImageRequest.Builder(context)
                    .data(req)
                    .size(Size(120, 120))
                    .diskCachePolicy(CachePolicy.DISABLED)
                    .crossfade(false)
                    .build()
            } else {
                null
            }
        } else {
            thumb.localPath?.takeIf { it.isNotBlank() }?.let { path ->
                ImageRequest.Builder(context)
                    .data(File(path))
                    .size(Size(120, 120))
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
    if (model != null) {
        AsyncImage(
            model = model,
            contentDescription = null,
            contentScale = ContentScale.Crop,
            onError = {
                loadFailed = true
                onRetryThumb(thumb)
            },
            modifier = modifier,
        )
    } else {
        Box(
            modifier = modifier.background(MaterialTheme.colorScheme.surfaceContainerHighest),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                Icons.Filled.Folder,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(14.dp),
            )
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun VirtualSubfoldersRow(
    currentVirtualPath: String,
    subfolders: List<Pair<String, Int>>,
    thumbItemsByFolder: Map<String, List<SubfolderThumbItem>> = emptyMap(),
    encryptedPreviewFingerprint: String? = null,
    thumbRefreshNonce: Int = 0,
    thumbReadyVersions: Map<Long, Int> = emptyMap(),
    onOpenSubfolder: (String) -> Unit,
    onExportSubfolder: ((String) -> Unit)? = null,
    onRenameSubfolder: ((String) -> Unit)? = null,
    onDeleteSubfolder: ((String) -> Unit)? = null,
    onRetryThumb: (SubfolderThumbItem) -> Unit = {},
) {
    LazyRow(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        items(subfolders, key = { it.first }, contentType = { "virtual_subfolder_chip" }) { (name, count) ->
            val target = if (currentVirtualPath.isEmpty()) name else "$currentVirtualPath/$name"
            val thumbItems = thumbItemsByFolder[name].orEmpty()
            var menuOpen by remember { mutableStateOf(false) }
            Surface(
                shape = TgShapes.Large,
                color = MaterialTheme.colorScheme.surfaceContainer,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
            ) {
                Row(
                    modifier = Modifier
                        .heightIn(min = 48.dp)
                        .clip(TgShapes.Large)
                        .combinedClickable(
                            onClick = { onOpenSubfolder(target) },
                            onLongClick = { menuOpen = true },
                        )
                        .padding(start = 10.dp, end = 4.dp, top = 6.dp, bottom = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    if (thumbItems.size >= 2) {
                        Column(
                            modifier = Modifier
                                .size(36.dp)
                                .clip(TgShapes.Medium)
                                .background(MaterialTheme.colorScheme.surfaceContainerLow),
                            verticalArrangement = Arrangement.spacedBy(1.dp),
                        ) {
                            Row(
                                modifier = Modifier.weight(1f).fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(1.dp),
                            ) {
                                thumbItems.getOrNull(0)?.let { item ->
                                    SubfolderCoverTile(
                                        thumb = item,
                                        encryptedPreviewFingerprint = encryptedPreviewFingerprint,
                                        thumbRefreshNonce = thumbRefreshNonce,
                                        thumbVersion = thumbReadyVersions[item.messageId] ?: 0,
                                        onRetryThumb = onRetryThumb,
                                        modifier = Modifier.weight(1f).fillMaxSize(),
                                    )
                                }
                                thumbItems.getOrNull(1)?.let { item ->
                                    SubfolderCoverTile(
                                        thumb = item,
                                        encryptedPreviewFingerprint = encryptedPreviewFingerprint,
                                        thumbRefreshNonce = thumbRefreshNonce,
                                        thumbVersion = thumbReadyVersions[item.messageId] ?: 0,
                                        onRetryThumb = onRetryThumb,
                                        modifier = Modifier.weight(1f).fillMaxSize(),
                                    )
                                }
                            }
                            if (thumbItems.size > 2) {
                                Row(
                                    modifier = Modifier.weight(1f).fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(1.dp),
                                ) {
                                    thumbItems.getOrNull(2)?.let { item ->
                                        SubfolderCoverTile(
                                            thumb = item,
                                            encryptedPreviewFingerprint = encryptedPreviewFingerprint,
                                            thumbRefreshNonce = thumbRefreshNonce,
                                            thumbVersion = thumbReadyVersions[item.messageId] ?: 0,
                                            onRetryThumb = onRetryThumb,
                                            modifier = Modifier.weight(1f).fillMaxSize(),
                                        )
                                    }
                                    thumbItems.getOrNull(3)?.let { item ->
                                        SubfolderCoverTile(
                                            thumb = item,
                                            encryptedPreviewFingerprint = encryptedPreviewFingerprint,
                                            thumbRefreshNonce = thumbRefreshNonce,
                                            thumbVersion = thumbReadyVersions[item.messageId] ?: 0,
                                            onRetryThumb = onRetryThumb,
                                            modifier = Modifier.weight(1f).fillMaxSize(),
                                        )
                                    }
                                }
                            }
                        }
                    } else if (thumbItems.size == 1) {
                        val only = thumbItems[0]
                        SubfolderCoverTile(
                            thumb = only,
                            encryptedPreviewFingerprint = encryptedPreviewFingerprint,
                            thumbRefreshNonce = thumbRefreshNonce,
                            thumbVersion = thumbReadyVersions[only.messageId] ?: 0,
                            onRetryThumb = onRetryThumb,
                            modifier = Modifier
                                .size(36.dp)
                                .clip(TgShapes.Medium),
                        )
                    } else {
                        Icon(
                            Icons.Filled.Folder,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(20.dp),
                        )
                    }
                    Column {
                        Text(
                            text = name,
                            style = TgTypography.Display.bodySmall,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            text = stringResource(R.string.browser_subfolder_items, count),
                            style = TgTypography.Mono.copy(fontSize = TgTypography.Caption.fontSize),
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    if (onExportSubfolder != null || onRenameSubfolder != null || onDeleteSubfolder != null) {
                    IconButton(
                        onClick = { menuOpen = true },
                        modifier = Modifier.size(48.dp),
                    ) {
                        Icon(
                            Icons.Filled.MoreVert,
                            contentDescription = stringResource(R.string.browser_action_more),
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(18.dp),
                        )
                    }
                    DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                        if (onExportSubfolder != null) {
                            DropdownMenuItem(
                                text = { Text(stringResource(R.string.browser_export_subfolder_action)) },
                                leadingIcon = { Icon(Icons.Filled.Download, contentDescription = null) },
                                onClick = {
                                    menuOpen = false
                                    onExportSubfolder(target)
                                },
                            )
                        }
                        if (onRenameSubfolder != null) {
                            DropdownMenuItem(
                                text = { Text(stringResource(R.string.browser_subfolder_rename)) },
                                leadingIcon = { Icon(Icons.Filled.CreateNewFolder, contentDescription = null) },
                                onClick = {
                                    menuOpen = false
                                    onRenameSubfolder(target)
                                },
                            )
                        }
                        if (onDeleteSubfolder != null) {
                            DropdownMenuItem(
                                text = {
                                    Text(
                                        text = stringResource(R.string.browser_subfolder_delete),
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
                                    menuOpen = false
                                    onDeleteSubfolder(target)
                                },
                            )
                        }
                    }
                }
            }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun FolderMultiSelectBottomBar(
    hasSelectedEncrypted: Boolean,
    onDownload: () -> Unit,
    onSaveToFolder: (() -> Unit)? = null,
    onDecrypt: () -> Unit = {},
    onStar: (() -> Unit)? = null,
    onPinOffline: (() -> Unit)? = null,
    onExportZip: (() -> Unit)? = null,
    onMove: (() -> Unit)? = null,
    onDelete: (() -> Unit)? = null,
) {
    var showMoreSheet by remember { mutableStateOf(false) }
    val hasMoreActions = onStar != null ||
        onPinOffline != null ||
        onSaveToFolder != null ||
        hasSelectedEncrypted ||
        onExportZip != null

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .navigationBarsPadding()
            .padding(horizontal = 16.dp, vertical = 10.dp),
    ) {
        Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = TgShapes.Pill,
            color = TgGlass.elevatedSurfaceColor,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.45f)),
            shadowElevation = 12.dp,
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 60.dp)
                    .padding(horizontal = 8.dp, vertical = 6.dp),
                horizontalArrangement = Arrangement.SpaceEvenly,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                MultiSelectBarAction(
                    icon = Icons.Filled.Download,
                    label = stringResource(R.string.browser_action_download),
                    tint = MaterialTheme.colorScheme.tertiary,
                    modifier = Modifier.weight(1f),
                    onClick = onDownload,
                )
                if (onMove != null) {
                    MultiSelectBarAction(
                        icon = Icons.Filled.DriveFileMove,
                        label = stringResource(R.string.browser_action_move),
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.weight(1f),
                        onClick = onMove,
                    )
                }
                if (onDelete != null) {
                    MultiSelectBarAction(
                        icon = Icons.Filled.Delete,
                        label = stringResource(R.string.browser_action_delete),
                        tint = MaterialTheme.colorScheme.error,
                        modifier = Modifier.weight(1f),
                        onClick = onDelete,
                    )
                }
                if (hasMoreActions) {
                    MultiSelectBarAction(
                        icon = Icons.Filled.MoreHoriz,
                        label = stringResource(R.string.browser_more),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.weight(1f),
                        onClick = { showMoreSheet = true },
                    )
                }
            }
        }
    }

    if (showMoreSheet) {
        val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
        ModalBottomSheet(
            onDismissRequest = { showMoreSheet = false },
            sheetState = sheetState,
            shape = TgShapes.BottomSheet,
            containerColor = MaterialTheme.colorScheme.surfaceContainer,
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .navigationBarsPadding()
                    .padding(horizontal = 20.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    text = stringResource(R.string.browser_more_actions_title),
                    style = TgTypography.Display.titleMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.padding(bottom = 4.dp),
                )
                if (onStar != null) {
                    MultiSelectSheetRow(
                        icon = Icons.Filled.Star,
                        label = stringResource(R.string.browser_action_star_short),
                        tint = MaterialTheme.colorScheme.primary,
                        onClick = {
                            showMoreSheet = false
                            onStar()
                        },
                    )
                }
                if (onPinOffline != null) {
                    MultiSelectSheetRow(
                        icon = Icons.Filled.OfflinePin,
                        label = stringResource(R.string.browser_action_pin_short),
                        tint = MaterialTheme.colorScheme.secondary,
                        onClick = {
                            showMoreSheet = false
                            onPinOffline()
                        },
                    )
                }
                if (onSaveToFolder != null) {
                    MultiSelectSheetRow(
                        icon = if (hasSelectedEncrypted) Icons.Filled.LockOpen else Icons.Filled.Download,
                        label = stringResource(
                            if (hasSelectedEncrypted) {
                                R.string.browser_export_decrypt_save_selected
                            } else {
                                R.string.browser_export_save_selected
                            },
                        ),
                        tint = MaterialTheme.colorScheme.primary,
                        onClick = {
                            showMoreSheet = false
                            onSaveToFolder()
                        },
                    )
                } else if (hasSelectedEncrypted) {
                    MultiSelectSheetRow(
                        icon = Icons.Filled.LockOpen,
                        label = stringResource(R.string.browser_action_decrypt_short),
                        tint = MaterialTheme.colorScheme.primary,
                        onClick = {
                            showMoreSheet = false
                            onDecrypt()
                        },
                    )
                }
                if (onExportZip != null) {
                    MultiSelectSheetRow(
                        icon = Icons.Filled.FolderZip,
                        label = stringResource(R.string.browser_action_zip_short),
                        tint = MaterialTheme.colorScheme.secondary,
                        onClick = {
                            showMoreSheet = false
                            onExportZip()
                        },
                    )
                }
            }
        }
    }
}

@Composable
private fun MultiSelectSheetRow(
    icon: ImageVector,
    label: String,
    tint: Color,
    onClick: () -> Unit,
) {
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 52.dp)
            .clip(TgShapes.Large)
            .clickable(onClick = onClick),
        shape = TgShapes.Large,
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(icon, contentDescription = null, tint = tint, modifier = Modifier.size(20.dp))
            Spacer(Modifier.width(12.dp))
            Text(
                text = label,
                style = TgTypography.Display.bodyMedium,
                color = MaterialTheme.colorScheme.onSurface,
                fontWeight = FontWeight.SemiBold,
            )
        }
    }
}

@Composable
internal fun MultiSelectBarAction(
    icon: ImageVector,
    label: String,
    tint: Color,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
        modifier = modifier
            .heightIn(min = 56.dp)
            .clip(TgShapes.Large)
            .clickable(onClick = onClick)
            .padding(horizontal = 4.dp, vertical = 6.dp),
    ) {
        Icon(
            imageVector = icon,
            contentDescription = label,
            tint = tint,
            modifier = Modifier.size(20.dp),
        )
        Text(
            text = label,
            style = TgTypography.Caption,
            fontWeight = FontWeight.Medium,
            color = MaterialTheme.colorScheme.onSurface,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(top = 2.dp),
        )
    }
}
