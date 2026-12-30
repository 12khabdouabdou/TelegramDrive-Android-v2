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
import com.tgdrive.core.download.index.SurgicalExtractResult
import com.tgdrive.core.download.index.ZipIndexService
import com.tgdrive.core.download.index.ZipSessionPasswordStore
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
    private val zipSessionPasswordStore: ZipSessionPasswordStore = ZipSessionPasswordStore()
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
        zipSessionPasswordStore.clear()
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

    @Test
    fun `remote encrypted entry prompts password and extracts surgically without full archive download`() =
        runTest {
            val cached = FileCacheEntity(
                messageId = 201L,
                chatId = 15L,
                fileName = "private_docs.zip",
                fileSize = 50_000_000L,
                mimeType = "application/zip",
                thumbnailPath = null,
                remoteId = "rem_201",
                date = 5L,
                isEncryptedVault = false,
            )
            val remoteEntries = listOf(
                ZipEntryInfo("notes.txt", isDirectory = false, compressedSize = 128L, uncompressedSize = 256L, isEncrypted = true),
                ZipEntryInfo("photo.jpg", isDirectory = false, compressedSize = 512L, uncompressedSize = 1024L, isEncrypted = true),
            )
            every { offlinePinStore.getPinnedFilePathSync(15L, 201L) } returns null
            every { downloadManager.findItem(15L, 201L) } returns null
            coEvery { fileCacheDao.getById(15L, 201L) } returns cached
            coEvery { zipIndexService.getCachedOrPeekRemoteEntries(cached) } returns remoteEntries
            coEvery {
                zipIndexService.extractSingleEntrySurgicalResult(cached, "notes.txt", any(), "secret123")
            } answers {
                thirdArg<File>().apply {
                    parentFile?.mkdirs()
                    writeText("decrypted surgical notes")
                }
                SurgicalExtractResult.SUCCESS
            }
            coEvery {
                zipIndexService.extractSingleEntrySurgicalResult(cached, "photo.jpg", any(), "secret123")
            } answers {
                thirdArg<File>().apply {
                    parentFile?.mkdirs()
                    writeBytes(byteArrayOf(1, 2, 3, 4))
                }
                SurgicalExtractResult.SUCCESS
            }

            val vm = newViewModel()
            vm.ensureArchiveQueued(chatId = 15L, messageId = 201L)
            advanceUntilIdle()

            assertThat(vm.state.value.remotePreviewOnly).isTrue()
            assertThat(vm.state.value.passwordRequired).isTrue()
            verify(exactly = 0) { downloadManager.enqueue(any()) }

            var promptCount = 0
            vm.openOrPromptEntry(remoteEntries[0]) { promptCount++ }
            assertThat(promptCount).isEqualTo(1)
            verify(exactly = 0) { downloadManager.enqueue(any()) }

            vm.extractEntry("notes.txt", "secret123")
            advanceUntilIdle()

            assertThat(vm.state.value.extractedPath).isNotNull()
            assertThat(File(vm.state.value.extractedPath!!).readText()).isEqualTo("decrypted surgical notes")
            assertThat(vm.state.value.unlockedPassword).isEqualTo("secret123")
            vm.clearExtractedPath()

            // Session-cached password unlocks encrypted image entry surgically without full download
            vm.openImageEntryWithSiblings(remoteEntries[1], listOf(remoteEntries[1])) { promptCount++ }
            advanceUntilIdle()
            assertThat(promptCount).isEqualTo(1)
            assertThat(vm.state.value.imageViewerData?.paths).hasSize(1)
            verify(exactly = 0) { downloadManager.enqueue(any()) }
        }

    @Test
    fun `remote vault-hinted zip auto-unlocks with saved PassVault passphrase and falls back to prompt without full download`() =
        runTest {
            val savedPwd = "vault-pass-999"
            backupCrypto.setVaultPassphrase(savedPwd)
            val cached = FileCacheEntity(
                messageId = 202L,
                chatId = 15L,
                fileName = "backup_vault.zip",
                fileSize = 100_000_000L,
                mimeType = "application/zip",
                thumbnailPath = null,
                remoteId = "rem_202",
                date = 6L,
                isEncryptedVault = true,
            )
            val remoteEntries = listOf(
                ZipEntryInfo("doc.pdf", isDirectory = false, compressedSize = 200L, uncompressedSize = 400L, isEncrypted = true),
            )
            every { offlinePinStore.getPinnedFilePathSync(15L, 202L) } returns null
            every { downloadManager.findItem(15L, 202L) } returns null
            coEvery { fileCacheDao.getById(15L, 202L) } returns cached
            coEvery { zipIndexService.getCachedOrPeekRemoteEntries(cached) } returns remoteEntries
            coEvery {
                zipIndexService.extractSingleEntrySurgicalResult(cached, "doc.pdf", any(), savedPwd)
            } answers {
                thirdArg<File>().apply {
                    parentFile?.mkdirs()
                    writeBytes(byteArrayOf(7, 8, 9))
                }
                SurgicalExtractResult.SUCCESS
            }

            val vm = newViewModel()
            vm.ensureArchiveQueued(chatId = 15L, messageId = 202L)
            advanceUntilIdle()

            var promptCount = 0
            vm.openOrPromptEntry(remoteEntries[0]) { promptCount++ }
            advanceUntilIdle()

            assertThat(promptCount).isEqualTo(0)
            assertThat(vm.state.value.extractedPath).isNotNull()
            assertThat(vm.state.value.unlockedPassword).isEqualTo(savedPwd)
            verify(exactly = 0) { downloadManager.enqueue(any()) }

            // If a different archive uses a custom password, wrong Vault passphrase falls back to prompt without full download
            val customCached = cached.copy(messageId = 203L, remoteId = "rem_203")
            every { offlinePinStore.getPinnedFilePathSync(15L, 203L) } returns null
            every { downloadManager.findItem(15L, 203L) } returns null
            coEvery { fileCacheDao.getById(15L, 203L) } returns customCached
            coEvery { zipIndexService.getCachedOrPeekRemoteEntries(customCached) } returns remoteEntries
            coEvery {
                zipIndexService.extractSingleEntrySurgicalResult(customCached, "doc.pdf", any(), savedPwd)
            } returns SurgicalExtractResult.WRONG_PASSWORD

            val vm2 = newViewModel()
            vm2.ensureArchiveQueued(chatId = 15L, messageId = 203L)
            advanceUntilIdle()
            vm2.openOrPromptEntry(remoteEntries[0]) { promptCount++ }
            advanceUntilIdle()

            assertThat(promptCount).isEqualTo(1)
            assertThat(vm2.state.value.extractedPath).isNull()
            verify(exactly = 0) { downloadManager.enqueue(any()) }
        }

    @Test
    fun `remote preview exposes remoteArchiveKey, auto-unlocks saved passphrase, and fetches thumbnail entry`() =
        runTest {
            val savedPwd = "auto-thumb-vault"
            backupCrypto.setVaultPassphrase(savedPwd)
            val cached = FileCacheEntity(
                messageId = 209L,
                chatId = 21L,
                fileName = "gallery.zip",
                fileSize = 80_000_000L,
                mimeType = "application/zip",
                thumbnailPath = null,
                remoteId = "rem_209",
                date = 9L,
                isEncryptedVault = true,
            )
            val remoteEntries = listOf(
                ZipEntryInfo("img/cover.jpg", isDirectory = false, compressedSize = 512L, uncompressedSize = 1024L, isEncrypted = true),
            )
            every { offlinePinStore.getPinnedFilePathSync(21L, 209L) } returns null
            every { downloadManager.findItem(21L, 209L) } returns null
            coEvery { fileCacheDao.getById(21L, 209L) } returns cached
            coEvery { zipIndexService.getCachedOrPeekRemoteEntries(cached) } returns remoteEntries
            coEvery { zipIndexService.probeRemoteZipPassword(cached, savedPwd) } returns true
            coEvery {
                zipIndexService.extractEntryForThumbnail(
                    zipFile = cached,
                    entryPath = "img/cover.jpg",
                    outputFile = any(),
                    password = savedPwd,
                    maxCompressedBytes = ZipIndexService.THUMB_MAX_IMAGE_COMPRESSED_BYTES,
                    maxUncompressedBytes = ZipIndexService.THUMB_MAX_IMAGE_UNCOMPRESSED_BYTES,
                    prefixBytesWhenOversized = 0L,
                )
            } answers {
                thirdArg<File>().writeBytes(byteArrayOf(9, 8, 7))
                SurgicalExtractResult.SUCCESS
            }

            val vm = newViewModel()
            vm.ensureArchiveQueued(chatId = 21L, messageId = 209L)
            advanceUntilIdle()

            assertThat(vm.state.value.remotePreviewOnly).isTrue()
            assertThat(vm.state.value.remoteArchiveKey).isEqualTo("remote:21:209:rem_209")
            assertThat(vm.state.value.unlockedPassword).isEqualTo(savedPwd)

            val thumbOut = File(cacheDir, "cover_thumb.jpg")
            val ok = vm.fetchRemoteEntryForThumbnail("img/cover.jpg", thumbOut, savedPwd)
            assertThat(ok).isTrue()
            assertThat(thumbOut.readBytes()).isEqualTo(byteArrayOf(9, 8, 7))
        }

    @Test
    fun `unlockPreviews persists password in session store and resolves chatId`() =
        runTest {
            val cached = FileCacheEntity(
                messageId = 401L,
                chatId = 55L,
                fileName = "site.zip",
                fileSize = 1024L,
                mimeType = "application/zip",
                thumbnailPath = null,
                remoteId = "rem_401",
                date = 1000L,
            )
            val entries = listOf(
                ZipEntryInfo(
                    name = "index.html",
                    isDirectory = false,
                    compressedSize = 100L,
                    uncompressedSize = 200L,
                    isEncrypted = true,
                ),
            )
            every { offlinePinStore.getPinnedFilePathSync(55L, 401L) } returns null
            every { downloadManager.findItem(0L, 401L) } returns null
            every { downloadManager.findItem(55L, 401L) } returns null
            coEvery { fileCacheDao.getById(0L, 401L) } returns null
            coEvery { fileCacheDao.getById(55L, 401L) } returns cached
            coEvery { fileCacheDao.getAllZips() } returns listOf(cached)
            coEvery { zipIndexService.getCachedOrPeekRemoteEntries(cached) } returns entries
            coEvery { zipIndexService.probeRemoteZipPassword(cached, "zip-secret") } returns true

            val vm = newViewModel()
            vm.ensureArchiveQueued(chatId = 0L, messageId = 401L)
            advanceUntilIdle()

            assertThat(vm.state.value.resolvedChatId).isEqualTo(55L)

            vm.unlockPreviews("zip-secret")
            advanceUntilIdle()

            assertThat(vm.state.value.unlockedPassword).isEqualTo("zip-secret")
            assertThat(zipSessionPasswordStore.get(55L, 401L)).isEqualTo("zip-secret")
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
            zipSessionPasswordStore = zipSessionPasswordStore,
            backupCrypto = backupCrypto,
        )

    @Test
    fun `safeStageSubdirName and resolveContainedChild prevent path traversal and preserve split volumes`() {
        assertThat(ZipBrowserViewModel.safeStageSubdirName("...zip")).isEqualTo("archive")
        assertThat(ZipBrowserViewModel.safeStageSubdirName("../../a.zip")).isEqualTo("a")
        assertThat(ZipBrowserViewModel.safeStageSubdirName(".zip")).isEqualTo("archive")
        assertThat(ZipBrowserViewModel.safeStageSubdirName("my_backup.zip")).isEqualTo("my_backup")

        val stageRoot = File(cacheDir, "split_stage").apply { mkdirs() }
        val escaped = ZipBrowserViewModel.resolveContainedChild(stageRoot, "../../etc/passwd", "fallback")
        assertThat(escaped.canonicalFile.parentFile).isEqualTo(stageRoot.canonicalFile)
        assertThat(escaped.name).isEqualTo("passwd")

        val dots = ZipBrowserViewModel.resolveContainedChild(stageRoot, "...", "fallback")
        assertThat(dots.name).isEqualTo("fallback")

        val part = ZipBrowserViewModel.resolveContainedChild(stageRoot, "backup.z01", "part_0")
        assertThat(part.name).isEqualTo("backup.z01")
        assertThat(part.canonicalFile.parentFile).isEqualTo(stageRoot.canonicalFile)
    }
}
