package com.tgdrive.feature.browser.analytics

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.CloudDone
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.PieChartOutline
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.tgdrive.core.common.toHumanSize
import com.tgdrive.core.common.toLocalShort
import com.tgdrive.core.datastore.FileFilter
import com.tgdrive.designsystem.components.GlassPanel
import com.tgdrive.designsystem.components.TgGlass
import com.tgdrive.designsystem.editorial.EditorialEmptyState
import com.tgdrive.designsystem.theme.TgShapes
import com.tgdrive.designsystem.theme.TgTypography
import com.tgdrive.feature.browser.R

/**
 * Storage Analytics Screen — editorial magazine layout with pull-to-refresh,
 * accessible type distribution donut, peekable folder pager, deduplication
 * summary, and backup coverage card.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun StorageAnalyticsScreen(
    onBack: () -> Unit = {},
    onOpenFolder: (Long, String) -> Unit = { _, _ -> },
    onOpenCategory: (FileFilter) -> Unit = {},
    vm: StorageAnalyticsViewModel = hiltViewModel(),
) {
    val state by vm.state.collectAsStateWithLifecycle()
    val dupDialog by vm.duplicateDialog.collectAsStateWithLifecycle()

    val showRefresh = state is StorageAnalyticsViewModel.UiState.Ready ||
        state is StorageAnalyticsViewModel.UiState.Error

    Scaffold(
        containerColor = androidx.compose.ui.graphics.Color.Transparent,
        topBar = {
            AnalyticsHeader(
                onBack = onBack,
                onRefresh = if (showRefresh) ({ vm.refresh() }) else null,
            )
        },
    ) { padding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding),
        ) {
            when (val s = state) {
                is StorageAnalyticsViewModel.UiState.Loading -> LoadingState()
                is StorageAnalyticsViewModel.UiState.Error ->
                    ErrorState(
                        message = s.message,
                        onRetry = { vm.refresh() },
                    )
                is StorageAnalyticsViewModel.UiState.Ready ->
                    PullToRefreshBox(
                        isRefreshing = false,
                        onRefresh = { vm.refresh() },
                        modifier = Modifier.fillMaxSize(),
                    ) {
                        EditorialDashboard(
                            report = s.report,
                            onOpenFolder = onOpenFolder,
                            onOpenCategory = onOpenCategory,
                            onInspectDuplicate = { fileName, fileSize ->
                                vm.inspectDuplicate(fileName, fileSize)
                            },
                        )
                    }
            }
        }
    }

    dupDialog?.let { dlg ->
        DuplicateCleanupDialog(
            state = dlg,
            onSelectKeep = { chatId, msgId -> vm.selectKeepCopy(chatId, msgId) },
            onDeleteDuplicates = { vm.confirmDeleteDuplicates() },
            onDismiss = { vm.dismissDuplicateDialog() },
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun AnalyticsHeader(
    onBack: () -> Unit,
    onRefresh: (() -> Unit)?,
) {
    TopAppBar(
        colors = TopAppBarDefaults.topAppBarColors(
            containerColor = androidx.compose.ui.graphics.Color.Transparent, scrolledContainerColor = com.tgdrive.designsystem.components.TgGlass.elevatedSurfaceColor,
            titleContentColor = MaterialTheme.colorScheme.onSurface,
            navigationIconContentColor = MaterialTheme.colorScheme.onSurface,
        ),
        title = {
            Text(
                text = stringResource(R.string.analytics_title),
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
                    contentDescription = stringResource(R.string.analytics_back),
                )
            }
        },
        actions = {
            if (onRefresh != null) {
                IconButton(
                    onClick = onRefresh,
                    modifier = Modifier.size(48.dp),
                ) {
                    Icon(
                        Icons.Filled.Refresh,
                        contentDescription = stringResource(R.string.analytics_refresh),
                        tint = MaterialTheme.colorScheme.primary,
                    )
                }
            }
        },
    )
}

@Composable
private fun LoadingState() {
    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        CircularProgressIndicator(color = MaterialTheme.colorScheme.primary)
    }
}

@Composable
private fun ErrorState(
    message: String,
    onRetry: () -> Unit,
) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .padding(32.dp),
        contentAlignment = Alignment.Center,
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text(
                text = stringResource(R.string.analytics_error_title),
                style = TgTypography.Display.headlineMedium,
                color = MaterialTheme.colorScheme.error,
            )
            Spacer(Modifier.height(8.dp))
            Text(
                text = message,
                style = TgTypography.Display.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(16.dp))
            Button(
                onClick = onRetry,
                shape = TgShapes.Large,
                modifier = Modifier.heightIn(min = 48.dp),
            ) {
                Text(stringResource(R.string.analytics_retry))
            }
        }
    }
}

@Composable
private fun EditorialDashboard(
    report: StorageAnalytics.Report,
    onOpenFolder: (Long, String) -> Unit,
    onOpenCategory: (FileFilter) -> Unit,
    onInspectDuplicate: (String, Long) -> Unit,
) {
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(vertical = 16.dp),
        verticalArrangement = Arrangement.spacedBy(24.dp),
    ) {

        if (report.totalFiles == 0) {
            item {
                EditorialEmptyState(
                    icon = Icons.Filled.PieChartOutline,
                    title = stringResource(R.string.analytics_empty_title),
                    description = stringResource(R.string.analytics_empty_desc),
                )
            }
            return@LazyColumn
        }

        // ── 1 & 2. Unified Hero Metric + Category Donut Breakdown ──
        item {
            GlassPanel(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp),
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(20.dp),
                ) {
                    Text(
                        text = stringResource(R.string.analytics_total_stored),
                        style = TgTypography.Display.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Spacer(Modifier.height(4.dp))
                    Text(
                        text = "${report.totalFiles} files · ${report.totalStarred} starred · ${report.perFolder.size} folders",
                        style = TgTypography.Display.bodySmall.copy(fontFeatureSettings = "tnum"),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    if (report.perType.isNotEmpty()) {
                        Spacer(Modifier.height(18.dp))
                        Box(modifier = Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                            DonutRing(segments = report.perType, totalBytes = report.totalBytes)
                        }
                        Spacer(Modifier.height(20.dp))
                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            for (t in report.perType) {
                                val targetFilter = when (t.bucket) {
                                    StorageAnalytics.FileBucket.IMAGES -> FileFilter.IMAGES
                                    StorageAnalytics.FileBucket.VIDEOS -> FileFilter.VIDEOS
                                    StorageAnalytics.FileBucket.AUDIO -> FileFilter.AUDIO
                                    StorageAnalytics.FileBucket.PDF, StorageAnalytics.FileBucket.DOCUMENTS -> FileFilter.DOCUMENTS
                                    StorageAnalytics.FileBucket.ARCHIVES -> FileFilter.ARCHIVES
                                    StorageAnalytics.FileBucket.OTHER -> FileFilter.ALL
                                }
                                val pct = if (report.totalBytes > 0L) {
                                    ((t.totalBytes * 100L) / report.totalBytes).toInt()
                                } else {
                                    0
                                }
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .heightIn(min = 48.dp)
                                        .clip(TgShapes.Large)
                                        .clickable { onOpenCategory(targetFilter) }
                                        .padding(horizontal = 6.dp, vertical = 6.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                ) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                                        modifier = Modifier.weight(1f),
                                    ) {
                                        Box(
                                            modifier = Modifier
                                                .size(10.dp)
                                                .clip(CircleShape)
                                                .background(t.bucket.tint()),
                                        )
                                        Text(
                                            text = t.label,
                                            style = TgTypography.Display.bodyMedium,
                                            color = MaterialTheme.colorScheme.onBackground,
                                            fontWeight = FontWeight.Medium,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                    }
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                                    ) {
                                        Text(
                                            text = "$pct% · " + stringResource(
                                                R.string.analytics_files_bytes,
                                                t.fileCount,
                                                t.totalBytes.toHumanSize(),
                                            ),
                                            style = TgTypography.Tabular,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            maxLines = 1,
                                        )
                                        Icon(
                                            Icons.Filled.ChevronRight,
                                            contentDescription = null,
                                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                            modifier = Modifier.size(16.dp),
                                        )
                                    }
                                }
                            }
                        }
                    } else {
                        Spacer(Modifier.height(10.dp))
                        Text(
                            text = report.totalBytes.toHumanSize(),
                            style = TgTypography.Display.displayLarge.copy(
                                fontSize = 40.sp,
                                lineHeight = 44.sp,
                                fontWeight = FontWeight.Black,
                                fontFeatureSettings = "tnum",
                            ),
                            color = MaterialTheme.colorScheme.onBackground,
                        )
                    }
                }
            }
        }

        // ── 3. Per-Folder Pager with Peek & Indicator Dots ──
        if (report.perFolder.isNotEmpty()) {
            item {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text(
                        text = stringResource(R.string.analytics_by_folder),
                        style = TgTypography.Display.headlineMedium,
                        color = MaterialTheme.colorScheme.onBackground,
                        modifier = Modifier.padding(horizontal = 24.dp),
                    )

                    val pagerState = rememberPagerState(pageCount = { report.perFolder.size })
                    HorizontalPager(
                        state = pagerState,
                        contentPadding = PaddingValues(horizontal = 24.dp),
                        pageSpacing = 12.dp,
                    ) { page ->
                        val stat = report.perFolder[page]
                        FolderPagerCard(
                            stat = stat,
                            onClick = { onOpenFolder(stat.chatId, stat.label) },
                        )
                    }

                    if (report.perFolder.size > 1) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.Center,
                        ) {
                            val maxDots = report.perFolder.size.coerceAtMost(10)
                            for (i in 0 until maxDots) {
                                val selected = i == pagerState.currentPage.coerceAtMost(maxDots - 1)
                                Box(
                                    modifier = Modifier
                                        .padding(horizontal = 3.dp)
                                        .size(width = if (selected) 16.dp else 6.dp, height = 6.dp)
                                        .clip(CircleShape)
                                        .background(
                                            if (selected) {
                                                MaterialTheme.colorScheme.primary
                                            } else {
                                                MaterialTheme.colorScheme.outlineVariant
                                            },
                                        ),
                                )
                            }
                        }
                    }
                }
            }
        }

        // ── 4. Deduplication Callout ──
        item {
            Box(modifier = Modifier.padding(horizontal = 24.dp)) {
                DedupCallout(
                    dedup = report.dedup,
                    onInspectDuplicate = onInspectDuplicate,
                )
            }
        }

        // ── 5. Backup Coverage Callout ──
        item {
            Box(modifier = Modifier.padding(horizontal = 24.dp)) {
                BackupCoverageCallout(report.backup)
            }
        }

        item { Spacer(Modifier.height(16.dp)) }
    }
}

@Composable
private fun DonutRing(
    segments: List<StorageAnalytics.TypeStat>,
    totalBytes: Long,
) {
    val active = segments.filter { it.totalBytes > 0 }
    val sweepFractions = if (totalBytes > 0L) {
        active.map { it.totalBytes.toFloat() / totalBytes.toFloat() }
    } else {
        emptyList()
    }
    val segmentColors = active.map { it.bucket.tint() }
    val trackColor = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.28f)
    val donutDesc = stringResource(R.string.analytics_donut_desc)

    Box(
        modifier = Modifier
            .size(188.dp)
            .semantics { contentDescription = donutDesc },
        contentAlignment = Alignment.Center,
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val stroke = Stroke(width = 22.dp.toPx(), cap = StrokeCap.Round)
            val diameter = minOf(size.width, size.height) - stroke.width
            val topLeft = Offset((size.width - diameter) / 2f, (size.height - diameter) / 2f)
            val arcSize = Size(diameter, diameter)

            drawArc(
                color = trackColor,
                startAngle = 0f,
                sweepAngle = 360f,
                useCenter = false,
                topLeft = topLeft,
                size = arcSize,
                style = stroke,
            )

            val gapDeg = if (active.size > 1) 8f else 0f
            var start = -90f
            for (i in active.indices) {
                val fullSweep = sweepFractions[i] * 360f
                val drawSweep = (fullSweep - gapDeg).coerceAtLeast(2f)
                drawArc(
                    color = segmentColors[i],
                    startAngle = start + gapDeg / 2f,
                    sweepAngle = drawSweep,
                    useCenter = false,
                    topLeft = topLeft,
                    size = arcSize,
                    style = stroke,
                )
                start += fullSweep
            }
        }
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text(
                text = totalBytes.toHumanSize(),
                style = TgTypography.Display.headlineMedium.copy(
                    fontWeight = FontWeight.Black,
                    fontFeatureSettings = "tnum",
                ),
                color = MaterialTheme.colorScheme.onBackground,
                maxLines = 1,
            )
            Text(
                text = "stored",
                style = TgTypography.Caption,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
            )
        }
    }
}

@Composable
private fun FolderPagerCard(
    stat: StorageAnalytics.FolderStat,
    onClick: () -> Unit,
) {
    val tint = if (stat.isSavedMessages) {
        MaterialTheme.colorScheme.tertiary
    } else {
        MaterialTheme.colorScheme.primary
    }
    Surface(
        shape = TgShapes.XLarge,
        color = TgGlass.surfaceColor,
        border = BorderStroke(1.dp, TgGlass.borderBrush),
        modifier = Modifier
            .fillMaxWidth()
            .clip(TgShapes.XLarge)
            .clickable(onClick = onClick),
    ) {
        Column(modifier = Modifier.padding(20.dp)) {
            Text(
                text = stat.label,
                style = TgTypography.Display.headlineMedium,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(Modifier.height(10.dp))
            Text(
                text = stat.totalBytes.toHumanSize(),
                style = TgTypography.Display.headlineLarge.copy(
                    fontSize = 32.sp,
                    fontWeight = FontWeight.Black,
                    fontFeatureSettings = "tnum",
                ),
                color = tint,
            )
            Spacer(Modifier.height(6.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    text = "${stat.fileCount} files",
                    style = TgTypography.Tabular,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                if (stat.lastActivityMs > 0L) {
                    Text(
                        text = stat.lastActivityMs.toLocalShort(),
                        style = TgTypography.Tabular,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
    }
}

@Composable
private fun DedupCallout(
    dedup: StorageAnalytics.DedupStat,
    onInspectDuplicate: (String, Long) -> Unit,
) {
    if (dedup.duplicateGroups == 0) {
        EditorialCalloutCard(
            title = stringResource(R.string.analytics_dedup_none_title),
            accent = MaterialTheme.colorScheme.tertiary,
            icon = {
                Icon(
                    Icons.Filled.CheckCircle,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.tertiary,
                )
            },
        ) {
            Text(
                text = stringResource(R.string.analytics_dedup_title),
                style = TgTypography.Display.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        return
    }

    EditorialCalloutCard(
        title = stringResource(R.string.analytics_dedup_title),
        accent = MaterialTheme.colorScheme.primary,
        icon = {
            Icon(
                Icons.Filled.ContentCopy,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
            )
        },
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                text = dedup.wastedBytes.toHumanSize(),
                style = TgTypography.Display.headlineMedium.copy(
                    fontSize = 28.sp,
                    fontWeight = FontWeight.Black,
                    fontFeatureSettings = "tnum",
                ),
                color = MaterialTheme.colorScheme.onSurface,
            )
            Text(
                text = stringResource(R.string.analytics_dedup_summary, dedup.duplicateGroups, dedup.duplicateCopies),
                style = TgTypography.Display.bodyMedium.copy(fontFeatureSettings = "tnum"),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            if (dedup.topOffenders.isNotEmpty()) {
                Spacer(Modifier.height(4.dp))
                Text(
                    text = stringResource(R.string.analytics_dedup_top_offenders),
                    style = TgTypography.Display.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Text(
                    text = stringResource(R.string.analytics_dedup_cleanup_hint),
                    style = TgTypography.Caption,
                    color = MaterialTheme.colorScheme.primary,
                )
                for (o in dedup.topOffenders.take(5)) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 48.dp)
                            .clip(TgShapes.Large)
                            .clickable { onInspectDuplicate(o.fileName, o.fileSize) }
                            .padding(vertical = 4.dp, horizontal = 6.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = "${o.fileName} (×${o.copies})",
                            style = TgTypography.Display.bodyMedium.copy(fontFeatureSettings = "tnum"),
                            color = MaterialTheme.colorScheme.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f).padding(end = 8.dp),
                        )
                        Text(
                            text = o.wastedBytes.toHumanSize(),
                            style = TgTypography.Mono,
                            color = MaterialTheme.colorScheme.primary,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun DuplicateCleanupDialog(
    state: StorageAnalyticsViewModel.DuplicateCleanupState,
    onSelectKeep: (Long, Long) -> Unit,
    onDeleteDuplicates: () -> Unit,
    onDismiss: () -> Unit,
) {
    val deleteCount = (state.copies.size - 1).coerceAtLeast(0)
    AlertDialog(
        onDismissRequest = { if (!state.deleting) onDismiss() },
        shape = TgShapes.XXLarge,
        containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
        title = { Text(stringResource(R.string.analytics_dedup_dialog_title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = "${state.fileName} (${state.fileSize.toHumanSize()})",
                    style = TgTypography.Display.bodyMedium.copy(fontFeatureSettings = "tnum"),
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                for (copy in state.copies) {
                    val selected =
                        copy.entity.chatId == state.keepChatId &&
                            copy.entity.messageId == state.keepMessageId
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 48.dp)
                            .clip(TgShapes.Large)
                            .selectable(
                                selected = selected,
                                enabled = !state.deleting,
                                role = Role.RadioButton,
                                onClick = { onSelectKeep(copy.entity.chatId, copy.entity.messageId) },
                            )
                            .padding(horizontal = 4.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        RadioButton(
                            selected = selected,
                            enabled = !state.deleting,
                            onClick = null,
                        )
                        Column(modifier = Modifier.weight(1f).padding(start = 10.dp)) {
                            Text(
                                text = copy.folderName,
                                fontWeight = FontWeight.Medium,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text(
                                text = copy.entity.date.toLocalShort(),
                                style = TgTypography.Tabular,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        if (selected) {
                            Text(
                                text = stringResource(R.string.analytics_dedup_dialog_keep),
                                style = TgTypography.Caption,
                                color = MaterialTheme.colorScheme.tertiary,
                                fontWeight = FontWeight.SemiBold,
                            )
                        }
                    }
                }
            }
        },
        dismissButton = {
            TextButton(
                enabled = !state.deleting,
                onClick = onDismiss,
                modifier = Modifier.heightIn(min = 48.dp),
            ) {
                Text(stringResource(R.string.analytics_dedup_cancel))
            }
        },
        confirmButton = {
            Button(
                enabled = !state.deleting && deleteCount > 0,
                colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error),
                onClick = onDeleteDuplicates,
                shape = TgShapes.Large,
                modifier = Modifier.heightIn(min = 48.dp),
            ) {
                Text(stringResource(R.string.analytics_dedup_dialog_delete_n, deleteCount))
            }
        },
    )
}

@Composable
private fun BackupCoverageCallout(backup: StorageAnalytics.BackupStat) {
    EditorialCalloutCard(
        title = stringResource(R.string.analytics_backup_title),
        accent = MaterialTheme.colorScheme.tertiary,
        icon = {
            Icon(
                Icons.Filled.CloudDone,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.tertiary,
            )
        },
    ) {
        val lastSyncSuffix = if (backup.lastSyncMs > 0L) {
            stringResource(R.string.analytics_backup_last_sync, backup.lastSyncMs.toLocalShort())
        } else {
            ""
        }
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(
                text = backup.syncedBytes.toHumanSize(),
                style = TgTypography.Display.headlineMedium.copy(
                    fontSize = 28.sp,
                    fontWeight = FontWeight.Black,
                    fontFeatureSettings = "tnum",
                ),
                color = MaterialTheme.colorScheme.onSurface,
            )
            Text(
                text = stringResource(R.string.analytics_backup_summary, backup.syncedFiles) + lastSyncSuffix,
                style = TgTypography.Display.bodyMedium.copy(fontFeatureSettings = "tnum"),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun EditorialCalloutCard(
    title: String,
    accent: Color,
    icon: (@Composable () -> Unit)? = null,
    content: @Composable () -> Unit,
) {
    Surface(
        shape = TgShapes.XLarge,
        color = TgGlass.surfaceColor,
        border = BorderStroke(1.dp, accent.copy(alpha = 0.38f)),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                if (icon != null) icon()
                Text(
                    text = title,
                    style = TgTypography.Display.labelLarge,
                    color = accent,
                    fontWeight = FontWeight.Bold,
                )
            }
            content()
        }
    }
}

@Composable
private fun StorageAnalytics.FileBucket.tint(): Color =
    when (this) {
        StorageAnalytics.FileBucket.IMAGES -> Color(0xFF38BDF8)
        StorageAnalytics.FileBucket.VIDEOS -> Color(0xFF8B5CF6)
        StorageAnalytics.FileBucket.AUDIO -> Color(0xFFF59E0B)
        StorageAnalytics.FileBucket.PDF -> Color(0xFFF87171)
        StorageAnalytics.FileBucket.DOCUMENTS -> Color(0xFFEC4899)
        StorageAnalytics.FileBucket.ARCHIVES -> Color(0xFF14B8A6)
        StorageAnalytics.FileBucket.OTHER -> Color(0xFF94A3B8)
    }
