package com.tgdrive.feature.autobackup

import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import androidx.documentfile.provider.DocumentFile
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.withContext
import com.tgdrive.core.common.DispatchersProvider
import com.tgdrive.core.common.FileBucket
import com.tgdrive.core.common.Log
import com.tgdrive.core.common.classifyFile
import com.tgdrive.core.datastore.AppPreferences
import com.tgdrive.core.datastore.AppPreferencesData
import com.tgdrive.core.datastore.BackupMediaFilter
import com.tgdrive.core.datastore.BackupQuality
import com.tgdrive.core.datastore.BackupSchedule
import com.tgdrive.core.datastore.BackupUploadOrder
import com.tgdrive.core.db.dao.FolderDao
import com.tgdrive.core.db.dao.SyncLogDao
import com.tgdrive.core.db.dao.SyncedFileDao
import com.tgdrive.core.db.entity.FolderEntity
import com.tgdrive.core.db.entity.SyncLogEntity
import com.tgdrive.core.download.MediaThumbnailCache
import com.tgdrive.core.download.PassVaultCloudVerifier
import com.tgdrive.core.security.BackupCrypto
import com.tgdrive.feature.autobackup.diff.DiffEngine
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import javax.inject.Inject

data class FolderBackupSummary(
    val syncedCount: Int = 0,
    val syncedBytes: Long = 0L,
    val lastSyncedMs: Long = 0L,
    val pendingCount: Int? = null,
    val pendingBytes: Long? = null,
    val permissionLost: Boolean = false,
)

data class AutoBackupUiState(
    val prefs: AppPreferencesData = AppPreferencesData(),
    val folders: List<FolderEntity> = emptyList(),
    val history: List<SyncLogEntity> = emptyList(),
    val historyLoaded: Boolean = false,
    val folderStats: Map<String, FolderBackupSummary> = emptyMap(),
    val folderDisplayNames: Map<String, String> = emptyMap(),
    val scanningPending: Boolean = false,
    val hasVaultPassphrase: Boolean = false,
)

