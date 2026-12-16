package com.tgdrive.feature.browser

import com.tgdrive.core.db.entity.FileCacheEntity
import com.tgdrive.core.download.MediaThumbnailCache
import com.tgdrive.core.security.BackupCrypto
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * Bounded, priority-aware thumbnail fetch queue for [FolderViewModel], deduplicating
 * in-flight requests and promoting currently visible items ahead of background warming.
 */
internal class FolderThumbnailQueue(
    private val mediaThumbnailCache: MediaThumbnailCache,
    private val backupCrypto: BackupCrypto,
    private val ioDispatcher: CoroutineDispatcher,
    private val workerCount: Int = 6,
) {
    private data class PendingThumbRequest(
        val entity: FileCacheEntity,
        val force: Boolean,
    )

    private val lock = Any()
    private val deque = ArrayDeque<PendingThumbRequest>()
    private val queuedKeys = HashSet<Pair<Long, Long>>()
    private val inFlightKeys = HashSet<Pair<Long, Long>>()
    private val completedKeys = HashSet<Pair<Long, Long>>()
    private val wakeSignal = Channel<Unit>(Channel.CONFLATED)

    fun start(scope: CoroutineScope) {
        repeat(workerCount) {
            scope.launch(ioDispatcher) {
                while (isActive) {
                    var hasMore = false
                    val next = synchronized(lock) {
                        deque.removeFirstOrNull()?.also { req ->
                            val k = req.entity.chatId to req.entity.messageId
                            queuedKeys.remove(k)
                            inFlightKeys.add(k)
                            hasMore = deque.isNotEmpty()
                        }
                    }
                    if (next == null) {
                        wakeSignal.receive()
                        continue
                    }
                    if (hasMore) {
                        wakeSignal.trySend(Unit)
                    }
                    val key = next.entity.chatId to next.entity.messageId
                    var resolved: String? = null
                    try {
                        resolved = fetchThumbnail(next)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Throwable) {
                    } finally {
                        synchronized(lock) {
                            inFlightKeys.remove(key)
                            if (isActive && !resolved.isNullOrBlank()) {
                                completedKeys.add(key)
                            }
                        }
                    }
                }
            }
        }
    }

    private suspend fun fetchThumbnail(req: PendingThumbRequest): String? =
        if (FolderViewModel.isEncryptedEntity(req.entity)) {
            if (backupCrypto.hasVaultPassphrase()) {
                if (req.force) {
                    mediaThumbnailCache.clearThumbnailFailure(
                        req.entity.chatId,
                        req.entity.messageId,
                    )
                }
                mediaThumbnailCache.restoreEncryptedThumbFromCloud(
                    req.entity.chatId,
                    req.entity.messageId,
                )?.takeIf { it.isNotBlank() }
                    ?: mediaThumbnailCache.ensureEncryptedThumbnail(
                        req.entity,
                        force = req.force,
                    )?.takeIf { it.isNotBlank() }
            } else {
                null
            }
        } else {
            mediaThumbnailCache.ensureThumbnail(req.entity, force = req.force)
        }

    fun requestThumbnail(
        entity: FileCacheEntity,
        force: Boolean = false,
    ) {
        val isEncrypted = FolderViewModel.isEncryptedEntity(entity)
        if (isEncrypted) {
            if (!backupCrypto.hasVaultPassphrase()) return
            if (!force) {
                val path = entity.thumbnailPath
                if (!path.isNullOrBlank() &&
                    path.endsWith(MediaThumbnailCache.ENCRYPTED_THUMB_EXT, ignoreCase = true) &&
                    mediaThumbnailCache.isValidThumbnailPath(path)
                ) {
                    return
                }
            }
        } else {
            if (!force && !mediaThumbnailCache.needsThumbnailUpgrade(entity.thumbnailPath)) return
        }
        enqueue(entity, force = force, highPriority = true)
    }

    fun enqueue(
        entity: FileCacheEntity,
        force: Boolean,
        highPriority: Boolean,
    ) {
        val key = entity.chatId to entity.messageId
        val shouldWake = synchronized(lock) {
            if (force) {
                completedKeys.remove(key)
            }
            if (key in inFlightKeys || (!force && key in completedKeys)) {
                return@synchronized false
            }
            if (key in queuedKeys) {
                if (highPriority || force) {
                    val existing = deque.firstOrNull {
                        it.entity.chatId == entity.chatId && it.entity.messageId == entity.messageId
                    }
                    if (existing != null) {
                        deque.remove(existing)
                    }
                    val mergedForce = force || existing?.force == true
                    deque.addFirst(PendingThumbRequest(entity, mergedForce))
                }
                return@synchronized true
            }
            if (highPriority) {
                deque.addFirst(PendingThumbRequest(entity, force))
                queuedKeys.add(key)
                while (deque.size > MAX_PENDING_THUMBS) {
                    val dropped = deque.removeLast()
                    queuedKeys.remove(dropped.entity.chatId to dropped.entity.messageId)
                }
                true
            } else {
                if (deque.size >= MAX_PENDING_THUMBS) {
                    return@synchronized false
                }
                deque.addLast(PendingThumbRequest(entity, force))
                queuedKeys.add(key)
                true
            }
        }
        if (shouldWake) {
            wakeSignal.trySend(Unit)
        }
    }

    fun clearPending(clearCompleted: Boolean) {
        synchronized(lock) {
            deque.clear()
            queuedKeys.clear()
            if (clearCompleted) {
                completedKeys.clear()
            }
        }
    }

    fun clearCompletedForSubfolder(
        entities: List<FileCacheEntity>,
        activeSubfolder: String,
    ) {
        val normSub = FolderSubfolderHelpers.normalizeVirtualPath(activeSubfolder)
        synchronized(lock) {
            deque.clear()
            queuedKeys.clear()
            for (entity in entities) {
                val itemPath = FolderSubfolderHelpers.normalizeVirtualPath(entity.virtualPath)
                if (normSub.isNotEmpty() && !FolderViewModel.matchesSubfolderPrefix(itemPath, normSub)) continue
                val p = entity.thumbnailPath
                val needsThumb = if (FolderViewModel.isEncryptedEntity(entity)) {
                    p.isNullOrBlank() || !p.endsWith(MediaThumbnailCache.ENCRYPTED_THUMB_EXT, ignoreCase = true)
                } else {
                    p.isNullOrBlank() || p.contains("/minithumbs/")
                }
                if (needsThumb) {
                    completedKeys.remove(entity.chatId to entity.messageId)
                }
            }
        }
    }

    fun warmForEntities(
        entities: List<FileCacheEntity>,
        activeSubfolder: String,
    ) {
        val hasPassphrase = backupCrypto.hasVaultPassphrase()
        fun needsWarmFast(entity: FileCacheEntity): Boolean {
            if (entity.isLocked) return false
            val p = entity.thumbnailPath
            if (FolderViewModel.isEncryptedEntity(entity)) {
                if (!hasPassphrase) return false
                return p.isNullOrBlank() ||
                    !p.endsWith(MediaThumbnailCache.ENCRYPTED_THUMB_EXT, ignoreCase = true)
            }
            return p.isNullOrBlank() || p.contains("/minithumbs/")
        }

        var queued = 0
        val normActive = FolderSubfolderHelpers.normalizeVirtualPath(activeSubfolder)
        if (normActive.isNotEmpty()) {
            for (entity in entities) {
                if (queued >= 24) break
                val itemPath = FolderSubfolderHelpers.normalizeVirtualPath(entity.virtualPath)
                if (!FolderViewModel.matchesSubfolderPrefix(itemPath, normActive)) continue
                if (!needsWarmFast(entity)) continue
                enqueue(entity, force = false, highPriority = false)
                queued++
            }
        }

        val perSubfolderCount = HashMap<String, Int>()
        var subfolderQueued = 0
        for (entity in entities) {
            if (!needsWarmFast(entity)) continue
            val normVpath = FolderSubfolderHelpers.normalizeVirtualPath(entity.virtualPath)
            val subKey = when {
                normActive.isEmpty() && normVpath.isNotEmpty() -> normVpath.substringBefore('/')
                normActive.isNotEmpty() && normVpath.startsWith("$normActive/") ->
                    normVpath.removePrefix("$normActive/").substringBefore('/')
                else -> ""
            }
            val isRootMatch = normActive.isEmpty() && normVpath.isEmpty()
            val shouldWarmTop = queued < 24 && isRootMatch
            val shouldWarmSubfolderCover = subKey.isNotEmpty() &&
                subfolderQueued < 16 &&
                (perSubfolderCount[subKey] ?: 0) < 2 &&
                (FolderViewModel.isEncryptedEntity(entity) || hasThumbnailableKind(entity))
            if (shouldWarmTop || shouldWarmSubfolderCover) {
                enqueue(entity, force = false, highPriority = false)
                if (shouldWarmTop) {
                    queued++
                } else {
                    subfolderQueued++
                    perSubfolderCount[subKey] = (perSubfolderCount[subKey] ?: 0) + 1
                }
            }
            if (queued >= 24 && subfolderQueued >= 16) break
        }
    }

    private fun hasThumbnailableKind(entity: FileCacheEntity): Boolean {
        val ext = entity.fileName.substringAfterLast('.', "").lowercase()
        return ext in THUMBNAILABLE_EXTS ||
            entity.mimeType?.startsWith("image/") == true ||
            entity.mimeType?.startsWith("video/") == true ||
            entity.mimeType.equals("application/pdf", ignoreCase = true)
    }
}
