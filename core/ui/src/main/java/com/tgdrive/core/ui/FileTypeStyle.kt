package com.tgdrive.core.ui

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.InsertDriveFile
import androidx.compose.material.icons.filled.AudioFile
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.FolderZip
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.PictureAsPdf
import androidx.compose.material.icons.filled.Videocam
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import com.tgdrive.core.common.FileBucket

@Immutable
data class FileTypeVisual(
    val icon: ImageVector,
    val tint: Color,
)

fun fileTypeIcon(bucket: FileBucket): ImageVector = when (bucket) {
    FileBucket.IMAGES -> Icons.Filled.Image
    FileBucket.VIDEOS -> Icons.Filled.Videocam
    FileBucket.AUDIO -> Icons.Filled.AudioFile
    FileBucket.PDF -> Icons.Filled.PictureAsPdf
    FileBucket.DOCUMENTS -> Icons.Filled.Description
    FileBucket.ARCHIVES -> Icons.Filled.FolderZip
    FileBucket.OTHER -> Icons.AutoMirrored.Filled.InsertDriveFile
}

@Composable
fun fileTypeVisual(bucket: FileBucket): FileTypeVisual = when (bucket) {
    FileBucket.IMAGES -> FileTypeVisual(Icons.Filled.Image, MaterialTheme.colorScheme.secondary)
    FileBucket.VIDEOS -> FileTypeVisual(Icons.Filled.Videocam, MaterialTheme.colorScheme.tertiary)
    FileBucket.AUDIO -> FileTypeVisual(Icons.Filled.AudioFile, MaterialTheme.colorScheme.secondary)
    FileBucket.PDF -> FileTypeVisual(Icons.Filled.PictureAsPdf, MaterialTheme.colorScheme.primary)
    FileBucket.ARCHIVES -> FileTypeVisual(Icons.Filled.FolderZip, MaterialTheme.colorScheme.primary)
    FileBucket.DOCUMENTS -> FileTypeVisual(Icons.Filled.Description, MaterialTheme.colorScheme.onSurfaceVariant)
    FileBucket.OTHER ->
        FileTypeVisual(Icons.AutoMirrored.Filled.InsertDriveFile, MaterialTheme.colorScheme.onSurfaceVariant)
}
