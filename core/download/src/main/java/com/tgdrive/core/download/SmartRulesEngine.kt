package com.tgdrive.core.download

import com.tgdrive.core.common.DispatchersProvider
import com.tgdrive.core.common.Log
import com.tgdrive.core.db.dao.FileCacheDao
import com.tgdrive.core.db.dao.SmartRuleDao
import com.tgdrive.core.db.entity.FileCacheEntity
import com.tgdrive.core.db.entity.SmartRuleEntity
import com.tgdrive.core.download.sync.CloudSyncManager
import com.tgdrive.core.security.BackupCrypto
import com.tgdrive.core.telegram.TelegramClient
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Locale
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Evaluates on-device [SmartRuleEntity] automation rules against uploaded or indexed files
 * and performs lightweight non-destructive organization (star, offline pin, tag, move).
 */
@Singleton
class SmartRulesEngine @Inject constructor(
    private val smartRuleDao: SmartRuleDao,
    private val fileCacheDao: FileCacheDao,
    private val offlinePinStore: OfflinePinStore,
    private val mediaThumbnailCache: MediaThumbnailCache,
    private val telegramClient: TelegramClient,
    private val cloudSyncManager: CloudSyncManager,
    private val dispatchers: DispatchersProvider,
) {
    suspend fun evaluateAndApply(file: FileCacheEntity, localSourcePath: String? = null): Int =
        withContext(dispatchers.io) {
            val enabled = runCatching { smartRuleDao.getEnabled() }.getOrDefault(emptyList())
            if (enabled.isEmpty()) return@withContext 0
            var applied = 0
            var currentFile = file
            for (rule in enabled) {
                if (!matches(rule, currentFile)) continue
                try {
                    when (rule.actionKind.uppercase(Locale.US)) {
                        ACTION_STAR -> {
                            fileCacheDao.setStarred(currentFile.chatId, currentFile.messageId, true)
                            cloudSyncManager.noteStarChanged(currentFile.chatId, currentFile.messageId, true)
                            currentFile = currentFile.copy(isStarred = true)
                            applied++
                        }
                        ACTION_PIN_OFFLINE -> {
                            val validSrc = localSourcePath
                                ?.takeIf { path -> File(path).let { it.isFile && it.length() > 0L } }
                            val pinnedPath = if (validSrc != null) {
                                offlinePinStore.pinFile(
                                    chatId = currentFile.chatId,
                                    messageId = currentFile.messageId,
                                    sourcePath = validSrc,
                                    fileName = currentFile.fileName,
                                )
                            } else {
                                null
                            }
                            if (pinnedPath == null) {
                                fileCacheDao.setPinnedOffline(currentFile.chatId, currentFile.messageId, true)
                            }
                            currentFile = currentFile.copy(isPinnedOffline = true)
                            applied++
                        }
                        ACTION_TAG -> {
                            val tag = rule.actionTarget.trim()
                            if (tag.isNotEmpty()) {
                                val existingParts = currentFile.userNote
                                    ?.split(',')
                                    ?.map { it.trim() }
                                    ?.filter { it.isNotEmpty() }
                                    .orEmpty()
                                val updatedNote = if (existingParts.any { it.equals(tag, ignoreCase = true) }) {
                                    existingParts.joinToString(", ")
                                } else {
                                    (existingParts + tag).joinToString(", ")
                                }
                                if (updatedNote != currentFile.userNote) {
                                    fileCacheDao.updateUserNote(currentFile.chatId, currentFile.messageId, updatedNote)
                                    cloudSyncManager.noteUserNoteChanged(
                                        currentFile.chatId,
                                        currentFile.messageId,
                                        updatedNote,
                                    )
                                    currentFile = currentFile.copy(userNote = updatedNote)
                                }
                                applied++
                            }
                        }
                        ACTION_MOVE_TO_FOLDER -> {
                            val targetChatId = rule.actionTarget.trim().toLongOrNull()
                            if (targetChatId != null && targetChatId != 0L && targetChatId != currentFile.chatId) {
                                val newMsgId = telegramClient.moveFile(
                                    fromChatId = currentFile.chatId,
                                    messageId = currentFile.messageId,
                                    toChatId = targetChatId,
                                )
                                if (newMsgId != 0L) {
                                    if (currentFile.isPinnedOffline) {
                                        val pinnedOld = offlinePinStore.getPinnedFilePathSync(
                                            currentFile.chatId,
                                            currentFile.messageId,
                                        )
                                        if (pinnedOld != null) {
                                            offlinePinStore.pinFile(
                                                chatId = targetChatId,
                                                messageId = newMsgId,
                                                sourcePath = pinnedOld,
                                                fileName = currentFile.fileName,
                                            )
                                        }
                                        offlinePinStore.unpinFile(currentFile.chatId, currentFile.messageId)
                                    }
                                    fileCacheDao.deleteById(currentFile.chatId, currentFile.messageId)
                                    val movedThumb = if (
                                        currentFile.isEncryptedVault ||
                                        BackupCrypto.isEncryptedFileName(currentFile.fileName)
                                    ) {
                                        mediaThumbnailCache.migrateOrCloneEncryptedThumb(
                                            oldChatId = currentFile.chatId,
                                            oldMessageId = currentFile.messageId,
                                            newChatId = targetChatId,
                                            newMessageId = newMsgId,
                                            deleteOld = true,
                                        ) ?: currentFile.thumbnailPath
                                    } else {
                                        currentFile.thumbnailPath
                                    }
                                    val moved = currentFile.copy(
                                        chatId = targetChatId,
                                        messageId = newMsgId,
                                        thumbnailPath = movedThumb,
                                    )
                                    fileCacheDao.upsertAll(listOf(moved))
                                    cloudSyncManager.schedulePushMetadata()
                                    currentFile = moved
                                    applied++
                                }
                            }
                        }
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (t: Throwable) {
                    Log.w("SmartRulesEngine: rule ${rule.id} failed", t)
                }
            }
            applied
        }

    companion object {
        const val TRIGGER_UPLOAD_COMPLETE = "UPLOAD_COMPLETE"
        const val TRIGGER_NEW_MEDIA = "NEW_MEDIA"
        const val ACTION_STAR = "STAR"
        const val ACTION_PIN_OFFLINE = "PIN_OFFLINE"
        const val ACTION_MOVE_TO_FOLDER = "MOVE_TO_FOLDER"
        const val ACTION_TAG = "TAG"

        fun matches(rule: SmartRuleEntity, file: FileCacheEntity): Boolean {
            if (!rule.enabled) return false
            val tokens = rule.conditionPattern
                .split(',', ' ')
                .map { it.trim() }
                .filter { it.isNotEmpty() }
            if (tokens.isEmpty()) return false
            val name = file.fileName.removeSuffix(".tgenc").lowercase(Locale.US)
            val ext = name.substringAfterLast('.', "")
            val mime = file.mimeType.orEmpty().lowercase(Locale.US)
            val tags = listOf(file.aiTags, file.ocrText, file.userNote)
                .mapNotNull { it?.trim()?.takeIf(String::isNotEmpty) }
                .joinToString(" ")
                .lowercase(Locale.US)

            return tokens.all { token ->
                val lower = token.lowercase(Locale.US)
                when {
                    lower.startsWith("ext:") -> {
                        val wants = lower.removePrefix("ext:").split('|').map { it.trim().trimStart('.') }
                        ext.isNotEmpty() && ext in wants
                    }
                    lower.startsWith("name:") -> {
                        val pat = lower.removePrefix("name:")
                        val regex = globToRegex(pat)
                        regex.containsMatchIn(name)
                    }
                    lower.startsWith("mime:") -> {
                        val pat = lower.removePrefix("mime:")
                        if (pat.endsWith("/*")) mime.startsWith(pat.removeSuffix("*")) else mime == pat
                    }
                    lower.startsWith("tag:") -> {
                        val want = lower.removePrefix("tag:")
                        tags.contains(want) || name.contains(want)
                    }
                    lower.startsWith("size:>") -> {
                        val threshold = parseSizeBytes(lower.removePrefix("size:>")) ?: return@all false
                        file.fileSize > threshold
                    }
                    lower.startsWith("size:<") -> {
                        val threshold = parseSizeBytes(lower.removePrefix("size:<")) ?: return@all false
                        file.fileSize < threshold
                    }
                    else -> name.contains(lower) || tags.contains(lower)
                }
            }
        }

        private fun globToRegex(pattern: String): Regex {
            val sb = StringBuilder()
            for (ch in pattern) {
                when (ch) {
                    '*' -> sb.append(".*")
                    '?' -> sb.append('.')
                    else -> sb.append(Regex.escape(ch.toString()))
                }
            }
            return Regex(sb.toString(), RegexOption.IGNORE_CASE)
        }

        private fun parseSizeBytes(raw: String): Long? {
            val clean = raw.trim().lowercase(Locale.US)
            val num = clean.takeWhile { it.isDigit() }.toLongOrNull() ?: return null
            val unit = clean.dropWhile { it.isDigit() }
            return when (unit) {
                "b", "" -> num
                "kb" -> num * 1024L
                "mb" -> num * 1024L * 1024L
                "gb" -> num * 1024L * 1024L * 1024L
                else -> null
            }
        }
    }
}
