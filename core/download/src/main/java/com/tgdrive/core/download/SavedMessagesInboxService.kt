package com.tgdrive.core.download

import android.content.Context
import com.tgdrive.core.common.DispatchersProvider
import com.tgdrive.core.common.FolderAccessRole
import com.tgdrive.core.common.Log
import com.tgdrive.core.db.dao.FileCacheDao
import com.tgdrive.core.db.dao.FolderDao
import com.tgdrive.core.db.entity.FileCacheEntity
import com.tgdrive.core.db.entity.FolderEntity
import com.tgdrive.core.download.sync.CloudSyncManager
import com.tgdrive.core.telegram.TelegramClient
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Saved Messages `#hashtag` Smart Inbox: scans recent items in the user's Saved Messages
 * (`myUserId()`) for `#foldername` tags in captions/filenames and performs a zero-byte server-side
 * `copyFile` into the matching Drive folder channel.
 */
@Singleton
class SavedMessagesInboxService @Inject constructor(
    @ApplicationContext private val ctx: Context,
    private val telegramClient: TelegramClient,
    private val folderDao: FolderDao,
    private val fileCacheDao: FileCacheDao,
    private val cloudSyncManager: CloudSyncManager,
    private val dispatchers: DispatchersProvider,
) {
    private val scanMutex = Mutex()

    private fun routedLogFile(): File = File(ctx.filesDir, ROUTED_LOG_FILE)

    private fun loadRoutedIds(): MutableList<Long> {
        val f = routedLogFile()
        if (!f.isFile) return mutableListOf()
        return runCatching {
            f.readLines().mapNotNull { it.trim().toLongOrNull() }.toMutableList()
        }.getOrDefault(mutableListOf())
    }

    private fun persistRoutedIds(ids: List<Long>) {
        runCatching {
            val f = routedLogFile()
            f.parentFile?.mkdirs()
            val trimmed = if (ids.size > MAX_ROUTED_HISTORY) ids.takeLast(MAX_ROUTED_HISTORY) else ids
            f.writeText(trimmed.joinToString("\n"))
        }
    }

    suspend fun scanAndRouteSavedMessages(limit: Int = 50): Int = withContext(dispatchers.io) {
        scanMutex.withLock {
            val selfChatId = runCatching { telegramClient.myUserId() }.getOrDefault(0L)
            if (selfChatId == 0L) return@withLock 0
            val folders = runCatching { folderDao.getAll() }.getOrDefault(emptyList())
            if (folders.isEmpty()) return@withLock 0

            val messages = try {
                telegramClient.fetchMessages(selfChatId, fromMessageId = 0L, limit = limit)
            } catch (e: CancellationException) {
                throw e
            } catch (t: Throwable) {
                Log.w("SavedMessagesInboxService: fetchMessages failed", t)
                return@withLock 0
            }

            val routedHistory = loadRoutedIds()
            val routedSet = routedHistory.toHashSet()
            val targetSignaturesCache = HashMap<Long, Set<Triple<String, Long, Long>>>()

            var routedCount = 0
            var dirtyHistory = false
            for (msg in messages) {
                if (msg.id in routedSet) continue
                val tags = parseHashtags("${msg.caption} ${msg.fileName}")
                if (tags.isEmpty()) continue
                val targetFolder = routeHashtagToFolder(tags, folders) ?: continue
                if (targetFolder.channelId == selfChatId) continue

                val existingSignatures = targetSignaturesCache.getOrPut(targetFolder.channelId) {
                    runCatching { fileCacheDao.forChat(targetFolder.channelId) }
                        .getOrDefault(emptyList())
                        .map { Triple(it.fileName, it.fileSize, it.date) }
                        .toHashSet()
                }
                if (Triple(msg.fileName, msg.fileSize, msg.date) in existingSignatures) {
                    routedSet.add(msg.id)
                    routedHistory.add(msg.id)
                    dirtyHistory = true
                    continue
                }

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
                            date = msg.date,
                            lastAccessed = System.currentTimeMillis(),
                            aiTags = tags.joinToString(", "),
                        )
                        fileCacheDao.upsertAll(listOf(entity))
                        cloudSyncManager.schedulePushMetadata()
                        routedSet.add(msg.id)
                        routedHistory.add(msg.id)
                        dirtyHistory = true
                        routedCount++
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (t: Throwable) {
                    Log.w("SavedMessagesInboxService: copyFile failed for msg=${msg.id}", t)
                }
            }
            if (dirtyHistory) {
                persistRoutedIds(routedHistory)
            }
            routedCount
        }
    }

    companion object {
        private const val ROUTED_LOG_FILE = "routed_saved_msgs.txt"
        private const val MAX_ROUTED_HISTORY = 5000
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
            val candidates = folders.filter {
                !it.isVault && !FolderAccessRole.fromRaw(it.accessRole).isReadOnly
            }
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
