package com.tgdrive.core.download

import android.content.Context
import com.tgdrive.core.common.DispatchersProvider
import com.tgdrive.core.common.Log
import com.tgdrive.core.common.NetworkMonitor
import com.tgdrive.core.common.PublicDownloadsExporter
import com.tgdrive.core.datastore.AppPreferences
import com.tgdrive.core.db.dao.FileCacheDao
import com.tgdrive.core.telegram.AuthorizationState
import com.tgdrive.core.telegram.ChunkedFileManifest
import com.tgdrive.core.telegram.DownloadUpdate
import com.tgdrive.core.telegram.TelegramClient
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Process-wide download queue manager — Singleton.
 *
 * Uses composite `(chatId, messageId)` keys so identical message IDs across
 * different folders never collide, computes rolling speed/ETA, triggers
 * [TransferKeepAliveWorker] so background downloads survive process backgrounding,
 * and copies pinned downloads into [OfflinePinStore].
 */
@Singleton
class DownloadManager @Inject constructor(
    @ApplicationContext private val ctx: Context,
    private val telegramClient: TelegramClient,
    private val dispatchers: DispatchersProvider,
    private val offlinePinStore: OfflinePinStore,
    private val appPreferences: AppPreferences,
    private val networkMonitor: NetworkMonitor,
    private val queueStore: DownloadQueueStore,
    private val fileCacheDao: FileCacheDao,
) {
    private val scope = CoroutineScope(SupervisorJob() + dispatchers.io)
    private val dispatchLock = Any()
    private val jobs = ConcurrentHashMap<String, Job>()
    private val manuallyPausedKeys = ConcurrentHashMap.newKeySet<String>()
    private val lastNotifUpdateMs = java.util.concurrent.atomic.AtomicLong(0L)
    @Volatile private var dismissNotifJob: Job? = null

    @Volatile private var maxConcurrent: Int = 2
    @Volatile private var wifiOnlyEnabled: Boolean = false
    @Volatile private var autoSavePublic: Boolean = false

    private data class SpeedSample(var lastMs: Long, var lastBytes: Long, var smoothedBps: Long)
    private data class ProgressPersistMark(var lastMs: Long, var lastProgress: Float)
    private val speedSamples = ConcurrentHashMap<String, SpeedSample>()
    private val lastProgressEmitMs = ConcurrentHashMap<String, Long>()
    private val lastProgressPersistMark = ConcurrentHashMap<String, ProgressPersistMark>()
    private val persistSignal = Channel<Unit>(Channel.CONFLATED)

    private val _state = MutableStateFlow(DownloadQueueState())
    val state: StateFlow<DownloadQueueState> = _state.asStateFlow()

    private val downloadsDir: File by lazy {
        File(ctx.cacheDir, "downloads").apply { mkdirs() }
    }

    init {
        scope.launch(dispatchers.io) {
            for (ignored in persistSignal) {
                queueStore.save(_state.value.items)
            }
        }
        scope.launch(dispatchers.io) {
            val restored = runCatching { queueStore.load() }.getOrDefault(emptyList())
            if (restored.isNotEmpty()) {
                _state.update { cur ->
                    if (cur.items.isEmpty()) {
                        cur.copy(items = restored)
                    } else {
                        val existingKeys = cur.items.mapTo(HashSet()) { keyFor(it.chatId, it.id) }
                        cur.copy(items = cur.items + restored.filterNot { keyFor(it.chatId, it.id) in existingKeys })
                    }
                }
            }
            combine(
                appPreferences.data,
                networkMonitor.isUnmetered,
                telegramClient.authState,
            ) { prefs, isUnmetered, auth ->
                Triple(prefs, isUnmetered, auth)
            }.collect { (prefs, isUnmetered, auth) ->
                maxConcurrent = prefs.downloadConcurrency.coerceIn(1, 4)
                wifiOnlyEnabled = prefs.downloadWifiOnly
                autoSavePublic = prefs.autoSaveDownloadsToPublic
                if (prefs.downloadWifiOnly && !isUnmetered) {
                    autoPauseForWifi()
                } else {
                    autoResumeFromWifi()
                }
                if (auth is AuthorizationState.Ready) {
                    dispatchQueue()
                }
            }
        }
    }

    private fun keyFor(chatId: Long, id: Long): String = "${chatId}_$id"

    private fun matchesKey(item: DownloadItem, chatId: Long, id: Long): Boolean =
        item.id == id && (chatId == 0L || item.chatId == 0L || item.chatId == chatId)

    fun findItem(chatId: Long, id: Long): DownloadItem? =
        _state.value.items.firstOrNull { matchesKey(it, chatId, id) }

    fun enqueue(item: DownloadItem) {
        val key = keyFor(item.chatId, item.id)
        manuallyPausedKeys.remove(key)
        val pinnedPath = offlinePinStore.getPinnedFilePathSync(item.chatId, item.id)
        if (pinnedPath != null) {
            val doneItem = item.copy(
                status = DownloadStatus.DONE,
                progress = 1f,
                downloadedBytes = item.totalBytes,
                localPath = pinnedPath,
                speedBytesPerSec = 0L,
                etaSeconds = null,
                autoPausedForWifi = false,
                errorMessage = null,
                updatedAtMs = System.currentTimeMillis(),
            )
            _state.update { s ->
                val without = s.items.filterNot { matchesKey(it, item.chatId, item.id) }
                s.copy(items = without + doneItem)
            }
            persistQueue(immediate = true)
            return
        }

        val waitForWifi = wifiOnlyEnabled && !networkMonitor.isCurrentlyUnmetered()
        val initialStatus = if (waitForWifi) DownloadStatus.PAUSED else DownloadStatus.QUEUED
        val initialErr = if (waitForWifi) WIFI_WAIT_MESSAGE else null

        val existing = _state.value.items.find { matchesKey(it, item.chatId, item.id) }
        if (existing != null) {
            if (existing.status == DownloadStatus.DONE) {
                val fileExists = runCatching {
                    val f = existing.localPath?.let(::File)
                    f != null && f.isFile && f.length() > 0L
                }.getOrDefault(false)
                if (fileExists) {
                    if (item.pinOfflineWhenDone && existing.localPath != null) {
                        scope.launch {
                            offlinePinStore.pinFile(item.chatId, item.id, existing.localPath, item.fileName)?.let { pinned ->
                                updateItem(item.chatId, item.id) { it.copy(localPath = pinned, pinOfflineWhenDone = true) }
                                persistQueue()
                            }
                        }
                    }
                    return
                }
                updateItem(item.chatId, item.id) {
                    it.copy(
                        status = initialStatus,
                        progress = 0f,
                        downloadedBytes = 0L,
                        speedBytesPerSec = 0L,
                        etaSeconds = null,
                        errorMessage = initialErr,
                        localPath = null,
                        autoPausedForWifi = waitForWifi,
                        pinOfflineWhenDone = it.pinOfflineWhenDone || item.pinOfflineWhenDone,
                    )
                }
            } else if (existing.status == DownloadStatus.DOWNLOADING || existing.status == DownloadStatus.QUEUED) {
                if (item.pinOfflineWhenDone && !existing.pinOfflineWhenDone) {
                    updateItem(item.chatId, item.id) { it.copy(pinOfflineWhenDone = true) }
                    persistQueue()
                }
                return
            } else {
                updateItem(item.chatId, item.id) {
                    it.copy(
                        status = initialStatus,
                        progress = 0f,
                        downloadedBytes = 0L,
                        speedBytesPerSec = 0L,
                        etaSeconds = null,
                        errorMessage = initialErr,
                        autoPausedForWifi = waitForWifi,
                        pinOfflineWhenDone = it.pinOfflineWhenDone || item.pinOfflineWhenDone,
                    )
                }
            }
            jobs[key]?.cancel()
            jobs.remove(key)
            persistQueue(immediate = true)
            if (!waitForWifi) {
                TransferKeepAliveWorker.ensureRunning(ctx)
                dispatchQueue()
            } else {
                updateNotification(force = true)
            }
            return
        }
        val queuedItem = item.copy(
            status = initialStatus,
            errorMessage = initialErr,
            autoPausedForWifi = waitForWifi,
            updatedAtMs = System.currentTimeMillis(),
        )
        _state.update { it.copy(items = it.items + queuedItem) }
        persistQueue(immediate = true)
        if (!waitForWifi) {
            TransferKeepAliveWorker.ensureRunning(ctx)
            dispatchQueue()
        } else {
            updateNotification(force = true)
        }
    }

    /**
     * Cancels any in-flight job for [item], discards any cached copy (including offline-pinned),
     * and enqueues a clean re-download from Telegram.
     */
    fun forceRedownload(item: DownloadItem) {
        val k = keyFor(item.chatId, item.id)
        manuallyPausedKeys.remove(k)
        jobs[k]?.cancel()
        jobs.remove(k)
        speedSamples.remove(k)

        val existing = findItem(item.chatId, item.id)
        val pinnedPath = offlinePinStore.getPinnedFilePathSync(item.chatId, item.id)
        val oldPath = existing?.localPath
        if (oldPath != null && oldPath != pinnedPath) {
            runCatching { File(oldPath).delete() }
        }
        val keepPinned = existing?.pinOfflineWhenDone == true || item.pinOfflineWhenDone
        if (pinnedPath != null) {
            scope.launch { offlinePinStore.unpinFile(item.chatId, item.id) }
        }

        val waitForWifi = wifiOnlyEnabled && !networkMonitor.isCurrentlyUnmetered()
        val initialStatus = if (waitForWifi) DownloadStatus.PAUSED else DownloadStatus.QUEUED
        val initialErr = if (waitForWifi) WIFI_WAIT_MESSAGE else null
        val freshItem = item.copy(
            status = initialStatus,
            progress = 0f,
            downloadedBytes = 0L,
            speedBytesPerSec = 0L,
            etaSeconds = null,
            localPath = null,
            errorMessage = initialErr,
            pinOfflineWhenDone = keepPinned,
            autoPausedForWifi = waitForWifi,
        )
        _state.update { s ->
            val without = s.items.filterNot { matchesKey(it, item.chatId, item.id) }
            s.copy(items = without + freshItem)
        }
        persistQueue(immediate = true)
        if (!waitForWifi) {
            TransferKeepAliveWorker.ensureRunning(ctx)
            dispatchQueue()
        } else {
            updateNotification(force = true)
        }
    }

    fun pause(chatId: Long, id: Long, autoForWifi: Boolean = false) {
        val k = keyFor(chatId, id)
        manuallyPausedKeys.add(k)
        jobs[k]?.cancel()
        jobs.remove(k)
        speedSamples.remove(k)
        updateItem(chatId, id) {
            if (it.status == DownloadStatus.QUEUED || it.status == DownloadStatus.DOWNLOADING) {
                it.copy(
                    status = DownloadStatus.PAUSED,
                    speedBytesPerSec = 0L,
                    etaSeconds = null,
                    autoPausedForWifi = autoForWifi,
                    errorMessage = if (autoForWifi) WIFI_WAIT_MESSAGE else null,
                )
            } else {
                it
            }
        }
        persistQueue(immediate = true)
        updateNotification(force = true)
        dispatchQueue()
    }

    fun resume(chatId: Long, id: Long) {
        val k = keyFor(chatId, id)
        manuallyPausedKeys.remove(k)
        var resumedAny = false
        updateItem(chatId, id) {
            if (it.status == DownloadStatus.PAUSED) {
                resumedAny = true
                it.copy(
                    status = DownloadStatus.QUEUED,
                    autoPausedForWifi = false,
                    errorMessage = null,
                )
            } else {
                it
            }
        }
        if (resumedAny) {
            persistQueue(immediate = true)
            TransferKeepAliveWorker.ensureRunning(ctx)
            dispatchQueue()
            updateNotification(force = true)
        }
    }

    fun pauseAll() {
        val toPause = _state.value.items.filter {
            it.status == DownloadStatus.QUEUED || it.status == DownloadStatus.DOWNLOADING
        }
        if (toPause.isEmpty()) return
        for (itx in toPause) {
            val k = keyFor(itx.chatId, itx.id)
            manuallyPausedKeys.add(k)
            jobs[k]?.cancel()
            jobs.remove(k)
            speedSamples.remove(k)
        }
        _state.update { s ->
            s.copy(
                items = s.items.map {
                    if (it.status == DownloadStatus.QUEUED || it.status == DownloadStatus.DOWNLOADING) {
                        it.copy(
                            status = DownloadStatus.PAUSED,
                            speedBytesPerSec = 0L,
                            etaSeconds = null,
                            autoPausedForWifi = false,
                            errorMessage = null,
                        )
                    } else {
                        it
                    }
                },
            )
        }
        persistQueue(immediate = true)
        updateNotification(force = true)
    }

    data class ResumeAllResult(
        val resumedCount: Int,
        val skippedWifiCount: Int,
    )

    fun resumeAll(): ResumeAllResult {
        val canAuto = !wifiOnlyEnabled || networkMonitor.isCurrentlyUnmetered()
        var resumedCount = 0
        var skippedWifiCount = 0
        _state.update { s ->
            s.copy(
                items = s.items.map {
                    if (it.status == DownloadStatus.PAUSED) {
                        if (!it.autoPausedForWifi || canAuto) {
                            resumedCount++
                            manuallyPausedKeys.remove(keyFor(it.chatId, it.id))
                            it.copy(
                                status = DownloadStatus.QUEUED,
                                autoPausedForWifi = false,
                                errorMessage = null,
                            )
                        } else {
                            skippedWifiCount++
                            it
                        }
                    } else {
                        it
                    }
                },
            )
        }
        if (resumedCount > 0) {
            persistQueue(immediate = true)
            TransferKeepAliveWorker.ensureRunning(ctx)
            dispatchQueue()
            updateNotification(force = true)
        }
        return ResumeAllResult(resumedCount = resumedCount, skippedWifiCount = skippedWifiCount)
    }

    fun cancelAll() {
        val active = _state.value.items.filter {
            it.status == DownloadStatus.QUEUED ||
                it.status == DownloadStatus.DOWNLOADING ||
                it.status == DownloadStatus.PAUSED
        }
        if (active.isEmpty()) return
        for (itx in active) {
            val k = keyFor(itx.chatId, itx.id)
            manuallyPausedKeys.remove(k)
            jobs[k]?.cancel()
            jobs.remove(k)
            speedSamples.remove(k)
            lastProgressPersistMark.remove(k)
        }
        _state.update { s ->
            s.copy(
                items = s.items.map {
                    if (it.status == DownloadStatus.QUEUED ||
                        it.status == DownloadStatus.DOWNLOADING ||
                        it.status == DownloadStatus.PAUSED
                    ) {
                        it.copy(
                            status = DownloadStatus.CANCELLED,
                            speedBytesPerSec = 0L,
                            etaSeconds = null,
                            autoPausedForWifi = false,
                            errorMessage = null,
                            updatedAtMs = System.currentTimeMillis(),
                        )
                    } else {
                        it
                    }
                },
            )
        }
        persistQueue(immediate = true)
        updateNotification(force = true)
    }

    fun retryAllFailed() {
        val failed = _state.value.items.filter {
            it.status == DownloadStatus.FAILED || it.status == DownloadStatus.CANCELLED
        }
        failed.forEach { enqueue(it) }
    }

    private fun autoPauseForWifi() {
        val toPause = _state.value.items.filter {
            it.status == DownloadStatus.QUEUED || it.status == DownloadStatus.DOWNLOADING
        }
        if (toPause.isEmpty()) return
        for (itx in toPause) {
            val k = keyFor(itx.chatId, itx.id)
            manuallyPausedKeys.add(k)
            jobs[k]?.cancel()
            jobs.remove(k)
            speedSamples.remove(k)
        }
        _state.update { s ->
            s.copy(
                items = s.items.map {
                    if (it.status == DownloadStatus.QUEUED || it.status == DownloadStatus.DOWNLOADING) {
                        it.copy(
                            status = DownloadStatus.PAUSED,
                            speedBytesPerSec = 0L,
                            etaSeconds = null,
                            autoPausedForWifi = true,
                            errorMessage = WIFI_WAIT_MESSAGE,
                        )
                    } else {
                        it
                    }
                },
            )
        }
        persistQueue()
        updateNotification(force = true)
    }

    private fun autoResumeFromWifi() {
        var resumedAny = false
        _state.update { s ->
            s.copy(
                items = s.items.map {
                    if (it.status == DownloadStatus.PAUSED && it.autoPausedForWifi) {
                        resumedAny = true
                        manuallyPausedKeys.remove(keyFor(it.chatId, it.id))
                        it.copy(
                            status = DownloadStatus.QUEUED,
                            autoPausedForWifi = false,
                            errorMessage = null,
                        )
                    } else {
                        it
                    }
                },
            )
        }
        if (resumedAny) {
            persistQueue()
            TransferKeepAliveWorker.ensureRunning(ctx)
        }
    }

    private fun dispatchQueue() {
        if (telegramClient.authState.value != AuthorizationState.Ready) return
        synchronized(dispatchLock) {
            val activeKeys = jobs.keys
            val queued = _state.value.items.filter {
                it.status == DownloadStatus.QUEUED && keyFor(it.chatId, it.id) !in activeKeys
            }
            if (queued.isEmpty()) return
            var available = (maxConcurrent - jobs.size).coerceAtLeast(0)
            for (next in queued) {
                if (available <= 0) break
                val key = keyFor(next.chatId, next.id)
                manuallyPausedKeys.remove(key)
                val job = scope.launch(start = CoroutineStart.LAZY) { runDownload(next) }
                jobs[key] = job
                job.start()
                available--
            }
        }
    }

    fun cancel(id: Long) {
        val matchingKeys = _state.value.items.filter { it.id == id }.map { keyFor(it.chatId, it.id) }
        matchingKeys.forEach { k ->
            manuallyPausedKeys.remove(k)
            jobs[k]?.cancel()
            jobs.remove(k)
            speedSamples.remove(k)
            lastProgressPersistMark.remove(k)
        }
        _state.update { s ->
            s.copy(
                items = s.items.map {
                    if (it.id == id &&
                        (it.status == DownloadStatus.QUEUED ||
                            it.status == DownloadStatus.DOWNLOADING ||
                            it.status == DownloadStatus.PAUSED)
                    ) {
                        it.copy(
                            status = DownloadStatus.CANCELLED,
                            speedBytesPerSec = 0L,
                            etaSeconds = null,
                            autoPausedForWifi = false,
                            errorMessage = null,
                            updatedAtMs = System.currentTimeMillis(),
                        )
                    } else {
                        it
                    }
                },
            )
        }
        persistQueue(immediate = true)
        updateNotification(force = true)
        dispatchQueue()
    }

    fun cancel(chatId: Long, id: Long) {
        val k = keyFor(chatId, id)
        manuallyPausedKeys.remove(k)
        jobs[k]?.cancel()
        jobs.remove(k)
        speedSamples.remove(k)
        lastProgressPersistMark.remove(k)
        _state.update { s ->
            s.copy(
                items = s.items.map {
                    if (matchesKey(it, chatId, id) &&
                        (it.status == DownloadStatus.QUEUED ||
                            it.status == DownloadStatus.DOWNLOADING ||
                            it.status == DownloadStatus.PAUSED)
                    ) {
                        it.copy(
                            status = DownloadStatus.CANCELLED,
                            speedBytesPerSec = 0L,
                            etaSeconds = null,
                            autoPausedForWifi = false,
                            errorMessage = null,
                            updatedAtMs = System.currentTimeMillis(),
                        )
                    } else {
                        it
                    }
                },
            )
        }
        persistQueue(immediate = true)
        updateNotification(force = true)
        dispatchQueue()
    }

    fun dismiss(chatId: Long, id: Long) {
        val k = keyFor(chatId, id)
        manuallyPausedKeys.remove(k)
        jobs.remove(k)?.cancel()
        speedSamples.remove(k)
        lastProgressPersistMark.remove(k)
        _state.update { s -> s.copy(items = s.items.filterNot { matchesKey(it, chatId, id) }) }
        persistQueue(immediate = true)
        updateNotification(force = true)
        dispatchQueue()
    }

    fun clearCompleted() {
        _state.update { s ->
            s.copy(
                items = s.items.filter {
                    it.status == DownloadStatus.QUEUED ||
                        it.status == DownloadStatus.DOWNLOADING ||
                        it.status == DownloadStatus.PAUSED
                },
            )
        }
        persistQueue(immediate = true)
    }

    private suspend fun runDownload(item: DownloadItem) {
        val key = keyFor(item.chatId, item.id)
        val myJob = currentCoroutineContext()[Job]
        speedSamples[key] = SpeedSample(System.currentTimeMillis(), 0L, 0L)
        updateItem(item.chatId, item.id) {
            it.copy(
                status = DownloadStatus.DOWNLOADING,
                progress = it.progress.takeIf { p -> p.isFinite() && p > 0f } ?: 0f,
                errorMessage = null,
                autoPausedForWifi = false,
            )
        }
        persistQueue()
        updateNotification(force = true)
        try {
            downloadsDir.mkdirs()
            Log.i("DownloadManager: starting download for '${item.fileName}' (chat=${item.chatId}, id=${item.id})")
            val cached = runCatching { fileCacheDao.getById(item.chatId, item.id) }.getOrNull()
            val manifest = ChunkedFileManifest.fromJson(cached?.chunkManifestJson)
            if (manifest != null && manifest.parts.size > 1) {
                runChunkedDownload(item, manifest)
                return
            }
            var activeRemoteId = item.remoteId
            var retriedWithRefresh = false
            while (true) {
                var needsRefreshRetry = false
                var terminalReached = false
                telegramClient.downloadFile(activeRemoteId, "")
                    .collect { upd ->
                        when (upd) {
                            is DownloadUpdate.Progress -> {
                                val now = System.currentTimeMillis()
                                val sample = speedSamples[key]
                                var speedBps = sample?.smoothedBps ?: 0L
                                if (sample != null) {
                                    val dt = now - sample.lastMs
                                    val db = upd.downloaded - sample.lastBytes
                                    if (dt >= 400L && db >= 0L) {
                                        val instant = (db * 1000L) / dt.coerceAtLeast(1L)
                                        speedBps = if (speedBps == 0L) instant else (speedBps * 7L + instant * 3L) / 10L
                                        sample.lastMs = now
                                        sample.lastBytes = upd.downloaded
                                        sample.smoothedBps = speedBps
                                    }
                                }
                                val prevEmit = lastProgressEmitMs[key] ?: 0L
                                val shouldEmit = upd.downloaded <= 0L ||
                                    (upd.total > 0L && upd.downloaded >= upd.total) ||
                                    now - prevEmit >= PROGRESS_EMIT_INTERVAL_MS
                                if (shouldEmit) {
                                    lastProgressEmitMs[key] = now
                                    updateItem(item.chatId, item.id) { cur ->
                                        val effectiveTotal = if (upd.total > 0L) upd.total else cur.totalBytes
                                        val raw = if (effectiveTotal <= 0L) {
                                            0f
                                        } else {
                                            upd.downloaded.toFloat() / effectiveTotal.toFloat()
                                        }
                                        val safeProgress = if (raw.isFinite()) raw.coerceIn(0f, 1f) else 0f
                                        val remaining = (effectiveTotal - upd.downloaded).coerceAtLeast(0L)
                                        val eta = if (speedBps > 0L && effectiveTotal > 0L && remaining > 0L) {
                                            remaining / speedBps
                                        } else {
                                            null
                                        }
                                        cur.copy(
                                            progress = safeProgress,
                                            downloadedBytes = upd.downloaded,
                                            totalBytes = effectiveTotal,
                                            speedBytesPerSec = speedBps,
                                            etaSeconds = eta,
                                        )
                                    }
                                    maybePersistProgress(key, now)
                                    updateNotification(force = false)
                                }
                            }
                            is DownloadUpdate.Done -> {
                                terminalReached = true
                                val latestItem = findItem(item.chatId, item.id) ?: item
                                val finalPath = if (latestItem.pinOfflineWhenDone) {
                                    offlinePinStore.pinFile(item.chatId, item.id, upd.localPath, item.fileName) ?: upd.localPath
                                } else {
                                    upd.localPath
                                }
                                Log.i("DownloadManager: done → $finalPath")
                                updateItem(item.chatId, item.id) {
                                    it.copy(
                                        status = DownloadStatus.DONE,
                                        progress = 1f,
                                        downloadedBytes = if (it.totalBytes > 0L) it.totalBytes else it.downloadedBytes,
                                        localPath = finalPath,
                                        speedBytesPerSec = 0L,
                                        etaSeconds = null,
                                        autoPausedForWifi = false,
                                        errorMessage = null,
                                    )
                                }
                                if (autoSavePublic &&
                                    !item.fileName.endsWith(".tgenc", ignoreCase = true) &&
                                    !item.fileName.endsWith(".tgethumb", ignoreCase = true)
                                ) {
                                    runCatching {
                                        saveCompletedToDownloads(latestItem.copy(localPath = finalPath, status = DownloadStatus.DONE))
                                    }
                                }
                                persistQueue(immediate = true)
                                updateNotification(force = true)
                            }
                            is DownloadUpdate.Failed -> {
                                if (!retriedWithRefresh && item.chatId != 0L && item.id != 0L) {
                                    needsRefreshRetry = true
                                } else {
                                    terminalReached = true
                                    Log.w("DownloadManager: failed — ${upd.message}")
                                    updateItem(item.chatId, item.id) {
                                        it.copy(
                                            status = DownloadStatus.FAILED,
                                            speedBytesPerSec = 0L,
                                            etaSeconds = null,
                                            errorMessage = upd.message,
                                            autoPausedForWifi = false,
                                        )
                                    }
                                    persistQueue(immediate = true)
                                    updateNotification(force = true)
                                }
                            }
                        }
                    }
                if (needsRefreshRetry && !retriedWithRefresh) {
                    retriedWithRefresh = true
                    val refreshed = telegramClient.refreshMessageRemoteId(item.chatId, item.id)
                    if (!refreshed.isNullOrBlank()) {
                        activeRemoteId = refreshed
                        updateItem(item.chatId, item.id) { it.copy(remoteId = refreshed) }
                        speedSamples[key] = SpeedSample(System.currentTimeMillis(), 0L, 0L)
                        continue
                    }
                    Log.w("DownloadManager: refresh retry unavailable — marking failed")
                    updateItem(item.chatId, item.id) {
                        it.copy(
                            status = DownloadStatus.FAILED,
                            speedBytesPerSec = 0L,
                            etaSeconds = null,
                            errorMessage = it.errorMessage ?: "Download failed",
                            autoPausedForWifi = false,
                        )
                    }
                    persistQueue(immediate = true)
                    updateNotification(force = true)
                } else if (!terminalReached && !needsRefreshRetry) {
                    break
                }
                if (!needsRefreshRetry) break
            }
        } catch (t: Throwable) {
            if (t is CancellationException) {
                if (key in manuallyPausedKeys) {
                    return
                }
                throw t
            }
            Log.w("Download failed (chat=${item.chatId}, msg=${item.id})", t)
            updateItem(item.chatId, item.id) {
                it.copy(
                    status = DownloadStatus.FAILED,
                    speedBytesPerSec = 0L,
                    etaSeconds = null,
                    errorMessage = t.message,
                    autoPausedForWifi = false,
                )
            }
            persistQueue(immediate = true)
            updateNotification(force = true)
        } finally {
            val removed = if (myJob != null) jobs.remove(key, myJob) else (jobs.remove(key) != null)
            if (removed || jobs[key] == null) {
                speedSamples.remove(key)
                lastProgressEmitMs.remove(key)
                lastProgressPersistMark.remove(key)
            }
            persistQueue(immediate = true)
            updateNotification(force = true)
            dispatchQueue()
        }
    }

    private suspend fun runChunkedDownload(
        item: DownloadItem,
        manifest: ChunkedFileManifest,
    ) {
        val key = keyFor(item.chatId, item.id)
        val myJob = currentCoroutineContext()[Job]
        val safeName = PublicDownloadsExporter.sanitizeFileName(item.fileName, fallback = "download_${item.id}")
        val partTarget = File(downloadsDir, "${item.chatId}_${item.id}_$safeName.part")
        val finalFile = File(downloadsDir, "${item.chatId}_${item.id}_$safeName")
        val orderedParts = manifest.parts.sortedBy { it.index }
        val effectiveTotal = manifest.totalSize.coerceAtLeast(
            orderedParts.sumOf { it.size }.coerceAtLeast(item.totalBytes),
        )
        var completedBytes = 0L
        var abortedByCancellation = false
        var completedSuccessfully = false
        try {
            java.io.FileOutputStream(partTarget, false).use { out ->
                val buf = ByteArray(64 * 1024)
                for (part in orderedParts) {
                    var activeRemoteId = part.remoteId
                    var retriedWithRefresh = false
                    var partLocalPath: String? = null
                    while (true) {
                        var needsRefreshRetry = false
                        telegramClient.downloadFile(activeRemoteId, "").collect { upd ->
                            when (upd) {
                                is DownloadUpdate.Progress -> {
                                    val cumulative = completedBytes + upd.downloaded
                                    val now = System.currentTimeMillis()
                                    val sample = speedSamples[key]
                                    var speedBps = sample?.smoothedBps ?: 0L
                                    if (sample != null) {
                                        val dt = now - sample.lastMs
                                        val db = cumulative - sample.lastBytes
                                        if (dt >= 400L && db >= 0L) {
                                            val instant = (db * 1000L) / dt.coerceAtLeast(1L)
                                            speedBps = if (speedBps == 0L) {
                                                instant
                                            } else {
                                                (speedBps * 7L + instant * 3L) / 10L
                                            }
                                            sample.lastMs = now
                                            sample.lastBytes = cumulative
                                            sample.smoothedBps = speedBps
                                        }
                                    }
                                    val prevEmit = lastProgressEmitMs[key] ?: 0L
                                    val shouldEmit = cumulative <= 0L ||
                                        cumulative >= effectiveTotal ||
                                        now - prevEmit >= PROGRESS_EMIT_INTERVAL_MS
                                    if (shouldEmit) {
                                        lastProgressEmitMs[key] = now
                                        updateItem(item.chatId, item.id) { cur ->
                                            val raw = if (effectiveTotal <= 0L) {
                                                0f
                                            } else {
                                                cumulative.toFloat() / effectiveTotal.toFloat()
                                            }
                                            val safeProgress = if (raw.isFinite()) raw.coerceIn(0f, 1f) else 0f
                                            val remaining = (effectiveTotal - cumulative).coerceAtLeast(0L)
                                            val eta = if (speedBps > 0L && remaining > 0L) {
                                                remaining / speedBps
                                            } else {
                                                null
                                            }
                                            cur.copy(
                                                progress = safeProgress,
                                                downloadedBytes = cumulative,
                                                totalBytes = effectiveTotal,
                                                speedBytesPerSec = speedBps,
                                                etaSeconds = eta,
                                            )
                                        }
                                        maybePersistProgress(key, now)
                                        updateNotification(force = false)
                                    }
                                }
                                is DownloadUpdate.Done -> {
                                    partLocalPath = upd.localPath
                                }
                                is DownloadUpdate.Failed -> {
                                    if (!retriedWithRefresh && item.chatId != 0L && part.messageId != 0L) {
                                        needsRefreshRetry = true
                                    } else {
                                        val msg = upd.message.ifBlank { "Part ${part.index} download failed" }
                                        throw IllegalStateException(msg)
                                    }
                                }
                            }
                        }
                        if (needsRefreshRetry && !retriedWithRefresh) {
                            retriedWithRefresh = true
                            val refreshed = telegramClient.refreshMessageRemoteId(item.chatId, part.messageId)
                            if (!refreshed.isNullOrBlank()) {
                                activeRemoteId = refreshed
                                continue
                            }
                            throw IllegalStateException("Part ${part.index} download failed")
                        }
                        break
                    }
                    val srcPath = partLocalPath
                        ?: throw IllegalStateException("Part ${part.index} missing output file")
                    val srcFile = File(srcPath)
                    if (!srcFile.isFile) {
                        throw IllegalStateException("Part ${part.index} file missing on disk")
                    }
                    srcFile.inputStream().use { input ->
                        while (true) {
                            val read = input.read(buf)
                            if (read <= 0) break
                            out.write(buf, 0, read)
                        }
                    }
                    completedBytes += if (part.size > 0L) part.size else srcFile.length()
                    if (srcFile.canonicalPath.startsWith(downloadsDir.canonicalPath + File.separator)) {
                        runCatching { srcFile.delete() }
                    }
                }
            }
            if (!partTarget.renameTo(finalFile)) {
                partTarget.copyTo(finalFile, overwrite = true)
                runCatching { partTarget.delete() }
            }
            completedSuccessfully = true
            val latestItem = findItem(item.chatId, item.id) ?: item
            val finalPath = if (latestItem.pinOfflineWhenDone) {
                offlinePinStore.pinFile(item.chatId, item.id, finalFile.absolutePath, item.fileName)
                    ?: finalFile.absolutePath
            } else {
                finalFile.absolutePath
            }
            Log.i("DownloadManager: chunked done (${orderedParts.size} parts) -> $finalPath")
            updateItem(item.chatId, item.id) {
                it.copy(
                    status = DownloadStatus.DONE,
                    progress = 1f,
                    downloadedBytes = effectiveTotal,
                    totalBytes = effectiveTotal,
                    localPath = finalPath,
                    speedBytesPerSec = 0L,
                    etaSeconds = null,
                    autoPausedForWifi = false,
                    errorMessage = null,
                )
            }
            if (autoSavePublic &&
                !item.fileName.endsWith(".tgenc", ignoreCase = true) &&
                !item.fileName.endsWith(".tgethumb", ignoreCase = true)
            ) {
                runCatching {
                    saveCompletedToDownloads(latestItem.copy(localPath = finalPath, status = DownloadStatus.DONE))
                }
            }
            persistQueue(immediate = true)
            updateNotification(force = true)
        } catch (e: CancellationException) {
            abortedByCancellation = true
            val isCurrentOrCleared = jobs[key] === myJob || jobs[key] == null
            if (isCurrentOrCleared && key !in manuallyPausedKeys) {
                runCatching { partTarget.delete() }
            }
            throw e
        } finally {
            val isCurrentOrCleared = jobs[key] === myJob || jobs[key] == null
            if (isCurrentOrCleared && !abortedByCancellation && (!completedSuccessfully || finalFile.isFile) && partTarget.exists()) {
                runCatching { partTarget.delete() }
            }
        }
    }

    /**
     * Copies a completed cached download to public `Downloads/TelegramDrive/<fileName>`.
     */
    fun saveCompletedToDownloads(item: DownloadItem): File? {
        val localPath = item.localPath ?: return null
        return PublicDownloadsExporter.saveToPublicDownloads(
            ctx = ctx,
            source = File(localPath),
            displayName = item.fileName,
        )
    }

    private fun maybePersistProgress(key: String, nowMs: Long) {
        val progress = _state.value.items.firstOrNull { keyFor(it.chatId, it.id) == key }?.progress ?: return
        val mark = lastProgressPersistMark[key]
        val shouldPersist = mark == null ||
            nowMs - mark.lastMs >= PROGRESS_PERSIST_INTERVAL_MS ||
            kotlin.math.abs(progress - mark.lastProgress) >= PROGRESS_PERSIST_DELTA
        if (shouldPersist) {
            lastProgressPersistMark[key] = ProgressPersistMark(lastMs = nowMs, lastProgress = progress)
            persistQueue(immediate = false)
        }
    }

    private fun persistQueue(immediate: Boolean = false) {
        if (!immediate) {
            persistSignal.trySend(Unit)
            return
        }
        val snapshot = _state.value.items
        val onMain = runCatching { android.os.Looper.getMainLooper().isCurrentThread }.getOrDefault(false)
        if (onMain) {
            scope.launch(dispatchers.io) {
                queueStore.save(_state.value.items)
            }
        } else {
            queueStore.save(snapshot)
        }
    }

    /**
     * Post/update/cancel the download progress notification.
     */
    private fun updateNotification(force: Boolean = false) {
        try {
            if (!force) {
                val now = System.currentTimeMillis()
                val prev = lastNotifUpdateMs.get()
                if (now - prev < 300L || !lastNotifUpdateMs.compareAndSet(prev, now)) return
            } else {
                lastNotifUpdateMs.set(System.currentTimeMillis())
            }

            val nm = androidx.core.app.NotificationManagerCompat.from(ctx)
            if (!nm.areNotificationsEnabled()) return

            val active = _state.value.items.filter {
                it.status == DownloadStatus.DOWNLOADING || it.status == DownloadStatus.QUEUED
            }
            val completed = _state.value.items.filter {
                it.status == DownloadStatus.DONE || it.status == DownloadStatus.FAILED
            }

            if (active.isEmpty() && completed.isNotEmpty()) {
                val notif = androidx.core.app.NotificationCompat.Builder(ctx, "download.progress")
                    .setSmallIcon(android.R.drawable.stat_sys_download_done)
                    .setContentTitle("Downloads complete")
                    .setContentText("${completed.size} file(s) downloaded")
                    .setAutoCancel(true)
                    .setOngoing(false)
                    .build()
                nm.notify(DOWNLOAD_NOTIF_ID, notif)
                dismissNotifJob?.cancel()
                dismissNotifJob = scope.launch {
                    kotlinx.coroutines.delay(3000)
                    runCatching { nm.cancel(DOWNLOAD_NOTIF_ID) }
                }
            } else if (active.isNotEmpty()) {
                dismissNotifJob?.cancel()
                dismissNotifJob = null
                if (TransferKeepAliveWorker.isForegroundActive.get()) {
                    // Consolidated: TransferKeepAliveWorker owns the ongoing transfer notification.
                    nm.cancel(DOWNLOAD_NOTIF_ID)
                } else {
                    val current = active.firstOrNull { it.status == DownloadStatus.DOWNLOADING } ?: active.first()
                    val progress = ((current.progress.takeIf { it.isFinite() } ?: 0f).coerceIn(0f, 1f) * 100f).toInt().coerceIn(0, 100)
                    val notif = androidx.core.app.NotificationCompat.Builder(ctx, "download.progress")
                        .setSmallIcon(android.R.drawable.stat_sys_download)
                        .setContentTitle("Downloading ${current.fileName}")
                        .setContentText(if (active.size > 1) "$progress% • ${active.size} files in queue" else "$progress%")
                        .setProgress(100, progress, progress == 0)
                        .setOngoing(true)
                        .setOnlyAlertOnce(true)
                        .build()
                    nm.notify(DOWNLOAD_NOTIF_ID, notif)
                }
            } else {
                dismissNotifJob?.cancel()
                dismissNotifJob = null
                nm.cancel(DOWNLOAD_NOTIF_ID)
            }
        } catch (_: Throwable) {
            // Notifications are best-effort
        }
    }

    companion object {
        private const val PROGRESS_EMIT_INTERVAL_MS = 150L
        private const val PROGRESS_PERSIST_INTERVAL_MS = 3_000L
        private const val PROGRESS_PERSIST_DELTA = 0.05f
        private const val DOWNLOAD_NOTIF_ID = 50001
        private const val WIFI_WAIT_MESSAGE = "Waiting for Wi-Fi…"

        internal fun sanitizeDownloadFileName(raw: String): String =
            PublicDownloadsExporter.sanitizeFileName(raw)
    }

    private fun updateItem(chatId: Long, id: Long, transform: (DownloadItem) -> DownloadItem) {
        val now = System.currentTimeMillis()
        _state.update { cur ->
            cur.copy(
                items = cur.items.map { item ->
                    if (!matchesKey(item, chatId, id)) {
                        item
                    } else {
                        val updated = transform(item)
                        if (updated.updatedAtMs == item.updatedAtMs && updated != item) {
                            updated.copy(updatedAtMs = now)
                        } else {
                            updated
                        }
                    }
                },
            )
        }
    }

    /**
     * Clear completed downloads from the temporary local cache directory and TDLib cache,
     * preserving permanently offline-pinned files in `filesDir/offline_pins/`.
     */
    fun clearCache(excludePaths: Set<String> = emptySet()) {
        _state.value.items
            .filter {
                it.status == DownloadStatus.QUEUED ||
                    it.status == DownloadStatus.DOWNLOADING ||
                    it.status == DownloadStatus.PAUSED
            }
            .forEach { cancel(it.chatId, it.id) }

        _state.update { s ->
            s.copy(
                items = s.items.filter {
                    offlinePinStore.getPinnedFilePathSync(it.chatId, it.id) != null ||
                        (it.localPath != null && it.localPath in excludePaths)
                },
            )
        }
        persistQueue(immediate = true)
        updateNotification(force = true)

        scope.launch {
            downloadsDir.listFiles()?.forEach { f ->
                if (f.absolutePath !in excludePaths) {
                    runCatching { f.delete() }
                }
            }
            runCatching { telegramClient.clearDownloadCache() }
        }
    }
}

data class DownloadItem(
    val id: Long,
    val remoteId: String,
    val fileName: String,
    val chatId: Long = 0L,
    val totalBytes: Long = 0L,
    val downloadedBytes: Long = 0L,
    val progress: Float = 0f,
    val speedBytesPerSec: Long = 0L,
    val etaSeconds: Long? = null,
    val status: DownloadStatus = DownloadStatus.QUEUED,
    val localPath: String? = null,
    val errorMessage: String? = null,
    val pinOfflineWhenDone: Boolean = false,
    val autoPausedForWifi: Boolean = false,
    val updatedAtMs: Long = System.currentTimeMillis(),
)

enum class DownloadStatus { QUEUED, DOWNLOADING, PAUSED, DONE, FAILED, CANCELLED }

data class DownloadQueueState(
    val items: List<DownloadItem> = emptyList(),
)
