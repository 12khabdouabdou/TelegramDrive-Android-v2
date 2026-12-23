package com.tgdrive.feature.autobackup

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Cancel
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.CloudDone
import androidx.compose.material.icons.filled.Error
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.Sync
import androidx.compose.material.icons.filled.UploadFile
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.tgdrive.core.common.toHumanSize
import com.tgdrive.core.common.toLocalShort
import com.tgdrive.core.db.entity.SyncLogEntity
import com.tgdrive.designsystem.editorial.EditorialCard
import com.tgdrive.designsystem.editorial.SectionLabel
import com.tgdrive.designsystem.theme.TgShapes
import com.tgdrive.designsystem.theme.TgTypography

/**
 * Detailed view of a single [SyncLogEntity] run pushed over [RootNavHost],
 * including exact uploaded byte totals, per-file failures, and one-tap retry.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SyncLogDetailsScreen(
    jobId: String,
    onBack: () -> Unit,
    vm: AutoBackupViewModel = hiltViewModel(),
) {
    val state by vm.state.collectAsStateWithLifecycle()
    val entry = state.history.find { it.jobId == jobId }
    val loading = !state.historyLoaded

    Scaffold(
        containerColor = androidx.compose.ui.graphics.Color.Transparent,
        topBar = {
            TopAppBar(
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = androidx.compose.ui.graphics.Color.Transparent, scrolledContainerColor = com.tgdrive.designsystem.components.TgGlass.elevatedSurfaceColor,
                    titleContentColor = MaterialTheme.colorScheme.onSurface,
                    navigationIconContentColor = MaterialTheme.colorScheme.onSurface,
                ),
                title = {
                    Text(
                        text = stringResource(R.string.backup_history_details),
                        style = TgTypography.Display.titleLarge,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                },
                navigationIcon = {
                    IconButton(
                        onClick = onBack,
                        modifier = Modifier.size(48.dp),
                    ) {
                        Icon(
                            Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = stringResource(R.string.backup_back),
                        )
                    }
                },
            )
        },
    ) { padding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding),
        ) {
            when {
                loading -> {
                    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        CircularProgressIndicator(color = MaterialTheme.colorScheme.primary)
                    }
                }
                entry == null -> {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(24.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = stringResource(R.string.backup_log_not_found),
                            style = TgTypography.Display.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
                else -> {
                    SyncLogDetails(
                        entry = entry,
                        onRetryPaths = { paths ->
                            vm.retryFailed(paths, sourceJobId = entry.jobId)
                            onBack()
                        },
                    )
                }
            }
        }
    }
}

@Composable
private fun SyncLogDetails(
    entry: SyncLogEntity,
    onRetryPaths: (List<String>) -> Unit,
) {
    val (statusTint, statusIcon, statusLabel) = when (entry.status) {
        "SUCCESS" -> Triple(
            MaterialTheme.colorScheme.tertiary,
            Icons.Filled.CheckCircle,
            stringResource(R.string.backup_status_success),
        )
        "PARTIAL" -> Triple(
            MaterialTheme.colorScheme.primary,
            Icons.Filled.Warning,
            stringResource(R.string.backup_status_partial),
        )
        "RUNNING" -> Triple(
            MaterialTheme.colorScheme.primary,
            Icons.Filled.Sync,
            stringResource(R.string.backup_status_running),
        )
        "CANCELLED" -> Triple(
            MaterialTheme.colorScheme.onSurfaceVariant,
            Icons.Filled.Cancel,
            stringResource(R.string.backup_status_cancelled),
        )
        else -> Triple(
            MaterialTheme.colorScheme.error,
            Icons.Filled.Error,
            stringResource(R.string.backup_status_failure),
        )
    }

    val durationText = entry.completedAt?.let { end ->
        val durationMs = (end - entry.startedAt).coerceAtLeast(0L)
        if (durationMs < 1000L) {
            stringResource(R.string.backup_duration_lt1s)
        } else {
            formatDuration(durationMs)
        }
    }

    val failedDetails = remember(entry.failedDetailsJson) {
        BackupFailureRecord.decode(entry.failedDetailsJson)
    }
    val failedCount = when {
        entry.failedCount > 0 -> entry.failedCount
        failedDetails.isNotEmpty() -> failedDetails.size
        entry.status == "PARTIAL" -> (entry.filesScanned - entry.filesUploaded - entry.filesSkipped).coerceAtLeast(0)
        else -> 0
    }
    val retryablePaths = remember(failedDetails) {
        BackupFailureRecord.retryablePaths(failedDetails)
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 24.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Surface(
            shape = TgShapes.XLarge,
            color = MaterialTheme.colorScheme.surfaceContainer,
            border = BorderStroke(1.dp, statusTint.copy(alpha = 0.35f)),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Row(
                modifier = Modifier.padding(20.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(
                    imageVector = statusIcon,
                    contentDescription = null,
                    tint = statusTint,
                    modifier = Modifier.size(32.dp),
                )
                Column(modifier = Modifier.padding(start = 14.dp)) {
                    Text(
                        text = statusLabel,
                        style = TgTypography.Display.headlineMedium,
                        color = statusTint,
                        fontWeight = FontWeight.Bold,
                    )
                    Text(
                        text = entry.startedAt.toLocalShort(),
                        style = TgTypography.Mono,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }

        EditorialCard {
            Column(
                modifier = Modifier.padding(20.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                DetailRow(
                    icon = Icons.Filled.Schedule,
                    label = stringResource(R.string.backup_started_at),
                    value = entry.startedAt.toLocalShort(),
                )
                entry.completedAt?.let { completedAt ->
                    DetailRow(
                        icon = Icons.Filled.Schedule,
                        label = stringResource(R.string.backup_completed_at),
                        value = completedAt.toLocalShort(),
                    )
                }
                if (durationText != null) {
                    DetailRow(
                        icon = Icons.Filled.Schedule,
                        label = stringResource(R.string.backup_duration),
                        value = durationText,
                    )
                }
                DetailRow(
                    icon = Icons.Filled.UploadFile,
                    label = stringResource(R.string.backup_files_scanned),
                    value = "${entry.filesScanned}",
                )
                DetailRow(
                    icon = Icons.Filled.CheckCircle,
                    label = stringResource(R.string.backup_files_uploaded),
                    value = "${entry.filesUploaded}",
                )
                if (entry.bytesUploaded > 0L) {
                    DetailRow(
                        icon = Icons.Filled.CloudDone,
                        label = stringResource(R.string.backup_bytes_uploaded_label),
                        value = entry.bytesUploaded.toHumanSize(),
                    )
                }
                DetailRow(
                    icon = Icons.Filled.SkipNext,
                    label = stringResource(R.string.backup_files_skipped),
                    value = "${entry.filesSkipped}",
                )
                if (failedCount > 0 || entry.status == "FAILURE") {
                    val failedDisplay = if (failedCount > 0) "$failedCount" else "1+"
                    DetailRow(
                        icon = Icons.Filled.Error,
                        label = stringResource(R.string.backup_files_failed),
                        value = failedDisplay,
                        valueTint = MaterialTheme.colorScheme.error,
                    )
                }
            }
        }

        if (!entry.errorMessage.isNullOrBlank()) {
            Surface(
                shape = TgShapes.XLarge,
                color = MaterialTheme.colorScheme.errorContainer,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.error.copy(alpha = 0.35f)),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Text(
                        text = stringResource(R.string.backup_error_label),
                        style = TgTypography.Display.labelLarge,
                        color = MaterialTheme.colorScheme.onErrorContainer,
                        fontWeight = FontWeight.Bold,
                    )
                    Text(
                        text = entry.errorMessage!!,
                        style = TgTypography.Mono,
                        color = MaterialTheme.colorScheme.onErrorContainer,
                    )
                }
            }
        }

        if (failedDetails.isNotEmpty()) {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                SectionLabel(text = stringResource(R.string.backup_failed_files_title))
                EditorialCard {
                    Column(
                        modifier = Modifier.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        failedDetails.forEach { rec ->
                            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                Text(
                                    text = rec.fileName,
                                    style = TgTypography.Display.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurface,
                                    fontWeight = FontWeight.SemiBold,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Text(
                                    text = rec.reason,
                                    style = TgTypography.Caption,
                                    color = MaterialTheme.colorScheme.error,
                                )
                            }
                        }
                        if (retryablePaths.isNotEmpty()) {
                            Button(
                                onClick = { onRetryPaths(retryablePaths) },
                                shape = TgShapes.Large,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(top = 4.dp)
                                    .heightIn(min = 48.dp),
                            ) {
                                Icon(Icons.Filled.Refresh, contentDescription = null)
                                Text(" " + stringResource(R.string.backup_retry_failed_action, retryablePaths.size))
                            }
                        }
                    }
                }
            }
        }

        Spacer(Modifier.height(12.dp))
    }
}

@Composable
private fun DetailRow(
    icon: ImageVector,
    label: String,
    value: String,
    valueTint: Color = MaterialTheme.colorScheme.onSurface,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(18.dp),
        )
        Text(
            text = label,
            style = TgTypography.Display.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.weight(1f).padding(start = 10.dp),
        )
        Text(
            text = value,
            style = TgTypography.Mono,
            color = valueTint,
            fontWeight = FontWeight.SemiBold,
        )
    }
}

private fun formatDuration(ms: Long): String {
    val seconds = ms / 1000
    if (seconds < 60) return "${seconds}s"
    val minutes = seconds / 60
    val remSec = seconds % 60
    if (minutes < 60) return "${minutes}m ${remSec}s"
    val hours = minutes / 60
    val remMin = minutes % 60
    return "${hours}h ${remMin}m"
}
