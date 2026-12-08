package com.tgdrive.feature.browser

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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Face
import androidx.compose.material.icons.filled.Merge
import androidx.compose.material.icons.filled.Pets
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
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
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import com.tgdrive.core.db.entity.FileCacheEntity
import com.tgdrive.designsystem.editorial.EditorialEmptyState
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
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 6.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = if (mergeSourceId == null) {
                    stringResource(R.string.people_header_count, clusters.size)
                } else {
                    stringResource(R.string.people_merge_hint)
                },
                style = TgTypography.Display.labelLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            if (mergeSourceId != null) {
                TextButton(onClick = { mergeSourceId = null }) {
                    Text(stringResource(R.string.people_cancel_merge))
                }
            } else {
                TextButton(
                    onClick = onScanFacesNow,
                    enabled = !scanningFaces,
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
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(14.dp))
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
                            modifier = Modifier
                                .size(92.dp)
                                .clip(CircleShape)
                                .then(
                                    if (isMergeSource) {
                                        Modifier.border(3.dp, MaterialTheme.colorScheme.primary, CircleShape)
                                    } else {
                                        Modifier
                                    },
                                )
                                .background(MaterialTheme.colorScheme.surfaceContainerHigh),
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
                        Spacer(Modifier.height(6.dp))
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.Center,
                        ) {
                            Text(
                                text = cluster.displayName,
                                style = TgTypography.Display.labelMedium,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f, fill = false),
                            )
                            IconButton(
                                onClick = { renameTarget = cluster },
                                modifier = Modifier.sizeIn(minWidth = 48.dp, minHeight = 48.dp),
                            ) {
                                Icon(
                                    Icons.Filled.Edit,
                                    contentDescription = stringResource(R.string.people_action_rename),
                                    modifier = Modifier.size(18.dp),
                                )
                            }
                            IconButton(
                                onClick = { mergeSourceId = cluster.clusterId },
                                modifier = Modifier.sizeIn(minWidth = 48.dp, minHeight = 48.dp),
                            ) {
                                Icon(
                                    Icons.Filled.Merge,
                                    contentDescription = stringResource(R.string.people_action_merge),
                                    modifier = Modifier.size(18.dp),
                                )
                            }
                        }
                        Text(
                            text = stringResource(R.string.people_photo_count, cluster.photoCount),
                            style = TgTypography.Caption,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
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
            title = { Text(stringResource(R.string.people_rename_title)) },
            text = {
                OutlinedTextField(
                    value = draft,
                    onValueChange = { draft = it },
                    placeholder = { Text(stringResource(R.string.people_rename_placeholder)) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
            },
            confirmButton = {
                TextButton(
                    enabled = draft.trim().isNotEmpty(),
                    onClick = {
                        onRenameCluster(target.clusterId, draft.trim())
                        renameTarget = null
                    },
                ) {
                    Text(stringResource(R.string.people_save))
                }
            },
            dismissButton = {
                TextButton(onClick = { renameTarget = null }) {
                    Text(stringResource(R.string.people_cancel))
                }
            },
        )
    }

    mergeConfirmPair?.let { (source, target) ->
        AlertDialog(
            onDismissRequest = { mergeConfirmPair = null },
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
                TextButton(
                    onClick = {
                        onMergeClusters(source.clusterId, target.clusterId, target.displayName)
                        mergeSourceId = null
                        mergeConfirmPair = null
                    },
                ) {
                    Text(stringResource(R.string.people_action_merge))
                }
            },
            dismissButton = {
                TextButton(onClick = { mergeConfirmPair = null }) {
                    Text(stringResource(R.string.people_cancel))
                }
            },
        )
    }
}
