package com.tgdrive.feature.browser

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Face
import androidx.compose.material.icons.filled.Merge
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Pets
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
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
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import com.tgdrive.core.db.entity.FileCacheEntity
import com.tgdrive.designsystem.components.MidnightGradientButton
import com.tgdrive.designsystem.components.TgGlass
import com.tgdrive.designsystem.editorial.EditorialEmptyState
import com.tgdrive.designsystem.theme.TgShapes
import com.tgdrive.designsystem.theme.TgTypography
import java.io.File

data class PeopleClusterUi(
    val clusterId: String,
    val displayName: String,
    val isPet: Boolean,
    val photoCount: Int,
    val mediaItems: List<FileCacheEntity>,
    val coverItem: FileCacheEntity? = mediaItems.firstOrNull(),
)

/**
 * People & Pets grid showing clustered faces and pet tags with tap-to-filter,
 * long-press multi-select merge, and inline cluster rename.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun PeoplePetsGridView(
    clusters: List<PeopleClusterUi>,
    scanningFaces: Boolean = false,
    onOpenCluster: (PeopleClusterUi) -> Unit,
    onRenameCluster: (clusterId: String, newName: String) -> Unit,
    onMergeClusters: (sourceId: String, targetId: String, targetName: String) -> Unit,
    onScanFacesNow: () -> Unit,
) {
    var renameTarget by remember { mutableStateOf<PeopleClusterUi?>(null) }
    var mergeSourceId by remember { mutableStateOf<String?>(null) }
    var mergeConfirmPair by remember { mutableStateOf<Pair<PeopleClusterUi, PeopleClusterUi>?>(null) }

    Column(modifier = Modifier.fillMaxSize()) {
        Surface(
            modifier = Modifier.fillMaxWidth(),
            color = TgGlass.surfaceColor.copy(alpha = 0.72f),
        ) {
            Column(modifier = Modifier.fillMaxWidth()) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 4.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = if (mergeSourceId == null) {
                            stringResource(R.string.people_header_count, clusters.size)
                        } else {
                            stringResource(R.string.people_merge_hint)
                        },
                        style = TgTypography.Display.labelLarge.copy(fontFeatureSettings = "tnum"),
                        color = if (mergeSourceId != null) {
                            MaterialTheme.colorScheme.primary
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        },
                        modifier = Modifier.weight(1f),
                    )
                    if (mergeSourceId != null) {
                        TextButton(
                            onClick = { mergeSourceId = null },
                            modifier = Modifier.heightIn(min = 48.dp),
                        ) {
                            Text(stringResource(R.string.people_cancel_merge))
                        }
                    } else {
                        TextButton(
                            onClick = onScanFacesNow,
                            enabled = !scanningFaces,
                            modifier = Modifier.heightIn(min = 48.dp),
                        ) {
                            if (scanningFaces) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(14.dp),
                                    strokeWidth = 2.dp,
                                )
                                Spacer(Modifier.width(6.dp))
                                Text(stringResource(R.string.people_scanning_faces))
                            } else {
                                Text(stringResource(R.string.people_scan_faces))
                            }
                        }
                    }
                }
                HorizontalDivider(
                    thickness = 1.dp,
                    color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f),
                )
            }
        }

        if (clusters.isEmpty()) {
            Box(
                modifier = Modifier.fillMaxSize(),
                contentAlignment = Alignment.Center,
            ) {
                EditorialEmptyState(
                    icon = Icons.Filled.Face,
                    title = stringResource(R.string.people_empty_title),
                    description = stringResource(R.string.people_empty_desc),
                )
            }
        } else {
            LazyVerticalGrid(
                columns = GridCells.Fixed(3),
                contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp),
                modifier = Modifier.fillMaxSize(),
            ) {
                items(clusters, key = { it.clusterId }) { cluster ->
                    val isMergeSource = mergeSourceId == cluster.clusterId
                    val tf = remember(cluster.coverItem?.thumbnailPath) {
                        cluster.coverItem?.thumbnailPath?.let(::File)?.takeIf { it.isFile && it.length() > 0L }
                    }
                    var menuOpen by remember(cluster.clusterId) { mutableStateOf(false) }
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(TgShapes.Large)
                            .combinedClickable(
                                onClick = {
                                    val srcId = mergeSourceId
                                    val srcCluster = srcId?.let { id -> clusters.firstOrNull { it.clusterId == id } }
                                    if (srcCluster != null && srcCluster.clusterId != cluster.clusterId) {
                                        mergeConfirmPair = srcCluster to cluster
                                    } else {
                                        onOpenCluster(cluster)
                                    }
                                },
                                onLongClick = { mergeSourceId = cluster.clusterId },
                            )
                            .padding(4.dp),
                    ) {
                        Box(
                            modifier = Modifier.fillMaxWidth(),
                            contentAlignment = Alignment.Center,
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(92.dp)
                                    .clip(CircleShape)
                                    .then(
                                        if (isMergeSource) {
                                            Modifier.border(2.5.dp, TgGlass.primaryGradientBrush, CircleShape)
                                        } else {
                                            Modifier.border(1.5.dp, TgGlass.borderBrush, CircleShape)
                                        },
                                    )
                                    .background(TgGlass.surfaceColor),
                                contentAlignment = Alignment.Center,
                            ) {
                                if (tf != null) {
                                    AsyncImage(
                                        model = tf,
                                        contentDescription = cluster.displayName,
                                        contentScale = ContentScale.Crop,
                                        modifier = Modifier.fillMaxSize(),
                                    )
                                } else {
                                    Icon(
                                        imageVector = if (cluster.isPet) Icons.Filled.Pets else Icons.Filled.Face,
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.primary,
                                        modifier = Modifier.size(34.dp),
                                    )
                                }
                                if (isMergeSource) {
                                    Icon(
                                        Icons.Filled.CheckCircle,
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.primary,
                                        modifier = Modifier
                                            .align(Alignment.BottomEnd)
                                            .padding(4.dp)
                                            .size(20.dp),
                                    )
                                }
                            }
                            Box(modifier = Modifier.align(Alignment.TopEnd)) {
                                IconButton(
                                    onClick = { menuOpen = true },
                                    modifier = Modifier.size(48.dp),
                                ) {
                                    Surface(
                                        shape = CircleShape,
                                        color = TgGlass.elevatedSurfaceColor,
                                        border = BorderStroke(1.dp, TgGlass.borderBrush),
                                        modifier = Modifier.size(28.dp),
                                    ) {
                                        Box(contentAlignment = Alignment.Center) {
                                            Icon(
                                                Icons.Filled.MoreVert,
                                                contentDescription = stringResource(R.string.browser_action_more),
                                                tint = MaterialTheme.colorScheme.onSurface,
                                                modifier = Modifier.size(16.dp),
                                            )
                                        }
                                    }
                                }
                                DropdownMenu(
                                    expanded = menuOpen,
                                    onDismissRequest = { menuOpen = false },
                                    containerColor = TgGlass.elevatedSurfaceColor,
                                ) {
                                    DropdownMenuItem(
                                        text = { Text(stringResource(R.string.people_action_rename)) },
                                        leadingIcon = { Icon(Icons.Filled.Edit, contentDescription = null) },
                                        onClick = {
                                            menuOpen = false
                                            renameTarget = cluster
                                        },
                                    )
                                    DropdownMenuItem(
                                        text = { Text(stringResource(R.string.people_action_merge)) },
                                        leadingIcon = { Icon(Icons.Filled.Merge, contentDescription = null) },
                                        onClick = {
                                            menuOpen = false
                                            mergeSourceId = cluster.clusterId
                                        },
                                    )
                                }
                            }
                        }
                        Spacer(Modifier.height(6.dp))
                        Text(
                            text = cluster.displayName,
                            style = TgTypography.Display.labelMedium,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            textAlign = TextAlign.Center,
                            modifier = Modifier.fillMaxWidth(),
                        )
                        Text(
                            text = stringResource(R.string.people_photo_count, cluster.photoCount),
                            style = TgTypography.Tabular,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            textAlign = TextAlign.Center,
                        )
                    }
                }
            }
        }
    }

    renameTarget?.let { target ->
        var draft by remember(target.clusterId) { mutableStateOf(target.displayName) }
        AlertDialog(
            onDismissRequest = { renameTarget = null },
            shape = TgShapes.XXLarge,
            containerColor = TgGlass.sheetContainerColor,
            title = { Text(stringResource(R.string.people_rename_title)) },
            text = {
                OutlinedTextField(
                    value = draft,
                    onValueChange = { draft = it },
                    placeholder = { Text(stringResource(R.string.people_rename_placeholder)) },
                    singleLine = true,
                    shape = TgShapes.Large,
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                    keyboardActions = KeyboardActions(
                        onDone = {
                            if (draft.trim().isNotEmpty()) {
                                onRenameCluster(target.clusterId, draft.trim())
                                renameTarget = null
                            }
                        },
                    ),
                    modifier = Modifier.fillMaxWidth(),
                )
            },
            confirmButton = {
                MidnightGradientButton(
                    text = stringResource(R.string.people_save),
                    enabled = draft.trim().isNotEmpty(),
                    onClick = {
                        onRenameCluster(target.clusterId, draft.trim())
                        renameTarget = null
                    },
                )
            },
            dismissButton = {
                TextButton(
                    onClick = { renameTarget = null },
                    modifier = Modifier.heightIn(min = 48.dp),
                ) {
                    Text(stringResource(R.string.people_cancel))
                }
            },
        )
    }

    mergeConfirmPair?.let { (source, target) ->
        AlertDialog(
            onDismissRequest = { mergeConfirmPair = null },
            shape = TgShapes.XXLarge,
            containerColor = TgGlass.sheetContainerColor,
            title = {
                Text(
                    stringResource(
                        R.string.people_merge_confirm_title,
                        source.displayName,
                        target.displayName,
                    ),
                )
            },
            text = {
                Text(
                    stringResource(
                        R.string.people_merge_confirm_body,
                        source.photoCount,
                        source.displayName,
                        target.displayName,
                    ),
                )
            },
            confirmButton = {
                MidnightGradientButton(
                    text = stringResource(R.string.people_action_merge),
                    onClick = {
                        onMergeClusters(source.clusterId, target.clusterId, target.displayName)
                        mergeSourceId = null
                        mergeConfirmPair = null
                    },
                )
            },
            dismissButton = {
                TextButton(
                    onClick = { mergeConfirmPair = null },
                    modifier = Modifier.heightIn(min = 48.dp),
                ) {
                    Text(stringResource(R.string.people_cancel))
                }
            },
        )
    }
}
