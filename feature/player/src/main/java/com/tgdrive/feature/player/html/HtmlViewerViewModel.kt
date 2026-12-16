package com.tgdrive.feature.player.html

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.tgdrive.core.common.DispatchersProvider
import com.tgdrive.core.common.Log
import com.tgdrive.core.db.dao.FileCacheDao
import com.tgdrive.core.db.dao.TrashEntryDao
import com.tgdrive.core.download.DownloadManager
import com.tgdrive.core.download.OfflinePinStore
import com.tgdrive.core.download.index.SurgicalExtractResult
import com.tgdrive.core.download.index.ZipIndexService
import com.tgdrive.core.download.index.ZipSessionPasswordStore
import com.tgdrive.core.download.sync.CloudSyncManager
import com.tgdrive.core.security.BackupCrypto
import com.tgdrive.core.telegram.TelegramClient
import com.tgdrive.core.telegram.TelegramConnectionState
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import net.lingala.zip4j.ZipFile
import java.io.File
import java.net.URI
import javax.inject.Inject

sealed interface HtmlSourceViewTarget {
    data class ChannelFile(
        val chatId: Long,
        val messageId: Long,
    ) : HtmlSourceViewTarget

    data class LocalFile(
        val localPath: String,
        val title: String,
    ) : HtmlSourceViewTarget
}

data class HtmlViewerUiState(
    val loading: Boolean = true,
    val title: String = "",
    val entryUrl: String? = null,
    val error: String? = null,
    val needsZipPassword: Boolean = false,
    val hasSavedPassphrase: Boolean = false,
    val isSecureContent: Boolean = false,
    val allowExternalNetwork: Boolean = false,
    val javaScriptEnabled: Boolean = true,
    val desktopMode: Boolean = false,
    val blockedExternalCount: Int = 0,
    val missingAssetCount: Int = 0,
    val missingAssets: List<String> = emptyList(),
    val zipPasswordError: String? = null,
    val reloadGeneration: Int = 0,
)

