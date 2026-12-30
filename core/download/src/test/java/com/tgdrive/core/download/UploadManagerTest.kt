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
import com.tgdrive.core.db.entity.FileCacheEntity
import com.tgdrive.core.db.entity.PendingUploadEntity
import com.tgdrive.core.download.sync.CloudSyncManager
import com.tgdrive.core.security.BackupCrypto
import com.tgdrive.core.security.EncryptedFileFormat
import com.tgdrive.core.security.KeystoreHelper
import com.tgdrive.core.telegram.AuthorizationState
import com.tgdrive.core.telegram.TelegramClient
import com.tgdrive.core.telegram.UploadResult
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkStatic
import io.mockk.unmockkStatic
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File
import java.io.IOException

class UploadManagerTest {

    private fun testDispatchers(d: CoroutineDispatcher): DispatchersProvider =
        object : DispatchersProvider {
            override val main: CoroutineDispatcher = d
            override val io: CoroutineDispatcher = d
            override val default: CoroutineDispatcher = d
            override val unconfined: CoroutineDispatcher = d
        }

    private fun fakeContext(cacheRoot: File): Context = mockk(relaxed = true) {
        val filesRoot = File(cacheRoot.parentFile ?: cacheRoot, "files").apply { mkdirs() }
        every { cacheDir } returns cacheRoot
        every { filesDir } returns filesRoot
    }

