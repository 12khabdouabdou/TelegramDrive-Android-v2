package com.tgdrive.core.download

import android.content.Context
import com.tgdrive.core.common.DispatchersProvider
import com.tgdrive.core.common.Log
import com.tgdrive.core.db.dao.FileCacheDao
import com.tgdrive.core.db.dao.TrashEntryDao
import com.tgdrive.core.db.entity.FileCacheEntity
import com.tgdrive.core.db.entity.TrashEntryEntity
import com.tgdrive.core.download.sync.CloudSyncManager
import com.tgdrive.core.telegram.ChunkedFileManifest
import com.tgdrive.core.telegram.TelegramClient
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong
import javax.inject.Inject
import javax.inject.Singleton

data class BulkDeleteProgress(
    val id: Long,
    val chatId: Long,
    val label: String,
    val completed: Int,
    val total: Int,
    val permanent: Boolean,
)

data class BulkDeleteCompletion(
    val id: Long,
    val chatId: Long,
    val label: String,
    val deletedCount: Int,
    val totalCount: Int,
    val permanent: Boolean,
    val trashedEntries: List<TrashEntryEntity> = emptyList(),
    val error: String? = null,
)

/**
 * Application-scoped manager for bulk file/subfolder deletions and virtual-path renames.
 * Runs independently of any screen ViewModel lifecycle so navigating back to Home or
 * backgrounding the app does not cancel in-flight 1,600+ item operations.
 */
