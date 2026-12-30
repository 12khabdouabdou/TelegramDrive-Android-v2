package com.tgdrive.feature.browser

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.tgdrive.core.common.DispatchersProvider
import com.tgdrive.core.common.Log
import com.tgdrive.core.common.classifyFile
import com.tgdrive.core.db.dao.FileCacheDao
import com.tgdrive.core.db.dao.TrashEntryDao
import com.tgdrive.core.db.entity.FileCacheEntity
import com.tgdrive.core.db.entity.TrashEntryEntity
import com.tgdrive.core.download.sync.CloudSyncManager
import com.tgdrive.core.security.BackupCrypto
import com.tgdrive.core.telegram.ChunkedFileManifest
import com.tgdrive.core.telegram.TelegramClient
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import javax.inject.Inject

enum class TrashSort {
    DATE_DESC,
    NAME_ASC,
    SIZE_DESC,
}

data class TrashUiState(
    val items: List<TrashEntryEntity> = emptyList(),
    val query: String = "",
    val sort: TrashSort = TrashSort.DATE_DESC,
    val selectedKeys: Set<Pair<Long, Long>> = emptySet(),
    val virtualPaths: Map<Pair<Long, Long>, String> = emptyMap(),
    val busy: Boolean = false,
    val error: String? = null,
)

