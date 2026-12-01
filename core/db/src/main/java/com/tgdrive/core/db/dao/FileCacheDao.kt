package com.tgdrive.core.db.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import com.tgdrive.core.common.classifyFile
import com.tgdrive.core.db.entity.FileCacheEntity
import kotlinx.coroutines.flow.Flow

@Dao
interface FileCacheDao {

    @Query("SELECT * FROM file_cache WHERE chat_id = :chatId ORDER BY date DESC LIMIT :limit OFFSET :offset")
    fun observeForChat(chatId: Long, limit: Int, offset: Int): Flow<List<FileCacheEntity>>

    @Query("SELECT * FROM file_cache WHERE chat_id = :chatId ORDER BY date DESC")
    suspend fun forChat(chatId: Long): List<FileCacheEntity>

    @Query("SELECT * FROM file_cache WHERE chat_id = :chatId AND message_id = :messageId LIMIT 1")
    suspend fun getById(chatId: Long, messageId: Long): FileCacheEntity?

    @Query("SELECT COUNT(*) FROM file_cache WHERE chat_id = :chatId")
    suspend fun countForChat(chatId: Long): Int

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertIgnore(entry: FileCacheEntity): Long

    @Query("""
        UPDATE file_cache
        SET file_size = :fileSize,
            mime_type = COALESCE(:mimeType, mime_type),
            thumbnail_path = CASE
                WHEN :thumbnailPath IS NOT NULL
                    AND (:thumbnailPath NOT LIKE '%/minithumbs/%'
                        OR thumbnail_path IS NULL
                        OR thumbnail_path = ''
                        OR thumbnail_path LIKE '%/minithumbs/%')
                THEN :thumbnailPath
                ELSE thumbnail_path
            END,
            remote_id = CASE WHEN :remoteId != '' THEN :remoteId ELSE remote_id END,
            date = :date,
            bucket = CASE WHEN :bucket != '' THEN :bucket ELSE bucket END,
            virtual_path = CASE
                WHEN virtual_path = '' AND :virtualPath != '' THEN :virtualPath
                ELSE virtual_path
            END,
            content_sha256 = CASE
                WHEN (content_sha256 IS NULL OR content_sha256 = '') AND :contentSha256 IS NOT NULL AND :contentSha256 != '' THEN :contentSha256
                ELSE content_sha256
            END,
            original_size = CASE
                WHEN original_size <= 0 AND :originalSize > 0 THEN :originalSize
                ELSE original_size
            END
        WHERE message_id = :messageId AND chat_id = :chatId
    """)
    suspend fun updateRemoteMetadata(
        chatId: Long,
        messageId: Long,
        fileSize: Long,
        mimeType: String?,
        thumbnailPath: String?,
        remoteId: String,
        date: Long,
        bucket: String,
        virtualPath: String = "",
        contentSha256: String? = null,
        originalSize: Long = 0L,
    )

    /**
     * Upsert remote file entries WITHOUT wiping local-only fields
     * (`is_starred`, `last_accessed`, local `file_name` renames, or an already
     * populated `thumbnail_path`). Compatible with SQLite 3.19 (API 26+).
     */
    @Transaction
    suspend fun upsertAll(entries: List<FileCacheEntity>) {
        for (rawEntry in entries) {
            val resolvedBucket = rawEntry.bucket.ifBlank {
                classifyFile(rawEntry.mimeType, rawEntry.fileName).name
            }
            val normalizedDate = if (rawEntry.date in 1L..9_999_999_999L) {
                rawEntry.date * 1000L
            } else {
                rawEntry.date
            }
            val entry = if (rawEntry.bucket == resolvedBucket && rawEntry.date == normalizedDate) {
                rawEntry
            } else {
                rawEntry.copy(bucket = resolvedBucket, date = normalizedDate)
            }
            val rowId = insertIgnore(entry)
            if (rowId == -1L) {
                updateRemoteMetadata(
                    chatId = entry.chatId,
                    messageId = entry.messageId,
                    fileSize = entry.fileSize,
                    mimeType = entry.mimeType,
                    thumbnailPath = entry.thumbnailPath,
                    remoteId = entry.remoteId,
                    date = entry.date,
                    bucket = resolvedBucket,
                    virtualPath = entry.virtualPath,
                    contentSha256 = entry.contentSha256,
                    originalSize = entry.originalSize,
                )
            }
        }
    }

