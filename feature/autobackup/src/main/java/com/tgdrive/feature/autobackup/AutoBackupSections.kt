package com.tgdrive.feature.autobackup

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Bolt
import androidx.compose.material.icons.filled.Cancel
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.RadioButtonUnchecked
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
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
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import com.tgdrive.core.common.toHumanSize
import com.tgdrive.core.db.entity.SyncLogEntity
import com.tgdrive.designsystem.theme.TgShapes
import com.tgdrive.designsystem.theme.TgTypography

@Composable
internal fun BackupSetupChecklistCard(
    hasFolders: Boolean,
    hasPermissionIssue: Boolean,
    hasDestinationReady: Boolean,
    ignoringBatteryOpt: Boolean,
    onAddFolder: () -> Unit,
    onFixPermission: () -> Unit,
    onFixBattery: () -> Unit,
) {
    val foldersReady = hasFolders && !hasPermissionIssue
    if (foldersReady && hasDestinationReady && ignoringBatteryOpt) return

    Surface(
        shape = TgShapes.XLarge,
        color = MaterialTheme.colorScheme.surfaceContainer,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier.padding(18.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                text = stringResource(R.string.backup_checklist_title),
                style = TgTypography.Display.titleSmall,
                color = MaterialTheme.colorScheme.onSurface,
                fontWeight = FontWeight.Bold,
            )
            ChecklistRow(
                done = foldersReady,
                label = stringResource(R.string.backup_checklist_folders),
                actionLabel = when {
                    !hasFolders -> stringResource(R.string.backup_checklist_add_fix)
                    hasPermissionIssue -> stringResource(R.string.backup_fix_permission_cta)
                    else -> null
                },
                onAction = if (hasPermissionIssue) onFixPermission else onAddFolder,
            )
            ChecklistRow(
                done = hasDestinationReady,
                label = stringResource(R.string.backup_checklist_destination),
            )
            ChecklistRow(
                done = ignoringBatteryOpt,
                label = stringResource(R.string.backup_checklist_battery),
                actionLabel = if (!ignoringBatteryOpt) stringResource(R.string.backup_allow_background) else null,
                onAction = onFixBattery,
            )
        }
    }
}

@Composable
private fun ChecklistRow(
    done: Boolean,
    label: String,
    actionLabel: String? = null,
    onAction: (() -> Unit)? = null,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            imageVector = if (done) Icons.Filled.CheckCircle else Icons.Filled.RadioButtonUnchecked,
            contentDescription = null,
            tint = if (done) MaterialTheme.colorScheme.tertiary else MaterialTheme.colorScheme.primary,
            modifier = Modifier.size(18.dp),
        )
        Text(
            text = label,
            style = TgTypography.Display.bodySmall,
            color = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier
                .weight(1f)
                .padding(horizontal = 10.dp),
        )
        if (!done && actionLabel != null && onAction != null) {
            TextButton(
                onClick = onAction,
                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
                modifier = Modifier.heightIn(min = 48.dp),
            ) {
                Text(actionLabel, style = TgTypography.Caption, fontWeight = FontWeight.SemiBold)
            }
        }
    }
}

