package com.tgdrive.feature.browser

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.BurstMode
import androidx.compose.material.icons.filled.CleaningServices
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.ImageNotSupported
import androidx.compose.material.icons.filled.PhotoSizeSelectSmall
import androidx.compose.material.icons.filled.PhoneAndroid
import androidx.compose.material.icons.filled.VideoFile
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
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
import com.tgdrive.core.common.FileBucket
import com.tgdrive.core.common.classifyFile
import com.tgdrive.core.common.toHumanSize
import com.tgdrive.core.db.entity.FileCacheEntity
import com.tgdrive.core.download.ai.MediaQualityScorer
import com.tgdrive.designsystem.theme.TgTypography
import java.io.File
import kotlin.math.abs

internal data class HygieneSummary(
    val blurryOrDark: List<FileCacheEntity>,
    val burstExtras: List<FileCacheEntity>,
    val screenshots: List<FileCacheEntity>,
    val largeVideos: List<FileCacheEntity>,
    val duplicates: List<FileCacheEntity>,
) {
    val totalReclaimableBytes: Long
        get() = (blurryOrDark + burstExtras + duplicates)
            .distinctBy { it.chatId to it.messageId }
            .sumOf { it.fileSize }
}

internal fun computeHygieneSummary(media: List<FileCacheEntity>): HygieneSummary {
    val blurryOrDark = media.filter { MediaQualityScorer.isBlurryOrDark(it.qualityScore) }

    val sortedPhotos = media
        .filter { classifyFile(it.mimeType, it.fileName) == FileBucket.IMAGES }
        .sortedBy { normalizeDateMs(it.date) }
    val burstExtras = ArrayList<FileCacheEntity>()
    var i = 0
    while (i < sortedPhotos.size) {
        val anchor = sortedPhotos[i]
        val anchorMs = normalizeDateMs(anchor.date)
        var j = i + 1
        while (j < sortedPhotos.size && abs(normalizeDateMs(sortedPhotos[j].date) - anchorMs) <= 3_500L) {
            burstExtras += sortedPhotos[j]
            j++
        }
        i = j
    }

    val screenshots = media.filter {
        val n = it.fileName.lowercase()
        n.contains("screenshot") || n.startsWith("scr_") || n.contains("screen_")
    }

    val largeVideos = media
        .filter { classifyFile(it.mimeType, it.fileName) == FileBucket.VIDEOS && it.fileSize >= 50L * 1024L * 1024L }
        .sortedByDescending { it.fileSize }

    val duplicates = ArrayList<FileCacheEntity>()
    media.groupBy { it.fileName.lowercase() to it.fileSize }.values.forEach { group ->
        if (group.size > 1) duplicates.addAll(group.drop(1))
    }

    return HygieneSummary(
        blurryOrDark = blurryOrDark,
        burstExtras = burstExtras,
        screenshots = screenshots,
        largeVideos = largeVideos,
        duplicates = duplicates,
    )
}

