package com.tgdrive.feature.browser

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.CreateNewFolder
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.tgdrive.core.telegram.TelegramFolder
import com.tgdrive.designsystem.components.AuroraIconTile
import com.tgdrive.designsystem.components.MidnightGradientButton
import com.tgdrive.designsystem.components.MidnightSheetHeader
import com.tgdrive.designsystem.components.TgGlass
import com.tgdrive.designsystem.editorial.EditorialPillChip
import com.tgdrive.designsystem.theme.TgShapes
import com.tgdrive.designsystem.theme.TgTypography

/**
 * Unified hierarchical Drive folder + virtual-subfolder picker sheet used for both
 * **Move** and **Make a copy** operations, with breadcrumb navigation and inline
 * subfolder creation.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MoveToFolderSheet(
    isCopy: Boolean,
    initialChatId: Long? = null,
    loadFolders: suspend () -> List<TelegramFolder>,
    loadSubfolders: suspend (Long) -> List<String>,
    onCreateSubfolder: ((Long, String) -> Unit)? = null,
    onConfirm: (targetChatId: Long, targetVirtualPath: String) -> Unit,
    onDismiss: () -> Unit,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var folders by remember { mutableStateOf<List<TelegramFolder>>(emptyList()) }
    var loading by remember { mutableStateOf(true) }
    var selectedChat by remember { mutableStateOf<TelegramFolder?>(null) }
    var currentVirtualPath by remember { mutableStateOf("") }
    var allSubfolders by remember { mutableStateOf<List<String>>(emptyList()) }
    var showCreateSubfolder by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) {
        loading = true
        val loaded = runCatching { loadFolders() }.getOrDefault(emptyList())
        folders = loaded
        if (initialChatId != null) {
            selectedChat = loaded.firstOrNull { it.chatId == initialChatId }
        }
        loading = false
    }

    LaunchedEffect(selectedChat?.chatId) {
        val chat = selectedChat ?: return@LaunchedEffect
        currentVirtualPath = ""
        allSubfolders = runCatching { loadSubfolders(chat.chatId) }.getOrDefault(emptyList())
    }

    val directChildren = remember(allSubfolders, currentVirtualPath) {
        val normCur = currentVirtualPath.trim('/')
        allSubfolders.mapNotNull { path ->
            val clean = path.trim('/')
            when {
                clean.isEmpty() -> null
                normCur.isEmpty() -> clean.substringBefore('/')
                clean.startsWith("$normCur/") -> clean.removePrefix("$normCur/").substringBefore('/')
                else -> null
            }
        }.distinct().sortedBy { it.lowercase() }
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        shape = TgShapes.BottomSheet,
        containerColor = TgGlass.sheetContainerColor,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 20.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            MidnightSheetHeader(
                title = stringResource(
                    if (isCopy) R.string.browser_copy_to_title else R.string.browser_move_to_title,
                ),
                icon = if (selectedChat == null) Icons.Filled.Folder else null,
                trailing = {
                    if (selectedChat != null) {
                        IconButton(
                            onClick = {
                                if (currentVirtualPath.isNotEmpty()) {
                                    currentVirtualPath = currentVirtualPath.substringBeforeLast('/', "")
                                } else {
                                    selectedChat = null
                                }
                            },
                            modifier = Modifier.size(48.dp),
                        ) {
                            Icon(
                                Icons.AutoMirrored.Filled.ArrowBack,
                                contentDescription = stringResource(R.string.browser_back),
                            )
                        }
                    }
                    if (selectedChat != null && onCreateSubfolder != null) {
                        IconButton(
                            onClick = { showCreateSubfolder = true },
                            modifier = Modifier.size(48.dp),
                        ) {
                            Icon(
                                Icons.Filled.CreateNewFolder,
                                contentDescription = stringResource(R.string.browser_new_subfolder),
                                tint = MaterialTheme.colorScheme.primary,
                            )
                        }
                    }
                },
            )

            if (selectedChat != null) {
                val segs = remember(currentVirtualPath) {
                    currentVirtualPath.trim('/').split('/').filter { it.isNotEmpty() }
                }
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    EditorialPillChip(
                        selected = currentVirtualPath.isEmpty(),
                        onClick = { currentVirtualPath = "" },
                        label = selectedChat?.title ?: "",
                    )
                    segs.forEachIndexed { idx, seg ->
                        val pathUpTo = segs.take(idx + 1).joinToString("/")
                        EditorialPillChip(
                            selected = idx == segs.lastIndex,
                            onClick = { currentVirtualPath = pathUpTo },
                            label = seg,
                        )
                    }
                }
            }

            if (loading) {
                CircularProgressIndicator(modifier = Modifier.align(Alignment.CenterHorizontally))
            } else if (selectedChat == null) {
                LazyColumn(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 320.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    items(folders, key = { it.chatId }) { folder ->
                        Surface(
                            shape = TgShapes.Large,
                            color = TgGlass.surfaceColor,
                            border = BorderStroke(1.dp, TgGlass.borderBrush),
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(TgShapes.Large)
                                .clickable { selectedChat = folder },
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .heightIn(min = 52.dp)
                                    .padding(horizontal = 12.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(12.dp),
                            ) {
                                AuroraIconTile(
                                    icon = Icons.Filled.Folder,
                                    tint = MaterialTheme.colorScheme.primary,
                                    size = 38.dp,
                                    iconSize = 20.dp,
                                    shape = TgShapes.Medium,
                                )
                                Text(
                                    text = folder.title,
                                    style = TgTypography.Display.bodyMedium,
                                    fontWeight = FontWeight.Medium,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f),
                                )
                                Icon(
                                    Icons.Filled.ChevronRight,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                    }
                }
            } else {
                LazyColumn(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 260.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    if (directChildren.isEmpty()) {
                        item {
                            Text(
                                text = stringResource(R.string.browser_no_nested_subfolders),
                                style = TgTypography.Caption,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(12.dp),
                            )
                        }
                    } else {
                        items(directChildren, key = { it }) { child ->
                            val nextPath = if (currentVirtualPath.isEmpty()) child else "$currentVirtualPath/$child"
                            Surface(
                                shape = TgShapes.Large,
                                color = TgGlass.surfaceColor,
                                border = BorderStroke(1.dp, TgGlass.borderBrush),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(TgShapes.Large)
                                    .clickable { currentVirtualPath = nextPath },
                            ) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .heightIn(min = 52.dp)
                                        .padding(horizontal = 12.dp, vertical = 10.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                                ) {
                                    AuroraIconTile(
                                        icon = Icons.Filled.Folder,
                                        tint = MaterialTheme.colorScheme.secondary,
                                        size = 38.dp,
                                        iconSize = 20.dp,
                                        shape = TgShapes.Medium,
                                    )
                                    Text(
                                        text = child,
                                        style = TgTypography.Display.bodyMedium,
                                        fontWeight = FontWeight.Medium,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.weight(1f),
                                    )
                                    Icon(
                                        Icons.Filled.ChevronRight,
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                            }
                        }
                    }
                }
                Spacer(Modifier.height(4.dp))
                MidnightGradientButton(
                    text = stringResource(
                        if (isCopy) R.string.browser_copy_here else R.string.browser_move_here,
                    ),
                    onClick = {
                        val chat = selectedChat ?: return@MidnightGradientButton
                        onConfirm(chat.chatId, currentVirtualPath)
                        onDismiss()
                    },
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            Spacer(Modifier.height(6.dp))
        }
    }

    if (showCreateSubfolder && selectedChat != null) {
        var newName by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { showCreateSubfolder = false },
            shape = TgShapes.XXLarge,
            containerColor = TgGlass.sheetContainerColor,
            title = { Text(stringResource(R.string.browser_new_subfolder)) },
            text = {
                OutlinedTextField(
                    value = newName,
                    onValueChange = { newName = it },
                    label = { Text(stringResource(R.string.browser_new_subfolder)) },
                    singleLine = true,
                    shape = TgShapes.Large,
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                    keyboardActions = KeyboardActions(
                        onDone = {
                            if (newName.trim().isNotEmpty()) {
                                val cleanSeg = newName.trim().replace('/', '_').replace('\\', '_')
                                val nextPath = if (currentVirtualPath.isEmpty()) cleanSeg else "$currentVirtualPath/$cleanSeg"
                                val cid = selectedChat?.chatId
                                if (cid != null && cleanSeg.isNotEmpty()) {
                                    onCreateSubfolder?.invoke(cid, nextPath)
                                    allSubfolders = (allSubfolders + nextPath).distinct()
                                    currentVirtualPath = nextPath
                                }
                                showCreateSubfolder = false
                            }
                        },
                    ),
                    modifier = Modifier.fillMaxWidth(),
                )
            },
            confirmButton = {
                TextButton(
                    enabled = newName.trim().isNotEmpty(),
                    onClick = {
                        val cleanSeg = newName.trim().replace('/', '_').replace('\\', '_')
                        val nextPath = if (currentVirtualPath.isEmpty()) cleanSeg else "$currentVirtualPath/$cleanSeg"
                        val cid = selectedChat?.chatId
                        if (cid != null && cleanSeg.isNotEmpty()) {
                            onCreateSubfolder?.invoke(cid, nextPath)
                            allSubfolders = (allSubfolders + nextPath).distinct()
                            currentVirtualPath = nextPath
                        }
                        showCreateSubfolder = false
                    },
                    modifier = Modifier.heightIn(min = 48.dp),
                ) {
                    Text(stringResource(R.string.folders_create_action))
                }
            },
            dismissButton = {
                TextButton(
                    onClick = { showCreateSubfolder = false },
                    modifier = Modifier.heightIn(min = 48.dp),
                ) {
                    Text(stringResource(R.string.browser_cancel))
                }
            },
        )
    }
}
