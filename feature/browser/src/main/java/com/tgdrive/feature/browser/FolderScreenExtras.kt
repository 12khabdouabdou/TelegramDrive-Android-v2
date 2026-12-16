package com.tgdrive.feature.browser

import android.content.Context
import android.content.Intent
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Upload
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Button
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
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import com.tgdrive.core.common.FileBucket
import com.tgdrive.core.common.Log
import com.tgdrive.core.common.classifyFile
import com.tgdrive.core.common.isHtmlFile
import com.tgdrive.core.common.isTextPreviewable
import com.tgdrive.core.common.toHumanSize
import com.tgdrive.core.datastore.FileSort
import com.tgdrive.core.datastore.FileViewMode
import com.tgdrive.core.db.entity.FileCacheEntity
import com.tgdrive.core.download.NormalUploadOptions
import com.tgdrive.core.download.UploadConflictStrategy
import com.tgdrive.core.download.UploadItem
import com.tgdrive.core.download.UploadStatus
import com.tgdrive.core.security.BackupCrypto
import com.tgdrive.designsystem.theme.TgShapes
import com.tgdrive.designsystem.theme.TgTypography
import java.io.File

@Composable
internal fun UploadsStrip(
    uploads: List<UploadItem>,
    onPause: (String) -> Unit,
    onResume: (String) -> Unit,
    onCancel: (String) -> Unit,
    onRetry: (String) -> Unit,
    onClear: () -> Unit,
    onOpenTransfers: () -> Unit = {},
) {
    val ordered = remember(uploads) {
        uploads.sortedBy { if (it.status.isInQueue) 0 else 1 }
    }
    val hasFinished = uploads.any { !it.status.isActive }
    val hiddenCount = (ordered.size - 3).coerceAtLeast(0)

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 4.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        ordered.take(3).forEach { u ->
            val tint = when (u.status) {
                UploadStatus.DONE -> MaterialTheme.colorScheme.tertiary
                UploadStatus.FAILED -> MaterialTheme.colorScheme.error
                UploadStatus.PAUSED, UploadStatus.CANCELLED -> MaterialTheme.colorScheme.onSurfaceVariant
                else -> MaterialTheme.colorScheme.primary
            }
            Surface(
                shape = TgShapes.Large,
                color = MaterialTheme.colorScheme.surfaceContainer,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 14.dp, end = 4.dp, top = 8.dp, bottom = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (u.status.isActive) {
                        if (u.status == UploadStatus.QUEUED) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(20.dp),
                                color = tint,
                                strokeWidth = 2.dp,
                            )
                        } else {
                            CircularProgressIndicator(
                                progress = { u.progress.coerceIn(0f, 1f) },
                                modifier = Modifier.size(20.dp),
                                color = tint,
                                strokeWidth = 2.dp,
                            )
                        }
                    } else {
                        Box(
                            modifier = Modifier
                                .size(20.dp)
                                .clip(CircleShape)
                                .background(tint.copy(alpha = 0.15f)),
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(
                                when (u.status) {
                                    UploadStatus.DONE -> Icons.Filled.CheckCircle
                                    UploadStatus.FAILED -> Icons.Filled.Warning
                                    UploadStatus.CANCELLED -> Icons.Filled.Close
                                    else -> Icons.Filled.Upload
                                },
                                contentDescription = null,
                                tint = tint,
                                modifier = Modifier.size(14.dp),
                            )
                        }
                    }
                    Column(
                        modifier = Modifier
                            .weight(1f)
                            .padding(horizontal = 12.dp),
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            Text(
                                text = u.fileName,
                                style = TgTypography.Display.bodySmall,
                                color = MaterialTheme.colorScheme.onSurface,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f, fill = false),
                            )
                            if (u.isEncrypted) {
                                Icon(
                                    Icons.Filled.Lock,
                                    contentDescription = stringResource(R.string.browser_encrypted_badge),
                                    tint = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.size(12.dp),
                                )
                            }
                        }
                        val sub = u.errorMessage ?: u.statusDetail ?: if (u.speedBytesPerSec > 0L) {
                            val eta = u.etaSeconds?.takeIf { it > 0L }?.let { " · ETA ${formatUploadEta(it)}" }.orEmpty()
                            "${u.speedBytesPerSec.toHumanSize()}/s$eta"
                        } else {
                            null
                        }
                        sub?.let { msg ->
                            Text(
                                text = msg,
                                style = TgTypography.Mono.copy(fontSize = TgTypography.Caption.fontSize),
                                color = if (u.status == UploadStatus.FAILED) {
                                    MaterialTheme.colorScheme.error
                                } else {
                                    MaterialTheme.colorScheme.onSurfaceVariant
                                },
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                    Text(
                        text = when (u.status) {
                            UploadStatus.QUEUED -> stringResource(R.string.browser_upload_queued)
                            UploadStatus.PREPARING -> stringResource(R.string.browser_upload_preparing)
                            UploadStatus.PACKING -> stringResource(R.string.browser_upload_packing)
                            UploadStatus.ENCRYPTING -> stringResource(R.string.browser_upload_encrypting)
                            UploadStatus.UPLOADING -> "${(u.progress * 100).toInt()}%"
                            UploadStatus.PAUSED -> stringResource(R.string.browser_upload_paused)
                            UploadStatus.DONE -> stringResource(R.string.browser_upload_done)
                            UploadStatus.FAILED -> stringResource(R.string.browser_upload_failed)
                            UploadStatus.CANCELLED -> stringResource(R.string.browser_upload_cancelled)
                        },
                        style = TgTypography.Mono,
                        color = tint,
                        fontWeight = FontWeight.Bold,
                    )
                    if (u.status.isActive) {
                        IconButton(onClick = { onPause(u.id) }, modifier = Modifier.size(48.dp)) {
                            Icon(
                                Icons.Filled.Pause,
                                contentDescription = stringResource(R.string.browser_upload_pause),
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(18.dp),
                            )
                        }
                        IconButton(onClick = { onCancel(u.id) }, modifier = Modifier.size(48.dp)) {
                            Icon(
                                Icons.Filled.Close,
                                contentDescription = stringResource(R.string.browser_upload_stop),
                                tint = MaterialTheme.colorScheme.error,
                                modifier = Modifier.size(18.dp),
                            )
                        }
                    } else if (u.status == UploadStatus.PAUSED) {
                        IconButton(onClick = { onResume(u.id) }, modifier = Modifier.size(48.dp)) {
                            Icon(
                                Icons.Filled.PlayArrow,
                                contentDescription = stringResource(R.string.browser_upload_resume),
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(18.dp),
                            )
                        }
                        IconButton(onClick = { onCancel(u.id) }, modifier = Modifier.size(48.dp)) {
                            Icon(
                                Icons.Filled.Close,
                                contentDescription = stringResource(R.string.browser_upload_stop),
                                tint = MaterialTheme.colorScheme.error,
                                modifier = Modifier.size(18.dp),
                            )
                        }
                    } else if ((u.status == UploadStatus.FAILED || u.status == UploadStatus.CANCELLED) && u.canRetry) {
                        IconButton(onClick = { onRetry(u.id) }, modifier = Modifier.size(48.dp)) {
                            Icon(
                                Icons.Filled.Refresh,
                                contentDescription = stringResource(R.string.browser_upload_retry),
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(18.dp),
                            )
                        }
                    }
                }
            }
        }
        if (hiddenCount > 0) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 48.dp)
                    .clip(TgShapes.Large)
                    .clickable(onClick = onOpenTransfers)
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = stringResource(R.string.browser_uploads_more, hiddenCount),
                    style = TgTypography.Caption,
                    color = MaterialTheme.colorScheme.primary,
                    fontWeight = FontWeight.SemiBold,
                )
            }
        }
        if (hasFinished) {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                TextButton(
                    onClick = onClear,
                    modifier = Modifier.heightIn(min = 48.dp),
                ) {
                    Text(stringResource(R.string.browser_clear), style = TgTypography.Display.labelLarge)
                }
            }
        }
    }
}

