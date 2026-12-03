package com.tgdrive.feature.browser

import android.content.Context
import com.tgdrive.core.audio.AudioPlayerController
import com.tgdrive.core.common.DispatchersProvider
import com.tgdrive.core.common.Log
import com.tgdrive.core.common.PublicDownloadsExporter
import com.tgdrive.core.db.dao.FileCacheDao
import com.tgdrive.core.db.dao.TrashEntryDao
import com.tgdrive.core.db.entity.FileCacheEntity
import com.tgdrive.core.db.entity.TrashEntryEntity
import com.tgdrive.core.download.DownloadItem
import com.tgdrive.core.download.DownloadManager
import com.tgdrive.core.download.DownloadStatus
import com.tgdrive.core.download.LocalFileResolver
import com.tgdrive.core.download.MediaThumbnailCache
import com.tgdrive.core.download.OfflinePinStore
import com.tgdrive.core.download.ShareCopyHelper
import com.tgdrive.core.download.sync.CloudSyncManager
import com.tgdrive.core.security.BackupCrypto
import com.tgdrive.core.telegram.TelegramClient
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.withContext
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Shared quick file operations (Star, Offline Pin, Download, Copy to Downloads, Send a Copy,
 * Trash, Notes, Vault Lock, Rename, and Audio playback) reused by Home, Categories, and Search.
 */
