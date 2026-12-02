package com.tgdrive.feature.upload

import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.CloudUpload
import androidx.compose.material.icons.filled.Crop
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.InsertDriveFile
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Movie
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material.icons.filled.Wifi
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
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
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import com.tgdrive.core.common.toHumanSize
import com.tgdrive.core.download.NormalUploadOptions
import com.tgdrive.core.download.UploadConflictStrategy
import com.tgdrive.core.download.UploadEncryptionSpec
import com.tgdrive.core.download.UploadFileItem
import com.tgdrive.core.zip.ZipCompressionMode
import com.tgdrive.designsystem.theme.TgTypography
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

sealed interface FileReviewAction {
    data class NormalUpload(
        val files: List<UploadFileItem>,
        val options: NormalUploadOptions,
    ) : FileReviewAction

    data class PackAsZip(
        val files: List<UploadFileItem>,
        val options: ZipUploadOptions,
    ) : FileReviewAction
}

@Composable
fun FileUploadReviewDialog(
    initialFiles: List<UploadFileItem>,
    onDismiss: () -> Unit,
    onConfirm: (FileReviewAction) -> Unit,
    defaultWifiOnly: Boolean = false,
    hasSavedPassphrase: Boolean = false,
    onSavePassphrase: ((String) -> Unit)? = null,
) {
    val files = remember(initialFiles) {
        mutableStateListOf<UploadFileItem>().apply { addAll(initialFiles) }
    }
    var editingIndex by remember { mutableIntStateOf(-1) }
    var renameDraft by remember { mutableStateOf("") }
    var cropTargetIndex by remember { mutableIntStateOf(-1) }

    var packAsZip by remember { mutableStateOf(false) }
    var zipName by remember {
        mutableStateOf("files_${SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())}")
    }
    var compressionMode by remember { mutableStateOf(ZipCompressionMode.SMART) }
    var conflictStrategy by remember { mutableStateOf(UploadConflictStrategy.SKIP) }
    var autoSplitOversized by remember { mutableStateOf(true) }

    var encrypt by remember { mutableStateOf(false) }
    var useSavedPassphrase by remember(hasSavedPassphrase) { mutableStateOf(hasSavedPassphrase) }
    var saveAsPassVault by remember { mutableStateOf(false) }
    var password by remember { mutableStateOf("") }
    var confirm by remember { mutableStateOf("") }
    var showPassword by remember { mutableStateOf(false) }
    var wifiOnly by remember(defaultWifiOnly) { mutableStateOf(defaultWifiOnly) }
    var error by remember { mutableStateOf<String?>(null) }

    val errEmptyName = stringResource(R.string.upload_zip_error_empty_name)
    val errEmptyPwd = stringResource(R.string.upload_zip_error_empty_password)
    val errMismatch = stringResource(R.string.upload_zip_error_mismatch)
    val errShort = stringResource(R.string.upload_zip_error_short)
    val errSaveShort = stringResource(R.string.upload_encrypt_error_passvault_short)

    val totalBytes = files.sumOf { it.sizeBytes.coerceAtLeast(0L) }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = MaterialTheme.colorScheme.surfaceContainer,
        title = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    Icons.Filled.CloudUpload,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(22.dp),
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    stringResource(R.string.upload_review_title, files.size, totalBytes.toHumanSize()),
                    style = TgTypography.Display.titleMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                    fontWeight = FontWeight.Bold,
                )
            }
        },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                if (files.isEmpty()) {
                    Text(
                        stringResource(R.string.upload_review_empty),
                        style = TgTypography.Display.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                    )
                } else {
                    LazyColumn(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(max = 180.dp)
                            .clip(RoundedCornerShape(12.dp))
                            .background(MaterialTheme.colorScheme.surfaceContainerHigh)
                            .padding(vertical = 4.dp),
                    ) {
                        itemsIndexed(files) { idx, item ->
                            if (editingIndex == idx) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 8.dp, vertical = 4.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    OutlinedTextField(
                                        value = renameDraft,
                                        onValueChange = { renameDraft = it },
                                        singleLine = true,
                                        modifier = Modifier.weight(1f),
                                    )
                                    IconButton(onClick = {
                                        val clean = renameDraft.trim()
                                        if (clean.isNotEmpty() && idx in files.indices) {
                                            files[idx] = files[idx].copy(displayName = clean)
                                        }
                                        editingIndex = -1
                                    }) {
                                        Icon(
                                            Icons.Filled.Check,
                                            contentDescription = stringResource(R.string.upload_review_save_name),
                                            tint = MaterialTheme.colorScheme.primary,
                                        )
                                    }
                                }
                            } else {
                                    val isImageItem = item.mimeType.startsWith("image/", ignoreCase = true) ||
                                        item.displayName.substringAfterLast('.', "").lowercase() in
                                        setOf("jpg", "jpeg", "png", "webp", "bmp", "heic", "heif")
                                    val isVideoItem = item.mimeType.startsWith("video/", ignoreCase = true) ||
                                        item.displayName.substringAfterLast('.', "").lowercase() in
                                        setOf("mp4", "mkv", "mov", "webm", "avi")
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(start = 12.dp, end = 4.dp, top = 4.dp, bottom = 4.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .size(38.dp)
                                            .clip(RoundedCornerShape(8.dp))
                                            .background(MaterialTheme.colorScheme.surfaceContainerHighest),
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        if (isImageItem || isVideoItem) {
                                            AsyncImage(
                                                model = item.uri,
                                                contentDescription = item.displayName,
                                                contentScale = ContentScale.Crop,
                                                modifier = Modifier.fillMaxSize(),
                                            )
                                        } else {
                                            Icon(
                                                imageVector = Icons.Filled.InsertDriveFile,
                                                contentDescription = null,
                                                tint = MaterialTheme.colorScheme.primary,
                                                modifier = Modifier.size(20.dp),
                                            )
                                        }
                                        if (isVideoItem) {
                                            Icon(
                                                imageVector = Icons.Filled.Movie,
                                                contentDescription = null,
                                                tint = MaterialTheme.colorScheme.onPrimary.copy(alpha = 0.9f),
                                                modifier = Modifier.size(16.dp),
                                            )
                                        }
                                    }
                                    Spacer(Modifier.width(10.dp))
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = item.displayName,
                                            style = TgTypography.Display.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurface,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                        Text(
                                            text = item.sizeBytes.toHumanSize(),
                                            style = TgTypography.Caption,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        )
                                    }
                                    if (isImageItem) {
                                        IconButton(
                                            onClick = { cropTargetIndex = idx },
                                            modifier = Modifier.size(32.dp),
                                        ) {
                                            Icon(
                                                Icons.Filled.Crop,
                                                contentDescription = stringResource(R.string.upload_crop_action),
                                                modifier = Modifier.size(16.dp),
                                                tint = MaterialTheme.colorScheme.primary,
                                            )
                                        }
                                    }
                                    IconButton(
                                        onClick = {
                                            editingIndex = idx
                                            renameDraft = item.displayName
                                        },
                                        modifier = Modifier.size(32.dp),
                                    ) {
                                        Icon(
                                            Icons.Filled.Edit,
                                            contentDescription = stringResource(R.string.upload_review_rename),
                                            modifier = Modifier.size(16.dp),
                                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                        )
                                    }
                                    IconButton(
                                        onClick = {
                                            if (idx in files.indices) {
                                                files.removeAt(idx)
                                                editingIndex = -1
                                            }
                                        },
                                        modifier = Modifier.size(32.dp),
                                    ) {
                                        Icon(
                                            Icons.Filled.Close,
                                            contentDescription = stringResource(R.string.upload_review_remove),
                                            modifier = Modifier.size(16.dp),
                                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                        )
                                    }
                                }
                            }
                        }
                    }
                }

                // Pack as ZIP switch
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .toggleable(
                            value = packAsZip,
                            role = Role.Switch,
                            onValueChange = { packAsZip = it },
                        )
                        .padding(vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            stringResource(R.string.upload_review_pack_zip),
                            style = TgTypography.Display.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                        Text(
                            stringResource(R.string.upload_review_pack_zip_desc),
                            style = TgTypography.Caption,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Switch(checked = packAsZip, onCheckedChange = null)
                }

                if (packAsZip) {
                    OutlinedTextField(
                        value = zipName,
                        onValueChange = {
                            zipName = it
                            error = null
                        },
                        label = { Text(stringResource(R.string.upload_zip_name_label)) },
                        singleLine = true,
                        trailingIcon = {
                            Text(
                                stringResource(R.string.upload_zip_suffix),
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(end = 12.dp),
                            )
                        },
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(12.dp),
                    )
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        FilterChip(
                            selected = compressionMode == ZipCompressionMode.SMART,
                            onClick = { compressionMode = ZipCompressionMode.SMART },
                            label = { Text(stringResource(R.string.upload_zip_comp_smart)) },
                        )
                        FilterChip(
                            selected = compressionMode == ZipCompressionMode.STORE,
                            onClick = { compressionMode = ZipCompressionMode.STORE },
                            label = { Text(stringResource(R.string.upload_zip_comp_store)) },
                        )
                        FilterChip(
                            selected = compressionMode == ZipCompressionMode.DEFLATE,
                            onClick = { compressionMode = ZipCompressionMode.DEFLATE },
                            label = { Text(stringResource(R.string.upload_zip_comp_deflate)) },
                        )
                    }
                } else {
                    Text(
                        stringResource(R.string.upload_review_conflict_label),
                        style = TgTypography.Caption,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        FilterChip(
                            selected = conflictStrategy == UploadConflictStrategy.SKIP,
                            onClick = { conflictStrategy = UploadConflictStrategy.SKIP },
                            label = { Text(stringResource(R.string.upload_conflict_skip)) },
                        )
                        FilterChip(
                            selected = conflictStrategy == UploadConflictStrategy.KEEP_BOTH,
                            onClick = { conflictStrategy = UploadConflictStrategy.KEEP_BOTH },
                            label = { Text(stringResource(R.string.upload_conflict_keep_both)) },
                        )
                        FilterChip(
                            selected = conflictStrategy == UploadConflictStrategy.REPLACE,
                            onClick = { conflictStrategy = UploadConflictStrategy.REPLACE },
                            label = { Text(stringResource(R.string.upload_conflict_replace)) },
                        )
                    }
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp))
                            .toggleable(
                                value = autoSplitOversized,
                                role = Role.Switch,
                                onValueChange = { autoSplitOversized = it },
                            )
                            .padding(vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                stringResource(R.string.upload_review_auto_split),
                                style = TgTypography.Display.bodySmall,
                                color = MaterialTheme.colorScheme.onSurface,
                            )
                            Text(
                                stringResource(R.string.upload_review_auto_split_desc),
                                style = TgTypography.Caption,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        Switch(checked = autoSplitOversized, onCheckedChange = null)
                    }
                }

                // Encryption section (for both normal files -> .tgenc and packed ZIP!)
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .toggleable(
                            value = encrypt,
                            role = Role.Switch,
                            onValueChange = {
                                encrypt = it
                                error = null
                            },
                        )
                        .padding(vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(
                        Icons.Filled.Lock,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(20.dp),
                    )
                    Column(
                        modifier = Modifier
                            .weight(1f)
                            .padding(horizontal = 10.dp),
                    ) {
                        Text(
                            stringResource(R.string.upload_review_encrypt_title),
                            style = TgTypography.Display.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                        Text(
                            if (packAsZip) {
                                stringResource(R.string.upload_zip_encrypt_desc)
                            } else {
                                stringResource(R.string.upload_review_encrypt_files_desc)
                            },
                            style = TgTypography.Caption,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Switch(checked = encrypt, onCheckedChange = null)
                }

                if (encrypt) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        FilterChip(
                            selected = useSavedPassphrase,
                            enabled = hasSavedPassphrase,
                            onClick = {
                                if (hasSavedPassphrase) {
                                    useSavedPassphrase = true
                                    error = null
                                }
                            },
                            label = { Text(stringResource(R.string.upload_encrypt_vault_key)) },
                        )
                        FilterChip(
                            selected = !useSavedPassphrase,
                            onClick = {
                                useSavedPassphrase = false
                                error = null
                            },
                            label = { Text(stringResource(R.string.upload_encrypt_custom_password)) },
                        )
                    }
                    if (useSavedPassphrase) {
                        Text(
                            stringResource(R.string.upload_encrypt_vault_hint),
                            style = TgTypography.Caption,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    } else {
                        OutlinedTextField(
                            value = password,
                            onValueChange = {
                                password = it
                                error = null
                            },
                            label = { Text(stringResource(R.string.upload_zip_password)) },
                            singleLine = true,
                            visualTransformation = if (showPassword) {
                                VisualTransformation.None
                            } else {
                                PasswordVisualTransformation()
                            },
                            keyboardOptions = KeyboardOptions(
                                keyboardType = KeyboardType.Password,
                                imeAction = ImeAction.Next,
                            ),
                            trailingIcon = {
                                IconButton(onClick = { showPassword = !showPassword }) {
                                    Icon(
                                        if (showPassword) Icons.Filled.VisibilityOff else Icons.Filled.Visibility,
                                        contentDescription = null,
                                    )
                                }
                            },
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(12.dp),
                        )
                        if (password.isNotEmpty()) {
                            PasswordStrengthMeter(password = password)
                        }
                        OutlinedTextField(
                            value = confirm,
                            onValueChange = {
                                confirm = it
                                error = null
                            },
                            label = { Text(stringResource(R.string.upload_zip_confirm)) },
                            singleLine = true,
                            visualTransformation = if (showPassword) {
                                VisualTransformation.None
                            } else {
                                PasswordVisualTransformation()
                            },
                            keyboardOptions = KeyboardOptions(
                                keyboardType = KeyboardType.Password,
                                imeAction = ImeAction.Done,
                            ),
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(12.dp),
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
                                    stringResource(R.string.upload_encrypt_save_as_passvault),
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
                        .toggleable(
                            value = wifiOnly,
                            role = Role.Switch,
                            onValueChange = { wifiOnly = it },
                        )
                        .padding(vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(
                        Icons.Filled.Wifi,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.secondary,
                        modifier = Modifier.size(20.dp),
                    )
                    Column(
                        modifier = Modifier
                            .weight(1f)
                            .padding(horizontal = 10.dp),
                    ) {
                        Text(
                            stringResource(R.string.upload_wifi_only_title),
                            style = TgTypography.Display.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                        Text(
                            stringResource(R.string.upload_wifi_only_desc),
                            style = TgTypography.Caption,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Switch(checked = wifiOnly, onCheckedChange = null)
                }

                error?.let {
                    Text(it, style = TgTypography.Display.bodySmall, color = MaterialTheme.colorScheme.error)
                }
            }
        },
        confirmButton = {
            TextButton(
                enabled = files.isNotEmpty(),
                onClick = {
                    val cleanZip = zipName.trim().removeSuffix(".zip")
                    val trimmedPwd = password.trim()
                    val trimmedConfirm = confirm.trim()
                    when {
                        packAsZip && cleanZip.isBlank() -> error = errEmptyName
                        encrypt && !useSavedPassphrase && trimmedPwd.isBlank() -> error = errEmptyPwd
                        encrypt && !useSavedPassphrase && trimmedPwd != trimmedConfirm -> error = errMismatch
                        encrypt && !useSavedPassphrase && saveAsPassVault && trimmedPwd.length < 8 -> error = errSaveShort
                        encrypt && !useSavedPassphrase && trimmedPwd.length < 4 -> error = errShort
                        packAsZip -> {
                            if (encrypt && !useSavedPassphrase && saveAsPassVault) {
                                onSavePassphrase?.invoke(trimmedPwd)
                            }
                            onConfirm(
                                FileReviewAction.PackAsZip(
                                    files = files.toList(),
                                    options = ZipUploadOptions(
                                        name = cleanZip,
                                        password = if (encrypt && !useSavedPassphrase) trimmedPwd else null,
                                        useSavedPassphrase = encrypt && useSavedPassphrase,
                                        compressionMode = compressionMode,
                                        wifiOnly = wifiOnly,
                                    ),
                                ),
                            )
                        }
                        else -> {
                            if (encrypt && !useSavedPassphrase && saveAsPassVault) {
                                onSavePassphrase?.invoke(trimmedPwd)
                            }
                            onConfirm(
                                FileReviewAction.NormalUpload(
                                    files = files.toList(),
                                    options = NormalUploadOptions(
                                        conflictStrategy = conflictStrategy,
                                        encryption = UploadEncryptionSpec(
                                            enabled = encrypt,
                                            useSavedPassphrase = useSavedPassphrase,
                                            customPassphrase = if (encrypt && !useSavedPassphrase) trimmedPwd else null,
                                        ),
                                        autoSplitOversized = autoSplitOversized,
                                        wifiOnly = wifiOnly,
                                    ),
                                ),
                            )
                        }
                    }
                },
            ) {
                Text(
                    when {
                        encrypt -> stringResource(R.string.upload_encrypt_and_upload)
                        packAsZip -> stringResource(R.string.upload_pack_and_upload)
                        else -> stringResource(R.string.upload_zip_action)
                    },
                    color = MaterialTheme.colorScheme.primary,
                    fontWeight = FontWeight.SemiBold,
                )
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(
                    stringResource(R.string.upload_zip_cancel),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        },
    )

    val cropItem = files.getOrNull(cropTargetIndex)
    if (cropItem != null) {
        ImageCropRotateDialog(
            sourceUri = cropItem.uri,
            displayName = cropItem.displayName,
            onDismiss = { cropTargetIndex = -1 },
            onResult = { editedUri, newSize ->
                val targetIdx = cropTargetIndex
                cropTargetIndex = -1
                if (targetIdx in files.indices) {
                    val renamed = if (files[targetIdx].displayName.endsWith(".jpg", ignoreCase = true) ||
                        files[targetIdx].displayName.endsWith(".jpeg", ignoreCase = true)
                    ) {
                        files[targetIdx].displayName
                    } else {
                        files[targetIdx].displayName.substringBeforeLast('.') + ".jpg"
                    }
                    files[targetIdx] = files[targetIdx].copy(
                        uri = editedUri,
                        displayName = renamed,
                        mimeType = "image/jpeg",
                        sizeBytes = newSize,
                    )
                }
            },
        )
    }
}
