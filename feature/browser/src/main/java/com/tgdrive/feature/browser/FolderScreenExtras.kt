package com.tgdrive.feature.browser

import android.content.Context
import android.content.Intent
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Upload
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material.icons.filled.Wifi
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import com.tgdrive.core.common.FileBucket
import com.tgdrive.core.common.Log
import com.tgdrive.core.common.classifyFile
import com.tgdrive.core.common.isTextPreviewable
import com.tgdrive.core.common.toHumanSize
import com.tgdrive.core.datastore.FileSort
import com.tgdrive.core.datastore.FileViewMode
import com.tgdrive.core.db.entity.FileCacheEntity
import com.tgdrive.core.download.NormalUploadOptions
import com.tgdrive.core.download.UploadConflictStrategy
import com.tgdrive.core.download.UploadEncryptionSpec
import com.tgdrive.core.download.UploadItem
import com.tgdrive.core.download.UploadStatus
import com.tgdrive.core.security.BackupCrypto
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
) {
    val ordered = remember(uploads) {
        uploads.sortedBy { if (it.status.isInQueue) 0 else 1 }
    }
    val hasFinished = uploads.any { !it.status.isActive }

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
                UploadStatus.CANCELLED -> MaterialTheme.colorScheme.onSurfaceVariant
                else -> MaterialTheme.colorScheme.secondary
            }
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(14.dp))
                    .background(MaterialTheme.colorScheme.surfaceContainer)
                    .padding(horizontal = 14.dp, vertical = 10.dp),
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
                                tint = MaterialTheme.colorScheme.tertiary,
                                modifier = Modifier.size(12.dp),
                            )
                        }
                    }
                    val sub = u.errorMessage ?: u.statusDetail ?: if (u.speedBytesPerSec > 0L) {
                        "${u.speedBytesPerSec.toHumanSize()}/s"
                    } else {
                        null
                    }
                    sub?.let { msg ->
                        Text(
                            text = msg,
                            style = TgTypography.Caption,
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
                    IconButton(onClick = { onPause(u.id) }, modifier = Modifier.size(28.dp)) {
                        Icon(
                            Icons.Filled.Pause,
                            contentDescription = stringResource(R.string.browser_upload_pause),
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(16.dp),
                        )
                    }
                    IconButton(onClick = { onCancel(u.id) }, modifier = Modifier.size(28.dp)) {
                        Icon(
                            Icons.Filled.Close,
                            contentDescription = stringResource(R.string.browser_upload_stop),
                            tint = MaterialTheme.colorScheme.error,
                            modifier = Modifier.size(16.dp),
                        )
                    }
                } else if (u.status == UploadStatus.PAUSED) {
                    IconButton(onClick = { onResume(u.id) }, modifier = Modifier.size(28.dp)) {
                        Icon(
                            Icons.Filled.PlayArrow,
                            contentDescription = stringResource(R.string.browser_upload_resume),
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(16.dp),
                        )
                    }
                    IconButton(onClick = { onCancel(u.id) }, modifier = Modifier.size(28.dp)) {
                        Icon(
                            Icons.Filled.Close,
                            contentDescription = stringResource(R.string.browser_upload_stop),
                            tint = MaterialTheme.colorScheme.error,
                            modifier = Modifier.size(16.dp),
                        )
                    }
                } else if ((u.status == UploadStatus.FAILED || u.status == UploadStatus.CANCELLED) && u.canRetry) {
                    IconButton(onClick = { onRetry(u.id) }, modifier = Modifier.size(28.dp)) {
                        Icon(
                            Icons.Filled.Refresh,
                            contentDescription = stringResource(R.string.browser_upload_retry),
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(16.dp),
                        )
                    }
                }
            }
        }
        if (hasFinished) {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                TextButton(onClick = onClear) {
                    Text(stringResource(R.string.browser_clear), style = TgTypography.Display.labelLarge)
                }
            }
        }
    }
}