private fun formatUploadEta(seconds: Long): String {
    val hrs = seconds / 3600L
    val mins = (seconds % 3600L) / 60L
    val secs = seconds % 60L
    return when {
        hrs > 0L -> "${hrs}h ${mins}m"
        mins > 0L -> "${mins}m ${secs}s"
        else -> "${secs}s"
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun FolderNormalUploadDialog(
    folderName: String,
    defaultWifiOnly: Boolean = false,
    hasSavedPassphrase: Boolean = false,
    onSavePassphrase: ((String) -> Unit)? = null,
    onDismiss: () -> Unit,
    onConfirm: (NormalUploadOptions) -> Unit,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var conflict by remember { mutableStateOf(UploadConflictStrategy.SKIP) }
    val security = com.tgdrive.core.ui.rememberUploadSecurityState(
        defaultWifiOnly = defaultWifiOnly,
        hasSavedPassphrase = hasSavedPassphrase,
    )
    val errEmpty = stringResource(com.tgdrive.core.ui.R.string.upload_zip_error_empty_password)
    val errShort = stringResource(R.string.browser_enc_error_short)
    val errMismatch = stringResource(R.string.browser_enc_error_mismatch)
    val errPassvaultShort = stringResource(R.string.browser_enc_error_passvault_short)

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        shape = com.tgdrive.designsystem.theme.TgShapes.BottomSheet,
        containerColor = MaterialTheme.colorScheme.surfaceContainer,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .imePadding()
                .navigationBarsPadding()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text(
                stringResource(R.string.browser_folder_upload_title),
                style = TgTypography.Display.titleMedium,
                color = MaterialTheme.colorScheme.onSurface,
                fontWeight = FontWeight.Bold,
            )
            Text(
                stringResource(R.string.browser_folder_upload_desc, folderName),
                style = TgTypography.Display.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            com.tgdrive.core.ui.ConflictStrategyRow(
                selected = conflict,
                onSelect = { conflict = it },
            )
            com.tgdrive.core.ui.UploadSecuritySection(
                state = security,
                hasSavedPassphrase = hasSavedPassphrase,
                canSavePassphrase = onSavePassphrase != null,
                encryptTitle = stringResource(R.string.browser_folder_encrypt_label),
                encryptSubtitle = null,
            )
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 4.dp),
                horizontalArrangement = Arrangement.End,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                TextButton(
                    onClick = onDismiss,
                    modifier = Modifier.heightIn(min = 48.dp),
                ) {
                    Text(stringResource(R.string.browser_cancel))
                }
                Spacer(Modifier.width(8.dp))
                Button(
                    shape = TgShapes.Large,
                    modifier = Modifier.heightIn(min = 48.dp),
                    onClick = {
                        if (security.validate(errEmpty, errMismatch, errShort, errPassvaultShort)) {
                            val custom = security.effectiveCustomPassphrase()
                            if (custom != null && security.saveAsPassVault) {
                                onSavePassphrase?.invoke(custom)
                            }
                            onConfirm(
                                NormalUploadOptions(
                                    conflictStrategy = conflict,
                                    encryption = security.toEncryptionSpec(),
                                    wifiOnly = security.wifiOnly,
                                ),
                            )
                        }
                    },
                ) {
                    Text(stringResource(R.string.browser_action_upload), fontWeight = FontWeight.Bold)
                }
            }
        }
    }
}

