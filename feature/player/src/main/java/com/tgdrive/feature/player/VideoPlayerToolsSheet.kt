package com.tgdrive.feature.player

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AspectRatio
import androidx.compose.material.icons.filled.Audiotrack
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.ClosedCaption
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Headphones
import androidx.compose.material.icons.filled.PhotoCamera
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.SkipPrevious
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.media3.common.MimeTypes
import com.tgdrive.core.common.Log
import com.tgdrive.designsystem.components.AuroraIconTile
import com.tgdrive.designsystem.components.GlassPanel
import com.tgdrive.designsystem.components.MidnightSheetHeader
import com.tgdrive.designsystem.components.TgGlass
import com.tgdrive.designsystem.theme.TgShapes
import com.tgdrive.designsystem.theme.TgTypography
import java.io.File

@Composable
internal fun SelectableTrackRow(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
) {
    val borderBrush = if (selected) {
        Brush.verticalGradient(
            listOf(
                MaterialTheme.colorScheme.primary.copy(alpha = 0.85f),
                MaterialTheme.colorScheme.secondary.copy(alpha = 0.55f),
            ),
        )
    } else {
        TgGlass.borderBrush
    }
    Surface(
        shape = TgShapes.XLarge,
        color = if (selected) {
            MaterialTheme.colorScheme.primary.copy(alpha = 0.14f)
        } else {
            TgGlass.surfaceColor
        },
        border = BorderStroke(1.dp, borderBrush),
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 52.dp)
            .clip(TgShapes.XLarge)
            .clickable(onClick = onClick),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = label,
                style = TgTypography.Display.bodyMedium,
                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.weight(1f),
            )
            if (selected) {
                Icon(
                    Icons.Filled.Check,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(20.dp),
                )
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun VideoToolsSheet(
    hasActiveVideo: Boolean,
    canCaptureFrame: Boolean,
    canDownloadFull: Boolean,
    hasExternalSubtitle: Boolean,
    backgroundAudioEnabled: Boolean,
    onPrevVideo: (() -> Unit)?,
    onNextVideo: (() -> Unit)?,
    onOpenAudioTracks: () -> Unit,
    onOpenSubtitles: () -> Unit,
    onCycleAspectRatio: () -> Unit,
    onCaptureFrame: () -> Unit,
    onDownloadFull: () -> Unit,
    onToggleBackgroundAudio: (Boolean) -> Unit,
    onDismiss: () -> Unit,
) {
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        shape = TgShapes.BottomSheet,
        containerColor = TgGlass.sheetContainerColor,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .navigationBarsPadding()
                .padding(horizontal = 20.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            MidnightSheetHeader(
                title = stringResource(R.string.player_video_tools_title),
                icon = Icons.Filled.Tune,
            )
            GlassPanel {
                Column(
                    modifier = Modifier.padding(vertical = 4.dp),
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    if (onPrevVideo != null) {
                        VideoToolSheetRow(
                            icon = Icons.Filled.SkipPrevious,
                            label = stringResource(R.string.player_video_prev),
                            onClick = {
                                onDismiss()
                                onPrevVideo()
                            },
                        )
                    }
                    if (onNextVideo != null) {
                        VideoToolSheetRow(
                            icon = Icons.Filled.SkipNext,
                            label = stringResource(R.string.player_video_next),
                            onClick = {
                                onDismiss()
                                onNextVideo()
                            },
                        )
                    }
                    if (hasActiveVideo) {
                        VideoToolSheetRow(
                            icon = Icons.Filled.Audiotrack,
                            label = stringResource(R.string.player_video_audio_tracks),
                            onClick = onOpenAudioTracks,
                        )
                        VideoToolSheetRow(
                            icon = Icons.Filled.ClosedCaption,
                            label = stringResource(R.string.player_video_subtitles),
                            highlighted = hasExternalSubtitle,
                            onClick = onOpenSubtitles,
                        )
                        VideoToolSheetRow(
                            icon = Icons.Filled.AspectRatio,
                            label = stringResource(R.string.player_video_resize),
                            onClick = onCycleAspectRatio,
                        )
                        if (canCaptureFrame) {
                            VideoToolSheetRow(
                                icon = Icons.Filled.PhotoCamera,
                                label = stringResource(R.string.player_video_capture_frame),
                                onClick = onCaptureFrame,
                            )
                        }
                    }
                    if (canDownloadFull) {
                        VideoToolSheetRow(
                            icon = Icons.Filled.Download,
                            label = stringResource(R.string.player_video_download_full),
                            highlighted = true,
                            onClick = onDownloadFull,
                        )
                    }
                }
            }
            GlassPanel {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 58.dp)
                        .clip(TgShapes.XLarge)
                        .toggleable(
                            value = backgroundAudioEnabled,
                            role = Role.Switch,
                            onValueChange = onToggleBackgroundAudio,
                        )
                        .padding(horizontal = 14.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    AuroraIconTile(
                        icon = Icons.Filled.Headphones,
                        tint = if (backgroundAudioEnabled) {
                            MaterialTheme.colorScheme.tertiary
                        } else {
                            MaterialTheme.colorScheme.primary
                        },
                        size = 40.dp,
                        iconSize = 20.dp,
                        shape = TgShapes.Large,
                    )
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = stringResource(R.string.player_video_bg_audio),
                            style = TgTypography.Display.bodyMedium,
                            fontWeight = FontWeight.Medium,
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                        Text(
                            text = stringResource(R.string.player_video_bg_audio_desc),
                            style = TgTypography.Caption,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Switch(
                        checked = backgroundAudioEnabled,
                        onCheckedChange = null,
                    )
                }
            }
            Spacer(Modifier.height(12.dp))
        }
    }
}

