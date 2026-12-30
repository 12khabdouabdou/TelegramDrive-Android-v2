package com.tgdrive.core.download

import android.content.Context
import com.tgdrive.core.common.DefaultDispatchersProvider
import com.tgdrive.core.common.DispatchersProvider
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Process-wide live and persisted upload queue tracker shared by [UploadManager],
 * [TransferKeepAliveWorker], `FolderScreen`, and the unified Transfers tab.
 */
@Singleton
class UploadTracker @Inject constructor(
    @ApplicationContext private val ctx: Context,
    private val queueStore: UploadQueueStore,
    dispatchers: DispatchersProvider,
) {
    /** Secondary constructor kept for existing JVM unit tests. */
    constructor(ctx: Context) : this(
        ctx = ctx,
        queueStore = createTestQueueStore(ctx),
        dispatchers = DefaultDispatchersProvider(),
    )

    private val persistScope = CoroutineScope(SupervisorJob() + dispatchers.io)
    private val persistLock = Any()
    private val persistChannel = kotlinx.coroutines.channels.Channel<List<UploadItem>>(
        kotlinx.coroutines.channels.Channel.CONFLATED,
    )
    private val _state = MutableStateFlow(UploadQueueState())
    val state: StateFlow<UploadQueueState> = _state.asStateFlow()

    private data class SpeedSample(var lastMs: Long, var lastBytes: Long, var smoothedBps: Long)
    private data class ProgressPersistMark(var lastMs: Long, var lastProgress: Float)

    private val samples = ConcurrentHashMap<String, SpeedSample>()
    private val lastEmitMs = ConcurrentHashMap<String, Long>()
    private val lastPersistMark = ConcurrentHashMap<String, ProgressPersistMark>()

    init {
        restoreFromStore()
        persistScope.launch {
            for (snapshot in persistChannel) {
                synchronized(persistLock) { queueStore.save(snapshot) }
            }
        }
    }

    internal fun restoreFromStore() {
        val restored = runCatching { queueStore.load() }.getOrDefault(emptyList())
        if (restored.isEmpty()) return
        _state.update { cur ->
            if (cur.items.isEmpty()) {
                cur.copy(items = restored)
            } else {
                val existingIds = cur.items.mapTo(HashSet()) { it.id }
                cur.copy(items = cur.items + restored.filterNot { it.id in existingIds })
            }
        }
    }

    fun beginUpload(id: String, chatId: Long, fileName: String, totalBytes: Long) {
        start(
            id = id,
            chatId = chatId,
            fileName = fileName,
            totalBytes = totalBytes,
            status = UploadStatus.UPLOADING,
        )
    }

    fun start(
        id: String,
        fileName: String,
        totalBytes: Long,
        chatId: Long = 0L,
        status: UploadStatus = UploadStatus.QUEUED,
        statusDetail: String? = null,
        isEncrypted: Boolean = false,
        canCancel: Boolean = true,
    ) {
        val now = System.currentTimeMillis()
        samples[id] = SpeedSample(lastMs = now, lastBytes = 0L, smoothedBps = 0L)
        lastPersistMark[id] = ProgressPersistMark(lastMs = now, lastProgress = 0f)
        val item = UploadItem(
            id = id,
            chatId = chatId,
            fileName = fileName,
            totalBytes = totalBytes.coerceAtLeast(0L),
            uploadedBytes = 0L,
            progress = 0f,
            status = status,
            statusDetail = statusDetail,
            isEncrypted = isEncrypted,
            canCancel = canCancel,
            canRetry = false,
            startedAtMs = now,
        )
        _state.update { cur ->
            cur.copy(items = cur.items.filterNot { it.id == id } + item)
        }
        persistNow(asyncIfMain = true)
        if (status.isActive) {
            runCatching { TransferKeepAliveWorker.ensureRunning(ctx) }
        }
    }

    /**
     * Merges durable [pending_uploads] rows restored by [UploadManager] into tracker state
     * without discarding already-loaded terminal history (`DONE` / `FAILED` / `CANCELLED`).
     */
    fun upsertRestoredPending(item: UploadItem) {
        samples.remove(item.id)
        lastEmitMs.remove(item.id)
        _state.update { cur ->
            val existing = cur.items.firstOrNull { it.id == item.id }
            val updatedList = if (existing == null) {
                cur.items + item
            } else {
                cur.items.map {
                    if (it.id != item.id) {
                        it
                    } else {
                        item.copy(
                            uploadedBytes = existing.uploadedBytes.coerceAtLeast(item.uploadedBytes),
                            progress = existing.progress.coerceAtLeast(item.progress),
                            startedAtMs = existing.startedAtMs.coerceAtMost(item.startedAtMs),
                        )
                    }
                }
            }
            cur.copy(items = updatedList)
        }
        persistNow(asyncIfMain = false)
    }

    fun updatePhase(
        id: String,
        status: UploadStatus,
        detail: String? = null,
        progress: Float? = null,
        totalBytes: Long? = null,
        fileName: String? = null,
        isEncrypted: Boolean? = null,
    ) {
        var prevStatus: UploadStatus? = null
        if (status == UploadStatus.UPLOADING) {
            samples.computeIfAbsent(id) {
                SpeedSample(lastMs = System.currentTimeMillis(), lastBytes = 0L, smoothedBps = 0L)
            }
        }
        _state.update { cur ->
            cur.copy(
                items = cur.items.map { item ->
                    if (item.id != id) {
                        item
                    } else if (
                        item.status == UploadStatus.CANCELLED ||
                        item.status == UploadStatus.PAUSED ||
                        item.status == UploadStatus.DONE
                    ) {
                        prevStatus = item.status
                        item
                    } else {
                        prevStatus = item.status
                        item.copy(
                            status = status,
                            statusDetail = detail,
                            progress = progress?.coerceIn(0f, 1f) ?: item.progress,
                            totalBytes = totalBytes?.coerceAtLeast(0L) ?: item.totalBytes,
                            fileName = fileName ?: item.fileName,
                            isEncrypted = isEncrypted ?: item.isEncrypted,
                            errorMessage = if (status.isActive) null else item.errorMessage,
                            canCancel = status.isActive,
                            canRetry = status == UploadStatus.FAILED || status == UploadStatus.CANCELLED,
                        )
                    }
                },
            )
        }
        if (prevStatus != null && prevStatus != status) {
            persistNow(asyncIfMain = false)
        }
    }

    fun updateProgress(id: String, sentBytes: Long, totalBytes: Long) {
        val now = System.currentTimeMillis()
        val safeTotal = totalBytes.coerceAtLeast(0L)
        val safeSent = sentBytes.coerceAtLeast(0L)
        val prevSample = samples[id]
        var speedBps = prevSample?.smoothedBps ?: 0L
        if (prevSample != null) {
            val dt = now - prevSample.lastMs
            val db = safeSent - prevSample.lastBytes
            if (dt >= 400L && db >= 0L) {
                val instant = (db * 1000L) / dt.coerceAtLeast(1L)
                speedBps = if (speedBps == 0L) instant else (speedBps * 7L + instant * 3L) / 10L
                prevSample.lastMs = now
                prevSample.lastBytes = safeSent
                prevSample.smoothedBps = speedBps
            }
        }
        val remaining = (safeTotal - safeSent).coerceAtLeast(0L)
        val isFinalizing = safeTotal > 1L && safeSent == safeTotal - 1L
        val prevEmit = lastEmitMs[id] ?: 0L
        if (now - prevEmit < PROGRESS_EMIT_INTERVAL_MS &&
            !isFinalizing &&
            safeSent in 1L until safeTotal
        ) {
            return
        }
        lastEmitMs[id] = now
        val etaSeconds =
            if (!isFinalizing && speedBps > 0L && safeTotal > 0L && remaining > 0L) {
                remaining / speedBps
            } else {
                null
            }
        val progress = when {
            safeTotal <= 0L -> 0f
            isFinalizing -> 0.98f
            safeSent >= safeTotal -> 1f
            else -> (safeSent.toFloat() / safeTotal.toFloat()).coerceIn(0f, 0.97f)
        }

        _state.update { cur ->
            cur.copy(
                items = cur.items.map { item ->
                    if (item.id != id) {
                        item
                    } else if (
                        item.status == UploadStatus.CANCELLED ||
                        item.status == UploadStatus.PAUSED ||
                        item.status == UploadStatus.DONE
                    ) {
                        item
                    } else {
                        item.copy(
                            status = UploadStatus.UPLOADING,
                            statusDetail = if (isFinalizing) {
                                "Finalizing on Telegram…"
                            } else {
                                item.statusDetail?.takeUnless { it == "Finalizing on Telegram…" }
                            },
                            uploadedBytes = safeSent,
                            totalBytes = if (safeTotal > 0L) safeTotal else item.totalBytes,
                            progress = progress,
                            speedBytesPerSec = speedBps,
                            etaSeconds = etaSeconds,
                            canCancel = true,
                            canRetry = false,
                        )
                    }
                },
            )
        }
        val mark = lastPersistMark[id]
        val shouldPersist = mark == null ||
            now - mark.lastMs >= PROGRESS_PERSIST_INTERVAL_MS ||
            kotlin.math.abs(progress - mark.lastProgress) >= PROGRESS_PERSIST_DELTA
        if (shouldPersist) {
            lastPersistMark[id] = ProgressPersistMark(lastMs = now, lastProgress = progress)
            persistAsync()
        }
    }

    fun completeUpload(id: String, detail: String? = null) {
        samples.remove(id)
        lastEmitMs.remove(id)
        lastPersistMark.remove(id)
        _state.update { cur ->
            cur.copy(
                items = cur.items.map { item ->
                    if (item.id != id) {
                        item
                    } else {
                        item.copy(
                            uploadedBytes = item.totalBytes,
                            progress = 1f,
                            speedBytesPerSec = 0L,
                            etaSeconds = null,
                            status = UploadStatus.DONE,
                            statusDetail = detail ?: item.statusDetail?.takeUnless { it == "Finalizing on Telegram…" },
                            errorMessage = null,
                            canCancel = false,
                            canRetry = false,
                        )
                    }
                },
            )
        }
        persistNow(asyncIfMain = false)
    }

    fun failUpload(id: String, message: String?) {
        markFailed(id = id, message = message, canRetry = true)
    }

    fun markFailed(id: String, message: String?, canRetry: Boolean = true) {
        samples.remove(id)
        lastEmitMs.remove(id)
        lastPersistMark.remove(id)
        _state.update { cur ->
            cur.copy(
                items = cur.items.map { item ->
                    if (item.id != id) {
                        item
                    } else {
                        item.copy(
                            speedBytesPerSec = 0L,
                            etaSeconds = null,
                            status = UploadStatus.FAILED,
                            statusDetail = null,
                            errorMessage = message,
                            canCancel = false,
                            canRetry = canRetry,
                        )
                    }
                },
            )
        }
        persistNow(asyncIfMain = false)
    }

    fun markPaused(id: String, detail: String = "Paused", canRetry: Boolean = true) {
        samples.remove(id)
        lastEmitMs.remove(id)
        lastPersistMark.remove(id)
        _state.update { cur ->
            cur.copy(
                items = cur.items.map { item ->
                    if (item.id != id) {
                        item
                    } else {
                        item.copy(
                            speedBytesPerSec = 0L,
                            etaSeconds = null,
                            status = UploadStatus.PAUSED,
                            statusDetail = detail,
                            errorMessage = null,
                            canCancel = true,
                            canRetry = canRetry,
                        )
                    }
                },
            )
        }
        persistNow(asyncIfMain = false)
    }

    fun markCancelled(id: String, canRetry: Boolean = false) {
        samples.remove(id)
        lastEmitMs.remove(id)
        lastPersistMark.remove(id)
        _state.update { cur ->
            cur.copy(
                items = cur.items.map { item ->
                    if (item.id != id) {
                        item
                    } else {
                        item.copy(
                            speedBytesPerSec = 0L,
                            etaSeconds = null,
                            status = UploadStatus.CANCELLED,
                            statusDetail = "Cancelled",
                            errorMessage = null,
                            canCancel = false,
                            canRetry = canRetry,
                        )
                    }
                },
            )
        }
        persistNow(asyncIfMain = false)
    }

    fun dismiss(id: String) {
        samples.remove(id)
        lastEmitMs.remove(id)
        lastPersistMark.remove(id)
        _state.update { cur -> cur.copy(items = cur.items.filterNot { it.id == id }) }
        persistNow(asyncIfMain = false)
    }

    fun clearCompleted() {
        lastEmitMs.clear()
        lastPersistMark.clear()
        _state.update { cur ->
            cur.copy(items = cur.items.filter { it.status.isInQueue })
        }
        persistNow(asyncIfMain = false)
    }

    fun clearAll() {
        samples.clear()
        lastEmitMs.clear()
        lastPersistMark.clear()
        _state.value = UploadQueueState()
        persistNow(asyncIfMain = false)
    }

    private fun persistAsync() {
        persistChannel.trySend(_state.value.items)
    }

    private fun persistNow(asyncIfMain: Boolean) {
        val snapshot = _state.value.items
        if (asyncIfMain && isMainThread()) {
            persistChannel.trySend(snapshot)
        } else {
            synchronized(persistLock) { queueStore.save(snapshot) }
        }
    }

    private fun isMainThread(): Boolean =
        runCatching { android.os.Looper.getMainLooper().isCurrentThread }.getOrDefault(false)

    private companion object {
        const val PROGRESS_EMIT_INTERVAL_MS = 150L
        const val PROGRESS_PERSIST_INTERVAL_MS = 3_000L
        const val PROGRESS_PERSIST_DELTA = 0.05f

        private fun createTestQueueStore(ctx: Context): UploadQueueStore {
            val baseDir = ctx.filesDir?.takeIf { runCatching { it.path }.getOrNull() != null }
                ?: ctx.cacheDir?.takeIf { runCatching { it.path }.getOrNull() != null }
                ?: File("build/tmp")
            return UploadQueueStore.createForTest(File(baseDir, "upload_queue.json"))
        }
    }
}

data class UploadItem(
    val id: String,
    val chatId: Long,
    val fileName: String,
    val totalBytes: Long = 0L,
    val uploadedBytes: Long = 0L,
    val progress: Float = 0f,
    val speedBytesPerSec: Long = 0L,
    val etaSeconds: Long? = null,
    val status: UploadStatus = UploadStatus.UPLOADING,
    val errorMessage: String? = null,
    val startedAtMs: Long = System.currentTimeMillis(),
    val statusDetail: String? = null,
    val isEncrypted: Boolean = false,
    val canCancel: Boolean = true,
    val canRetry: Boolean = false,
)

enum class UploadStatus {
    QUEUED,
    PREPARING,
    PACKING,
    ENCRYPTING,
    UPLOADING,
    PAUSED,
    DONE,
    FAILED,
    CANCELLED,
    ;

    val isActive: Boolean
        get() = this == QUEUED ||
            this == PREPARING ||
            this == PACKING ||
            this == ENCRYPTING ||
            this == UPLOADING

    val isInQueue: Boolean
        get() = isActive || this == PAUSED
}

data class UploadQueueState(
    val items: List<UploadItem> = emptyList(),
)
