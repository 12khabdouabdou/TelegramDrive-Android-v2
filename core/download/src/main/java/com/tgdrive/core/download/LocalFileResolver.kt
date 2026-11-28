package com.tgdrive.core.download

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
                    item.status == DownloadStatus.CANCELLED
            }
}
