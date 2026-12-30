package com.tgdrive.feature.browser

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.tgdrive.core.common.DispatchersProvider
import com.tgdrive.core.common.Log
import com.tgdrive.core.common.PublicDownloadsExporter
import com.tgdrive.core.db.dao.FileCacheDao
import com.tgdrive.core.db.entity.FileCacheEntity
import com.tgdrive.core.download.DownloadItem
import com.tgdrive.core.download.DownloadManager
import com.tgdrive.core.download.DownloadStatus
import com.tgdrive.core.download.OfflinePinStore
import com.tgdrive.core.download.UploadManager
import com.tgdrive.core.download.index.SurgicalExtractResult
import com.tgdrive.core.download.index.ZipIndexService
import com.tgdrive.core.download.index.ZipSessionPasswordStore
import com.tgdrive.core.security.BackupCrypto
import com.tgdrive.core.telegram.TelegramClient
import com.tgdrive.core.zip.ZipEntryInfo
import com.tgdrive.core.zip.ZipUploader
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import javax.inject.Inject

/**
 * UI state and ViewModel for the in-app ZIP browser with Vault Key auto-unlock,
 * password caching, single-entry preview, and full Extract-All-to-Downloads support.
 */
data class ZipImageViewerData(
    val paths: List<String>,
    val initialIndex: Int,
)

data class ZipBrowserUiState(
    val entries: List<ZipEntryInfo> = emptyList(),
    val loading: Boolean = false,
    val error: String? = null,
    val zipReady: Boolean = false,
    val passwordRequired: Boolean = false,
    val extractedPath: String? = null,
    val imageViewerData: ZipImageViewerData? = null,
    val extractingEntry: String? = null,
    val unlockedPassword: String? = null,
    val resolvedLocalPath: String? = null,
    val loadedLocalPath: String? = null,
    val archiveFileName: String = "",
    val extractingAll: Boolean = false,
    val statusMessage: String? = null,
    val hasSavedBackupPassphrase: Boolean = false,
    val splitPartsTotal: Int = 0,
    val splitPartsDownloaded: Int = 0,
    val reassemblingSplit: Boolean = false,
    val splitMergedPath: String? = null,
    val remotePreviewOnly: Boolean = false,
    val remoteArchiveKey: String? = null,
    val resolvedChatId: Long = 0L,
)

