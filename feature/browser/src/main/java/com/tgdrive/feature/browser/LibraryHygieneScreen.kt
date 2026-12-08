package com.tgdrive.feature.browser

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.BurstMode
import androidx.compose.material.icons.filled.CleaningServices
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.ImageNotSupported
import androidx.compose.material.icons.filled.PhoneAndroid
import androidx.compose.material.icons.filled.PhotoSizeSelectSmall
import androidx.compose.material.icons.filled.VideoFile
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import com.tgdrive.core.common.toHumanSize
import com.tgdrive.core.db.entity.FileCacheEntity
import com.tgdrive.designsystem.theme.TgShapes
import com.tgdrive.designsystem.theme.TgTypography
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

private const val HYGIENE_VISIBLE_CAP = 40

/**
 * Unified Library Hygiene sheet surfacing blurry/dark photos, burst shots, screenshots,
 * large videos, duplicate files, and device Free-Up-Space.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun LibraryHygieneSheet(
    media: List<FileCacheEntity>,
    onTrashItems: (List<FileCacheEntity>) -> Unit,
    onOpenFreeUpSpace: () -> Unit,
    onOpenSmartRules: () -> Unit = {},
    onScanSimilar: () -> Unit,
    onOpenMedia: (FileCacheEntity) -> Unit,
    onDismiss: () -> Unit,
) {
    val summary by produceState<HygieneSummary?>(initialValue = null, key1 = media) {
        value = withContext(Dispatchers.Default) { HygieneAnalyzer.analyze(media) }
    }
    var selectedKeys by remember(summary) { mutableStateOf<Set<Pair<Long, Long>>>(emptySet()) }
    var showTrashConfirm by remember { mutableStateOf(false) }
    val allByKey = remember(media) { media.associateBy { it.chatId to it.messageId } }
    val selectedBytes = selectedKeys.mapNotNull { allByKey[it]?.fileSize }.sum()

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        shape = TgShapes.BottomSheet,
        containerColor = MaterialTheme.colorScheme.surfaceContainer,
    ) {
        val currentSummary = summary
        if (currentSummary == null) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .navigationBarsPadding()
                    .padding(vertical = 48.dp),
                contentAlignment = Alignment.Center,
            ) {
                CircularProgressIndicator(color = MaterialTheme.colorScheme.primary)
            }
            return@ModalBottomSheet
        }

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(bottom = 16.dp),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 20.dp, end = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.weight(1f),
                ) {
                    Icon(
                        Icons.Filled.CleaningServices,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                    )
                    Spacer(Modifier.width(10.dp))
                    Column {
                        Text(
                            text = stringResource(R.string.hygiene_title),
                            style = TgTypography.Display.titleLarge,
                            fontWeight = FontWeight.Bold,
                        )
                        Text(
                            text = stringResource(
                                R.string.hygiene_reclaimable,
                                currentSummary.totalReclaimableBytes.toHumanSize(),
                            ),
                            style = TgTypography.Tabular,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
                IconButton(
                    onClick = onDismiss,
                    modifier = Modifier.size(48.dp),
                ) {
                    Icon(Icons.Filled.Close, contentDescription = stringResource(R.string.hygiene_close))
                }
            }

            LazyColumn(
                contentPadding = PaddingValues(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
                modifier = Modifier.weight(1f, fill = false),
            ) {
                item(key = "free_up_banner") {
                    Surface(
                        shape = TgShapes.XLarge,
                        color = MaterialTheme.colorScheme.surfaceContainerHigh,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(TgShapes.XLarge)
                            .clickable {
                                onDismiss()
                                onOpenFreeUpSpace()
                            },
                    ) {
                        Row(
                            modifier = Modifier.padding(14.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Icon(
                                Icons.Filled.PhoneAndroid,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                            )
                            Spacer(Modifier.width(12.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    stringResource(R.string.hygiene_free_up_title),
                                    fontWeight = FontWeight.SemiBold,
                                )
                                Text(
                                    stringResource(R.string.hygiene_free_up_desc),
                                    style = TgTypography.Caption,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                    }
                }

                item(key = "smart_rules_banner") {
                    Surface(
                        shape = TgShapes.XLarge,
                        color = MaterialTheme.colorScheme.surfaceContainerHigh,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(TgShapes.XLarge)
                            .clickable {
                                onDismiss()
                                onOpenSmartRules()
                            },
                    ) {
                        Row(
                            modifier = Modifier.padding(14.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Icon(
                                Icons.Filled.AutoAwesome,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                            )
                            Spacer(Modifier.width(12.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    stringResource(R.string.smart_rules_title),
                                    fontWeight = FontWeight.SemiBold,
                                )
                                Text(
                                    stringResource(R.string.smart_rules_inbox_desc),
                                    style = TgTypography.Caption,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                    }
                }

                item(key = "blurry") {
                    HygieneCategorySection(
                        title = stringResource(R.string.hygiene_blurry_section, currentSummary.blurryOrDark.size),
                        icon = Icons.Filled.ImageNotSupported,
                        items = currentSummary.blurryOrDark,
                        selectedKeys = selectedKeys,
                        onToggleSelect = { key ->
                            selectedKeys = if (key in selectedKeys) selectedKeys - key else selectedKeys + key
                        },
                        onSelectVisible = { visibleKeys, allSelected ->
                            selectedKeys = if (allSelected) {
                                selectedKeys - visibleKeys.toSet()
                            } else {
                                selectedKeys + visibleKeys
                            }
                        },
                        onOpenMedia = onOpenMedia,
                    )
                }

                item(key = "burst") {
                    HygieneCategorySection(
                        title = stringResource(R.string.hygiene_burst_section, currentSummary.burstExtras.size),
                        icon = Icons.Filled.BurstMode,
                        items = currentSummary.burstExtras,
                        selectedKeys = selectedKeys,
                        onToggleSelect = { key ->
                            selectedKeys = if (key in selectedKeys) selectedKeys - key else selectedKeys + key
                        },
                        onSelectVisible = { visibleKeys, allSelected ->
                            selectedKeys = if (allSelected) {
                                selectedKeys - visibleKeys.toSet()
                            } else {
                                selectedKeys + visibleKeys
                            }
                        },
                        onOpenMedia = onOpenMedia,
                    )
                }

                item(key = "duplicates") {
                    HygieneCategorySection(
                        title = stringResource(R.string.hygiene_duplicates_section, currentSummary.duplicates.size),
                        icon = Icons.Filled.ContentCopy,
                        items = currentSummary.duplicates,
                        selectedKeys = selectedKeys,
                        onToggleSelect = { key ->
                            selectedKeys = if (key in selectedKeys) selectedKeys - key else selectedKeys + key
                        },
                        onSelectVisible = { visibleKeys, allSelected ->
                            selectedKeys = if (allSelected) {
                                selectedKeys - visibleKeys.toSet()
                            } else {
                                selectedKeys + visibleKeys
                            }
                        },
                        onOpenMedia = onOpenMedia,
                    )
                }

                item(key = "screenshots") {
                    HygieneCategorySection(
                        title = stringResource(R.string.hygiene_screenshots_section, currentSummary.screenshots.size),
                        icon = Icons.Filled.PhotoSizeSelectSmall,
                        items = currentSummary.screenshots,
                        selectedKeys = selectedKeys,
                        onToggleSelect = { key ->
                            selectedKeys = if (key in selectedKeys) selectedKeys - key else selectedKeys + key
                        },
                        onSelectVisible = { visibleKeys, allSelected ->
                            selectedKeys = if (allSelected) {
                                selectedKeys - visibleKeys.toSet()
                            } else {
                                selectedKeys + visibleKeys
                            }
                        },
                        onOpenMedia = onOpenMedia,
                    )
                }

                item(key = "large_videos") {
                    HygieneCategorySection(
                        title = stringResource(R.string.hygiene_large_videos_section, currentSummary.largeVideos.size),
                        icon = Icons.Filled.VideoFile,
                        items = currentSummary.largeVideos,
                        selectedKeys = selectedKeys,
                        onToggleSelect = { key ->
                            selectedKeys = if (key in selectedKeys) selectedKeys - key else selectedKeys + key
                        },
                        onSelectVisible = { visibleKeys, allSelected ->
                            selectedKeys = if (allSelected) {
                                selectedKeys - visibleKeys.toSet()
                            } else {
                                selectedKeys + visibleKeys
                            }
                        },
                        onOpenMedia = onOpenMedia,
                    )
                }
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                TextButton(
                    onClick = {
                        onDismiss()
                        onScanSimilar()
                    },
                    modifier = Modifier.heightIn(min = 48.dp),
                ) {
                    Text(stringResource(R.string.hygiene_find_similar))
                }
                Button(
                    enabled = selectedKeys.isNotEmpty(),
                    onClick = { showTrashConfirm = true },
                    shape = TgShapes.Large,
                    modifier = Modifier.heightIn(min = 48.dp),
                ) {
                    Icon(Icons.Filled.DeleteOutline, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(
                        text = if (selectedKeys.isEmpty()) {
                            stringResource(R.string.hygiene_move_to_trash)
                        } else {
                            stringResource(
                                R.string.hygiene_trash_selected,
                                selectedKeys.size,
                                selectedBytes.toHumanSize(),
                            )
                        },
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }

    if (showTrashConfirm && selectedKeys.isNotEmpty()) {
        AlertDialog(
            onDismissRequest = { showTrashConfirm = false },
            shape = TgShapes.XXLarge,
            containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
            title = { Text(stringResource(R.string.hygiene_trash_confirm_title, selectedKeys.size)) },
            text = {
                Text(
                    stringResource(
                        R.string.hygiene_trash_confirm_body,
                        selectedKeys.size,
                        selectedBytes.toHumanSize(),
                    ),
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        val targets = selectedKeys.mapNotNull { allByKey[it] }
                        selectedKeys = emptySet()
                        showTrashConfirm = false
                        onTrashItems(targets)
                        onDismiss()
                    },
                    modifier = Modifier.heightIn(min = 48.dp),
                ) {
                    Text(
                        stringResource(R.string.hygiene_move_to_trash),
                        color = MaterialTheme.colorScheme.error,
                    )
                }
            },
            dismissButton = {
                TextButton(
                    onClick = { showTrashConfirm = false },
                    modifier = Modifier.heightIn(min = 48.dp),
                ) {
                    Text(stringResource(R.string.browser_cancel))
                }
            },
        )
    }
}

@Composable
private fun HygieneCategorySection(
    title: String,
    icon: ImageVector,
    items: List<FileCacheEntity>,
    selectedKeys: Set<Pair<Long, Long>>,
    onToggleSelect: (Pair<Long, Long>) -> Unit,
    onSelectVisible: (visibleKeys: List<Pair<Long, Long>>, allVisibleSelected: Boolean) -> Unit,
    onOpenMedia: (FileCacheEntity) -> Unit,
) {
    val visibleItems = remember(items) { items.take(HYGIENE_VISIBLE_CAP) }
    val visibleKeys = remember(visibleItems) { visibleItems.map { it.chatId to it.messageId } }
    val allVisibleSelected = visibleKeys.isNotEmpty() && visibleKeys.all { it in selectedKeys }

    Surface(
        shape = TgShapes.XLarge,
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(modifier = Modifier.padding(12.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f)) {
                    Icon(
                        icon,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(18.dp),
                    )
                    Spacer(Modifier.width(8.dp))
                    Text(
                        title,
                        style = TgTypography.Display.bodyMedium.copy(fontFeatureSettings = "tnum"),
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                if (visibleItems.isNotEmpty()) {
                    TextButton(
                        onClick = { onSelectVisible(visibleKeys, allVisibleSelected) },
                        modifier = Modifier.heightIn(min = 48.dp),
                    ) {
                        Text(
                            stringResource(
                                if (allVisibleSelected) {
                                    R.string.hygiene_deselect_visible
                                } else {
                                    R.string.hygiene_select_visible
                                },
                            ),
                        )
                    }
                }
            }
            if (visibleItems.isEmpty()) {
                Text(
                    text = stringResource(R.string.hygiene_none_found),
                    style = TgTypography.Caption,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 4.dp),
                )
            } else {
                LazyRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.padding(top = 8.dp),
                ) {
                    items(visibleItems, key = { "${it.chatId}_${it.messageId}" }) { item ->
                        val key = item.chatId to item.messageId
                        val checked = key in selectedKeys
                        val tf = remember(item.thumbnailPath) {
                            item.thumbnailPath?.let(::File)?.takeIf { it.isFile && it.length() > 0L }
                        }
                        Box(
                            modifier = Modifier
                                .size(76.dp)
                                .clip(TgShapes.Medium)
                                .background(MaterialTheme.colorScheme.surfaceContainer)
                                .border(
                                    width = if (checked) 2.dp else 1.dp,
                                    color = if (checked) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant,
                                    shape = TgShapes.Medium,
                                )
                                .clickable { onOpenMedia(item) },
                            contentAlignment = Alignment.Center,
                        ) {
                            if (tf != null) {
                                AsyncImage(
                                    model = tf,
                                    contentDescription = item.fileName,
                                    contentScale = ContentScale.Crop,
                                    modifier = Modifier.fillMaxSize(),
                                )
                            } else {
                                Text(
                                    text = item.fileSize.toHumanSize(),
                                    style = TgTypography.Caption,
                                )
                            }
                            Box(
                                modifier = Modifier
                                    .align(Alignment.TopEnd)
                                    .sizeIn(minWidth = 48.dp, minHeight = 48.dp)
                                    .clickable { onToggleSelect(key) },
                                contentAlignment = Alignment.TopEnd,
                            ) {
                                Checkbox(
                                    checked = checked,
                                    onCheckedChange = null,
                                    modifier = Modifier.padding(4.dp),
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}
