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
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Sort
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Bookmark
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.DriveFileRenameOutline
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.LockOpen
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.PushPin
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.tgdrive.core.common.toHumanSize
import com.tgdrive.core.db.entity.FolderEntity
import com.tgdrive.core.download.BatchExportDraft
import com.tgdrive.core.ui.BatchExportHost
import com.tgdrive.core.ui.FolderColorPalette
import com.tgdrive.designsystem.components.ErrorBanner
import com.tgdrive.designsystem.editorial.EditorialEmptyState
import com.tgdrive.designsystem.editorial.EditorialHeader
import com.tgdrive.designsystem.editorial.SectionLabel
import com.tgdrive.designsystem.theme.TgShapes
import com.tgdrive.designsystem.theme.TgTypography
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun FoldersManagementScreen(
    onOpenFolder: (Long, String) -> Unit,
    onOpenTrash: () -> Unit = {},
    vm: HomeViewModel = hiltViewModel(),
) {
    val state by vm.state.collectAsStateWithLifecycle()
    var showCreateSheet by remember { mutableStateOf(false) }
    var renameTarget by remember { mutableStateOf<FolderEntity?>(null) }
    var deleteTarget by remember { mutableStateOf<FolderEntity?>(null) }
    var colorTarget by remember { mutableStateOf<FolderEntity?>(null) }
    var menuForFolder by remember { mutableStateOf<FolderEntity?>(null) }
    var savedMenuExpanded by remember { mutableStateOf(false) }
    var setupLockForChatId by remember { mutableStateOf<Long?>(null) }
    var confirmUnlockTarget by remember { mutableStateOf<Pair<Long, String>?>(null) }
    var confirmUnlockError by remember { mutableStateOf<String?>(null) }
    var showSortMenu by remember { mutableStateOf(false) }
    var batchExportDraft by remember { mutableStateOf<BatchExportDraft?>(null) }
    val scope = rememberCoroutineScope()

    val context = LocalContext.current
    val savedTitle = stringResource(R.string.browser_saved_messages)
    val wrongPwdMsg = stringResource(R.string.access_lock_wrong_password)

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        floatingActionButton = {
            FloatingActionButton(
                onClick = { showCreateSheet = true },
                containerColor = MaterialTheme.colorScheme.primary,
                contentColor = MaterialTheme.colorScheme.onPrimary,
            ) {
                Icon(Icons.Filled.Add, contentDescription = stringResource(R.string.folders_create))
            }
        },
    ) { padding ->
        PullToRefreshBox(
            isRefreshing = state.loading,
            onRefresh = { vm.refreshFolders() },
            modifier = Modifier
                .fillMaxSize()
                .padding(padding),
        ) {
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(start = 24.dp, end = 24.dp, top = 24.dp, bottom = 96.dp),
                verticalArrangement = Arrangement.spacedBy(20.dp),
            ) {
                item {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Box(modifier = Modifier.weight(1f)) {
                            EditorialHeader(title = stringResource(R.string.folders_title))
                        }
                        Box {
                            IconButton(
                                onClick = { showSortMenu = true },
                                modifier = Modifier.size(48.dp),
                            ) {
                                Icon(
                                    Icons.AutoMirrored.Filled.Sort,
                                    contentDescription = stringResource(R.string.folders_sort),
                                    tint = MaterialTheme.colorScheme.onBackground,
                                )
                            }
                            DropdownMenu(
                                expanded = showSortMenu,
                                onDismissRequest = { showSortMenu = false },
                            ) {
                                listOf(
                                    FolderListSort.DEFAULT to R.string.folders_sort_default,
                                    FolderListSort.NAME_ASC to R.string.folders_sort_name,
                                    FolderListSort.SIZE_DESC to R.string.folders_sort_size,
                                    FolderListSort.FILES_DESC to R.string.folders_sort_files,
                                ).forEach { (sortOpt, labelId) ->
                                    DropdownMenuItem(
                                        text = { Text(stringResource(labelId)) },
                                        trailingIcon = {
                                            if (state.folderSort == sortOpt) {
                                                Icon(
                                                    Icons.Filled.Check,
                                                    contentDescription = null,
                                                    tint = MaterialTheme.colorScheme.primary,
                                                )
                                            }
                                        },
                                        onClick = {
                                            vm.setFolderSort(sortOpt)
                                            showSortMenu = false
                                        },
                                    )
                                }
                            }
                        }
                    }
                }

                state.error?.let { err ->
                    item {
                        ErrorBanner(
                            error = err,
                            onDismiss = vm::clearError,
                            dismissContentDescription = stringResource(R.string.browser_dismiss),
                        )
                    }
                }

                if (state.totalFiles > 0 || state.totalBytes > 0L) {
                    item(contentType = "storage_breakdown_card") {
                        StorageBreakdownCard(
                            totalBytes = state.totalBytes,
                            totalFiles = state.totalFiles,
                            folders = state.folders,
                            folderSizes = state.folderSizes,
                            savedMessagesChatId = state.savedMessagesChatId,
                            savedMessagesTitle = savedTitle,
                        )
                    }
                }

                // Saved Messages (always visible even when custom channels list is empty)
                item(contentType = "saved_messages_row") {
                    val ready = state.savedMessagesChatId != 0L
                    val savedLocked = ready && state.savedMessagesChatId in state.lockedFolderChatIds
                    val savedSize = if (ready) state.folderSizes[state.savedMessagesChatId] ?: 0L else 0L
                    val savedCount = if (ready) state.folderFileCounts[state.savedMessagesChatId] ?: 0 else 0
                    SectionLabel(
                        text = savedTitle,
                        modifier = Modifier.padding(bottom = 8.dp),
                    )
                    Box {
                        FolderManagementRow(
                            title = savedTitle,
                            subtitle = when {
                                !ready -> stringResource(R.string.browser_connecting)
                                savedCount > 0 || savedSize > 0L -> stringResource(
                                    R.string.folders_saved_count_size_subtitle,
                                    savedCount,
                                    savedSize.toHumanSize(),
                                )
                                else -> stringResource(R.string.browser_saved_messages_subtitle)
                            },
                            icon = Icons.Filled.Bookmark,
                            tint = MaterialTheme.colorScheme.tertiary,
                            isLocked = savedLocked,
                            enabled = ready,
                            onClick = { onOpenFolder(state.savedMessagesChatId, savedTitle) },
                            onMoreClick = if (ready) {
                                { savedMenuExpanded = true }
                            } else {
                                null
                            },
                        )
                        DropdownMenu(
                            expanded = savedMenuExpanded,
                            onDismissRequest = { savedMenuExpanded = false },
                        ) {
                            if (!savedLocked) {
                                DropdownMenuItem(
                                    text = { Text(stringResource(R.string.browser_export_folder_action)) },
                                    leadingIcon = { Icon(Icons.Filled.Download, contentDescription = null) },
                                    onClick = {
                                        savedMenuExpanded = false
                                        scope.launch {
                                            batchExportDraft = vm.prepareExportForChat(
                                                state.savedMessagesChatId,
                                                savedTitle,
                                            )
                                        }
                                    },
                                )
                            }
                            DropdownMenuItem(
                                text = {
                                    Text(
                                        stringResource(
                                            if (savedLocked) R.string.folders_unlock_remove else R.string.folders_lock,
                                        ),
                                    )
                                },
                                leadingIcon = {
                                    Icon(
                                        if (savedLocked) Icons.Filled.LockOpen else Icons.Filled.Lock,
                                        contentDescription = null,
                                    )
                                },
                                onClick = {
                                    savedMenuExpanded = false
                                    if (savedLocked) {
                                        confirmUnlockError = null
                                        confirmUnlockTarget = state.savedMessagesChatId to savedTitle
                                    } else if (state.hasAccessPassword || (state.accessLockBiometricEnabled && state.biometricAvailable)) {
                                        vm.setFolderLocked(state.savedMessagesChatId, true)
                                    } else {
                                        setupLockForChatId = state.savedMessagesChatId
                                    }
                                },
                            )
                        }
                    }
                }

                // 30-day Trash bin shortcut
                item {
                    FolderManagementRow(
                        title = stringResource(R.string.folders_trash_title),
                        subtitle = if (state.trashCount > 0) {
                            stringResource(R.string.folders_trash_count, state.trashCount)
                        } else {
                            stringResource(R.string.folders_trash_empty)
                        },
                        icon = Icons.Filled.Delete,
                        tint = MaterialTheme.colorScheme.error,
                        onClick = onOpenTrash,
                    )
                }

                item {
                    SectionLabel(text = stringResource(R.string.browser_your_folders))
                }

                if (state.folders.isEmpty() && !state.loading) {
                    item {
                        EditorialEmptyState(
                            icon = Icons.Filled.Folder,
                            title = stringResource(R.string.browser_empty_folders),
                            description = stringResource(R.string.browser_empty_folders_desc),
                            actionLabel = stringResource(R.string.folders_create),
                            onAction = { showCreateSheet = true },
                        )
                    }
                } else {
                    items(state.folders, key = { it.id }, contentType = { "folder_mgmt_row" }) { folder ->
                        val size = state.folderSizes[folder.channelId] ?: 0L
                        val fileCount = state.folderFileCounts[folder.channelId] ?: 0
                        val isPinned = folder.channelId in state.pinnedFolderChatIds
                        val isLocked = folder.channelId in state.lockedFolderChatIds
                        Box {
                            FolderManagementRow(
                                title = folder.title,
                                subtitle = if (fileCount > 0 || size > 0L) {
                                    stringResource(
                                        R.string.folders_count_size_subtitle,
                                        fileCount,
                                        size.toHumanSize(),
                                    )
                                } else {
                                    stringResource(R.string.browser_channel_subtitle)
                                },
                                icon = Icons.Filled.Folder,
                                tint = Color(folder.color),
                                isPinned = isPinned,
                                isLocked = isLocked,
                                onClick = { onOpenFolder(folder.channelId, folder.title) },
                                onMoreClick = { menuForFolder = folder },
                            )
                            DropdownMenu(
                                expanded = menuForFolder == folder,
                                onDismissRequest = { menuForFolder = null },
                            ) {
                                if (!isLocked) {
                                    DropdownMenuItem(
                                        text = { Text(stringResource(R.string.browser_export_folder_action)) },
                                        onClick = {
                                            menuForFolder = null
                                            scope.launch {
                                                batchExportDraft = vm.prepareExportForChat(
                                                    folder.channelId,
                                                    folder.title,
                                                )
                                            }
                                        },
                                        leadingIcon = {
                                            Icon(Icons.Filled.Download, contentDescription = null)
                                        },
                                    )
                                }
                                DropdownMenuItem(
                                    text = {
                                        Text(
                                            stringResource(
                                                if (isLocked) R.string.folders_unlock_remove else R.string.folders_lock,
                                            ),
                                        )
                                    },
                                    onClick = {
                                        menuForFolder = null
                                        if (isLocked) {
                                            confirmUnlockError = null
                                            confirmUnlockTarget = folder.channelId to folder.title
                                        } else if (state.hasAccessPassword || (state.accessLockBiometricEnabled && state.biometricAvailable)) {
                                            vm.setFolderLocked(folder.channelId, true)
                                        } else {
                                            setupLockForChatId = folder.channelId
                                        }
                                    },
                                    leadingIcon = {
                                        Icon(
                                            if (isLocked) Icons.Filled.LockOpen else Icons.Filled.Lock,
                                            contentDescription = null,
                                        )
                                    },
                                )
                                DropdownMenuItem(
                                    text = {
                                        Text(
                                            stringResource(
                                                if (isPinned) R.string.folders_unpin else R.string.folders_pin,
                                            ),
                                        )
                                    },
                                    onClick = {
                                        menuForFolder = null
                                        vm.togglePinFolder(folder.channelId)
                                    },
                                    leadingIcon = { Icon(Icons.Filled.PushPin, contentDescription = null) },
                                )
                                DropdownMenuItem(
                                    text = { Text(stringResource(R.string.folders_rename)) },
                                    onClick = {
                                        menuForFolder = null
                                        renameTarget = folder
                                    },
                                    leadingIcon = { Icon(Icons.Filled.DriveFileRenameOutline, contentDescription = null) },
                                )
                                DropdownMenuItem(
                                    text = { Text(stringResource(R.string.folders_change_color)) },
                                    onClick = {
                                        menuForFolder = null
                                        colorTarget = folder
                                    },
                                    leadingIcon = {
                                        Box(
                                            modifier = Modifier
                                                .size(16.dp)
                                                .clip(TgShapes.Small)
                                                .background(Color(folder.color)),
                                        )
                                    },
                                )
                                DropdownMenuItem(
                                    text = { Text(stringResource(R.string.folders_delete)) },
                                    onClick = {
                                        menuForFolder = null
                                        deleteTarget = folder
                                    },
                                    leadingIcon = {
                                        Icon(
                                            Icons.Filled.Delete,
                                            contentDescription = null,
                                            tint = MaterialTheme.colorScheme.error,
                                        )
                                    },
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    if (showCreateSheet) {
        com.tgdrive.core.ui.CreateFolderSheet(onDismiss = { showCreateSheet = false })
    }

    colorTarget?.let { folder ->
        AlertDialog(
            onDismissRequest = { colorTarget = null },
            shape = TgShapes.XXLarge,
            containerColor = MaterialTheme.colorScheme.surfaceContainer,
            title = {
                Text(
                    stringResource(R.string.folders_pick_color_title),
                    color = MaterialTheme.colorScheme.onSurface,
                )
            },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    FolderColorPalette.chunked(4).forEach { rowColors ->
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceEvenly,
                        ) {
                            rowColors.forEach { hex ->
                                val selected = folder.color == hex
                                val swatchColor = Color(hex)
                                Box(
                                    modifier = Modifier
                                        .size(48.dp)
                                        .clip(CircleShape)
                                        .background(swatchColor)
                                        .then(
                                            if (selected) {
                                                Modifier.border(2.dp, MaterialTheme.colorScheme.onSurface, CircleShape)
                                            } else {
                                                Modifier
                                            },
                                        )
                                        .selectable(
                                            selected = selected,
                                            role = Role.RadioButton,
                                        ) {
                                            vm.setFolderColor(folder, hex)
                                            colorTarget = null
                                        },
                                    contentAlignment = Alignment.Center,
                                ) {
                                    if (selected) {
                                        Icon(
                                            Icons.Filled.Check,
                                            contentDescription = null,
                                            tint = if (swatchColor.luminance() > 0.55f) Color.Black else Color.White,
                                            modifier = Modifier.size(20.dp),
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            },
            confirmButton = {},
            dismissButton = {
                TextButton(
                    onClick = { colorTarget = null },
                    modifier = Modifier.heightIn(min = 48.dp),
                ) {
                    Text(stringResource(R.string.browser_cancel))
                }
            },
        )
    }

    renameTarget?.let { folder ->
        var newTitle by remember(folder.id) { mutableStateOf(folder.title) }
        val trimmed = newTitle.trim()
        AlertDialog(
            onDismissRequest = { renameTarget = null },
            shape = TgShapes.XXLarge,
            containerColor = MaterialTheme.colorScheme.surfaceContainer,
            title = {
                Text(
                    stringResource(R.string.folders_rename_title),
                    color = MaterialTheme.colorScheme.onSurface,
                )
            },
            text = {
                Column(
                    modifier = Modifier
                        .verticalScroll(rememberScrollState())
                        .imePadding(),
                ) {
                    OutlinedTextField(
                        value = newTitle,
                        onValueChange = { newTitle = it },
                        label = { Text(stringResource(R.string.folders_name_label)) },
                        singleLine = true,
                        shape = TgShapes.Large,
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                        keyboardActions = KeyboardActions(
                            onDone = {
                                if (trimmed.isNotEmpty() && trimmed != folder.title) {
                                    vm.renameFolder(folder, trimmed)
                                    renameTarget = null
                                }
                            },
                        ),
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            },
            confirmButton = {
                TextButton(
                    enabled = trimmed.isNotEmpty() && trimmed != folder.title,
                    modifier = Modifier.heightIn(min = 48.dp),
                    onClick = {
                        vm.renameFolder(folder, trimmed)
                        renameTarget = null
                    },
                ) { Text(stringResource(R.string.folders_rename)) }
            },
            dismissButton = {
                TextButton(
                    onClick = { renameTarget = null },
                    modifier = Modifier.heightIn(min = 48.dp),
                ) {
                    Text(stringResource(R.string.browser_cancel))
                }
            },
        )
    }

    deleteTarget?.let { folder ->
        AlertDialog(
            onDismissRequest = { deleteTarget = null },
            shape = TgShapes.XXLarge,
            containerColor = MaterialTheme.colorScheme.surfaceContainer,
            title = {
                Text(
                    stringResource(R.string.folders_delete_title),
                    color = MaterialTheme.colorScheme.onSurface,
                )
            },
            text = {
                Text(
                    stringResource(R.string.folders_delete_body, folder.title),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            },
            confirmButton = {
                TextButton(
                    modifier = Modifier.heightIn(min = 48.dp),
                    onClick = {
                        deleteTarget = null
                        vm.deleteFolder(folder)
                    },
                ) { Text(stringResource(R.string.folders_delete), color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = {
                TextButton(
                    onClick = { deleteTarget = null },
                    modifier = Modifier.heightIn(min = 48.dp),
                ) {
                    Text(stringResource(R.string.browser_cancel))
                }
            },
        )
    }

    setupLockForChatId?.let { lockChatId ->
        SetAccessPasswordDialog(
            title = stringResource(R.string.access_lock_setup_title),
            subtitle = stringResource(R.string.access_lock_setup_subtitle),
            hasExistingPassword = state.hasAccessPassword,
            biometricAvailable = state.biometricAvailable,
            biometricEnabled = state.accessLockBiometricEnabled,
            onSave = { newPass, bioEnabled ->
                vm.configureAccessLock(
                    newPassword = newPass,
                    biometricEnabled = bioEnabled,
                    alsoLockChatId = lockChatId,
                )
                setupLockForChatId = null
            },
            onDismiss = { setupLockForChatId = null },
        )
    }

    confirmUnlockTarget?.let { (targetChatId, targetTitle) ->
        ConfirmAccessUnlockDialog(
            title = stringResource(R.string.folders_lock_remove_title),
            subtitle = stringResource(R.string.folders_lock_remove_subtitle, targetTitle),
            hasPassword = state.hasAccessPassword,
            canUseBiometric = state.accessLockBiometricEnabled && state.biometricAvailable,
            error = confirmUnlockError,
            onVerifyPassword = { candidate ->
                if (vm.verifyAccessPassword(candidate)) {
                    vm.setFolderLocked(targetChatId, false)
                    confirmUnlockTarget = null
                    confirmUnlockError = null
                } else {
                    confirmUnlockError = wrongPwdMsg
                }
            },
            onUseBiometric = {
                val act = context.findFragmentActivity()
                if (act != null) {
                    vm.authenticateBiometric(
                        activity = act,
                        title = context.getString(R.string.folders_lock_remove_title),
                        subtitle = context.getString(R.string.folders_lock_remove_subtitle, targetTitle),
                        onSuccess = {
                            vm.setFolderLocked(targetChatId, false)
                            confirmUnlockTarget = null
                            confirmUnlockError = null
                        },
                        onError = { msg -> confirmUnlockError = msg },
                    )
                }
            },
            onDismiss = {
                confirmUnlockTarget = null
                confirmUnlockError = null
            },
        )
    }

    BatchExportHost(
        draft = batchExportDraft,
        batchExportManager = vm.batchExportManager,
        onClearDraft = { batchExportDraft = null },
    )
}

private tailrec fun android.content.Context.findFragmentActivity(): androidx.fragment.app.FragmentActivity? = when (this) {
    is androidx.fragment.app.FragmentActivity -> this
    is android.content.ContextWrapper -> baseContext.findFragmentActivity()
    else -> null
}

private data class BreakdownSlice(
    val label: String,
    val bytes: Long,
    val color: Color,
)

@Composable
private fun StorageBreakdownCard(
    totalBytes: Long,
    totalFiles: Int,
    folders: List<FolderEntity>,
    folderSizes: Map<Long, Long>,
    savedMessagesChatId: Long,
    savedMessagesTitle: String,
) {
    val primaryColor = MaterialTheme.colorScheme.primary
    val secondaryColor = MaterialTheme.colorScheme.secondary
    val slices = remember(folders, folderSizes, savedMessagesChatId, savedMessagesTitle, primaryColor, secondaryColor) {
        val list = ArrayList<BreakdownSlice>(folders.size + 1)
        val savedBytes = if (savedMessagesChatId != 0L) folderSizes[savedMessagesChatId] ?: 0L else 0L
        if (savedBytes > 0L) {
            list.add(BreakdownSlice(savedMessagesTitle, savedBytes, secondaryColor))
        }
        for (folder in folders) {
            val bytes = folderSizes[folder.channelId] ?: 0L
            if (bytes > 0L) {
                list.add(BreakdownSlice(folder.title, bytes, Color(folder.color)))
            }
        }
        list.sortedByDescending { it.bytes }
    }
    val topSlices = remember(slices) { slices.take(4) }
    val safeTotal = totalBytes.coerceAtLeast(slices.sumOf { it.bytes }.coerceAtLeast(1L))

    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = TgShapes.XLarge,
        color = MaterialTheme.colorScheme.surfaceContainer,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = stringResource(R.string.folders_storage_breakdown_title),
                    style = TgTypography.Display.titleMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    text = stringResource(
                        R.string.folders_storage_breakdown_summary,
                        totalBytes.toHumanSize(),
                        totalFiles,
                    ),
                    style = TgTypography.Mono,
                    color = primaryColor,
                )
            }
            if (topSlices.isNotEmpty()) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(10.dp)
                        .clip(CircleShape)
                        .background(MaterialTheme.colorScheme.surfaceContainerHighest),
                    horizontalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    topSlices.forEach { slice ->
                        val frac = (slice.bytes.toFloat() / safeTotal.toFloat()).coerceIn(0.02f, 1f)
                        Box(
                            modifier = Modifier
                                .weight(frac)
                                .fillMaxHeight()
                                .background(slice.color),
                        )
                    }
                    val covered = topSlices.sumOf { it.bytes }
                    val remainder = (safeTotal - covered).coerceAtLeast(0L)
                    if (remainder > 0L) {
                        val remFrac = (remainder.toFloat() / safeTotal.toFloat()).coerceIn(0.02f, 1f)
                        Box(
                            modifier = Modifier
                                .weight(remFrac)
                                .fillMaxHeight()
                                .background(MaterialTheme.colorScheme.outlineVariant),
                        )
                    }
                }
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    topSlices.forEach { slice ->
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(8.dp)
                                    .clip(CircleShape)
                                    .background(slice.color),
                            )
                            Spacer(Modifier.width(8.dp))
                            Text(
                                text = slice.label,
                                style = TgTypography.Display.bodySmall,
                                color = MaterialTheme.colorScheme.onSurface,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f),
                            )
                            Text(
                                text = slice.bytes.toHumanSize(),
                                style = TgTypography.Mono,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun FolderManagementRow(
    title: String,
    subtitle: String,
    icon: ImageVector,
    tint: Color,
    isPinned: Boolean = false,
    isLocked: Boolean = false,
    enabled: Boolean = true,
    onClick: () -> Unit,
    onMoreClick: (() -> Unit)? = null,
) {
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .clip(TgShapes.XLarge)
            .clickable(enabled = enabled, onClick = onClick),
        shape = TgShapes.XLarge,
        color = MaterialTheme.colorScheme.surfaceContainer,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
    ) {
        Row(
            modifier = Modifier.padding(start = 16.dp, end = 6.dp, top = 14.dp, bottom = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Surface(
                modifier = Modifier.size(44.dp),
                shape = TgShapes.Large,
                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(icon, contentDescription = null, tint = tint, modifier = Modifier.size(22.dp))
                }
            }
            Column(
                modifier = Modifier
                    .weight(1f)
                    .padding(horizontal = 14.dp),
            ) {
                Text(
                    text = title,
                    style = TgTypography.Display.titleMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = subtitle,
                    style = TgTypography.Mono,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            if (isLocked) {
                Icon(
                    Icons.Filled.Lock,
                    contentDescription = stringResource(R.string.folders_locked_badge),
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier
                        .padding(end = 6.dp)
                        .size(16.dp),
                )
            }
            if (isPinned) {
                Icon(
                    Icons.Filled.PushPin,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(16.dp),
                )
            }
            if (onMoreClick != null) {
                IconButton(
                    onClick = onMoreClick,
                    modifier = Modifier.size(48.dp),
                ) {
                    Icon(
                        Icons.Filled.MoreVert,
                        contentDescription = stringResource(R.string.browser_more),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
    }
}