internal fun other(mode: FileViewMode) = if (mode == FileViewMode.GRID) FileViewMode.LIST else FileViewMode.GRID

internal fun handleFileTap(
    messageId: Long,
    items: List<FileCacheEntity>,
    vm: FolderViewModel,
    onOpenVideo: (Long, Long) -> Unit,
    onOpenImage: (Long, Long) -> Unit,
    onOpenPdf: (Long, Long) -> Unit,
    onOpenZip: (Long, Long) -> Unit,
    onOpenText: (Long, Long) -> Unit,
    onOpenHtml: (Long, Long) -> Unit = { _, _ -> },
    context: Context,
    noAppMessage: String,
) {
    val item = items.find { it.messageId == messageId } ?: return
    val localPath = vm.getLocalPath(messageId)
    vm.markAccessed(messageId)
    val bucket = classifyFile(item.mimeType, item.fileName)
    when {
        BackupCrypto.isEncryptedFileName(item.fileName) -> {
            val logicalPlain = BackupCrypto.stripEncryptedExtension(item.fileName)
            if (isHtmlFile(null, logicalPlain) && vm.hasVaultPassphrase()) {
                onOpenHtml(item.chatId, messageId)
            } else {
                vm.startDecryptFlow(item)
            }
        }
        bucket == FileBucket.ARCHIVES && item.fileName.lowercase().endsWith(".zip") -> {
            onOpenZip(item.chatId, messageId)
        }
        bucket == FileBucket.VIDEOS -> {
            onOpenVideo(item.chatId, messageId)
        }
        bucket == FileBucket.IMAGES -> {
            if (localPath == null) vm.downloadFile(item)
            onOpenImage(item.chatId, messageId)
        }
        bucket == FileBucket.PDF -> {
            if (localPath == null) vm.downloadFile(item)
            onOpenPdf(item.chatId, messageId)
        }
        isHtmlFile(item.mimeType, item.fileName) -> {
            onOpenHtml(item.chatId, messageId)
        }
        isTextPreviewable(item.mimeType, item.fileName) -> {
            if (localPath == null) vm.downloadFile(item)
            onOpenText(item.chatId, messageId)
        }
        bucket == FileBucket.AUDIO -> {
            vm.playAudioFromFolder(item)
        }
        localPath != null -> {
            try {
                val file = File(localPath)
                val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
                val intent = Intent(Intent.ACTION_VIEW).apply {
                    setDataAndType(uri, item.mimeType ?: "*/*")
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                }
                context.startActivity(intent)
            } catch (t: Throwable) {
                Log.w("handleFileTap: no app to open file", t)
                vm.showSnackbar(noAppMessage)
            }
        }
        else -> {
            vm.downloadFile(item)
            vm.showSnackbar(context.getString(R.string.browser_downloading_file, item.fileName))
        }
    }
}

@Composable
internal fun sortLabel(sort: FileSort): String =
    when (sort) {
        FileSort.NAME_ASC -> stringResource(R.string.browser_sort_name_asc)
        FileSort.NAME_DESC -> stringResource(R.string.browser_sort_name_desc)
        FileSort.SIZE_ASC -> stringResource(R.string.browser_sort_size_asc)
        FileSort.SIZE_DESC -> stringResource(R.string.browser_sort_size_desc)
        FileSort.DATE_ASC -> stringResource(R.string.browser_sort_date_asc)
        FileSort.DATE_DESC -> stringResource(R.string.browser_sort_date_desc)
    }

