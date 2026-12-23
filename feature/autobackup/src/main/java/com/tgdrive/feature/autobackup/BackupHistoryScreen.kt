package com.tgdrive.feature.autobackup

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Cancel
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.Error
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Sync
import androidx.compose.material.icons.filled.Warning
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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.tgdrive.core.common.toHumanSize
import com.tgdrive.core.common.toLocalShort
import com.tgdrive.core.db.entity.SyncLogEntity
import com.tgdrive.designsystem.editorial.EditorialEmptyState
import com.tgdrive.designsystem.theme.TgShapes
import com.tgdrive.designsystem.theme.TgTypography

/**
 * Backup sync run history list pushed over [RootNavHost].
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BackupHistoryScreen(
    onBack: () -> Unit,
    onOpenDetails: (String) -> Unit = {},
    vm: AutoBackupViewModel = hiltViewModel(),
) {
    val state by vm.state.collectAsStateWithLifecycle()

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
                        text = stringResource(R.string.backup_history),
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
                !state.historyLoaded -> {
                    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        CircularProgressIndicator(color = MaterialTheme.colorScheme.primary)
                    }
                }
                state.history.isEmpty() -> {
                    EditorialEmptyState(
                        icon = Icons.Filled.History,
                        title = stringResource(R.string.backup_empty_history),
                        description = stringResource(R.string.backup_subtitle),
                    )
                }
                else -> {
                    LazyColumn(
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(16.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        items(state.history, key = { it.jobId }) { entry ->
                            SyncLogRow(
                                entry = entry,
                                onClick = { onOpenDetails(entry.jobId) },
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SyncLogRow(
    entry: SyncLogEntity,
    onClick: () -> Unit,
) {
    val (tint, statusIcon, statusLabel) = when (entry.status) {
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

    Surface(
        shape = TgShapes.XLarge,
        color = MaterialTheme.colorScheme.surfaceContainer,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        modifier = Modifier
            .fillMaxWidth()
            .clip(TgShapes.XLarge)
            .clickable(onClick = onClick),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                modifier = Modifier
                    .size(40.dp)
                    .clip(TgShapes.Large)
                    .background(tint.copy(alpha = 0.14f)),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = statusIcon,
                    contentDescription = null,
                    tint = tint,
                    modifier = Modifier.size(20.dp),
                )
            }

            Column(modifier = Modifier.weight(1f).padding(horizontal = 12.dp)) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(
                        text = entry.startedAt.toLocalShort(),
                        style = TgTypography.Display.bodyMedium.copy(fontFeatureSettings = "tnum"),
                        color = MaterialTheme.colorScheme.onSurface,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false),
                    )
                    Surface(
                        shape = TgShapes.Small,
                        color = tint.copy(alpha = 0.14f),
                    ) {
                        Text(
                            text = statusLabel,
                            style = TgTypography.Caption,
                            color = tint,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                        )
                    }
                }
                val baseSummary = stringResource(
                    R.string.backup_status_count,
                    entry.filesUploaded,
                    entry.filesSkipped,
                    entry.filesScanned,
                )
                val failedSuffix = if (entry.failedCount > 0) {
                    " · " + stringResource(R.string.backup_failed_suffix, entry.failedCount)
                } else {
                    ""
                }
                val bytesSuffix = if (entry.bytesUploaded > 0L) {
                    " · " + entry.bytesUploaded.toHumanSize()
                } else {
                    ""
                }
                Text(
                    text = baseSummary + failedSuffix + bytesSuffix,
                    style = TgTypography.Mono,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(top = 2.dp),
                )
            }

            Icon(
                Icons.Filled.ChevronRight,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(20.dp),
            )
        }
    }
}
