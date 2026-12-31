package com.tgdrive.feature.browser

import android.content.Intent
import android.net.Uri
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.selection.toggleable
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
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.VolumeOff
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.BookmarkAdd
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.CollectionsBookmark
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.LocationOn
import androidx.compose.material.icons.filled.Map
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PhotoLibrary
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.RadioButtonUnchecked
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import coil.compose.AsyncImage
import com.tgdrive.core.common.FileBucket
import com.tgdrive.core.common.classifyFile
import com.tgdrive.core.db.entity.FileCacheEntity
import com.tgdrive.core.download.ai.SimilarPhotoGroup
import com.tgdrive.core.ui.InlineVideoPlayerView
import com.tgdrive.core.ui.InlineVideoSource
import com.tgdrive.designsystem.components.AuroraIconTile
import com.tgdrive.designsystem.components.MidnightCinemaIconButton
import com.tgdrive.designsystem.components.MidnightCinemaPill
import com.tgdrive.designsystem.components.MidnightGradientButton
import com.tgdrive.designsystem.components.MidnightSheetHeader
import com.tgdrive.designsystem.components.MidnightStatusPill
import com.tgdrive.designsystem.components.TgGlass
import com.tgdrive.designsystem.editorial.EditorialEmptyState
import com.tgdrive.designsystem.editorial.SectionLabel
import com.tgdrive.designsystem.theme.TgShapes
import com.tgdrive.designsystem.theme.TgTypography
import java.io.File
import kotlin.math.roundToInt

