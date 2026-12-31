package com.tgdrive.core.download.sync

import java.util.concurrent.ConcurrentHashMap

/**
 * In-memory last-write-wins (LWW) mutation timestamp and record tables extracted
 * from [CloudSyncManager], with bounded size trimming and reset support.
 */
internal class CloudSyncLwwState {
    val localStarTimestamps = ConcurrentHashMap<Pair<Long, Long>, CloudSyncCodec.CloudStarRecord>()
    val localRenameTimestamps = ConcurrentHashMap<Pair<Long, Long>, CloudSyncCodec.CloudRenameRecord>()
    val localColorTimestamps = ConcurrentHashMap<Long, CloudSyncCodec.CloudFolderColorRecord>()
    val localPinnedFolderTimestamps = ConcurrentHashMap<Long, CloudSyncCodec.CloudFolderFlagRecord>()
    val localLockedFolderTimestamps = ConcurrentHashMap<Long, CloudSyncCodec.CloudFolderFlagRecord>()
    val localCustomVirtualFolders =
        ConcurrentHashMap<Pair<Long, String>, CloudSyncCodec.CloudCustomFolderRecord>()
    val localTrashTombstones = ConcurrentHashMap<Pair<Long, Long>, Long>()
    val localPlaybackTimestamps =
        ConcurrentHashMap<Pair<Long, Long>, CloudSyncCodec.CloudPlaybackPositionRecord>()
    val localVirtualPathTimestamps =
        ConcurrentHashMap<Pair<Long, Long>, CloudSyncCodec.CloudVirtualPathRecord>()
    val localLockTimestamps =
        ConcurrentHashMap<Pair<Long, Long>, CloudSyncCodec.CloudLockRecord>()
    val localNoteTimestamps =
        ConcurrentHashMap<Pair<Long, Long>, CloudSyncCodec.CloudNoteRecord>()
    val localAlbumTimestamps =
        ConcurrentHashMap<String, CloudSyncCodec.CloudAlbumRecord>()
    val localAlbumItemTimestamps =
        ConcurrentHashMap<Triple<String, Long, Long>, CloudSyncCodec.CloudAlbumItemRecord>()
    val localAiTimestamps =
        ConcurrentHashMap<Pair<Long, Long>, CloudSyncCodec.CloudAiIndexRecord>()
    val localVaultAiTimestamps =
        ConcurrentHashMap<Pair<Long, Long>, CloudSyncCodec.CloudAiIndexRecord>()
    val localEncryptedThumbTimestamps =
        ConcurrentHashMap<Pair<Long, Long>, CloudSyncCodec.CloudEncryptedThumbRecord>()
    val localContentHashTimestamps =
        ConcurrentHashMap<Pair<Long, Long>, CloudSyncCodec.CloudContentHashRecord>()
    val localVaultContentHashTimestamps =
        ConcurrentHashMap<Pair<Long, Long>, CloudSyncCodec.CloudContentHashRecord>()
    val localChunkManifests =
        ConcurrentHashMap<Pair<Long, Long>, CloudSyncCodec.CloudChunkManifestRecord>()

    fun pruneLwwCaches() {
        trimMapByTimestamp(localStarTimestamps) { it.updatedAtMs }
        trimMapByTimestamp(localRenameTimestamps) { it.updatedAtMs }
        trimMapByTimestamp(localColorTimestamps) { it.updatedAtMs }
        trimMapByTimestamp(localPinnedFolderTimestamps) { it.updatedAtMs }
        trimMapByTimestamp(localLockedFolderTimestamps) { it.updatedAtMs }
        trimMapByTimestamp(localCustomVirtualFolders) { it.updatedAtMs }
        trimMapByTimestamp(localTrashTombstones) { it }
        trimMapByTimestamp(localPlaybackTimestamps) { it.updatedAtMs }
        trimMapByTimestamp(localVirtualPathTimestamps) { it.updatedAtMs }
        trimMapByTimestamp(localLockTimestamps) { it.updatedAtMs }
        trimMapByTimestamp(localNoteTimestamps) { it.updatedAtMs }
        trimMapByTimestamp(localAlbumTimestamps) { it.updatedAtMs }
        trimMapByTimestamp(localAlbumItemTimestamps) { it.addedAt }
        trimMapByTimestamp(localAiTimestamps) { it.updatedAtMs }
        trimMapByTimestamp(localVaultAiTimestamps) { it.updatedAtMs }
        trimMapByTimestamp(localEncryptedThumbTimestamps) { it.updatedAtMs }
        trimMapByTimestamp(localContentHashTimestamps) { it.updatedAtMs }
        trimMapByTimestamp(localVaultContentHashTimestamps) { it.updatedAtMs }
        trimMapByTimestamp(localChunkManifests) { it.updatedAtMs }
    }

    fun clearAll() {
        localStarTimestamps.clear()
        localRenameTimestamps.clear()
        localColorTimestamps.clear()
        localPinnedFolderTimestamps.clear()
        localLockedFolderTimestamps.clear()
        localCustomVirtualFolders.clear()
        localTrashTombstones.clear()
        localPlaybackTimestamps.clear()
        localVirtualPathTimestamps.clear()
        localLockTimestamps.clear()
        localNoteTimestamps.clear()
        localAlbumTimestamps.clear()
        localAlbumItemTimestamps.clear()
        localAiTimestamps.clear()
        localVaultAiTimestamps.clear()
        localEncryptedThumbTimestamps.clear()
        localContentHashTimestamps.clear()
        localVaultContentHashTimestamps.clear()
        localChunkManifests.clear()
    }

    companion object {
        const val MAX_LWW_ENTRIES = 10_000

        fun <K : Any, V : Any> trimMapByTimestamp(
            map: ConcurrentHashMap<K, V>,
            maxSize: Int = MAX_LWW_ENTRIES,
            timestampOf: (V) -> Long,
        ) {
            val excess = map.size - maxSize
            if (excess <= 0) return
            val oldest = map.entries
                .asSequence()
                .map { it.key to timestampOf(it.value) }
                .sortedBy { it.second }
                .take(excess)
                .toList()
            for ((key, _) in oldest) {
                map.remove(key)
            }
        }
    }
}