    @Query("DELETE FROM file_cache WHERE message_id = :messageId AND chat_id = :chatId")
    suspend fun deleteById(chatId: Long, messageId: Long)

    @Query("DELETE FROM file_cache WHERE chat_id = :chatId AND message_id IN (:messageIds)")
    suspend fun deleteByIdsRaw(chatId: Long, messageIds: List<Long>)

    @Transaction
    suspend fun deleteByIds(chatId: Long, messageIds: List<Long>) {
        messageIds.chunked(500).forEach { batch ->
            deleteByIdsRaw(chatId, batch)
        }
    }

    @Query("DELETE FROM file_cache WHERE chat_id = :chatId")
    suspend fun deleteForChat(chatId: Long)

    @Query("DELETE FROM file_cache")
    suspend fun clear()

    @Query("SELECT * FROM file_cache WHERE is_starred = 1 AND is_locked = 0 ORDER BY date DESC LIMIT 100")
    suspend fun getStarred(): List<FileCacheEntity>

    @Query("SELECT * FROM file_cache WHERE last_accessed > 0 AND is_locked = 0 ORDER BY last_accessed DESC LIMIT 100")
    suspend fun getRecent(): List<FileCacheEntity>

    @Query("UPDATE file_cache SET is_starred = :starred WHERE message_id = :messageId AND chat_id = :chatId")
    suspend fun setStarred(chatId: Long, messageId: Long, starred: Boolean)

    @Query("UPDATE file_cache SET is_pinned_offline = :pinned WHERE message_id = :messageId AND chat_id = :chatId")
    suspend fun setPinnedOffline(chatId: Long, messageId: Long, pinned: Boolean)

    @Query("SELECT * FROM file_cache WHERE is_pinned_offline = 1 ORDER BY date DESC")
    suspend fun getPinnedOffline(): List<FileCacheEntity>

    @Query("UPDATE file_cache SET last_accessed = :timestamp WHERE message_id = :messageId AND chat_id = :chatId")
    suspend fun updateLastAccessed(chatId: Long, messageId: Long, timestamp: Long)

    @Query("SELECT * FROM file_cache WHERE chat_id = :chatId AND file_name = :fileName AND file_size = :fileSize LIMIT 1")
    suspend fun findDuplicate(chatId: Long, fileName: String, fileSize: Long): FileCacheEntity?

    @Query("SELECT * FROM file_cache WHERE chat_id != :currentChatId AND file_name = :fileName AND file_size = :fileSize LIMIT 1")
    suspend fun findDuplicateInOtherChats(currentChatId: Long, fileName: String, fileSize: Long): FileCacheEntity?

    @Query("SELECT * FROM file_cache WHERE file_name = :fileName AND file_size = :fileSize")
    suspend fun findAllDuplicates(fileName: String, fileSize: Long): List<FileCacheEntity>

    @Query("SELECT DISTINCT chat_id FROM file_cache")
    suspend fun getAllChatIds(): List<Long>

    @Query("SELECT * FROM file_cache ORDER BY date DESC")
    suspend fun getAll(): List<FileCacheEntity>

    @Query(
        """
        SELECT * FROM file_cache
        WHERE is_locked = 0
          AND is_encrypted_vault = 0
          AND lower(file_name) NOT LIKE '%.tgenc'
          AND (
              bucket IN ('IMAGES', 'VIDEOS')
              OR (
                  bucket = ''
                  AND (
                      mime_type LIKE 'image/%'
                      OR mime_type LIKE 'video/%'
                      OR lower(file_name) LIKE '%.jpg'
                      OR lower(file_name) LIKE '%.jpeg'
                      OR lower(file_name) LIKE '%.png'
                      OR lower(file_name) LIKE '%.webp'
                      OR lower(file_name) LIKE '%.gif'
                      OR lower(file_name) LIKE '%.heic'
                      OR lower(file_name) LIKE '%.heif'
                      OR lower(file_name) LIKE '%.avif'
                      OR lower(file_name) LIKE '%.bmp'
                      OR lower(file_name) LIKE '%.mp4'
                      OR lower(file_name) LIKE '%.mkv'
                      OR lower(file_name) LIKE '%.mov'
                      OR lower(file_name) LIKE '%.webm'
                      OR lower(file_name) LIKE '%.avi'
                      OR lower(file_name) LIKE '%.3gp'
                  )
              )
          )
        ORDER BY date DESC
        """,
    )
    fun observeMediaItems(): Flow<List<FileCacheEntity>>

