package com.tgdrive.core.ui

import android.content.Intent
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AccountTree
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.CreateNewFolder
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.LockOpen
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material.icons.filled.WarningAmber
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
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
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.tgdrive.core.common.PublicDownloadsExporter
import com.tgdrive.core.common.toHumanSize
import com.tgdrive.core.download.BatchExportDraft
import com.tgdrive.core.download.BatchExportErrorKind
import com.tgdrive.core.download.BatchExportManager
import com.tgdrive.core.download.BatchExportPhase
import com.tgdrive.core.download.BatchExportRequest
import com.tgdrive.core.download.BatchExportState
import com.tgdrive.core.download.ExportDestination
import com.tgdrive.core.download.SafFolderWriter
import com.tgdrive.designsystem.theme.TgShapes
import com.tgdrive.designsystem.theme.TgTypography

/**
 * Drop-in Compose coordinator managing the SAF folder picker, export configuration sheet,
 * live progress dialog (with "Run in background"), and partial-failure retry dialog.
 */
@Composable
fun BatchExportHost(
    draft: BatchExportDraft?,
    batchExportManager: BatchExportManager,
    onClearDraft: () -> Unit,
    onExportStarted: () -> Unit = {},
) {
    val context = LocalContext.current
    val exportState by batchExportManager.state.collectAsStateWithLifecycle()
    var pickedSaf by remember(draft) { mutableStateOf(batchExportManager.getLastSafFolder()) }
    var backgroundedJobId by remember { mutableStateOf<String?>(null) }

    val safTreeLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocumentTree(),
    ) { uri: Uri? ->
        if (uri != null) {
            runCatching {
                val flags = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
                context.contentResolver.takePersistableUriPermission(uri, flags)
            }
            val uriStr = uri.toString()
            val label = SafFolderWriter.resolveTreeDisplayName(context, uriStr)
            batchExportManager.saveLastSafFolder(uriStr, label)
            pickedSaf = uriStr to label
        }
    }

    LaunchedEffect(exportState.jobId) {
        if (exportState.jobId != backgroundedJobId && exportState.isRunning) {
            backgroundedJobId = null
        }
    }

    if (draft != null) {
        BatchExportConfigSheet(
            draft = draft,
            hasSavedPassphrase = batchExportManager.hasSavedPassphrase(),
            pickedSafFolder = pickedSaf,
            onPickSafFolder = { safTreeLauncher.launch(null) },
            onConfirm = { destination, decryptEncrypted, passphrase, preserveSubfolders ->
                val req = BatchExportRequest(
                    title = draft.title,
                    items = draft.items,
                    baseVirtualPath = draft.baseVirtualPath,
                    destination = destination,
                    passphrase = passphrase,
                    decryptEncrypted = decryptEncrypted,
                    preserveSubfolders = preserveSubfolders,
                )
                onClearDraft()
                onExportStarted()
                batchExportManager.startBatchExport(req)
            },
            onDismiss = onClearDraft,
        )
    }

    if (exportState.isRunning && exportState.jobId != backgroundedJobId) {
        BatchExportProgressDialog(
            state = exportState,
            onRunInBackground = { backgroundedJobId = exportState.jobId },
            onCancel = { batchExportManager.cancel() },
        )
    } else if (
        !exportState.isRunning &&
        exportState.totalCount > 0 &&
        exportState.phase == BatchExportPhase.DONE
    ) {
        BatchExportResultDialog(
            state = exportState,
            onRetryFailed = { overridePass ->
                backgroundedJobId = null
                batchExportManager.retryFailed(overridePass)
            },
            onDismiss = {
                backgroundedJobId = null
                batchExportManager.dismissResult()
            },
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun BatchExportConfigSheet(
    draft: BatchExportDraft,
    hasSavedPassphrase: Boolean,
    pickedSafFolder: Pair<String, String>?,
    onPickSafFolder: () -> Unit,
    onConfirm: (
        destination: ExportDestination,
        decryptEncrypted: Boolean,
        passphrase: String?,
        preserveSubfolders: Boolean,
    ) -> Unit,
    onDismiss: () -> Unit,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var useSafDestination by remember { mutableStateOf(false) }
    var subfolderInput by remember(draft) {
        mutableStateOf(PublicDownloadsExporter.sanitizeSubDirectory(draft.defaultSubfolderName))
    }
    var createRootSubInSaf by remember { mutableStateOf(draft.defaultSubfolderName.isNotBlank()) }
    var decryptEncrypted by remember(draft) { mutableStateOf(draft.encryptedFileCount > 0) }
    var passphrase by remember { mutableStateOf("") }
    var showPass by remember { mutableStateOf(false) }
    var preserveSubfolders by remember(draft) { mutableStateOf(draft.subfolderCount > 0) }

    val canStart = (!useSafDestination || pickedSafFolder != null) &&
        (!decryptEncrypted || draft.encryptedFileCount == 0 || hasSavedPassphrase || passphrase.isNotBlank())

    fun submitExport() {
        if (!canStart) return
        val dest = if (useSafDestination && pickedSafFolder != null) {
            val rootSub = if (createRootSubInSaf) {
                PublicDownloadsExporter.sanitizeSubDirectory(draft.defaultSubfolderName)
            } else {
                ""
            }
            ExportDestination.SafTree(
                treeUri = pickedSafFolder.first,
                displayName = pickedSafFolder.second,
                rootSubfolder = rootSub,
            )
        } else {
            ExportDestination.PublicDownloadsSubfolder(
                subDirectory = PublicDownloadsExporter.sanitizeSubDirectory(subfolderInput),
            )
        }
        onConfirm(
            dest,
            decryptEncrypted && draft.encryptedFileCount > 0,
            passphrase.takeIf { it.isNotBlank() },
            preserveSubfolders,
        )
    }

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
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Surface(
                    modifier = Modifier.size(44.dp),
                    shape = TgShapes.Large,
                    color = MaterialTheme.colorScheme.surfaceContainerHigh,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            imageVector = if (draft.encryptedFileCount > 0) {
                                Icons.Filled.LockOpen
                            } else {
                                Icons.Filled.Download
                            },
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(22.dp),
                        )
                    }
                }
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = stringResource(R.string.batch_export_sheet_title),
                        style = TgTypography.Caption,
                        color = MaterialTheme.colorScheme.primary,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Text(
                        text = draft.title,
                        style = TgTypography.Display.titleMedium,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }

            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                SummaryBadge(stringResource(R.string.batch_export_files_count, draft.totalFileCount))
                if (draft.subfolderCount > 0) {
                    SummaryBadge(stringResource(R.string.batch_export_subfolders_count, draft.subfolderCount))
                }
                if (draft.encryptedFileCount > 0) {
                    SummaryBadge(stringResource(R.string.batch_export_encrypted_count, draft.encryptedFileCount))
                }
                if (draft.totalBytes > 0L) {
                    SummaryBadge(draft.totalBytes.toHumanSize())
                }
            }

            Text(
                text = stringResource(R.string.batch_export_dest_heading),
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )

            DestinationOptionCard(
                selected = !useSafDestination,
                onClick = { useSafDestination = false },
                icon = Icons.Filled.Download,
                title = stringResource(R.string.batch_export_dest_downloads),
                subtitle = stringResource(R.string.batch_export_dest_downloads_desc),
            ) {
                if (!useSafDestination) {
                    OutlinedTextField(
                        value = subfolderInput,
                        onValueChange = { subfolderInput = it },
                        label = { Text(stringResource(R.string.batch_export_subfolder_label)) },
                        singleLine = true,
                        shape = TgShapes.Large,
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                        modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                    )
                }
            }

            DestinationOptionCard(
                selected = useSafDestination,
                onClick = { useSafDestination = true },
                icon = Icons.Filled.FolderOpen,
                title = stringResource(R.string.batch_export_dest_saf),
                subtitle = pickedSafFolder?.second ?: stringResource(R.string.batch_export_dest_saf_empty),
            ) {
                if (useSafDestination) {
                    Column(
                        modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        OutlinedButton(
                            onClick = onPickSafFolder,
                            shape = TgShapes.Large,
                            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                        ) {
                            Icon(
                                Icons.Filled.CreateNewFolder,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp),
                            )
                            Spacer(Modifier.size(8.dp))
                            Text(
                                text = stringResource(
                                    if (pickedSafFolder == null) {
                                        R.string.batch_export_dest_saf_choose
                                    } else {
                                        R.string.batch_export_dest_saf_change
                                    },
                                ),
                            )
                        }
                        val cleanRoot = PublicDownloadsExporter.sanitizeSubDirectory(draft.defaultSubfolderName)
                        if (pickedSafFolder != null && cleanRoot.isNotBlank()) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .heightIn(min = 48.dp)
                                    .clip(TgShapes.Medium)
                                    .toggleable(
                                        value = createRootSubInSaf,
                                        role = Role.Switch,
                                        onValueChange = { createRootSubInSaf = it },
                                    )
                                    .padding(horizontal = 4.dp),
                            ) {
                                Text(
                                    text = stringResource(R.string.batch_export_saf_wrap_folder, cleanRoot),
                                    style = MaterialTheme.typography.bodySmall,
                                    modifier = Modifier.weight(1f).padding(end = 8.dp),
                                )
                                Switch(
                                    checked = createRootSubInSaf,
                                    onCheckedChange = null,
                                )
                            }
                        }
                    }
                }
            }

            if (draft.encryptedFileCount > 0) {
                Surface(
                    shape = TgShapes.XLarge,
                    color = MaterialTheme.colorScheme.surfaceContainerHigh,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(
                        modifier = Modifier.padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 48.dp)
                                .clip(TgShapes.Medium)
                                .toggleable(
                                    value = decryptEncrypted,
                                    role = Role.Switch,
                                    onValueChange = { decryptEncrypted = it },
                                ),
                        ) {
                            Text(
                                text = stringResource(R.string.batch_export_decrypt_title),
                                style = MaterialTheme.typography.bodyMedium,
                                fontWeight = FontWeight.SemiBold,
                                modifier = Modifier.weight(1f).padding(end = 8.dp),
                            )
                            Switch(
                                checked = decryptEncrypted,
                                onCheckedChange = null,
                            )
                        }
                        if (decryptEncrypted) {
                            Text(
                                text = stringResource(
                                    if (hasSavedPassphrase) {
                                        R.string.batch_export_decrypt_ready
                                    } else {
                                        R.string.batch_export_decrypt_needed
                                    },
                                ),
                                style = TgTypography.Caption,
                                color = if (hasSavedPassphrase) {
                                    MaterialTheme.colorScheme.tertiary
                                } else {
                                    MaterialTheme.colorScheme.primary
                                },
                            )
                            OutlinedTextField(
                                value = passphrase,
                                onValueChange = { passphrase = it },
                                label = {
                                    Text(
                                        stringResource(
                                            if (hasSavedPassphrase) {
                                                R.string.batch_export_decrypt_hint_saved
                                            } else {
                                                R.string.batch_export_decrypt_hint_required
                                            },
                                        ),
                                    )
                                },
                                shape = TgShapes.Large,
                                visualTransformation = if (showPass) {
                                    VisualTransformation.None
                                } else {
                                    PasswordVisualTransformation()
                                },
                                keyboardOptions = KeyboardOptions(
                                    keyboardType = KeyboardType.Password,
                                    imeAction = ImeAction.Done,
                                    autoCorrectEnabled = false,
                                ),
                                keyboardActions = KeyboardActions(onDone = { submitExport() }),
                                trailingIcon = {
                                    IconButton(
                                        onClick = { showPass = !showPass },
                                        modifier = Modifier.size(48.dp),
                                    ) {
                                        val visIcon = if (showPass) {
                                            Icons.Filled.VisibilityOff
                                        } else {
                                            Icons.Filled.Visibility
                                        }
                                        Icon(
                                            imageVector = visIcon,
                                            contentDescription = stringResource(
                                                if (showPass) {
                                                    R.string.upload_zip_hide_password
                                                } else {
                                                    R.string.upload_zip_show_password
                                                },
                                            ),
                                        )
                                    }
                                },
                                singleLine = true,
                                modifier = Modifier.fillMaxWidth(),
                            )
                        }
                    }
                }
            }

            if (draft.subfolderCount > 0) {
                Surface(
                    shape = TgShapes.XLarge,
                    color = MaterialTheme.colorScheme.surfaceContainerHigh,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(
                        modifier = Modifier.padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 48.dp)
                                .clip(TgShapes.Medium)
                                .toggleable(
                                    value = preserveSubfolders,
                                    role = Role.Switch,
                                    onValueChange = { preserveSubfolders = it },
                                ),
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                modifier = Modifier.weight(1f).padding(end = 8.dp),
                            ) {
                                Icon(
                                    Icons.Filled.AccountTree,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.size(18.dp),
                                )
                                Text(
                                    text = stringResource(R.string.batch_export_keep_tree),
                                    style = MaterialTheme.typography.bodyMedium,
                                    fontWeight = FontWeight.Medium,
                                )
                            }
                            Switch(
                                checked = preserveSubfolders,
                                onCheckedChange = null,
                            )
                        }
                        val previewPaths = remember(draft, preserveSubfolders, decryptEncrypted) {
                            val raw = draft.sampleRelativePaths(limit = 3, stripEncryptedExt = decryptEncrypted)
                            if (preserveSubfolders) {
                                raw
                            } else {
                                raw.map { it.substringAfterLast('/') }
                            }
                        }
                        if (previewPaths.isNotEmpty()) {
                            Text(
                                text = stringResource(R.string.batch_export_tree_preview),
                                style = TgTypography.Caption,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(TgShapes.Medium)
                                    .background(MaterialTheme.colorScheme.surfaceContainerLowest)
                                    .padding(horizontal = 10.dp, vertical = 8.dp),
                                verticalArrangement = Arrangement.spacedBy(2.dp),
                            ) {
                                previewPaths.forEach { line ->
                                    Text(
                                        text = line,
                                        style = TgTypography.Caption.copy(fontFamily = FontFamily.Monospace),
                                        color = MaterialTheme.colorScheme.onSurface,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                            }
                        }
                    }
                }
            }

            Button(
                onClick = { submitExport() },
                enabled = canStart,
                shape = TgShapes.Large,
                modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp),
            ) {
                Icon(
                    imageVector = if (decryptEncrypted && draft.encryptedFileCount > 0) {
                        Icons.Filled.LockOpen
                    } else {
                        Icons.Filled.Download
                    },
                    contentDescription = null,
                    modifier = Modifier.size(18.dp),
                )
                Spacer(Modifier.size(8.dp))
                Text(
                    text = stringResource(
                        if (decryptEncrypted && draft.encryptedFileCount > 0) {
                            R.string.batch_export_action_decrypt_save
                        } else {
                            R.string.batch_export_action_save
                        },
                    ),
                    fontWeight = FontWeight.SemiBold,
                )
            }
            Spacer(Modifier.height(4.dp))
        }
    }
}