@HiltViewModel
class TrashViewModel @Inject constructor(
    private val trashEntryDao: TrashEntryDao,
    private val fileCacheDao: FileCacheDao,
    private val telegramClient: TelegramClient,
    private val cloudSyncManager: CloudSyncManager,
    private val dispatchers: DispatchersProvider,
) : ViewModel() {

    private val _query = MutableStateFlow("")
    private val _sort = MutableStateFlow(TrashSort.DATE_DESC)
    private val _selected = MutableStateFlow<Set<Pair<Long, Long>>>(emptySet())
    private val _busy = MutableStateFlow(false)
    private val _error = MutableStateFlow<String?>(null)

    private data class TrashControls(
        val query: String,
        val sort: TrashSort,
        val selected: Set<Pair<Long, Long>>,
        val busy: Boolean,
        val error: String?,
    )

    val state: StateFlow<TrashUiState> = combine(
        combine(trashEntryDao.observeAll(), cloudSyncManager.cloudMetaVersion) { items, _ -> items },
        combine(_query, _sort, _selected, _busy, _error) { q, s, sel, busy, err ->
            TrashControls(q, s, sel, busy, err)
        },
    ) { rawItems, ctrl ->
        val paths = HashMap<Pair<Long, Long>, String>(rawItems.size)
        for (item in rawItems) {
            val vp = runCatching {
                cloudSyncManager.getCloudVirtualPath(item.chatId, item.messageId)
            }.getOrNull().orEmpty()
            if (vp.isNotBlank()) {
                paths[item.chatId to item.messageId] = vp
            }
        }
        val q = ctrl.query.trim().lowercase()
        val filtered = rawItems.filter { entry ->
            if (q.isEmpty()) true
            else {
                val vp = paths[entry.chatId to entry.messageId].orEmpty().lowercase()
                entry.fileName.lowercase().contains(q) || vp.contains(q)
            }
        }
        val sorted = when (ctrl.sort) {
            TrashSort.DATE_DESC -> filtered.sortedByDescending { it.deletedAt }
            TrashSort.NAME_ASC -> filtered.sortedBy { it.fileName.lowercase() }
            TrashSort.SIZE_DESC -> filtered.sortedByDescending { it.fileSize }
        }
        val validKeys = sorted.mapTo(HashSet()) { it.chatId to it.messageId }
        TrashUiState(
            items = sorted,
            query = ctrl.query,
            sort = ctrl.sort,
            selectedKeys = ctrl.selected.intersect(validKeys),
            virtualPaths = paths,
            busy = ctrl.busy,
            error = ctrl.error,
        )
    }.flowOn(dispatchers.default)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), TrashUiState())

    fun setQuery(query: String) {
        _query.value = query
    }

    fun setSort(sort: TrashSort) {
        _sort.value = sort
    }

    fun toggleSelect(chatId: Long, messageId: Long) {
        val key = chatId to messageId
        _selected.update { if (key in it) it - key else it + key }
    }

    fun selectAll() {
        _selected.value = state.value.items.mapTo(HashSet()) { it.chatId to it.messageId }
    }

    fun clearSelection() {
        _selected.value = emptySet()
    }

    fun restoreSelected() {
        val keys = _selected.value.toSet()
        if (keys.isEmpty()) return
        val targets = state.value.items.filter { (it.chatId to it.messageId) in keys }
        if (targets.isEmpty()) return
        viewModelScope.launch(dispatchers.io) {
            _busy.value = true
            try {
                val entities = targets.map { entry ->
                    val restoredVpath = runCatching {
                        cloudSyncManager.getCloudVirtualPath(entry.chatId, entry.messageId)
                    }.getOrNull().orEmpty()
                    val restoredManifest = runCatching {
                        cloudSyncManager.getCloudChunkManifest(entry.chatId, entry.messageId)
                    }.getOrNull()
                    FileCacheEntity(
                        messageId = entry.messageId,
                        chatId = entry.chatId,
                        fileName = entry.fileName,
                        fileSize = entry.fileSize,
                        mimeType = entry.mimeType,
                        bucket = classifyFile(entry.mimeType, entry.fileName).name,
                        thumbnailPath = entry.thumbnailPath,
                        remoteId = entry.remoteId,
                        date = entry.originalDate,
                        isStarred = entry.isStarred,
                        virtualPath = restoredVpath,
                        isEncryptedVault = BackupCrypto.isEncryptedFileName(entry.fileName),
                        chunkManifestJson = restoredManifest?.first,
                        cryptoVersion = restoredManifest?.second ?: 0,
                    )
                }
                fileCacheDao.upsertAll(entities)
                for (entry in targets) {
                    trashEntryDao.deleteById(entry.chatId, entry.messageId)
                    cloudSyncManager.noteTrashRemoved(entry.chatId, entry.messageId)
                }
                _selected.value = emptySet()
                _error.value = null
            } catch (e: CancellationException) {
                throw e
            } catch (t: Throwable) {
                Log.w("TrashViewModel: restoreSelected failed", t)
                _error.value = t.message ?: "Restore failed"
            } finally {
                withContext(NonCancellable) { _busy.value = false }
            }
        }
    }

    fun restoreAll() {
        viewModelScope.launch(dispatchers.io) {
            _busy.value = true
            try {
                val all = trashEntryDao.getAll()
                if (all.isEmpty()) {
                    _selected.value = emptySet()
                    _error.value = null
                    return@launch
                }
                val entities = all.map { entry ->
                    val restoredVpath = runCatching {
                        cloudSyncManager.getCloudVirtualPath(entry.chatId, entry.messageId)
                    }.getOrNull().orEmpty()
                    val restoredManifest = runCatching {
                        cloudSyncManager.getCloudChunkManifest(entry.chatId, entry.messageId)
                    }.getOrNull()
                    FileCacheEntity(
                        messageId = entry.messageId,
                        chatId = entry.chatId,
                        fileName = entry.fileName,
                        fileSize = entry.fileSize,
                        mimeType = entry.mimeType,
                        bucket = classifyFile(entry.mimeType, entry.fileName).name,
                        thumbnailPath = entry.thumbnailPath,
                        remoteId = entry.remoteId,
                        date = entry.originalDate,
                        isStarred = entry.isStarred,
                        virtualPath = restoredVpath,
                        isEncryptedVault = BackupCrypto.isEncryptedFileName(entry.fileName),
                        chunkManifestJson = restoredManifest?.first,
                        cryptoVersion = restoredManifest?.second ?: 0,
                    )
                }
                fileCacheDao.upsertAll(entities)
                for (entry in all) {
                    trashEntryDao.deleteById(entry.chatId, entry.messageId)
                    cloudSyncManager.noteTrashRemoved(entry.chatId, entry.messageId)
                }
                _selected.value = emptySet()
                _error.value = null
            } catch (e: CancellationException) {
                throw e
            } catch (t: Throwable) {
                Log.w("TrashViewModel: restoreAll failed", t)
                _error.value = t.message ?: "Restore failed"
            } finally {
                withContext(NonCancellable) { _busy.value = false }
            }
        }
    }

    fun deleteSelectedForever() {
        val keys = _selected.value.toSet()
        if (keys.isEmpty()) return
        val targets = state.value.items.filter { (it.chatId to it.messageId) in keys }
        if (targets.isEmpty()) return
        viewModelScope.launch(dispatchers.io) {
            _busy.value = true
            try {
                val deletedByChat = HashMap<Long, MutableList<Long>>()
                for (entry in targets) {
                    val partIds = cloudSyncManager.getCloudChunkManifest(entry.chatId, entry.messageId)
                        ?.first
                        ?.let { ChunkedFileManifest.fromJson(it)?.parts?.map { p -> p.messageId } }
                        .orEmpty()
                    val allIds = (listOf(entry.messageId) + partIds).distinct()
                    try {
                        if (allIds.size == 1) {
                            telegramClient.deleteMessage(entry.chatId, entry.messageId)
                        } else {
                            for (chunk in allIds.chunked(100)) {
                                telegramClient.deleteMessages(entry.chatId, chunk)
                            }
                        }
                    } catch (e: CancellationException) {
                        throw e
                    } catch (t: Throwable) {
                        Log.w("TrashViewModel: remote delete failed for msgId=${entry.messageId}", t)
                    }
                    trashEntryDao.deleteById(entry.chatId, entry.messageId)
                    cloudSyncManager.noteTrashRemoved(entry.chatId, entry.messageId)
                    deletedByChat.getOrPut(entry.chatId) { mutableListOf() }.addAll(allIds)
                }
                deletedByChat.forEach { (cid, ids) ->
                    runCatching { cloudSyncManager.onFilesDeleted(cid, ids.distinct(), permanent = true) }
                }
                _selected.value = emptySet()
                _error.value = null
            } catch (e: CancellationException) {
                throw e
            } catch (t: Throwable) {
                Log.w("TrashViewModel: deleteSelectedForever failed", t)
                _error.value = t.message ?: "Delete failed"
            } finally {
                withContext(NonCancellable) { _busy.value = false }
            }
        }
    }

    fun daysRemaining(entry: TrashEntryEntity): Int {
        val remainingMs = (entry.deletedAt + CloudSyncManager.TRASH_RETENTION_MS) - System.currentTimeMillis()
        return (remainingMs.coerceAtLeast(0L) / DAY_MS).toInt().coerceIn(0, 30)
    }

    fun restore(entry: TrashEntryEntity) {
        viewModelScope.launch(dispatchers.io) {
            _busy.value = true
            try {
                val restoredVpath = runCatching {
                    cloudSyncManager.getCloudVirtualPath(entry.chatId, entry.messageId)
                }.getOrNull().orEmpty()
                val restoredManifest = runCatching {
                    cloudSyncManager.getCloudChunkManifest(entry.chatId, entry.messageId)
                }.getOrNull()
                fileCacheDao.upsertAll(
                    listOf(
                        FileCacheEntity(
                            messageId = entry.messageId,
                            chatId = entry.chatId,
                            fileName = entry.fileName,
                            fileSize = entry.fileSize,
                            mimeType = entry.mimeType,
                            bucket = classifyFile(entry.mimeType, entry.fileName).name,
                            thumbnailPath = entry.thumbnailPath,
                            remoteId = entry.remoteId,
                            date = entry.originalDate,
                            isStarred = entry.isStarred,
                            virtualPath = restoredVpath,
                            isEncryptedVault = BackupCrypto.isEncryptedFileName(entry.fileName),
                            chunkManifestJson = restoredManifest?.first,
                            cryptoVersion = restoredManifest?.second ?: 0,
                        ),
                    ),
                )
                trashEntryDao.deleteById(entry.chatId, entry.messageId)
                cloudSyncManager.noteTrashRemoved(entry.chatId, entry.messageId)
                _error.value = null
            } catch (e: CancellationException) {
                throw e
            } catch (t: Throwable) {
                Log.w("TrashViewModel: restore failed", t)
                _error.value = t.message ?: "Restore failed"
            } finally {
                withContext(NonCancellable) { _busy.value = false }
            }
        }
    }

    fun deleteForever(entry: TrashEntryEntity) {
        viewModelScope.launch(dispatchers.io) {
            _busy.value = true
            try {
                val partIds = cloudSyncManager.getCloudChunkManifest(entry.chatId, entry.messageId)
                    ?.first
                    ?.let { ChunkedFileManifest.fromJson(it)?.parts?.map { p -> p.messageId } }
                    .orEmpty()
                val allIds = (listOf(entry.messageId) + partIds).distinct()
                try {
                    if (allIds.size == 1) {
                        telegramClient.deleteMessage(entry.chatId, entry.messageId)
                    } else {
                        for (chunk in allIds.chunked(100)) {
                            telegramClient.deleteMessages(entry.chatId, chunk)
                        }
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (t: Throwable) {
                    // Message may already be deleted on server; still remove local trash record.
                    Log.w("TrashViewModel: remote delete failed for msgId=${entry.messageId}", t)
                }
                trashEntryDao.deleteById(entry.chatId, entry.messageId)
                cloudSyncManager.noteTrashRemoved(entry.chatId, entry.messageId)
                runCatching { cloudSyncManager.onFilesDeleted(entry.chatId, allIds, permanent = true) }
                _error.value = null
            } catch (e: CancellationException) {
                throw e
            } catch (t: Throwable) {
                Log.w("TrashViewModel: deleteForever failed", t)
                _error.value = t.message ?: "Delete failed"
            } finally {
                withContext(NonCancellable) { _busy.value = false }
            }
        }
    }

    fun emptyTrash() {
        viewModelScope.launch(dispatchers.io) {
            _busy.value = true
            try {
                val all = trashEntryDao.getAll()
                val deletedIdsByChat = HashMap<Long, MutableList<Long>>()
                for (entry in all) {
                    val partIds = cloudSyncManager.getCloudChunkManifest(entry.chatId, entry.messageId)
                        ?.first
                        ?.let { ChunkedFileManifest.fromJson(it)?.parts?.map { p -> p.messageId } }
                        .orEmpty()
                    val allIds = (listOf(entry.messageId) + partIds).distinct()
                    deletedIdsByChat.getOrPut(entry.chatId) { mutableListOf() }.addAll(allIds)
                    try {
                        if (allIds.size == 1) {
                            telegramClient.deleteMessage(entry.chatId, entry.messageId)
                        } else {
                            for (chunk in allIds.chunked(100)) {
                                telegramClient.deleteMessages(entry.chatId, chunk)
                            }
                        }
                    } catch (e: CancellationException) {
                        throw e
                    } catch (t: Throwable) {
                        Log.w("TrashViewModel: remote delete failed during emptyTrash", t)
                    }
                    trashEntryDao.deleteById(entry.chatId, entry.messageId)
                    cloudSyncManager.noteTrashRemoved(entry.chatId, entry.messageId)
                }
                deletedIdsByChat.forEach { (cid, ids) ->
                    runCatching { cloudSyncManager.onFilesDeleted(cid, ids.distinct(), permanent = true) }
                }
                _error.value = null
            } catch (e: CancellationException) {
                throw e
            } catch (t: Throwable) {
                Log.w("TrashViewModel: emptyTrash failed", t)
                _error.value = t.message ?: "Failed to empty trash"
            } finally {
                withContext(NonCancellable) { _busy.value = false }
            }
        }
    }

    fun clearError() {
        _error.value = null
    }

    companion object {
        private const val DAY_MS = 24L * 60L * 60L * 1000L
    }
}
