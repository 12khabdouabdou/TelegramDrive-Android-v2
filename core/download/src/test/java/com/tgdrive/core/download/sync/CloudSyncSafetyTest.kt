package com.tgdrive.core.download.sync

import android.content.Context
import com.google.common.truth.Truth.assertThat
import com.tgdrive.core.common.DispatchersProvider
import com.tgdrive.core.datastore.AppPreferences
import com.tgdrive.core.datastore.AppPreferencesData
import com.tgdrive.core.db.dao.AlbumDao
import com.tgdrive.core.db.dao.FileCacheDao
import com.tgdrive.core.db.dao.FolderDao
import com.tgdrive.core.db.dao.SyncedFileDao
import com.tgdrive.core.db.dao.TrashEntryDao
import com.tgdrive.core.db.dao.ZipEntryDao
import com.tgdrive.core.security.BackupCrypto
import com.tgdrive.core.telegram.DownloadUpdate
import com.tgdrive.core.telegram.TelegramClient
import com.tgdrive.core.telegram.TelegramMessage
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File

@OptIn(ExperimentalCoroutinesApi::class)
class CloudSyncSafetyTest {

    @Test
    fun `syncNow aborts push when remote snapshot download fails`(@TempDir tmp: File) = runTest {
        val d = UnconfinedTestDispatcher(testScheduler)
        val dispatchers = object : DispatchersProvider {
            override val main: CoroutineDispatcher = d
            override val io: CoroutineDispatcher = d
            override val default: CoroutineDispatcher = d
            override val unconfined: CoroutineDispatcher = d
        }
        val ctx = mockk<Context>(relaxed = true) {
            every { filesDir } returns File(tmp, "files").apply { mkdirs() }
            every { cacheDir } returns File(tmp, "cache").apply { mkdirs() }
        }
        val remoteSnapshotMsg = TelegramMessage(
            id = 55L,
            chatId = 999L,
            fileName = CloudSyncCodec.META_SNAPSHOT_FILE,
            fileSize = 128L,
            mimeType = "application/gzip",
            date = 1_700_000_000L,
            thumbnailPath = null,
            fileRemoteId = "rem_meta_55",
            isImage = false,
            isVideo = false,
            isAudio = false,
            isDocument = true,
        )
        val tg = mockk<TelegramClient>(relaxed = true) {
            coEvery { getOrCreateSystemChannel() } returns 999L
            coEvery { searchMessages(999L, CloudSyncCodec.META_SNAPSHOT_FILE, 20) } returns listOf(remoteSnapshotMsg)
            every { downloadFile("rem_meta_55", "") } returns flowOf(DownloadUpdate.Failed("timeout"))
        }
        val prefs = mockk<AppPreferences>(relaxed = true) {
            every { data } returns MutableStateFlow(AppPreferencesData())
        }
        val mgr = CloudSyncManager(
            ctx = ctx,
            telegramClient = tg,
            folderDao = mockk<FolderDao>(relaxed = true),
            fileCacheDao = mockk<FileCacheDao>(relaxed = true),
            zipEntryDao = mockk<ZipEntryDao>(relaxed = true),
            trashEntryDao = mockk<TrashEntryDao>(relaxed = true),
            syncedFileDao = mockk<SyncedFileDao>(relaxed = true),
            albumDao = mockk<AlbumDao>(relaxed = true),
            preferences = prefs,
            backupCrypto = mockk<BackupCrypto>(relaxed = true),
            dispatchers = dispatchers,
        )

        val ok = mgr.syncNow()

        assertThat(ok).isFalse()
        coVerify(exactly = 0) { tg.uploadFile(999L, any(), CloudSyncCodec.META_SNAPSHOT_FILE, any(), any()) }
        coVerify(exactly = 0) { tg.deleteMessage(999L, 55L) }
    }

