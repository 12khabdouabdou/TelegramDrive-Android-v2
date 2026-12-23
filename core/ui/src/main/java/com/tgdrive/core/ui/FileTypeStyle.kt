package com.tgdrive.core.ui

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AudioFile
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.FolderZip
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.InsertDriveFile
import androidx.compose.material.icons.filled.PictureAsPdf
import androidx.compose.material.icons.filled.Videocam
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import com.tgdrive.core.common.FileBucket
import com.tgdrive.designsystem.theme.LocalDarkTheme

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
    FileBucket.OTHER -> Icons.Filled.InsertDriveFile
}

@Composable
fun fileTypeVisual(bucket: FileBucket): FileTypeVisual {
    val isDark = LocalDarkTheme.current
    return when (bucket) {
        FileBucket.IMAGES -> FileTypeVisual(
            Icons.Filled.Image,
            if (isDark) Color(0xFF38BDF8) else Color(0xFF0284C7),
        )
        FileBucket.VIDEOS -> FileTypeVisual(
            Icons.Filled.Videocam,
            if (isDark) Color(0xFF818CF8) else Color(0xFF4F46E5),
        )
        FileBucket.AUDIO -> FileTypeVisual(
            Icons.Filled.AudioFile,
            if (isDark) Color(0xFFE879F9) else Color(0xFFA21CAF),
        )
        FileBucket.PDF -> FileTypeVisual(
            Icons.Filled.PictureAsPdf,
            if (isDark) Color(0xFFFB7185) else Color(0xFFE11D48),
        )
        FileBucket.ARCHIVES -> FileTypeVisual(
            Icons.Filled.FolderZip,
            if (isDark) Color(0xFFFBBF24) else Color(0xFFD97706),
        )
        FileBucket.DOCUMENTS -> FileTypeVisual(
            Icons.Filled.Description,
            if (isDark) Color(0xFF60A5FA) else Color(0xFF2563EB),
        )
        FileBucket.OTHER -> FileTypeVisual(
            Icons.Filled.InsertDriveFile,
            MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}
