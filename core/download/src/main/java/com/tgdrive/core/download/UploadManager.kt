package com.tgdrive.core.download

import android.content.Context
import android.media.ExifInterface
import android.net.Uri
import android.os.StatFs
import android.provider.DocumentsContract
import android.provider.OpenableColumns
import android.webkit.MimeTypeMap
import androidx.documentfile.provider.DocumentFile
import com.tgdrive.core.common.DispatchersProvider
import com.tgdrive.core.common.FileBucket
import com.tgdrive.core.common.Log
import com.tgdrive.core.common.NetworkMonitor
import com.tgdrive.core.common.PublicDownloadsExporter
import com.tgdrive.core.common.classifyFile
import com.tgdrive.core.datastore.AppPreferences
import com.tgdrive.core.db.dao.FileCacheDao
import com.tgdrive.core.db.dao.PendingUploadDao
import com.tgdrive.core.db.dao.ZipEntryDao
import com.tgdrive.core.db.entity.FileCacheEntity
import com.tgdrive.core.db.entity.PendingUploadEntity
import com.tgdrive.core.db.entity.ZipEntryEntity
import com.tgdrive.core.download.sync.CloudSyncManager
import com.tgdrive.core.security.BackupCrypto
import com.tgdrive.core.security.EncryptedFileFormat
import com.tgdrive.core.security.WrongPassphraseException
import com.tgdrive.core.telegram.AuthorizationState
import com.tgdrive.core.telegram.ChunkPart
import com.tgdrive.core.telegram.ChunkedFileManifest
import com.tgdrive.core.telegram.TelegramClient
import com.tgdrive.core.telegram.TelegramPathTag
import com.tgdrive.core.telegram.UploadResult
import com.tgdrive.core.zip.UploadedZipPartRecord
import com.tgdrive.core.zip.ZipExcludeMatcher
import com.tgdrive.core.zip.ZipUploader
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.supervisorScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.InputStream
import java.security.DigestInputStream
import java.security.MessageDigest
import java.text.SimpleDateFormat
import java.util.Locale
import java.util.TimeZone
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Unified, process-scoped upload & decryption manager shared across folders, home quick
 * actions, Android Share intents, and the Transfers tab.
 *
 * Survives ViewModel navigation via app-scoped coroutines and [TransferKeepAliveWorker],
 * handles bounded parallelism, pre-stage duplicate conflict checks, optional AES-256 file &
 * ZIP encryption, oversized file auto-splitting, FLOOD_WAIT/transient retry, and `.tgenc`
 * decryption back to cache or Downloads.
 */
