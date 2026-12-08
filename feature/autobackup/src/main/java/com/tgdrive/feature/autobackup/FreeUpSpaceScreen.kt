package com.tgdrive.feature.autobackup

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.CleaningServices
import androidx.compose.material.icons.filled.Fingerprint
import androidx.compose.material.icons.filled.InsertDriveFile
import androidx.compose.material.icons.filled.Verified
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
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
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil.compose.AsyncImage
import com.tgdrive.core.common.toHumanSize
import com.tgdrive.core.common.toLocalShort
import com.tgdrive.designsystem.editorial.EditorialEmptyState
import com.tgdrive.designsystem.editorial.EditorialSwitchRow
import com.tgdrive.designsystem.editorial.SuccessCallout
import com.tgdrive.designsystem.theme.TgShapes
import com.tgdrive.designsystem.theme.TgTypography

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun FreeUpSpaceScreen(
    onBack: () -> Unit,
    vm: FreeUpSpaceViewModel = hiltViewModel(),
) {
    val state by vm.state.collectAsStateWithLifecycle()
    var showConfirmDialog by remember { mutableStateOf(false) }

    val selectedItems = remember(state.items, state.selectedIds) {
        state.items.filter { it.id in state.selectedIds }
    }
    val selectedBytes = remember(selectedItems) {
        selectedItems.sumOf { it.size.coerceAtLeast(0L) }
    }
    val allSelected = state.items.isNotEmpty() && state.selectedIds.size == state.items.size

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        text = stringResource(R.string.free_up_space_title),
                        fontWeight = FontWeight.SemiBold,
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
                actions = {
                    if (state.items.isNotEmpty()) {
                        TextButton(
                            onClick = vm::toggleSelectAll,
                            modifier = Modifier.heightIn(min = 48.dp),
                        ) {
                            Text(
                                stringResource(
                                    if (allSelected) {
                                        R.string.free_up_space_deselect_all
                                    } else {
                                        R.string.free_up_space_select_all
                                    },
                                ),
                            )
                        }
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.surface,
                    titleContentColor = MaterialTheme.colorScheme.onSurface,
                    navigationIconContentColor = MaterialTheme.colorScheme.onSurface,
                ),
            )
        },
        bottomBar = {
            if (state.items.isNotEmpty()) {
                Surface(color = MaterialTheme.colorScheme.surfaceContainerHigh) {
                    Column {
                        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .navigationBarsPadding()
                                .padding(horizontal = 20.dp, vertical = 14.dp),
                        ) {
                            Button(
                                onClick = { showConfirmDialog = true },
                                enabled = selectedItems.isNotEmpty() && !state.cleaning,
                                shape = TgShapes.Large,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .heightIn(min = 50.dp),
                            ) {
                                Text(
                                    text = stringResource(
                                        R.string.free_up_space_action,
                                        selectedBytes.toHumanSize(),
                                    ),
                                    style = TgTypography.Display.labelLarge.copy(
                                        fontFeatureSettings = "tnum",
                                        fontWeight = FontWeight.Bold,
                                    ),
                                )
                            }
                        }
                    }
                }
            }
        },
    ) { padding ->
        when {
            state.scanning -> {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(padding),
                    contentAlignment = Alignment.Center,
                ) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        CircularProgressIndicator(color = MaterialTheme.colorScheme.primary)
                        Text(
                            text = stringResource(R.string.free_up_space_scanning),
                            style = TgTypography.Display.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
            state.allItems.isEmpty() -> {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(padding),
                    contentAlignment = Alignment.Center,
                ) {
                    EditorialEmptyState(
                        icon = Icons.Filled.CleaningServices,
                        title = stringResource(R.string.free_up_space_none_title),
                        description = stringResource(R.string.free_up_space_none_desc),
                    )
                }
            }
            else -> {
                val chipColors = FilterChipDefaults.filterChipColors(
                    selectedContainerColor = MaterialTheme.colorScheme.primaryContainer,
                    selectedLabelColor = MaterialTheme.colorScheme.onPrimaryContainer,
                    containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                    labelColor = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                val totalBytes = remember(state.items) { state.items.sumOf { it.size.coerceAtLeast(0L) } }
                LazyColumn(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(padding)
                        .background(MaterialTheme.colorScheme.background),
                    contentPadding = PaddingValues(16.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    if (state.cleaning) {
                        item(key = "cleaning_progress") {
                            LinearProgressIndicator(
                                strokeCap = StrokeCap.Round,
                                modifier = Modifier.fillMaxWidth(),
                                color = MaterialTheme.colorScheme.primary,
                            )
                        }
                    }
                    if (state.freedCount > 0) {
                        item(key = "freed_callout") {
                            SuccessCallout(
                                message = stringResource(
                                    R.string.free_up_space_done,
                                    state.freedBytes.toHumanSize(),
                                    state.freedCount,
                                ),
                            )
                        }
                    }
                    if (state.skippedModifiedCount > 0) {
                        item(key = "skipped_modified") {
                            Text(
                                text = stringResource(R.string.free_up_space_skipped_modified, state.skippedModifiedCount),
                                style = TgTypography.Tabular,
                                color = MaterialTheme.colorScheme.error,
                            )
                        }
                    }
                    state.error?.let { err ->
                        item(key = "error_banner") {
                            Text(
                                text = err,
                                style = TgTypography.Display.bodySmall,
                                color = MaterialTheme.colorScheme.error,
                            )
                        }
                    }

                    item(key = "filters_and_verify") {
                        Column(
                            modifier = Modifier.fillMaxWidth(),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .horizontalScroll(rememberScrollState()),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                listOf(
                                    FreeUpAgeFilter.ALL to R.string.free_up_filter_all_ages,
                                    FreeUpAgeFilter.OLDER_7_DAYS to R.string.free_up_filter_7d,
                                    FreeUpAgeFilter.OLDER_30_DAYS to R.string.free_up_filter_30d,
                                ).forEach { (age, labelRes) ->
                                    val selected = state.ageFilter == age
                                    FilterChip(
                                        selected = selected,
                                        onClick = { vm.setAgeFilter(age) },
                                        label = { Text(stringResource(labelRes)) },
                                        shape = TgShapes.Pill,
                                        colors = chipColors,
                                        border = if (selected) null else {
                                            FilterChipDefaults.filterChipBorder(
                                                enabled = true,
                                                selected = false,
                                                borderColor = MaterialTheme.colorScheme.outlineVariant,
                                            )
                                        },
                                        modifier = Modifier.heightIn(min = 48.dp),
                                    )
                                }
                            }
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .horizontalScroll(rememberScrollState()),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                listOf(
                                    FreeUpMediaFilter.ALL to R.string.free_up_media_all,
                                    FreeUpMediaFilter.PHOTOS to R.string.free_up_media_photos,
                                    FreeUpMediaFilter.VIDEOS to R.string.free_up_media_videos,
                                    FreeUpMediaFilter.OTHER to R.string.free_up_media_other,
                                ).forEach { (mediaType, labelRes) ->
                                    val selected = state.mediaFilter == mediaType
                                    FilterChip(
                                        selected = selected,
                                        onClick = { vm.setMediaFilter(mediaType) },
                                        label = { Text(stringResource(labelRes)) },
                                        shape = TgShapes.Pill,
                                        colors = chipColors,
                                        border = if (selected) null else {
                                            FilterChipDefaults.filterChipBorder(
                                                enabled = true,
                                                selected = false,
                                                borderColor = MaterialTheme.colorScheme.outlineVariant,
                                            )
                                        },
                                        modifier = Modifier.heightIn(min = 48.dp),
                                    )
                                }
                            }
                            EditorialSwitchRow(
                                icon = Icons.Filled.Fingerprint,
                                iconTint = MaterialTheme.colorScheme.tertiary,
                                title = stringResource(R.string.free_up_verify_sha_title),
                                description = stringResource(R.string.free_up_verify_sha_desc),
                                checked = state.verifyShaBeforeDelete,
                                onChange = vm::setVerifyShaBeforeDelete,
                            )
                        }
                    }

                    if (state.items.isEmpty()) {
                        item(key = "filtered_empty") {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(vertical = 24.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(12.dp),
                            ) {
                                EditorialEmptyState(
                                    icon = Icons.Filled.CleaningServices,
                                    title = stringResource(R.string.free_up_filtered_empty_title),
                                    description = stringResource(R.string.free_up_filtered_empty_desc),
                                )
                                OutlinedButton(
                                    onClick = {
                                        vm.setAgeFilter(FreeUpAgeFilter.ALL)
                                        vm.setMediaFilter(FreeUpMediaFilter.ALL)
                                    },
                                    shape = TgShapes.Large,
                                    modifier = Modifier.heightIn(min = 48.dp),
                                ) {
                                    Text(stringResource(R.string.free_up_clear_filters))
                                }
                            }
                        }
                    } else {
                        item(key = "summary_header") {
                            Surface(
                                shape = TgShapes.XLarge,
                                color = MaterialTheme.colorScheme.surfaceContainer,
                                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Column(modifier = Modifier.padding(14.dp)) {
                                    Text(
                                        text = stringResource(R.string.free_up_space_subtitle),
                                        style = TgTypography.Display.bodyMedium,
                                        color = MaterialTheme.colorScheme.onSurface,
                                        fontWeight = FontWeight.SemiBold,
                                    )
                                    Spacer(Modifier.height(4.dp))
                                    Text(
                                        text = stringResource(
                                            R.string.free_up_space_summary,
                                            state.items.size,
                                            totalBytes.toHumanSize(),
                                        ),
                                        style = TgTypography.Mono,
                                        color = MaterialTheme.colorScheme.primary,
                                    )
                                }
                            }
                        }

                        items(state.items, key = { it.id }) { item ->
                            val checked = item.id in state.selectedIds
                            Surface(
                                shape = TgShapes.XLarge,
                                color = if (checked) {
                                    MaterialTheme.colorScheme.primaryContainer
                                } else {
                                    MaterialTheme.colorScheme.surfaceContainer
                                },
                                border = BorderStroke(
                                    width = if (checked) 1.5.dp else 1.dp,
                                    color = if (checked) {
                                        MaterialTheme.colorScheme.primary
                                    } else {
                                        MaterialTheme.colorScheme.outlineVariant
                                    },
                                ),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(TgShapes.XLarge)
                                    .toggleable(
                                        value = checked,
                                        role = Role.Checkbox,
                                        onValueChange = { vm.toggleSelect(item.id) },
                                    ),
                            ) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 12.dp, vertical = 12.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Checkbox(
                                        checked = checked,
                                        onCheckedChange = null,
                                    )
                                    Spacer(Modifier.size(8.dp))
                                    Box(
                                        modifier = Modifier
                                            .size(44.dp)
                                            .clip(TgShapes.Large)
                                            .background(MaterialTheme.colorScheme.surfaceContainerHigh),
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        if (!item.thumbnailUri.isNullOrBlank()) {
                                            AsyncImage(
                                                model = item.thumbnailUri,
                                                contentDescription = item.displayName,
                                                contentScale = ContentScale.Crop,
                                                modifier = Modifier.fillMaxSize(),
                                            )
                                        } else {
                                            Icon(
                                                Icons.Filled.InsertDriveFile,
                                                contentDescription = null,
                                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                                modifier = Modifier.size(20.dp),
                                            )
                                        }
                                    }
                                    Column(
                                        modifier = Modifier
                                            .weight(1f)
                                            .padding(horizontal = 10.dp),
                                    ) {
                                        Text(
                                            text = item.displayName,
                                            style = TgTypography.Display.bodyMedium,
                                            color = MaterialTheme.colorScheme.onSurface,
                                            fontWeight = FontWeight.SemiBold,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                        Text(
                                            text = "${item.size.toHumanSize()} · ${item.syncedAt.toLocalShort()}",
                                            style = TgTypography.Mono,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                        if (item.verifiedInCloud) {
                                            Row(
                                                verticalAlignment = Alignment.CenterVertically,
                                                horizontalArrangement = Arrangement.spacedBy(4.dp),
                                            ) {
                                                Icon(
                                                    Icons.Filled.Verified,
                                                    contentDescription = null,
                                                    tint = MaterialTheme.colorScheme.tertiary,
                                                    modifier = Modifier.size(12.dp),
                                                )
                                                Text(
                                                    text = stringResource(R.string.free_up_verified_cloud),
                                                    style = TgTypography.Caption,
                                                    color = MaterialTheme.colorScheme.tertiary,
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    if (showConfirmDialog) {
        AlertDialog(
            onDismissRequest = { showConfirmDialog = false },
            shape = TgShapes.XXLarge,
            containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
            title = {
                Text(
                    stringResource(R.string.free_up_space_confirm_title),
                    color = MaterialTheme.colorScheme.onSurface,
                )
            },
            text = {
                Text(
                    stringResource(
                        R.string.free_up_space_confirm_msg,
                        selectedItems.size,
                        selectedBytes.toHumanSize(),
                    ),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        showConfirmDialog = false
                        vm.deleteSelected()
                    },
                    modifier = Modifier.heightIn(min = 48.dp),
                ) {
                    Text(
                        stringResource(R.string.free_up_space_action, selectedBytes.toHumanSize()),
                        color = MaterialTheme.colorScheme.error,
                        fontWeight = FontWeight.Bold,
                    )
                }
            },
            dismissButton = {
                TextButton(
                    onClick = { showConfirmDialog = false },
                    modifier = Modifier.heightIn(min = 48.dp),
                ) {
                    Text(stringResource(R.string.action_cancel))
                }
            },
        )
    }
}