@HiltViewModel
class HtmlViewerViewModel @Inject constructor(
    private val telegramClient: TelegramClient,
    private val fileCacheDao: FileCacheDao,
    private val trashEntryDao: TrashEntryDao,
    private val cloudSyncManager: CloudSyncManager,
    private val downloadManager: DownloadManager,
    private val offlinePinStore: OfflinePinStore,
    private val zipIndexService: ZipIndexService,
    private val zipSessionPasswordStore: ZipSessionPasswordStore,
    private val backupCrypto: BackupCrypto,
    private val dispatchers: DispatchersProvider,
    @ApplicationContext private val appContext: Context,
) : ViewModel() {

    private val fetchScope = CoroutineScope(SupervisorJob() + dispatchers.io)
    private val resolver = HtmlResourceResolver(
        telegramClient = telegramClient,
        fileCacheDao = fileCacheDao,
        trashEntryDao = trashEntryDao,
        cloudSyncManager = cloudSyncManager,
        downloadManager = downloadManager,
        offlinePinStore = offlinePinStore,
        zipIndexService = zipIndexService,
        backupCrypto = backupCrypto,
        cacheRootDir = appContext.cacheDir,
        ioContext = fetchScope.coroutineContext,
    )

    private val _state = MutableStateFlow(
        HtmlViewerUiState(hasSavedPassphrase = backupCrypto.hasVaultPassphrase()),
    )
    val state: StateFlow<HtmlViewerUiState> = _state.asStateFlow()

    val connectionState: StateFlow<TelegramConnectionState> = telegramClient.connectionState

    @Volatile private var activeSource: HtmlSource? = null
    private var pendingZipArgs: QuadrupleZipArgs? = null
    private var boundKey: String? = null

    private data class QuadrupleZipArgs(
        val chatId: Long,
        val zipMessageId: Long,
        val entryPath: String,
        val localZipPath: String?,
    )

    fun loadChannelHtml(chatId: Long, messageId: Long) {
        val key = "chat:$chatId:$messageId"
        if (boundKey == key && activeSource != null) return
        boundKey = key
        pendingZipArgs = null
        viewModelScope.launch(dispatchers.io) {
            _state.update {
                it.copy(
                    loading = true,
                    error = null,
                    needsZipPassword = false,
                    zipPasswordError = null,
                    blockedExternalCount = 0,
                    missingAssetCount = 0,
                    missingAssets = emptyList(),
                )
            }
            val site = try {
                resolver.prepareChannelSite(chatId, messageId)
            } catch (e: CancellationException) {
                throw e
            } catch (t: Throwable) {
                Log.w("HtmlViewerVM: prepareChannelSite failed", t)
                null
            }
            if (site == null) {
                _state.update {
                    it.copy(loading = false, error = "HTML file metadata is not available")
                }
                return@launch
            }
            activeSource = site
            _state.update {
                it.copy(
                    loading = false,
                    title = site.entryTitle,
                    entryUrl = HtmlResourceResolver.buildEntryUrl(site),
                    isSecureContent = site.isEncryptedOrLocked,
                    error = null,
                )
            }
        }
    }

    fun loadZipHtml(
        chatId: Long,
        zipMessageId: Long,
        entryPath: String,
        localZipPath: String?,
    ) {
        val key = "zip:$chatId:$zipMessageId:$entryPath:${localZipPath.orEmpty()}"
        if (boundKey == key && activeSource != null) return
        boundKey = key
        pendingZipArgs = QuadrupleZipArgs(chatId, zipMessageId, entryPath, localZipPath)
        val initialPassword = zipSessionPasswordStore.get(chatId, zipMessageId)
        openZipWithPassword(
            chatId = chatId,
            zipMessageId = zipMessageId,
            entryPath = entryPath,
            localZipPath = localZipPath,
            password = initialPassword,
            trySavedVaultIfNeeded = true,
        )
    }

    fun loadLocalHtml(localPath: String, title: String?) {
        val key = "local:$localPath"
        if (boundKey == key && activeSource != null) return
        boundKey = key
        pendingZipArgs = null
        val file = File(localPath)
        if (!file.isFile) {
            _state.update { it.copy(loading = false, error = "Local HTML file not found") }
            return
        }
        val cleanTitle = title?.takeIf { it.isNotBlank() } ?: file.name
        val source = HtmlSource.LocalSingleFile(
            file = file,
            displayName = cleanTitle,
            isSecureContent = localPath.contains("/decrypted/"),
        )
        activeSource = source
        _state.update {
            it.copy(
                loading = false,
                title = cleanTitle,
                entryUrl = HtmlResourceResolver.buildEntryUrl(source),
                isSecureContent = source.isSecureContent,
                error = null,
                needsZipPassword = false,
                blockedExternalCount = 0,
                missingAssetCount = 0,
                missingAssets = emptyList(),
            )
        }
    }

    fun submitZipPassword(password: String) {
        val args = pendingZipArgs ?: return
        val clean = password.ifBlank { return }
        openZipWithPassword(
            chatId = args.chatId,
            zipMessageId = args.zipMessageId,
            entryPath = args.entryPath,
            localZipPath = args.localZipPath,
            password = clean,
            trySavedVaultIfNeeded = false,
        )
    }

    fun unlockZipWithSavedPassphrase() {
        val args = pendingZipArgs ?: return
        val saved = backupCrypto.getVaultPassphrase()
        if (saved == null) {
            _state.update { it.copy(zipPasswordError = "No saved PassVault passphrase found") }
            return
        }
        openZipWithPassword(
            chatId = args.chatId,
            zipMessageId = args.zipMessageId,
            entryPath = args.entryPath,
            localZipPath = args.localZipPath,
            password = saved,
            trySavedVaultIfNeeded = false,
        )
    }

    private fun openZipWithPassword(
        chatId: Long,
        zipMessageId: Long,
        entryPath: String,
        localZipPath: String?,
        password: String?,
        trySavedVaultIfNeeded: Boolean,
    ) {
        viewModelScope.launch(dispatchers.io) {
            _state.update {
                it.copy(
                    loading = true,
                    error = null,
                    zipPasswordError = null,
                    missingAssetCount = 0,
                    missingAssets = emptyList(),
                    hasSavedPassphrase = backupCrypto.hasVaultPassphrase(),
                )
            }
            var chosenPassword = password
            val preSite = resolver.prepareZipSite(chatId, zipMessageId, entryPath, localZipPath, chosenPassword)
            if (preSite == null) {
                _state.update { it.copy(loading = false, error = "HTML entry not found inside ZIP") }
                return@launch
            }
            if (preSite.isEncrypted) {
                var verified = chosenPassword != null && verifyZipPassword(preSite, chosenPassword)
                if (!verified && trySavedVaultIfNeeded) {
                    val saved = backupCrypto.getVaultPassphrase()
                    if (saved != null && verifyZipPassword(preSite, saved)) {
                        chosenPassword = saved
                        verified = true
                    }
                }
                if (!verified) {
                    _state.update {
                        it.copy(
                            loading = false,
                            title = preSite.entryTitle,
                            isSecureContent = true,
                            needsZipPassword = true,
                            zipPasswordError = if (password != null && !trySavedVaultIfNeeded) {
                                "Incorrect password for ZIP"
                            } else {
                                null
                            },
                        )
                    }
                    return@launch
                }
                if (!chosenPassword.isNullOrBlank()) {
                    zipSessionPasswordStore.put(preSite.chatId, preSite.zipMessageId, chosenPassword)
                }
            }
            val finalSite = preSite.copy(password = chosenPassword)
            activeSource = finalSite
            _state.update {
                it.copy(
                    loading = false,
                    title = finalSite.entryTitle,
                    entryUrl = HtmlResourceResolver.buildEntryUrl(finalSite),
                    isSecureContent = finalSite.isEncrypted,
                    needsZipPassword = false,
                    zipPasswordError = null,
                    blockedExternalCount = 0,
                    missingAssetCount = 0,
                    missingAssets = emptyList(),
                )
            }
        }
    }

    private suspend fun verifyZipPassword(site: HtmlSource.ZipSite, password: String): Boolean {
        val localZip = site.localZipPath?.let(::File)?.takeIf { it.isFile }
        if (localZip != null) {
            return runCatching {
                ZipFile(localZip, password.toCharArray()).use { zip ->
                    val resolved = site.entriesByExactPath[site.entryPath] ?: site.entryPath
                    val header = zip.getFileHeader(resolved) ?: return@use false
                    zip.getInputStream(header).use { input ->
                        input.read(ByteArray(32))
                    }
                    true
                }
            }.getOrDefault(false)
        }
        val entity = site.zipEntity ?: return false
        val outTmp = File(appContext.cacheDir, "html_probe_${System.nanoTime()}.tmp")
        return try {
            val resolved = site.entriesByExactPath[site.entryPath] ?: site.entryPath
            zipIndexService.extractSingleEntrySurgicalResult(
                zipFile = entity,
                entryPath = resolved,
                outputFile = outTmp,
                password = password,
            ) == SurgicalExtractResult.SUCCESS
        } finally {
            runCatching { outTmp.delete() }
        }
    }

    fun toggleExternalNetwork() {
        _state.update {
            it.copy(
                allowExternalNetwork = !it.allowExternalNetwork,
                blockedExternalCount = 0,
                missingAssetCount = 0,
                missingAssets = emptyList(),
                reloadGeneration = it.reloadGeneration + 1,
            )
        }
    }

    fun toggleJavaScript() {
        _state.update {
            it.copy(
                javaScriptEnabled = !it.javaScriptEnabled,
                reloadGeneration = it.reloadGeneration + 1,
            )
        }
    }

    fun toggleDesktopMode() {
        _state.update {
            it.copy(
                desktopMode = !it.desktopMode,
                reloadGeneration = it.reloadGeneration + 1,
            )
        }
    }

    fun triggerReload() {
        _state.update {
            it.copy(
                blockedExternalCount = 0,
                missingAssetCount = 0,
                missingAssets = emptyList(),
                reloadGeneration = it.reloadGeneration + 1,
            )
        }
    }

    suspend fun prepareShareableHtmlFile(): File? {
        val source = activeSource ?: return null
        return withContext(dispatchers.io) {
            resolver.prepareShareableFile(source)
        }
    }

    fun interceptRequestBlocking(url: String, rangeHeader: String?): ResolvedHtmlResource? {
        val parsed = runCatching { URI(url) }.getOrNull() ?: return null
        val scheme = parsed.scheme.orEmpty().lowercase()
        if (scheme == "data" || scheme == "blob" || scheme == "about") {
            return null
        }
        if (!parsed.host.equals(HtmlResourceResolver.VIRTUAL_HOST, ignoreCase = true)) {
            if (_state.value.allowExternalNetwork) {
                return null
            }
            _state.update { it.copy(blockedExternalCount = it.blockedExternalCount + 1) }
            return HtmlResourceResolver.errorResponse(403, "External network blocked")
        }
        val source = activeSource ?: return HtmlResourceResolver.errorResponse(503, "Source not ready")
        val resolved = runBlocking(fetchScope.coroutineContext) {
            withTimeoutOrNull(30_000L) {
                resolver.resolveRequest(source, url, rangeHeader)
            }
        } ?: HtmlResourceResolver.errorResponse(504, "Timeout loading Telegram asset")

        if (resolved.statusCode == 404 && !url.endsWith("/favicon.ico", ignoreCase = true)) {
            val relPath = parsed.path?.trimStart('/')?.ifBlank { url } ?: url
            _state.update { cur ->
                val nextList = if (relPath in cur.missingAssets || cur.missingAssets.size >= MAX_MISSING_ASSETS) {
                    cur.missingAssets
                } else {
                    cur.missingAssets + relPath
                }
                cur.copy(
                    missingAssetCount = cur.missingAssetCount + 1,
                    missingAssets = nextList,
                )
            }
        }
        return resolved
    }

    private companion object {
        const val MAX_MISSING_ASSETS = 100
    }

    suspend fun resolveSourceTarget(): HtmlSourceViewTarget? =
        when (val source = activeSource) {
            is HtmlSource.ChannelSite -> {
                val entry = source.filesByExactPath[source.entryPath]
                val encrypted = entry != null &&
                    (BackupCrypto.isEncryptedFileName(entry.fileName) || entry.isEncryptedVault)
                if (encrypted) {
                    val decrypted = withContext(dispatchers.io) {
                        resolver.ensureDecryptedChannelEntry(source)
                    } ?: return null
                    HtmlSourceViewTarget.LocalFile(decrypted.absolutePath, source.entryTitle)
                } else {
                    HtmlSourceViewTarget.ChannelFile(source.chatId, source.entryMessageId)
                }
            }
            is HtmlSource.LocalSingleFile -> {
                val path = if (source.isSecureContent) {
                    withContext(dispatchers.io) {
                        resolver.copyToSessionTemp(source.file, source.displayName)?.absolutePath
                    } ?: source.file.absolutePath
                } else {
                    source.file.absolutePath
                }
                HtmlSourceViewTarget.LocalFile(path, source.displayName)
            }
            is HtmlSource.ZipSite -> {
                val extracted = withContext(dispatchers.io) {
                    resolver.ensureZipEntryExtracted(source, source.entryPath)
                } ?: return null
                HtmlSourceViewTarget.LocalFile(extracted.absolutePath, source.entryTitle)
            }
            null -> null
        }

    override fun onCleared() {
        super.onCleared()
        fetchScope.cancel()
        resolver.clearSessionCache()
    }
}