@Composable
private fun SummaryBadge(text: String) {
    Surface(
        shape = TgShapes.Pill,
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
    ) {
        Text(
            text = text,
            style = TgTypography.Caption.copy(fontFeatureSettings = "tnum"),
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            fontWeight = FontWeight.Medium,
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
        )
    }
}

@Composable
private fun DestinationOptionCard(
    selected: Boolean,
    onClick: () -> Unit,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    title: String,
    subtitle: String,
    extraContent: @Composable () -> Unit = {},
) {
    val base = MaterialTheme.colorScheme.surfaceContainerHigh
    Surface(
        shape = TgShapes.Large,
        color = if (selected) lerp(base, MaterialTheme.colorScheme.primary, 0.08f) else base,
        border = BorderStroke(
            width = if (selected) 1.5.dp else 1.dp,
            color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant,
        ),
        modifier = Modifier
            .fillMaxWidth()
            .clip(TgShapes.Large)
            .selectable(
                selected = selected,
                role = Role.RadioButton,
                onClick = onClick,
            ),
    ) {
        Column(modifier = Modifier.fillMaxWidth().padding(12.dp)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                RadioButton(selected = selected, onClick = null)
                val iconTint = if (selected) {
                    MaterialTheme.colorScheme.primary
                } else {
                    MaterialTheme.colorScheme.onSurfaceVariant
                }
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = iconTint,
                    modifier = Modifier.size(20.dp),
                )
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = title,
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Text(
                        text = subtitle,
                        style = TgTypography.Caption,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            extraContent()
        }
    }
}