@Singleton
class BulkDeleteManager
    @Inject
    constructor(
        @ApplicationContext private val appContext: Context,
        private val telegramClient: TelegramClient,
        private val fileCacheDao: FileCacheDao,
        private val trashEntryDao: TrashEntryDao,
        private val offlinePinStore: OfflinePinStore,
        private val cloudSyncManager: CloudSyncManager,
        private val dispatchers: DispatchersProvider,
    ) {
        private val scope = CoroutineScope(SupervisorJob() + dispatchers.io)
        private val nextJobId = AtomicLong(0L)
        private val runningJobs = ConcurrentHashMap<Long, Job>()

        private val _activeJobs = MutableStateFlow<List<BulkDeleteProgress>>(emptyList())
        val activeJobs: StateFlow<List<BulkDeleteProgress>> = _activeJobs.asStateFlow()

        private val _completions = MutableSharedFlow<BulkDeleteCompletion>(
            extraBufferCapacity = 32,
            onBufferOverflow = BufferOverflow.DROP_OLDEST,
        )
        val completions: SharedFlow<BulkDeleteCompletion> = _completions.asSharedFlow()

        fun enqueueDelete(
            chatId: Long,
            label: String,
            targets: List<FileCacheEntity>,
            permanent: Boolean,
        ): Long {
            val jobId = nextJobId.incrementAndGet()
            if (targets.isEmpty()) {
                _completions.tryEmit(
                    BulkDeleteCompletion(
                        id = jobId,
                        chatId = chatId,
                        label = label,
                        deletedCount = 0,
                        totalCount = 0,
                        permanent = permanent,
                    ),
                )
                return jobId
            }

            _activeJobs.update { current ->
                current + BulkDeleteProgress(
                    id = jobId,
                    chatId = chatId,
                    label = label,
                    completed = 0,
                    total = targets.size,
                    permanent = permanent,
                )
            }
            runCatching { TransferKeepAliveWorker.ensureRunning(appContext) }

            val job = scope.launch {
                try {
                    if (!permanent) {
                        val now = System.currentTimeMillis()
                        for (item in targets) {
                            val manifestJson = item.chunkManifestJson
                            if (!manifestJson.isNullOrBlank()) {
                                cloudSyncManager.noteChunkManifestRecorded(
                                    chatId = item.chatId,
                                    messageId = item.messageId,
                                    manifestJson = manifestJson,
                                    cryptoVersion = item.cryptoVersion,
                                    schedulePush = false,
                                )
                            }
                        }
                        val trashedAll = targets.map { item ->
                            TrashEntryEntity(
                                messageId = item.messageId,
                                chatId = item.chatId,
                                fileName = item.fileName,
                                fileSize = item.fileSize,
                                mimeType = item.mimeType,
                                thumbnailPath = item.thumbnailPath,
                                remoteId = item.remoteId,
                                originalDate = item.date,
                                isStarred = item.isStarred,
                                deletedAt = now,
                            )
                        }
                        var doneCount = 0
                        for (chunk in trashedAll.chunked(250)) {
                            trashEntryDao.upsertAll(chunk)
                            fileCacheDao.deleteByIds(chatId, chunk.map { it.messageId })
                            runCatching { cloudSyncManager.onFilesDeleted(chatId, chunk.map { it.messageId }, permanent = false) }
                            doneCount += chunk.size
                            updateProgress(jobId, doneCount)
                        }
                        cloudSyncManager.schedulePushMetadata()
                        _completions.tryEmit(
                            BulkDeleteCompletion(
                                id = jobId,
                                chatId = chatId,
                                label = label,
                                deletedCount = trashedAll.size,
                                totalCount = targets.size,
                                permanent = false,
                                trashedEntries = trashedAll,
                            ),
                        )
                    } else {
                        var deletedCount = 0
                        var lastErr: String? = null
                        val chunks = targets.chunked(100)
                        for ((idx, chunk) in chunks.withIndex()) {
                            val succeeded = ArrayList<FileCacheEntity>(chunk.size)
                            val batchAllMsgIds = chunk.flatMap { allMessageIdsFor(it) }.distinct()
                            try {
                                for (msgSlice in batchAllMsgIds.chunked(100)) {
                                    telegramClient.deleteMessages(chatId, msgSlice)
                                }
                                succeeded.addAll(chunk)
                            } catch (e: CancellationException) {
                                throw e
                            } catch (t: Throwable) {
                                lastErr = t.message
                                val waitSec = parseBulkDeleteFloodWaitSec(t.message)
                                val recoveredBatch = if (waitSec != null && waitSec in 1..60) {
                                    delay((waitSec + 1L) * 1000L)
                                    try {
                                        for (msgSlice in batchAllMsgIds.chunked(100)) {
                                            telegramClient.deleteMessages(chatId, msgSlice)
                                        }
                                        succeeded.addAll(chunk)
                                        true
                                    } catch (eRetry: CancellationException) {
                                        throw eRetry
                                    } catch (tRetry: Throwable) {
                                        lastErr = tRetry.message
                                        false
                                    }
                                } else {
                                    false
                                }
                                if (!recoveredBatch) {
                                    Log.w("BulkDeleteManager: batch delete failed (${chunk.size}), trying itemwise", t)
                                    for (item in chunk) {
                                        val itemMsgIds = allMessageIdsFor(item)
                                        try {
                                            deleteMessageIdsForItem(chatId, itemMsgIds)
                                            succeeded.add(item)
                                        } catch (e2: CancellationException) {
                                            throw e2
                                        } catch (t2: Throwable) {
                                            lastErr = t2.message
                                            val itemWait = parseBulkDeleteFloodWaitSec(t2.message)
                                            if (itemWait != null && itemWait in 1..60) {
                                                delay((itemWait + 1L) * 1000L)
                                                try {
                                                    deleteMessageIdsForItem(chatId, itemMsgIds)
                                                    succeeded.add(item)
                                                } catch (e3: CancellationException) {
                                                    throw e3
                                                } catch (t3: Throwable) {
                                                    lastErr = t3.message
                                                    Log.w("BulkDeleteManager: failed msg=${item.messageId}", t3)
                                                }
                                            } else {
                                                Log.w("BulkDeleteManager: failed msg=${item.messageId}", t2)
                                            }
                                        }
                                    }
                                }
                            }
                            if (succeeded.isNotEmpty()) {
                                val deletedMsgIds = succeeded.flatMap { allMessageIdsFor(it) }.distinct()
                                fileCacheDao.deleteByIds(chatId, deletedMsgIds)
                                for (item in succeeded) {
                                    if (item.isPinnedOffline) {
                                        runCatching { offlinePinStore.unpinFile(chatId, item.messageId) }
                                    }
                                }
                                runCatching {
                                    cloudSyncManager.onFilesDeleted(
                                        chatId = chatId,
                                        messageIds = deletedMsgIds,
                                        permanent = true,
                                    )
                                }
                                deletedCount += succeeded.size
                            }
                            updateProgress(jobId, minOf(targets.size, (idx + 1) * 100))
                            if (idx < chunks.lastIndex) {
                                delay(120L)
                            }
                        }
                        cloudSyncManager.schedulePushMetadata()
                        _completions.tryEmit(
                            BulkDeleteCompletion(
                                id = jobId,
                                chatId = chatId,
                                label = label,
                                deletedCount = deletedCount,
                                totalCount = targets.size,
                                permanent = true,
                                error = lastErr,
                            ),
                        )
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (t: Throwable) {
                    Log.w("BulkDeleteManager: job=$jobId failed", t)
                    _completions.tryEmit(
                        BulkDeleteCompletion(
                            id = jobId,
                            chatId = chatId,
                            label = label,
                            deletedCount = 0,
                            totalCount = targets.size,
                            permanent = permanent,
                            error = t.message ?: "Delete failed",
                        ),
                    )
                } finally {
                    runningJobs.remove(jobId)
                    _activeJobs.update { current -> current.filterNot { it.id == jobId } }
                }
            }
            runningJobs[jobId] = job
            return jobId
        }

        fun enqueueRenameVirtualPath(
            chatId: Long,
            updates: List<FileCacheDao.VirtualPathUpdate>,
            onDone: (() -> Unit)? = null,
        ) {
            if (updates.isEmpty()) {
                onDone?.invoke()
                return
            }
            runCatching { TransferKeepAliveWorker.ensureRunning(appContext) }
            scope.launch {
                try {
                    updates.chunked(500).forEach { batch ->
                        fileCacheDao.updateVirtualPaths(batch)
                    }
                    cloudSyncManager.schedulePushMetadata()
                    onDone?.invoke()
                } catch (e: CancellationException) {
                    throw e
                } catch (t: Throwable) {
                    Log.w("BulkDeleteManager: rename updates failed for chat=$chatId", t)
                }
            }
        }

        fun cancelJob(jobId: Long) {
            runningJobs.remove(jobId)?.cancel()
            _activeJobs.update { current -> current.filterNot { it.id == jobId } }
        }

        fun cancelAll() {
            val jobs = runningJobs.values.toList()
            runningJobs.clear()
            _activeJobs.value = emptyList()
            jobs.forEach { it.cancel() }
        }

        private fun updateProgress(jobId: Long, completed: Int) {
            _activeJobs.update { current ->
                current.map { item ->
                    if (item.id == jobId) item.copy(completed = completed) else item
                }
            }
        }

        private fun allMessageIdsFor(item: FileCacheEntity): List<Long> {
            val parts = ChunkedFileManifest.fromJson(item.chunkManifestJson)?.parts?.map { it.messageId }.orEmpty()
            return (listOf(item.messageId) + parts).distinct()
        }

        private suspend fun deleteMessageIdsForItem(chatId: Long, messageIds: List<Long>) {
            if (messageIds.size <= 1) {
                telegramClient.deleteMessage(chatId, messageIds.first())
            } else {
                for (slice in messageIds.chunked(100)) {
                    telegramClient.deleteMessages(chatId, slice)
                }
            }
        }

        companion object {
            private val FLOOD_WAIT_REGEX = Regex("""FLOOD_WAIT_(\d+)""", RegexOption.IGNORE_CASE)
            private val RETRY_AFTER_REGEX = Regex("""retry[\s_-]*after[\s:=]*(\d+)""", RegexOption.IGNORE_CASE)

            internal fun parseBulkDeleteFloodWaitSec(message: String?): Int? {
                if (message.isNullOrBlank()) return null
                FLOOD_WAIT_REGEX.find(message)?.groupValues?.getOrNull(1)?.toIntOrNull()?.let { sec ->
                    if (sec > 0) return sec
                }
                RETRY_AFTER_REGEX.find(message)?.groupValues?.getOrNull(1)?.toIntOrNull()?.let { sec ->
                    if (sec > 0) return sec
                }
                return null
            }
        }
    }