@Composable
internal fun BackupControlsAndScheduleCard(
    backupPaused: Boolean,
    isJobActive: Boolean,
    hasFolders: Boolean,
    onToggleSchedulePaused: (Boolean) -> Unit,
    onRunNow: () -> Unit,
    onCancelActive: () -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier.fillMaxWidth(),
        ) {
            OutlinedButton(
                onClick = { onToggleSchedulePaused(!backupPaused) },
                shape = TgShapes.Large,
                modifier = Modifier
                    .weight(1f)
                    .heightIn(min = 48.dp),
            ) {
                Icon(
                    imageVector = if (backupPaused) Icons.Filled.PlayArrow else Icons.Filled.Pause,
                    contentDescription = null,
                )
                Spacer(Modifier.width(4.dp))
                Text(
                    text = stringResource(
                        if (backupPaused) R.string.backup_resume_schedule else R.string.backup_pause_schedule,
                    ),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }

            if (isJobActive) {
                OutlinedButton(
                    onClick = onCancelActive,
                    shape = TgShapes.Large,
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 48.dp),
                ) {
                    Icon(Icons.Filled.Cancel, contentDescription = null)
                    Spacer(Modifier.width(4.dp))
                    Text(
                        text = stringResource(R.string.backup_stop_active_run),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            } else {
                Button(
                    onClick = onRunNow,
                    enabled = hasFolders,
                    shape = TgShapes.Large,
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 48.dp),
                ) {
                    Icon(Icons.Filled.Bolt, contentDescription = null)
                    Spacer(Modifier.width(4.dp))
                    Text(
                        text = stringResource(R.string.backup_run_now),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
        Text(
            text = stringResource(
                if (backupPaused) R.string.backup_schedule_paused_note else R.string.backup_schedule_active_note,
            ),
            style = TgTypography.Caption,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        if (!hasFolders) {
            Text(
                text = stringResource(R.string.backup_no_folders_hint),
                style = TgTypography.Caption,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
internal fun BackupFailedFilesCard(
    lastLog: SyncLogEntity?,
    isJobActive: Boolean,
    onRetryFailed: (paths: List<String>, sourceJobId: String) -> Unit,
    onOpenHistory: () -> Unit,
) {
    if (lastLog == null) return
    val records = remember(lastLog.jobId, lastLog.failedDetailsJson) {
        BackupFailureRecord.decode(lastLog.failedDetailsJson)
    }
    if (lastLog.failedCount <= 0 && records.isEmpty()) return
    val retryablePaths = remember(records) { BackupFailureRecord.retryablePaths(records) }
    var expanded by remember(lastLog.jobId) { mutableStateOf(false) }

    Surface(
        shape = TgShapes.XLarge,
        color = MaterialTheme.colorScheme.surfaceContainer,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.35f)),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 48.dp)
                    .clip(TgShapes.Medium)
                    .clickable(enabled = records.isNotEmpty()) { expanded = !expanded },
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(
                    Icons.Filled.Warning,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(20.dp),
                )
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .padding(horizontal = 10.dp),
                ) {
                    val count = maxOf(lastLog.failedCount, records.size)
                    Text(
                        text = stringResource(R.string.backup_failed_summary_title, count),
                        style = TgTypography.Display.bodyMedium.copy(fontFeatureSettings = "tnum"),
                        color = MaterialTheme.colorScheme.onSurface,
                        fontWeight = FontWeight.SemiBold,
                    )
                    if (records.isNotEmpty()) {
                        Text(
                            text = stringResource(
                                if (expanded) {
                                    R.string.backup_failed_tap_collapse
                                } else {
                                    R.string.backup_failed_tap_inspect
                                },
                            ),
                            style = TgTypography.Caption,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
                if (records.isNotEmpty()) {
                    Icon(
                        imageVector = if (expanded) Icons.Filled.ExpandLess else Icons.Filled.ExpandMore,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }

            if (expanded && records.isNotEmpty()) {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    records.take(5).forEach { rec ->
                        Text(
                            text = "• ${rec.fileName} — ${rec.reason}",
                            style = TgTypography.Caption,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                TextButton(
                    onClick = onOpenHistory,
                    modifier = Modifier.heightIn(min = 48.dp),
                ) {
                    Text(stringResource(R.string.backup_view_full_log))
                }
                if (retryablePaths.isNotEmpty()) {
                    Button(
                        enabled = !isJobActive,
                        onClick = { onRetryFailed(retryablePaths, lastLog.jobId) },
                        shape = TgShapes.Large,
                        modifier = Modifier.heightIn(min = 48.dp),
                    ) {
                        Icon(Icons.Filled.Refresh, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(stringResource(R.string.backup_retry_failed_action, retryablePaths.size))
                    }
                }
            }
        }
    }
}

@Composable
internal fun ProgressCard(
    phase: BackupPhase,
    onCancel: () -> Unit,
    onDismiss: () -> Unit,
) {
    Surface(
        shape = TgShapes.XLarge,
        color = MaterialTheme.colorScheme.surfaceContainer,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(modifier = Modifier.padding(20.dp)) {
            when (phase) {
                is BackupPhase.Idle -> Unit

                is BackupPhase.Scanning -> {
                    ProgressHeader(
                        icon = {
                            CircularProgressIndicator(
                                modifier = Modifier.size(20.dp),
                                color = MaterialTheme.colorScheme.primary,
                                strokeWidth = 2.dp,
                            )
                        },
                        title = stringResource(R.string.backup_phase_scanning),
                        subtitle = stringResource(
                            R.string.backup_phase_scanning_sub,
                            phase.foldersDone,
                            phase.foldersTotal,
                            phase.filesFound,
                        ),
                    )
                    LinearProgressIndicator(
                        strokeCap = StrokeCap.Round,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 10.dp),
                        color = MaterialTheme.colorScheme.primary,
                        trackColor = MaterialTheme.colorScheme.surfaceContainerHighest,
                    )
                    CancelRow(onCancel)
                }

                is BackupPhase.Diffing -> {
                    ProgressHeader(
                        icon = {
                            CircularProgressIndicator(
                                modifier = Modifier.size(20.dp),
                                color = MaterialTheme.colorScheme.primary,
                                strokeWidth = 2.dp,
                            )
                        },
                        title = stringResource(R.string.backup_phase_diffing),
                        subtitle = stringResource(R.string.backup_phase_diffing_sub, phase.filesFound),
                    )
                    LinearProgressIndicator(
                        strokeCap = StrokeCap.Round,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 10.dp),
                        color = MaterialTheme.colorScheme.primary,
                        trackColor = MaterialTheme.colorScheme.surfaceContainerHighest,
                    )
                    CancelRow(onCancel)
                }

                is BackupPhase.Uploading -> {
                    val speedSuffix = buildString {
                        if (phase.speedBytesPerSec > 0L) {
                            append(" · ")
                            append(phase.speedBytesPerSec.toHumanSize())
                            append("/s")
                        }
                        if (phase.etaSeconds > 0L) {
                            append(" · ~")
                            append(BackupOrchestrator.formatEtaShort(phase.etaSeconds))
                        }
                    }
                    val subtitle = if (phase.bytesTotal > 0L) {
                        stringResource(
                            R.string.backup_phase_uploading_sub,
                            phase.fileName.orEmpty(),
                            phase.bytesSent.toHumanSize(),
                            phase.bytesTotal.toHumanSize(),
                        ) + speedSuffix
                    } else {
                        phase.fileName.orEmpty() + speedSuffix
                    }
                    ProgressHeader(
                        icon = {
                            val localThumb = phase.currentLocalUri
                            if (!localThumb.isNullOrBlank()) {
                                AsyncImage(
                                    model = localThumb,
                                    contentDescription = phase.fileName,
                                    contentScale = ContentScale.Crop,
                                    modifier = Modifier
                                        .size(36.dp)
                                        .clip(TgShapes.Medium),
                                )
                            } else {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(20.dp),
                                    color = MaterialTheme.colorScheme.primary,
                                    strokeWidth = 2.dp,
                                )
                            }
                        },
                        title = stringResource(R.string.backup_phase_uploading, phase.current, phase.total),
                        subtitle = subtitle,
                    )
                    val overallFraction = when {
                        phase.totalBytesAll > 0L ->
                            (phase.totalBytesUploaded.toFloat() / phase.totalBytesAll.toFloat()).coerceIn(0f, 1f)
                        phase.bytesTotal > 0L ->
                            (phase.bytesSent.toFloat() / phase.bytesTotal.toFloat()).coerceIn(0f, 1f)
                        phase.total > 0 ->
                            (phase.current.toFloat() / phase.total.toFloat()).coerceIn(0f, 1f)
                        else -> 0f
                    }
                    if (phase.totalBytesAll > 0L) {
                        Spacer(Modifier.height(6.dp))
                        Text(
                            text = stringResource(
                                R.string.backup_overall_bytes,
                                phase.totalBytesUploaded.toHumanSize(),
                                phase.totalBytesAll.toHumanSize(),
                            ),
                            style = TgTypography.Mono,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    LinearProgressIndicator(
                        progress = { overallFraction },
                        strokeCap = StrokeCap.Round,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 8.dp),
                        color = MaterialTheme.colorScheme.primary,
                        trackColor = MaterialTheme.colorScheme.surfaceContainerHighest,
                    )
                    CancelRow(onCancel)
                }

                is BackupPhase.Finalizing -> {
                    ProgressHeader(
                        icon = {
                            CircularProgressIndicator(
                                modifier = Modifier.size(20.dp),
                                color = MaterialTheme.colorScheme.tertiary,
                                strokeWidth = 2.dp,
                            )
                        },
                        title = stringResource(R.string.backup_phase_finalizing),
                        subtitle = stringResource(
                            R.string.backup_phase_finalizing_sub,
                            phase.uploaded,
                            phase.skipped,
                            phase.total,
                        ),
                    )
                }

                is BackupPhase.Done -> {
                    val failed = phase.failed
                    val tint = if (failed == 0) MaterialTheme.colorScheme.tertiary else MaterialTheme.colorScheme.primary
                    ProgressHeader(
                        icon = {
                            Icon(
                                imageVector = if (failed == 0) Icons.Filled.CheckCircle else Icons.Filled.Warning,
                                contentDescription = null,
                                tint = tint,
                                modifier = Modifier.size(20.dp),
                            )
                        },
                        title = stringResource(
                            if (failed == 0) R.string.backup_phase_done else R.string.backup_phase_partial,
                        ),
                        subtitle = stringResource(
                            R.string.backup_phase_done_sub,
                            phase.uploaded,
                            phase.skipped,
                            phase.failed,
                        ),
                    )
                    DismissRow(onDismiss)
                }

                is BackupPhase.Cancelled -> {
                    ProgressHeader(
                        icon = {
                            Icon(
                                Icons.Filled.Cancel,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(20.dp),
                            )
                        },
                        title = stringResource(R.string.backup_phase_cancelled),
                        subtitle = stringResource(
                            R.string.backup_phase_cancelled_sub,
                            phase.uploaded,
                            phase.total,
                        ),
                    )
                    DismissRow(onDismiss)
                }

                is BackupPhase.Failed -> {
                    ProgressHeader(
                        icon = {
                            Icon(
                                Icons.Filled.Warning,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.error,
                                modifier = Modifier.size(20.dp),
                            )
                        },
                        title = stringResource(R.string.backup_phase_failed),
                        subtitle = phase.message,
                    )
                    DismissRow(onDismiss)
                }
            }
        }
    }
}

@Composable
private fun ProgressHeader(
    icon: @Composable () -> Unit,
    title: String,
    subtitle: String,
) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        icon()
        Column(modifier = Modifier.weight(1f).padding(start = 10.dp)) {
            Text(
                text = title,
                style = TgTypography.Display.bodyMedium.copy(fontFeatureSettings = "tnum"),
                color = MaterialTheme.colorScheme.onSurface,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (subtitle.isNotBlank()) {
                Text(
                    text = subtitle,
                    style = TgTypography.Tabular,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@Composable
private fun CancelRow(onCancel: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 6.dp),
        horizontalArrangement = Arrangement.End,
    ) {
        TextButton(
            onClick = onCancel,
            modifier = Modifier.heightIn(min = 48.dp),
        ) {
            Text(stringResource(R.string.action_cancel), color = MaterialTheme.colorScheme.error)
        }
    }
}

@Composable
private fun DismissRow(onDismiss: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 4.dp),
        horizontalArrangement = Arrangement.End,
    ) {
        TextButton(
            onClick = onDismiss,
            modifier = Modifier.heightIn(min = 48.dp),
        ) {
            Text(stringResource(R.string.backup_dismiss), color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}
