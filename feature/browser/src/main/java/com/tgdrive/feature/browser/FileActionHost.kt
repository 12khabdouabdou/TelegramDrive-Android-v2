package com.tgdrive.feature.browser

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import com.tgdrive.core.db.entity.FileCacheEntity
import com.tgdrive.core.security.BackupCrypto
import com.tgdrive.core.telegram.TelegramFolder

@Composable
internal fun FileRenameDialog(
    currentName: String,
    confirmLabel: String = stringResource(R.string.details_rename),
    onDismiss: () -> Unit,
    onConfirm: (String) -> Unit,
) {
    var nameDraft by remember(currentName) { mutableStateOf(currentName) }
    val trimmed = nameDraft.trim()
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = MaterialTheme.colorScheme.surfaceContainer,
        title = { Text(stringResource(R.string.details_rename_title)) },
        text = {
            OutlinedTextField(
                value = nameDraft,
                onValueChange = { nameDraft = it },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
        },
        confirmButton = {
            TextButton(
                enabled = trimmed.isNotEmpty() && trimmed != currentName,
                onClick = { onConfirm(trimmed) },
            ) {
                Text(confirmLabel)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.browser_cancel))
            }
        },
    )
}

@Composable
internal fun FileActionHost(
    detailsItem: FileCacheEntity?,
    onDismissDetails: () -> Unit,
    isDownloaded: (FileCacheEntity) -> Boolean,
    onDownload: (FileCacheEntity) -> Unit,
    onCopyToDownloads: (FileCacheEntity) -> Unit,
    onDelete: ((FileCacheEntity) -> Unit)?,
    onToggleStar: ((FileCacheEntity) -> Unit)?,
    onTogglePinOffline: ((FileCacheEntity) -> Unit)?,
    onShareLink: ((FileCacheEntity) -> Unit)?,
    onDecrypt: ((FileCacheEntity) -> Unit)?,
    onSaveNote: ((FileCacheEntity, String) -> Unit)?,
    onToggleLock: ((FileCacheEntity) -> Unit)?,
    onRename: ((FileCacheEntity, String) -> Unit)?,
    onMoveToFolder: ((FileCacheEntity, Long, String) -> Unit)?,
    loadFolders: suspend () -> List<TelegramFolder>,
    loadSubfolders: suspend (Long) -> List<String>,
    onCopyToFolder: ((FileCacheEntity, Long, String) -> Unit)? = null,
    onCreateSubfolder: ((Long, String) -> Unit)? = null,
    onPinToHomeScreen: ((FileCacheEntity) -> Unit)? = null,
    onSendCopy: ((FileCacheEntity) -> Unit)? = null,
    isEncrypted: (FileCacheEntity) -> Boolean = { BackupCrypto.isEncryptedFileName(it.fileName) },
    isShareLinkAvailable: (FileCacheEntity) -> Boolean = { true },
) {
    var renameTarget by remember { mutableStateOf<FileCacheEntity?>(null) }
    var moveTarget by remember { mutableStateOf<FileCacheEntity?>(null) }
    var copyTarget by remember { mutableStateOf<FileCacheEntity?>(null) }

    detailsItem?.let { item ->
        val encrypted = isEncrypted(item)
        FileDetailsSheet(
            item = item,
            isDownloaded = isDownloaded(item),
            isPinnedOffline = item.isPinnedOffline,
            onDownload = { onDownload(item) },
            onCopyToDownloads = { onCopyToDownloads(item) },
            onMove = onMoveToFolder?.let { { moveTarget = item } },
            onDelete = onDelete?.let { fn -> { fn(item) } },
            onToggleStar = onToggleStar?.let { fn -> { fn(item) } },
            onTogglePinOffline = onTogglePinOffline?.let { fn -> { fn(item) } },
            onShareLink = if (onShareLink != null && isShareLinkAvailable(item)) {
                { onShareLink(item) }
            } else {
                null
            },
            onDecrypt = if (encrypted && onDecrypt != null) {
                { onDecrypt(item) }
            } else {
                null
            },
            onSaveNote = onSaveNote?.let { fn -> { note -> fn(item, note) } },
            onToggleLock = onToggleLock?.let { fn -> { fn(item) } },
            onRename = onRename?.let { { renameTarget = item } },
            onMakeCopy = onCopyToFolder?.let { { copyTarget = item } },
            onPinToHomeScreen = onPinToHomeScreen?.let { fn -> { fn(item) } },
            onSendCopy = if (!encrypted && onSendCopy != null) {
                { onSendCopy(item) }
            } else {
                null
            },
            onDismiss = onDismissDetails,
        )
    }

    renameTarget?.let { target ->
        FileRenameDialog(
            currentName = target.fileName,
            onDismiss = { renameTarget = null },
            onConfirm = { newName ->
                onRename?.invoke(target, newName)
                renameTarget = null
            },
        )
    }

    moveTarget?.let { target ->
        MoveToFolderSheet(
            isCopy = false,
            initialChatId = target.chatId,
            loadFolders = loadFolders,
            loadSubfolders = loadSubfolders,
            onCreateSubfolder = onCreateSubfolder,
            onConfirm = { targetChatId, targetVirtualPath ->
                onMoveToFolder?.invoke(target, targetChatId, targetVirtualPath)
                moveTarget = null
            },
            onDismiss = { moveTarget = null },
        )
    }

    copyTarget?.let { target ->
        MoveToFolderSheet(
            isCopy = true,
            initialChatId = target.chatId,
            loadFolders = loadFolders,
            loadSubfolders = loadSubfolders,
            onCreateSubfolder = onCreateSubfolder,
            onConfirm = { targetChatId, targetVirtualPath ->
                onCopyToFolder?.invoke(target, targetChatId, targetVirtualPath)
                copyTarget = null
            },
            onDismiss = { copyTarget = null },
        )
    }
}