@HiltViewModel
class AutoBackupViewModel @Inject constructor(
    private val preferences: AppPreferences,
    private val folderDao: FolderDao,
    private val syncLogDao: SyncLogDao,
    private val syncedFileDao: SyncedFileDao,
    private val folderScanner: FolderScanner,
    private val diffEngine: DiffEngine,
    private val scheduler: BackupScheduler,
    private val registry: ActiveBackupRegistry,
    private val backupCrypto: BackupCrypto,
    private val mediaThumbnailCache: MediaThumbnailCache,
    private val passVaultCloudVerifier: PassVaultCloudVerifier,
    private val dispatchers: DispatchersProvider,
    @ApplicationContext private val ctx: Context,
) : ViewModel() {

    private data class PendingPreview(
        val pendingCount: Int,
        val pendingBytes: Long,
        val permissionLost: Boolean = false,
    )

    enum class PassVaultSaveOutcome { SAVED, CLOUD_MISMATCH, FAILED }

    private val _pendingPreviews = MutableStateFlow<Map<String, PendingPreview>>(emptyMap())
    private val _scanningPending = MutableStateFlow(false)
    private val _hasVaultPassphrase = MutableStateFlow(backupCrypto.hasVaultPassphrase())
    private val resolvedFolderNames = ConcurrentHashMap<String, String>()

    @OptIn(FlowPreview::class)
    val state: StateFlow<AutoBackupUiState> = combine(
        preferences.data,
        folderDao.observeAll(),
        syncLogDao.observeRecent(),
        syncedFileDao.observeStatsProjection().debounce(300L),
        combine(_pendingPreviews, _scanningPending, _hasVaultPassphrase) { previews, scanning, hasPass ->
            Triple(previews, scanning, hasPass)
        },
    ) { prefs, folders, history, syncedFiles, (previews, scanning, hasPass) ->
        val stats = buildFolderSummaries(prefs.backupFolderUris, syncedFiles, previews)
        val displayNames = prefs.backupFolderUris.associateWith { uriStr ->
            resolveFolderDisplayName(uriStr)
        }
        AutoBackupUiState(
            prefs = prefs,
            folders = folders,
            history = history,
            historyLoaded = true,
            folderStats = stats,
            folderDisplayNames = displayNames,
            scanningPending = scanning,
            hasVaultPassphrase = hasPass,
        )
    }.flowOn(dispatchers.io)
        .catch { t -> Log.w("AutoBackupViewModel: state flow error", t) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), AutoBackupUiState())

    private fun resolveFolderDisplayName(uriStr: String): String {
        resolvedFolderNames[uriStr]?.let { return it }
        val resolved = runCatching {
            DocumentFile.fromTreeUri(ctx, Uri.parse(uriStr))?.name
        }.getOrNull()
            ?.takeIf { it.isNotBlank() }
        val display = resolved
            ?: Uri.decode(uriStr).substringAfterLast(':').substringAfterLast('/').ifBlank { uriStr }
        if (resolved != null) {
            resolvedFolderNames[uriStr] = display
        }
        return display
    }

    /** Live progress of the active backup job (or null if idle). Survives navigation. */
    val activeJob: StateFlow<BackupJobState?> = registry.active

    private fun buildFolderSummaries(
        folderUris: Set<String>,
        syncedFiles: List<SyncedFileDao.SyncedFileStatRow>,
        previews: Map<String, PendingPreview>,
    ): Map<String, FolderBackupSummary> {
        if (folderUris.isEmpty()) return emptyMap()
        val treeTokens = folderUris.associateWith { uriStr ->
            val encodedTreeId = runCatching {
                Uri.encode(DocumentsContract.getTreeDocumentId(Uri.parse(uriStr)))
            }.getOrNull()
            uriStr to encodedTreeId
        }
        val counts = HashMap<String, Int>(folderUris.size)
        val bytes = HashMap<String, Long>(folderUris.size)
        val latest = HashMap<String, Long>(folderUris.size)

        for (entry in syncedFiles) {
            val matchedUri = treeTokens.entries.firstOrNull { (treeUri, tokenPair) ->
                val encodedId = tokenPair.second
                entry.localPath.startsWith(treeUri) ||
                    (encodedId != null && entry.localPath.contains("/tree/$encodedId/"))
            }?.key ?: continue
            counts[matchedUri] = (counts[matchedUri] ?: 0) + 1
            bytes[matchedUri] = (bytes[matchedUri] ?: 0L) + entry.size.coerceAtLeast(0L)
            val prev = latest[matchedUri] ?: 0L
            if (entry.syncedAt > prev) latest[matchedUri] = entry.syncedAt
        }

        return folderUris.associateWith { uri ->
            val preview = previews[uri]
            FolderBackupSummary(
                syncedCount = counts[uri] ?: 0,
                syncedBytes = bytes[uri] ?: 0L,
                lastSyncedMs = latest[uri] ?: 0L,
                pendingCount = preview?.pendingCount,
                pendingBytes = preview?.pendingBytes,
                permissionLost = preview?.permissionLost ?: false,
            )
        }
    }

    fun scanPendingPreview() {
        if (_scanningPending.value) return
        viewModelScope.launch(dispatchers.io) {
            _scanningPending.value = true
            try {
                val prefs = preferences.data.first()
                val excludePatterns = ExcludePatternMatcher.parse(prefs.backupExcludePatterns)
                val updated = LinkedHashMap<String, PendingPreview>()
                for (uri in prefs.backupFolderUris) {
                    val scanRes = folderScanner.scanDetailed(uri, excludePatterns)
                    if (scanRes.permissionLost) {
                        updated[uri] = PendingPreview(0, 0L, permissionLost = true)
                        continue
                    }
                    val filtered = scanRes.files.filter { file ->
                        if (prefs.backupOnlyNewAfterMs > 0L && file.lastModified > 0L && file.lastModified < prefs.backupOnlyNewAfterMs) {
                            return@filter false
                        }
                        if (prefs.backupMaxFileSizeMb > 0 && file.size > prefs.backupMaxFileSizeMb.toLong() * 1024L * 1024L) {
                            return@filter false
                        }
                        val bucket = classifyFile(file.mimeType, file.name)
                        when (prefs.backupMediaFilter) {
                            BackupMediaFilter.ALL_FILES -> true
                            BackupMediaFilter.PHOTOS_AND_VIDEOS -> bucket == FileBucket.IMAGES || bucket == FileBucket.VIDEOS
                            BackupMediaFilter.PHOTOS_ONLY -> bucket == FileBucket.IMAGES
                        }
                    }
                    val targetId = prefs.targetFolderFor(uri).takeIf { it > 0L } ?: -1L
                    val already = syncedFileDao.forFolder(targetId)
                    val diff = diffEngine.compute(filtered, already, strict = false)
                    updated[uri] = PendingPreview(
                        pendingCount = diff.toUpload.size,
                        pendingBytes = diff.toUpload.sumOf { it.size.coerceAtLeast(0L) },
                        permissionLost = false,
                    )
                }
                _pendingPreviews.value = updated
            } catch (e: CancellationException) {
                throw e
            } catch (t: Throwable) {
                Log.w("AutoBackup: scanPendingPreview failed", t)
            } finally {
                _scanningPending.value = false
            }
        }
    }

    private fun launchSafe(tag: String, block: suspend () -> Unit) {
        viewModelScope.launch(dispatchers.io) {
            try {
                block()
            } catch (e: CancellationException) {
                throw e
            } catch (t: Throwable) {
                Log.w("AutoBackup: $tag failed", t)
            }
        }
    }

    fun toggleEnabled(enabled: Boolean) = launchSafe("toggleEnabled") {
        preferences.update {
            if (enabled) it.copy(backupEnabled = true)
            else it.copy(backupEnabled = false, backupPaused = false)
        }
        scheduler.rescheduleIfEnabled()
    }

    fun setPaused(paused: Boolean) = launchSafe("setPaused") {
        preferences.update { it.copy(backupPaused = paused) }
        scheduler.rescheduleIfEnabled()
    }

    fun addFolderUri(uri: String) = launchSafe("addFolderUri") {
        preferences.update { it.copy(backupFolderUris = it.backupFolderUris + uri) }
        scheduler.rescheduleIfEnabled()
    }

    fun removeFolderUri(uri: String) = launchSafe("removeFolderUri") {
        preferences.update {
            it.withFolderTarget(uri, null).copy(
                backupFolderUris = it.backupFolderUris - uri,
                backupEncryptedFolderUris = it.backupEncryptedFolderUris - uri,
            )
        }
        _pendingPreviews.update { it - uri }
        scheduler.rescheduleIfEnabled()
    }

    fun toggleFolderEncrypted(uri: String) = launchSafe("toggleFolderEncrypted") {
        preferences.update { cur ->
            val next = if (uri in cur.backupEncryptedFolderUris) {
                cur.backupEncryptedFolderUris - uri
            } else {
                cur.backupEncryptedFolderUris + uri
            }
            cur.copy(backupEncryptedFolderUris = next)
        }
    }

    fun setFolderTarget(folderUri: String, targetFolderId: Long?) = launchSafe("setFolderTarget") {
        preferences.update { it.withFolderTarget(folderUri, targetFolderId) }
    }

    fun setTargetFolder(folderId: Long) = launchSafe("setTargetFolder") {
        preferences.update { it.copy(backupTargetFolderId = folderId) }
    }

    fun setSchedule(schedule: BackupSchedule) = launchSafe("setSchedule") {
        preferences.update { it.copy(backupSchedule = schedule) }
        scheduler.rescheduleIfEnabled()
    }

    fun setScheduleTime(hour: Int, minute: Int) = launchSafe("setScheduleTime") {
        preferences.update {
            it.copy(
                backupScheduleHour = hour.coerceIn(0, 23),
                backupScheduleMinute = minute.coerceIn(0, 59),
            )
        }
        scheduler.rescheduleIfEnabled()
    }

    fun setWifiOnly(v: Boolean) = launchSafe("setWifiOnly") {
        preferences.update { it.copy(backupWifiOnly = v) }
        scheduler.rescheduleIfEnabled()
    }

    fun setCellularDailyLimitMb(limitMb: Int) = launchSafe("setCellularDailyLimitMb") {
        preferences.update { it.copy(backupCellularDailyLimitMb = limitMb.coerceAtLeast(0)) }
    }

    fun setSkipVideosOnCellular(v: Boolean) = launchSafe("setSkipVideosOnCellular") {
        preferences.update { it.copy(backupSkipVideosOnCellular = v) }
    }

    fun setChargingOnly(v: Boolean) = launchSafe("setChargingOnly") {
        preferences.update { it.copy(backupChargingOnly = v) }
        scheduler.rescheduleIfEnabled()
    }

    fun setMinBatteryPercent(percent: Int) = launchSafe("setMinBatteryPercent") {
        preferences.update { it.copy(backupMinBatteryPercent = percent.coerceIn(5, 80)) }
    }

    fun setUploadOrder(order: BackupUploadOrder) = launchSafe("setUploadOrder") {
        preferences.update { it.copy(backupUploadOrder = order) }
    }

    fun setMediaFilter(filter: BackupMediaFilter) = launchSafe("setMediaFilter") {
        preferences.update { it.copy(backupMediaFilter = filter) }
    }

    fun setQuality(quality: BackupQuality) = launchSafe("setQuality") {
        preferences.update { it.copy(backupQuality = quality) }
    }

    fun setOnlyNewAfterNow(enabled: Boolean) = launchSafe("setOnlyNewAfterNow") {
        preferences.update {
            it.copy(backupOnlyNewAfterMs = if (enabled) System.currentTimeMillis() else 0L)
        }
    }

    fun setMaxFileSizeMb(maxMb: Int) = launchSafe("setMaxFileSizeMb") {
        preferences.update { it.copy(backupMaxFileSizeMb = maxMb.coerceAtLeast(0)) }
    }

    fun setAutoOrganizeByDate(v: Boolean) = launchSafe("setAutoOrganizeByDate") {
        preferences.update { it.copy(backupAutoOrganizeByDate = v) }
    }

    fun setStrict(v: Boolean) = launchSafe("setStrict") {
        preferences.update { it.copy(backupStrictMode = v) }
    }

    fun setDeleteAfter(v: Boolean) = launchSafe("setDeleteAfter") {
        preferences.update { it.copy(backupDeleteAfterUpload = v) }
    }

    fun setZipFolders(v: Boolean) = launchSafe("setZipFolders") {
        preferences.update { it.copy(backupZipFolders = v) }
    }

    fun setZipIncremental(v: Boolean) = launchSafe("setZipIncremental") {
        preferences.update { it.copy(backupZipIncremental = v) }
    }

    fun setExcludePatterns(v: String) = launchSafe("setExcludePatterns") {
        preferences.update { it.copy(backupExcludePatterns = v) }
    }

    fun setEncryptAll(enabled: Boolean) = launchSafe("setEncryptAll") {
        preferences.update { it.copy(backupEncryptAll = enabled) }
    }

    suspend fun saveVaultPassphrase(
        passphrase: String,
        forceReplace: Boolean = false,
    ): PassVaultSaveOutcome = withContext(dispatchers.io) {
        try {
            val saved = com.tgdrive.core.download.PassVaultPassphraseHelper.saveVerifiedPassphrase(
                passphrase = passphrase,
                forceReplace = forceReplace,
                backupCrypto = backupCrypto,
                passVaultCloudVerifier = passVaultCloudVerifier,
                mediaThumbnailCache = mediaThumbnailCache,
            )
            when (saved.outcome) {
                com.tgdrive.core.download.PassVaultPassphraseHelper.VerifiedSaveOutcome.INVALID_LENGTH ->
                    PassVaultSaveOutcome.FAILED
                com.tgdrive.core.download.PassVaultPassphraseHelper.VerifiedSaveOutcome.CLOUD_MISMATCH ->
                    PassVaultSaveOutcome.CLOUD_MISMATCH
                com.tgdrive.core.download.PassVaultPassphraseHelper.VerifiedSaveOutcome.SAVED -> {
                    _hasVaultPassphrase.value = backupCrypto.hasVaultPassphrase()
                    PassVaultSaveOutcome.SAVED
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (t: Throwable) {
            Log.w("AutoBackup: saveVaultPassphrase failed", t)
            PassVaultSaveOutcome.FAILED
        }
    }

    fun runNow(): Boolean {
        return scheduler.runNow(manual = true) != null
    }

    fun retryFailed(paths: List<String>, sourceJobId: String? = null): Boolean {
        return scheduler.retryFailed(paths, sourceJobId = sourceJobId) != null
    }

    fun cancelActive() {
        scheduler.cancelActive(force = false)
    }

    fun dismissTerminal() {
        registry.finish()
    }

    fun recoverStaleRunningLogs() = launchSafe("recoverStaleRunningLogs") {
        val n = syncLogDao.markRunningAsCancelled(System.currentTimeMillis())
        if (n > 0) Log.i("AutoBackup: recovered $n stale RUNNING sync_log row(s)")
    }
}
