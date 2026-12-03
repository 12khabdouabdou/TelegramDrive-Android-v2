package com.tgdrive.core.download

import com.tgdrive.core.common.DispatchersProvider
import com.tgdrive.core.common.FolderAccessRole
import com.tgdrive.core.common.Log
import com.tgdrive.core.db.dao.FileCacheDao
import com.tgdrive.core.db.dao.FolderDao
import com.tgdrive.core.db.entity.FileCacheEntity
import com.tgdrive.core.download.sync.CloudSyncManager
import com.tgdrive.core.security.BackupCrypto
import com.tgdrive.core.telegram.TelegramClient
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.withContext
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Single authoritative coordinator for cross-chat and intra-chat file moves and copies.
 *
 * Enforces [FolderAccessRole.MEMBER] read-only boundaries, migrates offline pins and encrypted
 * `.tgethumb` previews, upserts the target entity before deleting the source row, and keeps
 * [CloudSyncManager] metadata consistent.
 */
@Singleton
class FileTransferOps @Inject constructor(
    private val telegramClient: TelegramClient,
    private val fileCacheDao: FileCacheDao,
    private val folderDao: FolderDao,
    private val offlinePinStore: OfflinePinStore,
    private val mediaThumbnailCache: MediaThumbnailCache,
    private val cloudSyncManager: CloudSyncManager,
    private val dispatchers: DispatchersProvider,
) {
    sealed class TransferResult {
        data class Success(val resultEntity: FileCacheEntity, val unchanged: Boolean = false) : TransferResult()
        data class Rejected(val reason: String) : TransferResult()
        data class Failed(val message: String, val cause: Throwable? = null) : TransferResult()
    }

    suspend fun moveFile(
        item: FileCacheEntity,
        targetChatId: Long,
        targetVirtualPath: String = "",
    ): TransferResult = withContext(dispatchers.io) {
        val normVpath = targetVirtualPath.trim('/')
        if (isReadOnlyFolder(item.chatId)) {
            return@withContext TransferResult.Rejected("Source folder is read-only")
        }
        if (item.chatId == targetChatId) {
            if (item.virtualPath.trim('/') == normVpath) {
                return@withContext TransferResult.Success(item, unchanged = true)
            }
            fileCacheDao.updateVirtualPath(item.chatId, item.messageId, normVpath)
            cloudSyncManager.noteVirtualPathChanged(item.chatId, item.messageId, normVpath)
            return@withContext TransferResult.Success(item.copy(virtualPath = normVpath))
        }
        if (isReadOnlyFolder(targetChatId)) {
            return@withContext TransferResult.Rejected("Destination folder is read-only")
        }
        try {
            val newMsgId = telegramClient.moveFile(
                fromChatId = item.chatId,
                messageId = item.messageId,
                toChatId = targetChatId,
            )
            if (newMsgId == 0L) {
                return@withContext TransferResult.Failed("Telegram move returned an invalid message ID")
            }
            var pinnedMoved = item.isPinnedOffline
            if (item.isPinnedOffline) {
                val pinnedOld = offlinePinStore.getPinnedFilePathSync(item.chatId, item.messageId)
                if (pinnedOld != null) {
                    val newPin = offlinePinStore.pinFile(
                        chatId = targetChatId,
                        messageId = newMsgId,
                        sourcePath = pinnedOld,
                        fileName = item.fileName,
                    )
                    pinnedMoved = newPin != null
                } else {
                    pinnedMoved = false
                }
                offlinePinStore.unpinFile(item.chatId, item.messageId)
            }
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
            val moved = item.copy(
                messageId = newMsgId,
                chatId = targetChatId,
                virtualPath = normVpath,
                thumbnailPath = newThumbPath,
                isPinnedOffline = pinnedMoved,
                date = System.currentTimeMillis(),
            )
            fileCacheDao.upsertAll(listOf(moved))
            fileCacheDao.deleteById(item.chatId, item.messageId)
            if (normVpath.isNotBlank()) {
                cloudSyncManager.noteVirtualPathChanged(targetChatId, newMsgId, normVpath)
            }
            cloudSyncManager.schedulePushMetadata()
            TransferResult.Success(moved)
        } catch (e: CancellationException) {
            throw e
        } catch (t: Throwable) {
            Log.w("FileTransferOps: move failed", t)
            TransferResult.Failed(t.message ?: t.javaClass.simpleName, t)
        }
    }

    suspend fun copyFile(
        item: FileCacheEntity,
        targetChatId: Long,
        targetVirtualPath: String = "",
    ): TransferResult = withContext(dispatchers.io) {
        val normVpath = targetVirtualPath.trim('/')
        if (isReadOnlyFolder(targetChatId)) {
            return@withContext TransferResult.Rejected("Destination folder is read-only")
        }
        try {
            val newMsgId = telegramClient.copyFile(
                fromChatId = item.chatId,
                messageId = item.messageId,
                toChatId = targetChatId,
            )
            if (newMsgId == 0L) {
                return@withContext TransferResult.Failed("Telegram copy returned an invalid message ID")
            }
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
                isPinnedOffline = false,
                date = System.currentTimeMillis(),
            )
            fileCacheDao.upsertAll(listOf(copied))
            if (normVpath.isNotBlank()) {
                cloudSyncManager.noteVirtualPathChanged(targetChatId, newMsgId, normVpath)
            }
            cloudSyncManager.schedulePushMetadata()
            TransferResult.Success(copied)
        } catch (e: CancellationException) {
            throw e
        } catch (t: Throwable) {
            Log.w("FileTransferOps: copy failed", t)
            TransferResult.Failed(t.message ?: t.javaClass.simpleName, t)
        }
    }

    private suspend fun isReadOnlyFolder(chatId: Long): Boolean {
        if (chatId == 0L) return false
        val folder = runCatching { folderDao.getByChannelId(chatId) }.getOrNull() ?: return false
        return FolderAccessRole.fromRaw(folder.accessRole).isReadOnly
    }
}
