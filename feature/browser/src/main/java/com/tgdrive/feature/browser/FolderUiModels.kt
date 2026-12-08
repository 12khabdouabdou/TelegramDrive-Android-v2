package com.tgdrive.feature.browser

import androidx.compose.runtime.Immutable
import com.tgdrive.core.datastore.FileFilter
import com.tgdrive.core.datastore.FileSort
import com.tgdrive.core.datastore.FileViewMode
import com.tgdrive.core.db.entity.FileCacheEntity
import com.tgdrive.core.download.BulkDeleteProgress
import com.tgdrive.core.download.DecryptOutcome
import com.tgdrive.core.download.UploadFileItem
import com.tgdrive.core.download.UploadItem
import com.tgdrive.core.security.EncryptedFileFormat
import com.tgdrive.core.zip.ZipSelectionSummary
import java.io.File

internal const val MAX_FOLDER_DECRYPTED_THUMBS = 60
internal const val MAX_PENDING_THUMBS = 160

internal val THUMBNAILABLE_EXTS =
    setOf(
        "jpg",
        "jpeg",
        "png",
        "gif",
        "webp",
        "heic",
        "bmp",
        "heif",
        "avif",
        "mp4",
        "m4v",
        "mkv",
        "mov",
        "webm",
        "avi",
        "3gp",
        "pdf",
    )

data class DecryptDialogState(
    val item: FileCacheEntity,
    val localFile: File? = null,
    val format: EncryptedFileFormat? = null,
    val downloading: Boolean = false,
    val decrypting: Boolean = false,
    val error: String? = null,
)

data class DecryptedOpenEvent(
    val id: Long,
    val outcome: DecryptOutcome.Success,
)

@Immutable
data class FolderUiState(
    val items: List<FileCacheEntity> = emptyList(),
    val selectedIds: Set<Long> = emptySet(),
    val loading: Boolean = false,
    val refreshing: Boolean = false,
    val syncingHistory: Boolean = false,
    val hasMoreMessages: Boolean = false,
    val error: String? = null,
    val search: String = "",
    val viewMode: FileViewMode = FileViewMode.GRID,
    val fileFilter: FileFilter = FileFilter.ALL,
    val fileSort: FileSort = FileSort.DATE_DESC,
    val uploads: List<UploadItem> = emptyList(),
    val pendingReviewFiles: List<UploadFileItem> = emptyList(),
    val pendingZipTreeUri: android.net.Uri? = null,
    val pendingZipFolderName: String? = null,
    val zipPreviewSummary: ZipSelectionSummary? = null,
    val zipPreviewLoading: Boolean = false,
    val decryptDialog: DecryptDialogState? = null,
    val hasSavedBackupPassphrase: Boolean = false,
    val manualUploadWifiOnly: Boolean = false,
    val batchDecryptProgress: Pair<Int, Int>? = null,
    val currentVirtualPath: String = "",
    val childVirtualFolders: List<Pair<String, Int>> = emptyList(),
    val childVirtualFolderThumbs: Map<String, List<SubfolderThumbItem>> = emptyMap(),
    val allVirtualPaths: List<String> = emptyList(),
    val encryptedPreviewFingerprint: String? = null,
    val thumbRefreshNonce: Int = 0,
    val thumbReadyVersions: Map<Long, Int> = emptyMap(),
    val cachedMessageIds: Set<Long> = emptySet(),
    val activeBulkDeletes: List<BulkDeleteProgress> = emptyList(),
    val isFolderLockedByPref: Boolean = false,
    val isFolderLockRequired: Boolean = false,
    val isFolderUnlocked: Boolean = true,
    val folderLockReady: Boolean = false,
    val hasAccessPassword: Boolean = false,
    val canUseBiometricLock: Boolean = false,
    val biometricAvailable: Boolean = false,
    val accessLockBiometricEnabled: Boolean = true,
    val lockError: String? = null,
    val isFolderPinnedOffline: Boolean = false,
    val isReadOnlyMember: Boolean = false,
    val folderAccessRole: String = "OWNER",
    val folderInviteLink: String? = null,
)

@Immutable
data class SubfolderThumbItem(
    val chatId: Long,
    val messageId: Long,
    val localPath: String?,
    val isEncrypted: Boolean,
)

@Immutable
data class SubfolderDeleteStats(
    val virtualPath: String,
    val displayName: String,
    val fileCount: Int,
    val nestedSubfolderCount: Int,
)

data class FolderSnackbarEvent(
    val id: Long,
    val message: String,
    val canUndoTrash: Boolean = false,
    val canUndoMerge: Boolean = false,
)