    private fun fakeKeystoreHelper(): KeystoreHelper {
        val store = mutableMapOf<String, String>()
        return mockk(relaxed = true) {
            every { getString(any(), any()) } answers {
                val key = firstArg<String>()
                val def = secondArg<String?>()
                store[key] ?: def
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

    private fun fileUri(file: File): Uri = mockk(relaxed = true) {
        every { scheme } returns "file"
        every { path } returns file.absolutePath
        every { lastPathSegment } returns file.name
    }

    private fun createManager(
        tmp: File,
        dispatcher: CoroutineDispatcher,
        telegramClient: TelegramClient,
        fileCacheDao: FileCacheDao,
        pendingUploadDao: PendingUploadDao = mockk(relaxed = true) {
            coEvery { getAll() } returns emptyList()
        },
        appPreferences: AppPreferences = mockk(relaxed = true) {
            every { data } returns flowOf(AppPreferencesData())
        },
        networkMonitor: NetworkMonitor = mockk(relaxed = true) {
            every { isUnmetered } returns MutableStateFlow(true)
            every { isCurrentlyUnmetered() } returns true
        },
        cloudSyncManager: CloudSyncManager = mockk(relaxed = true),
        contentStreamBytes: ((Uri) -> ByteArray)? = null,
    ): Pair<UploadManager, UploadTracker> {
        val ctx = fakeContext(File(tmp, "cache").apply { mkdirs() })
        if (contentStreamBytes != null) {
            every { ctx.contentResolver.openInputStream(any()) } answers {
                java.io.ByteArrayInputStream(contentStreamBytes(firstArg()))
            }
        }
        val testDispatcher = testDispatchers(dispatcher)
        val tracker = UploadTracker(
            ctx = ctx,
            queueStore = UploadQueueStore.createForTest(File(ctx.filesDir, "upload_queue.json")),
            dispatchers = testDispatcher,
        )
        val crypto = BackupCrypto(fakeKeystoreHelper())
        val zipEntryDao = mockk<ZipEntryDao>(relaxed = true)
        val trashEntryDao = mockk<TrashEntryDao>(relaxed = true)
        val thumbCache = mockk<MediaThumbnailCache>(relaxed = true) {
            coEvery { generateFromLocalFile(any(), any(), any(), any(), any()) } returns null
        }
        val detector = DuplicateDetector(
            ctx = ctx,
            telegramClient = telegramClient,
            fileCacheDao = fileCacheDao,
            trashEntryDao = trashEntryDao,
            cloudSyncManager = cloudSyncManager,
            backupCrypto = crypto,
            dispatchers = testDispatchers(dispatcher),
        )
        val manager = UploadManager(
            ctx = ctx,
            telegramClient = telegramClient,
            fileCacheDao = fileCacheDao,
            zipEntryDao = zipEntryDao,
            pendingUploadDao = pendingUploadDao,
            mediaThumbnailCache = thumbCache,
            uploadTracker = tracker,
            backupCrypto = crypto,
            cloudSyncManager = cloudSyncManager,
            duplicateDetector = detector,
            appPreferences = appPreferences,
            networkMonitor = networkMonitor,
            smartRulesEngine = mockk(relaxed = true),
            dispatchers = testDispatcher,
        )
        return manager to tracker
    }

    @Test
    fun `SKIP conflict strategy skips existing file before uploading`(@TempDir tmp: File) = runTest {
        val d = StandardTestDispatcher(testScheduler)
        val src = File(tmp, "photo.jpg").apply { writeBytes("img-bytes".toByteArray()) }

        val tg = mockk<TelegramClient>(relaxed = true) {
            coEvery { maxUploadSizeBytes() } returns TelegramClient.MAX_FILE_SIZE_STANDARD
        }
        val dao = mockk<FileCacheDao>(relaxed = true) {
            coEvery { forChat(42L) } returns listOf(
                FileCacheEntity(
                    messageId = 100L,
                    chatId = 42L,
                    fileName = "photo.jpg",
                    fileSize = 9L,
                    mimeType = "image/jpeg",
                    thumbnailPath = null,
                    remoteId = "r1",
                    date = 1L,
                ),
            )
        }
        val (manager, tracker) = createManager(tmp, d, tg, dao)
        advanceUntilIdle()

        manager.enqueueFiles(
            chatId = 42L,
            files = listOf(UploadFileItem(fileUri(src), "photo.jpg", "image/jpeg", src.length())),
            options = NormalUploadOptions(conflictStrategy = UploadConflictStrategy.SKIP),
        )
        advanceUntilIdle()

        coVerify(exactly = 0) { tg.uploadFile(any(), any(), any(), any(), any()) }
        assertThat(tracker.state.value.items.single().status).isEqualTo(UploadStatus.DONE)
    }

    @Test
    fun `KEEP_BOTH renames colliding filename while preserving extension`(@TempDir tmp: File) = runTest {
        val d = StandardTestDispatcher(testScheduler)
        val src = File(tmp, "doc.pdf").apply { writeBytes("pdf-data".toByteArray()) }
        var uploadedName: String? = null

        val tg = mockk<TelegramClient>(relaxed = true) {
            coEvery { maxUploadSizeBytes() } returns TelegramClient.MAX_FILE_SIZE_STANDARD
            coEvery { uploadFile(any(), any(), any(), any(), any()) } answers {
                uploadedName = thirdArg()
                UploadResult(messageId = 55L, remoteId = "rem55")
            }
        }
        val dao = mockk<FileCacheDao>(relaxed = true) {
            coEvery { forChat(7L) } returns listOf(
                FileCacheEntity(
                    messageId = 10L,
                    chatId = 7L,
                    fileName = "doc.pdf",
                    fileSize = 4L,
                    mimeType = "application/pdf",
                    thumbnailPath = null,
                    remoteId = "r10",
                    date = 1L,
                ),
            )
        }
        val (manager, _) = createManager(tmp, d, tg, dao)
        advanceUntilIdle()

        manager.enqueueFiles(
            chatId = 7L,
            files = listOf(UploadFileItem(fileUri(src), "doc.pdf", "application/pdf", src.length())),
            options = NormalUploadOptions(conflictStrategy = UploadConflictStrategy.KEEP_BOTH),
        )
        advanceUntilIdle()

        assertThat(uploadedName).isEqualTo("doc (1).pdf")
    }

    @Test
    fun `encrypted upload produces TGE2 file decryptable with custom passphrase`(@TempDir tmp: File) = runTest {
        val d = StandardTestDispatcher(testScheduler)
        val payload = "secret contract content ".repeat(100).toByteArray()
        val src = File(tmp, "secret.txt").apply { writeBytes(payload) }
        val uploadedCopy = File(tmp, "captured.tgenc")
        val upserted = mutableListOf<List<FileCacheEntity>>()

        val tg = mockk<TelegramClient>(relaxed = true) {
            coEvery { maxUploadSizeBytes() } returns TelegramClient.MAX_FILE_SIZE_STANDARD
            coEvery { uploadFile(any(), any(), any(), any(), any()) } answers {
                File(secondArg<String>()).copyTo(uploadedCopy, overwrite = true)
                UploadResult(messageId = 77L, remoteId = "rem77")
            }
        }
        val dao = mockk<FileCacheDao>(relaxed = true) {
            coEvery { forChat(9L) } returns emptyList()
            coEvery { upsertAll(capture(upserted)) } returns Unit
        }
        val (manager, tracker) = createManager(tmp, d, tg, dao)
        advanceUntilIdle()

        manager.enqueueFiles(
            chatId = 9L,
            files = listOf(UploadFileItem(fileUri(src), "secret.txt", "text/plain", src.length())),
            options = NormalUploadOptions(
                encryption = UploadEncryptionSpec(
                    enabled = true,
                    useSavedPassphrase = false,
                    customPassphrase = "my-strong-passphrase",
                ),
            ),
        )
        advanceUntilIdle()

        assertThat(tracker.state.value.items.single().status).isEqualTo(UploadStatus.DONE)
        assertThat(upserted.single().single().fileName).isEqualTo("secret.txt.tgenc")
        assertThat(upserted.single().single().isEncryptedVault).isTrue()
        assertThat(manager.detectEncryptedFormat(uploadedCopy)).isEqualTo(EncryptedFileFormat.PASSPHRASE_TGE2)

        val wrong = manager.decryptLocalFile(uploadedCopy, "secret.txt.tgenc", passphrase = "wrong")
        assertThat(wrong).isInstanceOf(DecryptOutcome.WrongPassphrase::class.java)

        val ok = manager.decryptLocalFile(uploadedCopy, "secret.txt.tgenc", passphrase = "my-strong-passphrase")
        assertThat(ok).isInstanceOf(DecryptOutcome.Success::class.java)
        val success = ok as DecryptOutcome.Success
        assertThat(success.displayName).isEqualTo("secret.txt")
        assertThat(success.file.readBytes()).isEqualTo(payload)
    }

    @Test
    fun `transient upload failure retries and succeeds, and failed non-transient item can be manually retried`(@TempDir tmp: File) = runTest {
        val d = StandardTestDispatcher(testScheduler)
        val src = File(tmp, "note.txt").apply { writeBytes("hello world".toByteArray()) }
        var transientAttempts = 0

        val tg = mockk<TelegramClient>(relaxed = true) {
            coEvery { maxUploadSizeBytes() } returns TelegramClient.MAX_FILE_SIZE_STANDARD
            coEvery { uploadFile(any(), any(), any(), any(), any()) } answers {
                transientAttempts++
                if (transientAttempts == 1) throw IOException("network timeout")
                UploadResult(messageId = 88L, remoteId = "rem88")
            }
        }
        val dao = mockk<FileCacheDao>(relaxed = true) {
            coEvery { forChat(5L) } returns emptyList()
        }
        val (manager, tracker) = createManager(tmp, d, tg, dao)
        advanceUntilIdle()

        manager.enqueueFiles(
            chatId = 5L,
            files = listOf(UploadFileItem(fileUri(src), "note.txt", "text/plain", src.length())),
        )
        advanceUntilIdle()

        assertThat(transientAttempts).isEqualTo(2)
        assertThat(tracker.state.value.items.single().status).isEqualTo(UploadStatus.DONE)

        // Now test permanent-first failure followed by manual retry()
        var failHard = true
        coEvery { tg.uploadFile(any(), any(), any(), any(), any()) } answers {
            if (failHard) throw IllegalStateException("server rejected")
            UploadResult(messageId = 99L, remoteId = "rem99")
        }
        manager.enqueueFiles(
            chatId = 5L,
            files = listOf(UploadFileItem(fileUri(src), "second.txt", "text/plain", src.length())),
        )
        advanceUntilIdle()

        val failedItem = tracker.state.value.items.first { it.fileName == "second.txt" }
        assertThat(failedItem.status).isEqualTo(UploadStatus.FAILED)
        assertThat(failedItem.canRetry).isTrue()

        failHard = false
        manager.retry(failedItem.id)
        advanceUntilIdle()

        val retriedItem = tracker.state.value.items.first { it.id == failedItem.id }
        assertThat(retriedItem.status).isEqualTo(UploadStatus.DONE)
    }

    @Test
    fun `pause stops active upload, ignores trailing progress, and resume completes`(@TempDir tmp: File) = runTest {
        val d = StandardTestDispatcher(testScheduler)
        val src = File(tmp, "video.mp4").apply { writeBytes("video-stream-payload".toByteArray()) }
        var allowFinish = false

        val tg = mockk<TelegramClient>(relaxed = true) {
            coEvery { maxUploadSizeBytes() } returns TelegramClient.MAX_FILE_SIZE_STANDARD
            coEvery { uploadFile(any(), any(), any(), any(), any()) } coAnswers {
                val progressCb = arg<(Long, Long) -> Unit>(4)
                progressCb(500L, 1000L)
                if (!allowFinish) {
                    kotlinx.coroutines.delay(60_000L)
                }
                UploadResult(messageId = 201L, remoteId = "rem201")
            }
        }
        val dao = mockk<FileCacheDao>(relaxed = true) {
            coEvery { forChat(12L) } returns emptyList()
        }
        val (manager, tracker) = createManager(tmp, d, tg, dao)
        runCurrent()

        manager.enqueueFiles(
            chatId = 12L,
            files = listOf(UploadFileItem(fileUri(src), "video.mp4", "video/mp4", src.length())),
        )
        runCurrent()

        val id = tracker.state.value.items.single().id
        manager.pause(id)
        runCurrent()
        assertThat(tracker.state.value.items.single().status).isEqualTo(UploadStatus.PAUSED)

        // Trailing TDLib progress tick must never resurrect a paused item.
        tracker.updateProgress(id, 900L, 1000L)
        assertThat(tracker.state.value.items.single().status).isEqualTo(UploadStatus.PAUSED)

        allowFinish = true
        manager.resume(id)
        advanceUntilIdle()

        val finalItem = tracker.state.value.items.single()
        assertThat(finalItem.status).isEqualTo(UploadStatus.DONE)
    }

    @Test
    fun `cancel stops active upload and ignores trailing progress updates`(@TempDir tmp: File) = runTest {
        val d = StandardTestDispatcher(testScheduler)
        val src = File(tmp, "archive.zip").apply { writeBytes("zip-payload".toByteArray()) }

        val tg = mockk<TelegramClient>(relaxed = true) {
            coEvery { maxUploadSizeBytes() } returns TelegramClient.MAX_FILE_SIZE_STANDARD
            coEvery { uploadFile(any(), any(), any(), any(), any()) } coAnswers {
                val progressCb = arg<(Long, Long) -> Unit>(4)
                progressCb(300L, 1000L)
                kotlinx.coroutines.delay(60_000L)
                UploadResult(messageId = 301L, remoteId = "rem301")
            }
        }
        val dao = mockk<FileCacheDao>(relaxed = true) {
            coEvery { forChat(15L) } returns emptyList()
        }
        val (manager, tracker) = createManager(tmp, d, tg, dao)
        runCurrent()

        manager.enqueueFiles(
            chatId = 15L,
            files = listOf(UploadFileItem(fileUri(src), "archive.zip", "application/zip", src.length())),
        )
        runCurrent()

        val id = tracker.state.value.items.single().id
        manager.cancel(id)
        advanceUntilIdle()

        assertThat(tracker.state.value.items.single().status).isEqualTo(UploadStatus.CANCELLED)
        tracker.updateProgress(id, 850L, 1000L)
        advanceUntilIdle()
        assertThat(tracker.state.value.items.single().status).isEqualTo(UploadStatus.CANCELLED)
    }

    @Test
    fun `persisted pending upload restores as PAUSED on startup and resumes to DONE`(@TempDir tmp: File) = runTest {
        val d = StandardTestDispatcher(testScheduler)
        val src = File(tmp, "restored.txt").apply { writeBytes("persist-payload".toByteArray()) }
        mockkStatic(Uri::class)
        try {
            val fakeUri = fileUri(src)
            every { Uri.parse("file://${src.absolutePath}") } returns fakeUri

            val savedPayload = listOf(
                "chatId=77",
                "uri=file://${src.absolutePath}",
                "name=restored.txt",
                "mime=text/plain",
                "size=${src.length()}",
                "vpath=",
                "mtime=0",
                "conflict=KEEP_BOTH",
                "split=true",
                "wifi=false",
                "enc=false",
                "vault=true",
            ).joinToString("\n")
            val pendingDao = mockk<PendingUploadDao>(relaxed = true) {
                coEvery { getAll() } returns listOf(
                    PendingUploadEntity(
                        id = "ul_saved_1",
                        kind = "SINGLE",
                        chatId = 77L,
                        displayName = "restored.txt",
                        totalBytes = src.length(),
                        status = "QUEUED",
                        payloadJson = savedPayload,
                        isEncrypted = false,
                    ),
                )
            }
            val tg = mockk<TelegramClient>(relaxed = true) {
                coEvery { maxUploadSizeBytes() } returns TelegramClient.MAX_FILE_SIZE_STANDARD
                coEvery { uploadFile(any(), any(), any(), any(), any()) } returns
                    UploadResult(messageId = 401L, remoteId = "rem401")
            }
            val dao = mockk<FileCacheDao>(relaxed = true) {
                coEvery { forChat(77L) } returns emptyList()
            }
            val (manager, tracker) = createManager(
                tmp = tmp,
                dispatcher = d,
                telegramClient = tg,
                fileCacheDao = dao,
                pendingUploadDao = pendingDao,
            )
            runCurrent()

            val restored = tracker.state.value.items.single()
            assertThat(restored.id).isEqualTo("ul_saved_1")
            assertThat(restored.status).isEqualTo(UploadStatus.PAUSED)
            assertThat(restored.canRetry).isTrue()

            manager.resume("ul_saved_1")
            runCurrent()

            assertThat(tracker.state.value.items.single().status).isEqualTo(UploadStatus.DONE)
            coVerify { tg.uploadFile(77L, any(), "restored.txt", "text/plain", any()) }
            coVerify { pendingDao.deleteById("ul_saved_1") }
        } finally {
            unmockkStatic(Uri::class)
        }
    }

    @Test
    fun `wifiOnly upload defers on metered network and auto-resumes when unmetered`(@TempDir tmp: File) = runTest {
        val d = StandardTestDispatcher(testScheduler)
        val src = File(tmp, "wifi.bin").apply { writeBytes("wifi-payload".toByteArray()) }
        val unmeteredFlow = MutableStateFlow(false)
        val net = mockk<NetworkMonitor>(relaxed = true) {
            every { isUnmetered } returns unmeteredFlow
            every { isCurrentlyUnmetered() } answers { unmeteredFlow.value }
        }
        val tg = mockk<TelegramClient>(relaxed = true) {
            coEvery { maxUploadSizeBytes() } returns TelegramClient.MAX_FILE_SIZE_STANDARD
            coEvery { uploadFile(any(), any(), any(), any(), any()) } returns
                UploadResult(messageId = 501L, remoteId = "rem501")
        }
        val dao = mockk<FileCacheDao>(relaxed = true) {
            coEvery { forChat(88L) } returns emptyList()
        }
        val (manager, tracker) = createManager(
            tmp = tmp,
            dispatcher = d,
            telegramClient = tg,
            fileCacheDao = dao,
            networkMonitor = net,
        )
        runCurrent()

        manager.enqueueFiles(
            chatId = 88L,
            files = listOf(UploadFileItem(fileUri(src), "wifi.bin", "application/octet-stream", src.length())),
            options = NormalUploadOptions(wifiOnly = true),
        )
        runCurrent()

        val deferred = tracker.state.value.items.single()
        assertThat(deferred.status).isEqualTo(UploadStatus.PAUSED)
        assertThat(deferred.statusDetail).isEqualTo("Waiting for Wi-Fi…")
        coVerify(exactly = 0) { tg.uploadFile(any(), any(), any(), any(), any()) }

        unmeteredFlow.value = true
        runCurrent()

        val completed = tracker.state.value.items.single()
        assertThat(completed.status).isEqualTo(UploadStatus.DONE)
        coVerify(exactly = 1) { tg.uploadFile(88L, any(), "wifi.bin", any(), any()) }
    }

    @Test
    fun `REPLACE conflict strategy scopes replacement to matching virtualPath`(@TempDir tmp: File) = runTest {
        val d = StandardTestDispatcher(testScheduler)
        val src = File(tmp, "report.pdf").apply { writeBytes("updated-report".toByteArray()) }

        val tg = mockk<TelegramClient>(relaxed = true) {
            coEvery { maxUploadSizeBytes() } returns TelegramClient.MAX_FILE_SIZE_STANDARD
            coEvery { uploadFile(any(), any(), any(), any(), any()) } returns
                UploadResult(messageId = 99L, remoteId = "rem99")
        }
        val dao = mockk<FileCacheDao>(relaxed = true) {
            coEvery { forChat(42L) } returns listOf(
                FileCacheEntity(
                    messageId = 10L,
                    chatId = 42L,
                    fileName = "report.pdf",
                    fileSize = 10L,
                    mimeType = "application/pdf",
                    thumbnailPath = null,
                    remoteId = "r10",
                    date = 1L,
                    virtualPath = "Work",
                ),
                FileCacheEntity(
                    messageId = 20L,
                    chatId = 42L,
                    fileName = "report.pdf",
                    fileSize = 10L,
                    mimeType = "application/pdf",
                    thumbnailPath = null,
                    remoteId = "r20",
                    date = 1L,
                    virtualPath = "Personal",
                ),
            )
        }
        val (manager, tracker) = createManager(tmp, d, tg, dao)
        runCurrent()

        manager.enqueueFiles(
            chatId = 42L,
            files = listOf(UploadFileItem(fileUri(src), "report.pdf", "application/pdf", src.length())),
            options = NormalUploadOptions(
                conflictStrategy = UploadConflictStrategy.REPLACE,
                virtualPath = "Personal",
            ),
        )
        advanceUntilIdle()

        assertThat(tracker.state.value.items.single().status).isEqualTo(UploadStatus.DONE)
        coVerify(exactly = 1) { tg.deleteMessage(42L, 20L) }
        coVerify(exactly = 0) { tg.deleteMessage(42L, 10L) }
    }

    @Test
    fun `pausing one file in a batch does not cancel sibling uploads`(@TempDir tmp: File) = runTest {
        val d = StandardTestDispatcher(testScheduler)
        val fileA = File(tmp, "a.bin").apply { writeBytes("alpha".toByteArray()) }
        val fileB = File(tmp, "b.bin").apply { writeBytes("beta".toByteArray()) }
        val aStarted = CompletableDeferred<Unit>()

        val tg = mockk<TelegramClient>(relaxed = true) {
            coEvery { maxUploadSizeBytes() } returns TelegramClient.MAX_FILE_SIZE_STANDARD
            coEvery { uploadFile(any(), any(), any(), any(), any()) } coAnswers {
                val name = thirdArg<String>()
                if (name == "a.bin") {
                    aStarted.complete(Unit)
                    awaitCancellation()
                }
                UploadResult(messageId = 701L, remoteId = "rem701")
            }
        }
        val dao = mockk<FileCacheDao>(relaxed = true) {
            coEvery { forChat(55L) } returns emptyList()
        }
        val (manager, tracker) = createManager(tmp, d, tg, dao)
        runCurrent()

        manager.enqueueFiles(
            chatId = 55L,
            files = listOf(
                UploadFileItem(fileUri(fileA), "a.bin", "application/octet-stream", fileA.length()),
                UploadFileItem(fileUri(fileB), "b.bin", "application/octet-stream", fileB.length()),
            ),
        )
        runCurrent()
        aStarted.await()

        val idA = tracker.state.value.items.first { it.fileName == "a.bin" }.id
        manager.pause(idA)
        advanceUntilIdle()

        val items = tracker.state.value.items.associateBy { it.fileName }
        assertThat(items["a.bin"]?.status).isEqualTo(UploadStatus.PAUSED)
        assertThat(items["b.bin"]?.status).isEqualTo(UploadStatus.DONE)
    }

    @Test
    fun `file URI uploads without extra staging copy and syncs virtualPath to CloudSyncManager`(@TempDir tmp: File) = runTest {
        val d = StandardTestDispatcher(testScheduler)
        val src = File(tmp, "contract.pdf").apply { writeBytes("pdf-payload".toByteArray()) }
        var uploadedLocalPath: String? = null

        val tg = mockk<TelegramClient>(relaxed = true) {
            coEvery { maxUploadSizeBytes() } returns TelegramClient.MAX_FILE_SIZE_STANDARD
            coEvery { uploadFile(any(), any(), any(), any(), any()) } answers {
                uploadedLocalPath = secondArg()
                UploadResult(messageId = 808L, remoteId = "rem808")
            }
        }
        val dao = mockk<FileCacheDao>(relaxed = true) {
            coEvery { forChat(33L) } returns emptyList()
        }
        val cloudSync = mockk<CloudSyncManager>(relaxed = true)
        val (manager, tracker) = createManager(tmp, d, tg, dao, cloudSyncManager = cloudSync)
        runCurrent()

        manager.enqueueFiles(
            chatId = 33L,
            files = listOf(UploadFileItem(fileUri(src), "contract.pdf", "application/pdf", src.length())),
            options = NormalUploadOptions(virtualPath = "Docs/2026"),
        )
        advanceUntilIdle()

        assertThat(tracker.state.value.items.single().status).isEqualTo(UploadStatus.DONE)
        assertThat(uploadedLocalPath).isEqualTo(src.absolutePath)
        assertThat(src.exists()).isTrue()
        coVerify {
            tg.registerUploadMetadata(
                src.absolutePath,
                caption = match { it.contains("tgdrive:path=Docs/2026") && it.contains("tgdrive:sha=") },
                prebuiltThumbnailPath = null,
            )
        }
        coVerify { cloudSync.noteVirtualPathChanged(33L, 808L, "Docs/2026", schedulePush = false) }
        coVerify(exactly = 1) { cloudSync.schedulePushMetadata() }
    }

    @Test
    fun `startup purge immediately deletes leftover upload_staging files`(@TempDir tmp: File) = runTest {
        val d = StandardTestDispatcher(testScheduler)
        val stagingDir = File(tmp, "cache/upload_staging").apply { mkdirs() }
        val leftover = File(stagingDir, "crashed_3gb_leftover.bin").apply { writeBytes("leftover".toByteArray()) }

        val tg = mockk<TelegramClient>(relaxed = true)
        val dao = mockk<FileCacheDao>(relaxed = true)
        createManager(tmp, d, tg, dao)
        runCurrent()

        assertThat(leftover.exists()).isFalse()
    }

    @Test
    fun `enqueueFiles bounds concurrent staged files while uploads are in flight`(@TempDir tmp: File) = runTest {
        val d = StandardTestDispatcher(testScheduler)
        val gate = CompletableDeferred<Unit>()
        val stagingDir = File(tmp, "cache/upload_staging")
        val nextId = java.util.concurrent.atomic.AtomicLong(100L)
        var maxObservedStaged = 0

        val tg = mockk<TelegramClient>(relaxed = true) {
            coEvery { maxUploadSizeBytes() } returns TelegramClient.MAX_FILE_SIZE_STANDARD
            coEvery { uploadFile(any(), any(), any(), any(), any()) } coAnswers {
                val count = stagingDir.walkTopDown().count { it.isFile }
                if (count > maxObservedStaged) maxObservedStaged = count
                gate.await()
                val msgId = nextId.incrementAndGet()
                UploadResult(messageId = msgId, remoteId = "rem_$msgId")
            }
        }
        val dao = mockk<FileCacheDao>(relaxed = true) {
            coEvery { forChat(99L) } returns emptyList()
        }
        val (manager, tracker) = createManager(
            tmp = tmp,
            dispatcher = d,
            telegramClient = tg,
            fileCacheDao = dao,
            contentStreamBytes = { uri -> "sample-content-${uri.lastPathSegment}".toByteArray() },
        )
        runCurrent()

        val items = (1..10).map { idx ->
            val name = "photo_$idx.bin"
            val uri = mockk<Uri>(relaxed = true) {
                every { scheme } returns "content"
                every { authority } returns "com.other.provider"
                every { lastPathSegment } returns name
            }
            UploadFileItem(uri, name, "application/octet-stream", "sample-content-$name".length.toLong())
        }
        manager.enqueueFiles(chatId = 99L, files = items)
        runCurrent()

        val activeStaged = stagingDir.walkTopDown().count { it.isFile }
        assertThat(activeStaged).isAtMost(5)
        assertThat(maxObservedStaged).isAtMost(5)

        gate.complete(Unit)
        advanceUntilIdle()

        assertThat(tracker.state.value.items).hasSize(10)
        assertThat(tracker.state.value.items.all { it.status == UploadStatus.DONE }).isTrue()
        assertThat(stagingDir.walkTopDown().count { it.isFile }).isEqualTo(0)
    }

    @Test
    fun `SKIP detects encrypted and unencrypted duplicates in same folder only`(@TempDir tmp: File) = runTest {
        val d = StandardTestDispatcher(testScheduler)
        val photo = File(tmp, "photo.jpg").apply { writeBytes("jpg".toByteArray()) }
        val secret = File(tmp, "secret.pdf").apply { writeBytes("pdf".toByteArray()) }
        val vault = File(tmp, "vault.jpg").apply { writeBytes("vault".toByteArray()) }
        val fresh = File(tmp, "fresh.txt").apply { writeBytes("fresh".toByteArray()) }

        val nextId = java.util.concurrent.atomic.AtomicLong(500L)
        val tg = mockk<TelegramClient>(relaxed = true) {
            coEvery { maxUploadSizeBytes() } returns TelegramClient.MAX_FILE_SIZE_STANDARD
            coEvery { uploadFile(any(), any(), any(), any(), any()) } answers {
                val id = nextId.incrementAndGet()
                UploadResult(messageId = id, remoteId = "rem_$id")
            }
        }
        val dao = mockk<FileCacheDao>(relaxed = true) {
            coEvery { forChat(81L) } returns listOf(
                FileCacheEntity(
                    messageId = 1L,
                    chatId = 81L,
                    fileName = "photo.jpg",
                    fileSize = 3L,
                    mimeType = "image/jpeg",
                    thumbnailPath = null,
                    remoteId = "r1",
                    date = 1L,
                    virtualPath = "Trips",
                ),
                FileCacheEntity(
                    messageId = 2L,
                    chatId = 81L,
                    fileName = "secret.pdf.tgenc",
                    fileSize = 48L,
                    mimeType = "application/octet-stream",
                    thumbnailPath = null,
                    remoteId = "r2",
                    date = 1L,
                    virtualPath = "Docs",
                    isEncryptedVault = true,
                ),
                FileCacheEntity(
                    messageId = 3L,
                    chatId = 81L,
                    fileName = "vault.jpg.tgenc",
                    fileSize = 48L,
                    mimeType = "application/octet-stream",
                    thumbnailPath = null,
                    remoteId = "r3",
                    date = 1L,
                    virtualPath = "Trips",
                    isEncryptedVault = true,
                ),
            )
        }
        val (manager, tracker) = createManager(tmp, d, tg, dao)
        runCurrent()

        val encSpec = UploadEncryptionSpec(
            enabled = true,
            useSavedPassphrase = false,
            customPassphrase = "pass",
        )
        manager.enqueueFiles(
            chatId = 81L,
            files = listOf(UploadFileItem(fileUri(photo), "photo.jpg", "image/jpeg", photo.length())),
            options = NormalUploadOptions(
                conflictStrategy = UploadConflictStrategy.SKIP,
                encryption = encSpec,
                virtualPath = "Trips",
            ),
        )
        manager.enqueueFiles(
            chatId = 81L,
            files = listOf(UploadFileItem(fileUri(secret), "secret.pdf", "application/pdf", secret.length())),
            options = NormalUploadOptions(
                conflictStrategy = UploadConflictStrategy.SKIP,
                virtualPath = "Docs",
            ),
        )
        manager.enqueueFiles(
            chatId = 81L,
            files = listOf(UploadFileItem(fileUri(vault), "vault.jpg", "image/jpeg", vault.length())),
            options = NormalUploadOptions(
                conflictStrategy = UploadConflictStrategy.SKIP,
                encryption = encSpec,
                virtualPath = "Trips",
            ),
        )
        manager.enqueueFiles(
            chatId = 81L,
            files = listOf(UploadFileItem(fileUri(photo), "photo.jpg", "image/jpeg", photo.length())),
            options = NormalUploadOptions(
                conflictStrategy = UploadConflictStrategy.SKIP,
                virtualPath = "Other",
            ),
        )
        manager.enqueueFiles(
            chatId = 81L,
            files = listOf(
                UploadFileItem(fileUri(fresh), "fresh.txt", "text/plain", fresh.length()),
                UploadFileItem(fileUri(fresh), "fresh.txt", "text/plain", fresh.length()),
            ),
            options = NormalUploadOptions(
                conflictStrategy = UploadConflictStrategy.SKIP,
                virtualPath = "Notes",
            ),
        )
        advanceUntilIdle()

        assertThat(tracker.state.value.items.all { it.status == UploadStatus.DONE }).isTrue()
        coVerify(exactly = 0) { tg.uploadFile(81L, any(), "photo.jpg.tgenc", any(), any()) }
        coVerify(exactly = 0) { tg.uploadFile(81L, any(), "secret.pdf", any(), any()) }
        coVerify(exactly = 0) { tg.uploadFile(81L, any(), "vault.jpg.tgenc", any(), any()) }
        coVerify(exactly = 1) { tg.uploadFile(81L, any(), "photo.jpg", any(), any()) }
        coVerify(exactly = 1) { tg.uploadFile(81L, any(), "fresh.txt", any(), any()) }
    }

    @Test
    fun `encrypted upload uses clean filename, blinded tags, records hash, and scopes hash skip to same subfolder only`(@TempDir tmp: File) = runTest {
        val d = StandardTestDispatcher(testScheduler)
        val payload = "sensitive-contract-content".toByteArray()
        val expectedSha = DuplicateDetector.toHex(java.security.MessageDigest.getInstance("SHA-256").digest(payload))
        val docA = File(tmp, "contract.pdf").apply { writeBytes(payload) }
        val docB = File(tmp, "contract_copy.pdf").apply { writeBytes(payload) }

        val uploadedPaths = mutableListOf<String>()
        val upserted = mutableListOf<FileCacheEntity>()
        val tg = mockk<TelegramClient>(relaxed = true) {
            coEvery { maxUploadSizeBytes() } returns TelegramClient.MAX_FILE_SIZE_STANDARD
            coEvery { uploadFile(any(), any(), any(), any(), any()) } answers {
                uploadedPaths += secondArg<String>()
                UploadResult(messageId = 901L, remoteId = "rem901")
            }
        }
        val stored = mutableListOf<FileCacheEntity>()
        val dao = mockk<FileCacheDao>(relaxed = true) {
            coEvery { countForChat(88L) } answers { stored.size }
            coEvery { forChat(88L) } answers { stored.toList() }
            coEvery { upsertAll(any()) } answers {
                val list = firstArg<List<FileCacheEntity>>()
                stored.addAll(list)
                upserted.addAll(list)
            }
        }
        val cloudSync = mockk<CloudSyncManager>(relaxed = true)
        val (manager, tracker) = createManager(tmp, d, tg, dao, cloudSyncManager = cloudSync)
        runCurrent()

        val encSpec = UploadEncryptionSpec(
            enabled = true,
            useSavedPassphrase = false,
            customPassphrase = "vault-strong-password",
        )
        manager.enqueueFiles(
            chatId = 88L,
            files = listOf(UploadFileItem(fileUri(docA), "contract.pdf", "application/pdf", docA.length())),
            options = NormalUploadOptions(
                conflictStrategy = UploadConflictStrategy.SKIP,
                encryption = encSpec,
                virtualPath = "Work/Q1",
            ),
        )
        advanceUntilIdle()

        assertThat(File(uploadedPaths.single()).name).isEqualTo("contract.pdf.tgenc")
        coVerify {
            tg.registerUploadMetadata(
                any(),
                caption = match {
                    !it.contains("Work/Q1") &&
                        !it.contains(expectedSha) &&
                        it.contains("tgdrive:hpath=") &&
                        it.contains("tgdrive:hsha=")
                },
                prebuiltThumbnailPath = null,
            )
        }
        assertThat(upserted.single().contentSha256).isEqualTo(expectedSha)
        assertThat(upserted.single().originalSize).isEqualTo(payload.size.toLong())
        coVerify {
            cloudSync.noteContentHashRecorded(
                chatId = 88L,
                messageId = 901L,
                sha256 = expectedSha,
                originalSize = payload.size.toLong(),
                isPrivateOrEncrypted = true,
                schedulePush = false,
            )
        }

        // Uploading identical bytes with a different filename into a different subfolder must UPLOAD (scoped to target subfolder only)
        manager.enqueueFiles(
            chatId = 88L,
            files = listOf(UploadFileItem(fileUri(docB), "contract_copy.pdf", "application/pdf", docB.length())),
            options = NormalUploadOptions(
                conflictStrategy = UploadConflictStrategy.SKIP,
                encryption = encSpec,
                virtualPath = "Archive/Old",
            ),
        )
        advanceUntilIdle()

        coVerify(exactly = 2) { tg.uploadFile(88L, any(), any(), any(), any()) }

        // Uploading identical bytes with a different filename into the SAME subfolder must SKIP
        val docC = File(tmp, "contract_same_folder.pdf").apply { writeBytes(payload) }
        manager.enqueueFiles(
            chatId = 88L,
            files = listOf(UploadFileItem(fileUri(docC), "contract_same_folder.pdf", "application/pdf", docC.length())),
            options = NormalUploadOptions(
                conflictStrategy = UploadConflictStrategy.SKIP,
                encryption = encSpec,
                virtualPath = "Work/Q1",
            ),
        )
        advanceUntilIdle()

        coVerify(exactly = 2) { tg.uploadFile(88L, any(), any(), any(), any()) }
        assertThat(tracker.state.value.items.last().status).isEqualTo(UploadStatus.DONE)
        assertThat(tracker.state.value.items.last().statusDetail).contains("Skipped")
    }

    @Test
    fun `normal upload does not check or copy from other Telegram channels`(@TempDir tmp: File) = runTest {
        val d = StandardTestDispatcher(testScheduler)
        val payload = "shared-bytes-in-another-channel".toByteArray()
        val src = File(tmp, "report.pdf").apply { writeBytes(payload) }

        val tg = mockk<TelegramClient>(relaxed = true) {
            coEvery { maxUploadSizeBytes() } returns TelegramClient.MAX_FILE_SIZE_STANDARD
            coEvery { uploadFile(any(), any(), any(), any(), any()) } returns
                UploadResult(messageId = 777L, remoteId = "rem777")
        }
        val otherChatRow = FileCacheEntity(
            messageId = 55L,
            chatId = 999L,
            fileName = "report.pdf",
            fileSize = src.length(),
            mimeType = "application/pdf",
            thumbnailPath = null,
            remoteId = "rem_other_55",
            date = 10L,
            virtualPath = "Docs",
            contentSha256 = "somehash",
        )
        val dao = mockk<FileCacheDao>(relaxed = true) {
            coEvery { forChat(88L) } returns emptyList()
            coEvery { findPublicDuplicateByShaInOtherChats(any(), any()) } returns otherChatRow
            coEvery { findDuplicateInOtherChats(any(), any(), any()) } returns otherChatRow
        }
        val (manager, tracker) = createManager(tmp, d, tg, dao)
        runCurrent()

        manager.enqueueFiles(
            chatId = 88L,
            files = listOf(UploadFileItem(fileUri(src), "report.pdf", "application/pdf", src.length())),
            options = NormalUploadOptions(
                conflictStrategy = UploadConflictStrategy.SKIP,
                virtualPath = "Docs",
            ),
        )
        advanceUntilIdle()

        assertThat(tracker.state.value.items.single().status).isEqualTo(UploadStatus.DONE)
        coVerify(exactly = 0) { dao.findPublicDuplicateByShaInOtherChats(any(), any()) }
        coVerify(exactly = 0) { dao.findDuplicateInOtherChats(any(), any(), any()) }
        coVerify(exactly = 0) { tg.copyFile(any(), any(), any()) }
        coVerify(exactly = 1) { tg.uploadFile(88L, any(), "report.pdf", any(), any()) }
    }

    @Test
    fun `stopping batch upload releases in-flight reservations for re-upload`(@TempDir tmp: File) = runTest {
        val d = StandardTestDispatcher(testScheduler)
        val firstGate = CompletableDeferred<UploadResult>()
        val allowFinish = CompletableDeferred<Boolean>()
        val files = (1..4).map { idx ->
            File(tmp, "batch_$idx.bin").apply { writeBytes("payload-$idx".toByteArray()) }
        }
        val stored = mutableListOf<FileCacheEntity>()
        val uploadedNames = mutableListOf<String>()
        val tg = mockk<TelegramClient>(relaxed = true) {
            coEvery { maxUploadSizeBytes() } returns TelegramClient.MAX_FILE_SIZE_STANDARD
            coEvery { uploadFile(any(), any(), any(), any(), any()) } coAnswers {
                val name = thirdArg<String>()
                if (!allowFinish.isCompleted) {
                    firstGate.await()
                }
                uploadedNames += name
                UploadResult(messageId = (900 + uploadedNames.size).toLong(), remoteId = "rem_${uploadedNames.size}")
            }
        }
        val dao = mockk<FileCacheDao>(relaxed = true) {
            coEvery { countForChat(95L) } answers { stored.size }
            coEvery { forChat(95L) } answers { stored.toList() }
            coEvery { upsertAll(any()) } answers {
                stored.addAll(firstArg<List<FileCacheEntity>>())
            }
        }
        val (manager, tracker) = createManager(tmp, d, tg, dao)
        runCurrent()

        val items = files.map { f -> UploadFileItem(fileUri(f), f.name, "application/octet-stream", f.length()) }
        manager.enqueueFiles(
            chatId = 95L,
            files = items,
            options = NormalUploadOptions(conflictStrategy = UploadConflictStrategy.SKIP),
        )
        runCurrent()

        // Cancel the whole batch before any file finishes uploading.
        manager.cancelAll()
        advanceUntilIdle()
        assertThat(uploadedNames).isEmpty()

        // Re-enqueue the exact same batch; none of the un-uploaded files may be skipped as IN_FLIGHT.
        allowFinish.complete(true)
        manager.enqueueFiles(
            chatId = 95L,
            files = items,
            options = NormalUploadOptions(conflictStrategy = UploadConflictStrategy.SKIP),
        )
        advanceUntilIdle()

        assertThat(uploadedNames).containsExactly("batch_1.bin", "batch_2.bin", "batch_3.bin", "batch_4.bin")
        val reuploaded = tracker.state.value.items.takeLast(4)
        assertThat(
            reuploaded.all { it.status == UploadStatus.DONE && it.statusDetail != "Skipped — already uploaded" },
        ).isTrue()
    }

    @Test
    fun `UploadTracker markPaused honors canRetry flag and markCancelled clears retryability`(
        @TempDir tmp: File,
    ) = runTest {
        val d = StandardTestDispatcher(testScheduler)
        val ctx = fakeContext(File(tmp, "cache").apply { mkdirs() })
        val tracker = UploadTracker(
            ctx = ctx,
            queueStore = UploadQueueStore.createForTest(File(ctx.filesDir, "upload_queue.json")),
            dispatchers = testDispatchers(d),
        )

        tracker.start("ul_p", "paused.bin", 100L, chatId = 7L)
        tracker.markPaused("ul_p", detail = "Paused", canRetry = false)
        val pausedItem = tracker.state.value.items.first { it.id == "ul_p" }
        assertThat(pausedItem.status).isEqualTo(UploadStatus.PAUSED)
        assertThat(pausedItem.canRetry).isFalse()

        tracker.start("ul_c", "cancelled.bin", 100L, chatId = 7L)
        tracker.markCancelled("ul_c")
        val cancelledItem = tracker.state.value.items.first { it.id == "ul_c" }
        assertThat(cancelledItem.status).isEqualTo(UploadStatus.CANCELLED)
        assertThat(cancelledItem.canRetry).isFalse()
        advanceUntilIdle()
    }

    @Test
    fun `DownloadManager resumeAll reports resumed and wifi-skipped counts in ResumeAllResult`(
        @TempDir tmp: File,
    ) = runTest {
        val d = StandardTestDispatcher(testScheduler)
        val ctx = fakeContext(File(tmp, "cache").apply { mkdirs() })
        val queueFile = File(tmp, "dl_queue.json")
        val queueStore = DownloadQueueStore.createForTest(queueFile)
        queueStore.save(
            listOf(
                DownloadItem(
                    id = 1L,
                    remoteId = "rem_1",
                    fileName = "manual_pause.bin",
                    chatId = 11L,
                    status = DownloadStatus.PAUSED,
                    autoPausedForWifi = false,
                ),
                DownloadItem(
                    id = 2L,
                    remoteId = "rem_2",
                    fileName = "wifi_pause.bin",
                    chatId = 11L,
                    status = DownloadStatus.PAUSED,
                    autoPausedForWifi = true,
                ),
            ),
        )
        val dm = DownloadManager(
            ctx = ctx,
            telegramClient = mockk(relaxed = true) {
                every { authState } returns MutableStateFlow<AuthorizationState>(AuthorizationState.WaitInitialization)
            },
            dispatchers = testDispatchers(d),
            offlinePinStore = mockk<OfflinePinStore>(relaxed = true) {
                every { getPinnedFilePathSync(any(), any()) } returns null
            },
            appPreferences = mockk(relaxed = true) {
                every { data } returns flowOf(AppPreferencesData(downloadWifiOnly = true))
            },
            networkMonitor = mockk(relaxed = true) {
                every { isUnmetered } returns MutableStateFlow(false)
                every { isCurrentlyUnmetered() } returns false
            },
            queueStore = queueStore,
            fileCacheDao = mockk(relaxed = true),
        )
        runCurrent()

        val result = dm.resumeAll()
        assertThat(result).isEqualTo(DownloadManager.ResumeAllResult(resumedCount = 1, skippedWifiCount = 1))
        val items = dm.state.value.items
        assertThat(items.first { it.id == 1L }.status).isEqualTo(DownloadStatus.QUEUED)
        assertThat(items.first { it.id == 2L }.status).isEqualTo(DownloadStatus.PAUSED)
        runCurrent()
    }

    @Test
    fun `share and upload URI policies block confused-deputy targets and stageSharedFileItems preserves displayName`(
        @TempDir tmp: File,
    ) = runTest {
        val d = StandardTestDispatcher(testScheduler)
        val pkg = "com.tgdrive.app"
        val cacheRoot = File(tmp, "cache").apply { mkdirs() }
        val filesRoot = File(tmp, "files").apply { mkdirs() }
        val sharedPrefsDir = File(tmp, "shared_prefs").apply { mkdirs() }
        val tdlibDb = File(filesRoot, "tgdrive_tdlib/db.sqlite").apply {
            parentFile?.mkdirs()
            writeBytes("secret".toByteArray())
        }
        val secretPref = File(sharedPrefsDir, "secret.xml").apply {
            writeBytes("<prefs/>".toByteArray())
        }
        val stagedShare = File(filesRoot, "pending_share_uploads/a.jpg").apply {
            parentFile?.mkdirs()
            writeBytes("img".toByteArray())
        }
        val safDraft = File(cacheRoot, "saf_drafts/b.txt").apply {
            parentFile?.mkdirs()
            writeBytes("txt".toByteArray())
        }
        val extUri = mockk<Uri>(relaxed = true) {
            every { scheme } returns "content"
            every { authority } returns "com.other.app.provider"
            every { lastPathSegment } returns "vacation.jpg"
        }
        val ownFileProviderUri = mockk<Uri>(relaxed = true) {
            every { scheme } returns "content"
            every { authority } returns "$pkg.fileprovider"
        }
        val ownDocsUri = mockk<Uri>(relaxed = true) {
            every { scheme } returns "content"
            every { authority } returns "$pkg.documents"
        }
        val ctx = mockk<Context>(relaxed = true) {
            every { packageName } returns pkg
            every { cacheDir } returns cacheRoot
            every { filesDir } returns filesRoot
            every { noBackupFilesDir } returns File(tmp, "no_backup")
            every { codeCacheDir } returns File(tmp, "code_cache")
            every { contentResolver.openInputStream(extUri) } answers {
                java.io.ByteArrayInputStream("payload".toByteArray())
            }
        }
        val testDispatcher = testDispatchers(d)
        val tracker = UploadTracker(
            ctx = ctx,
            queueStore = UploadQueueStore.createForTest(File(filesRoot, "upload_queue_1c.json")),
            dispatchers = testDispatcher,
        )
        val crypto = BackupCrypto(fakeKeystoreHelper())
        val detector = DuplicateDetector(
            ctx = ctx,
            telegramClient = mockk(relaxed = true),
            fileCacheDao = mockk(relaxed = true),
            trashEntryDao = mockk(relaxed = true),
            cloudSyncManager = mockk(relaxed = true),
            backupCrypto = crypto,
            dispatchers = testDispatcher,
        )
        val manager = UploadManager(
            ctx = ctx,
            telegramClient = mockk(relaxed = true),
            fileCacheDao = mockk(relaxed = true),
            zipEntryDao = mockk(relaxed = true),
            pendingUploadDao = mockk(relaxed = true),
            mediaThumbnailCache = mockk(relaxed = true),
            uploadTracker = tracker,
            backupCrypto = crypto,
            cloudSyncManager = mockk(relaxed = true),
            duplicateDetector = detector,
            appPreferences = mockk(relaxed = true) { every { data } returns flowOf(AppPreferencesData()) },
            networkMonitor = mockk(relaxed = true) {
                every { isUnmetered } returns MutableStateFlow(true)
                every { isCurrentlyUnmetered() } returns true
            },
            smartRulesEngine = mockk(relaxed = true),
            dispatchers = testDispatcher,
        )

        assertThat(manager.isAllowedExternalShareUri(extUri)).isTrue()
        assertThat(manager.isAllowedExternalShareUri(fileUri(tdlibDb))).isFalse()
        assertThat(manager.isAllowedExternalShareUri(ownFileProviderUri)).isFalse()
        assertThat(manager.isAllowedExternalShareUri(ownDocsUri)).isFalse()

        assertThat(manager.isAllowedUploadUri(fileUri(tdlibDb))).isFalse()
        assertThat(manager.isAllowedUploadUri(fileUri(secretPref))).isFalse()
        assertThat(manager.isAllowedUploadUri(ownFileProviderUri)).isFalse()
        assertThat(manager.isAllowedUploadUri(fileUri(stagedShare))).isTrue()
        assertThat(manager.isAllowedUploadUri(fileUri(safDraft))).isTrue()
        assertThat(manager.isAllowedUploadUri(extUri)).isTrue()

        mockkStatic(Uri::class)
        try {
            every { Uri.fromFile(any()) } answers { fileUri(firstArg()) }
            val staged = manager.stageSharedFileItems(
                listOf(
                    UploadFileItem(uri = extUri, displayName = "vacation.jpg", mimeType = "image/jpeg", sizeBytes = 7L),
                    UploadFileItem(uri = ownFileProviderUri, displayName = "leak.db", mimeType = "application/octet-stream", sizeBytes = 10L),
                    UploadFileItem(uri = fileUri(tdlibDb), displayName = "db.sqlite", mimeType = "application/octet-stream", sizeBytes = 6L),
                ),
            )
            assertThat(staged).hasSize(1)
            assertThat(staged[0].displayName).isEqualTo("vacation.jpg")
            assertThat(staged[0].mimeType).isEqualTo("image/jpeg")
            assertThat(staged[0].sizeBytes).isEqualTo(7L)
            assertThat(staged[0].uri.path).contains("pending_share_uploads")
            advanceUntilIdle()
        } finally {
            unmockkStatic(Uri::class)
        }
    }

    @Test
    fun `REPLACE preserves local cache entry when remote delete fails`(@TempDir tmp: File) = runTest {
        val d = StandardTestDispatcher(testScheduler)
        val src = File(tmp, "doc.pdf").apply { writeBytes("new-doc-content".toByteArray()) }
        val tg = mockk<TelegramClient>(relaxed = true) {
            coEvery { maxUploadSizeBytes() } returns TelegramClient.MAX_FILE_SIZE_STANDARD
            coEvery { uploadFile(any(), any(), any(), any(), any()) } returns UploadResult(messageId = 200L, remoteId = "rem200")
            coEvery { deleteMessage(42L, 10L) } throws IllegalStateException("remote delete failed")
        }
        val dao = mockk<FileCacheDao>(relaxed = true) {
            coEvery { forChat(42L) } returns listOf(
                FileCacheEntity(
                    messageId = 10L,
                    chatId = 42L,
                    fileName = "doc.pdf",
                    fileSize = 10L,
                    mimeType = "application/pdf",
                    thumbnailPath = null,
                    remoteId = "r10",
                    date = 1L,
                    virtualPath = "Work",
                ),
            )
        }
        val cloudSync = mockk<CloudSyncManager>(relaxed = true)
        val (manager, _) = createManager(tmp, d, tg, dao, cloudSyncManager = cloudSync)
        runCurrent()

        manager.enqueueFiles(
            chatId = 42L,
            files = listOf(UploadFileItem(fileUri(src), "doc.pdf", "application/pdf", src.length())),
            options = NormalUploadOptions(
                virtualPath = "Work",
                conflictStrategy = UploadConflictStrategy.REPLACE,
            ),
        )
        advanceUntilIdle()

        coVerify(exactly = 1) { tg.deleteMessage(42L, 10L) }
        coVerify(exactly = 0) { dao.deleteByIds(any(), any()) }
        coVerify(exactly = 0) { cloudSync.onFilesDeleted(any(), any(), any()) }
    }

    @Test
    fun `ZIP upload failure after part 1 rolls back already uploaded parts`(@TempDir tmp: File) = runTest {
        val d = StandardTestDispatcher(testScheduler)
        val f1 = File(tmp, "part_source_1.bin").apply {
            val rng = java.util.Random(1L)
            writeBytes(ByteArray(90 * 1024).also { rng.nextBytes(it) })
        }
        val f2 = File(tmp, "part_source_2.bin").apply {
            val rng = java.util.Random(2L)
            writeBytes(ByteArray(90 * 1024).also { rng.nextBytes(it) })
        }
        var uploadCount = 0
        val tg = mockk<TelegramClient>(relaxed = true) {
            coEvery { safeZipChunkLimitBytes() } returns 120 * 1024L
            coEvery { uploadFile(any(), any(), any(), any(), any()) } coAnswers {
                uploadCount++
                if (uploadCount == 1) {
                    UploadResult(messageId = 301L, remoteId = "rem301")
                } else {
                    throw IllegalStateException("fatal part 2 failure")
                }
            }
        }
        val dao = mockk<FileCacheDao>(relaxed = true)
        val cloudSync = mockk<CloudSyncManager>(relaxed = true)
        val (manager, _) = createManager(
            tmp = tmp,
            dispatcher = d,
            telegramClient = tg,
            fileCacheDao = dao,
            cloudSyncManager = cloudSync,
            contentStreamBytes = { uri -> File(uri.path!!).readBytes() },
        )
        runCurrent()

        manager.enqueueUrisAsZip(
            files = listOf(
                UploadFileItem(fileUri(f1), f1.name, "application/octet-stream", f1.length()),
                UploadFileItem(fileUri(f2), f2.name, "application/octet-stream", f2.length()),
            ),
            request = ZipUploadRequest(
                chatId = 55L,
                baseName = "RollbackZip",
                maxPartBytesOverride = 120 * 1024L,
            ),
        )
        advanceUntilIdle()

        coVerify { tg.deleteMessages(55L, listOf(301L)) }
        coVerify { dao.deleteByIds(55L, listOf(301L)) }
        coVerify { cloudSync.onFilesDeleted(55L, listOf(301L), permanent = true) }
    }

    @Test
    fun `purgeStaleStaging preserves upload_staging files created after startup`(@TempDir tmp: File) = runTest {
        val d = StandardTestDispatcher(testScheduler)
        val stagingDir = File(tmp, "cache/upload_staging").apply { mkdirs() }
        val (manager, _) = createManager(tmp, d, mockk(relaxed = true), mockk(relaxed = true))
        runCurrent()

        val liveFile = File(stagingDir, "active_after_startup.bin").apply {
            writeBytes("live".toByteArray())
            setLastModified(System.currentTimeMillis() + 5_000L)
        }
        val staleFile = File(stagingDir, "old_before_startup.bin").apply {
            writeBytes("stale".toByteArray())
            setLastModified(System.currentTimeMillis() - 10_000L)
        }

        manager.runPurgeStaleStagingForTest()

        assertThat(liveFile.exists()).isTrue()
        assertThat(staleFile.exists()).isFalse()
    }
}