    @Test
    fun `onFilesDeleted removes synced tracking and deletes local and remote thumbs`(
        @TempDir tmp: File,
    ) = runTest {
        val d = UnconfinedTestDispatcher(testScheduler)
        val dispatchers = object : DispatchersProvider {
            override val main: CoroutineDispatcher = d
            override val io: CoroutineDispatcher = d
            override val default: CoroutineDispatcher = d
            override val unconfined: CoroutineDispatcher = d
        }
        val cacheRoot = File(tmp, "cache").apply { mkdirs() }
        val ctx = mockk<Context>(relaxed = true) {
            every { filesDir } returns File(tmp, "files").apply { mkdirs() }
            every { cacheDir } returns cacheRoot
        }
        val encThumb = File(File(cacheRoot, "encrypted_thumbs").apply { mkdirs() }, "42_101.tgethumb").apply {
            writeBytes(byteArrayOf(1, 2, 3))
        }
        val plainThumb = File(File(cacheRoot, "media_thumbs").apply { mkdirs() }, "42_101.jpg").apply {
            writeBytes(byteArrayOf(4, 5, 6))
        }
        val remoteThumbMsg = TelegramMessage(
            id = 8801L,
            chatId = 999L,
            fileName = "42_101.tgethumb",
            fileSize = 3L,
            mimeType = "application/octet-stream",
            date = 1_700_000_000L,
            thumbnailPath = null,
            fileRemoteId = "rem_t_101",
            isImage = false,
            isVideo = false,
            isAudio = false,
            isDocument = true,
        )
        val syncedDao = mockk<SyncedFileDao>(relaxed = true)
        val tg = mockk<TelegramClient>(relaxed = true) {
            coEvery { getOrCreateSystemChannel() } returns 999L
            coEvery { searchMessages(999L, "42_101.tgethumb", 20) } returns listOf(remoteThumbMsg)
        }
        val prefs = mockk<AppPreferences>(relaxed = true) {
            every { data } returns MutableStateFlow(AppPreferencesData())
        }
        val mgr = CloudSyncManager(
            ctx = ctx,
            telegramClient = tg,
            folderDao = mockk<FolderDao>(relaxed = true),
            fileCacheDao = mockk<FileCacheDao>(relaxed = true),
            zipEntryDao = mockk<ZipEntryDao>(relaxed = true),
            trashEntryDao = mockk<TrashEntryDao>(relaxed = true),
            syncedFileDao = syncedDao,
            albumDao = mockk<AlbumDao>(relaxed = true),
            preferences = prefs,
            backupCrypto = mockk<BackupCrypto>(relaxed = true),
            dispatchers = dispatchers,
        )

        mgr.onFilesDeleted(chatId = 42L, messageIds = listOf(101L), permanent = true)

        assertThat(encThumb.exists()).isFalse()
        assertThat(plainThumb.exists()).isFalse()
        coVerify { syncedDao.deleteByMessageIds(listOf(101L)) }
        coVerify { tg.deleteMessages(999L, listOf(8801L)) }
    }

