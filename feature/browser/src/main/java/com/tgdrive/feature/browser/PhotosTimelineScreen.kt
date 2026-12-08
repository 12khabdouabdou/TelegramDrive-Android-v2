package com.tgdrive.feature.browser

import android.Manifest
import android.content.Intent
import android.net.Uri
import android.os.Build
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.CalendarMonth
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.CleaningServices
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.CloudDone
import androidx.compose.material.icons.filled.CollectionsBookmark
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.GridView
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Map
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.OfflinePin
import androidx.compose.material.icons.filled.PhoneAndroid
import androidx.compose.material.icons.filled.PhotoLibrary
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Star
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil.compose.AsyncImage
import coil.request.ImageRequest
import coil.size.Size
import com.tgdrive.core.common.FileBucket
import com.tgdrive.core.common.classifyFile
import com.tgdrive.core.db.entity.FileCacheEntity
import com.tgdrive.designsystem.editorial.EditorialEmptyState
import com.tgdrive.designsystem.theme.TgShapes
import com.tgdrive.designsystem.theme.TgTypography
import kotlin.math.roundToInt
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.io.File

@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
fun PhotosTimelineScreen(
    onOpenImage: (Long, Long) -> Unit,
    onOpenVideo: (Long, Long) -> Unit,
    onOpenSearch: () -> Unit,
    onOpenSettings: () -> Unit,
    onOpenTimelineImage: (chatId: Long, msgId: Long, albumId: String?) -> Unit = { chatId, msgId, _ ->
        onOpenImage(chatId, msgId)
    },
    onOpenFreeUpSpace: () -> Unit = {},
    onOpenAutoBackup: () -> Unit = {},
    onOpenSmartRules: () -> Unit = {},
    vm: PhotosTimelineViewModel = hiltViewModel(),
) {
    val state by vm.state.collectAsStateWithLifecycle()
    val allowExternalMapTiles by vm.allowExternalMapTiles.collectAsStateWithLifecycle()
    val haptics = LocalHapticFeedback.current
    val context = LocalContext.current
    val snackbarHostState = remember { SnackbarHostState() }
    val undoLabel = stringResource(R.string.trash_undo)
    val undoMergeLabel = stringResource(R.string.people_undo)
    val permDeniedMsg = stringResource(R.string.photos_device_media_perm_denied)
    val selectionMode = state.selectedIds.isNotEmpty()
    val gridState = rememberLazyGridState()
    val scope = rememberCoroutineScope()

    var showMonthJump by remember { mutableStateOf(false) }
    var showAddToAlbumDialog by remember { mutableStateOf(false) }
    var showCreateAlbumDialog by remember { mutableStateOf(false) }
    var showMovePicker by remember { mutableStateOf(false) }
    var showSelectionMenu by remember { mutableStateOf(false) }
    var showAlbumMenu by remember { mutableStateOf(false) }
    var confirmDeleteAlbum by remember { mutableStateOf<AlbumCollection?>(null) }
    var renameAlbumTarget by remember { mutableStateOf<AlbumCollection?>(null) }
    var pickCoverAlbumTarget by remember { mutableStateOf<AlbumCollection?>(null) }
    var activeMemory by remember { mutableStateOf<MemoryHighlight?>(null) }
    var showHygieneSheet by remember { mutableStateOf(false) }
    var placesMapMode by remember { mutableStateOf(true) }
    var showZoomHud by remember { mutableStateOf(false) }
    var hudTrigger by remember { mutableIntStateOf(0) }

    LaunchedEffect(hudTrigger) {
        if (hudTrigger > 0) {
            showZoomHud = true
            delay(900L)
            showZoomHud = false
        }
    }

    val mediaPermLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions(),
    ) { granted ->
        if (granted.values.any { it }) {
            vm.setShowDeviceMedia(true)
        } else {
            vm.setShowDeviceMedia(false)
            scope.launch { snackbarHostState.showSnackbar(permDeniedMsg) }
        }
    }
    val localDeleteLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartIntentSenderForResult(),
    ) {
        vm.refreshLocalMedia()
    }

    LaunchedEffect(state.snackbarEvent?.id) {
        val ev = state.snackbarEvent ?: return@LaunchedEffect
        val actionLabel = when {
            ev.canUndoTrash -> undoLabel
            ev.canUndoMerge -> undoMergeLabel
            else -> null
        }
        val result = snackbarHostState.showSnackbar(
            message = ev.message,
            actionLabel = actionLabel,
            duration = if (actionLabel != null) SnackbarDuration.Long else SnackbarDuration.Short,
        )
        if (result == SnackbarResult.ActionPerformed) {
            when {
                ev.canUndoTrash -> vm.undoLastTrash()
                ev.canUndoMerge -> vm.undoLastFaceMerge()
            }
        }
        vm.clearSnackbar()
    }

    val openedAlbum = state.activeAlbum
    val openedPlace = state.activePlace
    val openedPerson = state.activePerson
    BackHandler(enabled = selectionMode || openedAlbum != null || openedPlace != null || openedPerson != null) {
        when {
            selectionMode -> vm.clearSelection()
            openedAlbum != null -> vm.openAlbum(null)
            openedPlace != null -> vm.openPlace(null)
            openedPerson != null -> vm.openPersonCluster(null)
        }
    }

    val showMemories = state.viewMode == PhotosViewMode.TIMELINE &&
        state.memories.isNotEmpty() &&
        state.filter == MediaFilter.ALL
    val showDeviceStrip = state.viewMode == PhotosViewMode.TIMELINE &&
        state.showLocalDeviceMedia &&
        state.localMedia.isNotEmpty()
    val headerSlotCount = (if (showMemories) 1 else 0) + (if (showDeviceStrip) 1 else 0)
    val sectionAnchorList = remember(state.sections, headerSlotCount) {
        val anchors = mutableListOf<Triple<Int, String, Int>>()
        var idx = headerSlotCount
        var cumulativeItems = 0
        for (section in state.sections) {
            anchors += Triple(idx, section.monthLabel, cumulativeItems)
            idx += 1 + section.items.size
            cumulativeItems += section.items.size
        }
        anchors
    }
    val totalTimelineItems = remember(state.sections) {
        state.sections.sumOf { it.items.size }.coerceAtLeast(1)
    }
    val anchorBySectionKey = remember(state.sections, headerSlotCount) {
        val map = LinkedHashMap<String, Int>()
        var idx = headerSlotCount
        for (section in state.sections) {
            map[section.key] = idx
            idx += 1 + section.items.size
        }
        map
    }

    var scrubberDragging by remember { mutableStateOf(false) }
    var scrubberMonthLabel by remember { mutableStateOf("") }
    var scrubberFraction by remember { mutableFloatStateOf(0f) }
    var gridHeightPx by remember { mutableIntStateOf(1) }

    LaunchedEffect(gridState.firstVisibleItemIndex, sectionAnchorList, totalTimelineItems, scrubberDragging) {
        if (scrubberDragging || sectionAnchorList.size < 2) return@LaunchedEffect
        val visible = gridState.firstVisibleItemIndex
        val pos = sectionAnchorList.indexOfLast { it.first <= visible }.coerceAtLeast(0)
        val cumItems = sectionAnchorList[pos].third
        scrubberFraction = (cumItems.toFloat() / totalTimelineItems.toFloat()).coerceIn(0f, 1f)
    }

    val openImageForCurrentView: (Long, Long) -> Unit = { chatId, msgId ->
        val customAlbumId = openedAlbum?.takeIf { it.isCustom }?.id
        onOpenTimelineImage(chatId, msgId, customAlbumId)
    }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        snackbarHost = { SnackbarHost(snackbarHostState) },
        topBar = {
            when {
                selectionMode -> {
                    TopAppBar(
                        windowInsets = WindowInsets(0, 0, 0, 0),
                        title = {
                            Text(
                                text = stringResource(R.string.photos_selected_count, state.selectedIds.size),
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        },
                        navigationIcon = {
                            IconButton(onClick = vm::clearSelection) {
                                Icon(
                                    Icons.Filled.Close,
                                    contentDescription = stringResource(R.string.browser_action_clear_selection),
                                )
                            }
                        },
                        actions = {
                            IconButton(onClick = vm::starSelected) {
                                Icon(
                                    Icons.Filled.Star,
                                    contentDescription = stringResource(R.string.details_star),
                                    tint = MaterialTheme.colorScheme.primary,
                                )
                            }
                            IconButton(onClick = { showAddToAlbumDialog = true }) {
                                Icon(
                                    Icons.Filled.CollectionsBookmark,
                                    contentDescription = stringResource(R.string.photos_add_to_album),
                                )
                            }
                            IconButton(onClick = vm::saveSelectedToDownloads) {
                                Icon(
                                    Icons.Filled.Download,
                                    contentDescription = stringResource(R.string.photos_action_save),
                                )
                            }
                            IconButton(onClick = { vm.shareSelected(context) }) {
                                Icon(
                                    Icons.Filled.Share,
                                    contentDescription = stringResource(R.string.photos_action_share),
                                )
                            }
                            Box {
                                IconButton(onClick = { showSelectionMenu = true }) {
                                    Icon(Icons.Filled.MoreVert, contentDescription = null)
                                }
                                DropdownMenu(
                                    expanded = showSelectionMenu,
                                    onDismissRequest = { showSelectionMenu = false },
                                ) {
                                    DropdownMenuItem(
                                        text = { Text(stringResource(R.string.details_pin_offline)) },
                                        leadingIcon = { Icon(Icons.Filled.OfflinePin, contentDescription = null) },
                                        onClick = {
                                            showSelectionMenu = false
                                            vm.pinSelectedOffline()
                                        },
                                    )
                                    DropdownMenuItem(
                                        text = { Text(stringResource(R.string.photos_action_move)) },
                                        onClick = {
                                            showSelectionMenu = false
                                            showMovePicker = true
                                        },
                                    )
                                    DropdownMenuItem(
                                        text = { Text(stringResource(R.string.photos_move_to_vault)) },
                                        leadingIcon = { Icon(Icons.Filled.Lock, contentDescription = null) },
                                        onClick = {
                                            showSelectionMenu = false
                                            vm.moveSelectedToVault()
                                        },
                                    )
                                    if (openedAlbum != null && openedAlbum.isCustom) {
                                        DropdownMenuItem(
                                            text = { Text(stringResource(R.string.photos_remove_from_album)) },
                                            onClick = {
                                                showSelectionMenu = false
                                                vm.removeSelectedFromAlbum(openedAlbum.id)
                                            },
                                        )
                                    }
                                    DropdownMenuItem(
                                        text = {
                                            Text(
                                                stringResource(R.string.browser_action_delete),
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
                                            showSelectionMenu = false
                                            vm.trashSelected()
                                        },
                                    )
                                }
                            }
                        },
                        colors = TopAppBarDefaults.topAppBarColors(
                            containerColor = MaterialTheme.colorScheme.surface,
                            titleContentColor = MaterialTheme.colorScheme.onSurface,
                        ),
                    )
                }
                openedAlbum != null || openedPlace != null || openedPerson != null -> {
                    val title = openedAlbum?.title ?: openedPlace?.title ?: openedPerson?.displayName.orEmpty()
                    TopAppBar(
                        windowInsets = WindowInsets(0, 0, 0, 0),
                        title = {
                            Text(
                                text = title,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                fontWeight = FontWeight.Bold,
                            )
                        },
                        navigationIcon = {
                            IconButton(
                                onClick = {
                                    when {
                                        openedAlbum != null -> vm.openAlbum(null)
                                        openedPlace != null -> vm.openPlace(null)
                                        else -> vm.openPersonCluster(null)
                                    }
                                },
                            ) {
                                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(R.string.browser_back))
                            }
                        },
                        actions = {
                            if (openedPlace != null) {
                                IconButton(
                                    onClick = {
                                        runCatching {
                                            val uri = Uri.parse(
                                                "geo:${openedPlace.lat},${openedPlace.lng}?q=${openedPlace.lat},${openedPlace.lng}",
                                            )
                                            context.startActivity(
                                                Intent(Intent.ACTION_VIEW, uri).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                                            )
                                        }
                                    },
                                ) {
                                    Icon(Icons.Filled.Map, contentDescription = stringResource(R.string.photos_open_in_maps))
                                }
                            }
                            if (openedAlbum != null && openedAlbum.isCustom) {
                                IconButton(onClick = { confirmDeleteAlbum = openedAlbum }) {
                                    Icon(
                                        Icons.Filled.Delete,
                                        contentDescription = stringResource(R.string.photos_delete_album),
                                        tint = MaterialTheme.colorScheme.error,
                                    )
                                }
                                Box {
                                    IconButton(onClick = { showAlbumMenu = true }) {
                                        Icon(Icons.Filled.MoreVert, contentDescription = stringResource(R.string.browser_action_more))
                                    }
                                    DropdownMenu(
                                        expanded = showAlbumMenu,
                                        onDismissRequest = { showAlbumMenu = false },
                                    ) {
                                        DropdownMenuItem(
                                            text = { Text(stringResource(R.string.photos_rename_album)) },
                                            onClick = {
                                                showAlbumMenu = false
                                                renameAlbumTarget = openedAlbum
                                            },
                                        )
                                        if (openedAlbum.items.isNotEmpty()) {
                                            DropdownMenuItem(
                                                text = { Text(stringResource(R.string.photos_album_pick_cover)) },
                                                onClick = {
                                                    showAlbumMenu = false
                                                    pickCoverAlbumTarget = openedAlbum
                                                },
                                            )
                                        }
                                        listOf(
                                            AlbumSortOrder.NEWEST to R.string.photos_album_sort_newest,
                                            AlbumSortOrder.OLDEST to R.string.photos_album_sort_oldest,
                                            AlbumSortOrder.NAME_ASC to R.string.photos_album_sort_name,
                                        ).forEach { (sortOpt, labelRes) ->
                                            DropdownMenuItem(
                                                text = { Text(stringResource(labelRes)) },
                                                onClick = {
                                                    showAlbumMenu = false
                                                    vm.setAlbumSort(sortOpt)
                                                },
                                            )
                                        }
                                    }
                                }
                            }
                            IconButton(
                                onClick = {
                                    haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                    vm.cycleColumns()
                                },
                            ) {
                                Icon(Icons.Filled.GridView, contentDescription = stringResource(R.string.photos_density))
                            }
                        },
                    )
                }
                else -> {
                    var showOverflowMenu by remember { mutableStateOf(false) }
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(start = 16.dp, end = 4.dp, top = 12.dp, bottom = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = stringResource(R.string.photos_title),
                            style = TgTypography.Display.headlineSmall,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onBackground,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                        IconButton(
                            onClick = onOpenSearch,
                            modifier = Modifier.size(48.dp),
                        ) {
                            Icon(
                                Icons.Filled.Search,
                                contentDescription = stringResource(R.string.browser_search),
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        IconButton(
                            onClick = onOpenSettings,
                            modifier = Modifier.size(48.dp),
                        ) {
                            Surface(
                                shape = CircleShape,
                                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                                modifier = Modifier.size(34.dp),
                            ) {
                                Box(contentAlignment = Alignment.Center) {
                                    if (state.cloudSyncing) {
                                        CircularProgressIndicator(
                                            strokeWidth = 2.dp,
                                            color = MaterialTheme.colorScheme.primary,
                                            modifier = Modifier.size(18.dp),
                                        )
                                    } else {
                                        Icon(
                                            Icons.Filled.CloudDone,
                                            contentDescription = stringResource(R.string.home_sync_settings),
                                            tint = MaterialTheme.colorScheme.primary,
                                            modifier = Modifier.size(18.dp),
                                        )
                                    }
                                }
                            }
                        }
                        Box {
                            IconButton(
                                onClick = { showOverflowMenu = true },
                                modifier = Modifier.size(48.dp),
                            ) {
                                Icon(
                                    Icons.Filled.MoreVert,
                                    contentDescription = stringResource(R.string.browser_action_more),
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            DropdownMenu(
                                expanded = showOverflowMenu,
                                onDismissRequest = { showOverflowMenu = false },
                                containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                            ) {
                                DropdownMenuItem(
                                    text = { Text(stringResource(R.string.photos_library_hygiene)) },
                                    leadingIcon = { Icon(Icons.Filled.CleaningServices, contentDescription = null) },
                                    onClick = {
                                        showOverflowMenu = false
                                        showHygieneSheet = true
                                    },
                                )
                                DropdownMenuItem(
                                    text = { Text(stringResource(R.string.photos_similar_title)) },
                                    leadingIcon = { Icon(Icons.Filled.AutoAwesome, contentDescription = null) },
                                    onClick = {
                                        showOverflowMenu = false
                                        vm.scanSimilarShots()
                                    },
                                )
                                DropdownMenuItem(
                                    text = { Text(stringResource(R.string.photos_density)) },
                                    leadingIcon = { Icon(Icons.Filled.GridView, contentDescription = null) },
                                    onClick = {
                                        showOverflowMenu = false
                                        haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                        vm.cycleColumns()
                                    },
                                )
                            }
                        }
                    }
                }
            }
        },
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .background(MaterialTheme.colorScheme.background),
        ) {
            if (openedAlbum == null && openedPlace == null && openedPerson == null) {
                PhotosSegmentedTabs(
                    activeMode = state.viewMode,
                    onSelectMode = vm::setViewMode,
                )
                PhotosLiveBackupPill(
                    backupProgress = state.backupProgress,
                    totalCount = state.totalCount,
                    onOpenAutoBackup = onOpenAutoBackup,
                    onFreeUpSpace = onOpenFreeUpSpace,
                )
            }

            when {
                openedAlbum != null -> {
                    SimpleMediaGrid(
                        items = openedAlbum.items,
                        columns = state.columns,
                        selectedIds = state.selectedIds,
                        videoDurations = state.videoDurations,
                        onColumnsChanged = { cols ->
                            vm.setColumns(cols)
                            hudTrigger++
                        },
                        onRequestThumb = vm::requestThumbnail,
                        onRequestVideoDuration = vm::ensureVideoDuration,
                        onItemClick = { item ->
                            if (selectionMode) {
                                vm.toggleSelect(item.chatId, item.messageId)
                            } else {
                                vm.openMedia(item, openImageForCurrentView, onOpenVideo)
                            }
                        },
                        onItemLongClick = { item ->
                            haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                            vm.toggleSelect(item.chatId, item.messageId)
                        },
                        onSelectItem = { cId, mId -> vm.selectItem(cId, mId) },
                        zoomHudLabel = stringResource(R.string.photos_grid_hud_cols, state.columns),
                        showZoomHud = showZoomHud,
                    )
                }
                openedPlace != null -> {
                    SimpleMediaGrid(
                        items = openedPlace.items,
                        columns = state.columns,
                        selectedIds = state.selectedIds,
                        videoDurations = state.videoDurations,
                        onColumnsChanged = { cols ->
                            vm.setColumns(cols)
                            hudTrigger++
                        },
                        onRequestThumb = vm::requestThumbnail,
                        onRequestVideoDuration = vm::ensureVideoDuration,
                        onItemClick = { item ->
                            if (selectionMode) {
                                vm.toggleSelect(item.chatId, item.messageId)
                            } else {
                                vm.openMedia(item, openImageForCurrentView, onOpenVideo)
                            }
                        },
                        onItemLongClick = { item ->
                            haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                            vm.toggleSelect(item.chatId, item.messageId)
                        },
                        onSelectItem = { cId, mId -> vm.selectItem(cId, mId) },
                        zoomHudLabel = stringResource(R.string.photos_grid_hud_cols, state.columns),
                        showZoomHud = showZoomHud,
                    )
                }
                openedPerson != null -> {
                    SimpleMediaGrid(
                        items = openedPerson.mediaItems,
                        columns = state.columns,
                        selectedIds = state.selectedIds,
                        videoDurations = state.videoDurations,
                        onColumnsChanged = { cols ->
                            vm.setColumns(cols)
                            hudTrigger++
                        },
                        onRequestThumb = vm::requestThumbnail,
                        onRequestVideoDuration = vm::ensureVideoDuration,
                        onItemClick = { item ->
                            if (selectionMode) {
                                vm.toggleSelect(item.chatId, item.messageId)
                            } else {
                                vm.openMedia(item, openImageForCurrentView, onOpenVideo)
                            }
                        },
                        onItemLongClick = { item ->
                            haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                            vm.toggleSelect(item.chatId, item.messageId)
                        },
                        onSelectItem = { cId, mId -> vm.selectItem(cId, mId) },
                        zoomHudLabel = stringResource(R.string.photos_grid_hud_cols, state.columns),
                        showZoomHud = showZoomHud,
                    )
                }
                state.viewMode == PhotosViewMode.ALBUMS -> {
                    AlbumsGridView(
                        albums = state.albums,
                        onOpenAlbum = { vm.openAlbum(it) },
                        onCreateAlbum = { showCreateAlbumDialog = true },
                    )
                }
                state.viewMode == PhotosViewMode.PEOPLE -> {
                    PeoplePetsGridView(
                        clusters = state.peopleClusters,
                        scanningFaces = state.scanningFaces,
                        onOpenCluster = { vm.openPersonCluster(it.clusterId) },
                        onRenameCluster = vm::renamePersonCluster,
                        onMergeClusters = vm::mergePersonClusters,
                        onScanFacesNow = vm::scanFacesNow,
                    )
                }
                state.viewMode == PhotosViewMode.PLACES -> {
                    if (placesMapMode) {
                        PlacesSlippyMapView(
                            places = state.places,
                            allGeotaggedMedia = state.geotaggedMedia,
                            scanningExif = state.scanningExif,
                            allowExternalMapTiles = allowExternalMapTiles,
                            onSetAllowExternalMapTiles = vm::setAllowExternalMapTiles,
                            onScanExif = vm::scanLocalExifLocations,
                            onSwitchToList = { placesMapMode = false },
                            onOpenMedia = { item -> vm.openMedia(item, openImageForCurrentView, onOpenVideo) },
                            onOpenPlace = { vm.openPlace(it) },
                        )
                    } else {
                        Column(modifier = Modifier.fillMaxSize()) {
                            Row(
                                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
                                horizontalArrangement = Arrangement.End,
                            ) {
                                TextButton(onClick = { placesMapMode = true }) {
                                    Icon(Icons.Filled.Map, contentDescription = null, modifier = Modifier.size(16.dp))
                                    Spacer(Modifier.width(6.dp))
                                    Text(stringResource(R.string.places_interactive_map))
                                }
                            }
                            PlacesGridView(
                                places = state.places,
                                scanningExif = state.scanningExif,
                                onScanExif = vm::scanLocalExifLocations,
                                onOpenPlace = { vm.openPlace(it) },
                            )
                        }
                    }
                }
                else -> {
                    // TIMELINE mode
                    LazyRow(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        contentPadding = PaddingValues(vertical = 4.dp),
                    ) {
                        item(key = "device_media_toggle") {
                            FilterChip(
                                selected = state.showLocalDeviceMedia,
                                onClick = {
                                    if (!state.showLocalDeviceMedia && !LocalMediaScanner.hasMediaReadPermission(context)) {
                                        val perms = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                                            arrayOf(
                                                Manifest.permission.READ_MEDIA_IMAGES,
                                                Manifest.permission.READ_MEDIA_VIDEO,
                                            )
                                        } else {
                                            arrayOf(Manifest.permission.READ_EXTERNAL_STORAGE)
                                        }
                                        mediaPermLauncher.launch(perms)
                                    } else {
                                        vm.setShowDeviceMedia(!state.showLocalDeviceMedia)
                                    }
                                },
                                leadingIcon = {
                                    Icon(
                                        Icons.Filled.PhoneAndroid,
                                        contentDescription = null,
                                        modifier = Modifier.size(16.dp),
                                    )
                                },
                                label = { Text(stringResource(R.string.photos_device_media)) },
                                shape = TgShapes.Pill,
                                colors = FilterChipDefaults.filterChipColors(
                                    selectedContainerColor = MaterialTheme.colorScheme.primaryContainer,
                                    selectedLabelColor = MaterialTheme.colorScheme.onPrimaryContainer,
                                    containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                                    labelColor = MaterialTheme.colorScheme.onSurface,
                                ),
                                border = if (state.showLocalDeviceMedia) null else {
                                    FilterChipDefaults.filterChipBorder(
                                        enabled = true,
                                        selected = false,
                                        borderColor = MaterialTheme.colorScheme.outlineVariant,
                                    )
                                },
                                modifier = Modifier.heightIn(min = 48.dp),
                            )
                        }
                        items(TimelineZoomLevel.entries, key = { "z_${it.name}" }) { zLevel ->
                            val zLabelRes = when (zLevel) {
                                TimelineZoomLevel.DAY -> R.string.photos_zoom_day
                                TimelineZoomLevel.MONTH -> R.string.photos_zoom_month
                                TimelineZoomLevel.YEAR -> R.string.photos_zoom_year
                            }
                            val zSelected = state.zoomLevel == zLevel
                            FilterChip(
                                selected = zSelected,
                                onClick = { vm.setZoomLevel(zLevel) },
                                label = { Text(stringResource(zLabelRes)) },
                                shape = TgShapes.Pill,
                                colors = FilterChipDefaults.filterChipColors(
                                    selectedContainerColor = MaterialTheme.colorScheme.primaryContainer,
                                    selectedLabelColor = MaterialTheme.colorScheme.onPrimaryContainer,
                                    containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                                    labelColor = MaterialTheme.colorScheme.onSurfaceVariant,
                                ),
                                border = if (zSelected) null else {
                                    FilterChipDefaults.filterChipBorder(
                                        enabled = true,
                                        selected = false,
                                        borderColor = MaterialTheme.colorScheme.outlineVariant,
                                    )
                                },
                                modifier = Modifier.heightIn(min = 48.dp),
                            )
                        }
                        if (state.sections.size >= 2) {
                            item(key = "jump_month") {
                                FilterChip(
                                    selected = false,
                                    onClick = { showMonthJump = true },
                                    leadingIcon = {
                                        Icon(
                                            Icons.Filled.CalendarMonth,
                                            contentDescription = null,
                                            modifier = Modifier.size(16.dp),
                                        )
                                    },
                                    label = { Text(stringResource(R.string.photos_jump_month_btn)) },
                                    shape = TgShapes.Pill,
                                    colors = FilterChipDefaults.filterChipColors(
                                        containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                                        labelColor = MaterialTheme.colorScheme.onSurface,
                                    ),
                                    border = FilterChipDefaults.filterChipBorder(
                                        enabled = true,
                                        selected = false,
                                        borderColor = MaterialTheme.colorScheme.outlineVariant,
                                    ),
                                    modifier = Modifier.heightIn(min = 48.dp),
                                )
                            }
                        }
                        items(MediaFilter.entries, key = { it.name }) { filter ->
                            val labelRes = when (filter) {
                                MediaFilter.ALL -> R.string.photos_filter_all
                                MediaFilter.PHOTOS -> R.string.photos_filter_photos
                                MediaFilter.VIDEOS -> R.string.photos_filter_videos
                                MediaFilter.FAVORITES -> R.string.photos_filter_favorites
                                MediaFilter.OFFLINE -> R.string.photos_filter_offline
                            }
                            val selected = state.filter == filter
                            FilterChip(
                                selected = selected,
                                onClick = { vm.setFilter(filter) },
                                label = { Text(stringResource(labelRes)) },
                                shape = TgShapes.Pill,
                                colors = FilterChipDefaults.filterChipColors(
                                    selectedContainerColor = MaterialTheme.colorScheme.primaryContainer,
                                    selectedLabelColor = MaterialTheme.colorScheme.onPrimaryContainer,
                                    containerColor = MaterialTheme.colorScheme.surfaceContainer,
                                    labelColor = MaterialTheme.colorScheme.onSurfaceVariant,
                                ),
                                border = if (selected) null else {
                                    FilterChipDefaults.filterChipBorder(
                                        enabled = true,
                                        selected = false,
                                        borderColor = MaterialTheme.colorScheme.outlineVariant,
                                    )
                                },
                                modifier = Modifier.heightIn(min = 48.dp),
                            )
                        }
                    }

                    PullToRefreshBox(
                        isRefreshing = state.isRefreshing,
                        onRefresh = vm::refresh,
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxWidth(),
                    ) {
                        if (state.sections.isEmpty()) {
                            Box(
                                modifier = Modifier.fillMaxSize(),
                                contentAlignment = Alignment.Center,
                            ) {
                                EditorialEmptyState(
                                    icon = Icons.Filled.PhotoLibrary,
                                    title = stringResource(R.string.photos_empty_title),
                                    description = stringResource(R.string.photos_empty_desc),
                                )
                            }
                        } else {
                            val gridFlatKeys = remember(state.sections, headerSlotCount) {
                                buildList<Pair<Long, Long>?> {
                                    repeat(headerSlotCount) { add(null) }
                                    for (section in state.sections) {
                                        add(null)
                                        for (entry in section.items) {
                                            add(entry.chatId to entry.messageId)
                                        }
                                    }
                                }
                            }
                            val zoomLabelRes = when (state.zoomLevel) {
                                TimelineZoomLevel.DAY -> R.string.photos_zoom_day
                                TimelineZoomLevel.MONTH -> R.string.photos_zoom_month
                                TimelineZoomLevel.YEAR -> R.string.photos_zoom_year
                            }

                            Box(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .onSizeChanged { gridHeightPx = it.height.coerceAtLeast(1) }
                                    .pinchToAdjustColumns(
                                        currentColumns = { state.columns },
                                        onColumnsChanged = { cols ->
                                            vm.setColumns(cols)
                                            hudTrigger++
                                        },
                                        onCrossMinBound = {
                                            if (state.zoomLevel != TimelineZoomLevel.DAY) {
                                                val nextZoom = if (state.zoomLevel == TimelineZoomLevel.YEAR) {
                                                    TimelineZoomLevel.MONTH
                                                } else {
                                                    TimelineZoomLevel.DAY
                                                }
                                                vm.setZoomLevel(nextZoom, applySuggestedColumns = false)
                                                hudTrigger++
                                            }
                                        },
                                        onCrossMaxBound = {
                                            if (state.zoomLevel != TimelineZoomLevel.YEAR) {
                                                val nextZoom = if (state.zoomLevel == TimelineZoomLevel.DAY) {
                                                    TimelineZoomLevel.MONTH
                                                } else {
                                                    TimelineZoomLevel.YEAR
                                                }
                                                vm.setZoomLevel(nextZoom, applySuggestedColumns = false)
                                                hudTrigger++
                                            }
                                        },
                                    )
                                    .dragSelectGridItems(
                                        gridState = gridState,
                                        selectionActive = selectionMode,
                                        itemKeyAtIndex = { idx -> gridFlatKeys.getOrNull(idx) },
                                        onSetSelected = { (cId, mId), select ->
                                            if (select) vm.selectItem(cId, mId)
                                        },
                                    ),
                            ) {
                                LazyVerticalGrid(
                                    state = gridState,
                                    columns = GridCells.Fixed(state.columns),
                                    contentPadding = PaddingValues(
                                        start = 4.dp,
                                        end = 4.dp,
                                        top = 4.dp,
                                        bottom = 24.dp,
                                    ),
                                    horizontalArrangement = Arrangement.spacedBy(2.dp),
                                    verticalArrangement = Arrangement.spacedBy(2.dp),
                                    modifier = Modifier.fillMaxSize(),
                                ) {
                                    if (showMemories) {
                                        item(span = { GridItemSpan(maxLineSpan) }, key = "memories_strip") {
                                            MemoriesStrip(
                                                memories = state.memories,
                                                onOpenMemory = { mem -> activeMemory = mem },
                                            )
                                        }
                                    }

                                    if (showDeviceStrip) {
                                        item(span = { GridItemSpan(maxLineSpan) }, key = "device_hybrid_strip") {
                                            DeviceMediaHybridStrip(
                                                localMedia = state.localMedia,
                                                onDeleteSyncedFromDevice = { target ->
                                                    if (target.matchedCloudKey != null) {
                                                        val sender = LocalMediaScanner.createVerifiedDeleteRequest(
                                                            context,
                                                            listOf(target),
                                                        )
                                                        if (sender != null) {
                                                            localDeleteLauncher.launch(
                                                                IntentSenderRequest.Builder(sender).build(),
                                                            )
                                                        } else {
                                                            LocalMediaScanner.deleteVerifiedLegacy(context, listOf(target))
                                                            vm.refreshLocalMedia()
                                                        }
                                                    }
                                                },
                                            )
                                        }
                                    }

                                    for (section in state.sections) {
                                        item(
                                            span = { GridItemSpan(maxLineSpan) },
                                            key = "header_${section.key}",
                                        ) {
                                            val allInDaySelected = section.items.isNotEmpty() &&
                                                section.items.all { (it.chatId to it.messageId) in state.selectedIds }
                                            Row(
                                                modifier = Modifier
                                                    .fillMaxWidth()
                                                    .padding(horizontal = 12.dp, vertical = 6.dp),
                                                horizontalArrangement = Arrangement.SpaceBetween,
                                                verticalAlignment = Alignment.CenterVertically,
                                            ) {
                                                Text(
                                                    text = "${section.label} · ${section.items.size}",
                                                    style = TgTypography.Display.titleSmall,
                                                    color = MaterialTheme.colorScheme.onBackground,
                                                    fontWeight = FontWeight.SemiBold,
                                                )
                                                TextButton(
                                                    onClick = {
                                                        haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                                        vm.selectSection(section)
                                                    },
                                                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
                                                ) {
                                                    Text(
                                                        text = if (allInDaySelected) {
                                                            stringResource(R.string.photos_deselect_day)
                                                        } else {
                                                            stringResource(R.string.photos_select_day)
                                                        },
                                                        style = TgTypography.Caption,
                                                    )
                                                }
                                            }
                                        }

                                        items(
                                            items = section.items,
                                            key = { "media_${it.chatId}_${it.messageId}" },
                                            contentType = { "timeline_media_tile" },
                                        ) { item ->
                                            val key = item.chatId to item.messageId
                                            val isSelected = key in state.selectedIds
                                            val isVideo = classifyFile(item.mimeType, item.fileName) == FileBucket.VIDEOS
                                            if (isVideo) {
                                                LaunchedEffect(key) {
                                                    vm.ensureVideoDuration(item)
                                                }
                                            }
                                            MediaGridTile(
                                                item = item,
                                                isSelected = isSelected,
                                                durationLabel = state.videoDurations[key],
                                                onRequestThumb = { vm.requestThumbnail(item) },
                                                onClick = {
                                                    if (selectionMode) {
                                                        vm.toggleSelect(item.chatId, item.messageId)
                                                    } else {
                                                        vm.openMedia(item, openImageForCurrentView, onOpenVideo)
                                                    }
                                                },
                                                onLongClick = {
                                                    haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                                                    vm.toggleSelect(item.chatId, item.messageId)
                                                },
                                            )
                                        }
                                    }
                                }

                                if (sectionAnchorList.size >= 3) {
                                    Box(
                                        modifier = Modifier
                                            .align(Alignment.CenterEnd)
                                            .fillMaxHeight()
                                            .width(28.dp)
                                            .pointerInput(sectionAnchorList, gridHeightPx) {
                                                detectVerticalDragGestures(
                                                    onDragStart = { offset ->
                                                        scrubberDragging = true
                                                        val f = (offset.y / gridHeightPx.toFloat()).coerceIn(0f, 1f)
                                                        scrubberFraction = f
                                                        val targetCum = (f * totalTimelineItems).toInt()
                                                        val pos = sectionAnchorList.indexOfLast { it.third <= targetCum }
                                                            .coerceIn(0, sectionAnchorList.lastIndex)
                                                        val anchor = sectionAnchorList[pos]
                                                        scrubberMonthLabel = anchor.second
                                                        scope.launch { gridState.scrollToItem(anchor.first) }
                                                    },
                                                    onVerticalDrag = { change, _ ->
                                                        val f = (change.position.y / gridHeightPx.toFloat()).coerceIn(0f, 1f)
                                                        scrubberFraction = f
                                                        val targetCum = (f * totalTimelineItems).toInt()
                                                        val pos = sectionAnchorList.indexOfLast { it.third <= targetCum }
                                                            .coerceIn(0, sectionAnchorList.lastIndex)
                                                        val anchor = sectionAnchorList[pos]
                                                        scrubberMonthLabel = anchor.second
                                                        scope.launch { gridState.scrollToItem(anchor.first) }
                                                        change.consume()
                                                    },
                                                    onDragEnd = { scrubberDragging = false },
                                                    onDragCancel = { scrubberDragging = false },
                                                )
                                            },
                                    ) {
                                        Box(
                                            modifier = Modifier
                                                .align(Alignment.TopEnd)
                                                .offset {
                                                    IntOffset(
                                                        x = (-4).dp.roundToPx(),
                                                        y = (
                                                            scrubberFraction * (gridHeightPx - 48.dp.roundToPx())
                                                                .coerceAtLeast(1)
                                                            ).roundToInt(),
                                                    )
                                                }
                                                .width(6.dp)
                                                .height(36.dp)
                                                .clip(RoundedCornerShape(3.dp))
                                                .background(
                                                    MaterialTheme.colorScheme.primary.copy(
                                                        alpha = if (scrubberDragging) 0.9f else 0.45f,
                                                    ),
                                                ),
                                        )
                                    }

                                    if (scrubberDragging && scrubberMonthLabel.isNotEmpty()) {
                                        Box(
                                            modifier = Modifier
                                                .align(Alignment.TopEnd)
                                                .offset {
                                                    IntOffset(
                                                        x = (-44).dp.roundToPx(),
                                                        y = (
                                                            scrubberFraction * (gridHeightPx - 56.dp.roundToPx())
                                                                .coerceAtLeast(1)
                                                            ).roundToInt(),
                                                    )
                                                }
                                                .clip(RoundedCornerShape(16.dp))
                                                .background(MaterialTheme.colorScheme.primaryContainer)
                                                .padding(horizontal = 14.dp, vertical = 8.dp),
                                        ) {
                                            Text(
                                                text = scrubberMonthLabel,
                                                style = TgTypography.Display.labelLarge,
                                                color = MaterialTheme.colorScheme.onPrimaryContainer,
                                                fontWeight = FontWeight.Bold,
                                            )
                                        }
                                    }
                                }

                                ZoomColumnsHudOverlay(
                                    label = stringResource(
                                        R.string.photos_zoom_hud_cols,
                                        stringResource(zoomLabelRes),
                                        state.columns,
                                    ),
                                    visible = showZoomHud,
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    if (showMonthJump) {
        MonthJumpSheet(
            sections = state.sections,
            anchorBySectionKey = anchorBySectionKey,
            onSelectSectionAnchor = { anchor ->
                scope.launch { gridState.scrollToItem(anchor) }
            },
            onDismiss = { showMonthJump = false },
        )
    }

    if (showAddToAlbumDialog) {
        AddToAlbumDialog(
            customAlbums = state.customAlbums,
            onPickAlbum = { albumId ->
                showAddToAlbumDialog = false
                vm.addSelectedToAlbum(albumId)
            },
            onCreateAndAdd = { name ->
                showAddToAlbumDialog = false
                vm.createAlbum(name, addSelection = true)
            },
            onDismiss = { showAddToAlbumDialog = false },
        )
    }

    if (showCreateAlbumDialog) {
        CreateAlbumDialog(
            onCreate = { name ->
                showCreateAlbumDialog = false
                vm.createAlbum(name, addSelection = false)
            },
            onDismiss = { showCreateAlbumDialog = false },
        )
    }

    if (showMovePicker) {
        MoveToFolderSheet(
            isCopy = false,
            loadFolders = { vm.listFoldersForMove() },
            loadSubfolders = { cId -> vm.loadSubfoldersForChat(cId) },
            onCreateSubfolder = { cId, path -> vm.createSubfolderInChat(cId, path) },
            onConfirm = { targetChatId, targetVirtualPath ->
                showMovePicker = false
                vm.moveSelectedToFolder(targetChatId, targetVirtualPath)
            },
            onDismiss = { showMovePicker = false },
        )
    }

    if (showHygieneSheet) {
        LibraryHygieneSheet(
            media = state.allMedia,
            onTrashItems = vm::trashCustomList,
            onOpenFreeUpSpace = onOpenFreeUpSpace,
            onOpenSmartRules = onOpenSmartRules,
            onScanSimilar = vm::scanSimilarShots,
            onOpenMedia = { item ->
                showHygieneSheet = false
                vm.openMedia(item, openImageForCurrentView, onOpenVideo)
            },
            onDismiss = { showHygieneSheet = false },
        )
    }

    activeMemory?.let { mem ->
        MemoryStoryViewer(
            memory = mem,
            resolveFullMediaPath = { item -> vm.resolveStoryLocalPath(item) },
            onOpenMedia = { lead -> vm.openMedia(lead, openImageForCurrentView, onOpenVideo) },
            onSaveAsAlbum = { vm.saveMemoryAsAlbum(mem) },
            onDismiss = { activeMemory = null },
        )
    }

    if (state.similarScanRunning || state.similarGroups != null) {
        SimilarShotsDialog(
            scanning = state.similarScanRunning,
            groups = state.similarGroups,
            onTrashSelectedDuplicates = vm::trashSimilarKeeping,
            onDismiss = vm::dismissSimilarShots,
        )
    }

    confirmDeleteAlbum?.let { alb ->
        AlertDialog(
            onDismissRequest = { confirmDeleteAlbum = null },
            shape = TgShapes.XXLarge,
            containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
            title = { Text(stringResource(R.string.photos_delete_album_title)) },
            text = { Text(stringResource(R.string.photos_delete_album_msg, alb.title)) },
            confirmButton = {
                TextButton(
                    onClick = {
                        vm.deleteCustomAlbum(alb.id)
                        confirmDeleteAlbum = null
                    },
                    modifier = Modifier.heightIn(min = 48.dp),
                ) {
                    Text(stringResource(R.string.browser_action_delete), color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = {
                TextButton(
                    onClick = { confirmDeleteAlbum = null },
                    modifier = Modifier.heightIn(min = 48.dp),
                ) { Text(stringResource(R.string.browser_cancel)) }
            },
        )
    }

    renameAlbumTarget?.let { alb ->
        var nameDraft by remember(alb) { mutableStateOf(alb.title) }
        AlertDialog(
            onDismissRequest = { renameAlbumTarget = null },
            shape = TgShapes.XXLarge,
            containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
            title = { Text(stringResource(R.string.photos_rename_album)) },
            text = {
                OutlinedTextField(
                    value = nameDraft,
                    onValueChange = { nameDraft = it },
                    placeholder = { Text(stringResource(R.string.photos_rename_album_hint)) },
                    singleLine = true,
                    shape = TgShapes.Large,
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                    keyboardActions = KeyboardActions(
                        onDone = {
                            if (nameDraft.trim().isNotEmpty()) {
                                vm.renameCustomAlbum(alb.id, nameDraft)
                                renameAlbumTarget = null
                            }
                        },
                    ),
                    modifier = Modifier.fillMaxWidth(),
                )
            },
            confirmButton = {
                TextButton(
                    enabled = nameDraft.trim().isNotEmpty(),
                    onClick = {
                        vm.renameCustomAlbum(alb.id, nameDraft)
                        renameAlbumTarget = null
                    },
                    modifier = Modifier.heightIn(min = 48.dp),
                ) { Text(stringResource(R.string.photos_action_save)) }
            },
            dismissButton = {
                TextButton(
                    onClick = { renameAlbumTarget = null },
                    modifier = Modifier.heightIn(min = 48.dp),
                ) { Text(stringResource(R.string.browser_cancel)) }
            },
        )
    }

    pickCoverAlbumTarget?.let { alb ->
        AlertDialog(
            onDismissRequest = { pickCoverAlbumTarget = null },
            shape = TgShapes.XXLarge,
            containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
            title = { Text(stringResource(R.string.photos_album_pick_cover)) },
            text = {
                LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(alb.items.take(30), key = { "${it.chatId}_${it.messageId}" }) { candidate ->
                        val tf = remember(candidate.thumbnailPath) {
                            candidate.thumbnailPath?.let(::File)?.takeIf { it.isFile && it.length() > 0L }
                        }
                        Box(
                            modifier = Modifier
                                .size(68.dp)
                                .clip(TgShapes.Medium)
                                .border(1.dp, MaterialTheme.colorScheme.outlineVariant, TgShapes.Medium)
                                .background(MaterialTheme.colorScheme.surfaceContainer)
                                .clickable {
                                    vm.setAlbumCover(alb.id, candidate.chatId, candidate.messageId)
                                    pickCoverAlbumTarget = null
                                },
                            contentAlignment = Alignment.Center,
                        ) {
                            if (tf != null) {
                                AsyncImage(
                                    model = tf,
                                    contentDescription = candidate.fileName,
                                    contentScale = ContentScale.Crop,
                                    modifier = Modifier.fillMaxSize(),
                                )
                            } else {
                                Icon(Icons.Filled.Image, contentDescription = null)
                            }
                        }
                    }
                }
            },
            confirmButton = {},
            dismissButton = {
                TextButton(
                    onClick = { pickCoverAlbumTarget = null },
                    modifier = Modifier.heightIn(min = 48.dp),
                ) { Text(stringResource(R.string.browser_cancel)) }
            },
        )
    }
}

@Composable
private fun PhotosLiveBackupPill(
    backupProgress: com.tgdrive.core.download.BackupProgressSnapshot,
    totalCount: Int,
    onOpenAutoBackup: () -> Unit,
    onFreeUpSpace: () -> Unit,
) {
    val openBackupCd = stringResource(R.string.photos_backup_open_desc)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 4.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Surface(
            shape = TgShapes.Pill,
            color = if (backupProgress.active) {
                MaterialTheme.colorScheme.primaryContainer
            } else {
                MaterialTheme.colorScheme.surfaceContainerHigh
            },
            border = if (backupProgress.active) null else BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
            modifier = Modifier
                .heightIn(min = 48.dp)
                .clip(TgShapes.Pill)
                .semantics { contentDescription = openBackupCd }
                .clickable(role = Role.Button, onClick = onOpenAutoBackup),
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                if (backupProgress.active) {
                    CircularProgressIndicator(
                        strokeWidth = 2.dp,
                        modifier = Modifier.size(14.dp),
                        color = MaterialTheme.colorScheme.onPrimaryContainer,
                    )
                    Text(
                        text = backupProgress.label.ifBlank { stringResource(R.string.photos_backup_synced_pill) },
                        style = TgTypography.Tabular,
                        color = MaterialTheme.colorScheme.onPrimaryContainer,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                } else {
                    Icon(
                        Icons.Filled.CloudDone,
                        contentDescription = null,
                        modifier = Modifier.size(14.dp),
                        tint = MaterialTheme.colorScheme.tertiary,
                    )
                    Text(
                        text = "${stringResource(R.string.photos_backup_synced_pill)} · $totalCount",
                        style = TgTypography.Tabular,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        fontWeight = FontWeight.Medium,
                    )
                }
            }
        }
        Surface(
            shape = TgShapes.Pill,
            color = MaterialTheme.colorScheme.surfaceContainerHigh,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
            modifier = Modifier
                .heightIn(min = 48.dp)
                .clip(TgShapes.Pill)
                .clickable(role = Role.Button, onClick = onFreeUpSpace),
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Icon(
                    Icons.Filled.CleaningServices,
                    contentDescription = null,
                    modifier = Modifier.size(14.dp),
                    tint = MaterialTheme.colorScheme.primary,
                )
                Text(
                    text = stringResource(R.string.photos_backup_free_up),
                    style = TgTypography.Caption,
                    color = MaterialTheme.colorScheme.onSurface,
                    fontWeight = FontWeight.SemiBold,
                )
            }
        }
    }
}

@Composable
private fun PhotosSegmentedTabs(
    activeMode: PhotosViewMode,
    onSelectMode: (PhotosViewMode) -> Unit,
) {
    Surface(
        shape = TgShapes.XLarge,
        color = MaterialTheme.colorScheme.surfaceContainer,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 4.dp),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(4.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            PhotosViewMode.entries.forEach { mode ->
                val selected = activeMode == mode
                val label = when (mode) {
                    PhotosViewMode.TIMELINE -> stringResource(R.string.photos_tab_timeline)
                    PhotosViewMode.ALBUMS -> stringResource(R.string.photos_tab_albums)
                    PhotosViewMode.PEOPLE -> stringResource(R.string.photos_tab_people)
                    PhotosViewMode.PLACES -> stringResource(R.string.photos_tab_places)
                }
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 48.dp)
                        .clip(TgShapes.Large)
                        .background(
                            if (selected) MaterialTheme.colorScheme.primaryContainer else Color.Transparent,
                        )
                        .clickable { onSelectMode(mode) }
                        .padding(vertical = 8.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = label,
                        style = TgTypography.Display.labelLarge,
                        fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                        color = if (selected) {
                            MaterialTheme.colorScheme.onPrimaryContainer
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        },
                    )
                }
            }
        }
    }
}

@Composable
private fun SimpleMediaGrid(
    items: List<FileCacheEntity>,
    columns: Int,
    selectedIds: Set<Pair<Long, Long>>,
    videoDurations: Map<Pair<Long, Long>, String>,
    onColumnsChanged: (Int) -> Unit = {},
    onRequestThumb: (FileCacheEntity) -> Unit = {},
    onRequestVideoDuration: (FileCacheEntity) -> Unit,
    onItemClick: (FileCacheEntity) -> Unit,
    onItemLongClick: (FileCacheEntity) -> Unit,
    onSelectItem: (Long, Long) -> Unit = { _, _ -> },
    zoomHudLabel: String = "",
    showZoomHud: Boolean = false,
) {
    if (items.isEmpty()) {
        Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            EditorialEmptyState(
                icon = Icons.Filled.PhotoLibrary,
                title = stringResource(R.string.photos_empty_title),
                description = stringResource(R.string.photos_empty_desc),
            )
        }
        return
    }
    val gridState = rememberLazyGridState()
    val selectionActive = selectedIds.isNotEmpty()
    Box(
        modifier = Modifier
            .fillMaxSize()
            .pinchToAdjustColumns(
                currentColumns = { columns },
                onColumnsChanged = onColumnsChanged,
            )
            .dragSelectGridItems(
                gridState = gridState,
                selectionActive = selectionActive,
                itemKeyAtIndex = { idx -> items.getOrNull(idx)?.let { it.chatId to it.messageId } },
                onSetSelected = { (cId, mId), select ->
                    if (select) onSelectItem(cId, mId)
                },
            ),
    ) {
        LazyVerticalGrid(
            state = gridState,
            columns = GridCells.Fixed(columns),
            contentPadding = PaddingValues(4.dp),
            horizontalArrangement = Arrangement.spacedBy(2.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp),
            modifier = Modifier.fillMaxSize(),
        ) {
            items(
                items = items,
                key = { "sub_${it.chatId}_${it.messageId}" },
                contentType = { "sub_media_tile" },
            ) { item ->
                val key = item.chatId to item.messageId
                val isVideo = classifyFile(item.mimeType, item.fileName) == FileBucket.VIDEOS
                if (isVideo) {
                    LaunchedEffect(key) { onRequestVideoDuration(item) }
                }
                MediaGridTile(
                    item = item,
                    isSelected = key in selectedIds,
                    durationLabel = videoDurations[key],
                    onRequestThumb = { onRequestThumb(item) },
                    onClick = { onItemClick(item) },
                    onLongClick = { onItemLongClick(item) },
                )
            }
        }
        SimpleFastScrollBar(
            gridState = gridState,
            itemCount = items.size,
            labelForIndex = { idx -> items.getOrNull(idx)?.fileName.orEmpty() },
        )
        ZoomColumnsHudOverlay(
            label = zoomHudLabel,
            visible = showZoomHud && zoomHudLabel.isNotBlank(),
        )
    }
}

@Composable
private fun MemoriesStrip(
    memories: List<MemoryHighlight>,
    onOpenMemory: (MemoryHighlight) -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 8.dp),
    ) {
        Text(
            text = stringResource(R.string.photos_memories_title),
            style = TgTypography.Display.labelLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp),
        )
        LazyRow(
            contentPadding = PaddingValues(horizontal = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            items(memories, key = { it.title }) { mem ->
                val lead = mem.items.firstOrNull()
                val leadThumbFile = remember(lead?.thumbnailPath) {
                    lead?.thumbnailPath?.let(::File)?.takeIf { it.isFile && it.length() > 0L }
                }
                Box(
                    modifier = Modifier
                        .width(140.dp)
                        .height(172.dp)
                        .clip(TgShapes.XLarge)
                        .background(MaterialTheme.colorScheme.surfaceContainerHigh)
                        .border(1.dp, MaterialTheme.colorScheme.outlineVariant, TgShapes.XLarge)
                        .clickable { onOpenMemory(mem) },
                ) {
                    if (leadThumbFile != null) {
                        AsyncImage(
                            model = leadThumbFile,
                            contentDescription = mem.title,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier.fillMaxSize(),
                        )
                    } else {
                        Icon(
                            Icons.Filled.PhotoLibrary,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier
                                .align(Alignment.Center)
                                .size(36.dp),
                        )
                    }
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .background(
                                Brush.verticalGradient(
                                    colors = listOf(Color.Transparent, Color.Black.copy(alpha = 0.72f)),
                                ),
                            ),
                    )
                    Column(
                        modifier = Modifier
                            .align(Alignment.BottomStart)
                            .padding(10.dp),
                    ) {
                        Text(
                            text = mem.title,
                            style = TgTypography.Display.bodyMedium,
                            color = Color.White,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            text = stringResource(R.string.photos_memories_sub, mem.subtitle),
                            style = TgTypography.Tabular,
                            color = Color.White.copy(alpha = 0.85f),
                            maxLines = 1,
                        )
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun MediaGridTile(
    item: FileCacheEntity,
    isSelected: Boolean,
    durationLabel: String? = null,
    onRequestThumb: () -> Unit = {},
    onClick: () -> Unit,
    onLongClick: () -> Unit,
) {
    val context = LocalContext.current
    val isVideo = classifyFile(item.mimeType, item.fileName) == FileBucket.VIDEOS
    var loadFailed by remember(item.thumbnailPath) { mutableStateOf(false) }
    LaunchedEffect(item.chatId, item.messageId, item.thumbnailPath) {
        onRequestThumb()
    }
    val thumbRequest = remember(item.thumbnailPath, context) {
        item.thumbnailPath
            ?.takeIf { it.isNotBlank() && !it.endsWith(".tgethumb", ignoreCase = true) }
            ?.let { path ->
                ImageRequest.Builder(context)
                    .data(File(path))
                    .size(Size(360, 360))
                    .crossfade(false)
                    .build()
            }
    }
    Box(
        modifier = Modifier
            .aspectRatio(1f)
            .clip(if (isSelected) TgShapes.Large else TgShapes.Small)
            .background(MaterialTheme.colorScheme.surfaceContainer)
            .then(
                if (isSelected) {
                    Modifier.border(2.dp, MaterialTheme.colorScheme.primary, TgShapes.Large)
                } else {
                    Modifier
                },
            )
            .combinedClickable(onClick = onClick, onLongClick = onLongClick),
    ) {
        if (!loadFailed && thumbRequest != null) {
            AsyncImage(
                model = thumbRequest,
                contentDescription = item.fileName,
                contentScale = ContentScale.Crop,
                onError = {
                    loadFailed = true
                    onRequestThumb()
                },
                modifier = Modifier
                    .fillMaxSize()
                    .padding(if (isSelected) 4.dp else 0.dp),
            )
        } else {
            Box(
                modifier = Modifier.fillMaxSize(),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    Icons.Filled.Image,
                    contentDescription = item.fileName,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(28.dp),
                )
            }
        }

        if (isVideo) {
            Row(
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .padding(5.dp)
                    .clip(TgShapes.Medium)
                    .background(Color.Black.copy(alpha = 0.65f))
                    .padding(horizontal = if (durationLabel != null) 6.dp else 4.dp, vertical = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                Icon(
                    Icons.Filled.PlayArrow,
                    contentDescription = null,
                    tint = Color.White,
                    modifier = Modifier.size(12.dp),
                )
                if (!durationLabel.isNullOrBlank()) {
                    Text(
                        text = durationLabel,
                        style = TgTypography.Tabular,
                        fontSize = 10.sp,
                        color = Color.White,
                        fontWeight = FontWeight.Medium,
                    )
                }
            }
        }

        if (item.isStarred) {
            Icon(
                Icons.Filled.Star,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .padding(5.dp)
                    .size(16.dp),
            )
        }

        if (item.isPinnedOffline) {
            Icon(
                Icons.Filled.OfflinePin,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.tertiary,
                modifier = Modifier
                    .align(Alignment.BottomStart)
                    .padding(5.dp)
                    .size(16.dp),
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
                    .size(22.dp)
                    .clip(CircleShape)
                    .background(Color.White),
            )
        }
    }
}

@Composable
private fun DeviceMediaHybridStrip(
    localMedia: List<LocalDeviceMedia>,
    onDeleteSyncedFromDevice: (LocalDeviceMedia) -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 6.dp),
    ) {
        Text(
            text = "${stringResource(R.string.photos_source_device)} (${localMedia.size})",
            style = TgTypography.Display.titleSmall.copy(fontFeatureSettings = "tnum"),
            fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.colorScheme.onBackground,
            modifier = Modifier.padding(bottom = 6.dp),
        )
        LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            items(localMedia.take(50), key = { "dev_${it.mediaStoreId}" }) { dev ->
                val isSynced = dev.origin == MediaSyncOrigin.SYNCED
                Box(
                    modifier = Modifier
                        .size(96.dp)
                        .clip(TgShapes.Medium)
                        .background(MaterialTheme.colorScheme.surfaceContainerHigh)
                        .border(1.dp, MaterialTheme.colorScheme.outlineVariant, TgShapes.Medium),
                ) {
                    AsyncImage(
                        model = dev.contentUri,
                        contentDescription = dev.fileName,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize(),
                    )
                    Surface(
                        color = if (isSynced) {
                            MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.92f)
                        } else {
                            Color.Black.copy(alpha = 0.68f)
                        },
                        shape = TgShapes.Small,
                        modifier = Modifier
                            .align(Alignment.BottomStart)
                            .padding(4.dp),
                    ) {
                        Text(
                            text = stringResource(
                                if (isSynced) R.string.photos_source_synced else R.string.photos_source_local,
                            ),
                            fontSize = 9.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = if (isSynced) {
                                MaterialTheme.colorScheme.onPrimaryContainer
                            } else {
                                Color.White
                            },
                            modifier = Modifier.padding(horizontal = 5.dp, vertical = 1.dp),
                        )
                    }
                    if (isSynced) {
                        IconButton(
                            onClick = { onDeleteSyncedFromDevice(dev) },
                            modifier = Modifier
                                .align(Alignment.TopEnd)
                                .size(48.dp),
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(26.dp)
                                    .clip(CircleShape)
                                    .background(Color.Black.copy(alpha = 0.65f)),
                                contentAlignment = Alignment.Center,
                            ) {
                                Icon(
                                    Icons.Filled.Delete,
                                    contentDescription = stringResource(R.string.photos_delete_device_copy),
                                    tint = Color.White,
                                    modifier = Modifier.size(14.dp),
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}
