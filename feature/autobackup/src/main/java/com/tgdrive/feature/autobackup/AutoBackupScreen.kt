package com.tgdrive.feature.autobackup

import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.DocumentsContract
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Archive
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.BatteryChargingFull
import androidx.compose.material.icons.filled.CleaningServices
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.CreateNewFolder
import androidx.compose.material.icons.filled.DeleteForever
import androidx.compose.material.icons.filled.Fingerprint
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.LockOpen
import androidx.compose.material.icons.filled.PhotoLibrary
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material.icons.filled.Wifi
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.tgdrive.core.common.toHumanSize
import com.tgdrive.core.common.toLocalShort
import com.tgdrive.core.datastore.BackupMediaFilter
import com.tgdrive.core.datastore.BackupQuality
import com.tgdrive.core.datastore.BackupSchedule
import com.tgdrive.core.datastore.BackupUploadOrder
import com.tgdrive.designsystem.components.AuroraIconTile
import com.tgdrive.designsystem.components.AuroraProgressRing
import com.tgdrive.designsystem.components.GlassPanel
import com.tgdrive.designsystem.components.TgGlass
import com.tgdrive.designsystem.editorial.EditorialHeader
import com.tgdrive.designsystem.editorial.EditorialPillChip
import com.tgdrive.designsystem.editorial.EditorialRadioRow
import com.tgdrive.designsystem.editorial.EditorialSectionCard
import com.tgdrive.designsystem.editorial.EditorialSwitchRow
import com.tgdrive.designsystem.editorial.SectionLabel
import com.tgdrive.designsystem.theme.TgShapes
import com.tgdrive.designsystem.theme.TgTypography
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.time.LocalDate
import java.util.Locale

private val FOLDER_PRESET_SPECS = listOf(
    R.string.backup_preset_camera to "primary:DCIM/Camera",
    R.string.backup_preset_screenshots to "primary:Pictures/Screenshots",
    R.string.backup_preset_downloads to "primary:Download",
    R.string.backup_preset_documents to "primary:Documents",
)