    @Query(
        """
        SELECT * FROM file_cache
        WHERE is_locked = 0
          AND is_encrypted_vault = 0
          AND lower(file_name) NOT LIKE '%.tgenc'
          AND (
              bucket IN ('IMAGES', 'VIDEOS')
              OR (
                  bucket = ''
                  AND (
                      mime_type LIKE 'image/%'
                      OR mime_type LIKE 'video/%'
                      OR lower(file_name) LIKE '%.jpg'
                      OR lower(file_name) LIKE '%.jpeg'
                      OR lower(file_name) LIKE '%.png'
                      OR lower(file_name) LIKE '%.webp'
                      OR lower(file_name) LIKE '%.gif'
                      OR lower(file_name) LIKE '%.heic'
                      OR lower(file_name) LIKE '%.heif'
                      OR lower(file_name) LIKE '%.avif'
                      OR lower(file_name) LIKE '%.bmp'
                      OR lower(file_name) LIKE '%.mp4'
                      OR lower(file_name) LIKE '%.mkv'
                      OR lower(file_name) LIKE '%.mov'
                      OR lower(file_name) LIKE '%.webm'
                      OR lower(file_name) LIKE '%.avi'
                      OR lower(file_name) LIKE '%.3gp'
                  )
              )
          )
        ORDER BY date DESC
        """,
    )
    suspend fun getUnlockedMediaItems(): List<FileCacheEntity>

    @Query(
        """
        SELECT fc.* FROM file_cache fc
        INNER JOIN album_items ai
          ON ai.chat_id = fc.chat_id AND ai.message_id = fc.message_id
        WHERE ai.album_id = :albumId
          AND fc.is_locked = 0
          AND fc.is_encrypted_vault = 0
        ORDER BY fc.date DESC
        """,
    )
    fun observeMediaItemsForAlbum(albumId: String): Flow<List<FileCacheEntity>>

    @Query(
        """
        SELECT fc.* FROM file_cache fc
        INNER JOIN album_items ai
          ON ai.chat_id = fc.chat_id AND ai.message_id = fc.message_id
        WHERE ai.album_id = :albumId
          AND fc.is_locked = 0
          AND fc.is_encrypted_vault = 0
        ORDER BY fc.date DESC
        """,
    )
    suspend fun getMediaItemsForAlbum(albumId: String): List<FileCacheEntity>

    @Query(
        """
        SELECT * FROM file_cache
        WHERE is_locked = 0
          AND is_encrypted_vault = 0
          AND exif_lat IS NOT NULL
          AND exif_lng IS NOT NULL
        ORDER BY date DESC
        """,
    )
    fun observeGeotaggedMedia(): Flow<List<FileCacheEntity>>

    @Query("SELECT * FROM file_cache WHERE lower(file_name) LIKE '%.zip' ORDER BY date DESC")
    suspend fun getAllZips(): List<FileCacheEntity>

    /**
     * Per-chat aggregate used by the Storage Analytics dashboard.
     * Returns one row per chat that has at least one cached file.
     *
     * NOTE: This is a read-only aggregate query — no schema change is
     * needed and the existing v3 schema covers it. Room validates the
     * SQL at compile time.
     */
    @Query("""
        SELECT chat_id AS chatId,
               COUNT(*) AS fileCount,
               COALESCE(SUM(file_size), 0) AS totalBytes,
               COALESCE(MAX(date), 0) AS lastActivityMs
        FROM file_cache
        GROUP BY chat_id
        ORDER BY totalBytes DESC
    """)
    suspend fun perChatAggregates(): List<ChatAggregateRow>

    /** Aggregate row produced by [perChatAggregates]. */
    data class ChatAggregateRow(
        val chatId: Long,
        val fileCount: Int,
        val totalBytes: Long,
        val lastActivityMs: Long,
    )

    /** Grand total across every cached file in every chat. */
    @Query("""
        SELECT COUNT(*) AS fileCount,
               COALESCE(SUM(file_size), 0) AS totalBytes
        FROM file_cache
    """)
    suspend fun grandTotal(): GrandTotalRow