@Composable
internal fun FolderNormalUploadDialog(
    folderName: String,
    defaultWifiOnly: Boolean = false,
    hasSavedPassphrase: Boolean = false,
    onSavePassphrase: ((String) -> Unit)? = null,
    onDismiss: () -> Unit,
    onConfirm: (NormalUploadOptions) -> Unit,
) {
    var conflict by remember { mutableStateOf(UploadConflictStrategy.SKIP) }
    var encrypt by remember { mutableStateOf(false) }
    var useSavedPassphrase by remember(hasSavedPassphrase) { mutableStateOf(hasSavedPassphrase) }
    var saveAsPassVault by remember { mutableStateOf(false) }
    var wifiOnly by remember(defaultWifiOnly) { mutableStateOf(defaultWifiOnly) }
    var password by remember { mutableStateOf("") }
    var confirm by remember { mutableStateOf("") }
    var showPwd by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    val errShort = stringResource(R.string.browser_enc_error_short)
    val errMismatch = stringResource(R.string.browser_enc_error_mismatch)
    val errPassvaultShort = stringResource(R.string.browser_enc_error_passvault_short)

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = MaterialTheme.colorScheme.surfaceContainer,
        title = {
            Text(
                stringResource(R.string.browser_folder_upload_title),
                color = MaterialTheme.colorScheme.onSurface,
                fontWeight = FontWeight.Bold,
            )
        },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Text(
                    stringResource(R.string.browser_folder_upload_desc, folderName),
                    style = TgTypography.Display.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    FilterChip(
                        selected = conflict == UploadConflictStrategy.SKIP,
                        onClick = { conflict = UploadConflictStrategy.SKIP },
                        label = { Text("Skip duplicates") },
                    )
                    FilterChip(
                        selected = conflict == UploadConflictStrategy.KEEP_BOTH,
                        onClick = { conflict = UploadConflictStrategy.KEEP_BOTH },
                        label = { Text("Keep both") },
                    )
                    FilterChip(
                        selected = conflict == UploadConflictStrategy.REPLACE,
                        onClick = { conflict = UploadConflictStrategy.REPLACE },
                        label = { Text("Replace") },
                    )
                }
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .toggleable(value = encrypt, role = Role.Switch, onValueChange = {
                            encrypt = it
                            error = null
                        })
                        .padding(vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(Icons.Filled.Lock, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                    Spacer(Modifier.width(10.dp))
                    Text(
                        stringResource(R.string.browser_folder_encrypt_label),
                        style = TgTypography.Display.bodyMedium,
                        modifier = Modifier.weight(1f),
                    )
                    Switch(checked = encrypt, onCheckedChange = null)
                }
                if (encrypt) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        FilterChip(
                            selected = useSavedPassphrase,
                            enabled = hasSavedPassphrase,
                            onClick = {
                                if (hasSavedPassphrase) {
                                    useSavedPassphrase = true
                                    error = null
                                }
                            },
                            label = { Text(stringResource(R.string.browser_enc_mode_passvault)) },
                        )
                        FilterChip(
                            selected = !useSavedPassphrase,
                            onClick = {
                                useSavedPassphrase = false
                                error = null
                            },
                            label = { Text(stringResource(R.string.browser_enc_mode_custom)) },
                        )
                    }
                    if (!useSavedPassphrase) {
                        OutlinedTextField(
                            value = password,
                            onValueChange = {
                                password = it
                                error = null
                            },
                            label = { Text(stringResource(R.string.browser_enc_password_label)) },
                            singleLine = true,
                            visualTransformation = if (showPwd) {
                                VisualTransformation.None
                            } else {
                                PasswordVisualTransformation()
                            },
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                            trailingIcon = {
                                IconButton(onClick = { showPwd = !showPwd }) {
                                    Icon(
                                        if (showPwd) Icons.Filled.VisibilityOff else Icons.Filled.Visibility,
                                        contentDescription = null,
                                    )
                                }
                            },
                            modifier = Modifier.fillMaxWidth(),
                        )
                        OutlinedTextField(
                            value = confirm,
                            onValueChange = {
                                confirm = it
                                error = null
                            },
                            label = { Text(stringResource(R.string.browser_enc_confirm_password_label)) },
                            singleLine = true,
                            visualTransformation = if (showPwd) {
                                VisualTransformation.None
                            } else {
                                PasswordVisualTransformation()
                            },
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                            modifier = Modifier.fillMaxWidth(),
                        )
                        if (!hasSavedPassphrase && onSavePassphrase != null) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(8.dp))
                                    .toggleable(
                                        value = saveAsPassVault,
                                        role = Role.Checkbox,
                                        onValueChange = {
                                            saveAsPassVault = it
                                            error = null
                                        },
                                    ),
                            ) {
                                Checkbox(checked = saveAsPassVault, onCheckedChange = null)
                                Text(
                                    stringResource(R.string.browser_enc_save_passvault),
                                    style = TgTypography.Caption,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                    }
                }
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .toggleable(value = wifiOnly, role = Role.Switch, onValueChange = { wifiOnly = it })
                        .padding(vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(Icons.Filled.Wifi, contentDescription = null, tint = MaterialTheme.colorScheme.secondary)
                    Spacer(Modifier.width(10.dp))
                    Text(
                        stringResource(R.string.browser_upload_wifi_only),
                        style = TgTypography.Display.bodyMedium,
                        modifier = Modifier.weight(1f),
                    )
                    Switch(checked = wifiOnly, onCheckedChange = null)
                }
                error?.let {
                    Text(it, style = TgTypography.Caption, color = MaterialTheme.colorScheme.error)
                }
            }
        },
        confirmButton = {
            TextButton(onClick = {
                when {
                    encrypt && !useSavedPassphrase && password.length < 4 -> error = errShort
                    encrypt && !useSavedPassphrase && password != confirm -> error = errMismatch
                    encrypt && !useSavedPassphrase && saveAsPassVault && password.trim().length < 8 ->
                        error = errPassvaultShort
                    else -> {
                        if (encrypt && !useSavedPassphrase && saveAsPassVault) {
                            onSavePassphrase?.invoke(password.trim())
                        }
                        onConfirm(
                            NormalUploadOptions(
                                conflictStrategy = conflict,
                                encryption = UploadEncryptionSpec(
                                    enabled = encrypt,
                                    useSavedPassphrase = useSavedPassphrase,
                                    customPassphrase = if (encrypt && !useSavedPassphrase) password else null,
                                ),
                                wifiOnly = wifiOnly,
                            ),
                        )
                    }
                }
            }) {
                Text(stringResource(R.string.browser_action_upload), fontWeight = FontWeight.Bold)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.browser_cancel)) }
        },
    )
}

internal fun other(mode: FileViewMode) = if (mode == FileViewMode.GRID) FileViewMode.LIST else FileViewMode.GRID

internal fun handleFileTap(
    messageId: Long,
    items: List<FileCacheEntity>,
    vm: FolderViewModel,
    onOpenVideo: (Long, Long) -> Unit,
    onOpenImage: (Long, Long) -> Unit,
    onOpenPdf: (Long, Long) -> Unit,
    onOpenZip: (Long) -> Unit,
    onOpenText: (Long, Long) -> Unit,
    context: Context,
    noAppMessage: String,
) {
    val item = items.find { it.messageId == messageId } ?: return
    val localPath = vm.getLocalPath(messageId)
    vm.markAccessed(messageId)
    val bucket = classifyFile(item.mimeType, item.fileName)
    when {
        BackupCrypto.isEncryptedFileName(item.fileName) -> {
            vm.startDecryptFlow(item)
        }
        bucket == FileBucket.ARCHIVES && item.fileName.lowercase().endsWith(".zip") -> {
            if (localPath == null) vm.downloadFile(item)
            onOpenZip(messageId)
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