private fun normalizeDateMs(raw: Long): Long = when {
    raw <= 0L -> 0L
    raw < 10_000_000_000L -> raw * 1000L
    else -> raw
}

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
    onScanSimilar: () -> Unit,
    onOpenMedia: (FileCacheEntity) -> Unit,
    onDismiss: () -> Unit,
) {
    val summary = remember(media) { computeHygieneSummary(media) }
    var selectedKeys by remember(summary) { mutableStateOf<Set<Pair<Long, Long>>>(emptySet()) }
    val allByKey = remember(media) { media.associateBy { it.chatId to it.messageId } }
    val selectedBytes = selectedKeys.mapNotNull { allByKey[it]?.fileSize }.sum()

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(bottom = 16.dp),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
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
                                summary.totalReclaimableBytes.toHumanSize(),
                            ),
                            style = TgTypography.Caption,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
                IconButton(onClick = onDismiss) {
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
                        shape = RoundedCornerShape(16.dp),
                        color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.45f),
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable {
                                onDismiss()
                                onOpenFreeUpSpace()
                            },
                    ) {
                        Row(
                            modifier = Modifier.padding(14.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Icon(Icons.Filled.PhoneAndroid, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                            Spacer(Modifier.width(12.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(stringResource(R.string.hygiene_free_up_title), fontWeight = FontWeight.SemiBold)
                                Text(
                                    stringResource(R.string.hygiene_free_up_desc),
                                    style = TgTypography.Caption,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                    }
                }

                item(key = "blurry") {
                    HygieneCategorySection(
                        title = stringResource(R.string.hygiene_blurry_section, summary.blurryOrDark.size),
                        icon = Icons.Filled.ImageNotSupported,
                        items = summary.blurryOrDark,
                        selectedKeys = selectedKeys,
                        onToggleSelect = { key ->
                            selectedKeys = if (key in selectedKeys) selectedKeys - key else selectedKeys + key
                        },
                        onSelectAll = {
                            selectedKeys = selectedKeys + summary.blurryOrDark.map { it.chatId to it.messageId }
                        },
                        onOpenMedia = onOpenMedia,
                    )
                }

                item(key = "burst") {
                    HygieneCategorySection(
                        title = stringResource(R.string.hygiene_burst_section, summary.burstExtras.size),
                        icon = Icons.Filled.BurstMode,
                        items = summary.burstExtras,
                        selectedKeys = selectedKeys,
                        onToggleSelect = { key ->
                            selectedKeys = if (key in selectedKeys) selectedKeys - key else selectedKeys + key
                        },
                        onSelectAll = {
                            selectedKeys = selectedKeys + summary.burstExtras.map { it.chatId to it.messageId }
                        },
                        onOpenMedia = onOpenMedia,
                    )
                }

                item(key = "duplicates") {
                    HygieneCategorySection(
                        title = stringResource(R.string.hygiene_duplicates_section, summary.duplicates.size),
                        icon = Icons.Filled.ContentCopy,
                        items = summary.duplicates,
                        selectedKeys = selectedKeys,
                        onToggleSelect = { key ->
                            selectedKeys = if (key in selectedKeys) selectedKeys - key else selectedKeys + key
                        },
                        onSelectAll = {
                            selectedKeys = selectedKeys + summary.duplicates.map { it.chatId to it.messageId }
                        },
                        onOpenMedia = onOpenMedia,
                    )
                }

                item(key = "screenshots") {
                    HygieneCategorySection(
                        title = stringResource(R.string.hygiene_screenshots_section, summary.screenshots.size),
                        icon = Icons.Filled.PhotoSizeSelectSmall,
                        items = summary.screenshots,
                        selectedKeys = selectedKeys,
                        onToggleSelect = { key ->
                            selectedKeys = if (key in selectedKeys) selectedKeys - key else selectedKeys + key
                        },
                        onSelectAll = {
                            selectedKeys = selectedKeys + summary.screenshots.map { it.chatId to it.messageId }
                        },
                        onOpenMedia = onOpenMedia,
                    )
                }

                item(key = "large_videos") {
                    HygieneCategorySection(
                        title = stringResource(R.string.hygiene_large_videos_section, summary.largeVideos.size),
                        icon = Icons.Filled.VideoFile,
                        items = summary.largeVideos,
                        selectedKeys = selectedKeys,
                        onToggleSelect = { key ->
                            selectedKeys = if (key in selectedKeys) selectedKeys - key else selectedKeys + key
                        },
                        onSelectAll = {
                            selectedKeys = selectedKeys + summary.largeVideos.map { it.chatId to it.messageId }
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
                ) {
                    Text(stringResource(R.string.hygiene_find_similar))
                }
                Button(
                    enabled = selectedKeys.isNotEmpty(),
                    onClick = {
                        val targets = selectedKeys.mapNotNull { allByKey[it] }
                        onTrashItems(targets)
                        selectedKeys = emptySet()
                    },
                ) {
                    Icon(Icons.Filled.DeleteOutline, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(
                        if (selectedKeys.isEmpty()) {
                            stringResource(R.string.hygiene_move_to_trash)
                        } else {
                            stringResource(
                                R.string.hygiene_trash_selected,
                                selectedKeys.size,
                                selectedBytes.toHumanSize(),
                            )
                        },
                    )
                }
            }
        }
    }
}

@Composable
private fun HygieneCategorySection(
    title: String,
    icon: ImageVector,
    items: List<FileCacheEntity>,
    selectedKeys: Set<Pair<Long, Long>>,
    onToggleSelect: (Pair<Long, Long>) -> Unit,
    onSelectAll: () -> Unit,
    onOpenMedia: (FileCacheEntity) -> Unit,
) {
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surfaceContainer,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(modifier = Modifier.padding(12.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f)) {
                    Icon(icon, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text(title, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                if (items.isNotEmpty()) {
                    TextButton(onClick = onSelectAll) {
                        Text(stringResource(R.string.hygiene_select_all))
                    }
                }
            }
            if (items.isEmpty()) {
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
                    items(items.take(40), key = { "${it.chatId}_${it.messageId}" }) { item ->
                        val key = item.chatId to item.messageId
                        val checked = key in selectedKeys
                        val tf = remember(item.thumbnailPath) {
                            item.thumbnailPath?.let(::File)?.takeIf { it.isFile && it.length() > 0L }
                        }
                        Box(
                            modifier = Modifier
                                .size(76.dp)
                                .clip(RoundedCornerShape(10.dp))
                                .background(MaterialTheme.colorScheme.surfaceContainerHigh)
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
                            Checkbox(
                                checked = checked,
                                onCheckedChange = { onToggleSelect(key) },
                                modifier = Modifier.align(Alignment.TopEnd).size(24.dp),
                            )
                        }
                    }
                }
            }
        }
    }
}