@Composable
fun AutoBackupScreen(
    onOpenHistory: () -> Unit = {},
    onOpenFreeUpSpace: () -> Unit = {},
    onOpenSmartRules: () -> Unit = {},
    vm: AutoBackupViewModel = hiltViewModel(),
) {
    val state by vm.state.collectAsStateWithLifecycle()
    val activeJob by vm.activeJob.collectAsStateWithLifecycle()
    val prefs = state.prefs
    val context = LocalContext.current
    val focusManager = LocalFocusManager.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val scope = rememberCoroutineScope()
    val snackbarHostState = remember { SnackbarHostState() }
    val runUnavailableMsg = stringResource(R.string.backup_run_unavailable)
    val retryUnavailableMsg = stringResource(R.string.backup_retry_unavailable)

    var showDeleteConfirmDialog by remember { mutableStateOf(false) }
    var showTimePickerDialog by remember { mutableStateOf(false) }
    var showPassphraseDialog by remember { mutableStateOf(false) }
    var pendingEnableEncryptAll by remember { mutableStateOf(false) }
    var pendingEncryptFolderUri by remember { mutableStateOf<String?>(null) }
    var targetOverrideUri by remember { mutableStateOf<String?>(null) }
    var removeFolderConfirmTarget by remember { mutableStateOf<Pair<String, String>?>(null) }
    var permissionVersion by remember { mutableIntStateOf(0) }
    var ignoringBatteryOpt by remember {
        mutableStateOf(isIgnoringBatteryOptimizations(context))
    }

    DisposableEffect(lifecycleOwner, context) {
        val obs = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                ignoringBatteryOpt = isIgnoringBatteryOptimizations(context)
                permissionVersion++
            }
        }
        lifecycleOwner.lifecycle.addObserver(obs)
        onDispose { lifecycleOwner.lifecycle.removeObserver(obs) }
    }

    val notificationPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission(),
    ) { _ -> }

    LaunchedEffect(Unit) {
        if (Build.VERSION.SDK_INT >= 33) {
            val granted = context.checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) ==
                PackageManager.PERMISSION_GRANTED
            if (!granted) {
                notificationPermissionLauncher.launch(android.Manifest.permission.POST_NOTIFICATIONS)
            }
        }
    }

    val pickFolderLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocumentTree(),
    ) { uri ->
        uri?.let {
            try {
                context.contentResolver.takePersistableUriPermission(
                    it,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION,
                )
            } catch (_: Throwable) {
                try {
                    context.contentResolver.takePersistableUriPermission(
                        it,
                        Intent.FLAG_GRANT_READ_URI_PERMISSION,
                    )
                } catch (_: Throwable) {}
            }
            permissionVersion++
            vm.addFolderUri(it.toString())
        }
    }

    if (showDeleteConfirmDialog) {
        AlertDialog(
            onDismissRequest = { showDeleteConfirmDialog = false },
            shape = TgShapes.XXLarge,
            containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
            title = {
                Text(
                    stringResource(R.string.backup_delete_confirm_title),
                    color = MaterialTheme.colorScheme.onSurface,
                    fontWeight = FontWeight.Bold,
                )
            },
            text = {
                Text(
                    stringResource(R.string.backup_delete_confirm_msg),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        showDeleteConfirmDialog = false
                        vm.setDeleteAfter(true)
                    },
                    modifier = Modifier.heightIn(min = 48.dp),
                ) {
                    Text(stringResource(R.string.backup_delete_confirm_yes), color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = {
                TextButton(
                    onClick = { showDeleteConfirmDialog = false },
                    modifier = Modifier.heightIn(min = 48.dp),
                ) {
                    Text(stringResource(R.string.backup_delete_confirm_no))
                }
            },
        )
    }

    if (showTimePickerDialog) {
        ScheduleTimePickerDialog(
            initialHour = prefs.backupScheduleHour,
            initialMinute = prefs.backupScheduleMinute,
            onDismiss = { showTimePickerDialog = false },
            onConfirm = { h, m ->
                showTimePickerDialog = false
                vm.setScheduleTime(h, m)
            },
        )
    }

    if (showPassphraseDialog) {
        BackupPassphraseDialog(
            onSavePassphrase = { passphrase, forceReplace ->
                vm.saveVaultPassphrase(passphrase, forceReplace = forceReplace)
            },
            onSaved = {
                showPassphraseDialog = false
                if (pendingEnableEncryptAll) {
                    pendingEnableEncryptAll = false
                    vm.setEncryptAll(true)
                }
                pendingEncryptFolderUri?.let { uriToEncrypt ->
                    pendingEncryptFolderUri = null
                    vm.toggleFolderEncrypted(uriToEncrypt)
                }
            },
            onDismiss = {
                pendingEnableEncryptAll = false
                pendingEncryptFolderUri = null
                showPassphraseDialog = false
            },
        )
    }

    removeFolderConfirmTarget?.let { (uriStr, displayName) ->
        AlertDialog(
            onDismissRequest = { removeFolderConfirmTarget = null },
            shape = TgShapes.XXLarge,
            containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
            title = {
                Text(
                    stringResource(R.string.backup_remove_folder_title),
                    color = MaterialTheme.colorScheme.onSurface,
                    fontWeight = FontWeight.Bold,
                )
            },
            text = {
                Text(
                    stringResource(R.string.backup_remove_folder_msg, displayName),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        runCatching {
                            context.contentResolver.releasePersistableUriPermission(
                                Uri.parse(uriStr),
                                Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION,
                            )
                        }
                        permissionVersion++
                        vm.removeFolderUri(uriStr)
                        removeFolderConfirmTarget = null
                    },
                    modifier = Modifier.heightIn(min = 48.dp),
                ) {
                    Text(
                        stringResource(R.string.backup_remove_folder_confirm),
                        color = MaterialTheme.colorScheme.error,
                        fontWeight = FontWeight.Bold,
                    )
                }
            },
            dismissButton = {
                TextButton(
                    onClick = { removeFolderConfirmTarget = null },
                    modifier = Modifier.heightIn(min = 48.dp),
                ) {
                    Text(stringResource(R.string.action_cancel))
                }
            },
        )
    }

    targetOverrideUri?.let { folderUri ->
        val customTargetId = prefs.customTargetFor(folderUri)
        AlertDialog(
            onDismissRequest = { targetOverrideUri = null },
            shape = TgShapes.XXLarge,
            containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
            title = {
                Text(
                    stringResource(R.string.backup_folder_target_dialog_title),
                    color = MaterialTheme.colorScheme.onSurface,
                    fontWeight = FontWeight.Bold,
                )
            },
            text = {
                Column(
                    modifier = Modifier
                        .verticalScroll(rememberScrollState())
                        .imePadding(),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    EditorialRadioRow(
                        title = stringResource(R.string.backup_folder_target_default),
                        selected = customTargetId == null,
                        onClick = {
                            vm.setFolderTarget(folderUri, null)
                            targetOverrideUri = null
                        },
                    )
                    EditorialRadioRow(
                        title = stringResource(R.string.backup_target_saved),
                        selected = customTargetId == -1L,
                        onClick = {
                            vm.setFolderTarget(folderUri, -1L)
                            targetOverrideUri = null
                        },
                    )
                    state.folders.forEach { folder ->
                        EditorialRadioRow(
                            title = folder.title,
                            selected = customTargetId == folder.id,
                            onClick = {
                                vm.setFolderTarget(folderUri, folder.id)
                                targetOverrideUri = null
                            },
                        )
                    }
                }
            },
            confirmButton = {},
            dismissButton = {
                TextButton(
                    onClick = { targetOverrideUri = null },
                    modifier = Modifier.heightIn(min = 48.dp),
                ) {
                    Text(stringResource(R.string.backup_dismiss))
                }
            },
        )
    }

    val persistedPermissions = remember(prefs.backupFolderUris, permissionVersion) {
        try {
            context.contentResolver.persistedUriPermissions.associateBy { it.uri.toString() }
        } catch (_: Throwable) {
            emptyMap()
        }
    }

    val lastLog = state.history.firstOrNull()

    Scaffold(
        containerColor = androidx.compose.ui.graphics.Color.Transparent,
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        snackbarHost = { SnackbarHost(snackbarHostState) },
    ) { scaffoldPadding ->
    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .padding(scaffoldPadding),
        contentPadding = PaddingValues(horizontal = 24.dp, vertical = 20.dp),
        verticalArrangement = Arrangement.spacedBy(18.dp),
    ) {
        item {
            EditorialHeader(title = stringResource(R.string.backup_title))
        }

        // ---- Aurora Hero status callout
        item {
            val isRunning = prefs.backupEnabled && !prefs.backupPaused
            val isPaused = prefs.backupEnabled && prefs.backupPaused
            val statusTitle = when {
                isRunning -> stringResource(R.string.backup_enabled)
                isPaused -> stringResource(R.string.backup_paused)
                else -> stringResource(R.string.backup_disabled)
            }
            val titleTint = when {
                isRunning -> MaterialTheme.colorScheme.tertiary
                isPaused -> MaterialTheme.colorScheme.primary
                else -> MaterialTheme.colorScheme.onSurface
            }
            val (ringProgress, ringLabel) = when (val phase = activeJob?.phase) {
                is BackupPhase.Uploading -> {
                    val p = when {
                        phase.totalBytesAll > 0L ->
                            (phase.totalBytesUploaded.toFloat() / phase.totalBytesAll.toFloat()).coerceIn(0f, 1f)
                        phase.bytesTotal > 0L ->
                            (phase.bytesSent.toFloat() / phase.bytesTotal.toFloat()).coerceIn(0f, 1f)
                        phase.total > 0 ->
                            (phase.current.toFloat() / phase.total.toFloat()).coerceIn(0f, 1f)
                        else -> 0f
                    }
                    p to "${(p * 100).toInt()}%"
                }
                is BackupPhase.Scanning -> {
                    val p = if (phase.foldersTotal > 0) {
                        (phase.foldersDone.toFloat() / phase.foldersTotal.toFloat()).coerceIn(0.05f, 1f)
                    } else {
                        0.15f
                    }
                    p to "${(p * 100).toInt()}%"
                }
                is BackupPhase.Diffing -> 0.5f to "..."
                is BackupPhase.Finalizing -> 0.95f to "95%"
                else -> when {
                    isRunning -> 1f to "ON"
                    isPaused -> 0.5f to "Paused"
                    else -> 0f to "OFF"
                }
            }

            Surface(
                shape = TgShapes.XLarge,
                color = TgGlass.surfaceColor,
                border = BorderStroke(
                    width = 1.5.dp,
                    brush = if (isRunning) TgGlass.primaryGradientBrush else TgGlass.borderBrush,
                ),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Row(
                    modifier = Modifier.padding(20.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    AuroraProgressRing(
                        progress = ringProgress,
                        centerLabel = ringLabel,
                        size = 62.dp,
                        strokeWidth = 6.dp,
                    )

                    Column(modifier = Modifier.weight(1f).padding(horizontal = 14.dp)) {
                        Text(
                            text = statusTitle,
                            style = TgTypography.Display.titleMedium,
                            color = titleTint,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            text = stringResource(R.string.backup_subtitle),
                            style = TgTypography.Display.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        if (lastLog != null) {
                            Spacer(Modifier.height(4.dp))
                            val lastStatusLabel = when (lastLog.status) {
                                "SUCCESS" -> stringResource(R.string.backup_status_success)
                                "PARTIAL" -> stringResource(R.string.backup_status_partial)
                                "RUNNING" -> stringResource(R.string.backup_status_running)
                                "CANCELLED" -> stringResource(R.string.backup_status_cancelled)
                                else -> stringResource(R.string.backup_status_failure)
                            }
                            Text(
                                text = stringResource(
                                    R.string.backup_last_summary,
                                    lastLog.startedAt.toLocalShort(),
                                    lastStatusLabel,
                                ),
                                style = TgTypography.Tabular,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                    Switch(checked = prefs.backupEnabled, onCheckedChange = vm::toggleEnabled)
                }
            }
        }

        // ---- 3-column Quick Bento Tiles
        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                QuickBentoTile(
                    icon = Icons.Filled.History,
                    tint = MaterialTheme.colorScheme.tertiary,
                    label = stringResource(R.string.backup_quick_history),
                    onClick = onOpenHistory,
                    modifier = Modifier.weight(1f),
                )
                QuickBentoTile(
                    icon = Icons.Filled.CleaningServices,
                    tint = MaterialTheme.colorScheme.primary,
                    label = stringResource(R.string.backup_quick_free_space),
                    onClick = onOpenFreeUpSpace,
                    modifier = Modifier.weight(1f),
                )
                QuickBentoTile(
                    icon = Icons.Filled.AutoAwesome,
                    tint = MaterialTheme.colorScheme.secondary,
                    label = stringResource(R.string.backup_quick_smart_rules),
                    onClick = onOpenSmartRules,
                    modifier = Modifier.weight(1f),
                )
            }
        }

        // ---- Inline dotted Backup history timeline
        if (state.history.isNotEmpty()) {
            item {
                val recentHistory = state.history.take(3)
                GlassPanel(modifier = Modifier.fillMaxWidth()) {
                    Column(
                        modifier = Modifier.padding(18.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = stringResource(R.string.backup_history_recent_title),
                                style = TgTypography.Display.titleSmall,
                                color = MaterialTheme.colorScheme.onSurface,
                                fontWeight = FontWeight.Bold,
                            )
                            TextButton(
                                onClick = onOpenHistory,
                                modifier = Modifier.heightIn(min = 48.dp),
                            ) {
                                Text(stringResource(R.string.backup_history_see_all))
                            }
                        }
                        recentHistory.forEachIndexed { idx, entry ->
                            val dotColor = when (entry.status) {
                                "SUCCESS" -> MaterialTheme.colorScheme.tertiary
                                "PARTIAL", "RUNNING" -> MaterialTheme.colorScheme.primary
                                else -> MaterialTheme.colorScheme.error
                            }
                            val statusLabel = when (entry.status) {
                                "SUCCESS" -> stringResource(R.string.backup_status_success)
                                "PARTIAL" -> stringResource(R.string.backup_status_partial)
                                "RUNNING" -> stringResource(R.string.backup_status_running)
                                "CANCELLED" -> stringResource(R.string.backup_status_cancelled)
                                else -> stringResource(R.string.backup_status_failure)
                            }
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.Top,
                            ) {
                                Column(
                                    modifier = Modifier.width(16.dp).padding(top = 4.dp),
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .size(10.dp)
                                            .clip(CircleShape)
                                            .background(dotColor),
                                    )
                                    if (idx < recentHistory.lastIndex) {
                                        Box(
                                            modifier = Modifier
                                                .padding(top = 4.dp)
                                                .width(2.dp)
                                                .height(22.dp)
                                                .background(MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f)),
                                        )
                                    }
                                }
                                Column(
                                    modifier = Modifier
                                        .weight(1f)
                                        .padding(start = 10.dp, bottom = if (idx < recentHistory.lastIndex) 6.dp else 0.dp),
                                ) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        Text(
                                            text = statusLabel,
                                            style = TgTypography.Display.bodyMedium,
                                            color = MaterialTheme.colorScheme.onSurface,
                                            fontWeight = FontWeight.SemiBold,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                        Text(
                                            text = entry.startedAt.toLocalShort(),
                                            style = TgTypography.Caption,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            maxLines = 1,
                                        )
                                    }
                                    val summaryLine = buildString {
                                        append("${entry.filesUploaded} uploaded · ${entry.bytesUploaded.toHumanSize()}")
                                        if (entry.failedCount > 0) {
                                            append(" · ")
                                            append(stringResource(R.string.backup_failed_suffix, entry.failedCount))
                                        }
                                    }
                                    Text(
                                        text = summaryLine,
                                        style = TgTypography.Tabular,
                                        color = if (entry.failedCount > 0) {
                                            MaterialTheme.colorScheme.error
                                        } else {
                                            MaterialTheme.colorScheme.onSurfaceVariant
                                        },
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }

        if (prefs.backupEnabled) {
            // ---- Setup Checklist
            val brokenPermUri = prefs.backupFolderUris.firstOrNull { uriStr ->
                val perm = persistedPermissions[uriStr]
                perm?.isReadPermission != true || state.folderStats[uriStr]?.permissionLost == true
            }
            val hasDestinationReady = prefs.backupTargetFolderId <= 0L ||
                state.folders.any { it.id == prefs.backupTargetFolderId }
            item {
                BackupSetupChecklistCard(
                    hasFolders = prefs.backupFolderUris.isNotEmpty(),
                    hasPermissionIssue = brokenPermUri != null,
                    hasDestinationReady = hasDestinationReady,
                    ignoringBatteryOpt = ignoringBatteryOpt,
                    onAddFolder = { pickFolderLauncher.launch(null) },
                    onFixPermission = { pickFolderLauncher.launch(brokenPermUri?.let(Uri::parse)) },
                    onFixBattery = { openBatteryOptimizationSettings(context) },
                )
            }

            // ---- Schedule Pause vs Active Job Controls
            item {
                BackupControlsAndScheduleCard(
                    backupPaused = prefs.backupPaused,
                    isJobActive = activeJob?.phase?.isActive == true,
                    hasFolders = prefs.backupFolderUris.isNotEmpty(),
                    onToggleSchedulePaused = vm::setPaused,
                    onRunNow = {
                        if (!vm.runNow()) {
                            scope.launch { snackbarHostState.showSnackbar(runUnavailableMsg) }
                        }
                    },
                    onCancelActive = { vm.cancelActive() },
                )
            }

            // ---- Failed files inspection + Retry Failed
            item {
                BackupFailedFilesCard(
                    lastLog = lastLog,
                    isJobActive = activeJob?.phase?.isActive == true,
                    onRetryFailed = { paths, sourceJobId ->
                        if (!vm.retryFailed(paths, sourceJobId = sourceJobId)) {
                            scope.launch { snackbarHostState.showSnackbar(retryUnavailableMsg) }
                        }
                    },
                    onOpenHistory = onOpenHistory,
                )
            }

            // ---- Live progress card (with speed, ETA, overall progress & current file thumbnail)
            activeJob?.let { job ->
                if (job.phase !is BackupPhase.Idle) {
                    item {
                        ProgressCard(
                            phase = job.phase,
                            onCancel = { vm.cancelActive() },
                            onDismiss = { vm.dismissTerminal() },
                        )
                    }
                }
            }

            // ---- Watched Folders + Quick Presets + Pending Preview + Per-Folder Encryption
            item {
                Column(modifier = Modifier.fillMaxWidth()) {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        SectionLabel(text = stringResource(R.string.backup_pick_folders))
                        if (prefs.backupFolderUris.isNotEmpty()) {
                            TextButton(
                                onClick = vm::scanPendingPreview,
                                enabled = !state.scanningPending,
                                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
                                modifier = Modifier.heightIn(min = 48.dp),
                            ) {
                                if (state.scanningPending) {
                                    CircularProgressIndicator(modifier = Modifier.size(14.dp), strokeWidth = 2.dp)
                                    Spacer(Modifier.width(6.dp))
                                } else {
                                    Icon(Icons.Filled.Refresh, contentDescription = null, modifier = Modifier.size(16.dp))
                                    Spacer(Modifier.width(4.dp))
                                }
                                Text(stringResource(R.string.backup_check_pending))
                            }
                        }
                    }

                    GlassPanel(modifier = Modifier.fillMaxWidth()) {
                        Column(
                            modifier = Modifier.padding(18.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            val sortedUris = remember(prefs.backupFolderUris) { prefs.backupFolderUris.sorted() }
                            sortedUris.forEach { uriStr ->
                                val parsed = remember(uriStr) { Uri.parse(uriStr) }
                                val displayName = state.folderDisplayNames[uriStr]
                                    ?: remember(uriStr) {
                                        Uri.decode(uriStr).substringAfterLast(':').substringAfterLast('/').ifBlank { uriStr }
                                    }
                                val perm = persistedPermissions[uriStr]
                                val hasRead = perm?.isReadPermission == true
                                val missingWrite = prefs.backupDeleteAfterUpload && perm?.isWritePermission != true
                                val summary = state.folderStats[uriStr]
                                val isEncrypted = prefs.isFolderEncrypted(uriStr)

                                Column(modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp)) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        AuroraIconTile(
                                            icon = if (hasRead) Icons.Filled.Folder else Icons.Filled.Warning,
                                            tint = if (hasRead) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error,
                                            size = 38.dp,
                                            iconSize = 18.dp,
                                        )
                                        Column(modifier = Modifier.weight(1f).padding(horizontal = 10.dp)) {
                                            Text(
                                                text = displayName,
                                                style = TgTypography.Display.bodyMedium,
                                                color = MaterialTheme.colorScheme.onSurface,
                                                fontWeight = FontWeight.Medium,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                            )
                                            if (summary != null && (summary.syncedCount > 0 || summary.pendingCount != null)) {
                                                val statsText = buildString {
                                                    append(stringResource(R.string.backup_folder_synced_count, summary.syncedCount))
                                                    if (summary.lastSyncedMs > 0L) {
                                                        append(" · ")
                                                        append(summary.lastSyncedMs.toLocalShort())
                                                    }
                                                    summary.pendingCount?.let { pending ->
                                                        append(" · ")
                                                        append(
                                                            stringResource(
                                                                R.string.backup_folder_pending_count,
                                                                pending,
                                                                (summary.pendingBytes ?: 0L).toHumanSize(),
                                                            ),
                                                        )
                                                    }
                                                }
                                                Text(
                                                    text = statsText,
                                                    style = TgTypography.Tabular,
                                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                    maxLines = 2,
                                                    overflow = TextOverflow.Ellipsis,
                                                )
                                            }
                                            if (!hasRead || summary?.permissionLost == true) {
                                                TextButton(
                                                    onClick = { pickFolderLauncher.launch(parsed) },
                                                    contentPadding = PaddingValues(0.dp),
                                                    modifier = Modifier.heightIn(min = 48.dp),
                                                ) {
                                                    Text(
                                                        text = stringResource(R.string.backup_fix_permission_cta),
                                                        style = TgTypography.Caption,
                                                        color = MaterialTheme.colorScheme.error,
                                                        fontWeight = FontWeight.Bold,
                                                    )
                                                }
                                            } else if (missingWrite) {
                                                Text(
                                                    text = stringResource(R.string.backup_delete_after_desc),
                                                    style = TgTypography.Caption,
                                                    color = MaterialTheme.colorScheme.primary,
                                                )
                                            } else {
                                                val customId = prefs.customTargetFor(uriStr)
                                                val targetLabel = when {
                                                    customId == null -> stringResource(R.string.backup_folder_target_default)
                                                    customId <= 0L -> stringResource(
                                                        R.string.backup_folder_target_custom,
                                                        stringResource(R.string.backup_target_saved),
                                                    )
                                                    else -> {
                                                        val folderTitle = state.folders.find { it.id == customId }?.title
                                                            ?: stringResource(R.string.backup_target_saved)
                                                        stringResource(R.string.backup_folder_target_custom, folderTitle)
                                                    }
                                                }
                                                Box(
                                                    modifier = Modifier
                                                        .heightIn(min = 48.dp)
                                                        .clip(TgShapes.Small)
                                                        .clickable { targetOverrideUri = uriStr },
                                                    contentAlignment = Alignment.CenterStart,
                                                ) {
                                                    Text(
                                                        text = targetLabel,
                                                        style = TgTypography.Caption,
                                                        color = MaterialTheme.colorScheme.primary,
                                                    )
                                                }
                                            }
                                        }
                                        IconButton(
                                            onClick = {
                                                if (!isEncrypted && !state.hasVaultPassphrase) {
                                                    pendingEncryptFolderUri = uriStr
                                                    showPassphraseDialog = true
                                                } else {
                                                    vm.toggleFolderEncrypted(uriStr)
                                                }
                                            },
                                            modifier = Modifier.size(48.dp),
                                        ) {
                                            Icon(
                                                imageVector = if (isEncrypted) Icons.Filled.Lock else Icons.Filled.LockOpen,
                                                contentDescription = stringResource(R.string.backup_encrypt_folder),
                                                tint = if (isEncrypted) MaterialTheme.colorScheme.tertiary else MaterialTheme.colorScheme.onSurfaceVariant,
                                            )
                                        }
                                        IconButton(
                                            onClick = {
                                                removeFolderConfirmTarget = uriStr to displayName
                                            },
                                            modifier = Modifier.size(48.dp),
                                        ) {
                                            Icon(
                                                Icons.Filled.Close,
                                                contentDescription = stringResource(R.string.backup_remove_folder),
                                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                            )
                                        }
                                    }
                                }
                            }

                            // Quick presets (2x2 frosted glass grid)
                            Column(
                                modifier = Modifier.fillMaxWidth(),
                                verticalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                FOLDER_PRESET_SPECS.chunked(2).forEach { pair ->
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    ) {
                                        pair.forEach { (labelRes, docId) ->
                                            Surface(
                                                shape = TgShapes.Large,
                                                color = TgGlass.elevatedSurfaceColor,
                                                border = BorderStroke(1.dp, TgGlass.borderBrush),
                                                modifier = Modifier
                                                    .weight(1f)
                                                    .heightIn(min = 48.dp)
                                                    .clip(TgShapes.Large)
                                                    .clickable(role = Role.Button) {
                                                        val hintUri = runCatching {
                                                            DocumentsContract.buildDocumentUri(
                                                                "com.android.externalstorage.documents",
                                                                docId,
                                                            )
                                                        }.getOrNull()
                                                        pickFolderLauncher.launch(hintUri)
                                                    },
                                            ) {
                                                Row(
                                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                                                    verticalAlignment = Alignment.CenterVertically,
                                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                                ) {
                                                    Icon(
                                                        Icons.Filled.Add,
                                                        contentDescription = null,
                                                        tint = MaterialTheme.colorScheme.primary,
                                                        modifier = Modifier.size(16.dp),
                                                    )
                                                    Text(
                                                        text = stringResource(labelRes),
                                                        style = TgTypography.Display.labelMedium,
                                                        color = MaterialTheme.colorScheme.onSurface,
                                                        fontWeight = FontWeight.Medium,
                                                        maxLines = 1,
                                                        overflow = TextOverflow.Ellipsis,
                                                    )
                                                }
                                            }
                                        }
                                    }
                                }
                            }

                            OutlinedButton(
                                onClick = { pickFolderLauncher.launch(null) },
                                shape = TgShapes.Large,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .heightIn(min = 48.dp),
                            ) {
                                Icon(Icons.Filled.Add, contentDescription = null)
                                Text(" " + stringResource(R.string.backup_add_folder))
                            }
                        }
                    }
                }
            }

            // ---- Backup destination
            item {
                EditorialSectionCard(stringResource(R.string.backup_target)) {
                    EditorialRadioRow(
                        title = stringResource(R.string.backup_target_saved),
                        selected = prefs.backupTargetFolderId <= 0,
                        onClick = { vm.setTargetFolder(-1L) },
                    )
                    state.folders.forEach { folder ->
                        EditorialRadioRow(
                            title = folder.title,
                            selected = prefs.backupTargetFolderId == folder.id,
                            onClick = { vm.setTargetFolder(folder.id) },
                        )
                    }
                }
            }

            // ---- Schedule + Time Window
            item {
                EditorialSectionCard(stringResource(R.string.backup_schedule)) {
                    BackupSchedule.entries.forEach { sched ->
                        val label = when (sched) {
                            BackupSchedule.ON_CHANGE -> stringResource(R.string.backup_schedule_on_change)
                            BackupSchedule.DAILY -> stringResource(R.string.backup_schedule_daily)
                            BackupSchedule.WEEKLY -> stringResource(R.string.backup_schedule_weekly)
                            BackupSchedule.MANUAL -> stringResource(R.string.backup_schedule_manual)
                        }
                        EditorialRadioRow(
                            title = label,
                            selected = prefs.backupSchedule == sched,
                            onClick = { vm.setSchedule(sched) },
                        )
                    }
                    if (prefs.backupSchedule == BackupSchedule.DAILY || prefs.backupSchedule == BackupSchedule.WEEKLY) {
                        Spacer(Modifier.height(6.dp))
                        val formattedTime = String.format(Locale.US, "%02d:%02d", prefs.backupScheduleHour, prefs.backupScheduleMinute)
                        Surface(
                            shape = TgShapes.Large,
                            color = MaterialTheme.colorScheme.surfaceContainerHigh,
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 48.dp)
                                .clip(TgShapes.Large)
                                .clickable { showTimePickerDialog = true },
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Icon(
                                    Icons.Filled.Schedule,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.size(18.dp),
                                )
                                Text(
                                    text = stringResource(R.string.backup_schedule_time_row, formattedTime),
                                    style = TgTypography.Display.bodyMedium.copy(fontFeatureSettings = "tnum"),
                                    color = MaterialTheme.colorScheme.onSurface,
                                    modifier = Modifier.weight(1f).padding(start = 10.dp),
                                )
                                Text(
                                    text = stringResource(R.string.backup_change),
                                    style = TgTypography.Display.labelMedium,
                                    color = MaterialTheme.colorScheme.primary,
                                    fontWeight = FontWeight.Bold,
                                )
                            }
                        }
                    }
                }
            }

            // ---- Conditions & Mobile Data Quota
            item {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    SectionLabel(text = stringResource(R.string.backup_conditions))
                    EditorialSwitchRow(
                        icon = Icons.Filled.Wifi,
                        iconTint = MaterialTheme.colorScheme.primary,
                        title = stringResource(R.string.backup_wifi_only),
                        checked = prefs.backupWifiOnly,
                        onChange = vm::setWifiOnly,
                    )
                    if (!prefs.backupWifiOnly) {
                        EditorialSectionCard(stringResource(R.string.backup_cellular_quota_title)) {
                            val todayKey = remember { LocalDate.now().toString() }
                            val usedToday = if (prefs.backupCellularUsageDay == todayKey) prefs.backupCellularUsedBytes else 0L
                            val unlimitedLbl = stringResource(R.string.backup_quota_unlimited)
                            val limitLabel = if (prefs.backupCellularDailyLimitMb <= 0) {
                                unlimitedLbl
                            } else {
                                stringResource(R.string.backup_mb_suffix, prefs.backupCellularDailyLimitMb)
                            }
                            Text(
                                text = stringResource(R.string.backup_cellular_used_today, usedToday.toHumanSize(), limitLabel),
                                style = TgTypography.Caption,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            Spacer(Modifier.height(6.dp))
                            ChipSelectorRow(
                                options = listOf(0, 50, 100, 250, 500),
                                selected = prefs.backupCellularDailyLimitMb,
                                labelFor = { mb ->
                                    if (mb == 0) unlimitedLbl else stringResource(R.string.backup_mb_suffix, mb)
                                },
                                onSelect = vm::setCellularDailyLimitMb,
                            )
                        }
                        EditorialSwitchRow(
                            icon = Icons.Filled.Wifi,
                            iconTint = MaterialTheme.colorScheme.secondary,
                            title = stringResource(R.string.backup_skip_videos_cellular),
                            checked = prefs.backupSkipVideosOnCellular,
                            onChange = vm::setSkipVideosOnCellular,
                        )
                    }
                    EditorialSwitchRow(
                        icon = Icons.Filled.BatteryChargingFull,
                        iconTint = MaterialTheme.colorScheme.secondary,
                        title = stringResource(R.string.backup_charging_only),
                        checked = prefs.backupChargingOnly,
                        onChange = vm::setChargingOnly,
                    )
                    EditorialSectionCard(stringResource(R.string.backup_min_battery_title)) {
                        ChipSelectorRow(
                            options = listOf(15, 25, 40),
                            selected = prefs.backupMinBatteryPercent,
                            labelFor = { pct -> stringResource(R.string.backup_percent_suffix, pct) },
                            onSelect = vm::setMinBatteryPercent,
                        )
                    }
                }
            }

            // ---- Smart Filters, Ordering & Upload Quality
            item {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    SectionLabel(text = stringResource(R.string.backup_smart_options))
                    EditorialSectionCard(stringResource(R.string.backup_upload_order_title)) {
                        val newestLbl = stringResource(R.string.backup_order_newest)
                        val oldestLbl = stringResource(R.string.backup_order_oldest)
                        val smallestLbl = stringResource(R.string.backup_order_smallest)
                        ChipSelectorRow(
                            options = BackupUploadOrder.entries,
                            selected = prefs.backupUploadOrder,
                            labelFor = { order ->
                                when (order) {
                                    BackupUploadOrder.NEWEST_FIRST -> newestLbl
                                    BackupUploadOrder.OLDEST_FIRST -> oldestLbl
                                    BackupUploadOrder.SMALLEST_FIRST -> smallestLbl
                                }
                            },
                            onSelect = vm::setUploadOrder,
                        )
                    }
                    EditorialSectionCard(stringResource(R.string.backup_media_filter_title)) {
                        val allFilesLbl = stringResource(R.string.backup_filter_all)
                        val mediaLbl = stringResource(R.string.backup_filter_media)
                        val photosLbl = stringResource(R.string.backup_filter_photos)
                        ChipSelectorRow(
                            options = BackupMediaFilter.entries,
                            selected = prefs.backupMediaFilter,
                            labelFor = { filter ->
                                when (filter) {
                                    BackupMediaFilter.ALL_FILES -> allFilesLbl
                                    BackupMediaFilter.PHOTOS_AND_VIDEOS -> mediaLbl
                                    BackupMediaFilter.PHOTOS_ONLY -> photosLbl
                                }
                            },
                            onSelect = vm::setMediaFilter,
                        )
                    }
                    EditorialSectionCard(stringResource(R.string.backup_quality_title)) {
                        val origLbl = stringResource(R.string.backup_quality_original)
                        val saverLbl = stringResource(R.string.backup_quality_saver)
                        ChipSelectorRow(
                            options = BackupQuality.entries,
                            selected = prefs.backupQuality,
                            labelFor = { q ->
                                when (q) {
                                    BackupQuality.ORIGINAL -> origLbl
                                    BackupQuality.STORAGE_SAVER -> saverLbl
                                }
                            },
                            onSelect = vm::setQuality,
                        )
                    }
                    EditorialSectionCard(stringResource(R.string.backup_max_file_size_title)) {
                        val accountMaxLbl = stringResource(R.string.backup_max_size_account)
                        val oneGbLbl = stringResource(R.string.backup_max_size_1gb)
                        ChipSelectorRow(
                            options = listOf(0, 100, 500, 1024),
                            selected = prefs.backupMaxFileSizeMb,
                            labelFor = { mb ->
                                when (mb) {
                                    0 -> accountMaxLbl
                                    1024 -> oneGbLbl
                                    else -> stringResource(R.string.backup_mb_suffix, mb)
                                }
                            },
                            onSelect = vm::setMaxFileSizeMb,
                        )
                    }
                    val cutoffDesc = if (prefs.backupOnlyNewAfterMs > 0L) {
                        stringResource(R.string.backup_only_new_active, prefs.backupOnlyNewAfterMs.toLocalShort())
                    } else {
                        stringResource(R.string.backup_only_new_desc)
                    }
                    EditorialSwitchRow(
                        icon = Icons.Filled.PhotoLibrary,
                        iconTint = MaterialTheme.colorScheme.primary,
                        title = stringResource(R.string.backup_only_new_title),
                        description = cutoffDesc,
                        checked = prefs.backupOnlyNewAfterMs > 0L,
                        onChange = vm::setOnlyNewAfterNow,
                    )
                    EditorialSwitchRow(
                        icon = Icons.Filled.CreateNewFolder,
                        iconTint = MaterialTheme.colorScheme.tertiary,
                        title = stringResource(R.string.backup_auto_organize_title),
                        description = stringResource(R.string.backup_auto_organize_desc),
                        checked = prefs.backupAutoOrganizeByDate,
                        onChange = vm::setAutoOrganizeByDate,
                    )
                }
            }

            // ---- Advanced options (Strict SHA, Delete-after, Zip folders, Excludes)
            item {
                var excludeDraft by remember { mutableStateOf(prefs.backupExcludePatterns) }
                LaunchedEffect(prefs.backupExcludePatterns) {
                    if (prefs.backupExcludePatterns != excludeDraft) {
                        excludeDraft = prefs.backupExcludePatterns
                    }
                }
                LaunchedEffect(excludeDraft) {
                    delay(400L)
                    if (excludeDraft != prefs.backupExcludePatterns) {
                        vm.setExcludePatterns(excludeDraft)
                    }
                }

                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    SectionLabel(text = stringResource(R.string.backup_advanced))
                    EditorialSwitchRow(
                        icon = Icons.Filled.Fingerprint,
                        iconTint = MaterialTheme.colorScheme.tertiary,
                        title = stringResource(R.string.backup_strict),
                        description = stringResource(R.string.backup_strict_desc),
                        checked = prefs.backupStrictMode,
                        onChange = vm::setStrict,
                    )
                    EditorialSwitchRow(
                        icon = Icons.Filled.DeleteForever,
                        iconTint = MaterialTheme.colorScheme.error,
                        title = stringResource(R.string.backup_delete_after),
                        description = stringResource(R.string.backup_delete_after_desc),
                        checked = prefs.backupDeleteAfterUpload,
                        onChange = { checked ->
                            if (checked) {
                                showDeleteConfirmDialog = true
                            } else {
                                vm.setDeleteAfter(false)
                            }
                        },
                    )
                    EditorialSwitchRow(
                        icon = Icons.Filled.Lock,
                        iconTint = MaterialTheme.colorScheme.tertiary,
                        title = stringResource(R.string.backup_encrypt_all_title),
                        description = stringResource(R.string.backup_encrypt_all_desc),
                        checked = prefs.backupEncryptAll,
                        onChange = { enabled ->
                            if (enabled && !state.hasVaultPassphrase) {
                                pendingEnableEncryptAll = true
                                showPassphraseDialog = true
                            } else {
                                vm.setEncryptAll(enabled)
                            }
                        },
                    )
                    val keyModeSummary = if (state.hasVaultPassphrase) {
                        stringResource(R.string.backup_key_mode_passphrase)
                    } else {
                        stringResource(R.string.backup_key_mode_unset)
                    }
                    EditorialSectionCard(stringResource(R.string.backup_key_mode_title)) {
                        Surface(
                            shape = TgShapes.Large,
                            color = MaterialTheme.colorScheme.surfaceContainerHigh,
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 48.dp)
                                .clip(TgShapes.Large)
                                .clickable { showPassphraseDialog = true },
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Icon(
                                    Icons.Filled.LockOpen,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.size(18.dp),
                                )
                                Text(
                                    text = keyModeSummary,
                                    style = TgTypography.Display.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurface,
                                    modifier = Modifier.weight(1f).padding(horizontal = 10.dp),
                                )
                                Text(
                                    text = stringResource(R.string.backup_change),
                                    style = TgTypography.Display.labelMedium,
                                    color = MaterialTheme.colorScheme.primary,
                                    fontWeight = FontWeight.Bold,
                                )
                            }
                        }
                    }
                    EditorialSwitchRow(
                        icon = Icons.Filled.Archive,
                        iconTint = MaterialTheme.colorScheme.primary,
                        title = stringResource(R.string.backup_zip_folders),
                        description = stringResource(R.string.backup_zip_folders_desc),
                        checked = prefs.backupZipFolders,
                        onChange = vm::setZipFolders,
                    )
                    if (prefs.backupZipFolders) {
                        EditorialSwitchRow(
                            icon = Icons.Filled.Archive,
                            iconTint = MaterialTheme.colorScheme.secondary,
                            title = stringResource(R.string.backup_zip_incremental),
                            description = stringResource(R.string.backup_zip_incremental_desc),
                            checked = prefs.backupZipIncremental,
                            onChange = vm::setZipIncremental,
                        )
                    }
                    EditorialSectionCard(stringResource(R.string.backup_exclude_patterns)) {
                        OutlinedTextField(
                            value = excludeDraft,
                            onValueChange = { excludeDraft = it },
                            label = { Text(stringResource(R.string.backup_exclude_patterns)) },
                            placeholder = { Text("*.tmp, .thumbnails/, cache/, Thumbs.db") },
                            singleLine = true,
                            shape = TgShapes.Large,
                            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                            keyboardActions = KeyboardActions(onDone = { focusManager.clearFocus() }),
                            modifier = Modifier.fillMaxWidth(),
                        )
                        Spacer(Modifier.height(6.dp))
                        Text(
                            text = stringResource(R.string.backup_exclude_patterns_hint),
                            style = TgTypography.Display.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
        }

        item { Spacer(Modifier.height(16.dp)) }
    }
    }
}