    /** Result of [grandTotal]. Always non-null because COUNT/SUM over an
     *  empty table still returns one row. */
    data class GrandTotalRow(val fileCount: Int, val totalBytes: Long)

    /**
     * Groups files by (file_name, file_size) and returns the groups with
     * more than one entry. Used by Storage Analytics to compute the
     * "potential dedup savings" — the bytes that would be freed if every
     * duplicate beyond the first were deleted.
     *
     * Returns one row per duplicate group, ordered by wasted bytes
     * (descending) so the biggest offenders surface first.
     */
    @Query("""
        SELECT file_name AS fileName,
               file_size AS fileSize,
               COUNT(*) AS copies,
               COUNT(*) - 1 AS wastedCopies,
               (COUNT(*) - 1) * file_size AS wastedBytes
        FROM file_cache
        GROUP BY file_name, file_size
        HAVING COUNT(*) > 1
        ORDER BY wastedBytes DESC
    """)
    suspend fun duplicateAggregates(): List<DuplicateAggregateRow>

    /** Row produced by [duplicateAggregates]. */
    data class DuplicateAggregateRow(
        val fileName: String,
        val fileSize: Long,
        val copies: Int,
        val wastedCopies: Int,
        val wastedBytes: Long,
    )

    data class BucketAggregateRow(
        val bucket: String,
        val fileCount: Int,
        val totalBytes: Long,
    )

    data class ChatBucketCountRow(
        val chatId: Long,
        val bucket: String,
        val fileCount: Int,
    )

    @Query("SELECT bucket AS bucket, COUNT(*) AS fileCount, COALESCE(SUM(file_size), 0) AS totalBytes FROM file_cache GROUP BY bucket")
    suspend fun bucketAggregates(): List<BucketAggregateRow>

    @Query("SELECT chat_id AS chatId, bucket AS bucket, COUNT(*) AS fileCount FROM file_cache GROUP BY chat_id, bucket")
    suspend fun chatBucketCounts(): List<ChatBucketCountRow>

    @Query("SELECT COUNT(*) FROM file_cache WHERE is_starred = 1")
    suspend fun starredCount(): Int

    @Query(
        """
        SELECT file_cache.* FROM file_cache
        JOIN file_cache_fts ON file_cache.rowid = file_cache_fts.docid
        WHERE file_cache_fts MATCH :ftsQuery
          AND file_cache.is_locked = 0
        ORDER BY file_cache.date DESC
        LIMIT :limit
        """,
    )
    suspend fun searchFts(ftsQuery: String, limit: Int = 500): List<FileCacheEntity>

    @Query("UPDATE file_cache SET message_id = :newId WHERE message_id = :oldId AND chat_id = :chatId")
    suspend fun updateMessageId(chatId: Long, oldId: Long, newId: Long)

    @Query("UPDATE file_cache SET file_name = :newName, is_renamed = 1 WHERE message_id = :messageId AND chat_id = :chatId")
    suspend fun updateFileName(chatId: Long, messageId: Long, newName: String)

    @Query("SELECT * FROM file_cache WHERE is_renamed = 1")
    suspend fun getRenamedFiles(): List<FileCacheEntity>

    @Query("UPDATE file_cache SET thumbnail_path = :thumbnailPath WHERE message_id = :messageId AND chat_id = :chatId")
    suspend fun updateThumbnailPath(chatId: Long, messageId: Long, thumbnailPath: String?)

    data class ThumbnailPathUpdate(
        val chatId: Long,
        val messageId: Long,
        val thumbnailPath: String,
    )

    @Transaction
    suspend fun updateThumbnailPaths(updates: List<ThumbnailPathUpdate>) {
        for (u in updates) {
            updateThumbnailPath(u.chatId, u.messageId, u.thumbnailPath)
        }
    }

    @Query("DELETE FROM file_cache WHERE message_id = :newId AND chat_id = :chatId")
    suspend fun deleteByMessageId(chatId: Long, newId: Long): Int

    @Transaction
    suspend fun updateMessageIdTx(chatId: Long, oldId: Long, newId: Long) {
        deleteByMessageId(chatId, newId)
        updateMessageId(chatId, oldId, newId)
    }

