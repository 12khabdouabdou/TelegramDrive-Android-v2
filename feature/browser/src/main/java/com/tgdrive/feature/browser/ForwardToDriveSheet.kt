package com.tgdrive.feature.browser

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.ForwardToInbox
import androidx.compose.material.icons.filled.RadioButtonUnchecked
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.tgdrive.core.common.toHumanSize
import com.tgdrive.core.db.entity.FolderEntity
import com.tgdrive.core.telegram.TelegramClient
import com.tgdrive.core.telegram.TelegramFolder
import com.tgdrive.core.telegram.TelegramMessage
import com.tgdrive.designsystem.theme.TgShapes
import com.tgdrive.designsystem.theme.TgTypography
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/**
 * Zero-byte Forward-to-Drive chat browser: browses recent Telegram chats and copies
 * messages directly into the selected Drive channel using `copyFile` without downloading.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ForwardToDriveSheet(
    targetChatId: Long,
    targetFolderTitle: String,
    destinationFolders: List<FolderEntity>,
    telegramClient: TelegramClient,
    onRunSavedMessagesInbox: suspend () -> Int,
    onCopiedMessages: (destChatId: Long, destTitle: String, messages: List<TelegramMessage>) -> Unit,
    onDismiss: () -> Unit,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    var activeTargetChatId by remember(targetChatId) { mutableLongStateOf(targetChatId) }
    val activeTargetTitle = remember(activeTargetChatId, destinationFolders, targetFolderTitle) {
        destinationFolders.firstOrNull { it.channelId == activeTargetChatId }?.title ?: targetFolderTitle
    }
    var chats by remember { mutableStateOf<List<TelegramFolder>>(emptyList()) }
    var selectedChat by remember { mutableStateOf<TelegramFolder?>(null) }
    var messages by remember { mutableStateOf<List<TelegramMessage>>(emptyList()) }
    var selectedMessageIds by remember { mutableStateOf<Set<Long>>(emptySet()) }
    var loading by remember { mutableStateOf(true) }
    var statusText by remember { mutableStateOf<String?>(null) }
    var fetchJob by remember { mutableStateOf<Job?>(null) }

    val filteredSourceChats = remember(chats, activeTargetChatId) {
        chats.filter { it.chatId != activeTargetChatId }
    }

    LaunchedEffect(Unit) {
        loading = true
        chats = runCatching { telegramClient.listRecentTelegramChats(40) }.getOrDefault(emptyList())
        val first = chats.firstOrNull { it.chatId != activeTargetChatId }
        selectedChat = first
        if (first != null) {
            messages = runCatching { telegramClient.fetchMessages(first.chatId, 0L, 40) }.getOrDefault(emptyList())
        }
        loading = false
    }

    LaunchedEffect(activeTargetChatId, chats) {
        if (selectedChat?.chatId == activeTargetChatId) {
            val next = filteredSourceChats.firstOrNull()
            selectedChat = next
            selectedMessageIds = emptySet()
            fetchJob?.cancel()
            messages = if (next != null) {
                runCatching { telegramClient.fetchMessages(next.chatId, 0L, 40) }.getOrDefault(emptyList())
            } else {
                emptyList()
            }
        }
    }

    val chipColors = FilterChipDefaults.filterChipColors(
        selectedContainerColor = MaterialTheme.colorScheme.primaryContainer,
        selectedLabelColor = MaterialTheme.colorScheme.onPrimaryContainer,
        containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
        labelColor = MaterialTheme.colorScheme.onSurfaceVariant,
    )

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        shape = TgShapes.BottomSheet,
        containerColor = MaterialTheme.colorScheme.surfaceContainer,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 20.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Icon(Icons.Filled.ForwardToInbox, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                Text(
                    text = stringResource(R.string.forward_sheet_title, activeTargetTitle),
                    style = TgTypography.Display.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }

            if (destinationFolders.size > 1) {
                Text(
                    text = stringResource(R.string.forward_dest_folder),
                    style = TgTypography.Display.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(destinationFolders, key = { it.channelId }) { dest ->
                        val selected = activeTargetChatId == dest.channelId
                        FilterChip(
                            selected = selected,
                            onClick = { activeTargetChatId = dest.channelId },
                            label = { Text(dest.title, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                            shape = TgShapes.Pill,
                            colors = chipColors,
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
            }

            OutlinedButton(
                onClick = {
                    scope.launch {
                        loading = true
                        val routed = onRunSavedMessagesInbox()
                        statusText = context.getString(R.string.forward_inbox_status, routed)
                        loading = false
                    }
                },
                shape = TgShapes.Large,
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 48.dp),
            ) {
                Icon(Icons.Filled.AutoAwesome, contentDescription = null)
                Spacer(Modifier.padding(horizontal = 4.dp))
                Text(stringResource(R.string.forward_scan_inbox))
            }

            if (!statusText.isNullOrBlank()) {
                Text(
                    text = statusText.orEmpty(),
                    style = TgTypography.Tabular,
                    color = MaterialTheme.colorScheme.primary,
                )
            }

            if (filteredSourceChats.isNotEmpty()) {
                LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(filteredSourceChats, key = { it.chatId }) { chat ->
                        val selected = selectedChat?.chatId == chat.chatId
                        FilterChip(
                            selected = selected,
                            onClick = {
                                selectedChat = chat
                                selectedMessageIds = emptySet()
                                fetchJob?.cancel()
                                fetchJob = scope.launch {
                                    loading = true
                                    try {
                                        messages = runCatching {
                                            telegramClient.fetchMessages(chat.chatId, 0L, 40)
                                        }.getOrDefault(emptyList())
                                    } finally {
                                        loading = false
                                    }
                                }
                            },
                            label = { Text(chat.title, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                            shape = TgShapes.Pill,
                            colors = chipColors,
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
            }

            if (loading) {
                Box(modifier = Modifier.fillMaxWidth().height(160.dp), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator(color = MaterialTheme.colorScheme.primary)
                }
            } else {
                LazyColumn(modifier = Modifier.fillMaxWidth().heightIn(max = 280.dp)) {
                    items(messages, key = { it.id }) { msg ->
                        val picked = msg.id in selectedMessageIds
                        ListItem(
                            colors = ListItemDefaults.colors(containerColor = Color.Transparent),
                            modifier = Modifier.clickable {
                                selectedMessageIds = if (picked) {
                                    selectedMessageIds - msg.id
                                } else {
                                    selectedMessageIds + msg.id
                                }
                            },
                            headlineContent = {
                                Text(msg.fileName, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            },
                            supportingContent = {
                                Text(
                                    msg.caption.takeIf { it.isNotBlank() } ?: msg.fileSize.toHumanSize(),
                                    style = TgTypography.Tabular,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            },
                            trailingContent = {
                                Icon(
                                    imageVector = if (picked) {
                                        Icons.Filled.CheckCircle
                                    } else {
                                        Icons.Filled.RadioButtonUnchecked
                                    },
                                    contentDescription = null,
                                    tint = if (picked) {
                                        MaterialTheme.colorScheme.primary
                                    } else {
                                        MaterialTheme.colorScheme.onSurfaceVariant
                                    },
                                )
                            },
                        )
                    }
                }
            }

            Button(
                onClick = {
                    val srcChat = selectedChat ?: return@Button
                    val picks = messages.filter { it.id in selectedMessageIds }
                    scope.launch {
                        loading = true
                        val copiedList = mutableListOf<TelegramMessage>()
                        for (msg in picks) {
                            val newId = try {
                                telegramClient.copyFile(srcChat.chatId, msg.id, activeTargetChatId)
                            } catch (e: CancellationException) {
                                throw e
                            } catch (_: Throwable) {
                                0L
                            }
                            if (newId != 0L) {
                                copiedList.add(msg.copy(id = newId, chatId = activeTargetChatId))
                            }
                        }
                        loading = false
                        onCopiedMessages(activeTargetChatId, activeTargetTitle, copiedList)
                        onDismiss()
                    }
                },
                enabled = selectedMessageIds.isNotEmpty() && selectedChat != null && !loading,
                shape = TgShapes.Large,
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 50.dp),
            ) {
                Text(stringResource(R.string.forward_copy_count, selectedMessageIds.size))
            }
            Spacer(Modifier.height(10.dp))
        }
    }
}
