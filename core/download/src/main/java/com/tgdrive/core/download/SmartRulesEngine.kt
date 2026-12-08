package com.tgdrive.core.download

import com.tgdrive.core.common.DispatchersProvider
import com.tgdrive.core.common.Log
import com.tgdrive.core.common.SmartRuleAction
import com.tgdrive.core.common.SmartRuleTrigger
import com.tgdrive.core.db.dao.FileCacheDao
import com.tgdrive.core.db.dao.SmartRuleDao
import com.tgdrive.core.db.entity.FileCacheEntity
import com.tgdrive.core.db.entity.SmartRuleEntity
import com.tgdrive.core.download.sync.CloudSyncManager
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
    private val fileTransferOps: FileTransferOps,
    private val cloudSyncManager: CloudSyncManager,
    private val dispatchers: DispatchersProvider,
) {
    data class RulePreviewResult(
        val matchedCount: Int,
        val sampleNames: List<String>,
    )

    enum class PatternValidationError {
        EMPTY,
        MISSING_EXT,
        MISSING_NAME,
        MISSING_MIME,
        MISSING_TAG,
        INVALID_SIZE_OPERATOR,
        INVALID_SIZE_VALUE,
    }

    suspend fun evaluateAndApply(
        file: FileCacheEntity,
        localSourcePath: String? = null,
        triggerKind: String = TRIGGER_UPLOAD_COMPLETE,
    ): Int =
        withContext(dispatchers.io) {
            val enabled = runCatching { smartRuleDao.getEnabled() }.getOrDefault(emptyList())
            if (enabled.isEmpty()) return@withContext 0
            var applied = 0
            var currentFile = file
            for (rule in enabled) {
                if (!matches(rule, currentFile, triggerKind)) continue
                val (updated, didApply) = applySingleRule(rule, currentFile, localSourcePath)
                currentFile = updated
                if (didApply) applied++
            }
            applied
        }

    /**
     * Dry-run preview of how many cached library items match [conditionPattern], returning up
     * to [sampleLimit] matching filenames.
     */
    suspend fun previewMatches(
        conditionPattern: String,
        sampleLimit: Int = 5,
    ): RulePreviewResult {
        if (validatePatternError(conditionPattern) != null) return RulePreviewResult(0, emptyList())
        val allFiles = withContext(dispatchers.io) { fileCacheDao.getAll() }
        return withContext(dispatchers.default) {
            val synthetic = SmartRuleEntity(
                id = "preview",
                name = "preview",
                triggerKind = TRIGGER_UPLOAD_COMPLETE,
                conditionPattern = conditionPattern.trim(),
                actionKind = ACTION_STAR,
                actionTarget = "",
                enabled = true,
                createdAtMs = 0L,
            )
            var matched = 0
            val samples = ArrayList<String>(sampleLimit.coerceAtLeast(0))
            for (item in allFiles) {
                if (matches(synthetic, item, triggerKind = null)) {
                    matched++
                    if (samples.size < sampleLimit) {
                        samples += item.fileName
                    }
                }
            }
            RulePreviewResult(matchedCount = matched, sampleNames = samples)
        }
    }

    /**
     * Executes [rule] retroactively across all currently cached library items and returns
     * how many files had an action applied.
     */
    suspend fun runRuleOnExistingLibrary(rule: SmartRuleEntity): Int =
        withContext(dispatchers.io) {
            if (validatePatternError(rule.conditionPattern) != null) return@withContext 0
            val allFiles = fileCacheDao.getAll()
            val activeRule = rule.copy(enabled = true)
            var applied = 0
            for (file in allFiles) {
                if (!matches(activeRule, file, triggerKind = null)) continue
                val (_, didApply) = applySingleRule(activeRule, file, localSourcePath = null)
                if (didApply) applied++
            }
            applied
        }

    private suspend fun applySingleRule(
        rule: SmartRuleEntity,
        currentFile: FileCacheEntity,
        localSourcePath: String?,
    ): Pair<FileCacheEntity, Boolean> {
        val action = SmartRuleAction.fromRaw(rule.actionKind) ?: return currentFile to false
        return try {
            when (action) {
                SmartRuleAction.STAR -> {
                    fileCacheDao.setStarred(currentFile.chatId, currentFile.messageId, true)
                    cloudSyncManager.noteStarChanged(currentFile.chatId, currentFile.messageId, true)
                    currentFile.copy(isStarred = true) to true
                }
                SmartRuleAction.PIN_OFFLINE -> {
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
                    currentFile.copy(isPinnedOffline = true) to true
                }
                SmartRuleAction.TAG -> {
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
                        val next = if (updatedNote != currentFile.userNote) {
                            fileCacheDao.updateUserNote(currentFile.chatId, currentFile.messageId, updatedNote)
                            cloudSyncManager.noteUserNoteChanged(
                                currentFile.chatId,
                                currentFile.messageId,
                                updatedNote,
                            )
                            currentFile.copy(userNote = updatedNote)
                        } else {
                            currentFile
                        }
                        next to true
                    } else {
                        currentFile to false
                    }
                }
                SmartRuleAction.MOVE_TO_FOLDER -> {
                    val targetChatId = rule.actionTarget.trim().toLongOrNull()
                    if (targetChatId != null && targetChatId != 0L && targetChatId != currentFile.chatId) {
                        when (val result = fileTransferOps.moveFile(currentFile, targetChatId)) {
                            is FileTransferOps.TransferResult.Success -> result.resultEntity to true
                            is FileTransferOps.TransferResult.Rejected -> {
                                Log.w("SmartRulesEngine: rule ${rule.id} move rejected: ${result.reason}")
                                currentFile to false
                            }
                            is FileTransferOps.TransferResult.Failed -> {
                                Log.w("SmartRulesEngine: rule ${rule.id} move failed: ${result.message}")
                                currentFile to false
                            }
                        }
                    } else {
                        currentFile to false
                    }
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (t: Throwable) {
            Log.w("SmartRulesEngine: rule ${rule.id} failed", t)
            currentFile to false
        }
    }

    companion object {
        const val TRIGGER_UPLOAD_COMPLETE = "UPLOAD_COMPLETE"
        const val TRIGGER_NEW_MEDIA = "NEW_MEDIA"
        const val ACTION_STAR = "STAR"
        const val ACTION_PIN_OFFLINE = "PIN_OFFLINE"
        const val ACTION_MOVE_TO_FOLDER = "MOVE_TO_FOLDER"
        const val ACTION_TAG = "TAG"

        fun validatePatternError(conditionPattern: String): PatternValidationError? {
            val tokens = conditionPattern
                .split(',', ' ')
                .map { it.trim() }
                .filter { it.isNotEmpty() }
            if (tokens.isEmpty()) return PatternValidationError.EMPTY
            for (token in tokens) {
                val lower = token.lowercase(Locale.US)
                when {
                    lower.startsWith("ext:") -> {
                        val wants = lower.removePrefix("ext:")
                            .split('|')
                            .map { it.trim().trimStart('.') }
                            .filter { it.isNotEmpty() }
                        if (wants.isEmpty()) return PatternValidationError.MISSING_EXT
                    }
                    lower.startsWith("name:") -> {
                        if (lower.removePrefix("name:").isBlank()) return PatternValidationError.MISSING_NAME
                    }
                    lower.startsWith("mime:") -> {
                        if (lower.removePrefix("mime:").isBlank()) return PatternValidationError.MISSING_MIME
                    }
                    lower.startsWith("tag:") -> {
                        if (lower.removePrefix("tag:").isBlank()) return PatternValidationError.MISSING_TAG
                    }
                    lower.startsWith("size:>") -> {
                        if (parseSizeBytes(lower.removePrefix("size:>")) == null) {
                            return PatternValidationError.INVALID_SIZE_VALUE
                        }
                    }
                    lower.startsWith("size:<") -> {
                        if (parseSizeBytes(lower.removePrefix("size:<")) == null) {
                            return PatternValidationError.INVALID_SIZE_VALUE
                        }
                    }
                    lower.startsWith("size:") -> {
                        return PatternValidationError.INVALID_SIZE_OPERATOR
                    }
                }
            }
            return null
        }

        fun matches(
            rule: SmartRuleEntity,
            file: FileCacheEntity,
            triggerKind: String? = null,
        ): Boolean {
            if (!rule.enabled) return false
            if (triggerKind != null) {
                val expectedTrigger = SmartRuleTrigger.fromRaw(triggerKind) ?: SmartRuleTrigger.UPLOAD_COMPLETE
                val ruleTrigger = SmartRuleTrigger.fromRaw(rule.triggerKind) ?: SmartRuleTrigger.UPLOAD_COMPLETE
                if (ruleTrigger != expectedTrigger) return false
            }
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
