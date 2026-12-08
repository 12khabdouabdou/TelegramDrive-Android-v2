package com.tgdrive.core.download

import com.tgdrive.core.db.entity.FileCacheEntity
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import java.io.File

/**
 * Shared resolver for already-cached local copies (offline pins checked first,
 * followed by completed downloads) across browser, search, vault, and player ViewModels.
 */
object LocalFileResolver {

    fun resolve(
        offlinePinStore: OfflinePinStore?,
        downloadManager: DownloadManager,
        chatId: Long,
        messageId: Long,
    ): String? {
        if (chatId != 0L && offlinePinStore != null) {
            offlinePinStore.getPinnedFilePathSync(chatId, messageId)?.let { pinned ->
                val file = File(pinned)
                if (file.isFile && file.length() > 0L) return pinned
            }
        }
        val path = downloadManager.findItem(chatId, messageId)
            ?.takeIf { it.status == DownloadStatus.DONE }
            ?.localPath
            ?: return null
        val file = File(path)
        return if (file.isFile && file.length() > 0L) path else null
    }

    suspend fun awaitDownloadTerminal(
        downloadManager: DownloadManager,
        chatId: Long,
        messageId: Long,
        stopOnPause: Boolean = true,
    ): DownloadItem? =
        downloadManager.state
            .map { st ->
                st.items.find {
                    it.id == messageId && (it.chatId == 0L || it.chatId == chatId)
                }
            }
            .first { item ->
                item == null ||
                    item.status == DownloadStatus.DONE ||
                    item.status == DownloadStatus.FAILED ||
                    item.status == DownloadStatus.CANCELLED ||
                    (stopOnPause && item.status == DownloadStatus.PAUSED)
            }

    /**
     * Resolves an already-cached local path, or automatically enqueues a download and waits
     * for completion before returning the local path (null if unavailable or download fails).
     */
    suspend fun resolveOrDownload(
        offlinePinStore: OfflinePinStore?,
        downloadManager: DownloadManager,
        entity: FileCacheEntity,
        stopOnPause: Boolean = true,
    ): String? {
        resolve(offlinePinStore, downloadManager, entity.chatId, entity.messageId)?.let { return it }
        if (entity.remoteId.isBlank()) return null
        val existing = downloadManager.findItem(entity.chatId, entity.messageId)
        if (existing == null || existing.status == DownloadStatus.FAILED || existing.status == DownloadStatus.CANCELLED) {
            downloadManager.enqueue(
                DownloadItem(
                    id = entity.messageId,
                    chatId = entity.chatId,
                    remoteId = entity.remoteId,
                    fileName = entity.fileName,
                    totalBytes = entity.fileSize,
                ),
            )
        }
        val terminal = awaitDownloadTerminal(downloadManager, entity.chatId, entity.messageId, stopOnPause)
        if (terminal?.status != DownloadStatus.DONE) return null
        return resolve(offlinePinStore, downloadManager, entity.chatId, entity.messageId)
    }
}
