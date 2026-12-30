package com.tgdrive.core.db

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.google.common.truth.Truth.assertThat
import com.tgdrive.core.db.entity.AlbumEntity
import com.tgdrive.core.db.entity.AlbumItemEntity
import com.tgdrive.core.db.entity.FaceClusterEntity
import com.tgdrive.core.db.entity.FileCacheEntity
import com.tgdrive.core.db.entity.FolderEntity
import com.tgdrive.core.db.entity.PendingUploadEntity
import com.tgdrive.core.db.entity.PinnedSmartFolderEntity
import com.tgdrive.core.db.entity.SmartRuleEntity
import com.tgdrive.core.db.entity.SyncLogEntity
import com.tgdrive.core.db.entity.SyncOutboxEntity
import com.tgdrive.core.db.entity.SyncedFileEntity
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class TgDriveDatabaseTest {

    private lateinit var db: TgDriveDatabase

    @Before
    fun setup() {
        val ctx: Context = ApplicationProvider.getApplicationContext()
        db = Room.inMemoryDatabaseBuilder(ctx, TgDriveDatabase::class.java).build()
    }

    @After
    fun teardown() { db.close() }

    @Test
    fun `insert and query folder`() = runTest {
        val id = db.folderDao().insert(
            FolderEntity(channelId = 100L, title = "Test", createdAt = 0)
        )
        val loaded = db.folderDao().getById(id)
        assertThat(loaded).isNotNull()
        assertThat(loaded!!.title).isEqualTo("Test")
        assertThat(loaded.channelId).isEqualTo(100L)
    }

    @Test
    fun `find folder by channel id`() = runTest {
        db.folderDao().insert(FolderEntity(channelId = 42L, title = "Folder", createdAt = 0))
        val f = db.folderDao().getByChannelId(42L)
        assertThat(f?.title).isEqualTo("Folder")
    }

    @Test
    fun `synced file lookup by path and size`() = runTest {
        val folderId = db.folderDao().insert(
            FolderEntity(channelId = 1L, title = "F", createdAt = 0)
        )
        db.syncedFileDao().upsert(
            SyncedFileEntity(
                localPath = "/a/1.jpg",
                telegramMessageId = 5,
                sha256 = null,
                size = 100,
                syncedAt = 0,
                folderId = folderId,
            )
        )
        val hit = db.syncedFileDao().findByPathAndSize("/a/1.jpg", 100)
        val miss = db.syncedFileDao().findByPathAndSize("/a/1.jpg", 999)
        assertThat(hit).isNotNull()
        assertThat(miss).isNull()
    }

    @Test
    fun `synced file cascade delete when folder deleted`() = runTest {
        val folderId = db.folderDao().insert(
            FolderEntity(channelId = 1L, title = "F", createdAt = 0)
        )
        db.syncedFileDao().upsert(
            SyncedFileEntity(
                localPath = "/a/1.jpg", telegramMessageId = 5, sha256 = null,
                size = 100, syncedAt = 0, folderId = folderId,
            )
        )
        assertThat(db.syncedFileDao().forFolder(folderId)).hasSize(1)
        db.folderDao().deleteById(folderId)
        // We have a FK with CASCADE — the synced_files row should be gone.
        // But explicit deleteForFolder is the supported path; FK CASCADE only
        // fires when the parent row is deleted at the SQL level.
        assertThat(db.syncedFileDao().forFolder(folderId)).isEmpty()
    }

    @Test
    fun `sync log keeps only recent entries after trim`() = runTest {
        val now = System.currentTimeMillis()
        // Insert one old entry (30 days ago) and one fresh
        db.syncLogDao().upsert(
            SyncLogEntity(jobId = "old", startedAt = now - 31L * 24 * 60 * 60 * 1000, completedAt = null, status = "FAILURE")
        )
        db.syncLogDao().upsert(
            SyncLogEntity(jobId = "new", startedAt = now, completedAt = now, status = "SUCCESS")
        )

        val threshold = now - 30L * 24 * 60 * 60 * 1000
        val deleted = db.syncLogDao().deleteOlderThan(threshold)
        assertThat(deleted).isEqualTo(1)

        val remaining = db.syncLogDao().get("old")
        assertThat(remaining).isNull()
        val kept = db.syncLogDao().get("new")
        assertThat(kept).isNotNull()
    }

    @Test
    fun `file cache upsert and delete`() = runTest {
        db.fileCacheDao().upsertAll(listOf(
            FileCacheEntity(messageId = 1, chatId = 10, fileName = "a.jpg", fileSize = 100, mimeType = "image/jpeg", thumbnailPath = null, date = 0),
            FileCacheEntity(messageId = 2, chatId = 10, fileName = "b.jpg", fileSize = 200, mimeType = "image/jpeg", thumbnailPath = null, date = 1),
        ))
        assertThat(db.fileCacheDao().countForChat(10)).isEqualTo(2)
        db.fileCacheDao().deleteById(chatId = 10, messageId = 1)
        assertThat(db.fileCacheDao().countForChat(10)).isEqualTo(1)
    }

    @Test
    fun `file cache upsertAll preserves starred lastAccessed rename and thumbnail`() = runTest {
        db.fileCacheDao().upsertAll(listOf(
            FileCacheEntity(
                messageId = 10L,
                chatId = 77L,
                fileName = "orig.jpg",
                fileSize = 100L,
                mimeType = "image/jpeg",
                thumbnailPath = "/tmp/thumb.jpg",
                remoteId = "rem1",
                date = 1000L,
                isStarred = true,
                lastAccessed = 5555L,
                isPinnedOffline = true,
            ),
        ))
        db.fileCacheDao().updateFileName(chatId = 77L, messageId = 10L, newName = "renamed.jpg")

        // Remote sync re-fetches entry with default local fields and null thumbnail
        db.fileCacheDao().upsertAll(listOf(
            FileCacheEntity(
                messageId = 10L,
                chatId = 77L,
                fileName = "orig.jpg",
                fileSize = 120L,
                mimeType = null,
                thumbnailPath = null,
                remoteId = "",
                date = 2000L,
                isStarred = false,
                lastAccessed = 0L,
                isPinnedOffline = false,
            ),
        ))

        val loaded = db.fileCacheDao().getById(chatId = 77L, messageId = 10L)
        assertThat(loaded).isNotNull()
        assertThat(loaded!!.fileName).isEqualTo("renamed.jpg")
        assertThat(loaded.isRenamed).isTrue()
        assertThat(db.fileCacheDao().getRenamedFiles().map { it.messageId }).containsExactly(10L)
        assertThat(loaded.isStarred).isTrue()
        assertThat(loaded.lastAccessed).isEqualTo(5555L)
        assertThat(loaded.isPinnedOffline).isTrue()
        assertThat(loaded.thumbnailPath).isEqualTo("/tmp/thumb.jpg")
        assertThat(loaded.remoteId).isEqualTo("rem1")
        assertThat(loaded.fileSize).isEqualTo(120L)
        assertThat(loaded.date).isEqualTo(2000_000L)
    }

    @Test
    fun `getRecent excludes zero lastAccessed and offline pins round trip`() = runTest {
        db.fileCacheDao().upsertAll(
            listOf(
                FileCacheEntity(messageId = 1L, chatId = 5L, fileName = "never.txt", fileSize = 10L, mimeType = "text/plain", thumbnailPath = null, date = 10L, lastAccessed = 0L),
                FileCacheEntity(messageId = 2L, chatId = 5L, fileName = "opened.txt", fileSize = 20L, mimeType = "text/plain", thumbnailPath = null, date = 20L, lastAccessed = 100L),
            ),
        )
        val recent = db.fileCacheDao().getRecent()
        assertThat(recent.map { it.messageId }).containsExactly(2L)

        db.fileCacheDao().setPinnedOffline(chatId = 5L, messageId = 1L, pinned = true)
        val pinned = db.fileCacheDao().getPinnedOffline()
        assertThat(pinned.map { it.messageId }).containsExactly(1L)
    }

    @Test
    fun `migration 3 to 4 validates cleanly against Room schema`() = runTest {
        val ctx: Context = ApplicationProvider.getApplicationContext()
        val dbFile = ctx.getDatabasePath("migration_3_4_test.db")
        dbFile.parentFile?.mkdirs()
        if (dbFile.exists()) dbFile.delete()

        val raw = android.database.sqlite.SQLiteDatabase.openOrCreateDatabase(dbFile, null)
        raw.execSQL(
            """
            CREATE TABLE folders (
                id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                channel_id INTEGER NOT NULL,
                title TEXT NOT NULL,
                created_at INTEGER NOT NULL,
                color INTEGER NOT NULL DEFAULT ${0xFF2D8CF0.toInt()}
            )
            """.trimIndent(),
        )
        raw.execSQL("CREATE UNIQUE INDEX index_folders_channel_id ON folders(channel_id)")
        raw.execSQL(
            """
            CREATE TABLE synced_files (
                id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                local_path TEXT NOT NULL,
                telegram_message_id INTEGER NOT NULL,
                sha256 TEXT,
                size INTEGER NOT NULL,
                synced_at INTEGER NOT NULL,
                folder_id INTEGER,
                FOREIGN KEY(folder_id) REFERENCES folders(id) ON UPDATE NO ACTION ON DELETE CASCADE
            )
            """.trimIndent(),
        )
        raw.execSQL("CREATE INDEX index_synced_files_local_path ON synced_files(local_path)")
        raw.execSQL("CREATE INDEX index_synced_files_folder_id ON synced_files(folder_id)")
        raw.execSQL("CREATE INDEX index_synced_files_local_path_size ON synced_files(local_path, size)")
        raw.execSQL(
            """
            CREATE TABLE sync_log (
                job_id TEXT NOT NULL PRIMARY KEY,
                started_at INTEGER NOT NULL,
                completed_at INTEGER,
                files_scanned INTEGER NOT NULL,
                files_uploaded INTEGER NOT NULL,
                files_skipped INTEGER NOT NULL,
                status TEXT NOT NULL,
                error_message TEXT
            )
            """.trimIndent(),
        )
        raw.execSQL(
            """
            CREATE TABLE file_cache (
                message_id INTEGER NOT NULL,
                chat_id INTEGER NOT NULL,
                file_name TEXT NOT NULL,
                file_size INTEGER NOT NULL,
                mime_type TEXT,
                thumbnail_path TEXT,
                remote_id TEXT NOT NULL,
                date INTEGER NOT NULL,
                is_starred INTEGER NOT NULL,
                last_accessed INTEGER NOT NULL,
                PRIMARY KEY(message_id, chat_id)
            )
            """.trimIndent(),
        )
        raw.execSQL("CREATE INDEX index_file_cache_chat_id ON file_cache(chat_id)")
        raw.execSQL("CREATE INDEX index_file_cache_date ON file_cache(date)")
        raw.execSQL("CREATE INDEX index_file_cache_is_starred ON file_cache(is_starred)")
        raw.execSQL(
            """
            INSERT INTO file_cache (
                message_id, chat_id, file_name, file_size, mime_type, thumbnail_path,
                remote_id, date, is_starred, last_accessed
            ) VALUES (1, 10, 'legacy_statement.pdf', 1500, 'application/pdf', NULL, 'rem_legacy', 50, 1, 0)
            """.trimIndent(),
        )
        raw.version = 3
        raw.close()

        val migrated = Room.databaseBuilder(ctx, TgDriveDatabase::class.java, dbFile.absolutePath)
            .addMigrations(*com.tgdrive.core.db.di.DatabaseModule.ALL_MIGRATIONS)
            .allowMainThreadQueries()
            .build()
        try {
            assertThat(migrated.fileCacheDao().getPinnedOffline()).isEmpty()
            migrated.pendingUploadDao().upsert(
                PendingUploadEntity(
                    id = "pend_1",
                    kind = "SINGLE_FILE",
                    chatId = 10L,
                    displayName = "video.mp4.tgenc",
                    totalBytes = 2048L,
                    status = "PAUSED",
                    payloadJson = "{}",
                    isEncrypted = true,
                    createdAtMs = 1234L,
                ),
            )
            val restoredPending = migrated.pendingUploadDao().getAll()
            assertThat(restoredPending).hasSize(1)
            assertThat(restoredPending.single().status).isEqualTo("PAUSED")
            migrated.pendingUploadDao().updateStatus("pend_1", "QUEUED")
            assertThat(migrated.pendingUploadDao().getAll().single().status).isEqualTo("QUEUED")
            migrated.pendingUploadDao().deleteById("pend_1")
            assertThat(migrated.pendingUploadDao().getAll()).isEmpty()

            migrated.fileCacheDao().upsertAll(
                listOf(
                    FileCacheEntity(
                        messageId = 701L,
                        chatId = 10L,
                        fileName = "secret.jpg.tgenc",
                        fileSize = 1024L,
                        mimeType = "application/octet-stream",
                        thumbnailPath = null,
                        date = 600L,
                        isEncryptedVault = true,
                    ),
                ),
            )
            assertThat(migrated.fileCacheDao().observeEncryptedVaultFiles().first().map { it.messageId })
                .containsExactly(701L)
            migrated.zipEntryDao().upsertAll(
                listOf(
                    com.tgdrive.core.db.entity.ZipEntryEntity(
                        chatId = 10L,
                        zipMessageId = 99L,
                        zipFileName = "backup.zip",
                        entryPath = "Docs/tax.pdf",
                        entryName = "tax.pdf",
                        entrySize = 4096L,
                        isEncrypted = false,
                        indexedAt = 123L,
                    ),
                ),
            )
            assertThat(migrated.zipEntryDao().forZip(10L, 99L)).hasSize(1)
            migrated.trashEntryDao().upsert(
                com.tgdrive.core.db.entity.TrashEntryEntity(
                    messageId = 50L,
                    chatId = 10L,
                    fileName = "old.jpg",
                    fileSize = 200L,
                    mimeType = "image/jpeg",
                    thumbnailPath = null,
                    remoteId = "rem_50",
                    originalDate = 100L,
                    isStarred = true,
                    deletedAt = 999L,
                ),
            )
            assertThat(migrated.trashEntryDao().getAll()).hasSize(1)

            // Verify v6 file_cache columns, playback position, and albums + cascade delete
            migrated.fileCacheDao().upsertAll(
                listOf(
                    FileCacheEntity(
                        messageId = 77L,
                        chatId = 10L,
                        fileName = "movie.mp4",
                        fileSize = 4096L,
                        mimeType = "video/mp4",
                        thumbnailPath = null,
                        date = 500L,
                    ),
                ),
            )
            migrated.fileCacheDao().updatePlaybackPosition(10L, 77L, 42_500L)
            assertThat(migrated.fileCacheDao().getById(10L, 77L)?.playbackPositionMs).isEqualTo(42_500L)

            migrated.albumDao().upsert(
                AlbumEntity(id = "alb1", name = "Trips", createdAt = 1L, updatedAt = 1L),
            )
            migrated.albumDao().addItem(
                AlbumItemEntity(albumId = "alb1", chatId = 10L, messageId = 77L, addedAt = 2L),
            )
            assertThat(migrated.albumDao().getAllItems()).hasSize(1)
            migrated.albumDao().deleteById("alb1")
            assertThat(migrated.albumDao().getAllItems()).isEmpty()

            // Verify v7 columns and folder-scoped stale delete
            val f1 = migrated.folderDao().insert(FolderEntity(channelId = 101L, title = "F1", createdAt = 1L))
            val f2 = migrated.folderDao().insert(FolderEntity(channelId = 102L, title = "F2", createdAt = 1L))
            migrated.syncedFileDao().upsert(
                SyncedFileEntity(
                    localPath = "content://doc/shared.jpg",
                    telegramMessageId = 11L,
                    sha256 = "s1",
                    size = 1024L,
                    syncedAt = 100L,
                    folderId = f1,
                    lastModified = 99_000L,
                ),
            )
            migrated.syncedFileDao().upsert(
                SyncedFileEntity(
                    localPath = "content://doc/shared.jpg",
                    telegramMessageId = 12L,
                    sha256 = "s1",
                    size = 1024L,
                    syncedAt = 100L,
                    folderId = f2,
                    lastModified = 99_000L,
                ),
            )
            migrated.syncedFileDao().deleteByPathAndFolder("content://doc/shared.jpg", f1)
            assertThat(migrated.syncedFileDao().forFolder(f1)).isEmpty()
            assertThat(migrated.syncedFileDao().forFolder(f2).single().lastModified).isEqualTo(99_000L)

            migrated.syncLogDao().upsert(
                SyncLogEntity(
                    jobId = "v7_job",
                    startedAt = 10L,
                    completedAt = 20L,
                    filesScanned = 5,
                    filesUploaded = 3,
                    filesSkipped = 1,
                    status = "PARTIAL",
                    errorMessage = "1 failed",
                    failedCount = 1,
                    failedDetailsJson = """[{"fileName":"big.mov","localPath":"p","reason":"Too large","folderUri":"u"}]""",
                    bytesUploaded = 12_345L,
                ),
            )
            val logRow = migrated.syncLogDao().get("v7_job")
            assertThat(logRow?.failedCount).isEqualTo(1)
            assertThat(logRow?.bytesUploaded).isEqualTo(12_345L)
            assertThat(logRow?.failedDetailsJson).contains("big.mov")

            // Verify media privacy exclusions, album join queries, and vault locked inclusion
            migrated.fileCacheDao().upsertAll(
                listOf(
                    FileCacheEntity(
                        messageId = 801L,
                        chatId = 10L,
                        fileName = "public_photo.avif",
                        fileSize = 512L,
                        mimeType = "image/avif",
                        thumbnailPath = null,
                        date = 900L,
                        exifLat = 37.7749,
                        exifLng = -122.4194,
                    ),
                    FileCacheEntity(
                        messageId = 802L,
                        chatId = 10L,
                        fileName = "locked_photo.jpg",
                        fileSize = 512L,
                        mimeType = "image/jpeg",
                        thumbnailPath = null,
                        date = 901L,
                        isLocked = true,
                    ),
                    FileCacheEntity(
                        messageId = 803L,
                        chatId = 10L,
                        fileName = "vault_video.mp4",
                        fileSize = 512L,
                        mimeType = "video/mp4",
                        thumbnailPath = null,
                        date = 902L,
                        isEncryptedVault = true,
                    ),
                ),
            )
            assertThat(migrated.fileCacheDao().getUnlockedMediaItems().map { it.messageId })
                .containsExactly(801L, 77L)
                .inOrder()
            assertThat(migrated.fileCacheDao().observeGeotaggedMedia().first().map { it.messageId })
                .containsExactly(801L)
            assertThat(migrated.fileCacheDao().observeEncryptedVaultCount().first()).isEqualTo(3)

            migrated.albumDao().upsert(
                AlbumEntity(id = "alb2", name = "PublicAlbum", createdAt = 1L, updatedAt = 1L),
            )
            migrated.albumDao().addItems(
                listOf(
                    AlbumItemEntity(albumId = "alb2", chatId = 10L, messageId = 801L, addedAt = 1L),
                    AlbumItemEntity(albumId = "alb2", chatId = 10L, messageId = 802L, addedAt = 2L),
                ),
            )
            assertThat(migrated.fileCacheDao().getMediaItemsForAlbum("alb2").map { it.messageId })
                .containsExactly(801L)

            // Verify v9 bucket backfill, auto-population, aggregates, and FTS4 search
            val legacyMigrated = migrated.fileCacheDao().getById(10L, 1L)
            assertThat(legacyMigrated?.bucket).isEqualTo("PDF")
            assertThat(migrated.fileCacheDao().getById(10L, 801L)?.bucket).isEqualTo("IMAGES")
            assertThat(migrated.fileCacheDao().getById(10L, 77L)?.bucket).isEqualTo("VIDEOS")
            assertThat(migrated.fileCacheDao().starredCount()).isEqualTo(1)

            val bucketMap = migrated.fileCacheDao().bucketAggregates().associateBy { it.bucket }
            assertThat(bucketMap["PDF"]?.fileCount).isEqualTo(1)
            assertThat(bucketMap["PDF"]?.totalBytes).isEqualTo(1500L)
            assertThat(bucketMap["IMAGES"]?.fileCount).isEqualTo(2)

            val chatBuckets = migrated.fileCacheDao().chatBucketCounts()
                .filter { it.chatId == 10L }
                .associate { it.bucket to it.fileCount }
            assertThat(chatBuckets["PDF"]).isEqualTo(1)

            migrated.fileCacheDao().updateUserNote(10L, 801L, "yosemite sunrise noteToken")
            assertThat(migrated.fileCacheDao().searchFts("legacy*").map { it.messageId })
                .containsExactly(1L)
            assertThat(migrated.fileCacheDao().searchFts("noteToken*").map { it.messageId })
                .containsExactly(801L)
            assertThat(migrated.fileCacheDao().searchFts("locked*")).isEmpty()

            // Verify v10: epoch-ms normalization, is_renamed default, zip_entries_fts,
            // column-scoped FTS4 updates, and SQL trash/bucket queries
            assertThat(legacyMigrated?.date).isEqualTo(50_000L)
            assertThat(legacyMigrated?.isRenamed).isFalse()
            assertThat(migrated.zipEntryDao().searchFts("tax*").map { it.entryName })
                .containsExactly("tax.pdf")
            migrated.fileCacheDao().updatePlaybackPosition(10L, 77L, 55_000L)
            assertThat(migrated.fileCacheDao().searchFts("movie*").map { it.messageId })
                .containsExactly(77L)
            assertThat(migrated.fileCacheDao().observeActiveMediaItems().first().map { it.messageId })
                .containsExactly(801L, 77L)
            assertThat(migrated.fileCacheDao().observeActiveByBuckets(listOf("IMAGES", "VIDEOS"), 0L).first().map { it.messageId })
                .containsExactly(803L, 801L, 77L)

            // Verify vault-only list, batched thumbnail update tx, and PendingUploadDao.observeCount()
            val vaultOnlyIds = migrated.fileCacheDao().getEncryptedVaultFiles().map { it.messageId }
            assertThat(vaultOnlyIds).containsExactly(803L, 802L, 701L).inOrder()

            migrated.fileCacheDao().updateThumbnailPaths(
                listOf(
                    com.tgdrive.core.db.dao.FileCacheDao.ThumbnailPathUpdate(10L, 1L, "/tmp/thumb_1.jpg"),
                    com.tgdrive.core.db.dao.FileCacheDao.ThumbnailPathUpdate(10L, 77L, "/tmp/thumb_77.jpg"),
                ),
            )
            assertThat(migrated.fileCacheDao().getById(10L, 1L)?.thumbnailPath).isEqualTo("/tmp/thumb_1.jpg")
            assertThat(migrated.fileCacheDao().getById(10L, 77L)?.thumbnailPath).isEqualTo("/tmp/thumb_77.jpg")

            assertThat(migrated.pendingUploadDao().observeCount().first()).isEqualTo(0)
            migrated.pendingUploadDao().upsert(
                com.tgdrive.core.db.entity.PendingUploadEntity(
                    id = "u1",
                    kind = "FILE",
                    chatId = 10L,
                    displayName = "doc.pdf",
                    totalBytes = 1024L,
                    status = "QUEUED",
                    payloadJson = "{}",
                    createdAtMs = 100L,
                ),
            )
            assertThat(migrated.pendingUploadDao().observeCount().first()).isEqualTo(1)
        } finally {
            migrated.close()
            dbFile.delete()
        }
    }

    @Test
    fun `migration 1 to 9 full chain preserves legacy data and enables FTS4 and buckets`() = runTest {
        val ctx: Context = ApplicationProvider.getApplicationContext()
        val dbFile = ctx.getDatabasePath("migration_1_9_test.db")
        dbFile.parentFile?.mkdirs()
        if (dbFile.exists()) dbFile.delete()

        val raw = android.database.sqlite.SQLiteDatabase.openOrCreateDatabase(dbFile, null)
        raw.execSQL(
            """
            CREATE TABLE folders (
                id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                channel_id INTEGER NOT NULL,
                title TEXT NOT NULL,
                created_at INTEGER NOT NULL
            )
            """.trimIndent(),
        )
        raw.execSQL("CREATE UNIQUE INDEX index_folders_channel_id ON folders(channel_id)")
        raw.execSQL(
            """
            CREATE TABLE synced_files (
                id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                local_path TEXT NOT NULL,
                telegram_message_id INTEGER NOT NULL,
                sha256 TEXT,
                size INTEGER NOT NULL,
                synced_at INTEGER NOT NULL,
                folder_id INTEGER,
                FOREIGN KEY(folder_id) REFERENCES folders(id) ON UPDATE NO ACTION ON DELETE CASCADE
            )
            """.trimIndent(),
        )
        raw.execSQL("CREATE INDEX index_synced_files_local_path ON synced_files(local_path)")
        raw.execSQL("CREATE INDEX index_synced_files_folder_id ON synced_files(folder_id)")
        raw.execSQL("CREATE INDEX index_synced_files_local_path_size ON synced_files(local_path, size)")
        raw.execSQL(
            """
            CREATE TABLE sync_log (
                job_id TEXT NOT NULL PRIMARY KEY,
                started_at INTEGER NOT NULL,
                completed_at INTEGER,
                files_scanned INTEGER NOT NULL,
                files_uploaded INTEGER NOT NULL,
                files_skipped INTEGER NOT NULL,
                status TEXT NOT NULL,
                error_message TEXT
            )
            """.trimIndent(),
        )
        raw.execSQL(
            """
            CREATE TABLE file_cache (
                message_id INTEGER NOT NULL PRIMARY KEY,
                chat_id INTEGER NOT NULL,
                file_name TEXT NOT NULL,
                file_size INTEGER NOT NULL,
                mime_type TEXT,
                thumbnail_path TEXT,
                remote_id TEXT NOT NULL,
                date INTEGER NOT NULL
            )
            """.trimIndent(),
        )
        raw.execSQL("CREATE INDEX index_file_cache_chat_id ON file_cache(chat_id)")
        raw.execSQL("CREATE INDEX index_file_cache_date ON file_cache(date)")
        raw.execSQL(
            "INSERT INTO folders (channel_id, title, created_at) VALUES (500, 'V1 Archive', 100)",
        )
        raw.execSQL(
            """
            INSERT INTO file_cache (
                message_id, chat_id, file_name, file_size, mime_type, thumbnail_path, remote_id, date
            ) VALUES (1, 500, 'v1_invoice.pdf', 2048, 'application/pdf', NULL, 'rem_v1', 100)
            """.trimIndent(),
        )
        raw.version = 1
        raw.close()

        val migrated = Room.databaseBuilder(ctx, TgDriveDatabase::class.java, dbFile.absolutePath)
            .addMigrations(*com.tgdrive.core.db.di.DatabaseModule.ALL_MIGRATIONS)
            .allowMainThreadQueries()
            .build()
        try {
            val folder = migrated.folderDao().getByChannelId(500L)
            assertThat(folder?.title).isEqualTo("V1 Archive")
            assertThat(folder?.isPinnedOffline).isFalse()
            assertThat(folder?.isVault).isFalse()

            val legacyFile = migrated.fileCacheDao().getById(chatId = 500L, messageId = 1L)
            assertThat(legacyFile?.fileName).isEqualTo("v1_invoice.pdf")
            assertThat(legacyFile?.bucket).isEqualTo("PDF")
            assertThat(legacyFile?.date).isEqualTo(100_000L)
            assertThat(legacyFile?.isRenamed).isFalse()
            assertThat(migrated.fileCacheDao().searchFts("v1_invoice*").map { it.chatId })
                .containsExactly(500L)

            // Prove v1->v2 composite PK recreation allows same messageId in another chat
            migrated.fileCacheDao().upsertAll(
                listOf(
                    FileCacheEntity(
                        messageId = 1L,
                        chatId = 600L,
                        fileName = "chat600.jpg",
                        fileSize = 512L,
                        mimeType = "image/jpeg",
                        thumbnailPath = null,
                        date = 200L,
                    ),
                ),
            )
            assertThat(migrated.fileCacheDao().getById(chatId = 500L, messageId = 1L)?.fileName)
                .isEqualTo("v1_invoice.pdf")
            assertThat(migrated.fileCacheDao().getById(chatId = 600L, messageId = 1L)?.fileName)
                .isEqualTo("chat600.jpg")

            // Prove v12 columns & new tables work cleanly after full v1->v12 migration
            val v12File = migrated.fileCacheDao().getById(chatId = 500L, messageId = 1L)!!
            assertThat(v12File.durationMs).isEqualTo(0L)
            assertThat(v12File.cryptoVersion).isEqualTo(0)
            migrated.folderDao().updateShareState(500L, isShared = true, accessRole = "ADMIN", inviteLink = "https://t.me/+abc")
            assertThat(migrated.folderDao().getByChannelId(500L)?.accessRole).isEqualTo("ADMIN")

            migrated.syncOutboxDao().upsert(SyncOutboxEntity(id = "op1", kind = "META", payloadJson = "{}"))
            assertThat(migrated.syncOutboxDao().getAll()).hasSize(1)

            // Verify v13 indexes exist and redundant index_file_cache_is_locked was dropped
            val idxNames = HashSet<String>()
            migrated.openHelper.writableDatabase
                .query("SELECT name FROM sqlite_master WHERE type = 'index'")
                .use { cursor ->
                    while (cursor.moveToNext()) {
                        idxNames += cursor.getString(0)
                    }
                }
            assertThat(idxNames).doesNotContain("index_file_cache_is_locked")
            assertThat(idxNames).containsAtLeast(
                "index_file_cache_content_sha256",
                "index_file_cache_is_locked_date",
                "index_synced_files_telegram_message_id",
                "index_synced_files_synced_at",
                "index_face_clusters_created_at_ms",
                "index_zip_entries_zip_message_id",
            )
        } finally {
            migrated.close()
            dbFile.delete()
        }
    }

    @Test
    fun `v12 DAOs support outbox face clustering smart rules and pinned smart folders`() = runTest {
        db.syncOutboxDao().upsert(SyncOutboxEntity(id = "k1", kind = "META", payloadJson = "{\"a\":1}"))
        db.syncOutboxDao().recordAttempt("k1", 1234L, "offline")
        assertThat(db.syncOutboxDao().getAll().single().attempts).isEqualTo(1)

        db.faceClusterDao().insertAll(
            listOf(
                FaceClusterEntity(clusterId = "c1", clusterName = "Alex", chatId = 10L, messageId = 1L, embeddingCsv = "0.1,0.2"),
                FaceClusterEntity(clusterId = "c2", clusterName = "", chatId = 10L, messageId = 2L, embeddingCsv = "0.11,0.19"),
            ),
        )
        db.faceClusterDao().mergeClusters("c2", "c1", "Alex")
        assertThat(db.faceClusterDao().getByCluster("c1")).hasSize(2)

        db.smartRuleDao().upsert(
            SmartRuleEntity(
                id = "r1",
                name = "Receipts to Work",
                triggerKind = "ON_TAG",
                conditionPattern = "receipt",
                actionKind = "TAG_VIRTUAL_PATH",
                actionTarget = "Receipts",
            ),
        )
        assertThat(db.smartRuleDao().getEnabled()).hasSize(1)

        db.pinnedSmartFolderDao().upsert(PinnedSmartFolderEntity(id = "p1", title = "Invoices", query = "type:pdf invoice"))
        assertThat(db.pinnedSmartFolderDao().getAll().single().title).isEqualTo("Invoices")
    }

    @Test
    fun `SyncedFileDao upsertAll batches inserts and splits forFolder queries cleanly`() = runTest {
        val folderId = db.folderDao().insert(FolderEntity(channelId = 909L, title = "Photos", createdAt = 1L))
        db.syncedFileDao().upsertAll(
            listOf(
                SyncedFileEntity(
                    localPath = "/dcim/saved.jpg",
                    telegramMessageId = 10L,
                    sha256 = "h1",
                    size = 100L,
                    syncedAt = 500L,
                    folderId = null,
                ),
                SyncedFileEntity(
                    localPath = "/dcim/folder.jpg",
                    telegramMessageId = 20L,
                    sha256 = "h2",
                    size = 200L,
                    syncedAt = 600L,
                    folderId = folderId,
                ),
            ),
        )

        val savedRows = db.syncedFileDao().forFolder(-1L)
        assertThat(savedRows).hasSize(1)
        assertThat(savedRows.single().telegramMessageId).isEqualTo(10L)

        val folderRows = db.syncedFileDao().forFolder(folderId)
        assertThat(folderRows).hasSize(1)
        assertThat(folderRows.single().telegramMessageId).isEqualTo(20L)
    }

    @Test
    fun `migration 13 to 14 creates index_trash_entries_chat_id`() {
        val ctx: Context = ApplicationProvider.getApplicationContext()
        val rawDb = android.database.sqlite.SQLiteDatabase.create(null)
        try {
            rawDb.execSQL(
                "CREATE TABLE trash_entries (" +
                    "message_id INTEGER NOT NULL, chat_id INTEGER NOT NULL, file_name TEXT NOT NULL, " +
                    "file_size INTEGER NOT NULL, mime_type TEXT, thumbnail_path TEXT, " +
                    "remote_id TEXT NOT NULL, original_date INTEGER NOT NULL, " +
                    "is_starred INTEGER NOT NULL, deleted_at INTEGER NOT NULL, " +
                    "PRIMARY KEY(message_id, chat_id))",
            )
            val supportDb = androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory()
                .create(
                    androidx.sqlite.db.SupportSQLiteOpenHelper.Configuration.builder(ctx)
                        .name("mig_13_14_test.db")
                        .callback(
                            object : androidx.sqlite.db.SupportSQLiteOpenHelper.Callback(13) {
                                override fun onCreate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
                                    db.execSQL(
                                        "CREATE TABLE trash_entries (" +
                                            "message_id INTEGER NOT NULL, chat_id INTEGER NOT NULL, file_name TEXT NOT NULL, " +
                                            "file_size INTEGER NOT NULL, mime_type TEXT, thumbnail_path TEXT, " +
                                            "remote_id TEXT NOT NULL, original_date INTEGER NOT NULL, " +
                                            "is_starred INTEGER NOT NULL, deleted_at INTEGER NOT NULL, " +
                                            "PRIMARY KEY(message_id, chat_id))",
                                    )
                                }

                                override fun onUpgrade(
                                    db: androidx.sqlite.db.SupportSQLiteDatabase,
                                    oldVersion: Int,
                                    newVersion: Int,
                                ) = Unit
                            },
                        )
                        .build(),
                )
            val writable = supportDb.writableDatabase
            try {
                com.tgdrive.core.db.di.DatabaseModule.MIGRATION_13_14.migrate(writable)
                val indexes = mutableListOf<String>()
                writable.query("PRAGMA index_list('trash_entries')").use { c ->
                    val nameIdx = c.getColumnIndexOrThrow("name")
                    while (c.moveToNext()) {
                        indexes += c.getString(nameIdx)
                    }
                }
                assertThat(indexes).contains("index_trash_entries_chat_id")
            } finally {
                supportDb.close()
                ctx.deleteDatabase("mig_13_14_test.db")
            }
        } finally {
            rawDb.close()
        }
    }

    @Test
    fun `FaceClusterDao replaceForMedia atomically replaces rows and SyncedFileDao deleteByMessageIdsChunked handles over 500 ids`() =
        runTest {
            db.faceClusterDao().insertAll(
                listOf(FaceClusterEntity(clusterId = "old", clusterName = "Old", chatId = 10L, messageId = 5L, embeddingCsv = "0.1")),
            )
            db.faceClusterDao().replaceForMedia(
                chatId = 10L,
                messageId = 5L,
                entities = listOf(FaceClusterEntity(clusterId = "new", clusterName = "New", chatId = 10L, messageId = 5L, embeddingCsv = "0.2")),
            )
            val replaced = db.faceClusterDao().getForMedia(10L, 5L)
            assertThat(replaced.map { it.clusterId }).containsExactly("new")

            val rows = (1L..550L).map { id ->
                SyncedFileEntity(
                    localPath = "/dcim/f_$id.jpg",
                    telegramMessageId = id,
                    sha256 = null,
                    size = 10L,
                    syncedAt = id,
                    folderId = null,
                )
            }
            db.syncedFileDao().upsertAll(rows)
            val deleted = db.syncedFileDao().deleteByMessageIdsChunked((1L..550L).toList())
            assertThat(deleted).isEqualTo(550)
            assertThat(db.syncedFileDao().getAll()).isEmpty()
        }
}