@Singleton
class UploadManager @Inject constructor(
    @ApplicationContext private val ctx: Context,
    private val telegramClient: TelegramClient,
    private val fileCacheDao: FileCacheDao,
    private val zipEntryDao: ZipEntryDao,
    private val pendingUploadDao: PendingUploadDao,
    private val mediaThumbnailCache: MediaThumbnailCache,
    private val uploadTracker: UploadTracker,
    private val backupCrypto: BackupCrypto,
    private val cloudSyncManager: CloudSyncManager,
    private val duplicateDetector: DuplicateDetector,
    private val appPreferences: AppPreferences,
    private val networkMonitor: NetworkMonitor,
    private val smartRulesEngine: SmartRulesEngine,
    private val dispatchers: DispatchersProvider,
) {
    data class UploadBatchSummary(
        val chatId: Long,
        val uploadedCount: Int,
        val skippedCount: Int,
    )

    private enum class SingleTaskOutcome {
        UPLOADED,
        SKIPPED,
        OTHER,
    }

    private val scope = CoroutineScope(SupervisorJob() + dispatchers.io)
    private val stagingSemaphore = Semaphore(MAX_STAGE_PARALLEL)
    private val smallFileSemaphore = Semaphore(MAX_SMALL_PARALLEL)
    private val smallDiskSlotSemaphore = Semaphore(MAX_SMALL_STAGED_SLOTS)
    private val heavyJobSemaphore = Semaphore(1)

    private val activeJobs = ConcurrentHashMap<String, Job>()
    private val batchJobs = ConcurrentHashMap<String, Job>()
    private val retrySpecs = ConcurrentHashMap<String, UploadRetrySpec>()
    private val pausedIds = ConcurrentHashMap.newKeySet<String>()
    private val cancelledIds = ConcurrentHashMap.newKeySet<String>()
    private val waitingForWifiIds = ConcurrentHashMap.newKeySet<String>()
    private val interruptedOnRestartIds = ConcurrentHashMap.newKeySet<String>()
    private val activeReservations = ConcurrentHashMap<String, DuplicateDetector.InFlightReservation>()
    private val restoreDone = CompletableDeferred<Unit>()
    private val startupTimeMs = System.currentTimeMillis()
    private val activeStagingDirs = ConcurrentHashMap.newKeySet<String>()

    private fun launchTrackedJob(
        id: String,
        block: suspend CoroutineScope.() -> Unit,
    ): Job {
        val job = scope.launch(start = CoroutineStart.LAZY, block = block)
        activeJobs[id] = job
        job.start()
        return job
    }

    private fun isSuperseded(id: String, myJob: Job?): Boolean {
        val current = activeJobs[id]
        return current != null && myJob != null && current !== myJob
    }

    val uploads: StateFlow<UploadQueueState> = uploadTracker.state

    private val _completedChatEvents = MutableSharedFlow<Long>(extraBufferCapacity = 32)
    val completedChatEvents: SharedFlow<Long> = _completedChatEvents.asSharedFlow()

    private val _batchSummaryEvents = MutableSharedFlow<UploadBatchSummary>(extraBufferCapacity = 32)
    val batchSummaryEvents: SharedFlow<UploadBatchSummary> = _batchSummaryEvents.asSharedFlow()

    init {
        scope.launch {
            try {
                purgeStaleStaging()
                restorePendingUploads()
                purgeOrphanedDurableShareFiles()
            } finally {
                restoreDone.complete(Unit)
            }
        }
        observeNetworkForWifiQueue()
        observeAuthForResumableUploads()
    }

    private fun observeAuthForResumableUploads() {
        scope.launch {
            restoreDone.await()
            runCatching {
                combine(
                    telegramClient.authState,
                    appPreferences.data,
                    networkMonitor.isUnmetered,
                ) { st, prefs, isUnmetered ->
                    Triple(st, prefs.manualUploadWifiOnly, isUnmetered)
                }.collect { (st, globalWifiOnly, isUnmetered) ->
                    if (st == AuthorizationState.Ready && interruptedOnRestartIds.isNotEmpty()) {
                        val toResume = interruptedOnRestartIds.toList()
                        toResume.forEach { id ->
                            val spec = retrySpecs[id]
                            val specWifiOnly = when (spec) {
                                is UploadRetrySpec.SingleFile -> spec.options.wifiOnly
                                is UploadRetrySpec.FolderZip -> spec.request.wifiOnly
                                is UploadRetrySpec.UrisZip -> spec.request.wifiOnly
                                null -> false
                            }
                            if ((globalWifiOnly || specWifiOnly) && !isUnmetered) {
                                waitingForWifiIds.add(id)
                                pausedIds.add(id)
                                uploadTracker.markPaused(id, detail = "Waiting for Wi-Fi…")
                                interruptedOnRestartIds.remove(id)
                            } else {
                                interruptedOnRestartIds.remove(id)
                                if (id in pausedIds && id !in cancelledIds && id !in waitingForWifiIds) {
                                    retry(id)
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    /**
     * Returns true when [uri] is a `content://` URI from an external app (never `file://`
     * and never an authority owned by this app's package).
     */
    fun isAllowedExternalShareUri(uri: Uri): Boolean {
        if (!uri.scheme.equals("content", ignoreCase = true)) return false
        val authority = uri.authority?.takeIf { it.isNotBlank() } ?: return false
        val pkg = ctx.packageName.orEmpty()
        if (pkg.isNotEmpty() && (authority.equals(pkg, ignoreCase = true) || authority.startsWith("$pkg.", ignoreCase = true))) {
            return false
        }
        return true
    }

    /**
     * Validates that [uri] may safely be opened by [UploadManager]:
     * - `content://` URIs must not target this app's own providers.
     * - `file://` URIs residing inside this app's private data directories are restricted
     *   to the canonical staging directories.
     */
    fun isAllowedUploadUri(uri: Uri): Boolean {
        val scheme = uri.scheme?.lowercase(Locale.US) ?: return false
        return when (scheme) {
            "content" -> {
                val authority = uri.authority?.takeIf { it.isNotBlank() } ?: return false
                val pkg = ctx.packageName.orEmpty()
                !(pkg.isNotEmpty() && (authority.equals(pkg, ignoreCase = true) || authority.startsWith("$pkg.", ignoreCase = true)))
            }
            "file" -> {
                val path = uri.path?.takeIf { it.isNotBlank() } ?: return false
                val target = runCatching { File(path).canonicalFile }.getOrNull() ?: return false
                val pkg = ctx.packageName.orEmpty()
                val filesDir = ctx.filesDir
                val cacheDir = ctx.cacheDir
                val parentDir = filesDir?.parentFile
                val privateRoots = listOfNotNull(
                    filesDir,
                    cacheDir,
                    ctx.noBackupFilesDir,
                    ctx.codeCacheDir,
                    parentDir?.let { File(it, "shared_prefs") },
                    parentDir?.let { File(it, "databases") },
                    parentDir?.takeIf { pkg.isNotEmpty() && it.name == pkg },
                ).filter { it.path.isNotBlank() }
                    .mapNotNull { runCatching { it.canonicalFile }.getOrNull() }
                    .filter { it.path.length > 1 }
                    .distinct()
                if (privateRoots.any { isWithinDir(target, it) }) {
                    val allowedStagingDirs = listOfNotNull(
                        filesDir?.let { File(it, DURABLE_SHARE_DIR_NAME) },
                        cacheDir?.let { File(it, "saf_drafts") },
                        cacheDir?.let { File(it, "crop_tmp") },
                        cacheDir?.let { File(it, "scan_tmp") },
                        cacheDir?.let { File(it, "text_edits") },
                        cacheDir?.let { File(it, "media_edits") },
                        cacheDir?.let { File(it, "upload_staging") },
                    ).filter { it.path.isNotBlank() }
                        .mapNotNull { runCatching { it.canonicalFile }.getOrNull() }
                        .filter { it.path.length > 1 }
                    allowedStagingDirs.any { isWithinDir(target, it) }
                } else {
                    true
                }
            }
            else -> false
        }
    }

    private fun isWithinDir(child: File, dir: File): Boolean {
        val raw = dir.path
        if (raw.isBlank()) return false
        val trimmed = raw.trimEnd(File.separatorChar)
        if (trimmed.isEmpty()) return false
        return child.path.startsWith(trimmed + File.separatorChar)
    }

    /**
     * Copies transient shared `content://` URIs into durable storage under `filesDir`
     * while preserving clean original [UploadFileItem.displayName] and [UploadFileItem.mimeType].
     * Disallowed or unreadable items are dropped rather than falling back to untrusted URIs.
     */
    suspend fun stageSharedFileItems(items: List<UploadFileItem>): List<UploadFileItem> = withContext(dispatchers.io) {
        if (items.isEmpty()) return@withContext emptyList()
        val durableDir = File(ctx.filesDir, DURABLE_SHARE_DIR_NAME).apply { mkdirs() }
        items.mapIndexedNotNull { idx, item ->
            val srcUri = item.uri
            if (!isAllowedExternalShareUri(srcUri)) {
                Log.w("UploadManager: dropped disallowed shared URI")
                return@mapIndexedNotNull null
            }
            val safeName = sanitizeLeafName(item.displayName.ifBlank { "shared_${idx + 1}" })
            val uid = "${System.currentTimeMillis()}_${idx}_${UUID.randomUUID().toString().take(8)}"
            val dest = File(durableDir, "${uid}_$safeName")
            val copied = runCatching {
                openUriStream(srcUri)?.use { input ->
                    FileOutputStream(dest).use { out ->
                        val buf = ByteArray(COPY_BUFFER_BYTES)
                        while (true) {
                            val r = input.read(buf)
                            if (r <= 0) break
                            out.write(buf, 0, r)
                        }
                    }
                    true
                } ?: false
            }.getOrDefault(false)
            if (copied && dest.isFile) {
                item.copy(
                    uri = Uri.fromFile(dest),
                    displayName = safeName,
                    sizeBytes = dest.length().takeIf { it > 0L } ?: item.sizeBytes,
                )
            } else {
                runCatching { dest.delete() }
                null
            }
        }
    }

    /**
     * Copies transient shared `content://` URIs into durable storage under `filesDir`
     * so shared uploads survive process kills/restarts without [SecurityException].
     */
    suspend fun stageSharedUris(uris: List<Uri>): List<Uri> = withContext(dispatchers.io) {
        val allowed = uris.filter(::isAllowedExternalShareUri)
        if (allowed.isEmpty()) return@withContext emptyList()
        val resolved = resolveFileItems(allowed)
        stageSharedFileItems(resolved).map { it.uri }
    }

    suspend fun resolveFileItems(uris: List<Uri>): List<UploadFileItem> = withContext(dispatchers.io) {
        uris.mapIndexed { idx, uri ->
            var name: String? = null
            var size = 0L
            runCatching {
                ctx.contentResolver.query(
                    uri,
                    arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE),
                    null,
                    null,
                    null,
                )?.use { c ->
                    if (c.moveToFirst()) {
                        val nameIdx = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                        val sizeIdx = c.getColumnIndex(OpenableColumns.SIZE)
                        if (nameIdx >= 0) name = c.getString(nameIdx)
                        if (sizeIdx >= 0 && !c.isNull(sizeIdx)) size = c.getLong(sizeIdx)
                    }
                }
            }
            if (size <= 0L && uri.scheme == "file") {
                size = uri.path?.let { File(it).length() } ?: 0L
            }
            val fallbackName = uri.lastPathSegment?.substringAfterLast('/')?.takeIf { it.isNotBlank() }
                ?: "file_${idx + 1}"
            val safeName = sanitizeLeafName(name?.takeIf { it.isNotBlank() } ?: fallbackName)
            val mime = runCatching { ctx.contentResolver.getType(uri) }.getOrNull()
                ?.takeIf { it.isNotBlank() }
                ?: guessMimeType(safeName)
            UploadFileItem(
                uri = uri,
                displayName = safeName,
                mimeType = mime,
                sizeBytes = size.coerceAtLeast(0L),
            )
        }
    }

    fun enqueueFiles(
        chatId: Long,
        files: List<UploadFileItem>,
        options: NormalUploadOptions = NormalUploadOptions(),
    ) {
        if (files.isEmpty()) return
        val batchId = "batch_${UUID.randomUUID()}"
        val preparedIds = files.mapIndexed { idx, f ->
            val id = "ul_${System.currentTimeMillis()}_${idx}_${UUID.randomUUID().toString().take(8)}"
            pausedIds.remove(id)
            cancelledIds.remove(id)
            retrySpecs[id] = UploadRetrySpec.SingleFile(chatId, f, options, virtualPath = options.virtualPath)
            val shownName = if (options.encryption.enabled) "${sanitizeLeafName(f.displayName)}.tgenc" else sanitizeLeafName(f.displayName)
            uploadTracker.start(
                id = id,
                fileName = shownName,
                totalBytes = f.sizeBytes,
                chatId = chatId,
                status = UploadStatus.QUEUED,
                isEncrypted = options.encryption.enabled,
            )
            id to f
        }
        val batchJob = scope.launch {
            try {
                    val resolvedChatId = resolveChatId(chatId)
                    if (resolvedChatId == 0L) {
                        preparedIds.forEach { (id, _) ->
                            if (id !in cancelledIds && id !in pausedIds) {
                                failAndPersistUpload(id, "Telegram session not ready", canRetry = false)
                            }
                        }
                        return@launch
                    }
                val dupIndex = duplicateDetector.buildIndex(resolvedChatId)
                val claimedNames = ConcurrentHashMap.newKeySet<String>()
                dupIndex.allRows.forEach { claimedNames.add(logicalFolderKey(it.virtualPath, it.fileName)) }

                val results = supervisorScope {
                    val jobs = preparedIds.mapNotNull { (id, file) ->
                        val spec = UploadRetrySpec.SingleFile(resolvedChatId, file, options, virtualPath = options.virtualPath)
                        retrySpecs[id] = spec
                        val shownName = if (options.encryption.enabled) {
                            "${sanitizeLeafName(file.displayName)}.tgenc"
                        } else {
                            sanitizeLeafName(file.displayName)
                        }
                        if (id !in cancelledIds) {
                            persistPendingSpec(
                                id = id,
                                spec = spec,
                                displayName = shownName,
                                totalBytes = file.sizeBytes,
                                status = if (id in pausedIds) UploadStatus.PAUSED.name else UploadStatus.QUEUED.name,
                            )
                        }
                        if (id in cancelledIds || id in pausedIds) return@mapNotNull null
                        val job = async(start = CoroutineStart.LAZY) {
                            executeSingleFileTask(id, spec, claimedNames, dupIndex)
                        }
                        activeJobs[id] = job
                        job.start()
                        job
                    }
                    jobs.map { job ->
                        try {
                            job.await()
                        } catch (e: CancellationException) {
                            currentCoroutineContext().ensureActive()
                            SingleTaskOutcome.OTHER
                        }
                    }
                }
                val uploadedCount = results.count { it == SingleTaskOutcome.UPLOADED }
                val skippedCount = results.count { it == SingleTaskOutcome.SKIPPED }
                if (uploadedCount > 0 || skippedCount > 0) {
                    _batchSummaryEvents.tryEmit(UploadBatchSummary(resolvedChatId, uploadedCount, skippedCount))
                }
                if (uploadedCount > 0) {
                    if (options.virtualPath.isNotBlank()) {
                        cloudSyncManager.schedulePushMetadata()
                    }
                    if (options.encryption.enabled) {
                        cloudSyncManager.schedulePushVaultIndex()
                    }
                    _completedChatEvents.tryEmit(resolvedChatId)
                }
            } finally {
                batchJobs.remove(batchId)
            }
        }
        batchJobs[batchId] = batchJob
    }

    fun enqueueFolderAsNormalFiles(
        chatId: Long,
        treeUri: Uri,
        options: NormalUploadOptions = NormalUploadOptions(),
    ) {
        val batchId = "dir_batch_${UUID.randomUUID()}"
        val batchJob = scope.launch {
            try {
                val resolvedChatId = resolveChatId(chatId)
                if (resolvedChatId == 0L) return@launch
                val scanned = scanFolderForNormalUpload(treeUri)
                if (scanned.isEmpty()) return@launch

                val dupIndex = duplicateDetector.buildIndex(resolvedChatId)
                val claimedNames = ConcurrentHashMap.newKeySet<String>()
                dupIndex.allRows.forEach { claimedNames.add(logicalFolderKey(it.virtualPath, it.fileName)) }

                val prepared = scanned.mapIndexed { idx, entry ->
                    val id = "ul_dir_${System.currentTimeMillis()}_${idx}_${UUID.randomUUID().toString().take(8)}"
                    pausedIds.remove(id)
                    cancelledIds.remove(id)
                    val basePrefix = options.virtualPath.trim('/')
                    val combinedVpath = listOf(basePrefix, entry.virtualPath.trim('/'))
                        .filter { it.isNotEmpty() }
                        .joinToString("/")
                    val spec = UploadRetrySpec.SingleFile(
                        chatId = resolvedChatId,
                        file = entry.item,
                        options = options,
                        virtualPath = combinedVpath,
                        lastModifiedMs = entry.lastModifiedMs,
                    )
                    retrySpecs[id] = spec
                    val shownName = if (options.encryption.enabled) {
                        "${sanitizeLeafName(entry.item.displayName)}.tgenc"
                    } else {
                        sanitizeLeafName(entry.item.displayName)
                    }
                    uploadTracker.start(
                        id = id,
                        fileName = shownName,
                        totalBytes = entry.item.sizeBytes,
                        chatId = resolvedChatId,
                        status = UploadStatus.QUEUED,
                        statusDetail = combinedVpath.takeIf { it.isNotBlank() },
                        isEncrypted = options.encryption.enabled,
                    )
                    id to spec
                }

                val results = supervisorScope {
                    val jobs = prepared.mapNotNull { (id, spec) ->
                        val shownName = if (options.encryption.enabled) {
                            "${sanitizeLeafName(spec.file.displayName)}.tgenc"
                        } else {
                            sanitizeLeafName(spec.file.displayName)
                        }
                        if (id !in cancelledIds) {
                            persistPendingSpec(
                                id = id,
                                spec = spec,
                                displayName = shownName,
                                totalBytes = spec.file.sizeBytes,
                                status = if (id in pausedIds) UploadStatus.PAUSED.name else UploadStatus.QUEUED.name,
                            )
                        }
                        if (id in cancelledIds || id in pausedIds) return@mapNotNull null
                        val job = async(start = CoroutineStart.LAZY) {
                            executeSingleFileTask(id, spec, claimedNames, dupIndex)
                        }
                        activeJobs[id] = job
                        job.start()
                        job
                    }
                    jobs.map { job ->
                        try {
                            job.await()
                        } catch (e: CancellationException) {
                            currentCoroutineContext().ensureActive()
                            SingleTaskOutcome.OTHER
                        }
                    }
                }
                val uploadedCount = results.count { it == SingleTaskOutcome.UPLOADED }
                val skippedCount = results.count { it == SingleTaskOutcome.SKIPPED }
                if (uploadedCount > 0 || skippedCount > 0) {
                    _batchSummaryEvents.tryEmit(UploadBatchSummary(resolvedChatId, uploadedCount, skippedCount))
                }
                if (uploadedCount > 0) {
                    if (prepared.any { it.second.virtualPath.isNotBlank() }) {
                        cloudSyncManager.schedulePushMetadata()
                    }
                    if (options.encryption.enabled) {
                        cloudSyncManager.schedulePushVaultIndex()
                    }
                    _completedChatEvents.tryEmit(resolvedChatId)
                }
            } finally {
                batchJobs.remove(batchId)
            }
        }
        batchJobs[batchId] = batchJob
    }

    fun enqueueFolderAsZip(
        treeUri: Uri,
        request: ZipUploadRequest,
    ): String {
        val id = "zip_dir_${System.currentTimeMillis()}_${UUID.randomUUID().toString().take(8)}"
        val safeBase = ZipUploader.sanitizeZipBaseName(request.baseName).removeSuffix(".zip")
        pausedIds.remove(id)
        cancelledIds.remove(id)
        val spec = UploadRetrySpec.FolderZip(treeUri, request.copy(baseName = safeBase))
        retrySpecs[id] = spec
        uploadTracker.start(
            id = id,
            fileName = "$safeBase.zip",
            totalBytes = 0L,
            chatId = request.chatId,
            status = UploadStatus.PACKING,
            statusDetail = if (request.encryption.enabled) "Preparing encrypted ZIP…" else "Scanning folder…",
            isEncrypted = request.encryption.enabled,
        )
        launchTrackedJob(id) {
            if (id !in cancelledIds) {
                persistPendingSpec(
                    id = id,
                    spec = spec,
                    displayName = "$safeBase.zip",
                    totalBytes = 0L,
                    status = if (id in pausedIds) UploadStatus.PAUSED.name else UploadStatus.PACKING.name,
                )
            }
            executeZipTask(id, spec)
        }
        return id
    }

    fun enqueueUrisAsZip(
        files: List<UploadFileItem>,
        request: ZipUploadRequest,
    ): String {
        val id = "zip_uris_${System.currentTimeMillis()}_${UUID.randomUUID().toString().take(8)}"
        val safeBase = ZipUploader.sanitizeZipBaseName(request.baseName).removeSuffix(".zip")
        pausedIds.remove(id)
        cancelledIds.remove(id)
        val spec = UploadRetrySpec.UrisZip(files, request.copy(baseName = safeBase))
        retrySpecs[id] = spec
        val totalZipBytes = files.sumOf { it.sizeBytes.coerceAtLeast(0L) }
        uploadTracker.start(
            id = id,
            fileName = "$safeBase.zip",
            totalBytes = totalZipBytes,
            chatId = request.chatId,
            status = UploadStatus.PACKING,
            statusDetail = if (request.encryption.enabled) "Packing & encrypting ${files.size} file(s)…" else "Packing ${files.size} file(s)…",
            isEncrypted = request.encryption.enabled,
        )
        launchTrackedJob(id) {
            if (id !in cancelledIds) {
                persistPendingSpec(
                    id = id,
                    spec = spec,
                    displayName = "$safeBase.zip",
                    totalBytes = totalZipBytes,
                    status = if (id in pausedIds) UploadStatus.PAUSED.name else UploadStatus.PACKING.name,
                )
            }
            executeZipTask(id, spec)
        }
        return id
    }

    fun pause(uploadId: String) {
        cancelledIds.remove(uploadId)
        waitingForWifiIds.remove(uploadId)
        pausedIds.add(uploadId)
        activeJobs.remove(uploadId)?.cancel()
        activeReservations.remove(uploadId)?.let { duplicateDetector.releaseInFlight(it) }
        uploadTracker.markPaused(uploadId, canRetry = retrySpecs.containsKey(uploadId))
        scope.launch { runCatching { pendingUploadDao.updateStatus(uploadId, UploadStatus.PAUSED.name) } }
    }

    fun resume(uploadId: String) {
        waitingForWifiIds.remove(uploadId)
        pausedIds.remove(uploadId)
        cancelledIds.remove(uploadId)
        retry(uploadId)
    }

    fun cancel(uploadId: String) {
        waitingForWifiIds.remove(uploadId)
        pausedIds.remove(uploadId)
        interruptedOnRestartIds.remove(uploadId)
        val specToCleanup = retrySpecs.remove(uploadId)
        val running = activeJobs.remove(uploadId)
        if (running != null) {
            cancelledIds.add(uploadId)
            running.cancel()
        } else {
            cancelledIds.remove(uploadId)
        }
        activeReservations.remove(uploadId)?.let { duplicateDetector.releaseInFlight(it) }
        uploadTracker.markCancelled(uploadId, canRetry = false)
        if (running == null) {
            runCatching {
                val stagingRoot = File(ctx.cacheDir, STAGING_DIR_NAME)
                val exact = safeTaskDirName(uploadId)
                val singlePrefix = "${exact}_"
                val zipPrefix = "zip_${uploadId.take(18)}_"
                val splitPrefix = "split_${uploadId.take(16)}_"
                stagingRoot.listFiles()?.forEach { child ->
                    val name = child.name
                    if (name == exact ||
                        name.startsWith(singlePrefix) ||
                        name.startsWith(zipPrefix) ||
                        name.startsWith(splitPrefix)
                    ) {
                        runCatching { child.deleteRecursively() }
                    }
                }
            }
        }
        cleanupDurableShareFiles(specToCleanup)
        scope.launch { runCatching { pendingUploadDao.deleteById(uploadId) } }
    }

    fun dismissUpload(uploadId: String) {
        val spec = retrySpecs[uploadId]
        evictTerminalState(uploadId, dropRetrySpec = true)
        cleanupDurableShareFiles(spec)
        uploadTracker.dismiss(uploadId)
        scope.launch { runCatching { pendingUploadDao.deleteById(uploadId) } }
    }

    fun clearCompletedUploads() {
        val terminalIds = uploads.value.items
            .filter {
                it.status == UploadStatus.DONE ||
                    it.status == UploadStatus.FAILED ||
                    it.status == UploadStatus.CANCELLED
            }
            .map { it.id }
        terminalIds.forEach { id ->
            val spec = retrySpecs[id]
            evictTerminalState(id, dropRetrySpec = true)
            cleanupDurableShareFiles(spec)
        }
        uploadTracker.clearCompleted()
        if (terminalIds.isNotEmpty()) {
            scope.launch {
                terminalIds.forEach { id -> runCatching { pendingUploadDao.deleteById(id) } }
            }
        }
    }

    private fun evictTerminalState(uploadId: String, dropRetrySpec: Boolean) {
        pausedIds.remove(uploadId)
        cancelledIds.remove(uploadId)
        waitingForWifiIds.remove(uploadId)
        interruptedOnRestartIds.remove(uploadId)
        if (dropRetrySpec) {
            retrySpecs.remove(uploadId)
        }
    }

    private fun safeTaskDirName(uploadId: String): String =
        uploadId.replace(Regex("[^A-Za-z0-9_-]"), "_").take(80)

    fun pauseAll() {
        uploads.value.items.filter { it.status.isActive }.forEach { pause(it.id) }
    }

    fun resumeAll() {
        uploads.value.items.filter { it.status == UploadStatus.PAUSED }.forEach { resume(it.id) }
    }

    fun cancelAll() {
        batchJobs.values.toList().forEach { it.cancel() }
        batchJobs.clear()
        uploads.value.items.filter { it.status.isInQueue }.forEach { cancel(it.id) }
        activeReservations.keys.toList().forEach { k ->
            activeReservations.remove(k)?.let { duplicateDetector.releaseInFlight(it) }
        }
    }

    fun retry(uploadId: String) {
        val spec = retrySpecs[uploadId] ?: return
        if (activeJobs[uploadId]?.isActive == true) return
        waitingForWifiIds.remove(uploadId)
        pausedIds.remove(uploadId)
        cancelledIds.remove(uploadId)
        when (spec) {
            is UploadRetrySpec.SingleFile -> {
                val shownName = if (spec.options.encryption.enabled) {
                    "${sanitizeLeafName(spec.file.displayName)}.tgenc"
                } else {
                    sanitizeLeafName(spec.file.displayName)
                }
                uploadTracker.start(
                    id = uploadId,
                    fileName = shownName,
                    totalBytes = spec.file.sizeBytes,
                    chatId = spec.chatId,
                    status = UploadStatus.QUEUED,
                    statusDetail = spec.virtualPath.takeIf { it.isNotBlank() },
                    isEncrypted = spec.options.encryption.enabled,
                )
                launchTrackedJob(uploadId) {
                    runCatching { pendingUploadDao.updateStatus(uploadId, UploadStatus.QUEUED.name) }
                    val targetChat = resolveChatId(spec.chatId)
                    if (targetChat == 0L) {
                        uploadTracker.markFailed(uploadId, "Telegram session not ready", canRetry = true)
                        runCatching { pendingUploadDao.updateStatus(uploadId, UploadStatus.FAILED.name) }
                        return@launchTrackedJob
                    }
                    val resolvedSpec = spec.copy(chatId = targetChat)
                    retrySpecs[uploadId] = resolvedSpec
                    val dupIndex = duplicateDetector.buildIndex(targetChat)
                    val claimed = ConcurrentHashMap.newKeySet<String>().apply {
                        dupIndex.allRows.forEach { add(logicalFolderKey(it.virtualPath, it.fileName)) }
                    }
                    val outcome = executeSingleFileTask(uploadId, resolvedSpec, claimed, dupIndex)
                    if (outcome == SingleTaskOutcome.UPLOADED) {
                        if (resolvedSpec.virtualPath.isNotBlank()) {
                            cloudSyncManager.schedulePushMetadata()
                        }
                        if (resolvedSpec.options.encryption.enabled) {
                            cloudSyncManager.schedulePushVaultIndex()
                        }
                        _completedChatEvents.tryEmit(targetChat)
                    }
                }
            }
            is UploadRetrySpec.FolderZip -> {
                uploadTracker.start(
                    id = uploadId,
                    fileName = "${spec.request.baseName}.zip",
                    totalBytes = 0L,
                    chatId = spec.request.chatId,
                    status = UploadStatus.PACKING,
                    isEncrypted = spec.request.encryption.enabled,
                )
                launchTrackedJob(uploadId) {
                    runCatching { pendingUploadDao.updateStatus(uploadId, UploadStatus.PACKING.name) }
                    executeZipTask(uploadId, spec)
                }
            }
            is UploadRetrySpec.UrisZip -> {
                uploadTracker.start(
                    id = uploadId,
                    fileName = "${spec.request.baseName}.zip",
                    totalBytes = spec.files.sumOf { it.sizeBytes.coerceAtLeast(0L) },
                    chatId = spec.request.chatId,
                    status = UploadStatus.PACKING,
                    isEncrypted = spec.request.encryption.enabled,
                )
                launchTrackedJob(uploadId) {
                    runCatching { pendingUploadDao.updateStatus(uploadId, UploadStatus.PACKING.name) }
                    executeZipTask(uploadId, spec)
                }
            }
        }
    }

    fun retryAllFailed() {
        val failedIds = uploads.value.items
            .filter { it.status == UploadStatus.FAILED && it.canRetry }
            .map { it.id }
        failedIds.forEach { retry(it) }
    }

    fun detectEncryptedFormat(file: File): EncryptedFileFormat = backupCrypto.detectFormat(file)

    suspend fun decryptLocalFile(
        encryptedFile: File,
        originalDisplayName: String,
        passphrase: String? = null,
        saveToDownloads: Boolean = false,
        chatId: Long = 0L,
        messageId: Long = 0L,
        onProgress: ((Long, Long) -> Unit)? = null,
    ): DecryptOutcome = withContext(dispatchers.io) {
        if (!encryptedFile.isFile) {
            return@withContext DecryptOutcome.Failed("Encrypted file is not cached locally yet")
        }
        val cleanName = sanitizeLeafName(BackupCrypto.stripEncryptedExtension(originalDisplayName))
        val outDir = File(ctx.cacheDir, "decrypted").apply { mkdirs() }
        val tmpOut = File(outDir, ".tmp_${UUID.randomUUID()}_$cleanName")
        val finalOut = File(outDir, cleanName)
        return@withContext try {
            backupCrypto.decryptFile(
                inputFile = encryptedFile,
                outputFile = tmpOut,
                passphrase = passphrase,
                onProgress = onProgress,
            )
            if (finalOut.exists()) finalOut.delete()
            if (!tmpOut.renameTo(finalOut)) {
                tmpOut.copyTo(finalOut, overwrite = true)
                tmpOut.delete()
            }
            val mime = guessMimeType(cleanName)
            if (chatId != 0L && messageId != 0L &&
                mediaThumbnailCache.getEncryptedThumbnailPath(chatId, messageId) == null
            ) {
                runCatching {
                    mediaThumbnailCache.generateAndSyncEncryptedThumb(
                        chatId = chatId,
                        messageId = messageId,
                        localPath = finalOut.absolutePath,
                        mimeType = mime,
                        originalFileName = cleanName,
                    )
                }
            }
            var savedFile = finalOut
            if (saveToDownloads) {
                val exported = writeDecryptedToDownloads(finalOut, cleanName, mime)
                    ?: run {
                        runCatching { finalOut.delete() }
                        return@withContext DecryptOutcome.Failed("Could not save decrypted file to Downloads")
                    }
                savedFile = exported
                // Never leave Vault plaintext in cacheDir/decrypted once exported to Downloads.
                runCatching { finalOut.delete() }
            }
            DecryptOutcome.Success(
                file = savedFile,
                displayName = cleanName,
                mimeType = mime,
                savedToDownloads = saveToDownloads,
            )
        } catch (e: WrongPassphraseException) {
            runCatching { tmpOut.delete() }
            DecryptOutcome.WrongPassphrase(e.message ?: "Incorrect key or passphrase")
        } catch (e: CancellationException) {
            runCatching { tmpOut.delete() }
            throw e
        } catch (t: Throwable) {
            runCatching { tmpOut.delete() }
            Log.w("UploadManager: decryptLocalFile failed", t)
            DecryptOutcome.Failed(t.message ?: "Decryption failed")
        }
    }

    private suspend fun executeSingleFileTask(
        id: String,
        spec: UploadRetrySpec.SingleFile,
        claimedNames: MutableSet<String>,
        dupIndex: DuplicateDetector.ChatDuplicateIndex,
    ): SingleTaskOutcome {
        val myJob = currentCoroutineContext()[Job]
        val attemptToken = UUID.randomUUID().toString().take(8)
        if (id in cancelledIds) {
            uploadTracker.markCancelled(id)
            withContext(NonCancellable) { runCatching { pendingUploadDao.deleteById(id) } }
            return SingleTaskOutcome.OTHER
        }
        if (id in pausedIds) {
            val isWifiWait = id in waitingForWifiIds
            uploadTracker.markPaused(id, detail = if (isWifiWait) "Waiting for Wi-Fi…" else "Paused")
            withContext(NonCancellable) {
                runCatching {
                    pendingUploadDao.updateStatus(
                        id,
                        if (isWifiWait) STATUS_WAITING_WIFI else UploadStatus.PAUSED.name,
                    )
                }
            }
            return SingleTaskOutcome.OTHER
        }
        if (shouldDeferForWifi(spec.options.wifiOnly)) {
            markWaitingForWifi(id)
            return SingleTaskOutcome.OTHER
        }
        val chatId = spec.chatId
        val item = spec.file
        val options = spec.options
        val maxLimit = runCatching { telegramClient.maxUploadSizeBytes() }
            .getOrDefault(TelegramClient.MAX_FILE_SIZE_STANDARD)
        val rawName = sanitizeLeafName(item.displayName)
        val desiredName = if (options.encryption.enabled && !BackupCrypto.isEncryptedFileName(rawName)) {
            "$rawName${BackupCrypto.ENCRYPTED_EXT}"
        } else {
            rawName
        }
        val effectiveMime = if (options.encryption.enabled) "application/octet-stream" else item.mimeType.ifBlank { guessMimeType(rawName) }
        val customPass = if (options.encryption.enabled && !options.encryption.useSavedPassphrase) {
            options.encryption.customPassphrase
        } else {
            null
        }

        val normVpath = spec.virtualPath.trim('/')
        val dupCheck = duplicateDetector.checkDuplicate(
            index = dupIndex,
            candidate = DuplicateDetector.Candidate(
                chatId = chatId,
                virtualPath = normVpath,
                displayName = desiredName,
                plaintextSize = item.sizeBytes,
                lastModifiedMs = spec.lastModifiedMs,
                uri = item.uri,
                isEncrypted = options.encryption.enabled,
                customPassphrase = customPass,
                isStorageSaver = false,
            ),
        )
        var targetName = desiredName
        var inFlightReservation: DuplicateDetector.InFlightReservation? = null
        val precomputedSha = dupCheck.computedSha256
        val precomputedBlindedSha = dupCheck.computedBlindedHash

        when (options.conflictStrategy) {
            UploadConflictStrategy.SKIP -> {
                val key = logicalFolderKey(normVpath, targetName)
                if (dupCheck.isDuplicate || !claimedNames.add(key)) {
                    uploadTracker.completeUpload(id, detail = "Skipped — already uploaded")
                    evictTerminalState(id, dropRetrySpec = true)
                    withContext(NonCancellable) { runCatching { pendingUploadDao.deleteById(id) } }
                    activeJobs.remove(id)
                    return SingleTaskOutcome.SKIPPED
                }
                inFlightReservation = duplicateDetector.reserveInFlight(
                    chatId = chatId,
                    virtualPath = normVpath,
                    displayName = targetName,
                    plaintextSha256 = precomputedSha,
                    blindedHash = precomputedBlindedSha,
                )
                if (inFlightReservation == null) {
                    uploadTracker.completeUpload(id, detail = "Skipped — already uploaded")
                    evictTerminalState(id, dropRetrySpec = true)
                    withContext(NonCancellable) { runCatching { pendingUploadDao.deleteById(id) } }
                    activeJobs.remove(id)
                    return SingleTaskOutcome.SKIPPED
                }
            }
            UploadConflictStrategy.KEEP_BOTH -> {
                targetName = claimUniqueName(normVpath, desiredName, claimedNames)
                uploadTracker.updatePhase(id, UploadStatus.QUEUED, fileName = targetName)
                inFlightReservation = duplicateDetector.reserveInFlight(
                    chatId = chatId,
                    virtualPath = normVpath,
                    displayName = targetName,
                    plaintextSha256 = null,
                    blindedHash = null,
                )
            }
            UploadConflictStrategy.REPLACE -> {
                claimedNames.add(logicalFolderKey(normVpath, targetName))
                inFlightReservation = duplicateDetector.reserveInFlight(
                    chatId = chatId,
                    virtualPath = normVpath,
                    displayName = targetName,
                    plaintextSha256 = null,
                    blindedHash = null,
                )
            }
        }
        inFlightReservation?.let { activeReservations[id] = it }

        val isHeavy = item.sizeBytes >= LARGE_FILE_THRESHOLD_BYTES ||
            (item.sizeBytes > maxLimit && options.autoSplitOversized)
        val diskSlotSemaphore = if (isHeavy) heavyJobSemaphore else smallDiskSlotSemaphore

        data class PreparedStage(
            val fileToUpload: File? = null,
            val finalMime: String = effectiveMime,
            val encryptedThumbBytes: ByteArray? = null,
            val captureDateMs: Long = spec.lastModifiedMs.takeIf { it > 0L } ?: System.currentTimeMillis(),
            val oversizedSplitSource: File? = null,
            val plaintextSha256: String? = precomputedSha,
            val rawPlaintextSize: Long = item.sizeBytes,
            val abortOutcome: SingleTaskOutcome? = null,
        )

        val stagingDir = File(ctx.cacheDir, STAGING_DIR_NAME).apply { mkdirs() }
        val taskDir = File(stagingDir, "${safeTaskDirName(id)}_$attemptToken").also {
            activeStagingDirs.add(it.name)
            it.mkdirs()
        }
        var stagedFile: File? = null
        var encryptedFile: File? = null
        try {
            return diskSlotSemaphore.withPermit {
            val prepared = stagingSemaphore.withPermit {
                if (id in cancelledIds) {
                    uploadTracker.markCancelled(id)
                    withContext(NonCancellable) { runCatching { pendingUploadDao.deleteById(id) } }
                    return@withPermit PreparedStage(abortOutcome = SingleTaskOutcome.OTHER)
                }
                if (id in pausedIds) {
                    val isWifiWait = id in waitingForWifiIds
                    uploadTracker.markPaused(id, detail = if (isWifiWait) "Waiting for Wi-Fi…" else "Paused")
                    withContext(NonCancellable) {
                        runCatching {
                            pendingUploadDao.updateStatus(
                                id,
                                if (isWifiWait) STATUS_WAITING_WIFI else UploadStatus.PAUSED.name,
                            )
                        }
                    }
                    return@withPermit PreparedStage(abortOutcome = SingleTaskOutcome.OTHER)
                }
                if (shouldDeferForWifi(options.wifiOnly)) {
                    markWaitingForWifi(id)
                    return@withPermit PreparedStage(abortOutcome = SingleTaskOutcome.OTHER)
                }

                currentCoroutineContext().ensureActive()
                if (!options.encryption.enabled && item.uri.scheme == "file") {
                    val direct = item.uri.path?.let(::File)?.takeIf { it.isFile && it.length() > 0L }
                    if (direct != null) {
                        val rawSize = direct.length()
                        val sha = precomputedSha ?: duplicateDetector.computeSha256Cached(
                            item.uri,
                            rawSize,
                            direct.lastModified(),
                        )
                        if (rawSize > maxLimit) {
                            if (!options.autoSplitOversized) {
                                val limitGb = maxLimit / (1024L * 1024 * 1024)
                                failAndPersistUpload(id, "File exceeds $limitGb GB limit", canRetry = false)
                                return@withPermit PreparedStage(abortOutcome = SingleTaskOutcome.OTHER)
                            }
                            val capMs = extractCaptureTimestampMs(direct, item.mimeType, spec.lastModifiedMs)
                            return@withPermit PreparedStage(
                                captureDateMs = capMs,
                                oversizedSplitSource = direct,
                                plaintextSha256 = sha,
                                rawPlaintextSize = rawSize,
                            )
                        }
                        val capMs = extractCaptureTimestampMs(direct, item.mimeType, spec.lastModifiedMs)
                        return@withPermit PreparedStage(
                            fileToUpload = direct,
                            finalMime = effectiveMime,
                            captureDateMs = capMs,
                            plaintextSha256 = sha,
                            rawPlaintextSize = rawSize,
                        )
                    }
                }

                val canDirectStreamEncrypt = options.encryption.enabled &&
                    item.sizeBytes in 1L..maxLimit &&
                    (
                        !options.encryption.useSavedPassphrase ||
                            !backupCrypto.hasVaultPassphrase() ||
                            classifyFile(item.mimeType, rawName) !in setOf(
                                FileBucket.IMAGES,
                                FileBucket.VIDEOS,
                                FileBucket.PDF,
                                FileBucket.ARCHIVES,
                            )
                    )

                if (canDirectStreamEncrypt) {
                    val estNeeded = item.sizeBytes + (item.sizeBytes / 50L) + 65_536L
                    if (!hasEnoughDiskSpace(stagingDir, estNeeded)) {
                        failAndPersistUpload(id, "Not enough free storage space to stage file", canRetry = false)
                        return@withPermit PreparedStage(abortOutcome = SingleTaskOutcome.OTHER)
                    }
                    val captureDateMs = spec.lastModifiedMs.takeIf { it > 0L } ?: System.currentTimeMillis()
                    uploadTracker.updatePhase(
                        id = id,
                        status = UploadStatus.ENCRYPTING,
                        detail = if (options.encryption.useSavedPassphrase) "Encrypting (PassVault)…" else "Encrypting (AES-256)…",
                        progress = 0f,
                        fileName = targetName,
                        isEncrypted = true,
                    )
                    val encOut = File(taskDir, targetName)
                    encryptedFile = encOut
                    val stream = openUriStream(item.uri)
                        ?: throw IllegalStateException("Cannot open selected file")
                    var digestStream: DigestInputStream? = null
                    stream.use { rawInput ->
                        val input = if (precomputedSha == null) {
                            DigestInputStream(rawInput, MessageDigest.getInstance("SHA-256")).also { digestStream = it }
                        } else {
                            rawInput
                        }
                        backupCrypto.encryptInputStream(
                            input = input,
                            outputFile = encOut,
                            passphrase = customPass,
                            totalBytes = item.sizeBytes,
                            onProgress = { done, tot ->
                                if (tot > 0L) {
                                    uploadTracker.updatePhase(
                                        id = id,
                                        status = UploadStatus.ENCRYPTING,
                                        progress = (done.toFloat() / tot.toFloat()).coerceIn(0f, 1f),
                                    )
                                }
                            },
                            cancelCheck = { id in cancelledIds || id in pausedIds },
                        )
                    }
                    val stageSha = precomputedSha ?: digestStream?.messageDigest?.digest()?.let(DuplicateDetector::toHex)
                    PreparedStage(
                        fileToUpload = encOut,
                        finalMime = "application/octet-stream",
                        captureDateMs = captureDateMs,
                        plaintextSha256 = stageSha,
                        rawPlaintextSize = item.sizeBytes,
                    )
                } else {
                    val estNeeded = if (options.encryption.enabled) item.sizeBytes * 2L else item.sizeBytes
                    if (!hasEnoughDiskSpace(stagingDir, estNeeded)) {
                        failAndPersistUpload(id, "Not enough free storage space to stage file", canRetry = false)
                        return@withPermit PreparedStage(abortOutcome = SingleTaskOutcome.OTHER)
                    }

                    val plainStageName = BackupCrypto.stripEncryptedExtension(targetName)
                    val tempRaw = File(taskDir, plainStageName)
                    stagedFile = tempRaw
                    val digestForReuse = if (!tempRaw.isFile || tempRaw.length() <= 0L) {
                        uploadTracker.updatePhase(id, UploadStatus.PREPARING, detail = "Copying to staging…", fileName = targetName)
                        val stream = openUriStream(item.uri)
                            ?: throw IllegalStateException("Cannot open selected file")
                        var digestStream: DigestInputStream? = null
                        stream.use { rawInput ->
                            val input = if (precomputedSha == null) {
                                DigestInputStream(rawInput, MessageDigest.getInstance("SHA-256")).also { digestStream = it }
                            } else {
                                rawInput
                            }
                            FileOutputStream(tempRaw).use { out ->
                                copyWithCancel(input, out)
                            }
                        }
                        digestStream?.messageDigest?.digest()?.let(DuplicateDetector::toHex)
                    } else {
                        null
                    }

                    val rawSize = tempRaw.length()
                    val stageSha = precomputedSha ?: digestForReuse
                        ?: runCatching { duplicateDetector.computeSha256Cached(Uri.fromFile(tempRaw), rawSize, tempRaw.lastModified()) }.getOrNull()
                    val captureDateMs = extractCaptureTimestampMs(tempRaw, item.mimeType, spec.lastModifiedMs)

                    if (rawSize > maxLimit) {
                        if (!options.autoSplitOversized) {
                            val limitGb = maxLimit / (1024L * 1024 * 1024)
                            failAndPersistUpload(id, "File exceeds $limitGb GB limit", canRetry = false)
                            return@withPermit PreparedStage(abortOutcome = SingleTaskOutcome.OTHER)
                        }
                        val splitEncThumbBytes = if (
                            options.encryption.enabled &&
                            options.encryption.useSavedPassphrase &&
                            backupCrypto.hasVaultPassphrase()
                        ) {
                            runCatching {
                                mediaThumbnailCache.buildEncryptedThumbnailBytes(
                                    localPath = tempRaw.absolutePath,
                                    mimeType = item.mimeType.ifBlank { guessMimeType(rawName) },
                                    originalFileName = rawName,
                                )
                            }.getOrNull()
                        } else {
                            null
                        }
                        return@withPermit PreparedStage(
                            captureDateMs = captureDateMs,
                            oversizedSplitSource = tempRaw,
                            encryptedThumbBytes = splitEncThumbBytes,
                            plaintextSha256 = stageSha,
                            rawPlaintextSize = rawSize,
                        )
                    }

                    val encryptedThumbBytes = if (
                        options.encryption.enabled &&
                        options.encryption.useSavedPassphrase &&
                        backupCrypto.hasVaultPassphrase()
                    ) {
                        runCatching {
                            mediaThumbnailCache.buildEncryptedThumbnailBytes(
                                localPath = tempRaw.absolutePath,
                                mimeType = item.mimeType.ifBlank { guessMimeType(rawName) },
                                originalFileName = rawName,
                            )
                        }.getOrNull()
                    } else {
                        null
                    }

                    var finalFile = tempRaw
                    var finalMime = effectiveMime
                    if (options.encryption.enabled) {
                        uploadTracker.updatePhase(
                            id = id,
                            status = UploadStatus.ENCRYPTING,
                            detail = if (options.encryption.useSavedPassphrase) "Encrypting (PassVault)…" else "Encrypting (AES-256)…",
                            progress = 0f,
                            isEncrypted = true,
                        )
                        val encOut = File(taskDir, targetName)
                        encryptedFile = encOut
                        backupCrypto.encryptFile(
                            inputFile = tempRaw,
                            outputFile = encOut,
                            passphrase = customPass,
                            onProgress = { done, tot ->
                                if (tot > 0L) {
                                    uploadTracker.updatePhase(
                                        id = id,
                                        status = UploadStatus.ENCRYPTING,
                                        progress = (done.toFloat() / tot.toFloat()).coerceIn(0f, 1f),
                                    )
                                }
                            },
                            cancelCheck = { id in cancelledIds || id in pausedIds },
                        )
                        tempRaw.delete()
                        finalFile = encOut
                        finalMime = "application/octet-stream"
                    }
                    PreparedStage(
                        fileToUpload = finalFile,
                        finalMime = finalMime,
                        encryptedThumbBytes = encryptedThumbBytes,
                        captureDateMs = captureDateMs,
                        plaintextSha256 = stageSha,
                        rawPlaintextSize = rawSize,
                    )
                }
            }

                prepared.abortOutcome?.let { return@withPermit it }

                val finalSha = prepared.plaintextSha256
                val blindedShaTag = finalSha?.let { backupCrypto.computeBlindedContentTag(it, customPass) }
                val blindedPathTag = if (options.encryption.enabled && normVpath.isNotEmpty()) {
                    backupCrypto.computeBlindedPathTag(normVpath, customPass)
                } else {
                    null
                }
                val blindedShaFormatted = blindedShaTag?.let(BackupCrypto::formatBlindedContentHash)

                val splitSrc = prepared.oversizedSplitSource
                if (splitSrc != null) {
                    val splitOk = if (isHeavy) {
                        uploadOversizedSingleFileSplit(
                            id = id,
                            chatId = chatId,
                            sourceFile = splitSrc,
                            displayName = rawName,
                            mimeType = effectiveMime,
                            maxPartBytes = (maxLimit * 92L / 100L),
                            options = options,
                            virtualPath = spec.virtualPath,
                            captureDateMs = prepared.captureDateMs,
                            stagingDir = stagingDir,
                            plaintextSha256 = finalSha,
                            originalSize = prepared.rawPlaintextSize,
                            dupIndex = dupIndex,
                            encryptedThumbBytes = prepared.encryptedThumbBytes,
                        )
                    } else {
                        heavyJobSemaphore.withPermit {
                            uploadOversizedSingleFileSplit(
                                id = id,
                                chatId = chatId,
                                sourceFile = splitSrc,
                                displayName = rawName,
                                mimeType = effectiveMime,
                                maxPartBytes = (maxLimit * 92L / 100L),
                                options = options,
                                virtualPath = spec.virtualPath,
                                captureDateMs = prepared.captureDateMs,
                                stagingDir = stagingDir,
                                plaintextSha256 = finalSha,
                                originalSize = prepared.rawPlaintextSize,
                                dupIndex = dupIndex,
                                encryptedThumbBytes = prepared.encryptedThumbBytes,
                            )
                        }
                    }
                    if (splitOk) {
                        waitingForWifiIds.remove(id)
                        if (spec.virtualPath.isNotBlank()) {
                            cloudSyncManager.schedulePushMetadata()
                        }
                        if (options.encryption.enabled) {
                            cloudSyncManager.schedulePushVaultIndex()
                        }
                        evictTerminalState(id, dropRetrySpec = true)
                        cleanupDurableShareFiles(spec)
                        withContext(NonCancellable) { runCatching { pendingUploadDao.deleteById(id) } }
                    }
                    return@withPermit if (splitOk) SingleTaskOutcome.UPLOADED else SingleTaskOutcome.OTHER
                }

                val fileToUpload = prepared.fileToUpload
                    ?: throw IllegalStateException("Staged upload file missing")
                val finalMime = prepared.finalMime
                val uploadSize = fileToUpload.length()

                suspend fun performSingleUpload(): SingleTaskOutcome {
                    if (id in cancelledIds) {
                        uploadTracker.markCancelled(id)
                        withContext(NonCancellable) { runCatching { pendingUploadDao.deleteById(id) } }
                        return SingleTaskOutcome.OTHER
                    }
                    if (id in pausedIds) {
                        val isWifiWait = id in waitingForWifiIds
                        uploadTracker.markPaused(id, detail = if (isWifiWait) "Waiting for Wi-Fi…" else "Paused")
                        withContext(NonCancellable) {
                            runCatching {
                                pendingUploadDao.updateStatus(
                                    id,
                                    if (isWifiWait) STATUS_WAITING_WIFI else UploadStatus.PAUSED.name,
                                )
                            }
                        }
                        return SingleTaskOutcome.OTHER
                    }
                    if (shouldDeferForWifi(options.wifiOnly)) {
                        markWaitingForWifi(id)
                        return SingleTaskOutcome.OTHER
                    }

                    uploadTracker.updatePhase(
                        id = id,
                        status = UploadStatus.UPLOADING,
                        detail = null,
                        progress = 0f,
                        totalBytes = uploadSize,
                        fileName = targetName,
                        isEncrypted = options.encryption.enabled,
                    )

                    val captionTag = TelegramPathTag.formatMetadataCaption(
                        virtualPath = spec.virtualPath,
                        plaintextSha256 = finalSha,
                        isEncrypted = options.encryption.enabled,
                        blindedPathTag = blindedPathTag,
                        blindedShaTag = blindedShaTag,
                    )
                    val uploadResult = uploadWithRetry(
                        id = id,
                        chatId = chatId,
                        localPath = fileToUpload.absolutePath,
                        fileName = targetName,
                        mimeType = finalMime,
                        caption = captionTag,
                    )

                    val thumbPath = if (options.encryption.enabled) {
                        val encBytes = prepared.encryptedThumbBytes
                        if (encBytes != null) {
                            runCatching {
                                mediaThumbnailCache.saveAndSyncEncryptedThumbBytes(
                                    chatId = chatId,
                                    messageId = uploadResult.messageId,
                                    encryptedBytes = encBytes,
                                )
                            }.getOrNull()
                        } else {
                            null
                        }
                    } else {
                        val promoted = uploadResult.generatedThumbPath?.let { prebuilt ->
                            runCatching {
                                mediaThumbnailCache.promotePrebuiltThumbnail(
                                    chatId = chatId,
                                    messageId = uploadResult.messageId,
                                    sourcePath = prebuilt,
                                )
                            }.getOrNull()
                        }
                        promoted ?: runCatching {
                            mediaThumbnailCache.generateFromLocalFile(
                                chatId = chatId,
                                messageId = uploadResult.messageId,
                                localPath = fileToUpload.absolutePath,
                                mimeType = finalMime,
                                fileName = targetName,
                            )
                        }.getOrNull()
                    }

                    val cachedEntity = FileCacheEntity(
                        messageId = uploadResult.messageId,
                        chatId = chatId,
                        fileName = targetName,
                        fileSize = uploadSize,
                        mimeType = finalMime,
                        thumbnailPath = thumbPath,
                        remoteId = uploadResult.remoteId,
                        date = prepared.captureDateMs,
                        lastAccessed = System.currentTimeMillis(),
                        virtualPath = spec.virtualPath,
                        isEncryptedVault = options.encryption.enabled,
                        contentSha256 = finalSha,
                        originalSize = prepared.rawPlaintextSize.coerceAtLeast(0L),
                    )
                    fileCacheDao.upsertAll(listOf(cachedEntity))
                    duplicateDetector.recordUploaded(
                        index = dupIndex,
                        entity = cachedEntity,
                        plaintextSha256 = finalSha,
                        blindedHash = blindedShaFormatted,
                        blindedPathTag = blindedPathTag,
                    )

                    if (spec.virtualPath.isNotBlank()) {
                        cloudSyncManager.noteVirtualPathChanged(
                            chatId = chatId,
                            messageId = uploadResult.messageId,
                            virtualPath = spec.virtualPath,
                            schedulePush = false,
                        )
                    }
                    if (!finalSha.isNullOrBlank()) {
                        cloudSyncManager.noteContentHashRecorded(
                            chatId = chatId,
                            messageId = uploadResult.messageId,
                            sha256 = finalSha,
                            originalSize = prepared.rawPlaintextSize,
                            isPrivateOrEncrypted = options.encryption.enabled,
                            schedulePush = false,
                        )
                    }

                    if (options.conflictStrategy == UploadConflictStrategy.REPLACE) {
                        val replaceTargets = duplicateDetector.findAllMatchesForReplace(
                            index = dupIndex,
                            virtualPath = normVpath,
                            displayName = targetName,
                            plaintextSha256 = finalSha,
                            blindedHash = blindedShaFormatted,
                            customPassphrase = customPass,
                        ).filter { it.messageId != uploadResult.messageId }
                        val deletedIds = ArrayList<Long>()
                        replaceTargets.forEach { old ->
                            val partIds = ChunkedFileManifest.fromJson(old.chunkManifestJson)
                                ?.parts
                                ?.map { it.messageId }
                                .orEmpty()
                            deletedIds += (listOf(old.messageId) + partIds).distinct()
                        }
                        val distinctDeleteIds = deletedIds.distinct()
                        if (distinctDeleteIds.isNotEmpty()) {
                            val remotelyDeletedIds = ArrayList<Long>()
                            if (distinctDeleteIds.size == 1) {
                                if (runCatching { telegramClient.deleteMessage(chatId, distinctDeleteIds.first()) }.isSuccess) {
                                    remotelyDeletedIds += distinctDeleteIds.first()
                                }
                            } else {
                                for (chunk in distinctDeleteIds.chunked(100)) {
                                    if (runCatching { telegramClient.deleteMessages(chatId, chunk) }.isSuccess) {
                                        remotelyDeletedIds += chunk
                                    }
                                }
                            }
                            if (remotelyDeletedIds.isNotEmpty()) {
                                runCatching { fileCacheDao.deleteByIds(chatId, remotelyDeletedIds) }
                                runCatching {
                                    cloudSyncManager.onFilesDeleted(
                                        chatId = chatId,
                                        messageIds = remotelyDeletedIds,
                                        permanent = true,
                                    )
                                }
                            }
                        }
                    }

                    runCatching {
                        smartRulesEngine.evaluateAndApply(
                            file = cachedEntity,
                            localSourcePath = if (options.encryption.enabled) null else fileToUpload.absolutePath,
                        )
                    }

                    evictTerminalState(id, dropRetrySpec = true)
                    uploadTracker.completeUpload(id)
                    cleanupDurableShareFiles(spec)
                    withContext(NonCancellable) { runCatching { pendingUploadDao.deleteById(id) } }
                    return SingleTaskOutcome.UPLOADED
                }

                return@withPermit if (isHeavy) {
                    performSingleUpload()
                } else {
                    smallFileSemaphore.withPermit { performSingleUpload() }
                }
            }
            } catch (e: CancellationException) {
                if (!isSuperseded(id, myJob)) {
                    val isWifiWait = id in waitingForWifiIds
                    if (id in pausedIds) {
                        uploadTracker.markPaused(id, detail = if (isWifiWait) "Waiting for Wi-Fi…" else "Paused")
                        withContext(NonCancellable) {
                            runCatching {
                                pendingUploadDao.updateStatus(
                                    id,
                                    if (isWifiWait) STATUS_WAITING_WIFI else UploadStatus.PAUSED.name,
                                )
                            }
                        }
                    } else {
                        waitingForWifiIds.remove(id)
                        uploadTracker.markCancelled(id)
                        withContext(NonCancellable) { runCatching { pendingUploadDao.deleteById(id) } }
                    }
                }
                throw e
            } catch (t: Throwable) {
                Log.w("UploadManager: single file upload failed (id=$id)", t)
                if (!isSuperseded(id, myJob)) {
                    waitingForWifiIds.remove(id)
                    uploadTracker.markFailed(id, t.message ?: "Upload failed", canRetry = true)
                    withContext(NonCancellable) {
                        runCatching { pendingUploadDao.updateStatus(id, UploadStatus.FAILED.name) }
                    }
                }
                return SingleTaskOutcome.OTHER
            } finally {
                val superseded = isSuperseded(id, myJob)
                if (myJob != null) activeJobs.remove(id, myJob) else activeJobs.remove(id)
                inFlightReservation?.let { activeReservations.remove(id, it) }
                duplicateDetector.releaseInFlight(inFlightReservation)
                if (!superseded && id in cancelledIds) {
                    evictTerminalState(id, dropRetrySpec = true)
                }
                runCatching { stagedFile?.delete() }
                runCatching { encryptedFile?.delete() }
                runCatching { taskDir.deleteRecursively() }
                activeStagingDirs.remove(taskDir.name)
                if (!superseded && id !in pausedIds && item.uri.scheme == "file") {
                    runCatching {
                        val safDir = File(ctx.cacheDir, "saf_drafts").canonicalFile
                        val srcFile = item.uri.path?.let(::File)?.canonicalFile
                        if (srcFile != null && srcFile.parentFile == safDir) {
                            srcFile.delete()
                        }
                    }
                }
            }
    }

    private suspend fun uploadOversizedSingleFileSplit(
        id: String,
        chatId: Long,
        sourceFile: File,
        displayName: String,
        mimeType: String = "application/octet-stream",
        maxPartBytes: Long,
        options: NormalUploadOptions,
        virtualPath: String,
        captureDateMs: Long,
        stagingDir: File,
        plaintextSha256: String? = null,
        originalSize: Long = sourceFile.length(),
        dupIndex: DuplicateDetector.ChatDuplicateIndex? = null,
        encryptedThumbBytes: ByteArray? = null,
    ): Boolean {
        val password = resolveEncryptionPassphrase(options.encryption)
        val isEncrypted = password != null
        val customPass = if (isEncrypted && !options.encryption.useSavedPassphrase) {
            options.encryption.customPassphrase
        } else {
            null
        }
        val blindedPathTag = if (isEncrypted && virtualPath.isNotBlank()) {
            backupCrypto.computeBlindedPathTag(virtualPath, customPass)
        } else {
            null
        }
        val blindedShaTag = if (isEncrypted && !plaintextSha256.isNullOrBlank()) {
            backupCrypto.computeBlindedContentTag(plaintextSha256, customPass)
        } else {
            null
        }
        val isStreamableMedia = !isEncrypted && (mimeType.startsWith("video/") || mimeType.startsWith("audio/"))
        uploadTracker.updatePhase(
            id = id,
            status = UploadStatus.PACKING,
            detail = if (isStreamableMedia) "Preparing streamable chunks…" else "Splitting oversized file into volumes…",
            isEncrypted = isEncrypted,
        )
        val splitWorkDir = File(stagingDir, "split_${id.take(16)}_${UUID.randomUUID().toString().take(8)}").also {
            activeStagingDirs.add(it.name)
            it.mkdirs()
        }
        val uploadedMsgIds = mutableListOf<Long>()
        return try {
            if (isStreamableMedia) {
                val totalLen = sourceFile.length()
                val chunkParts = mutableListOf<ChunkPart>()
                val buf = ByteArray(1024 * 1024)
                var globalOffset = 0L
                var partIndex = 1
                sourceFile.inputStream().buffered().use { input ->
                    while (globalOffset < totalLen) {
                        val partLenTarget = minOf(maxPartBytes, totalLen - globalOffset)
                        val partName = "${displayName}.tgpart${partIndex.toString().padStart(3, '0')}"
                        val partFile = File(splitWorkDir, partName)
                        var written = 0L
                        partFile.outputStream().buffered().use { out ->
                            while (written < partLenTarget) {
                                val toRead = minOf(buf.size.toLong(), partLenTarget - written).toInt()
                                val n = input.read(buf, 0, toRead)
                                if (n <= 0) break
                                out.write(buf, 0, n)
                                written += n
                            }
                        }
                        if (written <= 0L) {
                            partFile.delete()
                            break
                        }
                        uploadTracker.updatePhase(
                            id = id,
                            status = UploadStatus.UPLOADING,
                            detail = "Stream chunk $partIndex",
                            progress = 0f,
                            totalBytes = written,
                            fileName = partName,
                            isEncrypted = false,
                        )
                        val isFirstPart = partIndex == 1
                        val partCaption = TelegramPathTag.formatMetadataCaption(
                            virtualPath = if (isFirstPart) virtualPath else ".tgdrive_chunks",
                            plaintextSha256 = if (isFirstPart) plaintextSha256 else null,
                            isEncrypted = false,
                        )
                        val res = uploadWithRetry(
                            id = id,
                            chatId = chatId,
                            localPath = partFile.absolutePath,
                            fileName = partName,
                            mimeType = "application/octet-stream",
                            caption = partCaption,
                        )
                        uploadedMsgIds += res.messageId
                        runCatching { partFile.delete() }
                        chunkParts += ChunkPart(
                            index = partIndex - 1,
                            messageId = res.messageId,
                            remoteId = res.remoteId,
                            offset = globalOffset,
                            size = written,
                            fileName = partName,
                        )
                        globalOffset += written
                        partIndex++
                    }
                }
                val headPart = chunkParts.firstOrNull() ?: return false
                val manifest = ChunkedFileManifest(
                    fileName = displayName,
                    mimeType = mimeType,
                    totalSize = totalLen,
                    sha256 = plaintextSha256,
                    isEncrypted = false,
                    parts = chunkParts,
                )
                val manifestJson = manifest.toJson()
                val primaryEntity = FileCacheEntity(
                    messageId = headPart.messageId,
                    chatId = chatId,
                    fileName = displayName,
                    fileSize = totalLen,
                    mimeType = mimeType,
                    thumbnailPath = null,
                    remoteId = headPart.remoteId,
                    date = captureDateMs,
                    lastAccessed = System.currentTimeMillis(),
                    virtualPath = virtualPath,
                    isEncryptedVault = false,
                    contentSha256 = plaintextSha256,
                    originalSize = originalSize,
                    chunkManifestJson = manifestJson,
                )
                fileCacheDao.upsertAll(listOf(primaryEntity))
                cloudSyncManager.noteChunkManifestRecorded(
                    chatId = chatId,
                    messageId = headPart.messageId,
                    manifestJson = manifestJson,
                    cryptoVersion = 0,
                    schedulePush = true,
                )
                if (dupIndex != null) {
                    duplicateDetector.recordUploaded(dupIndex, primaryEntity, plaintextSha256 = plaintextSha256)
                }
                if (virtualPath.isNotBlank()) {
                    cloudSyncManager.noteVirtualPathChanged(chatId, headPart.messageId, virtualPath, schedulePush = false)
                }
                if (!plaintextSha256.isNullOrBlank()) {
                    cloudSyncManager.noteContentHashRecorded(
                        chatId = chatId,
                        messageId = headPart.messageId,
                        sha256 = plaintextSha256,
                        originalSize = originalSize,
                        isPrivateOrEncrypted = false,
                        schedulePush = false,
                    )
                }
                uploadTracker.completeUpload(id, detail = "Streamable (${chunkParts.size} chunks)")
                return true
            }

            val uploadedParts = mutableListOf<UploadedZipPartRecord>()
            val chunkParts = mutableListOf<ChunkPart>()
            var zipOffset = 0L
            ZipUploader.zipSingleFileSplit(
                sourceFile = sourceFile,
                displayName = displayName,
                workDir = splitWorkDir,
                maxPartBytes = maxPartBytes,
                password = password,
            ) { part ->
                val partName = part.partFile.name
                val partSize = part.partFile.length()
                val isFirstPart = part.partIndex == 1
                uploadTracker.updatePhase(
                    id = id,
                    status = UploadStatus.UPLOADING,
                    detail = "Volume ${part.partIndex}",
                    progress = 0f,
                    totalBytes = partSize,
                    fileName = partName,
                    isEncrypted = isEncrypted,
                )
                val partCaption = TelegramPathTag.formatMetadataCaption(
                    virtualPath = virtualPath,
                    plaintextSha256 = if (isFirstPart) plaintextSha256 else null,
                    isEncrypted = isEncrypted,
                    blindedPathTag = blindedPathTag,
                    blindedShaTag = if (isFirstPart) blindedShaTag else null,
                )
                val res = uploadWithRetry(
                    id = id,
                    chatId = chatId,
                    localPath = part.partFile.absolutePath,
                    fileName = partName,
                    mimeType = "application/zip",
                    caption = partCaption,
                )
                uploadedMsgIds += res.messageId
                val partSha = if (isFirstPart) plaintextSha256 else null
                val partOrigSize = if (isFirstPart) originalSize else 0L
                val partThumb = if (isFirstPart && isEncrypted && encryptedThumbBytes != null) {
                    runCatching {
                        mediaThumbnailCache.saveAndSyncEncryptedThumbBytes(
                            chatId = chatId,
                            messageId = res.messageId,
                            encryptedBytes = encryptedThumbBytes,
                        )
                    }.getOrNull()
                } else {
                    null
                }
                val entity = FileCacheEntity(
                    messageId = res.messageId,
                    chatId = chatId,
                    fileName = partName,
                    fileSize = partSize,
                    mimeType = "application/zip",
                    thumbnailPath = partThumb,
                    remoteId = res.remoteId,
                    date = captureDateMs,
                    lastAccessed = System.currentTimeMillis(),
                    virtualPath = virtualPath,
                    isEncryptedVault = isEncrypted,
                    contentSha256 = partSha,
                    originalSize = partOrigSize,
                )
                fileCacheDao.upsertAll(listOf(entity))
                chunkParts += ChunkPart(
                    index = part.partIndex - 1,
                    messageId = res.messageId,
                    remoteId = res.remoteId,
                    offset = zipOffset,
                    size = partSize,
                    fileName = partName,
                )
                zipOffset += partSize
                if (dupIndex != null) {
                    duplicateDetector.recordUploaded(dupIndex, entity, plaintextSha256 = partSha)
                }
                if (virtualPath.isNotBlank()) {
                    cloudSyncManager.noteVirtualPathChanged(chatId, res.messageId, virtualPath, schedulePush = false)
                }
                if (!partSha.isNullOrBlank()) {
                    cloudSyncManager.noteContentHashRecorded(
                        chatId = chatId,
                        messageId = res.messageId,
                        sha256 = partSha,
                        originalSize = partOrigSize,
                        isPrivateOrEncrypted = isEncrypted,
                        schedulePush = false,
                    )
                }
                if (part.entries.isNotEmpty()) {
                    indexZipEntries(chatId, res.messageId, partName, part.entries, isEncrypted)
                }
                uploadedParts += UploadedZipPartRecord(
                    fileName = partName,
                    fileSizeBytes = partSize,
                    partIndex = part.partIndex,
                    isSplitVolume = part.isSplitVolume,
                    messageId = res.messageId,
                    entries = part.entries,
                )
            }
            if (chunkParts.size > 1) {
                val manifestJson = ChunkedFileManifest(
                    fileName = displayName,
                    mimeType = "application/zip",
                    totalSize = zipOffset,
                    sha256 = plaintextSha256,
                    isEncrypted = isEncrypted,
                    parts = chunkParts,
                ).toJson()
                val cryptoVer = if (isEncrypted) 2 else 0
                val headMsgId = chunkParts.first().messageId
                runCatching {
                    fileCacheDao.updateChunkManifest(
                        chatId = chatId,
                        messageId = headMsgId,
                        manifestJson = manifestJson,
                        cryptoVersion = cryptoVer,
                    )
                }
                cloudSyncManager.noteChunkManifestRecorded(
                    chatId = chatId,
                    messageId = headMsgId,
                    manifestJson = manifestJson,
                    cryptoVersion = cryptoVer,
                    schedulePush = true,
                )
            }
            uploadTracker.completeUpload(id, detail = "Split into ${uploadedParts.size} volumes")
            true
        } catch (t: Throwable) {
            if (uploadedMsgIds.isNotEmpty()) {
                withContext(NonCancellable) {
                    val rollbackIds = uploadedMsgIds.distinct()
                    for (batch in rollbackIds.chunked(100)) {
                        runCatching { telegramClient.deleteMessages(chatId, batch) }
                    }
                    runCatching { fileCacheDao.deleteByIds(chatId, rollbackIds) }
                    runCatching { cloudSyncManager.onFilesDeleted(chatId, rollbackIds, permanent = true) }
                }
            }
            throw t
        } finally {
            runCatching { splitWorkDir.deleteRecursively() }
            activeStagingDirs.remove(splitWorkDir.name)
        }
    }

    private suspend fun executeZipTask(
        id: String,
        spec: UploadRetrySpec,
    ) {
        val myJob = currentCoroutineContext()[Job]
        val attemptToken = UUID.randomUUID().toString().take(8)
        val request = when (spec) {
            is UploadRetrySpec.FolderZip -> spec.request
            is UploadRetrySpec.UrisZip -> spec.request
            else -> return
        }
        if (id in cancelledIds) {
            uploadTracker.markCancelled(id)
            withContext(NonCancellable) { runCatching { pendingUploadDao.deleteById(id) } }
            return
        }
        if (id in pausedIds) {
            val isWifiWait = id in waitingForWifiIds
            uploadTracker.markPaused(id, detail = if (isWifiWait) "Waiting for Wi-Fi…" else "Paused")
            withContext(NonCancellable) {
                runCatching {
                    pendingUploadDao.updateStatus(
                        id,
                        if (isWifiWait) STATUS_WAITING_WIFI else UploadStatus.PAUSED.name,
                    )
                }
            }
            return
        }
        if (shouldDeferForWifi(request.wifiOnly)) {
            markWaitingForWifi(id)
            return
        }
        heavyJobSemaphore.withPermit {
            if (id in cancelledIds) {
                uploadTracker.markCancelled(id)
                withContext(NonCancellable) { runCatching { pendingUploadDao.deleteById(id) } }
                return@withPermit
            }
            if (id in pausedIds) {
                val isWifiWait = id in waitingForWifiIds
                uploadTracker.markPaused(id, detail = if (isWifiWait) "Waiting for Wi-Fi…" else "Paused")
                withContext(NonCancellable) {
                    runCatching {
                        pendingUploadDao.updateStatus(
                            id,
                            if (isWifiWait) STATUS_WAITING_WIFI else UploadStatus.PAUSED.name,
                        )
                    }
                }
                return@withPermit
            }
            if (shouldDeferForWifi(request.wifiOnly)) {
                markWaitingForWifi(id)
                return@withPermit
            }
            val stagingDir = File(ctx.cacheDir, STAGING_DIR_NAME).apply { mkdirs() }
            val zipWorkDir = File(stagingDir, "zip_${id.take(18)}_$attemptToken").also {
                activeStagingDirs.add(it.name)
                it.mkdirs()
            }
            var manifestFile: File? = null
            var resolvedChatId = 0L
            val uploadedParts = mutableListOf<UploadedZipPartRecord>()
            suspend fun rollbackUploadedParts() {
                if (resolvedChatId == 0L || uploadedParts.isEmpty()) return
                withContext(NonCancellable) {
                    val rollbackIds = uploadedParts.map { it.messageId }.distinct()
                    for (batch in rollbackIds.chunked(100)) {
                        runCatching { telegramClient.deleteMessages(resolvedChatId, batch) }
                    }
                    runCatching { fileCacheDao.deleteByIds(resolvedChatId, rollbackIds) }
                    rollbackIds.forEach { msgId ->
                        runCatching { zipEntryDao.deleteForZip(resolvedChatId, msgId) }
                    }
                    runCatching { cloudSyncManager.onFilesDeleted(resolvedChatId, rollbackIds, permanent = true) }
                }
            }
            try {
                val chatId = resolveChatId(request.chatId)
                if (chatId == 0L) {
                    failAndPersistUpload(id, "Telegram session not ready", canRetry = true)
                    return@withPermit
                }
                resolvedChatId = chatId

                val accountChunkCap = runCatching { telegramClient.safeZipChunkLimitBytes() }
                    .getOrDefault(TelegramClient.SAFE_CHUNK_LIMIT_STANDARD)
                val maxPartBytes = request.maxPartBytesOverride
                    ?.takeIf { it > 0L }
                    ?.coerceAtMost(accountChunkCap)
                    ?: accountChunkCap

                val password = resolveEncryptionPassphrase(request.encryption)
                val isEncrypted = password != null
                val excludeList = ZipExcludeMatcher.parse(request.excludePatterns)

                val summary = when (spec) {
                    is UploadRetrySpec.FolderZip -> {
                        ZipUploader.zipFolderInParts(
                            context = ctx,
                            treeUri = spec.treeUri,
                            workDir = zipWorkDir,
                            baseZipName = request.baseName,
                            maxPartBytes = maxPartBytes,
                            password = password,
                            compressionMode = request.compressionMode,
                            excludePathMatcher = if (excludeList.isEmpty()) {
                                null
                            } else {
                                { relPath, name -> ZipExcludeMatcher.matchesPath(relPath, name, excludeList) }
                            },
                            onZipProgress = { p ->
                                val pct = if (p.totalBytes > 0L) {
                                    (p.bytesPacked.toFloat() / p.totalBytes.toFloat()).coerceIn(0f, 1f)
                                } else {
                                    0f
                                }
                                uploadTracker.updatePhase(
                                    id = id,
                                    status = UploadStatus.PACKING,
                                    detail = "Packing ${p.filesPacked}/${p.totalFiles} · ${p.currentFileName}",
                                    progress = pct,
                                )
                            },
                        ) { part ->
                            handleReadyZipPart(
                                id = id,
                                chatId = chatId,
                                part = part,
                                isEncrypted = isEncrypted,
                                useSavedPassphrase = request.encryption.useSavedPassphrase,
                                zipPassword = password,
                                virtualPath = request.virtualPath,
                                uploadedParts = uploadedParts,
                            )
                        }
                    }
                    is UploadRetrySpec.UrisZip -> {
                        val customNames = spec.files.associate { it.uri to it.displayName }
                        ZipUploader.zipUrisInParts(
                            context = ctx,
                            uris = spec.files.map { it.uri },
                            workDir = zipWorkDir,
                            baseZipName = request.baseName,
                            customNames = customNames,
                            maxPartBytes = maxPartBytes,
                            password = password,
                            compressionMode = request.compressionMode,
                            onZipProgress = { p ->
                                val pct = if (p.totalBytes > 0L) {
                                    (p.bytesPacked.toFloat() / p.totalBytes.toFloat()).coerceIn(0f, 1f)
                                } else {
                                    0f
                                }
                                uploadTracker.updatePhase(
                                    id = id,
                                    status = UploadStatus.PACKING,
                                    detail = "Packing ${p.filesPacked}/${p.totalFiles} · ${p.currentFileName}",
                                    progress = pct,
                                )
                            },
                        ) { part ->
                            handleReadyZipPart(
                                id = id,
                                chatId = chatId,
                                part = part,
                                isEncrypted = isEncrypted,
                                useSavedPassphrase = request.encryption.useSavedPassphrase,
                                zipPassword = password,
                                virtualPath = request.virtualPath,
                                uploadedParts = uploadedParts,
                            )
                        }
                    }
                    else -> error("Invalid ZIP retry spec")
                }

                if (summary.totalFilesProcessed == 0 || uploadedParts.isEmpty()) {
                    failAndPersistUpload(id, "No eligible files found to archive", canRetry = false)
                    return@withPermit
                }

                if (uploadedParts.size > 1) {
                    val mFile = ZipUploader.writeManifestJsonFile(
                        outputDir = zipWorkDir,
                        baseName = request.baseName,
                        folderName = request.baseName,
                        encrypted = isEncrypted,
                        parts = uploadedParts,
                    )
                    manifestFile = mFile
                    val mLen = mFile.length()
                    uploadTracker.updatePhase(
                        id = id,
                        status = UploadStatus.UPLOADING,
                        detail = "Uploading manifest (${uploadedParts.size} parts)…",
                        totalBytes = mLen,
                        fileName = mFile.name,
                    )
                    val mRes = uploadWithRetry(
                        id = id,
                        chatId = chatId,
                        localPath = mFile.absolutePath,
                        fileName = mFile.name,
                        mimeType = "application/json",
                    )
                    fileCacheDao.upsertAll(
                        listOf(
                            FileCacheEntity(
                                messageId = mRes.messageId,
                                chatId = chatId,
                                fileName = mFile.name,
                                fileSize = mLen,
                                mimeType = "application/json",
                                thumbnailPath = null,
                                remoteId = mRes.remoteId,
                                date = System.currentTimeMillis(),
                                lastAccessed = System.currentTimeMillis(),
                                virtualPath = request.virtualPath,
                            ),
                        ),
                    )
                }

                val summaryLabel = if (uploadedParts.size > 1) {
                    "${request.baseName} (${uploadedParts.size} parts)"
                } else {
                    uploadedParts.first().fileName
                }
                evictTerminalState(id, dropRetrySpec = true)
                uploadTracker.updatePhase(id, UploadStatus.DONE, fileName = summaryLabel)
                uploadTracker.completeUpload(
                    id = id,
                    detail = "${summary.totalFilesProcessed} files archived",
                )
                cleanupDurableShareFiles(spec)
                withContext(NonCancellable) { runCatching { pendingUploadDao.deleteById(id) } }
                _completedChatEvents.tryEmit(chatId)
            } catch (e: CancellationException) {
                val superseded = isSuperseded(id, myJob)
                if (id !in pausedIds) {
                    rollbackUploadedParts()
                }
                if (!superseded) {
                    val isWifiWait = id in waitingForWifiIds
                    if (id in pausedIds) {
                        uploadTracker.markPaused(id, detail = if (isWifiWait) "Waiting for Wi-Fi…" else "Paused")
                        withContext(NonCancellable) {
                            runCatching {
                                pendingUploadDao.updateStatus(
                                    id,
                                    if (isWifiWait) STATUS_WAITING_WIFI else UploadStatus.PAUSED.name,
                                )
                            }
                        }
                    } else {
                        evictTerminalState(id, dropRetrySpec = true)
                        uploadTracker.markCancelled(id)
                        withContext(NonCancellable) { runCatching { pendingUploadDao.deleteById(id) } }
                    }
                }
                throw e
            } catch (t: Throwable) {
                Log.w("UploadManager: ZIP upload failed", t)
                rollbackUploadedParts()
                if (!isSuperseded(id, myJob)) {
                    waitingForWifiIds.remove(id)
                    uploadTracker.markFailed(id, t.message ?: "ZIP upload failed", canRetry = true)
                    withContext(NonCancellable) {
                        runCatching { pendingUploadDao.updateStatus(id, UploadStatus.FAILED.name) }
                    }
                }
            } finally {
                val superseded = isSuperseded(id, myJob)
                if (myJob != null) activeJobs.remove(id, myJob) else activeJobs.remove(id)
                if (!superseded && id in cancelledIds) {
                    evictTerminalState(id, dropRetrySpec = true)
                }
                runCatching { manifestFile?.delete() }
                runCatching { zipWorkDir.deleteRecursively() }
                activeStagingDirs.remove(zipWorkDir.name)
            }
        }
    }

    private suspend fun handleReadyZipPart(
        id: String,
        chatId: Long,
        part: com.tgdrive.core.zip.ZipPartOutput,
        isEncrypted: Boolean,
        useSavedPassphrase: Boolean = true,
        zipPassword: String?,
        virtualPath: String = "",
        uploadedParts: MutableList<UploadedZipPartRecord>,
    ) {
        val partName = part.partFile.name
        val partLen = part.partFile.length()
        uploadTracker.updatePhase(
            id = id,
            status = UploadStatus.UPLOADING,
            detail = "Uploading part ${part.partIndex}",
            progress = 0f,
            totalBytes = partLen,
            fileName = partName,
            isEncrypted = isEncrypted,
        )
        val captionTag = if (!isEncrypted && virtualPath.isNotBlank()) TelegramPathTag.formatCaption(virtualPath) else ""
        val result = uploadWithRetry(
            id = id,
            chatId = chatId,
            localPath = part.partFile.absolutePath,
            fileName = partName,
            mimeType = "application/zip",
            caption = captionTag,
        )
        val partThumb = if (isEncrypted && useSavedPassphrase && backupCrypto.hasVaultPassphrase()) {
            runCatching {
                mediaThumbnailCache.generateAndSyncEncryptedThumb(
                    chatId = chatId,
                    messageId = result.messageId,
                    localPath = part.partFile.absolutePath,
                    mimeType = "application/zip",
                    originalFileName = partName,
                    zipPassword = zipPassword,
                )
            }.getOrNull()
        } else {
            val promoted = result.generatedThumbPath?.let { prebuilt ->
                runCatching {
                    mediaThumbnailCache.promotePrebuiltThumbnail(chatId, result.messageId, prebuilt)
                }.getOrNull()
            }
            promoted ?: runCatching {
                mediaThumbnailCache.generateFromLocalFile(
                    chatId = chatId,
                    messageId = result.messageId,
                    localPath = part.partFile.absolutePath,
                    mimeType = "application/zip",
                    fileName = partName,
                )
            }.getOrNull()
        }
        fileCacheDao.upsertAll(
            listOf(
                FileCacheEntity(
                    messageId = result.messageId,
                    chatId = chatId,
                    fileName = partName,
                    fileSize = partLen,
                    mimeType = "application/zip",
                    thumbnailPath = partThumb,
                    remoteId = result.remoteId,
                    date = System.currentTimeMillis(),
                    lastAccessed = System.currentTimeMillis(),
                    virtualPath = virtualPath,
                    isEncryptedVault = isEncrypted,
                ),
            ),
        )
        if (virtualPath.isNotBlank()) {
            cloudSyncManager.noteVirtualPathChanged(chatId, result.messageId, virtualPath, schedulePush = true)
        }
        if (part.entries.isNotEmpty()) {
            indexZipEntries(chatId, result.messageId, partName, part.entries, isEncrypted)
        }
        uploadedParts += UploadedZipPartRecord(
            fileName = partName,
            fileSizeBytes = partLen,
            partIndex = part.partIndex,
            isSplitVolume = part.isSplitVolume,
            messageId = result.messageId,
            entries = part.entries,
        )
    }

    private suspend fun indexZipEntries(
        chatId: Long,
        messageId: Long,
        zipFileName: String,
        entryPaths: List<String>,
        encrypted: Boolean,
    ) {
        runCatching {
            val now = System.currentTimeMillis()
            val rows = entryPaths.mapNotNull { raw ->
                val clean = raw.trimEnd('/')
                if (clean.isEmpty()) return@mapNotNull null
                ZipEntryEntity(
                    chatId = chatId,
                    zipMessageId = messageId,
                    zipFileName = zipFileName,
                    entryPath = raw,
                    entryName = clean.substringAfterLast('/'),
                    entrySize = 0L,
                    isEncrypted = encrypted,
                    indexedAt = now,
                )
            }
            if (rows.isNotEmpty()) {
                zipEntryDao.deleteForZip(chatId, messageId)
                rows.chunked(250).forEach { zipEntryDao.upsertAll(it) }
            }
        }
    }

    private suspend fun uploadWithRetry(
        id: String,
        chatId: Long,
        localPath: String,
        fileName: String,
        mimeType: String,
        caption: String = "",
        prebuiltThumbnailPath: String? = null,
    ): UploadResult {
        var lastErr: Throwable? = null
        for (attempt in 1..MAX_UPLOAD_ATTEMPTS) {
            currentCoroutineContext().ensureActive()
            try {
                if (caption.isNotEmpty() || !prebuiltThumbnailPath.isNullOrBlank()) {
                    telegramClient.registerUploadMetadata(
                        localPath = localPath,
                        caption = caption,
                        prebuiltThumbnailPath = prebuiltThumbnailPath,
                    )
                }
                return telegramClient.uploadFile(chatId, localPath, fileName, mimeType) { sent, total ->
                    uploadTracker.updateProgress(id, sent, total)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (t: Throwable) {
                lastErr = t
                if (attempt >= MAX_UPLOAD_ATTEMPTS) break
                val floodSec = parseFloodWaitSeconds(t.message)
                if (floodSec != null) {
                    val waitMs = ((floodSec + 1L) * 1000L).coerceAtMost(120_000L)
                    uploadTracker.updatePhase(
                        id = id,
                        status = UploadStatus.QUEUED,
                        detail = "Rate limited — waiting ${floodSec + 1}s",
                    )
                    delay(waitMs)
                } else if (isTransientError(t)) {
                    val backoffMs = attempt * 1_500L
                    uploadTracker.updatePhase(
                        id = id,
                        status = UploadStatus.QUEUED,
                        detail = "Retrying ($attempt/$MAX_UPLOAD_ATTEMPTS)…",
                    )
                    delay(backoffMs)
                } else {
                    break
                }
                uploadTracker.updatePhase(id = id, status = UploadStatus.UPLOADING, detail = null)
            }
        }
        throw lastErr ?: IllegalStateException("Upload failed for $fileName")
    }

    private fun resolveEncryptionPassphrase(spec: UploadEncryptionSpec): String? {
        if (!spec.enabled) return null
        return if (spec.useSavedPassphrase) {
            backupCrypto.requireVaultPassphrase()
        } else {
            spec.customPassphrase?.takeIf { it.isNotBlank() } ?: backupCrypto.requireVaultPassphrase()
        }
    }

    private suspend fun resolveChatId(chatId: Long): Long =
        if (chatId != 0L) chatId else runCatching { telegramClient.myUserId() }.getOrDefault(0L)

    private fun openUriStream(uri: Uri): InputStream? {
        if (!isAllowedUploadUri(uri)) {
            Log.w("UploadManager: rejected disallowed upload URI")
            return null
        }
        if (uri.scheme.equals("file", ignoreCase = true)) {
            val path = uri.path ?: return null
            val f = File(path)
            return if (f.isFile) FileInputStream(f) else null
        }
        return ctx.contentResolver.openInputStream(uri)
    }

    private suspend fun copyWithCancel(input: InputStream, output: FileOutputStream) {
        val buf = ByteArray(COPY_BUFFER_BYTES)
        while (true) {
            currentCoroutineContext().ensureActive()
            val n = input.read(buf)
            if (n < 0) break
            if (n > 0) output.write(buf, 0, n)
        }
        output.flush()
    }

    private fun hasEnoughDiskSpace(dir: File, requiredBytes: Long): Boolean {
        if (requiredBytes <= 0L) return true
        val available = try {
            StatFs(dir.absolutePath).availableBytes.takeIf { it > 0L } ?: dir.usableSpace
        } catch (_: Throwable) {
            dir.usableSpace
        }
        return available >= requiredBytes + FREE_SPACE_SAFETY_BYTES
    }

    private fun claimUniqueName(
        virtualPath: String,
        desiredName: String,
        claimedNames: MutableSet<String>,
    ): String {
        if (claimedNames.add(logicalFolderKey(virtualPath, desiredName))) return desiredName
        val isEnc = BackupCrypto.isEncryptedFileName(desiredName)
        val inner = if (isEnc) BackupCrypto.stripEncryptedExtension(desiredName) else desiredName
        val dot = inner.lastIndexOf('.')
        val stem = if (dot > 0) inner.substring(0, dot) else inner
        val ext = if (dot > 0) inner.substring(dot) else ""
        var index = 1
        while (true) {
            val candidateInner = "$stem ($index)$ext"
            val candidate = if (isEnc) "$candidateInner${BackupCrypto.ENCRYPTED_EXT}" else candidateInner
            if (claimedNames.add(logicalFolderKey(virtualPath, candidate))) return candidate
            index++
        }
    }

    private data class ScannedNormalEntry(
        val item: UploadFileItem,
        val virtualPath: String,
        val lastModifiedMs: Long,
    )

    private suspend fun scanFolderForNormalUpload(treeUri: Uri): List<ScannedNormalEntry> {
        val rootDocId = runCatching { DocumentsContract.getTreeDocumentId(treeUri) }.getOrNull()
        val rootName = runCatching { DocumentFile.fromTreeUri(ctx, treeUri)?.name }.getOrNull()
            ?: rootDocId?.substringAfterLast(':')?.substringAfterLast('/')
            ?: "Folder"
        if (!rootDocId.isNullOrBlank()) {
            val cursorOut = runCatching {
                scanNormalViaCursor(treeUri, rootDocId, rootName)
            }.getOrNull()
            if (cursorOut != null) return cursorOut
        }
        val root = DocumentFile.fromTreeUri(ctx, treeUri) ?: return emptyList()
        val out = mutableListOf<ScannedNormalEntry>()
        suspend fun walk(dir: DocumentFile, relPath: String) {
            dir.listFiles().sortedBy { it.name.orEmpty().lowercase(Locale.US) }.forEach { child ->
                currentCoroutineContext().ensureActive()
                val name = child.name ?: return@forEach
                if (child.isDirectory) {
                    val nextRel = if (relPath.isEmpty()) name else "$relPath/$name"
                    walk(child, nextRel)
                } else if (child.isFile) {
                    val safeName = sanitizeLeafName(name)
                    out.add(
                        ScannedNormalEntry(
                            item = UploadFileItem(
                                uri = child.uri,
                                displayName = safeName,
                                mimeType = child.type ?: guessMimeType(safeName),
                                sizeBytes = child.length().coerceAtLeast(0L),
                            ),
                            virtualPath = relPath,
                            lastModifiedMs = child.lastModified().coerceAtLeast(0L),
                        ),
                    )
                }
            }
        }
        walk(root, sanitizeLeafName(rootName))
        return out
    }

    private suspend fun scanNormalViaCursor(
        treeUri: Uri,
        rootDocId: String,
        rootName: String,
    ): List<ScannedNormalEntry>? {
        data class Node(val docId: String, val relPath: String)
        data class Row(val docId: String, val name: String, val mime: String, val size: Long, val lastMod: Long)

        val projection = arrayOf(
            DocumentsContract.Document.COLUMN_DOCUMENT_ID,
            DocumentsContract.Document.COLUMN_DISPLAY_NAME,
            DocumentsContract.Document.COLUMN_MIME_TYPE,
            DocumentsContract.Document.COLUMN_SIZE,
            DocumentsContract.Document.COLUMN_LAST_MODIFIED,
        )
        val out = mutableListOf<ScannedNormalEntry>()
        val stack = ArrayDeque<Node>()
        stack.add(Node(rootDocId, sanitizeLeafName(rootName)))
        var dirsVisited = 0

        while (stack.isNotEmpty()) {
            currentCoroutineContext().ensureActive()
            val node = stack.removeFirst()
            dirsVisited++
            val childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, node.docId)
            val rows = mutableListOf<Row>()
            val cursor = runCatching {
                ctx.contentResolver.query(childrenUri, projection, null, null, null)
            }.getOrNull()
            if (cursor == null) {
                if (dirsVisited == 1) return null
                continue
            }
            cursor.use { c ->
                val idIdx = c.getColumnIndex(DocumentsContract.Document.COLUMN_DOCUMENT_ID)
                val nameIdx = c.getColumnIndex(DocumentsContract.Document.COLUMN_DISPLAY_NAME)
                val mimeIdx = c.getColumnIndex(DocumentsContract.Document.COLUMN_MIME_TYPE)
                val sizeIdx = c.getColumnIndex(DocumentsContract.Document.COLUMN_SIZE)
                val modIdx = c.getColumnIndex(DocumentsContract.Document.COLUMN_LAST_MODIFIED)
                if (idIdx < 0 || nameIdx < 0) return@use
                while (c.moveToNext()) {
                    val dId = c.getString(idIdx) ?: continue
                    val dName = c.getString(nameIdx) ?: continue
                    val mime = if (mimeIdx >= 0) c.getString(mimeIdx).orEmpty() else ""
                    val size = if (sizeIdx >= 0 && !c.isNull(sizeIdx)) c.getLong(sizeIdx).coerceAtLeast(0L) else 0L
                    val lastMod = if (modIdx >= 0 && !c.isNull(modIdx)) c.getLong(modIdx).coerceAtLeast(0L) else 0L
                    rows.add(Row(dId, dName, mime, size, lastMod))
                }
            }
            rows.sortBy { it.name.lowercase(Locale.US) }
            val childDirs = mutableListOf<Node>()
            for (r in rows) {
                if (r.mime == DocumentsContract.Document.MIME_TYPE_DIR) {
                    val nextRel = if (node.relPath.isEmpty()) r.name else "${node.relPath}/${r.name}"
                    childDirs.add(Node(r.docId, nextRel))
                } else {
                    val docUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, r.docId)
                    val safeName = sanitizeLeafName(r.name)
                    out.add(
                        ScannedNormalEntry(
                            item = UploadFileItem(
                                uri = docUri,
                                displayName = safeName,
                                mimeType = r.mime.takeIf { it.isNotBlank() } ?: guessMimeType(safeName),
                                sizeBytes = r.size,
                            ),
                            virtualPath = node.relPath,
                            lastModifiedMs = r.lastMod,
                        ),
                    )
                }
            }
            for (idx in childDirs.indices.reversed()) {
                stack.addFirst(childDirs[idx])
            }
        }
        return out
    }

    private fun extractCaptureTimestampMs(
        file: File,
        mimeType: String,
        fallbackModifiedMs: Long,
    ): Long {
        if (mimeType.startsWith("image/", ignoreCase = true) && file.isFile) {
            val exifMs = runCatching {
                val exif = ExifInterface(file.absolutePath)
                val raw = exif.getAttribute(ExifInterface.TAG_DATETIME_ORIGINAL)
                    ?: exif.getAttribute(ExifInterface.TAG_DATETIME)
                    ?: return@runCatching null
                val fmt = SimpleDateFormat("yyyy:MM:dd HH:mm:ss", Locale.US).apply {
                    timeZone = TimeZone.getDefault()
                }
                fmt.parse(raw)?.time
            }.getOrNull()
            if (exifMs != null && exifMs > 946_684_800_000L) {
                return exifMs
            }
        }
        if (fallbackModifiedMs > 946_684_800_000L) return fallbackModifiedMs
        val mod = file.lastModified()
        return if (mod > 946_684_800_000L) mod else System.currentTimeMillis()
    }

    private fun writeDecryptedToDownloads(source: File, fileName: String, mimeType: String): File? =
        PublicDownloadsExporter.saveToPublicDownloads(ctx, source, fileName, mimeType)

    private suspend fun shouldDeferForWifi(specWifiOnly: Boolean): Boolean {
        val globalWifiOnly = runCatching { appPreferences.data.first().manualUploadWifiOnly }.getOrDefault(false)
        if (!specWifiOnly && !globalWifiOnly) return false
        return !networkMonitor.isCurrentlyUnmetered()
    }

    private suspend fun markWaitingForWifi(id: String) {
        waitingForWifiIds.add(id)
        pausedIds.add(id)
        activeJobs.remove(id)
        uploadTracker.markPaused(id, detail = "Waiting for Wi-Fi…")
        withContext(NonCancellable) {
            runCatching { pendingUploadDao.updateStatus(id, STATUS_WAITING_WIFI) }
        }
    }

    private suspend fun deferForWifi(id: String) {
        cancelledIds.remove(id)
        waitingForWifiIds.add(id)
        pausedIds.add(id)
        activeJobs.remove(id)?.cancel()
        uploadTracker.markPaused(id, detail = "Waiting for Wi-Fi…")
        withContext(NonCancellable) {
            runCatching { pendingUploadDao.updateStatus(id, STATUS_WAITING_WIFI) }
        }
    }

    private fun observeNetworkForWifiQueue() {
        scope.launch {
            networkMonitor.isUnmetered.collect { unmetered ->
                if (unmetered) {
                    if (waitingForWifiIds.isNotEmpty()) {
                        val toResume = waitingForWifiIds.toList()
                        toResume.forEach { id ->
                            waitingForWifiIds.remove(id)
                            pausedIds.remove(id)
                            retry(id)
                        }
                    }
                } else {
                    val globalWifiOnly = runCatching {
                        appPreferences.data.first().manualUploadWifiOnly
                    }.getOrDefault(false)
                    uploads.value.items
                        .filter { it.status.isActive }
                        .forEach { item ->
                            val specWifiOnly = when (val spec = retrySpecs[item.id]) {
                                is UploadRetrySpec.SingleFile -> spec.options.wifiOnly
                                is UploadRetrySpec.FolderZip -> spec.request.wifiOnly
                                is UploadRetrySpec.UrisZip -> spec.request.wifiOnly
                                null -> false
                            }
                            if (specWifiOnly || globalWifiOnly) {
                                deferForWifi(item.id)
                            }
                        }
                }
            }
        }
    }

    private suspend fun failAndPersistUpload(
        id: String,
        message: String?,
        canRetry: Boolean,
    ) {
        uploadTracker.markFailed(id, message, canRetry = canRetry)
        withContext(NonCancellable) {
            runCatching { pendingUploadDao.updateStatus(id, UploadStatus.FAILED.name) }
        }
    }

    private fun cleanupDurableShareFiles(spec: UploadRetrySpec?) {
        val uris: List<Uri> = when (spec) {
            is UploadRetrySpec.SingleFile -> listOf(spec.file.uri)
            is UploadRetrySpec.UrisZip -> spec.files.map { it.uri }
            is UploadRetrySpec.FolderZip, null -> emptyList()
        }
        if (uris.isEmpty()) return
        val durableDir = runCatching { File(ctx.filesDir, DURABLE_SHARE_DIR_NAME).canonicalFile }.getOrNull() ?: return
        uris.forEach { uri ->
            if (uri.scheme == "file") {
                runCatching {
                    val f = uri.path?.let(::File)?.canonicalFile
                    if (f != null && f.parentFile == durableDir) {
                        f.delete()
                    }
                }
            }
        }
    }

    private suspend fun restorePendingUploads() {
        val rows = runCatching { pendingUploadDao.getAll() }.getOrDefault(emptyList())
        if (rows.isEmpty()) return
        for (row in rows) {
            if (row.status == UploadStatus.DONE.name || row.status == UploadStatus.CANCELLED.name) {
                runCatching { pendingUploadDao.deleteById(row.id) }
                continue
            }
            val spec = UploadRetrySpecCodec.deserialize(row.kind, row.payloadJson, backupCrypto) ?: continue
            val isWifiWait = row.status == STATUS_WAITING_WIFI
            val isFailed = row.status == UploadStatus.FAILED.name
            val wasInFlight = row.status == UploadStatus.QUEUED.name ||
                row.status == UploadStatus.UPLOADING.name ||
                row.status == UploadStatus.PREPARING.name ||
                row.status == UploadStatus.PACKING.name ||
                row.status == UploadStatus.ENCRYPTING.name
            val restoredStatus = if (isFailed) UploadStatus.FAILED else UploadStatus.PAUSED
            val detail = when {
                isFailed -> null
                isWifiWait -> "Waiting for Wi-Fi…"
                else -> "Paused after restart"
            }
            retrySpecs[row.id] = spec
            if (!isFailed) {
                pausedIds.add(row.id)
                if (isWifiWait) {
                    waitingForWifiIds.add(row.id)
                } else if (wasInFlight) {
                    interruptedOnRestartIds.add(row.id)
                }
            }
            val prevItem = uploadTracker.state.value.items.firstOrNull { it.id == row.id }
            val errMsg = if (isFailed) prevItem?.errorMessage ?: "Upload failed" else null
            uploadTracker.upsertRestoredPending(
                UploadItem(
                    id = row.id,
                    chatId = row.chatId,
                    fileName = row.displayName,
                    totalBytes = row.totalBytes.coerceAtLeast(0L),
                    uploadedBytes = prevItem?.uploadedBytes ?: 0L,
                    progress = prevItem?.progress ?: 0f,
                    status = restoredStatus,
                    errorMessage = errMsg,
                    startedAtMs = prevItem?.startedAtMs ?: row.createdAtMs,
                    statusDetail = detail,
                    isEncrypted = row.isEncrypted,
                    canCancel = !isFailed,
                    canRetry = true,
                ),
            )
        }
        if (waitingForWifiIds.isNotEmpty() && networkMonitor.isCurrentlyUnmetered()) {
            val toResume = waitingForWifiIds.toList()
            toResume.forEach { id ->
                waitingForWifiIds.remove(id)
                pausedIds.remove(id)
                retry(id)
            }
        }
    }

    private suspend fun persistPendingSpec(
        id: String,
        spec: UploadRetrySpec,
        displayName: String,
        totalBytes: Long,
        status: String,
    ) {
        val (kind, payload) = UploadRetrySpecCodec.serialize(spec, backupCrypto) ?: return
        val (chatId, isEncrypted) = when (spec) {
            is UploadRetrySpec.SingleFile -> spec.chatId to spec.options.encryption.enabled
            is UploadRetrySpec.FolderZip -> spec.request.chatId to spec.request.encryption.enabled
            is UploadRetrySpec.UrisZip -> spec.request.chatId to spec.request.encryption.enabled
        }
        runCatching {
            pendingUploadDao.upsert(
                PendingUploadEntity(
                    id = id,
                    kind = kind,
                    chatId = chatId,
                    displayName = displayName,
                    totalBytes = totalBytes.coerceAtLeast(0L),
                    status = status,
                    payloadJson = payload,
                    isEncrypted = isEncrypted,
                ),
            )
        }
    }

    internal fun runPurgeStaleStagingForTest() = purgeStaleStaging()

    private fun purgeStaleStaging() {
        val uploadDir = File(ctx.cacheDir, STAGING_DIR_NAME)
        if (uploadDir.isDirectory) {
            uploadDir.listFiles()?.forEach { child ->
                if (child.name in activeStagingDirs || child.lastModified() > startupTimeMs) {
                    return@forEach
                }
                runCatching { child.deleteRecursively() }
            }
        }
        val shareCutoff = System.currentTimeMillis() - SHARE_STALE_STAGING_MS
        for (dirName in listOf("share_staging", "saf_drafts")) {
            val staleDir = File(ctx.cacheDir, dirName)
            if (staleDir.isDirectory) {
                staleDir.listFiles()?.forEach { child ->
                    if (child.lastModified() < shareCutoff) {
                        runCatching { child.deleteRecursively() }
                    }
                }
            }
        }
    }

    private fun purgeOrphanedDurableShareFiles() {
        val durableDir = runCatching { File(ctx.filesDir, DURABLE_SHARE_DIR_NAME) }.getOrNull() ?: return
        if (!durableDir.isDirectory) return
        val referenced = HashSet<String>()
        retrySpecs.values.forEach { spec ->
            val uris: List<Uri> = when (spec) {
                is UploadRetrySpec.SingleFile -> listOf(spec.file.uri)
                is UploadRetrySpec.UrisZip -> spec.files.map { it.uri }
                is UploadRetrySpec.FolderZip -> emptyList()
            }
            uris.forEach { uri ->
                if (uri.scheme == "file") {
                    runCatching { uri.path?.let(::File)?.canonicalPath }.getOrNull()?.let { referenced.add(it) }
                }
            }
        }
        val cutoff = System.currentTimeMillis() - ORPHAN_SHARE_TTL_MS
        durableDir.listFiles()?.forEach { child ->
            if (!child.isFile) return@forEach
            val canonical = runCatching { child.canonicalPath }.getOrNull() ?: return@forEach
            if (canonical !in referenced && child.lastModified() < cutoff) {
                runCatching { child.delete() }
            }
        }
    }

    companion object {
        private const val STATUS_WAITING_WIFI = "WAITING_WIFI"
        private const val STAGING_DIR_NAME = "upload_staging"
        private const val DURABLE_SHARE_DIR_NAME = "pending_share_uploads"
        private const val SHARE_STALE_STAGING_MS = 60L * 60 * 1000
        private const val ORPHAN_SHARE_TTL_MS = 7L * 24 * 60 * 60 * 1000
        private const val MAX_STAGE_PARALLEL = 2
        private const val MAX_SMALL_PARALLEL = 4
        private const val MAX_SMALL_STAGED_SLOTS = MAX_SMALL_PARALLEL + 1
        private const val LARGE_FILE_THRESHOLD_BYTES = 100L * 1024 * 1024
        private const val MAX_UPLOAD_ATTEMPTS = 3
        private const val COPY_BUFFER_BYTES = 256 * 1024
        private const val FREE_SPACE_SAFETY_BYTES = 64L * 1024 * 1024
        private val FLOOD_WAIT_REGEX = Regex("""FLOOD_WAIT_(\d+)""", RegexOption.IGNORE_CASE)

        fun parseFloodWaitSeconds(message: String?): Long? {
            if (message.isNullOrBlank()) return null
            return FLOOD_WAIT_REGEX.find(message)?.groupValues?.getOrNull(1)?.toLongOrNull()
        }

        private fun isTransientError(t: Throwable): Boolean {
            if (t is java.io.IOException) return true
            val msg = t.message.orEmpty().lowercase(Locale.US)
            return "timeout" in msg ||
                "stalled" in msg ||
                "connection" in msg ||
                "network" in msg ||
                "reset" in msg ||
                "502" in msg ||
                "503" in msg ||
                "500" in msg
        }

        fun sanitizeLeafName(raw: String): String =
            raw.substringAfterLast('/')
                .substringAfterLast('\\')
                .replace('\u0000', '_')
                .trim()
                .ifBlank { "file_${System.currentTimeMillis()}" }

        fun normalizeLogicalName(fileName: String): String =
            DuplicateDetector.canonicalLogicalName(fileName)

        fun logicalFolderKey(virtualPath: String, fileName: String): String =
            "${DuplicateDetector.normalizeVpath(virtualPath)}\u0000${normalizeLogicalName(fileName)}"

        fun guessMimeType(fileName: String): String {
            val ext = fileName.substringAfterLast('.', "").lowercase(Locale.US)
            if (ext.isNotEmpty()) {
                runCatching {
                    MimeTypeMap.getSingleton()?.getMimeTypeFromExtension(ext)
                }.getOrNull()?.let { if (it.isNotBlank()) return it }
            }
            return when (ext) {
                "jpg", "jpeg" -> "image/jpeg"
                "png" -> "image/png"
                "webp" -> "image/webp"
                "gif" -> "image/gif"
                "heic", "heif" -> "image/heic"
                "mp4" -> "video/mp4"
                "mkv" -> "video/x-matroska"
                "mov" -> "video/quicktime"
                "webm" -> "video/webm"
                "mp3" -> "audio/mpeg"
                "m4a" -> "audio/mp4"
                "wav" -> "audio/wav"
                "flac" -> "audio/flac"
                "ogg", "opus" -> "audio/ogg"
                "pdf" -> "application/pdf"
                "zip" -> "application/zip"
                "txt", "log", "md" -> "text/plain"
                "json" -> "application/json"
                else -> "application/octet-stream"
            }
        }
    }
}