    @Query("UPDATE file_cache SET playback_position_ms = :positionMs WHERE chat_id = :chatId AND message_id = :messageId")
    suspend fun updatePlaybackPosition(chatId: Long, messageId: Long, positionMs: Long)

    data class PlaybackPositionUpdate(
        val chatId: Long,
        val messageId: Long,
        val positionMs: Long,
    )

    @Transaction
    suspend fun updatePlaybackPositions(updates: List<PlaybackPositionUpdate>) {
        for (u in updates) {
            updatePlaybackPosition(u.chatId, u.messageId, u.positionMs)
        }
    }

    @Query("UPDATE file_cache SET virtual_path = :virtualPath WHERE chat_id = :chatId AND message_id = :messageId")
    suspend fun updateVirtualPath(chatId: Long, messageId: Long, virtualPath: String)

    data class VirtualPathUpdate(
        val chatId: Long,
        val messageId: Long,
        val virtualPath: String,
    )

    @Transaction
    suspend fun updateVirtualPaths(updates: List<VirtualPathUpdate>) {
        for (u in updates) {
            updateVirtualPath(u.chatId, u.messageId, u.virtualPath)
        }
    }

    @Query("UPDATE file_cache SET is_locked = :locked WHERE chat_id = :chatId AND message_id = :messageId")
    suspend fun setLocked(chatId: Long, messageId: Long, locked: Boolean)

    data class LockUpdate(
        val chatId: Long,
        val messageId: Long,
        val locked: Boolean,
    )

    @Transaction
    suspend fun setLockedBatch(updates: List<LockUpdate>) {
        for (u in updates) {
            setLocked(u.chatId, u.messageId, u.locked)
        }
    }

    @Query("UPDATE file_cache SET is_encrypted_vault = :encrypted WHERE chat_id = :chatId AND message_id = :messageId")
    suspend fun setEncryptedVault(chatId: Long, messageId: Long, encrypted: Boolean)

    @Query("UPDATE file_cache SET user_note = :note WHERE chat_id = :chatId AND message_id = :messageId")
    suspend fun updateUserNote(chatId: Long, messageId: Long, note: String?)

    data class UserNoteUpdate(
        val chatId: Long,
        val messageId: Long,
        val note: String?,
    )

    @Transaction
    suspend fun updateUserNotes(updates: List<UserNoteUpdate>) {
        for (u in updates) {
            updateUserNote(u.chatId, u.messageId, u.note)
        }
    }

    @Query("UPDATE file_cache SET ocr_text = :ocrText, ai_tags = :aiTags WHERE chat_id = :chatId AND message_id = :messageId")
    suspend fun updateAiIndex(chatId: Long, messageId: Long, ocrText: String?, aiTags: String?)

    @Query("UPDATE file_cache SET exif_lat = :lat, exif_lng = :lng WHERE chat_id = :chatId AND message_id = :messageId")
    suspend fun updateExifLocation(chatId: Long, messageId: Long, lat: Double?, lng: Double?)

    @Query("SELECT * FROM file_cache WHERE chat_id = :chatId AND content_sha256 IN (:hashes) LIMIT 1")
    suspend fun findByChatAndContentHashes(chatId: Long, hashes: List<String>): FileCacheEntity?

    @Query(
        """
        UPDATE file_cache
        SET content_sha256 = :contentSha256,
            original_size = CASE WHEN :originalSize > 0 THEN :originalSize ELSE original_size END
        WHERE chat_id = :chatId AND message_id = :messageId
        """,
    )
    suspend fun updateContentHash(
        chatId: Long,
        messageId: Long,
        contentSha256: String,
        originalSize: Long,
    )

    data class ContentHashUpdate(
        val chatId: Long,
        val messageId: Long,
        val contentSha256: String,
        val originalSize: Long,
    )

    @Transaction
    suspend fun updateContentHashes(updates: List<ContentHashUpdate>) {
        for (u in updates) {
            updateContentHash(u.chatId, u.messageId, u.contentSha256, u.originalSize)
        }
    }

    @Query("SELECT * FROM file_cache WHERE is_locked = 0 ORDER BY date DESC")
    fun observeAllUnlocked(): Flow<List<FileCacheEntity>>

