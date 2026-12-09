package com.tgdrive.feature.browser

import android.content.Context
import com.google.common.truth.Truth.assertThat
import com.tgdrive.core.common.DispatchersProvider
import com.tgdrive.core.db.dao.FileCacheDao
import com.tgdrive.core.db.entity.FileCacheEntity
import com.tgdrive.core.download.DownloadItem
import com.tgdrive.core.download.DownloadManager
import com.tgdrive.core.download.DownloadStatus
import com.tgdrive.core.download.OfflinePinStore
import com.tgdrive.core.download.index.ZipIndexService
import com.tgdrive.core.security.BackupCrypto
import com.tgdrive.core.security.KeystoreHelper
import com.tgdrive.core.telegram.TelegramClient
import com.tgdrive.core.zip.ZipEntryInfo
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.TestInstance
import java.io.File

@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class ZipBrowserViewModelTest {
    private val telegramClient: TelegramClient = mockk(relaxed = true)
    private val downloadManager: DownloadManager = mockk(relaxed = true)
    private val fileCacheDao: FileCacheDao = mockk(relaxed = true)
    private val appContext: Context = mockk(relaxed = true)
    private val zipUploader: TestZipUploader = TestZipUploader()
    private val zipIndexService: ZipIndexService = mockk(relaxed = true)
    private val offlinePinStore: OfflinePinStore = mockk(relaxed = true)
    private val keystoreHelper: KeystoreHelper = mockk(relaxed = true)
    private val backupCrypto: BackupCrypto = BackupCrypto(keystoreHelper)
    private val cacheDir: File = createTempDir(prefix = "ziptest")

    private lateinit var dispatchers: DispatchersProvider

    @BeforeEach
    fun setUp() {
        val testDispatcher = UnconfinedTestDispatcher()
        Dispatchers.setMain(testDispatcher)
        dispatchers =
            object : DispatchersProvider {
                override val io: CoroutineDispatcher = testDispatcher
                override val default: CoroutineDispatcher = testDispatcher
                override val main: CoroutineDispatcher = testDispatcher
                override val unconfined: CoroutineDispatcher = testDispatcher
            }
        // Reset shared test double state between tests (PER_CLASS instance
        // would otherwise leak setEntries / setExtractFailure across tests).
        zipUploader.reset()
        cacheDir.mkdirs()
        io.mockk.every { appContext.cacheDir } returns cacheDir
        val store = mutableMapOf<String, String>()
        io.mockk.every { keystoreHelper.getString(any(), any()) } answers {
            store[firstArg()] ?: secondArg()
        }
        io.mockk.every { keystoreHelper.putString(any(), any()) } answers {
            store[firstArg()] = secondArg()
            true
        }
    }

    @AfterEach
    fun tearDown() {
        Dispatchers.resetMain()
        cacheDir.deleteRecursively()
    }

    @Test
    fun `initial state is idle with no entries and no error`() =
        runTest {
            val vm = newViewModel()
            val s = vm.state.value
            assertThat(s.entries).isEmpty()
            assertThat(s.error).isNull()
            assertThat(s.loading).isFalse()
            assertThat(s.zipReady).isFalse()
            assertThat(s.passwordRequired).isFalse()
        }

    @Test
    fun `load populates entries from zip lister`() =
        runTest {
            zipUploader.setEntries(
                listOf(
                    ZipEntryInfo(
                        "photos/2024.jpg",
                        isDirectory = false,
                        compressedSize = 100,
                        uncompressedSize = 200,
                        isEncrypted = false,
                    ),
                    ZipEntryInfo(
                        "photos/",
                        isDirectory = true,
                        compressedSize = 0,
                        uncompressedSize = 0,
                        isEncrypted = false,
                    ),
                    ZipEntryInfo(
                        "readme.txt",
                        isDirectory = false,
                        compressedSize = 50,
                        uncompressedSize = 80,
                        isEncrypted = false,
                    ),
                ),
            )
            val vm = newViewModel()
            vm.load("/tmp/fake.zip")
            advanceUntilIdle()

            val s = vm.state.value
            assertThat(s.entries).hasSize(3)
            assertThat(s.entries.map { it.name }).containsExactly("photos/2024.jpg", "photos/", "readme.txt")
            assertThat(s.zipReady).isTrue()
            assertThat(s.loading).isFalse()
            assertThat(s.error).isNull()
            assertThat(s.passwordRequired).isFalse()
        }

    @Test
    fun `load sets passwordRequired when any entry is encrypted`() =
        runTest {
            zipUploader.setEntries(
                listOf(
                    ZipEntryInfo(
                        "secret.txt",
                        isDirectory = false,
                        compressedSize = 10,
                        uncompressedSize = 20,
                        isEncrypted = true,
                    ),
                    ZipEntryInfo(
                        "public.txt",
                        isDirectory = false,
                        compressedSize = 5,
                        uncompressedSize = 10,
                        isEncrypted = false,
                    ),
                ),
            )
            val vm = newViewModel()
            vm.load("/tmp/encrypted.zip")
            advanceUntilIdle()

            val s = vm.state.value
            assertThat(s.passwordRequired).isTrue()
            assertThat(s.entries).hasSize(2)
            assertThat(s.entries.first { it.name == "secret.txt" }.isEncrypted).isTrue()
            assertThat(s.entries.first { it.name == "public.txt" }.isEncrypted).isFalse()
        }

    @Test
    fun `load sets error when lister throws`() =
        runTest {
            zipUploader.setEntries(emptyList(), throwOnList = java.io.IOException("corrupt zip"))
            val vm = newViewModel()
            vm.load("/tmp/bad.zip")
            advanceUntilIdle()

            val s = vm.state.value
            assertThat(s.error).contains("corrupt zip")
            assertThat(s.loading).isFalse()
            assertThat(s.entries).isEmpty()
        }

    @Test
    fun `extractEntry sets extractedPath on success`() =
        runTest {
            zipUploader.setEntries(
                listOf(
                    ZipEntryInfo(
                        "readme.txt",
                        isDirectory = false,
                        compressedSize = 5,
                        uncompressedSize = 10,
                        isEncrypted = false,
                    ),
                ),
            )
            val vm = newViewModel()
            vm.load("/tmp/fake.zip")
            advanceUntilIdle()
            vm.extractEntry("readme.txt")
            advanceUntilIdle()

            val s = vm.state.value
            assertThat(s.extractedPath).isNotNull()
            assertThat(s.extractingEntry).isNull()
            assertThat(s.error).isNull()
        }

    @Test
    fun `extractEntry sets error when extractor returns null`() =
        runTest {
            zipUploader.setEntries(
                listOf(
                    ZipEntryInfo(
                        "readme.txt",
                        isDirectory = false,
                        compressedSize = 5,
                        uncompressedSize = 10,
                        isEncrypted = false,
                    ),
                ),
            )
            zipUploader.setExtractFailure(true)
            val vm = newViewModel()
            vm.load("/tmp/fake.zip")
            advanceUntilIdle()
            vm.extractEntry("readme.txt")
            advanceUntilIdle()

            val s = vm.state.value
            assertThat(s.error).isNotNull()
            assertThat(s.extractedPath).isNull()
            assertThat(s.extractingEntry).isNull()
        }

    @Test
    fun `reset clears state back to idle`() =
        runTest {
            zipUploader.setEntries(
                listOf(
                    ZipEntryInfo(
                        "a.txt",
                        isDirectory = false,
                        compressedSize = 1,
                        uncompressedSize = 1,
                        isEncrypted = false,
                    ),
                ),
            )
            val vm = newViewModel()
            vm.load("/tmp/fake.zip")
            advanceUntilIdle()
            vm.reset()

            val s = vm.state.value
            assertThat(s.entries).isEmpty()
            assertThat(s.zipReady).isFalse()
            assertThat(s.loading).isFalse()
        }

    @Test
    fun `unlockWithSavedPassphrase unlocks passphrase-encrypted archive entry automatically`() =
        runTest {
            val savedPwd = "portable-pass-2026"
            backupCrypto.setVaultPassphrase(savedPwd)
            zipUploader.setRequiredPassword(savedPwd)
            zipUploader.setEntries(
                listOf(
                    ZipEntryInfo(
                        "vault.jpg",
                        isDirectory = false,
                        compressedSize = 10,
                        uncompressedSize = 20,
                        isEncrypted = true,
                    ),
                ),
            )
            val vm = newViewModel()
            vm.load("/tmp/vault.zip")
            advanceUntilIdle()

            vm.unlockWithSavedPassphrase("vault.jpg")
            advanceUntilIdle()

            val s = vm.state.value
            assertThat(s.unlockedPassword).isEqualTo(savedPwd)
            assertThat(s.extractedPath).isNotNull()
            assertThat(s.error).isNull()
        }

    @Test
    fun `ensureArchiveQueued dismisses stale DONE item with missing local file and re-queues`() =
        runTest {
            val missingPath = File(cacheDir, "deleted_archive.zip").absolutePath
            val staleItem = DownloadItem(
                id = 77L,
                chatId = 10L,
                remoteId = "rem_77",
                fileName = "docs.zip",
                totalBytes = 512L,
                status = DownloadStatus.DONE,
                localPath = missingPath,
            )
            val cached = FileCacheEntity(
                messageId = 77L,
                chatId = 10L,
                fileName = "docs.zip",
                fileSize = 512L,
                mimeType = "application/zip",
                thumbnailPath = null,
                remoteId = "rem_77",
                date = 1L,
            )
            every { offlinePinStore.getPinnedFilePathSync(10L, 77L) } returns null
            every { downloadManager.findItem(10L, 77L) } returns staleItem
            coEvery { fileCacheDao.getById(10L, 77L) } returns cached

            val vm = newViewModel()
            vm.ensureArchiveQueued(chatId = 10L, messageId = 77L)
            advanceUntilIdle()

            verify { downloadManager.dismiss(10L, 77L) }
            verify { downloadManager.enqueue(match { it.id == 77L && it.chatId == 10L }) }
        }

    @Test
    fun `load tracks loadedLocalPath and forceRedownloadArchive clears state and re-enqueues`() =
        runTest {
            val firstZip = File(cacheDir, "first.zip").apply { writeBytes(byteArrayOf(1, 2, 3)) }
            val secondZip = File(cacheDir, "second.zip").apply { writeBytes(byteArrayOf(4, 5, 6)) }
            val cached = FileCacheEntity(
                messageId = 88L,
                chatId = 10L,
                fileName = "first.zip",
                fileSize = 256L,
                mimeType = "application/zip",
                thumbnailPath = null,
                remoteId = "rem_88",
                date = 2L,
            )
            every { offlinePinStore.getPinnedFilePathSync(10L, 88L) } returns firstZip.absolutePath
            coEvery { fileCacheDao.getById(10L, 88L) } returns cached
            val existingItem = DownloadItem(
                id = 88L,
                chatId = 10L,
                remoteId = "rem_88",
                fileName = "first.zip",
                status = DownloadStatus.DONE,
                localPath = firstZip.absolutePath,
            )
            every { downloadManager.findItem(10L, 88L) } returns existingItem

            zipUploader.setEntries(
                listOf(
                    ZipEntryInfo("one.txt", false, 1, 1, false),
                ),
            )
            val vm = newViewModel()
            vm.ensureArchiveQueued(chatId = 10L, messageId = 88L)
            advanceUntilIdle()
            vm.load(firstZip.absolutePath)
            advanceUntilIdle()
            assertThat(vm.state.value.loadedLocalPath).isEqualTo(firstZip.absolutePath)
            assertThat(vm.state.value.entries.map { it.name }).containsExactly("one.txt")

            zipUploader.setEntries(
                listOf(
                    ZipEntryInfo("two.txt", false, 2, 2, false),
                ),
            )
            vm.load(secondZip.absolutePath)
            advanceUntilIdle()
            assertThat(vm.state.value.loadedLocalPath).isEqualTo(secondZip.absolutePath)
            assertThat(vm.state.value.entries.map { it.name }).containsExactly("two.txt")

            vm.forceRedownloadArchive()
            advanceUntilIdle()
            verify { downloadManager.dismiss(10L, 88L) }
            verify { downloadManager.enqueue(match { it.id == 88L && it.chatId == 10L }) }
            assertThat(vm.state.value.loadedLocalPath).isNull()
            assertThat(vm.state.value.zipReady).isFalse()
        }

    private fun newViewModel(): ZipBrowserViewModel =
        ZipBrowserViewModel(
            telegramClient = telegramClient,
            downloadManager = downloadManager,
            fileCacheDao = fileCacheDao,
            zipIndexService = zipIndexService,
            dispatchers = dispatchers,
            appContext = appContext,
            zipLister = zipUploader,
            zipExtractor = zipUploader,
            zipAllExtractor = zipUploader,
            offlinePinStore = offlinePinStore,
            backupCrypto = backupCrypto,
        )
}
