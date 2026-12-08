package com.tgdrive.core.download

import android.content.Context
import android.net.Uri
import com.google.common.truth.Truth.assertThat
import com.tgdrive.core.common.DispatchersProvider
import com.tgdrive.core.common.NetworkMonitor
import com.tgdrive.core.datastore.AppPreferences
import com.tgdrive.core.datastore.AppPreferencesData
import com.tgdrive.core.db.dao.FileCacheDao
import com.tgdrive.core.db.dao.PendingUploadDao
import com.tgdrive.core.db.dao.TrashEntryDao
import com.tgdrive.core.db.dao.ZipEntryDao
import com.tgdrive.core.db.entity.PendingUploadEntity
import com.tgdrive.core.download.sync.CloudSyncManager
import com.tgdrive.core.security.BackupCrypto
import com.tgdrive.core.security.KeystoreHelper
import com.tgdrive.core.telegram.AuthorizationState
import com.tgdrive.core.telegram.TelegramClient
import com.tgdrive.core.telegram.UploadResult
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File

class TransferPersistenceTest {

    private fun testDispatchers(d: CoroutineDispatcher): DispatchersProvider =
        object : DispatchersProvider {
            override val main: CoroutineDispatcher = d
            override val io: CoroutineDispatcher = d
            override val default: CoroutineDispatcher = d
            override val unconfined: CoroutineDispatcher = d
        }

    private fun fakeContext(root: File): Context {
        val cache = File(root, "cache").apply { mkdirs() }
        val files = File(root, "files").apply { mkdirs() }
        return mockk(relaxed = true) {
            every { cacheDir } returns cache
            every { filesDir } returns files
        }
    }

    private fun fakeKeystoreHelper(): KeystoreHelper {
        val store = mutableMapOf<String, String>()
        return mockk(relaxed = true) {
            every { getString(any(), any()) } answers {
                store[firstArg()] ?: secondArg<String?>()
            }
            every { putString(any(), any()) } answers {
                store[firstArg()] = secondArg()
                true
            }
            every { remove(any()) } answers {
                store.remove(firstArg())
                true
            }
        }
    }

    @Test
    fun `UploadTracker persists completed and cancelled uploads across restart and deletes dismissed`() {
        val tmp = java.nio.file.Files.createTempDirectory("ut_persist").toFile()
        try {
            val ctx = fakeContext(tmp)
            val tracker1 = UploadTracker(ctx)
            tracker1.start("u1", "video.mp4", 1024L, chatId = 10L)
            tracker1.completeUpload("u1", detail = "Uploaded")
            tracker1.start("u2", "notes.txt", 256L, chatId = 10L)
            tracker1.markCancelled("u2")
            tracker1.start("u3", "temp.bin", 128L, chatId = 10L)
            tracker1.markFailed("u3", "Network error")
            tracker1.dismiss("u3")

            val tracker2 = UploadTracker(ctx)
            val items = tracker2.state.value.items
            assertThat(items.map { it.id }).containsExactly("u1", "u2")
            assertThat(items.first { it.id == "u1" }.status).isEqualTo(UploadStatus.DONE)
            assertThat(items.first { it.id == "u2" }.status).isEqualTo(UploadStatus.CANCELLED)
        } finally {
            tmp.deleteRecursively()
        }
    }

    @Test
    fun `UploadManager auto-resumes interrupted upload when authState is already Ready`(@TempDir tmp: File) = runTest {
        val d = StandardTestDispatcher(testScheduler)
        val ctx = fakeContext(tmp)
        val src = File(tmp, "resume.txt").apply { writeText("hello") }
        val uri = mockk<Uri>(relaxed = true) {
            every { scheme } returns "file"
            every { path } returns src.absolutePath
            every { lastPathSegment } returns "resume.txt"
        }
        val crypto = BackupCrypto(fakeKeystoreHelper())
        val spec = UploadRetrySpec.SingleFile(
            chatId = 77L,
            file = UploadFileItem(
                uri = uri,
                displayName = "resume.txt",
                mimeType = "text/plain",
                sizeBytes = src.length(),
            ),
            options = NormalUploadOptions(conflictStrategy = UploadConflictStrategy.KEEP_BOTH),
        )
        val (kind, payload) = UploadRetrySpecCodec.serialize(spec, crypto)!!
        val row = PendingUploadEntity(
            id = "ul_restart_1",
            kind = kind,
            chatId = 77L,
            displayName = "resume.txt",
            totalBytes = src.length(),
            status = UploadStatus.UPLOADING.name,
            payloadJson = payload,
            isEncrypted = false,
            createdAtMs = 1_000L,
        )
        val pendingDao = mockk<PendingUploadDao>(relaxed = true) {
            coEvery { getAll() } returns listOf(row)
        }
        val tg = mockk<TelegramClient>(relaxed = true) {
            every { authState } returns MutableStateFlow<AuthorizationState>(AuthorizationState.Ready)
            coEvery { maxUploadSizeBytes() } returns TelegramClient.MAX_FILE_SIZE_STANDARD
            coEvery { uploadFile(any(), any(), any(), any(), any()) } returns
                UploadResult(messageId = 9001L, remoteId = "rem_9001")
        }
        val tracker = UploadTracker(ctx)
        val detector = DuplicateDetector(
            ctx = ctx,
            telegramClient = tg,
            fileCacheDao = mockk(relaxed = true) { coEvery { forChat(any()) } returns emptyList() },
            trashEntryDao = mockk<TrashEntryDao>(relaxed = true),
            cloudSyncManager = mockk(relaxed = true),
            backupCrypto = crypto,
            dispatchers = testDispatchers(d),
        )
        io.mockk.mockkStatic(Uri::class)
        try {
            every { Uri.parse(any()) } answers {
                val raw = firstArg<String>()
                if (raw.startsWith("file:")) {
                    val f = File(raw.removePrefix("file:"))
                    mockk<Uri>(relaxed = true) {
                        every { scheme } returns "file"
                        every { path } returns f.absolutePath
                        every { lastPathSegment } returns f.name
                        every { this@mockk.toString() } returns raw
                    }
                } else {
                    uri
                }
            }
            every { uri.toString() } returns "file://${src.absolutePath}"
            val manager = UploadManager(
                ctx = ctx,
                telegramClient = tg,
                fileCacheDao = mockk(relaxed = true) { coEvery { forChat(any()) } returns emptyList() },
                zipEntryDao = mockk<ZipEntryDao>(relaxed = true),
                pendingUploadDao = pendingDao,
                mediaThumbnailCache = mockk(relaxed = true),
                uploadTracker = tracker,
                backupCrypto = crypto,
                cloudSyncManager = mockk<CloudSyncManager>(relaxed = true),
                duplicateDetector = detector,
                appPreferences = mockk<AppPreferences>(relaxed = true) {
                    every { data } returns flowOf(AppPreferencesData())
                },
                networkMonitor = mockk<NetworkMonitor>(relaxed = true) {
                    every { isUnmetered } returns MutableStateFlow(true)
                    every { isCurrentlyUnmetered() } returns true
                },
                smartRulesEngine = mockk(relaxed = true),
                dispatchers = testDispatchers(d),
            )

            advanceUntilIdle()

            val restored = manager.uploads.value.items.firstOrNull { it.id == "ul_restart_1" }
            assertThat(restored?.status).isEqualTo(UploadStatus.DONE)
            coVerify { pendingDao.deleteById("ul_restart_1") }
        } finally {
            io.mockk.unmockkStatic(Uri::class)
        }
    }