@HiltViewModel
class ZipBrowserViewModel
    @Inject
    constructor(
        private val telegramClient: TelegramClient,
        val downloadManager: DownloadManager,
        private val fileCacheDao: FileCacheDao,
        private val dispatchers: DispatchersProvider,
        @ApplicationContext private val appContext: Context,
        private val zipLister: ZipLister,
        private val zipExtractor: ZipExtractor,
        private val zipAllExtractor: ZipAllExtractor,
        private val zipIndexService: ZipIndexService,
        private val offlinePinStore: OfflinePinStore,
        private val zipSessionPasswordStore: ZipSessionPasswordStore,
        val backupCrypto: BackupCrypto,
    ) : ViewModel() {
        private val _state = MutableStateFlow(
            ZipBrowserUiState(hasSavedBackupPassphrase = backupCrypto.hasVaultPassphrase()),
        )
        val state: StateFlow<ZipBrowserUiState> = _state.asStateFlow()

        private var currentZipPath: String? = null
        private var currentZipName: String = ""
        private var currentChatId: Long = 0L
        private var currentMessageId: Long = 0L
        private var currentZipEntity: FileCacheEntity? = null
        private var detectedSplitSiblings: List<FileCacheEntity> = emptyList()
        private var cachedPassword: String? = null
        private var isVaultHinted: Boolean = false

        fun hasCachedPassword(): Boolean = cachedPassword != null

        private fun updateSessionPassword(password: String?) {
            cachedPassword = password
            val mid = currentMessageId
            if (mid != 0L) {
                if (!password.isNullOrBlank()) {
                    zipSessionPasswordStore.put(currentChatId, mid, password)
                } else {
                    zipSessionPasswordStore.remove(currentChatId, mid)
                }
            }
        }

        private fun syncResolvedChatId(resolved: Long) {
            if (resolved != 0L) {
                currentChatId = resolved
                _state.update { it.copy(resolvedChatId = resolved) }
                val pwd = cachedPassword
                val mid = currentMessageId
                if (!pwd.isNullOrBlank() && mid != 0L) {
                    zipSessionPasswordStore.put(resolved, mid, pwd)
                }
            }
        }

        fun ensureArchiveQueued(chatId: Long, messageId: Long) {
            currentChatId = chatId
            currentMessageId = messageId
            if (chatId != 0L) {
                _state.update { it.copy(resolvedChatId = chatId) }
            }
            if (chatId != 0L) {
                val pinned = offlinePinStore.getPinnedFilePathSync(chatId, messageId)
                    ?.takeIf { f -> File(f).let { it.isFile && it.length() > 0L } }
                if (pinned != null) {
                    _state.update { it.copy(resolvedLocalPath = pinned, remotePreviewOnly = false) }
                    viewModelScope.launch(dispatchers.io) {
                        val cached = runCatching { fileCacheDao.getById(chatId, messageId) }.getOrNull()
                        if (cached != null) refreshSplitPartsState(cached.chatId, cached.fileName)
                    }
                    return
                }
            }
            val existingDl = downloadManager.findItem(chatId, messageId)
            if (existingDl != null) {
                val isStaleDone = existingDl.status == DownloadStatus.DONE &&
                    existingDl.localPath?.let(::File)?.let { it.isFile && it.length() > 0L } != true
                if (!isStaleDone) {
                    viewModelScope.launch(dispatchers.io) {
                        val cached = if (chatId != 0L) {
                            runCatching { fileCacheDao.getById(chatId, messageId) }.getOrNull()
                        } else {
                            runCatching { fileCacheDao.getAllZips().firstOrNull { it.messageId == messageId } }.getOrNull()
                        }
                        if (cached != null) {
                            syncResolvedChatId(cached.chatId)
                            refreshSplitPartsState(cached.chatId, cached.fileName)
                        }
                    }
                    return
                }
            }
            viewModelScope.launch(dispatchers.io) {
                val existing = downloadManager.findItem(chatId, messageId)
                if (existing != null &&
                    existing.status == DownloadStatus.DONE &&
                    existing.localPath?.let(::File)?.let { it.isFile && it.length() > 0L } != true
                ) {
                    downloadManager.dismiss(existing.chatId, existing.id)
                }
                val cached = if (chatId != 0L) {
                    runCatching { fileCacheDao.getById(chatId, messageId) }.getOrNull()
                } else {
                    runCatching { fileCacheDao.getAllZips().firstOrNull { it.messageId == messageId } }.getOrNull()
                } ?: return@launch
                syncResolvedChatId(cached.chatId)
                currentZipName = cached.fileName
                currentZipEntity = cached
                isVaultHinted = cached.isEncryptedVault
                refreshSplitPartsState(cached.chatId, cached.fileName)
                offlinePinStore.getPinnedFilePathSync(cached.chatId, cached.messageId)
                    ?.takeIf { f -> File(f).let { it.isFile && it.length() > 0L } }
                    ?.let { pinned ->
                        _state.update { it.copy(resolvedLocalPath = pinned, remotePreviewOnly = false) }
                        return@launch
                    }
                val cachedDl = downloadManager.findItem(cached.chatId, cached.messageId)
                if (cachedDl != null) {
                    val staleCachedDone = cachedDl.status == DownloadStatus.DONE &&
                        cachedDl.localPath?.let(::File)?.let { it.isFile && it.length() > 0L } != true
                    if (!staleCachedDone) {
                        return@launch
                    }
                    downloadManager.dismiss(cachedDl.chatId, cachedDl.id)
                }
                if (currentZipPath == null && cached.remoteId.isNotBlank() && detectedSplitSiblings.isEmpty()) {
                    val remoteEntries = runCatching {
                        zipIndexService.getCachedOrPeekRemoteEntries(cached)
                    }.getOrDefault(emptyList())
                    if (remoteEntries.isNotEmpty()) {
                        val hasEncrypted = remoteEntries.any { e -> e.isEncrypted }
                        val archiveKey = "remote:${cached.chatId}:${cached.messageId}:${cached.remoteId}"
                        _state.update {
                            it.copy(
                                entries = remoteEntries,
                                loading = false,
                                error = null,
                                zipReady = true,
                                loadedLocalPath = null,
                                remotePreviewOnly = true,
                                remoteArchiveKey = archiveKey,
                                archiveFileName = cached.fileName,
                                passwordRequired = hasEncrypted,
                                hasSavedBackupPassphrase = backupCrypto.hasVaultPassphrase(),
                            )
                        }
                        if (hasEncrypted && cachedPassword == null && backupCrypto.hasVaultPassphrase()) {
                            viewModelScope.launch(dispatchers.io) {
                                val saved = backupCrypto.getVaultPassphrase() ?: return@launch
                                val ok = runCatching {
                                    zipIndexService.probeRemoteZipPassword(cached, saved)
                                }.getOrDefault(false)
                                if (ok &&
                                    currentMessageId == cached.messageId &&
                                    currentZipPath == null &&
                                    cachedPassword == null
                                ) {
                                    updateSessionPassword(saved)
                                    _state.update {
                                        it.copy(
                                            unlockedPassword = saved,
                                            hasSavedBackupPassphrase = true,
                                        )
                                    }
                                }
                            }
                        }
                        return@launch
                    }
                }
                if (cached.remoteId.isNotEmpty()) {
                    downloadManager.enqueue(
                        DownloadItem(
                            id = cached.messageId,
                            chatId = cached.chatId,
                            remoteId = cached.remoteId,
                            fileName = cached.fileName,
                            totalBytes = cached.fileSize,
                        ),
                    )
                }
            }
        }

        fun forceRedownloadArchive() {
            val chatId = currentChatId
            val msgId = currentMessageId
            if (msgId == 0L) return
            viewModelScope.launch(dispatchers.io) {
                downloadManager.findItem(chatId, msgId)?.let { existing ->
                    downloadManager.dismiss(existing.chatId, existing.id)
                }
                currentZipPath = null
                currentZipEntity = null
                _state.update {
                    it.copy(
                        entries = emptyList(),
                        loading = false,
                        zipReady = false,
                        loadedLocalPath = null,
                        resolvedLocalPath = null,
                        remotePreviewOnly = false,
                        remoteArchiveKey = null,
                        error = null,
                    )
                }
                val cached = if (chatId != 0L) {
                    runCatching { fileCacheDao.getById(chatId, msgId) }.getOrNull()
                } else {
                    runCatching { fileCacheDao.getAllZips().firstOrNull { it.messageId == msgId } }.getOrNull()
                } ?: return@launch
                syncResolvedChatId(cached.chatId)
                currentZipName = cached.fileName
                if (cached.remoteId.isNotEmpty()) {
                    downloadManager.enqueue(
                        DownloadItem(
                            id = cached.messageId,
                            chatId = cached.chatId,
                            remoteId = cached.remoteId,
                            fileName = cached.fileName,
                            totalBytes = cached.fileSize,
                        ),
                    )
                }
            }
        }

        fun downloadFullArchive() {
            val chatId = currentChatId
            val msgId = currentMessageId
            if (msgId == 0L) return
            viewModelScope.launch(dispatchers.io) {
                val cached = if (chatId != 0L) {
                    runCatching { fileCacheDao.getById(chatId, msgId) }.getOrNull()
                } else {
                    runCatching { fileCacheDao.getAllZips().firstOrNull { it.messageId == msgId } }.getOrNull()
                } ?: return@launch
                currentChatId = cached.chatId
                _state.update { it.copy(remotePreviewOnly = false) }
                if (cached.remoteId.isNotEmpty() && downloadManager.findItem(cached.chatId, cached.messageId) == null) {
                    downloadManager.enqueue(
                        DownloadItem(
                            id = cached.messageId,
                            chatId = cached.chatId,
                            remoteId = cached.remoteId,
                            fileName = cached.fileName,
                            totalBytes = cached.fileSize,
                        ),
                    )
                }
            }
        }

        fun load(
            zipPath: String,
            chatId: Long = 0L,
            messageId: Long = 0L,
            zipFileName: String = "",
        ) {
            if (currentZipPath != zipPath) {
                updateSessionPassword(null)
                _state.update { it.copy(unlockedPassword = null) }
            }
            currentZipPath = zipPath
            currentZipName = zipFileName.ifBlank { File(zipPath).name }
            if (chatId != 0L) syncResolvedChatId(chatId)
            if (messageId != 0L) currentMessageId = messageId
            viewModelScope.launch(dispatchers.io) {
                _state.update { it.copy(loading = true, error = null) }
                try {
                    val resolvedChatId = if (chatId != 0L) {
                        chatId
                    } else if (messageId != 0L) {
                        runCatching {
                            fileCacheDao.getAllZips().firstOrNull { it.messageId == messageId }?.chatId
                        }.getOrNull() ?: 0L
                    } else {
                        0L
                    }
                    val archiveFile = File(zipPath)
                    if (!archiveFile.isFile || archiveFile.length() == 0L) {
                        if (messageId != 0L) {
                            downloadManager.findItem(resolvedChatId, messageId)?.let { stale ->
                                downloadManager.dismiss(stale.chatId, stale.id)
                            }
                            currentZipPath = null
                            _state.update {
                                it.copy(
                                    loading = false,
                                    zipReady = false,
                                    loadedLocalPath = null,
                                    resolvedLocalPath = null,
                                    error = null,
                                )
                            }
                            ensureArchiveQueued(resolvedChatId, messageId)
                            return@launch
                        }
                    }
                    val entries = zipLister.listEntries(zipPath)
                    if (resolvedChatId != 0L) {
                        syncResolvedChatId(resolvedChatId)
                        refreshSplitPartsState(resolvedChatId, currentZipName)
                    }
                    if (resolvedChatId != 0L && messageId != 0L) {
                        val cachedRow = runCatching { fileCacheDao.getById(resolvedChatId, messageId) }.getOrNull()
                        isVaultHinted = cachedRow?.isEncryptedVault == true
                        if (entries.isNotEmpty()) {
                            val safeTitle = zipFileName.ifBlank { File(zipPath).name }
                            runCatching {
                                zipIndexService.indexLocalEntries(resolvedChatId, messageId, safeTitle, entries)
                            }
                        }
                    }
                    val hasEncrypted = entries.any { e -> e.isEncrypted }
                    if (hasEncrypted && cachedPassword == null) {
                        val saved = backupCrypto.getVaultPassphrase()
                        if (saved != null && probeZipPassword(zipPath, entries, saved)) {
                            updateSessionPassword(saved)
                        }
                    }
                    _state.update {
                        it.copy(
                            entries = entries,
                            loading = false,
                            error = null,
                            zipReady = true,
                            loadedLocalPath = zipPath,
                            remotePreviewOnly = false,
                            remoteArchiveKey = null,
                            archiveFileName = currentZipName,
                            passwordRequired = hasEncrypted,
                            unlockedPassword = cachedPassword,
                            hasSavedBackupPassphrase = backupCrypto.hasVaultPassphrase(),
                        )
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (t: Throwable) {
                    Log.w("ZipBrowser: load failed", t)
                    _state.update {
                        it.copy(
                            loading = false,
                            zipReady = false,
                            loadedLocalPath = null,
                            error = t.message ?: "Failed to read ZIP",
                        )
                    }
                }
            }
        }

        private suspend fun refreshSplitPartsState(chatId: Long, zipFileName: String) {
            if (chatId == 0L || !zipFileName.endsWith(".zip", ignoreCase = true)) {
                detectedSplitSiblings = emptyList()
                _state.update { it.copy(splitPartsTotal = 0, splitPartsDownloaded = 0) }
                return
            }
            val stem = zipFileName.substringBeforeLast('.')
            val volumeRegex = Regex("^${Regex.escape(stem)}\\.z(\\d+)$", RegexOption.IGNORE_CASE)
            val siblings = runCatching { fileCacheDao.forChat(chatId) }
                .getOrDefault(emptyList())
                .mapNotNull { entity ->
                    val match = volumeRegex.matchEntire(entity.fileName) ?: return@mapNotNull null
                    val partNum = match.groupValues[1].toIntOrNull() ?: return@mapNotNull null
                    partNum to entity
                }
                .sortedBy { it.first }
                .map { it.second }
            detectedSplitSiblings = siblings
            if (siblings.isEmpty()) {
                _state.update { it.copy(splitPartsTotal = 0, splitPartsDownloaded = 0) }
                return
            }
            val readySiblings = siblings.count { resolveReadyLocalFile(it.chatId, it.messageId) != null }
            val mainReady = currentZipPath?.let { File(it).isFile } == true ||
                (currentMessageId != 0L && resolveReadyLocalFile(chatId, currentMessageId) != null)
            _state.update {
                it.copy(
                    splitPartsTotal = siblings.size + 1,
                    splitPartsDownloaded = readySiblings + if (mainReady) 1 else 0,
                )
            }
        }

        private fun resolveReadyLocalFile(chatId: Long, messageId: Long): File? {
            if (chatId != 0L) {
                offlinePinStore.getPinnedFilePathSync(chatId, messageId)?.let { pinned ->
                    val f = File(pinned)
                    if (f.isFile && f.length() > 0L) return f
                }
            }
            return downloadManager.findItem(chatId, messageId)
                ?.takeIf { it.status == DownloadStatus.DONE }
                ?.localPath
                ?.let(::File)
                ?.takeIf { it.isFile && it.length() > 0L }
        }

        fun downloadAndReassembleSplitArchive(password: String? = null) {
            val zipPath = currentZipPath ?: return
            val siblings = detectedSplitSiblings
            if (siblings.isEmpty() || _state.value.reassemblingSplit) return

            viewModelScope.launch(dispatchers.io) {
                val totalParts = siblings.size + 1
                _state.update {
                    it.copy(
                        reassemblingSplit = true,
                        splitPartsTotal = totalParts,
                        error = null,
                    )
                }
                val splitStageRoot = File(appContext.cacheDir, "split_stage").apply { mkdirs() }
                val stageDir = resolveContainedChild(
                    splitStageRoot,
                    safeStageSubdirName(currentZipName, fallback = "archive"),
                    fallbackName = "archive",
                ).apply {
                    deleteRecursively()
                    mkdirs()
                }
                try {
                    val mainZipFile = File(zipPath)
                    if (!mainZipFile.isFile) {
                        _state.update { it.copy(reassemblingSplit = false, error = "Entry ZIP file not downloaded yet") }
                        return@launch
                    }

                    val readyVolumes = ArrayList<Pair<FileCacheEntity, File>>(siblings.size)
                    for ((idx, part) in siblings.withIndex()) {
                        var localPart = resolveReadyLocalFile(part.chatId, part.messageId)
                        if (localPart == null && part.remoteId.isNotEmpty()) {
                            downloadManager.enqueue(
                                DownloadItem(
                                    id = part.messageId,
                                    chatId = part.chatId,
                                    remoteId = part.remoteId,
                                    fileName = part.fileName,
                                    totalBytes = part.fileSize,
                                ),
                            )
                            val terminal = downloadManager.state
                                .map { st ->
                                    st.items.find {
                                        it.id == part.messageId && (it.chatId == 0L || it.chatId == part.chatId)
                                    }
                                }
                                .first { dl ->
                                    dl == null ||
                                        dl.status == DownloadStatus.DONE ||
                                        dl.status == DownloadStatus.FAILED ||
                                        dl.status == DownloadStatus.PAUSED ||
                                        dl.status == DownloadStatus.CANCELLED
                                }
                            if (terminal?.status == DownloadStatus.DONE) {
                                localPart = terminal.localPath?.let(::File)?.takeIf { it.isFile }
                            } else if (terminal?.status == DownloadStatus.PAUSED && localPart == null) {
                                _state.update {
                                    it.copy(
                                        reassemblingSplit = false,
                                        error = terminal.errorMessage ?: "Download paused (waiting for Wi-Fi)",
                                    )
                                }
                                return@launch
                            }
                        }
                        if (localPart == null) {
                            _state.update {
                                it.copy(
                                    reassemblingSplit = false,
                                    error = "Missing volume ${part.fileName}",
                                )
                            }
                            return@launch
                        }
                        readyVolumes.add(part to localPart)
                        _state.update { it.copy(splitPartsDownloaded = idx + 2) }
                    }

                    for ((idx, pair) in readyVolumes.withIndex()) {
                        val (part, file) = pair
                        val partTarget = resolveContainedChild(stageDir, part.fileName, fallbackName = "part_$idx")
                        file.copyTo(partTarget, overwrite = true)
                    }
                    val stagedEntryZip = resolveContainedChild(
                        stageDir,
                        currentZipName.ifBlank { mainZipFile.name },
                        fallbackName = "archive.zip",
                    )
                    val stagedEntryName = stagedEntryZip.name
                    mainZipFile.copyTo(stagedEntryZip, overwrite = true)

                    val mergedDir = File(appContext.cacheDir, "split_merged").apply { mkdirs() }
                    val mergedOut = resolveContainedChild(
                        mergedDir,
                        "merged_${stagedEntryZip.name}",
                        fallbackName = "merged_archive.zip",
                    )
                    val ok = ZipUploader.mergeSplitZip(stagedEntryZip, mergedOut, password ?: cachedPassword)
                    if (!ok || !mergedOut.isFile) {
                        _state.update {
                            it.copy(
                                reassemblingSplit = false,
                                error = "Could not merge split archive volumes",
                            )
                        }
                        return@launch
                    }

                    val mergedEntries = zipLister.listEntries(mergedOut.absolutePath)
                    currentZipPath = mergedOut.absolutePath
                    if (currentChatId != 0L && currentMessageId != 0L && mergedEntries.isNotEmpty()) {
                        runCatching {
                            zipIndexService.indexLocalEntries(
                                currentChatId,
                                currentMessageId,
                                stagedEntryName,
                                mergedEntries,
                            )
                        }
                    }
                    _state.update {
                        it.copy(
                            entries = mergedEntries,
                            zipReady = true,
                            reassemblingSplit = false,
                            splitMergedPath = mergedOut.absolutePath,
                            resolvedLocalPath = mergedOut.absolutePath,
                            passwordRequired = mergedEntries.any { e -> e.isEncrypted },
                            statusMessage = appContext.getString(R.string.zip_split_merged_done, totalParts),
                        )
                    }
                } catch (e: CancellationException) {
                    _state.update { it.copy(reassemblingSplit = false) }
                    throw e
                } catch (t: Throwable) {
                    Log.w("ZipBrowserVM: split merge failed", t)
                    _state.update {
                        it.copy(
                            reassemblingSplit = false,
                            error = t.message ?: "Failed to merge split archive",
                        )
                    }
                } finally {
                    runCatching { stageDir.deleteRecursively() }
                }
            }
        }

        private fun surgicalCacheFile(outDir: File, entryName: String): File {
            val safeName = entryName.substringAfterLast('/')
                .replace(Regex("[^A-Za-z0-9._-]"), "_")
                .ifBlank { "entry.bin" }
            val hashHex = entryName.hashCode().toUInt().toString(16)
            return File(outDir, "${currentMessageId}_${hashHex}_$safeName")
        }

        private suspend fun resolveCurrentZipEntity(): FileCacheEntity? {
            val chatId = currentChatId
            val msgId = currentMessageId
            if (msgId == 0L) return null
            return if (chatId != 0L) {
                runCatching { fileCacheDao.getById(chatId, msgId) }.getOrNull()
            } else {
                runCatching { fileCacheDao.getAllZips().firstOrNull { it.messageId == msgId } }.getOrNull()
            }
        }

        /**
         * Opens a single entry, transparently attempting the device Vault Key (and saved backup
         * passphrase) if the archive is marked vault-encrypted before prompting for a password.
         */
        fun openOrPromptEntry(
            entry: ZipEntryInfo,
            onNeedPassword: () -> Unit,
        ) {
            if (!entry.isEncrypted || cachedPassword != null) {
                extractEntry(entry.name)
                return
            }
            if (!isVaultHinted) {
                onNeedPassword()
                return
            }
            unlockWithSavedPassphrase(
                entryName = entry.name,
                onFailurePromptNeeded = onNeedPassword,
            )
        }

        fun unlockWithSavedPassphrase(
            entryName: String? = null,
            onFailurePromptNeeded: (() -> Unit)? = null,
            onUnlocked: (() -> Unit)? = null,
        ) {
            val zipPath = currentZipPath
            if (zipPath == null) {
                if (currentChatId == 0L && currentMessageId == 0L) return
                if (entryName != null && _state.value.extractingEntry != null) return
                val targetName = entryName
                    ?: _state.value.entries.firstOrNull { !it.isDirectory && it.isEncrypted }?.name
                    ?: _state.value.entries.firstOrNull { !it.isDirectory }?.name
                    ?: return
                _state.update { it.copy(extractingEntry = if (entryName != null) targetName else it.extractingEntry, error = null) }
                viewModelScope.launch(dispatchers.io) {
                    val saved = backupCrypto.getVaultPassphrase()
                    val entity = resolveCurrentZipEntity()
                    if (saved != null && entity != null) {
                        if (entryName == null) {
                            val ok = zipIndexService.probeRemoteZipPassword(entity, saved)
                            if (ok) {
                                updateSessionPassword(saved)
                                _state.update {
                                    it.copy(
                                        extractingEntry = null,
                                        unlockedPassword = saved,
                                        statusMessage = "Archive unlocked with PassVault passphrase",
                                    )
                                }
                                withContext(dispatchers.main) { onUnlocked?.invoke() }
                                return@launch
                            }
                        } else {
                            val outDir = File(appContext.cacheDir, "zip_extracts").apply { mkdirs() }
                            val outFile = surgicalCacheFile(outDir, entryName)
                            val res = zipIndexService.extractSingleEntrySurgicalResult(entity, entryName, outFile, saved)
                            when (res) {
                                SurgicalExtractResult.SUCCESS -> {
                                    updateSessionPassword(saved)
                                    _state.update {
                                        it.copy(
                                            extractingEntry = null,
                                            extractedPath = outFile.absolutePath,
                                            unlockedPassword = saved,
                                        )
                                    }
                                    withContext(dispatchers.main) { onUnlocked?.invoke() }
                                    return@launch
                                }
                                SurgicalExtractResult.UNSUPPORTED -> {
                                    _state.update {
                                        it.copy(
                                            extractingEntry = null,
                                            error = "Tap 'Download Full' to extract '${entryName.substringAfterLast('/')}'",
                                        )
                                    }
                                    return@launch
                                }
                                SurgicalExtractResult.WRONG_PASSWORD,
                                SurgicalExtractResult.PASSWORD_REQUIRED,
                                SurgicalExtractResult.FAILED,
                                -> Unit
                            }
                        }
                    }
                    _state.update {
                        it.copy(
                            extractingEntry = null,
                            error = if (onFailurePromptNeeded == null) {
                                "Vault key did not unlock this archive — enter the password"
                            } else {
                                null
                            },
                        )
                    }
                    if (onFailurePromptNeeded != null) {
                        withContext(dispatchers.main) { onFailurePromptNeeded() }
                    }
                }
                return
            }
            val targetName = entryName
                ?: _state.value.entries.firstOrNull { !it.isDirectory && it.isEncrypted }?.name
                ?: _state.value.entries.firstOrNull { !it.isDirectory }?.name
                ?: return
            if (_state.value.extractingEntry != null) return
            _state.update { it.copy(extractingEntry = targetName, error = null) }
            viewModelScope.launch(dispatchers.io) {
                val saved = backupCrypto.getVaultPassphrase()
                val candidates = listOfNotNull(saved)

                val outDir = File(appContext.cacheDir, "zip_extracts").apply { mkdirs() }
                for (candidate in candidates) {
                    val extracted = runCatching {
                        zipExtractor.extractEntry(zipPath, targetName, outDir, candidate)
                    }.getOrNull()
                    if (extracted != null) {
                        updateSessionPassword(candidate)
                        _state.update {
                            it.copy(
                                extractingEntry = null,
                                extractedPath = if (entryName != null) extracted else null,
                                unlockedPassword = candidate,
                                statusMessage = if (entryName == null) "Archive unlocked with PassVault passphrase" else null,
                            )
                        }
                        withContext(dispatchers.main) { onUnlocked?.invoke() }
                        return@launch
                    }
                }
                _state.update {
                    it.copy(
                        extractingEntry = null,
                        error = if (onFailurePromptNeeded == null) {
                            "Vault key did not unlock this archive — enter the password"
                        } else {
                            null
                        },
                    )
                }
                if (onFailurePromptNeeded != null) {
                    withContext(dispatchers.main) { onFailurePromptNeeded() }
                }
            }
        }

        fun extractEntry(
            entryName: String,
            password: String? = null,
        ) {
            val zipPath = currentZipPath
            if (_state.value.extractingEntry != null) return
            val effectivePassword = password ?: cachedPassword
            if (zipPath == null) {
                if (currentChatId == 0L && currentMessageId == 0L) return
                val targetEntry = _state.value.entries.find { it.name == entryName }
                _state.update { it.copy(extractingEntry = entryName, error = null) }
                viewModelScope.launch(dispatchers.io) {
                    try {
                        val outDir = File(appContext.cacheDir, "zip_extracts").apply { mkdirs() }
                        val outFile = surgicalCacheFile(outDir, entryName)
                        val canReuseExisting = outFile.isFile &&
                            outFile.length() > 0L &&
                            (targetEntry?.isEncrypted != true || (password == null && cachedPassword != null))
                        if (canReuseExisting) {
                            _state.update { it.copy(extractingEntry = null, extractedPath = outFile.absolutePath) }
                            return@launch
                        }
                        val entity = resolveCurrentZipEntity()
                        val result = if (entity != null) {
                            zipIndexService.extractSingleEntrySurgicalResult(
                                entity,
                                entryName,
                                outFile,
                                effectivePassword,
                            )
                        } else {
                            SurgicalExtractResult.UNSUPPORTED
                        }
                        when (result) {
                            SurgicalExtractResult.SUCCESS -> {
                                if (targetEntry?.isEncrypted == true && !effectivePassword.isNullOrBlank()) {
                                    updateSessionPassword(effectivePassword)
                                }
                                _state.update {
                                    it.copy(
                                        extractingEntry = null,
                                        extractedPath = outFile.absolutePath,
                                        unlockedPassword = cachedPassword,
                                    )
                                }
                            }
                            SurgicalExtractResult.WRONG_PASSWORD -> {
                                if (password == null) updateSessionPassword(null)
                                _state.update {
                                    it.copy(
                                        extractingEntry = null,
                                        unlockedPassword = cachedPassword,
                                        error = "Incorrect password for '${entryName.substringAfterLast('/')}'",
                                    )
                                }
                            }
                            SurgicalExtractResult.PASSWORD_REQUIRED -> {
                                _state.update {
                                    it.copy(
                                        extractingEntry = null,
                                        error = "Password required for '${entryName.substringAfterLast('/')}'",
                                    )
                                }
                            }
                            SurgicalExtractResult.UNSUPPORTED -> {
                                _state.update {
                                    it.copy(
                                        extractingEntry = null,
                                        error = "Tap 'Download Full' to extract '${entryName.substringAfterLast('/')}'",
                                    )
                                }
                            }
                            SurgicalExtractResult.FAILED -> {
                                _state.update {
                                    it.copy(
                                        extractingEntry = null,
                                        error = "Failed to extract '${entryName.substringAfterLast('/')}'",
                                    )
                                }
                            }
                        }
                    } catch (e: CancellationException) {
                        _state.update { it.copy(extractingEntry = null) }
                        throw e
                    } catch (t: Throwable) {
                        _state.update { it.copy(extractingEntry = null, error = t.message ?: "Extraction failed") }
                    }
                }
                return
            }
            _state.update { it.copy(extractingEntry = entryName, error = null) }
            viewModelScope.launch(dispatchers.io) {
                try {
                    val outDir = File(appContext.cacheDir, "zip_extracts").apply { mkdirs() }
                    val path = zipExtractor.extractEntry(zipPath, entryName, outDir, effectivePassword)
                    if (path != null) {
                        if (password != null) updateSessionPassword(password)
                        _state.update {
                            it.copy(
                                extractingEntry = null,
                                extractedPath = path,
                                unlockedPassword = cachedPassword,
                            )
                        }
                    } else {
                        if (effectivePassword != null) updateSessionPassword(null)
                        _state.update {
                            it.copy(
                                extractingEntry = null,
                                unlockedPassword = null,
                                error = "Failed to extract '$entryName'",
                            )
                        }
                    }
                } catch (e: CancellationException) {
                    _state.update { it.copy(extractingEntry = null) }
                    throw e
                } catch (t: Throwable) {
                    Log.w("ZipBrowser: extractEntry failed", t)
                    if (effectivePassword != null && t.message?.contains("password", ignoreCase = true) == true) {
                        updateSessionPassword(null)
                    }
                    _state.update {
                        it.copy(
                            extractingEntry = null,
                            unlockedPassword = cachedPassword,
                            error = t.message ?: "Extraction failed",
                        )
                    }
                }
            }
        }

        fun extractSingleEntryToDownloads(
            entryName: String,
            password: String? = null,
            onNeedPassword: () -> Unit = {},
        ) {
            val zipPath = currentZipPath
            if (_state.value.extractingEntry != null) return
            val targetEntry = _state.value.entries.find { it.name == entryName }
            val supplied = password ?: cachedPassword
            if (zipPath == null) {
                if (currentChatId == 0L && currentMessageId == 0L) return
                if (targetEntry?.isEncrypted == true && supplied.isNullOrBlank() && !isVaultHinted) {
                    onNeedPassword()
                    return
                }
                _state.update { it.copy(extractingEntry = entryName, error = null, statusMessage = null) }
                viewModelScope.launch(dispatchers.io) {
                    val stageDir = File(appContext.cacheDir, "zip_single_save/${System.nanoTime()}").apply { mkdirs() }
                    try {
                        val entity = resolveCurrentZipEntity()
                        val outFile = File(stageDir, entryName.substringAfterLast('/').ifBlank { "entry.bin" })
                        val candidates = when {
                            !supplied.isNullOrBlank() -> listOf(supplied)
                            targetEntry?.isEncrypted == true -> listOfNotNull(backupCrypto.getVaultPassphrase())
                            else -> listOf<String?>(null)
                        }
                        if (targetEntry?.isEncrypted == true && candidates.isEmpty()) {
                            _state.update { it.copy(extractingEntry = null) }
                            withContext(dispatchers.main) { onNeedPassword() }
                            return@launch
                        }
                        if (entity == null) {
                            _state.update {
                                it.copy(
                                    extractingEntry = null,
                                    error = "Tap 'Download Full' to save '${entryName.substringAfterLast('/')}'",
                                )
                            }
                            return@launch
                        }

                        var finalResult = SurgicalExtractResult.FAILED
                        for (pwd in candidates) {
                            val res = zipIndexService.extractSingleEntrySurgicalResult(entity, entryName, outFile, pwd)
                            finalResult = res
                            if (res == SurgicalExtractResult.SUCCESS && outFile.isFile) {
                                if (!pwd.isNullOrBlank()) {
                                    updateSessionPassword(pwd)
                                }
                                break
                            }
                        }

                        if (finalResult != SurgicalExtractResult.SUCCESS || !outFile.isFile) {
                            when (finalResult) {
                                SurgicalExtractResult.WRONG_PASSWORD,
                                SurgicalExtractResult.PASSWORD_REQUIRED,
                                -> {
                                    if (supplied.isNullOrBlank()) {
                                        _state.update { it.copy(extractingEntry = null) }
                                        withContext(dispatchers.main) { onNeedPassword() }
                                    } else {
                                        if (password == null) updateSessionPassword(null)
                                        _state.update {
                                            it.copy(
                                                extractingEntry = null,
                                                unlockedPassword = cachedPassword,
                                                error = "Incorrect password for '${entryName.substringAfterLast('/')}'",
                                            )
                                        }
                                    }
                                }
                                SurgicalExtractResult.UNSUPPORTED -> {
                                    _state.update {
                                        it.copy(
                                            extractingEntry = null,
                                            error = "Tap 'Download Full' to save '${entryName.substringAfterLast('/')}'",
                                        )
                                    }
                                }
                                SurgicalExtractResult.FAILED,
                                SurgicalExtractResult.SUCCESS,
                                -> {
                                    _state.update {
                                        it.copy(
                                            extractingEntry = null,
                                            error = "Failed to save '${entryName.substringAfterLast('/')}'",
                                        )
                                    }
                                }
                            }
                            return@launch
                        }

                        val archiveFolder = currentZipName.ifBlank { "Archive" }
                            .substringBeforeLast('.')
                            .replace(Regex("[^A-Za-z0-9._-]"), "_")
                            .ifBlank { "Archive" }
                        val savedOk = copyExtractedToDownloads(outFile, archiveFolder, outFile.name)
                        if (savedOk) {
                            _state.update {
                                it.copy(
                                    extractingEntry = null,
                                    unlockedPassword = cachedPassword,
                                    statusMessage = "Saved ${outFile.name} to Downloads/$archiveFolder",
                                )
                            }
                        } else {
                            _state.update {
                                it.copy(extractingEntry = null, error = "Failed to save ${outFile.name} to Downloads")
                            }
                        }
                    } catch (e: CancellationException) {
                        _state.update { it.copy(extractingEntry = null) }
                        throw e
                    } catch (t: Throwable) {
                        _state.update { it.copy(extractingEntry = null, error = t.message ?: "Failed to save entry") }
                    } finally {
                        runCatching { stageDir.deleteRecursively() }
                    }
                }
                return
            }
            if (targetEntry?.isEncrypted == true && supplied.isNullOrBlank() && !isVaultHinted) {
                onNeedPassword()
                return
            }

            _state.update { it.copy(extractingEntry = entryName, error = null, statusMessage = null) }
            viewModelScope.launch(dispatchers.io) {
                val stageDir = File(appContext.cacheDir, "zip_single_save/${System.nanoTime()}").apply { mkdirs() }
                var mergedTemp: File? = null
                try {
                    val targetZipPath = resolveArchiveWithSplitCheck(File(zipPath), supplied) { merged ->
                        mergedTemp = merged
                    }
                    val candidates = when {
                        !supplied.isNullOrBlank() -> listOf(supplied)
                        targetEntry?.isEncrypted == true -> listOfNotNull(backupCrypto.getVaultPassphrase())
                        else -> listOf<String?>(null)
                    }

                    var extractedFile: File? = null
                    var lastErr: Throwable? = null
                    for (pwd in candidates) {
                        val res = runCatching {
                            zipExtractor.extractEntry(targetZipPath, entryName, stageDir, pwd)
                        }
                        val found = res.getOrNull()?.let(::File)?.takeIf { it.isFile && it.length() > 0L }
                        if (found != null) {
                            extractedFile = found
                            if (!pwd.isNullOrBlank()) {
                                updateSessionPassword(pwd)
                            }
                            break
                        }
                        lastErr = res.exceptionOrNull()
                    }

                    if (extractedFile == null) {
                        _state.update {
                            it.copy(
                                extractingEntry = null,
                                error = lastErr?.message ?: "Wrong password or failed to save entry",
                            )
                        }
                        if (targetEntry?.isEncrypted == true && supplied.isNullOrBlank()) {
                            withContext(dispatchers.main) { onNeedPassword() }
                        }
                        return@launch
                    }

                    val archiveFolder = currentZipName.ifBlank { File(zipPath).name }
                        .substringBeforeLast('.')
                        .replace(Regex("[^A-Za-z0-9._-]"), "_")
                        .ifBlank { "Archive" }
                    val savedOk = copyExtractedToDownloads(extractedFile, archiveFolder, extractedFile.name)
                    if (savedOk) {
                        _state.update {
                            it.copy(
                                extractingEntry = null,
                                unlockedPassword = cachedPassword,
                                statusMessage = "Saved ${extractedFile.name} to Downloads/$archiveFolder",
                            )
                        }
                    } else {
                        _state.update {
                            it.copy(
                                extractingEntry = null,
                                error = "Failed to save ${extractedFile.name} to Downloads",
                            )
                        }
                    }
                } catch (e: CancellationException) {
                    _state.update { it.copy(extractingEntry = null) }
                    throw e
                } catch (t: Throwable) {
                    Log.w("ZipBrowser: extractSingleEntryToDownloads failed", t)
                    _state.update {
                        it.copy(
                            extractingEntry = null,
                            error = t.message ?: "Failed to save entry",
                        )
                    }
                } finally {
                    runCatching { mergedTemp?.delete() }
                    runCatching { stageDir.deleteRecursively() }
                }
            }
        }

        fun extractAllToDownloads(
            password: String? = null,
            onNeedPassword: () -> Unit = {},
        ) {
            val zipPath = currentZipPath
            if (zipPath == null) {
                _state.update { it.copy(statusMessage = "Downloading full archive before extracting all…") }
                downloadFullArchive()
                return
            }
            if (_state.value.extractingAll) return
            val hasEncrypted = _state.value.entries.any { it.isEncrypted }
            val supplied = password ?: cachedPassword
            if (hasEncrypted && supplied.isNullOrBlank() && !isVaultHinted) {
                onNeedPassword()
                return
            }

            _state.update { it.copy(extractingAll = true, error = null, statusMessage = null) }
            viewModelScope.launch(dispatchers.io) {
                val extractRoot = File(appContext.cacheDir, "zip_extract_all").apply { mkdirs() }
                val archiveName = safeStageSubdirName(currentZipName.ifBlank { File(zipPath).name }, fallback = "Archive")
                val stageExtractDir = resolveContainedChild(
                    extractRoot,
                    archiveName,
                    fallbackName = "Archive",
                ).apply {
                    deleteRecursively()
                    mkdirs()
                }
                var mergedTemp: File? = null
                try {
                    val zipFile = File(zipPath)
                    val targetZipPath = resolveArchiveWithSplitCheck(zipFile, supplied) { merged ->
                        mergedTemp = merged
                    }

                    val candidates = when {
                        !supplied.isNullOrBlank() -> listOf(supplied)
                        hasEncrypted && isVaultHinted -> listOfNotNull(backupCrypto.getVaultPassphrase())
                        else -> listOf<String?>(null)
                    }

                    var extractedFiles: List<File>? = null
                    var lastErr: Throwable? = null
                    for (pwd in candidates) {
                        try {
                            stageExtractDir.deleteRecursively()
                            stageExtractDir.mkdirs()
                            val res = zipAllExtractor.extractAll(targetZipPath, stageExtractDir, pwd)
                            extractedFiles = res
                            if (!pwd.isNullOrBlank()) {
                                updateSessionPassword(pwd)
                            }
                            break
                        } catch (e: CancellationException) {
                            throw e
                        } catch (t: Throwable) {
                            lastErr = t
                        }
                    }

                    if (extractedFiles == null) {
                        _state.update {
                            it.copy(
                                extractingAll = false,
                                error = lastErr?.message ?: "Wrong password or failed to extract archive",
                            )
                        }
                        if (hasEncrypted && supplied == null) {
                            withContext(dispatchers.main) { onNeedPassword() }
                        }
                        return@launch
                    }

                    var savedCount = 0
                    for (file in extractedFiles) {
                        val rel = file.relativeTo(stageExtractDir).path.replace('\\', '/')
                        if (copyExtractedToDownloads(file, archiveName, rel)) {
                            savedCount++
                        }
                    }
                    if (savedCount == 0 && extractedFiles.isNotEmpty()) {
                        _state.update {
                            it.copy(
                                extractingAll = false,
                                unlockedPassword = cachedPassword,
                                error = "Failed to save extracted files to Downloads",
                            )
                        }
                    } else {
                        _state.update {
                            it.copy(
                                extractingAll = false,
                                unlockedPassword = cachedPassword,
                                statusMessage = "Extracted $savedCount file(s) to Downloads/$archiveName",
                            )
                        }
                    }
                } catch (e: CancellationException) {
                    _state.update { it.copy(extractingAll = false) }
                    throw e
                } catch (t: Throwable) {
                    Log.w("ZipBrowser: extractAll failed", t)
                    _state.update {
                        it.copy(
                            extractingAll = false,
                            error = t.message ?: "Failed to extract archive",
                        )
                    }
                } finally {
                    runCatching { mergedTemp?.delete() }
                    runCatching { stageExtractDir.deleteRecursively() }
                }
            }
        }

        private fun resolveArchiveWithSplitCheck(
            zipFile: File,
            password: String?,
            onMergedCreated: (File) -> Unit,
        ): String {
            val parent = zipFile.parentFile ?: return zipFile.absolutePath
            val stem = zipFile.nameWithoutExtension
            val hasSplitVol = parent.listFiles()?.any {
                it.name.startsWith("$stem.z") && it.name != zipFile.name &&
                    it.name.substringAfterLast(".z").all { ch -> ch.isDigit() }
            } == true
            if (!hasSplitVol) return zipFile.absolutePath
            val merged = File(appContext.cacheDir, "zip_extract_all/merged_$stem.zip")
            if (ZipUploader.mergeSplitZip(zipFile, merged, password)) {
                onMergedCreated(merged)
                return merged.absolutePath
            }
            return zipFile.absolutePath
        }

        private fun copyExtractedToDownloads(
            source: File,
            archiveFolder: String,
            relativePath: String,
        ): Boolean {
            val subDir = relativePath.substringBeforeLast('/', "").trim('/')
            val combinedSubDir = if (subDir.isNotEmpty()) "$archiveFolder/$subDir" else archiveFolder
            return PublicDownloadsExporter.saveToPublicDownloads(
                ctx = appContext,
                source = source,
                displayName = source.name,
                mimeType = UploadManager.guessMimeType(source.name),
                subDirectory = combinedSubDir,
            ) != null
        }

        suspend fun fetchRemoteEntryForThumbnail(
            entryName: String,
            outputFile: File,
            password: String? = null,
        ): Boolean {
            val entity = currentZipEntity ?: resolveCurrentZipEntity() ?: return false
            val ext = entryName.substringAfterLast('.', "").lowercase()
            val (maxCompressed, maxUncompressed, prefix) = when {
                ext in THUMB_IMAGE_EXTS -> Triple(
                    ZipIndexService.THUMB_MAX_IMAGE_COMPRESSED_BYTES,
                    ZipIndexService.THUMB_MAX_IMAGE_UNCOMPRESSED_BYTES,
                    0L,
                )
                ext in THUMB_PDF_EXTS -> Triple(
                    ZipIndexService.THUMB_MAX_PDF_COMPRESSED_BYTES,
                    ZipIndexService.THUMB_MAX_PDF_UNCOMPRESSED_BYTES,
                    0L,
                )
                ext in THUMB_VIDEO_EXTS -> Triple(
                    ZipIndexService.THUMB_MAX_VIDEO_FULL_BYTES,
                    ZipIndexService.THUMB_MAX_VIDEO_FULL_BYTES,
                    ZipIndexService.THUMB_VIDEO_PREFIX_BYTES,
                )
                else -> return false
            }
            val result = zipIndexService.extractEntryForThumbnail(
                zipFile = entity,
                entryPath = entryName,
                outputFile = outputFile,
                password = password,
                maxCompressedBytes = maxCompressed,
                maxUncompressedBytes = maxUncompressed,
                prefixBytesWhenOversized = prefix,
            )
            return result == SurgicalExtractResult.SUCCESS
        }

        /** Reset state for a fresh ZIP. */
        fun reset() {
            updateSessionPassword(null)
            currentZipPath = null
            currentZipName = ""
            currentZipEntity = null
            isVaultHinted = false
            _state.value = ZipBrowserUiState(hasSavedBackupPassphrase = backupCrypto.hasVaultPassphrase())
        }

        internal companion object {
            val THUMB_IMAGE_EXTS = setOf("jpg", "jpeg", "png", "gif", "webp", "bmp", "heic", "heif", "avif")
            val THUMB_VIDEO_EXTS = setOf("mp4", "m4v", "mkv", "mov", "webm", "avi", "3gp")
            val THUMB_PDF_EXTS = setOf("pdf")

            fun safeStageSubdirName(rawName: String, fallback: String = "archive"): String {
                val leaf = rawName.replace('\\', '/').substringAfterLast('/')
                val stem = leaf.substringBeforeLast('.', leaf)
                    .replace(Regex("[^A-Za-z0-9._-]"), "_")
                    .trimStart('.')
                    .take(80)
                return if (stem.isBlank() || stem == "." || stem == "..") fallback else stem
            }

            fun resolveContainedChild(root: File, rawChildName: String, fallbackName: String = "entry"): File {
                val stripped = buildString(rawChildName.length) {
                    for (ch in rawChildName) {
                        if (ch.code >= 0x20 && ch.code != 0x7F) append(ch)
                    }
                }
                val leaf = stripped.replace('\\', '/')
                    .substringAfterLast('/')
                    .trim()
                    .trimStart('.')
                    .replace(Regex("[^A-Za-z0-9._ -]"), "_")
                    .trim()
                val safeLeaf = if (leaf.isBlank() || leaf == "." || leaf == "..") fallbackName else leaf
                val child = File(root, safeLeaf)
                val rootCanon = root.canonicalFile
                val childCanon = child.canonicalFile
                val rootPrefix = rootCanon.path.trimEnd(File.separatorChar) + File.separatorChar
                if (!childCanon.path.startsWith(rootPrefix)) {
                    throw SecurityException("Path escapes staging root")
                }
                return child
            }
        }

        fun clearError() {
            _state.update { it.copy(error = null) }
        }

        fun clearStatusMessage() {
            _state.update { it.copy(statusMessage = null) }
        }

        private fun probeZipPassword(
            zipPath: String,
            entries: List<ZipEntryInfo>,
            password: String,
        ): Boolean {
            if (password.isBlank()) return false
            val target = entries
                .filter { !it.isDirectory && it.isEncrypted }
                .minByOrNull { it.compressedSize.coerceAtLeast(0L) }
                ?: return false
            return runCatching {
                net.lingala.zip4j.ZipFile(File(zipPath), password.toCharArray()).use { zip ->
                    val header = zip.getFileHeader(target.name)
                        ?: zip.fileHeaders.firstOrNull { !it.isDirectory && it.isEncrypted }
                        ?: return@use false
                    zip.getInputStream(header).use { input ->
                        val buf = ByteArray(64)
                        input.read(buf)
                    }
                    true
                }
            }.getOrDefault(false)
        }

        fun unlockPreviews(password: String) {
            val zipPath = currentZipPath
            val pwd = password.ifBlank { return }
            if (zipPath == null) {
                if (currentChatId == 0L && currentMessageId == 0L) return
                viewModelScope.launch(dispatchers.io) {
                    val entity = resolveCurrentZipEntity() ?: return@launch
                    val ok = zipIndexService.probeRemoteZipPassword(entity, pwd)
                    if (ok) {
                        updateSessionPassword(pwd)
                        _state.update { it.copy(unlockedPassword = pwd, error = null) }
                    } else {
                        _state.update { it.copy(error = "Incorrect password for previews") }
                    }
                }
                return
            }
            viewModelScope.launch(dispatchers.io) {
                val ok = probeZipPassword(zipPath, _state.value.entries, pwd)
                if (ok) {
                    updateSessionPassword(pwd)
                    _state.update { it.copy(unlockedPassword = pwd, error = null) }
                } else {
                    _state.update { it.copy(error = "Incorrect password for previews") }
                }
            }
        }

        fun unlockPreviewsWithSavedPassphrase() {
            val zipPath = currentZipPath
            if (zipPath == null) {
                if (currentChatId == 0L && currentMessageId == 0L) return
                viewModelScope.launch(dispatchers.io) {
                    val saved = backupCrypto.getVaultPassphrase()
                    val entity = resolveCurrentZipEntity()
                    if (saved != null && entity != null && zipIndexService.probeRemoteZipPassword(entity, saved)) {
                        updateSessionPassword(saved)
                        _state.update { it.copy(unlockedPassword = saved, error = null) }
                        return@launch
                    }
                    _state.update { it.copy(error = "Saved PassVault passphrase did not unlock previews — enter password") }
                }
                return
            }
            viewModelScope.launch(dispatchers.io) {
                val saved = backupCrypto.getVaultPassphrase()
                if (saved != null && probeZipPassword(zipPath, _state.value.entries, saved)) {
                    updateSessionPassword(saved)
                    _state.update { it.copy(unlockedPassword = saved, error = null) }
                    return@launch
                }
                _state.update { it.copy(error = "Saved PassVault passphrase did not unlock previews — enter password") }
            }
        }

        fun openImageEntryWithSiblings(
            targetEntry: ZipEntryInfo,
            siblingImages: List<ZipEntryInfo>,
            onNeedPassword: () -> Unit,
        ) {
            val zipPath = currentZipPath
            if (zipPath == null) {
                if ((currentChatId == 0L && currentMessageId == 0L) || _state.value.extractingEntry != null) return
                if (targetEntry.isEncrypted) {
                    if (cachedPassword == null && !isVaultHinted) {
                        onNeedPassword()
                        return
                    }
                    _state.update { it.copy(extractingEntry = targetEntry.name, error = null) }
                    viewModelScope.launch(dispatchers.io) {
                        try {
                            val entity = resolveCurrentZipEntity()
                            if (entity == null) {
                                _state.update { it.copy(extractingEntry = null, error = "Archive metadata unavailable") }
                                return@launch
                            }
                            val autoTryingVault = cachedPassword == null
                            val activePassword = cachedPassword ?: backupCrypto.getVaultPassphrase()
                            if (activePassword == null) {
                                _state.update { it.copy(extractingEntry = null) }
                                withContext(dispatchers.main) { onNeedPassword() }
                                return@launch
                            }
                            val outDir = File(appContext.cacheDir, "zip_extracts/swipe").apply { mkdirs() }
                            val orderedSiblings = siblingImages.ifEmpty { listOf(targetEntry) }
                            val targetIdx = orderedSiblings.indexOfFirst { it.name == targetEntry.name }
                                .takeIf { it >= 0 } ?: 0
                            val targetOutFile = surgicalCacheFile(outDir, targetEntry.name)
                            val extractResult = if (!autoTryingVault && targetOutFile.isFile && targetOutFile.length() > 0L) {
                                SurgicalExtractResult.SUCCESS
                            } else {
                                zipIndexService.extractSingleEntrySurgicalResult(
                                    entity,
                                    targetEntry.name,
                                    targetOutFile,
                                    activePassword,
                                )
                            }
                            when (extractResult) {
                                SurgicalExtractResult.SUCCESS -> {
                                    updateSessionPassword(activePassword)
                                    val extractedList = ArrayList<Pair<Int, String>>()
                                    for (i in orderedSiblings.indices) {
                                        if (i == targetIdx) {
                                            extractedList.add(i to targetOutFile.absolutePath)
                                        } else {
                                            val sibFile = surgicalCacheFile(outDir, orderedSiblings[i].name)
                                            if (sibFile.isFile && sibFile.length() > 0L) {
                                                extractedList.add(i to sibFile.absolutePath)
                                            }
                                        }
                                    }
                                    val paths = extractedList.map { it.second }
                                    val initialViewerIdx =
                                        extractedList.indexOfFirst { it.first == targetIdx }.coerceAtLeast(0)
                                    _state.update {
                                        it.copy(
                                            extractingEntry = null,
                                            unlockedPassword = cachedPassword,
                                            imageViewerData = ZipImageViewerData(
                                                paths = paths,
                                                initialIndex = initialViewerIdx,
                                            ),
                                        )
                                    }
                                }
                                SurgicalExtractResult.WRONG_PASSWORD -> {
                                    if (!autoTryingVault) {
                                        updateSessionPassword(null)
                                        _state.update {
                                            it.copy(
                                                extractingEntry = null,
                                                unlockedPassword = null,
                                                error = "Incorrect password for '${targetEntry.name.substringAfterLast('/')}'",
                                            )
                                        }
                                    } else {
                                        _state.update { it.copy(extractingEntry = null) }
                                        withContext(dispatchers.main) { onNeedPassword() }
                                    }
                                }
                                SurgicalExtractResult.PASSWORD_REQUIRED -> {
                                    _state.update { it.copy(extractingEntry = null) }
                                    withContext(dispatchers.main) { onNeedPassword() }
                                }
                                SurgicalExtractResult.UNSUPPORTED -> {
                                    _state.update {
                                        it.copy(
                                            extractingEntry = null,
                                            error = "Tap 'Download Full' to view '${targetEntry.name.substringAfterLast('/')}'",
                                        )
                                    }
                                }
                                SurgicalExtractResult.FAILED -> {
                                    _state.update {
                                        it.copy(
                                            extractingEntry = null,
                                            error = "Failed to open '${targetEntry.name.substringAfterLast('/')}'",
                                        )
                                    }
                                }
                            }
                        } catch (e: CancellationException) {
                            _state.update { it.copy(extractingEntry = null) }
                            throw e
                        } catch (t: Throwable) {
                            _state.update {
                                it.copy(extractingEntry = null, error = t.message ?: "Failed to open image")
                            }
                        }
                    }
                    return
                }
                _state.update { it.copy(extractingEntry = targetEntry.name, error = null) }
                viewModelScope.launch(dispatchers.io) {
                    try {
                        val entity = resolveCurrentZipEntity()
                        if (entity == null) {
                            _state.update { it.copy(extractingEntry = null, error = "Archive metadata unavailable") }
                            return@launch
                        }
                        val outDir = File(appContext.cacheDir, "zip_extracts/swipe").apply { mkdirs() }
                        val orderedSiblings = siblingImages.ifEmpty { listOf(targetEntry) }
                        val targetIdx = orderedSiblings.indexOfFirst { it.name == targetEntry.name }
                            .takeIf { it >= 0 } ?: 0
                        val windowStart = (targetIdx - 2).coerceAtLeast(0)
                        val windowEnd = (targetIdx + 2).coerceAtMost(orderedSiblings.lastIndex)
                        val extractedList = ArrayList<Pair<Int, String>>()
                        for (i in windowStart..windowEnd) {
                            val e = orderedSiblings[i]
                            if (e.isEncrypted) continue
                            val outFile = surgicalCacheFile(outDir, e.name)
                            val ready = (outFile.isFile && outFile.length() > 0L) ||
                                zipIndexService.extractSingleEntrySurgical(entity, e.name, outFile)
                            if (ready) {
                                extractedList.add(i to outFile.absolutePath)
                            }
                        }
                        val targetResult = extractedList.firstOrNull { it.first == targetIdx }
                        if (targetResult == null) {
                            _state.update {
                                it.copy(
                                    extractingEntry = null,
                                    error = "Tap 'Download Full' to view '${targetEntry.name.substringAfterLast('/')}'",
                                )
                            }
                            return@launch
                        }
                        val paths = extractedList.map { it.second }
                        val initialViewerIdx = extractedList.indexOfFirst { it.first == targetIdx }.coerceAtLeast(0)
                        _state.update {
                            it.copy(
                                extractingEntry = null,
                                imageViewerData = ZipImageViewerData(paths = paths, initialIndex = initialViewerIdx),
                            )
                        }
                    } catch (e: CancellationException) {
                        _state.update { it.copy(extractingEntry = null) }
                        throw e
                    } catch (t: Throwable) {
                        _state.update {
                            it.copy(extractingEntry = null, error = t.message ?: "Failed to open image")
                        }
                    }
                }
                return
            }
            if (targetEntry.isEncrypted && cachedPassword == null) {
                if (!isVaultHinted) {
                    onNeedPassword()
                    return
                }
            }
            if (_state.value.extractingEntry != null) return
            _state.update { it.copy(extractingEntry = targetEntry.name, error = null) }
            viewModelScope.launch(dispatchers.io) {
                try {
                    var activePassword = cachedPassword
                    if (targetEntry.isEncrypted && activePassword == null) {
                        val saved = backupCrypto.getVaultPassphrase()
                        if (saved != null && probeZipPassword(zipPath, _state.value.entries, saved)) {
                            activePassword = saved
                            updateSessionPassword(saved)
                        }
                        if (activePassword == null) {
                            _state.update { it.copy(extractingEntry = null) }
                            withContext(dispatchers.main) { onNeedPassword() }
                            return@launch
                        }
                    }

                    val outDir = File(appContext.cacheDir, "zip_extracts/swipe").apply { mkdirs() }
                    val orderedSiblings = siblingImages.ifEmpty { listOf(targetEntry) }
                    val targetIdx = orderedSiblings.indexOfFirst { it.name == targetEntry.name }
                        .takeIf { it >= 0 } ?: 0
                    val windowStart = (targetIdx - 8).coerceAtLeast(0)
                    val windowEnd = (targetIdx + 8).coerceAtMost(orderedSiblings.lastIndex)
                    val extractedList = ArrayList<Pair<Int, String>>()
                    for (i in windowStart..windowEnd) {
                        val e = orderedSiblings[i]
                        val pwd = if (e.isEncrypted) activePassword else null
                        val extracted = runCatching {
                            zipExtractor.extractEntry(zipPath, e.name, outDir, pwd)
                        }.getOrNull()
                        if (extracted != null) {
                            extractedList.add(i to extracted)
                        }
                    }
                    val targetResult = extractedList.firstOrNull { it.first == targetIdx }
                    if (targetResult == null) {
                        _state.update {
                            it.copy(
                                extractingEntry = null,
                                error = "Failed to extract '${targetEntry.name}'",
                            )
                        }
                        return@launch
                    }
                    val paths = extractedList.map { it.second }
                    val initialViewerIdx = extractedList.indexOfFirst { it.first == targetIdx }.coerceAtLeast(0)
                    _state.update {
                        it.copy(
                            extractingEntry = null,
                            unlockedPassword = cachedPassword,
                            imageViewerData = ZipImageViewerData(paths = paths, initialIndex = initialViewerIdx),
                        )
                    }
                } catch (e: CancellationException) {
                    _state.update { it.copy(extractingEntry = null) }
                    throw e
                } catch (t: Throwable) {
                    Log.w("ZipBrowser: openImageEntryWithSiblings failed", t)
                    _state.update {
                        it.copy(
                            extractingEntry = null,
                            error = t.message ?: "Failed to open image",
                        )
                    }
                }
            }
        }

        fun clearImageViewerData() {
            _state.update { it.copy(imageViewerData = null) }
        }

        fun clearExtractedPath() {
            _state.update { it.copy(extractedPath = null) }
        }

        override fun onCleared() {
            super.onCleared()
            try {
                File(appContext.cacheDir, "split_stage").deleteRecursively()
                File(appContext.cacheDir, "split_merged").deleteRecursively()
                File(appContext.cacheDir, "zip_extracts").deleteRecursively()
            } catch (_: Throwable) {}
        }
    }