    @Query("SELECT * FROM file_cache WHERE is_locked = 1 ORDER BY date DESC")
    fun observeLockedFiles(): Flow<List<FileCacheEntity>>

    @Query("SELECT * FROM file_cache WHERE is_locked = 0 ORDER BY date DESC")
    suspend fun getAllUnlocked(): List<FileCacheEntity>

    @Query(
        """
        SELECT fc.* FROM file_cache fc
        WHERE fc.is_locked = 0
          AND fc.chat_id != :excludedChatId
          AND NOT EXISTS (
              SELECT 1 FROM trash_entries t
              WHERE t.chat_id = fc.chat_id AND t.message_id = fc.message_id
          )
        ORDER BY fc.date DESC
        """,
    )
    fun observeActiveUnlocked(excludedChatId: Long = 0L): Flow<List<FileCacheEntity>>

    @Query(
        """
        SELECT fc.* FROM file_cache fc
        WHERE fc.is_locked = 0
          AND fc.chat_id != :excludedChatId
          AND fc.bucket IN (:buckets)
          AND NOT EXISTS (
              SELECT 1 FROM trash_entries t
              WHERE t.chat_id = fc.chat_id AND t.message_id = fc.message_id
          )
        ORDER BY fc.date DESC
        """,
    )
    fun observeActiveByBuckets(buckets: List<String>, excludedChatId: Long = 0L): Flow<List<FileCacheEntity>>

    @Query(
        """
        SELECT fc.* FROM file_cache fc
        WHERE fc.is_locked = 0
          AND fc.is_encrypted_vault = 0
          AND fc.bucket IN ('IMAGES', 'VIDEOS')
          AND lower(fc.file_name) NOT LIKE '%.tgenc'
          AND NOT EXISTS (
              SELECT 1 FROM trash_entries t
              WHERE t.chat_id = fc.chat_id AND t.message_id = fc.message_id
          )
        ORDER BY fc.date DESC
        """,
    )
    fun observeActiveMediaItems(): Flow<List<FileCacheEntity>>

    @Query(
        "SELECT * FROM file_cache WHERE is_encrypted_vault = 1 OR is_locked = 1 OR lower(file_name) LIKE '%.tgenc' ORDER BY date DESC",
    )
    fun observeEncryptedVaultFiles(): Flow<List<FileCacheEntity>>

    @Query(
        "SELECT * FROM file_cache WHERE is_encrypted_vault = 1 OR is_locked = 1 OR lower(file_name) LIKE '%.tgenc' ORDER BY date DESC",
    )
    suspend fun getEncryptedVaultFiles(): List<FileCacheEntity>

    @Query(
        "SELECT COUNT(*) FROM file_cache WHERE is_encrypted_vault = 1 OR is_locked = 1 OR lower(file_name) LIKE '%.tgenc'",
    )
    fun observeEncryptedVaultCount(): Flow<Int>

    @Query(
        "UPDATE file_cache SET duration_ms = :durationMs, media_width = :width, media_height = :height WHERE chat_id = :chatId AND message_id = :messageId",
    )
    suspend fun updateMediaDimensions(chatId: Long, messageId: Long, durationMs: Long, width: Int, height: Int)

    @Query("UPDATE file_cache SET quality_score = :qualityScore WHERE chat_id = :chatId AND message_id = :messageId")
    suspend fun updateQualityScore(chatId: Long, messageId: Long, qualityScore: Float)

    @Query(
        "UPDATE file_cache SET chunk_manifest_json = :manifestJson, crypto_version = :cryptoVersion WHERE chat_id = :chatId AND message_id = :messageId",
    )
    suspend fun updateChunkManifest(chatId: Long, messageId: Long, manifestJson: String?, cryptoVersion: Int)

    @Query(
        """
        SELECT fc.* FROM file_cache fc
        WHERE fc.content_sha256 = :sha256
          AND fc.chat_id != :currentChatId
          AND fc.is_encrypted_vault = 0
          AND fc.is_locked = 0
          AND fc.remote_id != ''
          AND NOT EXISTS (
              SELECT 1 FROM trash_entries t
              WHERE t.chat_id = fc.chat_id AND t.message_id = fc.message_id
          )
        LIMIT 1
        """,
    )
    suspend fun findPublicDuplicateByShaInOtherChats(currentChatId: Long, sha256: String): FileCacheEntity?
}