@Composable
private fun QuickBentoTile(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    tint: Color,
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    GlassPanel(
        modifier = modifier
            .heightIn(min = 92.dp)
            .clip(TgShapes.XLarge)
            .clickable(role = Role.Button, onClick = onClick),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 8.dp, vertical = 14.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterVertically),
        ) {
            AuroraIconTile(
                icon = icon,
                tint = tint,
                size = 40.dp,
                iconSize = 20.dp,
            )
            Text(
                text = label,
                style = TgTypography.Display.labelMedium,
                color = MaterialTheme.colorScheme.onSurface,
                fontWeight = FontWeight.SemiBold,
                textAlign = TextAlign.Center,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun BackupPassphraseDialog(
    onSavePassphrase: suspend (passphrase: String, forceReplace: Boolean) -> AutoBackupViewModel.PassVaultSaveOutcome,
    onSaved: () -> Unit,
    onDismiss: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    var passphrase by remember { mutableStateOf("") }
    var confirm by remember { mutableStateOf("") }
    var showPwd by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var cloudMismatch by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }

    val errEmpty = stringResource(R.string.backup_passphrase_error_empty)
    val errShort = stringResource(R.string.backup_passphrase_error_short)
    val errMismatch = stringResource(R.string.backup_passphrase_error_mismatch)
    val errCloudMismatch = stringResource(R.string.backup_passphrase_cloud_mismatch)
    val errSaveFailed = stringResource(R.string.backup_passphrase_save_failed)

    fun submit(forceReplace: Boolean) {
        when {
            passphrase.isBlank() -> error = errEmpty
            passphrase.length < 8 -> error = errShort
            passphrase != confirm -> error = errMismatch
            busy -> Unit
            else -> {
                busy = true
                error = null
                scope.launch {
                    val outcome = onSavePassphrase(passphrase, forceReplace)
                    busy = false
                    when (outcome) {
                        AutoBackupViewModel.PassVaultSaveOutcome.SAVED -> onSaved()
                        AutoBackupViewModel.PassVaultSaveOutcome.CLOUD_MISMATCH -> {
                            cloudMismatch = true
                            error = errCloudMismatch
                        }
                        AutoBackupViewModel.PassVaultSaveOutcome.FAILED -> {
                            error = errSaveFailed
                        }
                    }
                }
            }
        }
    }

    AlertDialog(
        onDismissRequest = { if (!busy) onDismiss() },
        shape = TgShapes.XXLarge,
        containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
        title = {
            Text(
                stringResource(R.string.backup_passphrase_dialog_title),
                color = MaterialTheme.colorScheme.onSurface,
                fontWeight = FontWeight.Bold,
            )
        },
        text = {
            Column(
                modifier = Modifier
                    .verticalScroll(rememberScrollState())
                    .imePadding(),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Text(
                    stringResource(R.string.backup_passphrase_dialog_desc),
                    style = TgTypography.Display.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                OutlinedTextField(
                    value = passphrase,
                    onValueChange = {
                        passphrase = it
                        cloudMismatch = false
                        error = null
                    },
                    enabled = !busy,
                    label = { Text(stringResource(R.string.backup_passphrase_label)) },
                    singleLine = true,
                    visualTransformation = if (showPwd) VisualTransformation.None else PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(
                        keyboardType = KeyboardType.Password,
                        autoCorrectEnabled = false,
                        imeAction = ImeAction.Next,
                    ),
                    trailingIcon = {
                        IconButton(
                            onClick = { showPwd = !showPwd },
                            modifier = Modifier.size(48.dp),
                        ) {
                            Icon(
                                if (showPwd) Icons.Filled.VisibilityOff else Icons.Filled.Visibility,
                                contentDescription = stringResource(
                                    if (showPwd) R.string.backup_hide_passphrase
                                    else R.string.backup_show_passphrase,
                                ),
                            )
                        }
                    },
                    modifier = Modifier.fillMaxWidth(),
                    shape = TgShapes.Large,
                )
                OutlinedTextField(
                    value = confirm,
                    onValueChange = {
                        confirm = it
                        cloudMismatch = false
                        error = null
                    },
                    enabled = !busy,
                    label = { Text(stringResource(R.string.backup_passphrase_confirm)) },
                    singleLine = true,
                    visualTransformation = if (showPwd) VisualTransformation.None else PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(
                        keyboardType = KeyboardType.Password,
                        autoCorrectEnabled = false,
                        imeAction = ImeAction.Done,
                    ),
                    keyboardActions = KeyboardActions(onDone = { submit(forceReplace = false) }),
                    modifier = Modifier.fillMaxWidth(),
                    shape = TgShapes.Large,
                )
                error?.let {
                    Text(it, style = TgTypography.Caption, color = MaterialTheme.colorScheme.error)
                }
            }
        },
        confirmButton = {
            Button(
                enabled = !busy,
                onClick = { submit(forceReplace = cloudMismatch) },
                shape = TgShapes.Large,
                modifier = Modifier.heightIn(min = 48.dp),
            ) {
                if (busy) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(16.dp),
                        strokeWidth = 2.dp,
                        color = MaterialTheme.colorScheme.onPrimary,
                    )
                } else {
                    Text(
                        stringResource(
                            if (cloudMismatch) R.string.backup_passphrase_replace_anyway
                            else R.string.backup_save,
                        ),
                        fontWeight = FontWeight.Bold,
                    )
                }
            }
        },
        dismissButton = {
            TextButton(
                enabled = !busy,
                onClick = onDismiss,
                modifier = Modifier.heightIn(min = 48.dp),
            ) {
                Text(stringResource(R.string.backup_dismiss))
            }
        },
    )
}

