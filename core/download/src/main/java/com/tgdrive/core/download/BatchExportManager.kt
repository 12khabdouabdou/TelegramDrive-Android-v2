package com.tgdrive.core.download

import android.content.Context
import androidx.documentfile.provider.DocumentFile
import com.tgdrive.core.common.DispatchersProvider
import com.tgdrive.core.common.Log
import com.tgdrive.core.common.PublicDownloadsExporter
import com.tgdrive.core.db.entity.FileCacheEntity
import com.tgdrive.core.security.BackupCrypto
import com.tgdrive.core.security.EncryptedFileFormat
import com.tgdrive.core.security.WrongPassphraseException
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.io.BufferedInputStream
import java.io.File
import java.io.FileInputStream
import java.io.OutputStream
import java.util.UUID
import javax.crypto.AEADBadTagException
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.coroutines.coroutineContext

sealed interface ExportDestination {
    data class PublicDownloadsSubfolder(val subDirectory: String) : ExportDestination
    data class SafTree(
        val treeUri: String,
        val displayName: String,
        val rootSubfolder: String = "",
    ) : ExportDestination
}

enum class BatchExportPhase {
    IDLE,
    DOWNLOADING,
    DECRYPTING,
    SAVING,
    DONE,
    CANCELLED,
}

enum class BatchExportErrorKind {
    WRONG_PASSPHRASE,
    UNSUPPORTED_FORMAT,
    DOWNLOAD_FAILED,
    PAUSED_FOR_WIFI,
    DESTINATION_UNWRITABLE,
    IO_ERROR,
}

data class BatchExportFailure(
    val chatId: Long,
    val messageId: Long,
    val fileName: String,
    val relativePath: String,
    val kind: BatchExportErrorKind,
    val detail: String,
)

data class BatchExportRequest(
    val title: String,
    val items: List<FileCacheEntity>,
    val baseVirtualPath: String = "",
    val destination: ExportDestination,
    val passphrase: String? = null,
    val decryptEncrypted: Boolean = true,
    val preserveSubfolders: Boolean = true,
)

data class BatchExportDraft(
    val title: String,
    val items: List<FileCacheEntity>,
    val baseVirtualPath: String = "",
    val defaultSubfolderName: String,
) {
    val totalFileCount: Int get() = items.size
    val encryptedFileCount: Int get() = items.count { BackupCrypto.isEncryptedFileName(it.fileName) }
    val totalBytes: Long get() = items.sumOf { it.fileSize.coerceAtLeast(0L) }
    val subfolderCount: Int
        get() = items
            .map { BatchExportManager.computeRelativeSubdir(it.virtualPath, baseVirtualPath, true) }
            .filter { it.isNotEmpty() }
            .distinct()
            .size

    fun sampleRelativePaths(limit: Int = 3, stripEncryptedExt: Boolean = true): List<String> =
        items
            .sortedWith(compareBy({ it.virtualPath.lowercase() }, { it.fileName.lowercase() }))
            .take(limit)
            .map { entity ->
                val rel = BatchExportManager.computeRelativeSubdir(entity.virtualPath, baseVirtualPath, true)
                val displayName = if (stripEncryptedExt && BackupCrypto.isEncryptedFileName(entity.fileName)) {
                    BackupCrypto.stripEncryptedExtension(entity.fileName)
                } else {
                    entity.fileName
                }
                if (rel.isEmpty()) displayName else "$rel/$displayName"
            }
}

data class BatchExportState(
    val jobId: String? = null,
    val title: String = "",
    val destinationLabel: String = "",
    val isRunning: Boolean = false,
    val phase: BatchExportPhase = BatchExportPhase.IDLE,
    val totalCount: Int = 0,
    val completedCount: Int = 0,
    val succeededCount: Int = 0,
    val failedCount: Int = 0,
    val decryptedCount: Int = 0,
    val currentFileName: String = "",
    val currentRelativePath: String = "",
    val currentItemProgress: Float = 0f,
    val failures: List<BatchExportFailure> = emptyList(),
    val failedItems: List<FileCacheEntity> = emptyList(),
    val lastRequest: BatchExportRequest? = null,
)

