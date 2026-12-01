package com.tgdrive.core.download

import com.tgdrive.core.common.DispatchersProvider
import com.tgdrive.core.common.Log
import com.tgdrive.core.db.dao.FileCacheDao
import com.tgdrive.core.db.dao.FolderDao
import com.tgdrive.core.db.entity.FileCacheEntity
import com.tgdrive.core.db.entity.FolderEntity
import com.tgdrive.core.download.sync.CloudSyncManager
import com.tgdrive.core.telegram.TelegramClient
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.withContext
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Saved Messages `#hashtag` Smart Inbox: scans recent items in the user's Saved Messages
 * (`myUserId()`) for `#foldername` tags in captions/filenames and performs a zero-byte server-side
 * `copyFile` into the matching Drive folder channel.
 */
@Singleton
class SavedMessagesInboxService @Inject constructor(
    private val telegramClient: TelegramClient,
    private val folderDao: FolderDao,
    private val fileCacheDao: FileCacheDao,
    private val cloudSyncManager: CloudSyncManager,
    private val dispatchers: DispatchersProvider,
) {
    suspend fun scanAndRouteSavedMessages(limit: Int = 50): Int = withContext(dispatchers.io) {
        val selfChatId = runCatching { telegramClient.myUserId() }.getOrDefault(0L)
        if (selfChatId == 0L) return@withContext 0
        val folders = runCatching { folderDao.getAll() }.getOrDefault(emptyList())
        if (folders.isEmpty()) return@withContext 0

        val messages = try {
            telegramClient.fetchMessages(selfChatId, fromMessageId = 0L, limit = limit)
        } catch (e: CancellationException) {
            throw e
        } catch (t: Throwable) {
            Log.w("SavedMessagesInboxService: fetchMessages failed", t)
            return@withContext 0
        }

        var routedCount = 0
        for (msg in messages) {
            val tags = parseHashtags("${msg.caption} ${msg.fileName}")
            if (tags.isEmpty()) continue
            val targetFolder = routeHashtagToFolder(tags, folders) ?: continue
            if (targetFolder.channelId == selfChatId) continue
            try {
                val copiedMsgId = telegramClient.copyFile(selfChatId, msg.id, targetFolder.channelId)
                if (copiedMsgId != 0L) {
                    val entity = FileCacheEntity(
                        messageId = copiedMsgId,
                        chatId = targetFolder.channelId,
                        fileName = msg.fileName,
                        fileSize = msg.fileSize,
                        mimeType = msg.mimeType,
                        thumbnailPath = msg.thumbnailPath,
                        remoteId = msg.fileRemoteId,
                        date = msg.date * 1000L,
                        lastAccessed = System.currentTimeMillis(),
                        aiTags = tags.joinToString(", "),
                    )
                    fileCacheDao.upsertAll(listOf(entity))
                    cloudSyncManager.schedulePushMetadata()
                    routedCount++
                }
            } catch (e: CancellationException) {
                throw e
            } catch (t: Throwable) {
                Log.w("SavedMessagesInboxService: copyFile failed for msg=${msg.id}", t)
            }
        }
        routedCount
    }

    companion object {
        private val HASHTAG_REGEX = Regex("""#([A-Za-z0-9_\-]{2,40})""")

        fun parseHashtags(text: String): List<String> =
            HASHTAG_REGEX.findAll(text)
                .map { it.groupValues[1].lowercase() }
                .distinct()
                .toList()

        fun routeHashtagToFolder(
            hashtags: List<String>,
            folders: List<FolderEntity>,
        ): FolderEntity? {
            if (hashtags.isEmpty() || folders.isEmpty()) return null
            val candidates = folders.filter { !it.isVault }
            val bySlug = candidates.associateBy { normalizeSlug(it.title) }
            for (tag in hashtags) {
                val cleanTag = normalizeSlug(tag)
                bySlug[cleanTag]?.let { return it }
            }
            for (tag in hashtags) {
                val cleanTag = normalizeSlug(tag)
                candidates.firstOrNull { normalizeSlug(it.title).startsWith(cleanTag) }?.let { return it }
            }
            return null
        }

        private fun normalizeSlug(raw: String): String =
            raw.lowercase().replace(Regex("[^a-z0-9]"), "")
    }
}