@Composable
private fun <T> ChipSelectorRow(
    options: List<T>,
    selected: T,
    labelFor: @Composable (T) -> String,
    onSelect: (T) -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        options.forEach { option ->
            EditorialPillChip(
                selected = option == selected,
                onClick = { onSelect(option) },
                label = labelFor(option),
            )
        }
    }
}

@Composable
private fun ScheduleTimePickerDialog(
    initialHour: Int,
    initialMinute: Int,
    onDismiss: () -> Unit,
    onConfirm: (Int, Int) -> Unit,
) {
    var hour by remember { mutableIntStateOf(initialHour) }
    var minute by remember { mutableIntStateOf(initialMinute) }

    AlertDialog(
        onDismissRequest = onDismiss,
        shape = TgShapes.XXLarge,
        containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
        title = {
            Text(
                stringResource(R.string.backup_schedule_time_dialog_title),
                color = MaterialTheme.colorScheme.onSurface,
                fontWeight = FontWeight.Bold,
            )
        },
        text = {
            Column(
                modifier = Modifier
                    .verticalScroll(rememberScrollState())
                    .imePadding(),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    listOf(2 to 0, 3 to 0, 7 to 0, 23 to 0).forEach { (h, m) ->
                        EditorialPillChip(
                            selected = hour == h && minute == m,
                            onClick = {
                                hour = h
                                minute = m
                            },
                            label = String.format(Locale.US, "%02d:%02d", h, m),
                        )
                    }
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceEvenly,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Text(stringResource(R.string.backup_hour_label), style = TgTypography.Caption)
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            TextButton(
                                onClick = { hour = (hour + 23) % 24 },
                                modifier = Modifier.heightIn(min = 48.dp),
                            ) { Text("-") }
                            Text(
                                String.format(Locale.US, "%02d", hour),
                                style = TgTypography.Display.titleMedium.copy(fontFeatureSettings = "tnum"),
                            )
                            TextButton(
                                onClick = { hour = (hour + 1) % 24 },
                                modifier = Modifier.heightIn(min = 48.dp),
                            ) { Text("+") }
                        }
                    }
                    Text(":", style = TgTypography.Display.headlineMedium)
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Text(stringResource(R.string.backup_minute_label), style = TgTypography.Caption)
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            TextButton(
                                onClick = { minute = (minute + 45) % 60 },
                                modifier = Modifier.heightIn(min = 48.dp),
                            ) { Text("-") }
                            Text(
                                String.format(Locale.US, "%02d", minute),
                                style = TgTypography.Display.titleMedium.copy(fontFeatureSettings = "tnum"),
                            )
                            TextButton(
                                onClick = { minute = (minute + 15) % 60 },
                                modifier = Modifier.heightIn(min = 48.dp),
                            ) { Text("+") }
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = { onConfirm(hour, minute) },
                modifier = Modifier.heightIn(min = 48.dp),
            ) {
                Text(stringResource(R.string.backup_save), fontWeight = FontWeight.Bold)
            }
        },
        dismissButton = {
            TextButton(
                onClick = onDismiss,
                modifier = Modifier.heightIn(min = 48.dp),
            ) {
                Text(stringResource(R.string.action_cancel))
            }
        },
    )
}

private fun openBatteryOptimizationSettings(context: android.content.Context) {
    val pkgUri = Uri.parse("package:${context.packageName}")
    val directIntent = Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, pkgUri)
    val fallbackIntent = Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)
    val detailsIntent = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, pkgUri)
    runCatching { context.startActivity(directIntent) }
        .onFailure {
            runCatching { context.startActivity(fallbackIntent) }
                .onFailure { runCatching { context.startActivity(detailsIntent) } }
        }
}

private fun isIgnoringBatteryOptimizations(context: android.content.Context): Boolean {
    val pm = context.getSystemService(android.content.Context.POWER_SERVICE) as? PowerManager ?: return true
    return runCatching { pm.isIgnoringBatteryOptimizations(context.packageName) }.getOrDefault(true)
}