    @Test
    fun `UploadManager dismissUpload removes from UploadTracker and PendingUploadDao`(
        @TempDir tmp: File,
    ) = runTest {
        val d = StandardTestDispatcher(testScheduler)
        val ctx = fakeContext(tmp)
        val pendingDao = mockk<PendingUploadDao>(relaxed = true) {
            coEvery { getAll() } returns emptyList()
        }
        val tg = mockk<TelegramClient>(relaxed = true) {
            every { authState } returns MutableStateFlow<AuthorizationState>(AuthorizationState.WaitInitialization)
        }
        val tracker = UploadTracker(ctx)
        tracker.start("ul_fail", "bad.bin", 100L, chatId = 5L)
        tracker.markFailed("ul_fail", "boom")

        val crypto = BackupCrypto(fakeKeystoreHelper())
        val manager = UploadManager(
            ctx = ctx,
            telegramClient = tg,
            fileCacheDao = mockk(relaxed = true),
            zipEntryDao = mockk(relaxed = true),
            pendingUploadDao = pendingDao,
            mediaThumbnailCache = mockk(relaxed = true),
            uploadTracker = tracker,
            backupCrypto = crypto,
            cloudSyncManager = mockk(relaxed = true),
            duplicateDetector = mockk(relaxed = true),
            appPreferences = mockk<AppPreferences>(relaxed = true) {
                every { data } returns flowOf(AppPreferencesData())
            },
            networkMonitor = mockk<NetworkMonitor>(relaxed = true) {
                every { isUnmetered } returns MutableStateFlow(true)
            },
            smartRulesEngine = mockk(relaxed = true),
            dispatchers = testDispatchers(d),
        )

        manager.dismissUpload("ul_fail")
        advanceUntilIdle()

        assertThat(manager.uploads.value.items).isEmpty()
        coVerify { pendingDao.deleteById("ul_fail") }
    }

    @Test
    fun `DownloadManager cancel marks CANCELLED and persists immediately`(
        @TempDir tmp: File,
    ) = runTest {
        val d = StandardTestDispatcher(testScheduler)
        val ctx = fakeContext(tmp)
        val queueFile = File(ctx.filesDir, "download_queue.json")
        val store = DownloadQueueStore.createForTest(queueFile)
        val tg = mockk<TelegramClient>(relaxed = true) {
            every { authState } returns MutableStateFlow<AuthorizationState>(AuthorizationState.WaitInitialization)
            every { downloadFile(any(), any()) } returns emptyFlow()
        }
        val pinStore = mockk<OfflinePinStore>(relaxed = true) {
            every { getPinnedFilePathSync(any(), any()) } returns null
        }
        val dm = DownloadManager(
            ctx = ctx,
            telegramClient = tg,
            dispatchers = testDispatchers(d),
            offlinePinStore = pinStore,
            appPreferences = mockk<AppPreferences>(relaxed = true) {
                every { data } returns flowOf(AppPreferencesData())
            },
            networkMonitor = mockk<NetworkMonitor>(relaxed = true) {
                every { isUnmetered } returns MutableStateFlow(true)
                every { isCurrentlyUnmetered() } returns true
            },
            queueStore = store,
            fileCacheDao = mockk<FileCacheDao>(relaxed = true),
        )
        advanceUntilIdle()

        dm.enqueue(
            DownloadItem(
                id = 42L,
                remoteId = "rem_42",
                fileName = "movie.mkv",
                chatId = 99L,
                totalBytes = 5000L,
            ),
        )
        dm.cancel(99L, 42L)
        advanceUntilIdle()

        val loadedAfterCancel = store.load()
        assertThat(loadedAfterCancel).hasSize(1)
        assertThat(loadedAfterCancel.first().status).isEqualTo(DownloadStatus.CANCELLED)

        dm.dismiss(99L, 42L)
        advanceUntilIdle()
        assertThat(store.load()).isEmpty()
        assertThat(dm.state.value.items).isEmpty()
    }
}