internal interface BatchExportSink {
    fun writeStream(
        relativeSubdir: String,
        displayName: String,
        mimeType: String,
        writer: (OutputStream) -> Boolean,
    ): Boolean
}

/**
 * Coordinates background-safe batch downloading, streaming `.tgenc` decryption, and saving
 * full folders, subfolders, or multi-selections into public Downloads or a user-picked SAF tree.
 */
@Singleton
class BatchExportManager @Inject constructor(
    @ApplicationContext private val ctx: Context,
    private val downloadManager: DownloadManager,
    private val offlinePinStore: OfflinePinStore,
    private val backupCrypto: BackupCrypto,
    private val dispatchers: DispatchersProvider,
) {
    private val scope = CoroutineScope(SupervisorJob() + dispatchers.io)
    private val prefs by lazy { ctx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE) }
    private val _state = MutableStateFlow(BatchExportState())
    val state: StateFlow<BatchExportState> = _state.asStateFlow()

    @Volatile private var activeJob: Job? = null
    internal var testSinkFactory: ((ExportDestination) -> BatchExportSink)? = null
    internal var keepAliveTrigger: ((Context) -> Unit)? = { context ->
        runCatching { TransferKeepAliveWorker.ensureRunning(context) }
    }

    fun getLastSafFolder(): Pair<String, String>? {
        val uri = prefs.getString(KEY_LAST_SAF_URI, null)?.takeIf { it.isNotBlank() } ?: return null
        if (!SafFolderWriter.hasWriteAccess(ctx, uri)) return null
        val name = prefs.getString(KEY_LAST_SAF_NAME, null)?.takeIf { it.isNotBlank() }
            ?: SafFolderWriter.resolveTreeDisplayName(ctx, uri)
        return uri to name
    }

    fun saveLastSafFolder(treeUri: String, displayName: String) {
        prefs.edit()
            .putString(KEY_LAST_SAF_URI, treeUri)
            .putString(KEY_LAST_SAF_NAME, displayName)
            .apply()
    }

    fun hasSavedPassphrase(): Boolean = backupCrypto.hasVaultPassphrase()

    fun startBatchExport(request: BatchExportRequest) {
        val uniqueItems = request.items
            .distinctBy { it.chatId to it.messageId }
            .sortedWith(compareBy({ it.virtualPath.lowercase() }, { it.fileName.lowercase() }))
        if (uniqueItems.isEmpty()) return

        if (request.destination is ExportDestination.SafTree) {
            saveLastSafFolder(request.destination.treeUri, request.destination.displayName)
        }

        activeJob?.cancel()
        val jobId = "exp_${System.currentTimeMillis()}_${UUID.randomUUID().toString().take(8)}"
        val destLabel = formatDestinationLabel(request.destination)
        val cleanRequest = request.copy(items = uniqueItems)

        _state.value = BatchExportState(
            jobId = jobId,
            title = request.title,
            destinationLabel = destLabel,
            isRunning = true,
            phase = BatchExportPhase.DOWNLOADING,
            totalCount = uniqueItems.size,
            completedCount = 0,
            succeededCount = 0,
            failedCount = 0,
            decryptedCount = 0,
            lastRequest = cleanRequest,
        )

        keepAliveTrigger?.invoke(ctx)

        val job = scope.launch(start = CoroutineStart.LAZY) {
            runBatchExport(jobId, cleanRequest)
        }
        activeJob = job
        job.start()
    }

    fun retryFailed(overridePassphrase: String? = null) {
        val cur = _state.value
        val baseReq = cur.lastRequest ?: return
        val retryItems = cur.failedItems
        if (retryItems.isEmpty() || cur.isRunning) return
        val nextPass = overridePassphrase?.takeIf { it.isNotBlank() } ?: baseReq.passphrase
        startBatchExport(
            baseReq.copy(
                items = retryItems,
                passphrase = nextPass,
            ),
        )
    }

    fun cancel() {
        val job = activeJob
        activeJob = null
        job?.cancel()
        _state.update { cur ->
            if (!cur.isRunning) {
                cur
            } else {
                cur.copy(
                    isRunning = false,
                    phase = BatchExportPhase.CANCELLED,
                    currentItemProgress = 0f,
                )
            }
        }
    }

    fun dismissResult() {
        if (_state.value.isRunning) return
        _state.value = BatchExportState()
    }

    private suspend fun runBatchExport(jobId: String, request: BatchExportRequest) {
        val myJob = coroutineContext[Job]
        val sink = createSink(request.destination)
        val items = request.items
        val failures = mutableListOf<BatchExportFailure>()
        val failedEntities = mutableListOf<FileCacheEntity>()
        var succeeded = 0
        var decrypted = 0

        try {
            // Concurrent pre-enqueue of missing items so TDLib uses full downloadConcurrency.
            preEnqueueMissingDownloads(items)

            for ((idx, entity) in items.withIndex()) {
                coroutineContext.ensureActive()
                val relSubdir = computeRelativeSubdir(
                    itemVirtualPath = entity.virtualPath,
                    baseVirtualPath = request.baseVirtualPath,
                    preserveSubfolders = request.preserveSubfolders,
                )
                val relDisplay = if (relSubdir.isEmpty()) entity.fileName else "$relSubdir/${entity.fileName}"
                updateProgressState(
                    jobId = jobId,
                    phase = BatchExportPhase.DOWNLOADING,
                    completedCount = idx,
                    succeededCount = succeeded,
                    failedCount = failures.size,
                    decryptedCount = decrypted,
                    currentFileName = entity.fileName,
                    currentRelativePath = relDisplay,
                    currentItemProgress = 0f,
                )

                val outcome = exportSingleItem(
                    entity = entity,
                    relSubdir = relSubdir,
                    request = request,
                    sink = sink,
                    onPhase = { phase, prog ->
                        updateProgressState(
                            jobId = jobId,
                            phase = phase,
                            completedCount = idx,
                            succeededCount = succeeded,
                            failedCount = failures.size,
                            decryptedCount = decrypted,
                            currentFileName = entity.fileName,
                            currentRelativePath = relDisplay,
                            currentItemProgress = prog,
                        )
                    },
                )

                when (outcome) {
                    is SingleExportResult.Success -> {
                        succeeded++
                        if (outcome.wasDecrypted) decrypted++
                    }
                    is SingleExportResult.Failure -> {
                        failures.add(
                            BatchExportFailure(
                                chatId = entity.chatId,
                                messageId = entity.messageId,
                                fileName = entity.fileName,
                                relativePath = relDisplay,
                                kind = outcome.kind,
                                detail = outcome.detail,
                            ),
                        )
                        failedEntities.add(entity)
                    }
                }
            }

            _state.update { cur ->
                if (cur.jobId != jobId) {
                    cur
                } else {
                    cur.copy(
                        isRunning = false,
                        phase = BatchExportPhase.DONE,
                        completedCount = items.size,
                        succeededCount = succeeded,
                        failedCount = failures.size,
                        decryptedCount = decrypted,
                        currentFileName = "",
                        currentRelativePath = "",
                        currentItemProgress = 1f,
                        failures = failures,
                        failedItems = failedEntities,
                    )
                }
            }
        } catch (e: CancellationException) {
            _state.update { cur ->
                if (cur.jobId != jobId) {
                    cur
                } else {
                    cur.copy(
                        isRunning = false,
                        phase = BatchExportPhase.CANCELLED,
                        succeededCount = succeeded,
                        failedCount = failures.size,
                        decryptedCount = decrypted,
                        failures = failures,
                        failedItems = failedEntities,
                        currentItemProgress = 0f,
                    )
                }
            }
            throw e
        } catch (t: Throwable) {
            Log.w("BatchExportManager: unexpected batch failure", t)
            _state.update { cur ->
                if (cur.jobId != jobId) {
                    cur
                } else {
                    cur.copy(
                        isRunning = false,
                        phase = BatchExportPhase.DONE,
                        succeededCount = succeeded,
                        failedCount = failures.size.coerceAtLeast(1),
                        decryptedCount = decrypted,
                        failures = failures.ifEmpty {
                            listOf(
                                BatchExportFailure(
                                    chatId = 0L,
                                    messageId = 0L,
                                    fileName = request.title,
                                    relativePath = "",
                                    kind = BatchExportErrorKind.IO_ERROR,
                                    detail = t.message ?: "Export failed",
                                ),
                            )
                        },
                        failedItems = failedEntities,
                    )
                }
            }
        } finally {
            if (activeJob === myJob) {
                activeJob = null
            }
        }
    }

    private fun preEnqueueMissingDownloads(items: List<FileCacheEntity>) {
        for (entity in items) {
            if (LocalFileResolver.resolve(offlinePinStore, downloadManager, entity.chatId, entity.messageId) != null) {
                continue
            }
            if (entity.remoteId.isBlank()) continue
            val existing = downloadManager.findItem(entity.chatId, entity.messageId)
            if (existing == null ||
                existing.status == DownloadStatus.FAILED ||
                existing.status == DownloadStatus.CANCELLED
            ) {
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
        }
    }

    private suspend fun exportSingleItem(
        entity: FileCacheEntity,
        relSubdir: String,
        request: BatchExportRequest,
        sink: BatchExportSink,
        onPhase: (BatchExportPhase, Float) -> Unit,
    ): SingleExportResult {
        var localPath = LocalFileResolver.resolve(offlinePinStore, downloadManager, entity.chatId, entity.messageId)
        if (localPath == null) {
            if (entity.remoteId.isBlank()) {
                return SingleExportResult.Failure(
                    kind = BatchExportErrorKind.DOWNLOAD_FAILED,
                    detail = "Missing Telegram file reference",
                )
            }
            val terminal = LocalFileResolver.awaitDownloadTerminal(
                downloadManager = downloadManager,
                chatId = entity.chatId,
                messageId = entity.messageId,
                stopOnPause = true,
            )
            if (terminal?.status == DownloadStatus.PAUSED) {
                val kind = if (terminal.autoPausedForWifi) {
                    BatchExportErrorKind.PAUSED_FOR_WIFI
                } else {
                    BatchExportErrorKind.DOWNLOAD_FAILED
                }
                return SingleExportResult.Failure(
                    kind = kind,
                    detail = terminal.errorMessage ?: "Download paused",
                )
            }
            if (terminal?.status != DownloadStatus.DONE) {
                return SingleExportResult.Failure(
                    kind = BatchExportErrorKind.DOWNLOAD_FAILED,
                    detail = terminal?.errorMessage ?: "Download failed",
                )
            }
            localPath = LocalFileResolver.resolve(offlinePinStore, downloadManager, entity.chatId, entity.messageId)
                ?: terminal.localPath
        }

        val localFile = localPath?.let(::File)?.takeIf { it.isFile && it.length() > 0L }
            ?: return SingleExportResult.Failure(BatchExportErrorKind.DOWNLOAD_FAILED, "Downloaded file unavailable")

        val shouldDecrypt = request.decryptEncrypted && BackupCrypto.isEncryptedFileName(entity.fileName)
        return if (shouldDecrypt) {
            decryptAndWrite(
                entity = entity,
                localFile = localFile,
                relSubdir = relSubdir,
                passphrase = request.passphrase,
                sink = sink,
                onPhase = onPhase,
            )
        } else {
            copyPlainAndWrite(
                entity = entity,
                localFile = localFile,
                relSubdir = relSubdir,
                sink = sink,
                onPhase = onPhase,
            )
        }
    }

    private suspend fun decryptAndWrite(
        entity: FileCacheEntity,
        localFile: File,
        relSubdir: String,
        passphrase: String?,
        sink: BatchExportSink,
        onPhase: (BatchExportPhase, Float) -> Unit,
    ): SingleExportResult {
        val format = backupCrypto.detectFormat(localFile)
        if (format != EncryptedFileFormat.PASSPHRASE_TGE2) {
            return SingleExportResult.Failure(
                kind = BatchExportErrorKind.UNSUPPORTED_FORMAT,
                detail = if (format == EncryptedFileFormat.VAULT_TGE1) {
                    "Legacy TGE1 files cannot be decrypted here"
                } else {
                    "Unrecognized encrypted file header"
                },
            )
        }
        val effectivePass = passphrase?.takeIf { it.isNotBlank() }
            ?: backupCrypto.getVaultPassphrase()?.takeIf { it.isNotBlank() }
            ?: return SingleExportResult.Failure(
                kind = BatchExportErrorKind.WRONG_PASSPHRASE,
                detail = "Passphrase required to decrypt .tgenc file",
            )

        val targetName = PublicDownloadsExporter.sanitizeFileName(
            BackupCrypto.stripEncryptedExtension(entity.fileName),
        )
        val mime = PublicDownloadsExporter.resolveMimeType(targetName)
        val total = localFile.length().coerceAtLeast(1L)
        onPhase(BatchExportPhase.DECRYPTING, 0f)

        val chars = effectivePass.toCharArray()
        return try {
            val activeContext = coroutineContext
            var writeError: Throwable? = null
            val ok = BufferedInputStream(FileInputStream(localFile), STREAM_BUFFER_BYTES).use { input ->
                sink.writeStream(relSubdir, targetName, mime) { out ->
                    try {
                        BackupCrypto.decryptStreamWithPassphrase(
                            passphrase = chars,
                            input = input,
                            output = out,
                            onBytesProcessed = { done ->
                                val pct = (done.toFloat() / total.toFloat()).coerceIn(0f, 1f)
                                onPhase(BatchExportPhase.DECRYPTING, pct)
                            },
                            cancelCheck = { activeJob?.isCancelled == true },
                        )
                        true
                    } catch (t: Throwable) {
                        writeError = t
                        false
                    }
                }
            }
            activeContext.ensureActive()
            val err = writeError
            if (err is CancellationException) throw err
            if (err is WrongPassphraseException || err is AEADBadTagException) {
                return SingleExportResult.Failure(
                    kind = BatchExportErrorKind.WRONG_PASSPHRASE,
                    detail = err.message ?: "Incorrect passphrase",
                )
            }
            if (err != null) {
                return SingleExportResult.Failure(
                    kind = BatchExportErrorKind.IO_ERROR,
                    detail = err.message ?: "Decryption failed",
                )
            }
            if (!ok) {
                return SingleExportResult.Failure(
                    kind = BatchExportErrorKind.DESTINATION_UNWRITABLE,
                    detail = "Could not write file to destination folder",
                )
            }
            SingleExportResult.Success(wasDecrypted = true)
        } finally {
            chars.fill('\u0000')
        }
    }

    private suspend fun copyPlainAndWrite(
        entity: FileCacheEntity,
        localFile: File,
        relSubdir: String,
        sink: BatchExportSink,
        onPhase: (BatchExportPhase, Float) -> Unit,
    ): SingleExportResult {
        val targetName = PublicDownloadsExporter.sanitizeFileName(entity.fileName)
        val mime = PublicDownloadsExporter.resolveMimeType(targetName, entity.mimeType)
        val total = localFile.length().coerceAtLeast(1L)
        onPhase(BatchExportPhase.SAVING, 0f)

        val activeContext = coroutineContext
        var writeError: Throwable? = null
        val ok = BufferedInputStream(FileInputStream(localFile), STREAM_BUFFER_BYTES).use { input ->
            sink.writeStream(relSubdir, targetName, mime) { out ->
                try {
                    val buf = ByteArray(STREAM_BUFFER_BYTES)
                    var copied = 0L
                    while (true) {
                        if (activeJob?.isCancelled == true) {
                            throw CancellationException("Batch export cancelled")
                        }
                        val read = input.read(buf)
                        if (read <= 0) break
                        out.write(buf, 0, read)
                        copied += read
                        onPhase(BatchExportPhase.SAVING, (copied.toFloat() / total.toFloat()).coerceIn(0f, 1f))
                    }
                    true
                } catch (t: Throwable) {
                    writeError = t
                    false
                }
            }
        }
        activeContext.ensureActive()
        val err = writeError
        if (err is CancellationException) throw err
        if (err != null) {
            return SingleExportResult.Failure(
                kind = BatchExportErrorKind.IO_ERROR,
                detail = err.message ?: "Copy failed",
            )
        }
        if (!ok) {
            return SingleExportResult.Failure(
                kind = BatchExportErrorKind.DESTINATION_UNWRITABLE,
                detail = "Could not write file to destination folder",
            )
        }
        return SingleExportResult.Success(wasDecrypted = false)
    }

    private fun createSink(destination: ExportDestination): BatchExportSink {
        testSinkFactory?.let { return it(destination) }
        return when (destination) {
            is ExportDestination.PublicDownloadsSubfolder -> object : BatchExportSink {
                val baseSub = PublicDownloadsExporter.sanitizeSubDirectory(destination.subDirectory)
                override fun writeStream(
                    relativeSubdir: String,
                    displayName: String,
                    mimeType: String,
                    writer: (OutputStream) -> Boolean,
                ): Boolean {
                    val combinedSub = listOf(baseSub, relativeSubdir)
                        .filter { it.isNotBlank() }
                        .joinToString("/")
                    return PublicDownloadsExporter.saveStreamToPublicDownloads(
                        ctx = ctx,
                        displayName = displayName,
                        mimeType = mimeType,
                        subDirectory = combinedSub.ifBlank { null },
                        writer = writer,
                    )
                }
            }
            is ExportDestination.SafTree -> object : BatchExportSink {
                val dirCache = HashMap<String, DocumentFile>()
                val usedPaths = HashSet<String>()
                val baseRoot = PublicDownloadsExporter.sanitizeSubDirectory(destination.rootSubfolder)
                override fun writeStream(
                    relativeSubdir: String,
                    displayName: String,
                    mimeType: String,
                    writer: (OutputStream) -> Boolean,
                ): Boolean {
                    val combinedSub = listOf(baseRoot, relativeSubdir)
                        .filter { it.isNotBlank() }
                        .joinToString("/")
                    return SafFolderWriter.writeStream(
                        ctx = ctx,
                        treeUri = destination.treeUri,
                        relativeSubdir = combinedSub,
                        displayName = displayName,
                        mimeType = mimeType,
                        dirCache = dirCache,
                        usedPaths = usedPaths,
                        writer = writer,
                    )
                }
            }
        }
    }

    private fun updateProgressState(
        jobId: String,
        phase: BatchExportPhase,
        completedCount: Int,
        succeededCount: Int,
        failedCount: Int,
        decryptedCount: Int,
        currentFileName: String,
        currentRelativePath: String,
        currentItemProgress: Float,
    ) {
        _state.update { cur ->
            if (cur.jobId != jobId) {
                cur
            } else {
                cur.copy(
                    phase = phase,
                    completedCount = completedCount,
                    succeededCount = succeededCount,
                    failedCount = failedCount,
                    decryptedCount = decryptedCount,
                    currentFileName = currentFileName,
                    currentRelativePath = currentRelativePath,
                    currentItemProgress = currentItemProgress,
                )
            }
        }
    }

    private fun formatDestinationLabel(destination: ExportDestination): String = when (destination) {
        is ExportDestination.PublicDownloadsSubfolder -> {
            val clean = PublicDownloadsExporter.sanitizeSubDirectory(destination.subDirectory)
            if (clean.isEmpty()) "Downloads/TelegramDrive" else "Downloads/TelegramDrive/$clean"
        }
        is ExportDestination.SafTree -> {
            val clean = PublicDownloadsExporter.sanitizeSubDirectory(destination.rootSubfolder)
            if (clean.isEmpty()) destination.displayName else "${destination.displayName}/$clean"
        }
    }

    private sealed interface SingleExportResult {
        data class Success(val wasDecrypted: Boolean) : SingleExportResult
        data class Failure(val kind: BatchExportErrorKind, val detail: String) : SingleExportResult
    }

    companion object {
        private const val PREFS_NAME = "tgdrive_batch_export_prefs"
        private const val KEY_LAST_SAF_URI = "last_saf_uri"
        private const val KEY_LAST_SAF_NAME = "last_saf_name"
        private const val STREAM_BUFFER_BYTES = 64 * 1024

        fun computeRelativeSubdir(
            itemVirtualPath: String,
            baseVirtualPath: String,
            preserveSubfolders: Boolean,
        ): String {
            if (!preserveSubfolders) return ""
            val cleanItem = PublicDownloadsExporter.sanitizeSubDirectory(itemVirtualPath)
            val cleanBase = PublicDownloadsExporter.sanitizeSubDirectory(baseVirtualPath)
            if (cleanBase.isEmpty()) return cleanItem
            return when {
                cleanItem == cleanBase -> ""
                cleanItem.startsWith("$cleanBase/") -> cleanItem.removePrefix("$cleanBase/")
                else -> cleanItem
            }
        }
    }
}