    @Test
    fun `restoreEncryptedThumbBytes searches system channel when LWW remoteId is missing`(
        @TempDir tmp: File,
    ) = runTest {
        val testDispatcher = UnconfinedTestDispatcher(testScheduler)
        val dispatchers = object : DispatchersProvider {
            override val io: CoroutineDispatcher = testDispatcher
            override val default: CoroutineDispatcher = testDispatcher
            override val main: CoroutineDispatcher = testDispatcher
            override val unconfined: CoroutineDispatcher = testDispatcher
        }
        val cacheRoot = File(tmp, "cache").apply { mkdirs() }
        val ctx = mockk<Context>(relaxed = true) {
            every { cacheDir } returns cacheRoot
        }
        val downloadedThumb = File(tmp, "42_77.tgethumb").apply { writeBytes(byteArrayOf(5, 6, 7, 8)) }
        val remoteMsg = TelegramMessage(
            id = 9901L,
            chatId = 999L,
            fileName = "42_77.tgethumb",
            fileSize = 4L,
            mimeType = "application/octet-stream",
            date = 1_700_000_000L,
            thumbnailPath = null,
            fileRemoteId = "sys_thumb_77",
            isImage = false,
            isVideo = false,
            isAudio = false,
            isDocument = true,
        )
        val tg = mockk<TelegramClient>(relaxed = true) {
            coEvery { getOrCreateSystemChannel() } returns 999L
            coEvery { searchMessages(999L, "42_77.tgethumb", 10) } returns listOf(remoteMsg)
            every { downloadFile("sys_thumb_77", "") } returns
                flowOf(DownloadUpdate.Done(downloadedThumb.absolutePath))
        }
        val prefs = mockk<AppPreferences>(relaxed = true) {
            every { data } returns MutableStateFlow(AppPreferencesData())
        }
        val mgr = CloudSyncManager(
            ctx = ctx,
            telegramClient = tg,
            folderDao = mockk<FolderDao>(relaxed = true),
            fileCacheDao = mockk<FileCacheDao>(relaxed = true),
            zipEntryDao = mockk<ZipEntryDao>(relaxed = true),
            trashEntryDao = mockk<TrashEntryDao>(relaxed = true),
            syncedFileDao = mockk<SyncedFileDao>(relaxed = true),
            albumDao = mockk<AlbumDao>(relaxed = true),
            preferences = prefs,
            backupCrypto = mockk<BackupCrypto>(relaxed = true),
            dispatchers = dispatchers,
        )

        val bytes = mgr.restoreEncryptedThumbBytes(chatId = 42L, messageId = 77L)
        assertThat(bytes).isEqualTo(byteArrayOf(5, 6, 7, 8))
        assertThat(mgr.getCloudEncryptedThumbRemoteId(42L, 77L)).isEqualTo("sys_thumb_77")
        coVerify(exactly = 1) { tg.searchMessages(999L, "42_77.tgethumb", 10) }
    }

    @Test
    fun `syncFromCloud ignores synced records targeting unknown channels instead of mapping to Saved Messages`(
        @TempDir tmp: File,
    ) = runTest {
        val d = UnconfinedTestDispatcher(testScheduler)
        val dispatchers = object : DispatchersProvider {
            override val main: CoroutineDispatcher = d
            override val io: CoroutineDispatcher = d
            override val default: CoroutineDispatcher = d
            override val unconfined: CoroutineDispatcher = d
        }
        val cacheRoot = File(tmp, "cache").apply { mkdirs() }
        val ctx = mockk<Context>(relaxed = true) {
            every { filesDir } returns File(tmp, "files").apply { mkdirs() }
            every { cacheDir } returns cacheRoot
        }
        val snapshot = CloudSyncCodec.CloudMetaSnapshot(
            updatedAtMs = 1_700_000_000L,
            syncedFiles = listOf(
                CloudSyncCodec.CloudSyncedFileRecord(
                    localPath = "/storage/DCIM/other_channel.jpg",
                    telegramMessageId = 701L,
                    sha256 = "abc123",
                    size = 1024L,
                    syncedAt = 1_700_000_000L,
                    channelId = 888_888L,
                ),
                CloudSyncCodec.CloudSyncedFileRecord(
                    localPath = "/storage/DCIM/saved_msg.jpg",
                    telegramMessageId = 702L,
                    sha256 = "def456",
                    size = 2048L,
                    syncedAt = 1_700_000_000L,
                    channelId = null,
                ),
            ),
        )
        val snapFile = File(tmp, CloudSyncCodec.META_SNAPSHOT_FILE)
        snapFile.writeBytes(CloudSyncCodec.encodeMetaGzip(snapshot))

        val snapMsg = TelegramMessage(
            id = 56L,
            chatId = 999L,
            fileName = CloudSyncCodec.META_SNAPSHOT_FILE,
            fileSize = snapFile.length(),
            mimeType = "application/gzip",
            date = 1_700_000_000L,
            thumbnailPath = null,
            fileRemoteId = "rem_meta_56",
            isImage = false,
            isVideo = false,
            isAudio = false,
            isDocument = true,
        )
        val tg = mockk<TelegramClient>(relaxed = true) {
            coEvery { getOrCreateSystemChannel() } returns 999L
            coEvery { searchMessages(999L, CloudSyncCodec.META_SNAPSHOT_FILE, 20) } returns listOf(snapMsg)
            every { downloadFile("rem_meta_56", "") } returns flowOf(DownloadUpdate.Done(snapFile.absolutePath))
        }
        val folderDao = mockk<FolderDao>(relaxed = true) {
            coEvery { getAll() } returns emptyList()
        }
        val syncedDao = mockk<SyncedFileDao>(relaxed = true) {
            coEvery { getAll() } returns emptyList()
        }
        val prefs = mockk<AppPreferences>(relaxed = true) {
            every { data } returns MutableStateFlow(AppPreferencesData())
        }
        val mgr = CloudSyncManager(
            ctx = ctx,
            telegramClient = tg,
            folderDao = folderDao,
            fileCacheDao = mockk<FileCacheDao>(relaxed = true),
            zipEntryDao = mockk<ZipEntryDao>(relaxed = true),
            trashEntryDao = mockk<TrashEntryDao>(relaxed = true),
            syncedFileDao = syncedDao,
            albumDao = mockk<AlbumDao>(relaxed = true),
            preferences = prefs,
            backupCrypto = mockk<BackupCrypto>(relaxed = true),
            dispatchers = dispatchers,
        )

        val ok = mgr.syncFromCloud()
        assertThat(ok).isTrue()
        coVerify(exactly = 1) {
            syncedDao.upsertAll(
                match { list ->
                    list.size == 1 &&
                        list.single().localPath == "/storage/DCIM/saved_msg.jpg" &&
                        list.single().folderId == null
                },
            )
        }
    }