@Singleton
class QuickFileActions @Inject constructor(
    private val telegramClient: TelegramClient,
    private val fileCacheDao: FileCacheDao,
    private val trashEntryDao: TrashEntryDao,
    private val cloudSyncManager: CloudSyncManager,
    private val downloadManager: DownloadManager,
    private val offlinePinStore: OfflinePinStore,
    private val mediaThumbnailCache: MediaThumbnailCache,
    private val audioPlayerController: AudioPlayerController,
    private val dispatchers: DispatchersProvider,
    @ApplicationContext private val appContext: Context,
) {
    fun resolveLocalPath(item: FileCacheEntity): String? =
        LocalFileResolver.resolve(
            offlinePinStore = offlinePinStore,
            downloadManager = downloadManager,
            chatId = item.chatId,
            messageId = item.messageId,
        )

    fun isDownloaded(item: FileCacheEntity): Boolean = resolveLocalPath(item) != null

    fun downloadFile(item: FileCacheEntity): String {
        if (item.remoteId.isBlank()) return "File has no remote ID"
        downloadManager.enqueue(
            DownloadItem(
                id = item.messageId,
                chatId = item.chatId,
                remoteId = item.remoteId,
                fileName = item.fileName,
                totalBytes = item.fileSize,
            ),
        )
        return appContext.getString(R.string.browser_downloading_file, item.fileName)
    }

    suspend fun toggleStar(item: FileCacheEntity): String = withContext(dispatchers.io) {
        val next = !item.isStarred
        fileCacheDao.setStarred(item.chatId, item.messageId, next)
        cloudSyncManager.noteStarChanged(item.chatId, item.messageId, next)
        if (next) "Added to Starred" else "Removed from Starred"
    }

    suspend fun togglePinOffline(item: FileCacheEntity): String = withContext(dispatchers.io) {
        if (item.isPinnedOffline) {
            offlinePinStore.unpinFile(item.chatId, item.messageId)
            "Removed offline copy"
        } else {
            val local = resolveLocalPath(item)
            if (local != null) {
                offlinePinStore.pinFile(item.chatId, item.messageId, local, item.fileName)
                "Saved for offline access"
            } else if (item.remoteId.isNotEmpty()) {
                downloadManager.enqueue(
                    DownloadItem(
                        id = item.messageId,
                        chatId = item.chatId,
                        remoteId = item.remoteId,
                        fileName = item.fileName,
                        totalBytes = item.fileSize,
                        pinOfflineWhenDone = true,
                    ),
                )
                fileCacheDao.setPinnedOffline(item.chatId, item.messageId, true)
                "Downloading for offline access…"
            } else {
                "File has no remote ID"
            }
        }
    }

    suspend fun copyToDownloads(item: FileCacheEntity): String = withContext(dispatchers.io) {
        val local = LocalFileResolver.resolveOrDownload(offlinePinStore, downloadManager, item)
            ?: return@withContext "Could not download file"
        val exported = PublicDownloadsExporter.saveToPublicDownloads(
            ctx = appContext,
            source = File(local),
            displayName = item.fileName,
            mimeType = item.mimeType,
        )
        if (exported != null) {
            "Saved to Downloads/TelegramDrive/${item.fileName}"
        } else {
            "Could not save to Downloads"
        }
    }

    suspend fun sendCopy(
        item: FileCacheEntity,
        uiContext: Context,
        onStatus: (String) -> Unit,
    ) {
        val local = withContext(dispatchers.io) {
            val cached = resolveLocalPath(item)
            if (cached == null) {
                onStatus(appContext.getString(R.string.browser_preparing_share))
            }
            cached ?: LocalFileResolver.resolveOrDownload(offlinePinStore, downloadManager, item)
        }
        if (local == null) {
            onStatus(appContext.getString(R.string.browser_share_failed))
            return
        }
        withContext(dispatchers.main) {
            ShareCopyHelper.shareFiles(
                uiContext = uiContext,
                files = listOf(File(local) to item.mimeType),
                chooserTitle = uiContext.getString(R.string.details_send_copy),
            )
        }
    }

    suspend fun trashItem(item: FileCacheEntity): String = withContext(dispatchers.io) {
        val entry = TrashEntryEntity(
            messageId = item.messageId,
            chatId = item.chatId,
            fileName = item.fileName,
            fileSize = item.fileSize,
            mimeType = item.mimeType,
            thumbnailPath = item.thumbnailPath,
            remoteId = item.remoteId,
            originalDate = item.date,
            isStarred = item.isStarred,
            deletedAt = System.currentTimeMillis(),
        )
        trashEntryDao.upsertAll(listOf(entry))
        fileCacheDao.deleteById(item.chatId, item.messageId)
        runCatching { cloudSyncManager.onFilesDeleted(item.chatId, listOf(item.messageId), permanent = false) }
        cloudSyncManager.schedulePushMetadata()
        appContext.getString(R.string.trash_moved_snackbar, 1)
    }

    suspend fun saveNote(item: FileCacheEntity, note: String): String = withContext(dispatchers.io) {
        val clean = note.trim()
        fileCacheDao.updateUserNote(item.chatId, item.messageId, clean.ifEmpty { null })
        cloudSyncManager.noteUserNoteChanged(item.chatId, item.messageId, clean)
        appContext.getString(R.string.details_note_saved)
    }

    suspend fun setLocked(item: FileCacheEntity, locked: Boolean): String = withContext(dispatchers.io) {
        fileCacheDao.setLocked(item.chatId, item.messageId, locked)
        cloudSyncManager.noteLockChanged(item.chatId, item.messageId, locked)
        if (locked) appContext.getString(R.string.details_locked_hidden) else "Removed from Private Vault"
    }

    suspend fun renameFile(item: FileCacheEntity, newName: String): String = withContext(dispatchers.io) {
        val clean = newName.trim()
        if (clean.isEmpty()) return@withContext "Name cannot be empty"
        fileCacheDao.updateFileName(item.chatId, item.messageId, clean)
        cloudSyncManager.noteFileRenamed(item.chatId, item.messageId, clean)
        runCatching { telegramClient.renameFile(item.chatId, item.messageId, clean) }
        "Renamed to $clean"
    }

    suspend fun moveItemToChat(
        item: FileCacheEntity,
        targetChatId: Long,
        targetVirtualPath: String = "",
    ): String = withContext(dispatchers.io) {
        val normVpath = targetVirtualPath.trim('/')
        if (item.chatId == targetChatId) {
            if (item.virtualPath.trim('/') == normVpath) return@withContext "Already in that folder"
            fileCacheDao.updateVirtualPath(item.chatId, item.messageId, normVpath)
            cloudSyncManager.noteVirtualPathChanged(item.chatId, item.messageId, normVpath)
            return@withContext "Moved 1 item"
        }
        runCatching {
            val newMsgId = telegramClient.moveFile(item.chatId, item.messageId, targetChatId)
            val isEnc = item.isEncryptedVault || BackupCrypto.isEncryptedFileName(item.fileName)
            val newThumbPath = if (isEnc) {
                mediaThumbnailCache.migrateOrCloneEncryptedThumb(
                    oldChatId = item.chatId,
                    oldMessageId = item.messageId,
                    newChatId = targetChatId,
                    newMessageId = newMsgId,
                    deleteOld = true,
                ) ?: item.thumbnailPath
            } else {
                item.thumbnailPath
            }
            val updated = item.copy(
                messageId = newMsgId,
                chatId = targetChatId,
                virtualPath = normVpath,
                thumbnailPath = newThumbPath,
                date = System.currentTimeMillis(),
            )
            fileCacheDao.upsertAll(listOf(updated))
            fileCacheDao.deleteById(item.chatId, item.messageId)
            if (normVpath.isNotBlank()) {
                cloudSyncManager.noteVirtualPathChanged(targetChatId, newMsgId, normVpath)
            }
            "Moved 1 item"
        }.getOrElse { t ->
            Log.w("QuickFileActions: move failed", t)
            "Move failed: ${t.message ?: t.javaClass.simpleName}"
        }
    }

    suspend fun copyItemToChat(
        item: FileCacheEntity,
        targetChatId: Long,
        targetVirtualPath: String = "",
    ): String = withContext(dispatchers.io) {
        val normVpath = targetVirtualPath.trim('/')
        runCatching {
            val newMsgId = telegramClient.copyFile(item.chatId, item.messageId, targetChatId)
            val isEnc = item.isEncryptedVault || BackupCrypto.isEncryptedFileName(item.fileName)
            val newThumbPath = if (isEnc) {
                mediaThumbnailCache.migrateOrCloneEncryptedThumb(
                    oldChatId = item.chatId,
                    oldMessageId = item.messageId,
                    newChatId = targetChatId,
                    newMessageId = newMsgId,
                    deleteOld = false,
                ) ?: item.thumbnailPath
            } else {
                item.thumbnailPath
            }
            val copied = item.copy(
                messageId = newMsgId,
                chatId = targetChatId,
                virtualPath = normVpath,
                thumbnailPath = newThumbPath,
                date = System.currentTimeMillis(),
            )
            fileCacheDao.upsertAll(listOf(copied))
            if (normVpath.isNotBlank()) {
                cloudSyncManager.noteVirtualPathChanged(targetChatId, newMsgId, normVpath)
            }
            "Copied 1 item"
        }.getOrElse { t ->
            Log.w("QuickFileActions: copy failed", t)
            "Copy failed: ${t.message ?: t.javaClass.simpleName}"
        }
    }

    suspend fun shareLink(item: FileCacheEntity): String = withContext(dispatchers.io) {
        runCatching {
            val link = telegramClient.generateShareLink(item.chatId, item.messageId)
            if (link != null) {
                withContext(dispatchers.main) {
                    val clipboard = android.content.ClipData.newPlainText("TelegramDrive share link", link)
                    (appContext.getSystemService(Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager)
                        .setPrimaryClip(clipboard)
                }
                "Share link copied to clipboard"
            } else {
                "Share links are only available for channel folders"
            }
        }.getOrElse { "Failed to generate link" }
    }

    suspend fun playAudio(item: FileCacheEntity): String? = withContext(dispatchers.io) {
        val local = resolveLocalPath(item)
        if (local != null) {
            withContext(dispatchers.main) {
                audioPlayerController.playAudio(local, item.fileName)
            }
            return@withContext null
        }
        if (item.remoteId.isBlank()) return@withContext "File has no remote ID"
        val path = LocalFileResolver.resolveOrDownload(offlinePinStore, downloadManager, item)
        if (path != null) {
            withContext(dispatchers.main) {
                audioPlayerController.playAudio(path, item.fileName)
            }
            null
        } else {
            val st = downloadManager.findItem(item.chatId, item.messageId)?.status
            if (st == DownloadStatus.PAUSED) "Download paused" else "Audio download failed"
        }
    }
}