@Composable
fun BatchExportProgressDialog(
    state: BatchExportState,
    onRunInBackground: () -> Unit,
    onCancel: () -> Unit,
) {
    val total = state.totalCount.coerceAtLeast(1)
    val fraction = ((state.completedCount.toFloat() + state.currentItemProgress) / total.toFloat()).coerceIn(0f, 1f)
    val phaseLabel = when (state.phase) {
        BatchExportPhase.DECRYPTING -> stringResource(R.string.batch_export_phase_decrypting)
        BatchExportPhase.SAVING -> stringResource(R.string.batch_export_phase_saving)
        else -> stringResource(R.string.batch_export_phase_downloading)
    }
    AlertDialog(
        onDismissRequest = onRunInBackground,
        shape = TgShapes.XXLarge,
        containerColor = MaterialTheme.colorScheme.surfaceContainer,
        title = {
            val exportTitle = state.title.ifBlank { state.destinationLabel }
            Text(
                text = stringResource(R.string.batch_export_progress_title, exportTitle),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Surface(
                        shape = TgShapes.Medium,
                        color = MaterialTheme.colorScheme.surfaceContainerHigh,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                    ) {
                        Text(
                            text = phaseLabel,
                            style = TgTypography.Caption,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                        )
                    }
                    Text(
                        text = stringResource(
                            R.string.batch_export_count_of,
                            (state.completedCount + 1).coerceAtMost(state.totalCount),
                            state.totalCount,
                        ),
                        style = TgTypography.Mono.copy(fontFeatureSettings = "tnum"),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                if (state.currentRelativePath.isNotBlank()) {
                    Text(
                        text = state.currentRelativePath,
                        style = TgTypography.Caption,
                        color = MaterialTheme.colorScheme.primary,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                LinearProgressIndicator(
                    progress = { fraction },
                    trackColor = MaterialTheme.colorScheme.surfaceContainerHighest,
                    strokeCap = StrokeCap.Round,
                    modifier = Modifier.fillMaxWidth().height(8.dp).clip(TgShapes.Pill),
                )
                Text(
                    text = state.destinationLabel,
                    style = TgTypography.Caption,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        },
        confirmButton = {
            TextButton(
                onClick = onRunInBackground,
                modifier = Modifier.heightIn(min = 48.dp),
            ) {
                Text(stringResource(R.string.batch_export_run_background))
            }
        },
        dismissButton = {
            TextButton(
                onClick = onCancel,
                modifier = Modifier.heightIn(min = 48.dp),
            ) {
                Text(stringResource(R.string.batch_export_cancel), color = MaterialTheme.colorScheme.error)
            }
        },
    )
}

@Composable
fun BatchExportResultDialog(
    state: BatchExportState,
    onRetryFailed: (String?) -> Unit,
    onDismiss: () -> Unit,
) {
    val hasWrongPass = state.failures.any { it.kind == BatchExportErrorKind.WRONG_PASSPHRASE }
    var retryPass by remember(state.jobId) { mutableStateOf("") }
    var showRetryPass by remember(state.jobId) { mutableStateOf(false) }
    AlertDialog(
        onDismissRequest = onDismiss,
        shape = TgShapes.XXLarge,
        containerColor = MaterialTheme.colorScheme.surfaceContainer,
        icon = {
            Icon(
                imageVector = if (state.failedCount == 0) Icons.Filled.CheckCircle else Icons.Filled.WarningAmber,
                contentDescription = null,
                tint = if (state.failedCount == 0) {
                    MaterialTheme.colorScheme.tertiary
                } else {
                    MaterialTheme.colorScheme.error
                },
            )
        },
        title = {
            Text(
                text = stringResource(
                    if (state.failedCount == 0) {
                        R.string.batch_export_result_success
                    } else {
                        R.string.batch_export_result_partial
                    },
                ),
            )
        },
        text = {
            Column(
                modifier = Modifier
                    .imePadding()
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Text(
                    text = stringResource(
                        R.string.batch_export_result_summary,
                        state.succeededCount,
                        state.totalCount,
                        state.destinationLabel,
                    ),
                    style = TgTypography.Display.bodyMedium.copy(fontFeatureSettings = "tnum"),
                )
                if (state.decryptedCount > 0) {
                    Text(
                        text = stringResource(R.string.batch_export_result_decrypted_note, state.decryptedCount),
                        style = TgTypography.Caption.copy(fontFeatureSettings = "tnum"),
                        color = MaterialTheme.colorScheme.tertiary,
                    )
                }
                if (state.failures.isNotEmpty()) {
                    LazyColumn(
                        modifier = Modifier.fillMaxWidth().heightIn(max = 180.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        items(
                            state.failures,
                            key = { "${it.chatId}_${it.messageId}_${it.fileName}_${it.relativePath}" },
                        ) { failure ->
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(TgShapes.Medium)
                                    .background(MaterialTheme.colorScheme.errorContainer)
                                    .padding(10.dp),
                            ) {
                                Text(
                                    text = failure.relativePath.ifBlank { failure.fileName },
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onErrorContainer,
                                    fontWeight = FontWeight.SemiBold,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Text(
                                    text = failure.detail,
                                    style = TgTypography.Caption,
                                    color = MaterialTheme.colorScheme.onErrorContainer,
                                )
                            }
                        }
                    }
                }
                if (hasWrongPass && state.failedItems.isNotEmpty()) {
                    OutlinedTextField(
                        value = retryPass,
                        onValueChange = { retryPass = it },
                        label = { Text(stringResource(R.string.batch_export_retry_passphrase_hint)) },
                        shape = TgShapes.Large,
                        visualTransformation = if (showRetryPass) {
                            VisualTransformation.None
                        } else {
                            PasswordVisualTransformation()
                        },
                        trailingIcon = {
                            IconButton(
                                onClick = { showRetryPass = !showRetryPass },
                                modifier = Modifier.size(48.dp),
                            ) {
                                Icon(
                                    imageVector = if (showRetryPass) {
                                        Icons.Filled.VisibilityOff
                                    } else {
                                        Icons.Filled.Visibility
                                    },
                                    contentDescription = stringResource(
                                        if (showRetryPass) {
                                            R.string.upload_zip_hide_password
                                        } else {
                                            R.string.upload_zip_show_password
                                        },
                                    ),
                                )
                            }
                        },
                        keyboardOptions = KeyboardOptions(
                            keyboardType = KeyboardType.Password,
                            imeAction = ImeAction.Done,
                            autoCorrectEnabled = false,
                        ),
                        keyboardActions = KeyboardActions(
                            onDone = {
                                val trimmed = retryPass.trim()
                                if (trimmed.isNotEmpty()) {
                                    onRetryFailed(trimmed)
                                }
                            },
                        ),
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }
        },
        confirmButton = {
            if (state.failedItems.isNotEmpty()) {
                val canRetry = !hasWrongPass || retryPass.isNotBlank()
                Button(
                    enabled = canRetry,
                    onClick = { onRetryFailed(retryPass.trim().takeIf { it.isNotEmpty() }) },
                    shape = TgShapes.Large,
                    modifier = Modifier.heightIn(min = 48.dp),
                ) {
                    Text(stringResource(R.string.batch_export_retry_failed, state.failedItems.size))
                }
            } else {
                Button(
                    onClick = onDismiss,
                    shape = TgShapes.Large,
                    modifier = Modifier.heightIn(min = 48.dp),
                ) {
                    Text(stringResource(R.string.batch_export_done))
                }
            }
        },
        dismissButton = {
            if (state.failedItems.isNotEmpty()) {
                TextButton(
                    onClick = onDismiss,
                    modifier = Modifier.heightIn(min = 48.dp),
                ) {
                    Text(stringResource(R.string.batch_export_done))
                }
            }
        },
    )
}
