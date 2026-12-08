package com.tgdrive.core.ui

import androidx.compose.foundation.BorderStroke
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
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.CloudUpload
import androidx.compose.material.icons.filled.InsertDriveFile
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Movie
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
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
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import com.tgdrive.core.common.toHumanSize
import com.tgdrive.core.download.NormalUploadOptions
import com.tgdrive.core.download.UploadConflictStrategy
import com.tgdrive.core.download.UploadFileItem
import com.tgdrive.core.zip.ZipCompressionMode
import com.tgdrive.designsystem.theme.TgShapes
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

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun FileUploadReviewDialog(
    initialFiles: List<UploadFileItem>,
    onDismiss: () -> Unit,
    onConfirm: (FileReviewAction) -> Unit,
    defaultWifiOnly: Boolean = false,
    hasSavedPassphrase: Boolean = false,
    onSavePassphrase: ((String) -> Unit)? = null,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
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
    val security = rememberUploadSecurityState(
        defaultWifiOnly = defaultWifiOnly,
        hasSavedPassphrase = hasSavedPassphrase,
    )

    val errEmptyName = stringResource(R.string.upload_zip_error_empty_name)
    val errEmptyPwd = stringResource(R.string.upload_zip_error_empty_password)
    val errMismatch = stringResource(R.string.upload_zip_error_mismatch)
    val errShort = stringResource(R.string.upload_zip_error_short)
    val errSaveShort = stringResource(R.string.upload_encrypt_error_passvault_short)

    val totalBytes = files.sumOf { it.sizeBytes.coerceAtLeast(0L) }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        shape = TgShapes.BottomSheet,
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

            if (files.isEmpty()) {
                Text(
                    stringResource(R.string.upload_review_empty),
                    style = TgTypography.Display.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                )
            } else {
                Surface(
                    shape = TgShapes.Large,
                    color = MaterialTheme.colorScheme.surfaceContainerHigh,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 4.dp),
                    ) {
                        files.forEachIndexed { idx, item ->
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
                                        shape = TgShapes.Large,
                                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                                        keyboardActions = KeyboardActions(
                                            onDone = {
                                                val clean = renameDraft.trim()
                                                if (clean.isNotEmpty() && idx in files.indices) {
                                                    files[idx] = files[idx].copy(displayName = clean)
                                                }
                                                editingIndex = -1
                                            },
                                        ),
                                        modifier = Modifier.weight(1f),
                                    )
                                    IconButton(
                                        onClick = {
                                            val clean = renameDraft.trim()
                                            if (clean.isNotEmpty() && idx in files.indices) {
                                                files[idx] = files[idx].copy(displayName = clean)
                                            }
                                            editingIndex = -1
                                        },
                                        modifier = Modifier.size(48.dp),
                                    ) {
                                        Icon(
                                            Icons.Filled.Check,
                                            contentDescription = stringResource(R.string.upload_review_save_name),
                                            tint = MaterialTheme.colorScheme.primary,
                                        )
                                    }
                                }
                            } else {
                                val ext = item.displayName.substringAfterLast('.', "").lowercase()
                                val isImageItem = item.mimeType.startsWith("image/", ignoreCase = true) ||
                                    ext in setOf("jpg", "jpeg", "png", "webp", "bmp", "heic", "heif")
                                val isVideoItem = item.mimeType.startsWith("video/", ignoreCase = true) ||
                                    ext in setOf("mp4", "mkv", "mov", "webm", "avi")
                                var rowMenuOpen by remember(item.uri, idx) { mutableStateOf(false) }
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .heightIn(min = 52.dp)
                                        .padding(start = 12.dp, end = 4.dp, top = 4.dp, bottom = 4.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .size(40.dp)
                                            .clip(TgShapes.Medium)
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
                                            style = TgTypography.Mono.copy(fontSize = TgTypography.Caption.fontSize),
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        )
                                    }
                                    Box {
                                        IconButton(
                                            onClick = { rowMenuOpen = true },
                                            modifier = Modifier.size(48.dp),
                                        ) {
                                            Icon(
                                                Icons.Filled.MoreVert,
                                                contentDescription = null,
                                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                            )
                                        }
                                        DropdownMenu(
                                            expanded = rowMenuOpen,
                                            onDismissRequest = { rowMenuOpen = false },
                                        ) {
                                            if (isImageItem) {
                                                DropdownMenuItem(
                                                    text = { Text(stringResource(R.string.upload_crop_action)) },
                                                    onClick = {
                                                        rowMenuOpen = false
                                                        cropTargetIndex = idx
                                                    },
                                                )
                                            }
                                            DropdownMenuItem(
                                                text = { Text(stringResource(R.string.upload_review_rename)) },
                                                onClick = {
                                                    rowMenuOpen = false
                                                    editingIndex = idx
                                                    renameDraft = item.displayName
                                                },
                                            )
                                            DropdownMenuItem(
                                                text = {
                                                    Text(
                                                        stringResource(R.string.upload_review_remove),
                                                        color = MaterialTheme.colorScheme.error,
                                                    )
                                                },
                                                onClick = {
                                                    rowMenuOpen = false
                                                    if (idx in files.indices) {
                                                        files.removeAt(idx)
                                                        editingIndex = -1
                                                    }
                                                },
                                            )
                                        }
                                    }
                                    IconButton(
                                        onClick = {
                                            if (idx in files.indices) {
                                                files.removeAt(idx)
                                                editingIndex = -1
                                            }
                                        },
                                        modifier = Modifier.size(48.dp),
                                    ) {
                                        Icon(
                                            Icons.Filled.Close,
                                            contentDescription = stringResource(R.string.upload_review_remove),
                                            modifier = Modifier.size(18.dp),
                                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                        )
                                    }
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
                    .heightIn(min = 48.dp)
                    .clip(TgShapes.Large)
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
                        security.error = null
                    },
                    label = { Text(stringResource(R.string.upload_zip_name_label)) },
                    suffix = { Text(stringResource(R.string.upload_zip_suffix)) },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                    modifier = Modifier.fillMaxWidth(),
                    shape = TgShapes.Large,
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
                        modifier = Modifier.heightIn(min = 48.dp),
                    )
                    FilterChip(
                        selected = compressionMode == ZipCompressionMode.STORE,
                        onClick = { compressionMode = ZipCompressionMode.STORE },
                        label = { Text(stringResource(R.string.upload_zip_comp_store)) },
                        modifier = Modifier.heightIn(min = 48.dp),
                    )
                    FilterChip(
                        selected = compressionMode == ZipCompressionMode.DEFLATE,
                        onClick = { compressionMode = ZipCompressionMode.DEFLATE },
                        label = { Text(stringResource(R.string.upload_zip_comp_deflate)) },
                        modifier = Modifier.heightIn(min = 48.dp),
                    )
                }
            } else {
                ConflictStrategyRow(
                    selected = conflictStrategy,
                    onSelect = { conflictStrategy = it },
                    title = stringResource(R.string.upload_review_conflict_label),
                )
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 48.dp)
                        .clip(TgShapes.Large)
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

            UploadSecuritySection(
                state = security,
                hasSavedPassphrase = hasSavedPassphrase,
                canSavePassphrase = onSavePassphrase != null,
                encryptTitle = stringResource(R.string.upload_review_encrypt_title),
                encryptSubtitle = if (packAsZip) {
                    stringResource(R.string.upload_zip_encrypt_desc)
                } else {
                    stringResource(R.string.upload_review_encrypt_files_desc)
                },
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
                    Text(
                        stringResource(R.string.upload_zip_cancel),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Spacer(Modifier.width(8.dp))
                Button(
                    enabled = files.isNotEmpty(),
                    shape = TgShapes.Large,
                    modifier = Modifier.heightIn(min = 48.dp),
                    onClick = {
                        val cleanZip = zipName.trim().removeSuffix(".zip")
                        when {
                            packAsZip && cleanZip.isBlank() -> security.error = errEmptyName
                            !security.validate(errEmptyPwd, errMismatch, errShort, errSaveShort) -> Unit
                            packAsZip -> {
                                val custom = security.effectiveCustomPassphrase()
                                if (custom != null && security.saveAsPassVault) {
                                    onSavePassphrase?.invoke(custom)
                                }
                                onConfirm(
                                    FileReviewAction.PackAsZip(
                                        files = files.toList(),
                                        options = ZipUploadOptions(
                                            name = cleanZip,
                                            password = custom,
                                            useSavedPassphrase = security.encrypt && security.useSavedPassphrase,
                                            compressionMode = compressionMode,
                                            wifiOnly = security.wifiOnly,
                                        ),
                                    ),
                                )
                            }
                            else -> {
                                val custom = security.effectiveCustomPassphrase()
                                if (custom != null && security.saveAsPassVault) {
                                    onSavePassphrase?.invoke(custom)
                                }
                                onConfirm(
                                    FileReviewAction.NormalUpload(
                                        files = files.toList(),
                                        options = NormalUploadOptions(
                                            conflictStrategy = conflictStrategy,
                                            encryption = security.toEncryptionSpec(),
                                            autoSplitOversized = autoSplitOversized,
                                            wifiOnly = security.wifiOnly,
                                        ),
                                    ),
                                )
                            }
                        }
                    },
                ) {
                    Text(
                        when {
                            security.encrypt -> stringResource(R.string.upload_encrypt_and_upload)
                            packAsZip -> stringResource(R.string.upload_pack_and_upload)
                            else -> stringResource(R.string.upload_zip_action)
                        },
                        fontWeight = FontWeight.SemiBold,
                    )
                }
            }
        }
    }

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