@Composable
internal fun VideoToolSheetRow(
    icon: ImageVector,
    label: String,
    highlighted: Boolean = false,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 52.dp)
            .clip(TgShapes.Large)
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        AuroraIconTile(
            icon = icon,
            tint = if (highlighted) {
                MaterialTheme.colorScheme.primary
            } else {
                MaterialTheme.colorScheme.onSurfaceVariant
            },
            size = 38.dp,
            iconSize = 19.dp,
            shape = TgShapes.Medium,
        )
        Text(
            text = label,
            style = TgTypography.Display.bodyMedium,
            fontWeight = FontWeight.Medium,
            color = MaterialTheme.colorScheme.onSurface,
        )
    }
}

internal fun copyExternalSubtitle(
    context: Context,
    uri: Uri,
    chatId: Long,
    messageId: Long,
): Triple<File, String, String>? {
    return try {
        var displayName: String? = null
        context.contentResolver.query(
            uri,
            arrayOf(OpenableColumns.DISPLAY_NAME),
            null,
            null,
            null,
        )?.use { c ->
            if (c.moveToFirst()) {
                val idx = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                if (idx >= 0) displayName = c.getString(idx)
            }
        }
        val cleanName = (displayName ?: uri.lastPathSegment?.substringAfterLast('/') ?: "subtitle.srt")
            .replace('/', '_')
            .replace('\\', '_')
        val ext = cleanName.substringAfterLast('.', "srt").lowercase()
        val mime = when (ext) {
            "vtt" -> MimeTypes.TEXT_VTT
            "ass", "ssa" -> MimeTypes.TEXT_SSA
            "ttml", "dfxp" -> MimeTypes.APPLICATION_TTML
            else -> MimeTypes.APPLICATION_SUBRIP
        }
        val subsDir = File(context.cacheDir, "subs").apply { mkdirs() }
        val outFile = File(subsDir, "sub_${chatId}_${messageId}_$cleanName")
        context.contentResolver.openInputStream(uri)?.use { input ->
            outFile.outputStream().use { out -> input.copyTo(out) }
        } ?: return null
        Triple(outFile, mime, cleanName)
    } catch (t: Throwable) {
        Log.w("VideoPlayer: failed loading subtitle URI", t)
        null
    }
}