    @Test
    fun `onFilesDeleted ignores system chat and uploadSnapshot tracks bounded snapshot IDs`(
        @TempDir tmp: File,
    ) = runTest {
        val d = UnconfinedTestDispatcher(testScheduler)
        val dispatchers = object : DispatchersProvider {
            override val main: CoroutineDispatcher = d
            override val io: CoroutineDispatcher = d
            override val default: CoroutineDispatcher = d
            override val unconfined: CoroutineDispatcher = d
        }
        val ctx = mockk<Context>(relaxed = true) {
            every { filesDir } returns File(tmp, "files").apply { mkdirs() }
            every { cacheDir } returns File(tmp, "cache").apply { mkdirs() }
        }
        val syncedDao = mockk<SyncedFileDao>(relaxed = true)
        val mgr = CloudSyncManager(
            ctx = ctx,
            telegramClient = mockk<TelegramClient>(relaxed = true),
            folderDao = mockk<FolderDao>(relaxed = true),
            fileCacheDao = mockk<FileCacheDao>(relaxed = true),
            zipEntryDao = mockk<ZipEntryDao>(relaxed = true),
            trashEntryDao = mockk<TrashEntryDao>(relaxed = true),
            syncedFileDao = syncedDao,
            albumDao = mockk<AlbumDao>(relaxed = true),
            preferences = mockk<AppPreferences>(relaxed = true) {
                every { data } returns MutableStateFlow(AppPreferencesData())
            },
            backupCrypto = mockk<BackupCrypto>(relaxed = true),
            dispatchers = dispatchers,
        )

        mgr.registerSystemChatId(999L)
        mgr.onFilesDeleted(chatId = 999L, messageIds = listOf(1L, 2L), permanent = true)
        coVerify(exactly = 0) { syncedDao.deleteByMessageIds(any()) }

        for (id in 1L..140L) {
            mgr.recordUploadedSnapshotId(id)
        }
        assertThat(mgr.isRecentlyUploadedSnapshotId(1L)).isFalse()
        assertThat(mgr.isRecentlyUploadedSnapshotId(140L)).isTrue()

        mgr.clearInMemoryState()
        assertThat(mgr.isSystemChat(999L)).isFalse()
        assertThat(mgr.isRecentlyUploadedSnapshotId(140L)).isFalse()
    }
}
