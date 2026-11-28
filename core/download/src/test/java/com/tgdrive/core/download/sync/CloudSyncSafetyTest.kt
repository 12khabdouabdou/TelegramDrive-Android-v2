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
}