@Composable
internal fun AlbumsGridView(
    albums: List<AlbumCollection>,
    onOpenAlbum: (String) -> Unit,
    onCreateAlbum: () -> Unit,
) {
    LazyVerticalGrid(
        columns = GridCells.Adaptive(minSize = 156.dp),
        contentPadding = PaddingValues(16.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
        modifier = Modifier.fillMaxSize(),
    ) {
        item(span = { GridItemSpan(maxLineSpan) }) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                SectionLabel(text = stringResource(R.string.photos_tab_albums))
                OutlinedButton(
                    onClick = onCreateAlbum,
                    shape = TgShapes.Large,
                    modifier = Modifier.heightIn(min = 48.dp),
                ) {
                    Icon(Icons.Filled.Add, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(stringResource(R.string.photos_new_album))
                }
            }
        }
        if (albums.isEmpty()) {
            item(span = { GridItemSpan(maxLineSpan) }) {
                EditorialEmptyState(
                    icon = Icons.Filled.CollectionsBookmark,
                    title = stringResource(R.string.photos_albums_empty_title),
                    description = stringResource(R.string.photos_albums_empty_desc),
                )
            }
        } else {
            items(albums, key = { it.id }) { album ->
                val thumbFile = remember(album.coverItem?.thumbnailPath) {
                    album.coverItem?.thumbnailPath?.let(::File)?.takeIf { it.isFile && it.length() > 0L }
                }
                Surface(
                    shape = TgShapes.XLarge,
                    color = TgGlass.surfaceColor,
                    border = BorderStroke(1.dp, TgGlass.borderBrush),
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(TgShapes.XLarge)
                        .clickable { onOpenAlbum(album.id) },
                ) {
                    Column(modifier = Modifier.padding(8.dp)) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .aspectRatio(1.1f)
                                .clip(TgShapes.Large)
                                .background(MaterialTheme.colorScheme.surfaceContainerHigh),
                            contentAlignment = Alignment.Center,
                        ) {
                            if (thumbFile != null) {
                                AsyncImage(
                                    model = thumbFile,
                                    contentDescription = album.title,
                                    contentScale = ContentScale.Crop,
                                    modifier = Modifier.fillMaxSize(),
                                )
                            } else {
                                AuroraIconTile(
                                    icon = Icons.Filled.PhotoLibrary,
                                    tint = MaterialTheme.colorScheme.primary,
                                    size = 54.dp,
                                    iconSize = 28.dp,
                                    shape = TgShapes.XLarge,
                                )
                            }
                            if (album.isCustom) {
                                MidnightStatusPill(
                                    text = stringResource(R.string.photos_album_custom_badge),
                                    tint = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier
                                        .align(Alignment.TopEnd)
                                        .padding(6.dp),
                                )
                            }
                        }
                        Spacer(Modifier.height(8.dp))
                        Text(
                            text = album.title,
                            style = TgTypography.Display.bodyMedium,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                        Text(
                            text = stringResource(R.string.photos_album_count, album.items.size),
                            style = TgTypography.Tabular,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
        }
    }
}

@Composable
internal fun PlacesGridView(
    places: List<PlaceCluster>,
    scanningExif: Boolean,
    onScanExif: () -> Unit,
    onOpenPlace: (String) -> Unit,
) {
    val context = LocalContext.current
    LazyColumn(
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
        modifier = Modifier.fillMaxSize(),
    ) {
        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                SectionLabel(text = stringResource(R.string.photos_tab_places))
                TextButton(
                    onClick = onScanExif,
                    enabled = !scanningExif,
                    modifier = Modifier.heightIn(min = 48.dp),
                ) {
                    Text(
                        if (scanningExif) {
                            stringResource(R.string.photos_places_scanning)
                        } else {
                            stringResource(R.string.photos_places_scan_btn)
                        },
                    )
                }
            }
        }
        if (places.isEmpty()) {
            item {
                EditorialEmptyState(
                    icon = Icons.Filled.LocationOn,
                    title = stringResource(R.string.photos_places_empty_title),
                    description = stringResource(R.string.photos_places_empty_desc),
                )
            }
        } else {
            items(places, key = { it.id }) { place ->
                val lead = place.items.firstOrNull()
                val thumbFile = remember(lead?.thumbnailPath) {
                    lead?.thumbnailPath?.let(::File)?.takeIf { it.isFile && it.length() > 0L }
                }
                Surface(
                    shape = TgShapes.XLarge,
                    color = TgGlass.surfaceColor,
                    border = BorderStroke(1.dp, TgGlass.borderBrush),
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(TgShapes.XLarge)
                        .clickable { onOpenPlace(place.id) },
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(start = 12.dp, end = 4.dp, top = 12.dp, bottom = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        if (thumbFile != null) {
                            Box(
                                modifier = Modifier
                                    .size(56.dp)
                                    .clip(TgShapes.Large)
                                    .border(1.dp, TgGlass.borderBrush, TgShapes.Large),
                                contentAlignment = Alignment.Center,
                            ) {
                                AsyncImage(
                                    model = thumbFile,
                                    contentDescription = place.title,
                                    contentScale = ContentScale.Crop,
                                    modifier = Modifier.fillMaxSize(),
                                )
                            }
                        } else {
                            AuroraIconTile(
                                icon = Icons.Filled.LocationOn,
                                tint = MaterialTheme.colorScheme.primary,
                                size = 56.dp,
                                iconSize = 26.dp,
                                shape = TgShapes.Large,
                            )
                        }
                        Column(
                            modifier = Modifier
                                .weight(1f)
                                .padding(horizontal = 12.dp),
                        ) {
                            Text(
                                text = place.title,
                                style = TgTypography.Mono,
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.onSurface,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text(
                                text = stringResource(R.string.photos_album_count, place.items.size),
                                style = TgTypography.Tabular,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        IconButton(
                            onClick = {
                                runCatching {
                                    val uri = Uri.parse("geo:${place.lat},${place.lng}?q=${place.lat},${place.lng}")
                                    val intent = Intent(Intent.ACTION_VIEW, uri).apply {
                                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                                    }
                                    context.startActivity(intent)
                                }
                            },
                            modifier = Modifier.size(48.dp),
                        ) {
                            Icon(
                                Icons.Filled.Map,
                                contentDescription = stringResource(R.string.photos_open_in_maps),
                                tint = MaterialTheme.colorScheme.primary,
                            )
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun MonthJumpSheet(
    sections: List<MediaDateSection>,
    anchorBySectionKey: Map<String, Int>,
    onSelectSectionAnchor: (Int) -> Unit,
    onDismiss: () -> Unit,
) {
    val months = remember(sections, anchorBySectionKey) {
        val grouped = LinkedHashMap<String, Triple<String, Int, Int>>()
        for (sec in sections) {
            val existing = grouped[sec.monthKey]
            val anchor = anchorBySectionKey[sec.key] ?: 0
            if (existing == null) {
                grouped[sec.monthKey] = Triple(sec.monthLabel, sec.items.size, anchor)
            } else {
                grouped[sec.monthKey] = Triple(existing.first, existing.second + sec.items.size, existing.third)
            }
        }
        grouped.values.toList()
    }
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        shape = TgShapes.BottomSheet,
        containerColor = TgGlass.sheetContainerColor,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 20.dp, vertical = 8.dp),
        ) {
            MidnightSheetHeader(
                title = stringResource(R.string.photos_jump_month_title),
                icon = Icons.Filled.PhotoLibrary,
            )
            Spacer(Modifier.height(12.dp))
            LazyColumn(
                modifier = Modifier.heightIn(max = 360.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                items(months, key = { (label, _, anchor) -> "$label:$anchor" }) { (label, count, anchor) ->
                    Surface(
                        shape = TgShapes.Large,
                        color = TgGlass.surfaceColor,
                        border = BorderStroke(1.dp, TgGlass.borderBrush),
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 48.dp)
                            .clip(TgShapes.Large)
                            .clickable {
                                onSelectSectionAnchor(anchor)
                                onDismiss()
                            },
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 14.dp, vertical = 12.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(label, style = TgTypography.Display.bodyLarge, fontWeight = FontWeight.Medium)
                            MidnightStatusPill(
                                text = stringResource(R.string.photos_album_count, count),
                                tint = MaterialTheme.colorScheme.primary,
                            )
                        }
                    }
                }
            }
            Spacer(Modifier.height(12.dp))
        }
    }
}

@Composable
internal fun AddToAlbumDialog(
    customAlbums: List<AlbumCollection>,
    onPickAlbum: (String) -> Unit,
    onCreateAndAdd: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    var newName by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        shape = TgShapes.XXLarge,
        containerColor = TgGlass.sheetContainerColor,
        title = { Text(stringResource(R.string.photos_add_to_album)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                if (customAlbums.isNotEmpty()) {
                    LazyColumn(
                        modifier = Modifier.heightIn(max = 180.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        items(customAlbums, key = { it.id }) { alb ->
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .heightIn(min = 48.dp)
                                    .clip(TgShapes.Large)
                                    .clickable { onPickAlbum(alb.id) }
                                    .padding(horizontal = 10.dp, vertical = 10.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(alb.title, fontWeight = FontWeight.Medium)
                                Text(
                                    "${alb.items.size}",
                                    style = TgTypography.Tabular,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                    }
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                }
                OutlinedTextField(
                    value = newName,
                    onValueChange = { newName = it },
                    label = { Text(stringResource(R.string.photos_new_album_hint)) },
                    singleLine = true,
                    shape = TgShapes.Large,
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                    keyboardActions = KeyboardActions(
                        onDone = { if (newName.trim().isNotEmpty()) onCreateAndAdd(newName) },
                    ),
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        },
        confirmButton = {
            Button(
                onClick = { onCreateAndAdd(newName) },
                enabled = newName.trim().isNotEmpty(),
                shape = TgShapes.Large,
                modifier = Modifier.heightIn(min = 48.dp),
            ) {
                Text(stringResource(R.string.photos_new_album))
            }
        },
        dismissButton = {
            TextButton(
                onClick = onDismiss,
                modifier = Modifier.heightIn(min = 48.dp),
            ) {
                Text(stringResource(R.string.browser_upload_cancel))
            }
        },
    )
}

@Composable
internal fun CreateAlbumDialog(
    onCreate: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    var name by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        shape = TgShapes.XXLarge,
        containerColor = TgGlass.sheetContainerColor,
        title = { Text(stringResource(R.string.photos_new_album)) },
        text = {
            OutlinedTextField(
                value = name,
                onValueChange = { name = it },
                label = { Text(stringResource(R.string.photos_new_album_hint)) },
                singleLine = true,
                shape = TgShapes.Large,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                keyboardActions = KeyboardActions(
                    onDone = { if (name.trim().isNotEmpty()) onCreate(name) },
                ),
                modifier = Modifier.fillMaxWidth(),
            )
        },
        confirmButton = {
            Button(
                onClick = { onCreate(name) },
                enabled = name.trim().isNotEmpty(),
                shape = TgShapes.Large,
                modifier = Modifier.heightIn(min = 48.dp),
            ) {
                Text(stringResource(R.string.photos_create_btn))
            }
        },
        dismissButton = {
            TextButton(
                onClick = onDismiss,
                modifier = Modifier.heightIn(min = 48.dp),
            ) {
                Text(stringResource(R.string.browser_upload_cancel))
            }
        },
    )
}

@Composable
internal fun MemoryStoryViewer(
    memory: MemoryHighlight,
    resolveFullMediaPath: suspend (FileCacheEntity) -> String? = { it.thumbnailPath },
    onOpenMedia: (FileCacheEntity) -> Unit,
    onSaveAsAlbum: () -> Unit,
    onDismiss: () -> Unit,
) {
    val storyItems = memory.items
    if (storyItems.isEmpty()) {
        onDismiss()
        return
    }
    var currentIndex by remember(memory) { mutableIntStateOf(0) }
    var manualPaused by remember { mutableStateOf(false) }
    var holdingPause by remember { mutableStateOf(false) }
    var muted by remember { mutableStateOf(true) }
    var dragOffsetY by remember { mutableFloatStateOf(0f) }
    var videoPositionMs by remember(memory, currentIndex) { mutableLongStateOf(0L) }
    var videoDurationMs by remember(memory, currentIndex) { mutableLongStateOf(0L) }
    val paused = manualPaused || holdingPause
    val progressAnim = remember(memory, currentIndex) { Animatable(0f) }

    val currentItem = storyItems[currentIndex.coerceIn(0, storyItems.lastIndex)]
    val isVideo = remember(currentItem) {
        classifyFile(currentItem.mimeType, currentItem.fileName) == FileBucket.VIDEOS
    }
    var fullLocalPath by remember(currentItem.chatId, currentItem.messageId) { mutableStateOf<String?>(null) }

    LaunchedEffect(currentItem.chatId, currentItem.messageId) {
        fullLocalPath = resolveFullMediaPath(currentItem)
    }

    fun advanceToNextOrDismiss() {
        if (currentIndex + 1 < storyItems.size) {
            currentIndex++
        } else {
            onDismiss()
        }
    }

    LaunchedEffect(currentIndex, paused, isVideo, storyItems.size) {
        if (isVideo || paused) return@LaunchedEffect
        val remainingMs = ((1f - progressAnim.value) * 4_000f).roundToInt().coerceAtLeast(100)
        progressAnim.animateTo(
            targetValue = 1f,
            animationSpec = tween(durationMillis = remainingMs, easing = LinearEasing),
        )
        advanceToNextOrDismiss()
    }

    val displayImageFile = remember(fullLocalPath, currentItem.thumbnailPath) {
        val candidate = fullLocalPath ?: currentItem.thumbnailPath
        candidate?.let(::File)?.takeIf { it.isFile && it.length() > 0L }
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color.Black.copy(alpha = (1f - (dragOffsetY / 450f)).coerceIn(0.35f, 1f)))
                .offset { IntOffset(0, dragOffsetY.roundToInt().coerceAtLeast(0)) }
                .pointerInput(storyItems.size) {
                    detectVerticalDragGestures(
                        onDragEnd = {
                            if (dragOffsetY > 180f) onDismiss() else dragOffsetY = 0f
                        },
                        onDragCancel = { dragOffsetY = 0f },
                    ) { _, dragAmount ->
                        dragOffsetY = (dragOffsetY + dragAmount).coerceAtLeast(0f)
                    }
                }
                .pointerInput(storyItems.size) {
                    detectTapGestures(
                        onPress = {
                            holdingPause = true
                            tryAwaitRelease()
                            holdingPause = false
                        },
                        onTap = { offset ->
                            val relX = if (size.width > 0) offset.x / size.width.toFloat() else 0.5f
                            when {
                                relX < 0.28f -> if (currentIndex > 0) currentIndex--
                                relX <= 0.72f -> manualPaused = !manualPaused
                                else -> advanceToNextOrDismiss()
                            }
                        },
                    )
                },
        ) {
            when {
                isVideo && fullLocalPath != null -> {
                    InlineVideoPlayerView(
                        source = InlineVideoSource(localPath = fullLocalPath!!),
                        playWhenReady = !paused,
                        muted = muted,
                        loop = false,
                        onProgressChanged = { pos, dur ->
                            videoPositionMs = pos
                            videoDurationMs = dur
                        },
                        onVideoEnded = { advanceToNextOrDismiss() },
                        modifier = Modifier.fillMaxSize(),
                    )
                }
                displayImageFile != null -> {
                    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        AsyncImage(
                            model = displayImageFile,
                            contentDescription = currentItem.fileName,
                            contentScale = ContentScale.Fit,
                            modifier = Modifier.fillMaxSize(),
                        )
                        if (isVideo) {
                            CircularProgressIndicator(color = Color.White)
                        }
                    }
                }
                isVideo -> {
                    CircularProgressIndicator(
                        color = Color.White,
                        modifier = Modifier.align(Alignment.Center),
                    )
                }
                else -> {
                    Icon(
                        Icons.Filled.Image,
                        contentDescription = null,
                        tint = Color.White.copy(alpha = 0.5f),
                        modifier = Modifier
                            .size(72.dp)
                            .align(Alignment.Center),
                    )
                }
            }

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .align(Alignment.TopCenter)
                    .background(
                        Brush.verticalGradient(
                            colors = listOf(Color.Black.copy(alpha = 0.7f), Color.Transparent),
                        ),
                    )
                    .statusBarsPadding()
                    .padding(horizontal = 12.dp, vertical = 10.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    val activeFrac = if (isVideo) {
                        if (videoDurationMs > 0L) {
                            (videoPositionMs.toFloat() / videoDurationMs.toFloat()).coerceIn(0f, 1f)
                        } else {
                            0f
                        }
                    } else {
                        progressAnim.value.coerceIn(0f, 1f)
                    }
                    storyItems.indices.forEach { idx ->
                        val frac = when {
                            idx < currentIndex -> 1f
                            idx == currentIndex -> activeFrac
                            else -> 0f
                        }
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .height(3.dp)
                                .clip(TgShapes.Small)
                                .background(Color.White.copy(alpha = 0.28f)),
                        ) {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth(frac)
                                    .height(3.dp)
                                    .background(Color.White),
                            )
                        }
                    }
                }
                Spacer(Modifier.height(10.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Text(
                            text = memory.title,
                            style = TgTypography.Display.titleMedium,
                            color = Color.White,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        MidnightCinemaPill {
                            Text(
                                text = "${currentIndex + 1} / ${storyItems.size}",
                                style = TgTypography.Caption.copy(fontFeatureSettings = "tnum"),
                                fontWeight = FontWeight.SemiBold,
                                color = Color.White,
                            )
                        }
                    }
                    if (isVideo) {
                        MidnightCinemaIconButton(
                            icon = if (muted) {
                                Icons.AutoMirrored.Filled.VolumeOff
                            } else {
                                Icons.AutoMirrored.Filled.VolumeUp
                            },
                            contentDescription = stringResource(
                                if (muted) R.string.story_unmute_video else R.string.story_mute_video,
                            ),
                            active = !muted,
                            onClick = { muted = !muted },
                        )
                    }
                    MidnightCinemaIconButton(
                        icon = if (paused) Icons.Filled.PlayArrow else Icons.Filled.Pause,
                        contentDescription = stringResource(
                            if (paused) R.string.story_resume_cd else R.string.story_pause_cd,
                        ),
                        active = paused,
                        onClick = { manualPaused = !manualPaused },
                    )
                    MidnightCinemaIconButton(
                        icon = Icons.Filled.BookmarkAdd,
                        contentDescription = stringResource(R.string.photos_save_memory_album),
                        onClick = onSaveAsAlbum,
                    )
                    MidnightCinemaIconButton(
                        icon = Icons.Filled.Close,
                        contentDescription = stringResource(R.string.story_close_cd),
                        onClick = onDismiss,
                    )
                }
            }

            Surface(
                modifier = Modifier
                    .fillMaxWidth()
                    .align(Alignment.BottomCenter)
                    .navigationBarsPadding()
                    .padding(horizontal = 12.dp, vertical = 12.dp),
                shape = TgShapes.XXLarge,
                color = TgGlass.cinemaSurfaceColor,
                border = BorderStroke(1.dp, TgGlass.cinemaBorderBrush),
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp, vertical = 10.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = currentItem.fileName,
                        style = TgTypography.Display.bodySmall,
                        color = Color.White,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    Spacer(Modifier.width(12.dp))
                    MidnightGradientButton(
                        text = stringResource(R.string.photos_story_open),
                        onClick = {
                            onDismiss()
                            onOpenMedia(currentItem)
                        },
                    )
                }
            }
        }
    }
}

@Composable
internal fun SimilarShotsDialog(
    scanning: Boolean,
    groups: List<SimilarPhotoGroup>?,
    onTrashSelectedDuplicates: (Set<Pair<Long, Long>>) -> Unit,
    onDismiss: () -> Unit,
) {
    var keepKeys by remember(groups) {
        mutableStateOf(
            groups.orEmpty().mapNotNull { g ->
                g.items.firstOrNull()?.let { it.chatId to it.messageId }
            }.toSet(),
        )
    }
    val trashCount = remember(groups, keepKeys) {
        groups.orEmpty().sumOf { g -> g.items.count { (it.chatId to it.messageId) !in keepKeys } }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        shape = TgShapes.XXLarge,
        containerColor = TgGlass.sheetContainerColor,
        icon = { Icon(Icons.Filled.AutoAwesome, contentDescription = null, tint = MaterialTheme.colorScheme.primary) },
        title = { Text(stringResource(R.string.photos_similar_title)) },
        text = {
            when {
                scanning -> {
                    Column(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        LinearProgressIndicator(
                            strokeCap = StrokeCap.Round,
                            modifier = Modifier.fillMaxWidth(),
                        )
                        Text(stringResource(R.string.photos_similar_scanning), style = TgTypography.Display.bodySmall)
                    }
                }
                groups.isNullOrEmpty() -> {
                    Text(
                        stringResource(R.string.photos_similar_none),
                        style = TgTypography.Display.bodyMedium,
                    )
                }
                else -> {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text(
                            stringResource(R.string.photos_similar_keep_hint),
                            style = TgTypography.Display.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        LazyColumn(
                            modifier = Modifier.heightIn(max = 300.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            items(groups, key = { it.id }) { g ->
                                Column(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(TgShapes.Large)
                                        .background(TgGlass.surfaceColor)
                                        .border(1.dp, TgGlass.borderBrush, TgShapes.Large)
                                        .padding(10.dp),
                                    verticalArrangement = Arrangement.spacedBy(6.dp),
                                ) {
                                    Text(
                                        text = "${g.items.first().fileName} (${g.items.size})",
                                        style = TgTypography.Display.bodySmall.copy(fontFeatureSettings = "tnum"),
                                        fontWeight = FontWeight.SemiBold,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                        items(g.items, key = { "${it.chatId}_${it.messageId}" }) { shot ->
                                            val shotKey = shot.chatId to shot.messageId
                                            val isKept = shotKey in keepKeys
                                            val tf = remember(shot.thumbnailPath) {
                                                shot.thumbnailPath?.let(::File)?.takeIf { it.isFile && it.length() > 0L }
                                            }
                                            val keepLabel = stringResource(R.string.photos_similar_keep_label)
                                            val keepState = if (isKept) "Kept" else "Marked for trash"
                                            Box(
                                                modifier = Modifier
                                                    .size(72.dp)
                                                    .clip(TgShapes.Medium)
                                                    .border(
                                                        width = if (isKept) 2.dp else 1.dp,
                                                        color = if (isKept) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant,
                                                        shape = TgShapes.Medium,
                                                    )
                                                    .background(MaterialTheme.colorScheme.surfaceContainerLow)
                                                    .semantics {
                                                        contentDescription = "${shot.fileName}, $keepLabel"
                                                        stateDescription = keepState
                                                    }
                                                    .toggleable(
                                                        value = isKept,
                                                        role = Role.Checkbox,
                                                        onValueChange = {
                                                            keepKeys = if (isKept) {
                                                                val othersKept = g.items.any { (it.chatId to it.messageId) != shotKey && (it.chatId to it.messageId) in keepKeys }
                                                                if (othersKept) keepKeys - shotKey else keepKeys
                                                            } else {
                                                                keepKeys + shotKey
                                                            }
                                                        },
                                                    ),
                                                contentAlignment = Alignment.Center,
                                            ) {
                                                if (tf != null) {
                                                    AsyncImage(
                                                        model = tf,
                                                        contentDescription = null,
                                                        contentScale = ContentScale.Crop,
                                                        modifier = Modifier.fillMaxSize(),
                                                    )
                                                } else {
                                                    Icon(Icons.Filled.Image, contentDescription = null, modifier = Modifier.size(24.dp))
                                                }
                                                Icon(
                                                    imageVector = if (isKept) Icons.Filled.CheckCircle else Icons.Filled.RadioButtonUnchecked,
                                                    contentDescription = null,
                                                    tint = if (isKept) MaterialTheme.colorScheme.primary else Color.White.copy(alpha = 0.8f),
                                                    modifier = Modifier
                                                        .align(Alignment.TopEnd)
                                                        .padding(4.dp)
                                                        .size(18.dp),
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
        },
        confirmButton = {
            if (!scanning && !groups.isNullOrEmpty() && trashCount > 0) {
                Button(
                    onClick = { onTrashSelectedDuplicates(keepKeys) },
                    colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error),
                    shape = TgShapes.Large,
                    modifier = Modifier.heightIn(min = 48.dp),
                ) {
                    Icon(Icons.Filled.DeleteOutline, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(stringResource(R.string.photos_similar_trash_selected, trashCount))
                }
            }
        },
        dismissButton = {
            TextButton(
                onClick = onDismiss,
                modifier = Modifier.heightIn(min = 48.dp),
            ) {
                Text(stringResource(R.string.browser_clear))
            }
        },
    )
}
