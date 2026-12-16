package com.tgdrive.feature.download

import com.google.common.truth.Truth.assertThat
import com.tgdrive.core.common.DispatchersProvider
import com.tgdrive.core.download.BatchExportManager
import com.tgdrive.core.download.DecryptOutcome
import com.tgdrive.core.download.DownloadItem
import com.tgdrive.core.download.DownloadManager
import com.tgdrive.core.download.DownloadStatus
import com.tgdrive.core.download.UploadManager
import com.tgdrive.core.download.UploadTracker
import com.tgdrive.core.security.BackupCrypto
import com.tgdrive.core.security.EncryptedFileFormat
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import java.io.File
import java.nio.file.Files

@OptIn(ExperimentalCoroutinesApi::class)
class DownloadListViewModelTest {
    private val testDispatcher = UnconfinedTestDispatcher()
    private val dispatchers = object : DispatchersProvider {
        override val io: CoroutineDispatcher get() = testDispatcher
        override val default: CoroutineDispatcher get() = testDispatcher
        override val main: CoroutineDispatcher get() = testDispatcher
        override val unconfined: CoroutineDispatcher get() = testDispatcher
    }

    private val downloadManager: DownloadManager = mockk(relaxed = true)
    private val uploadTracker: UploadTracker = mockk(relaxed = true)
    private val uploadManager: UploadManager = mockk(relaxed = true)
    private val batchExportManager: BatchExportManager = mockk(relaxed = true)
    private val backupCrypto: BackupCrypto = mockk(relaxed = true)

    private lateinit var tempDir: File

    @BeforeEach
    fun setUp() {
        Dispatchers.setMain(testDispatcher)
        tempDir = Files.createTempDirectory("download_vm_test").toFile()
    }

    @AfterEach
    fun tearDown() {
        Dispatchers.resetMain()
        tempDir.deleteRecursively()
    }

    private fun createViewModel(): DownloadListViewModel =
        DownloadListViewModel(
            downloadManager = downloadManager,
            uploadTracker = uploadTracker,
            uploadManager = uploadManager,
            batchExportManager = batchExportManager,
            backupCrypto = backupCrypto,
            dispatchers = dispatchers,
        )

    @Test
    fun `init loads saved vault passphrase state and refresh updates it`() {
        every { backupCrypto.hasVaultPassphrase() } returns false andThen true

        val vm = createViewModel()
        assertThat(vm.hasSavedBackupPassphrase.value).isFalse()

        vm.refreshVaultPassphraseState()
        assertThat(vm.hasSavedBackupPassphrase.value).isTrue()
    }

    @Test
    fun `saveVaultPassphrase ignores passphrases shorter than 8 characters and trims valid ones`() {
        every { backupCrypto.hasVaultPassphrase() } returns false andThen true
        val vm = createViewModel()

        vm.saveVaultPassphrase("   1234567   ")
        verify(exactly = 0) { backupCrypto.setVaultPassphrase(any()) }
        assertThat(vm.hasSavedBackupPassphrase.value).isFalse()

        vm.saveVaultPassphrase("   valid-passphrase-99   ")
        verify(exactly = 1) { backupCrypto.setVaultPassphrase("valid-passphrase-99") }
        assertThat(vm.hasSavedBackupPassphrase.value).isTrue()
    }

    @Test
    fun `saveToPublicDownloads delegates to DownloadManager`() = runTest {
        val exported = File(tempDir, "exported.pdf").apply { writeText("ok") }
        val item = DownloadItem(
            id = 42L,
            remoteId = "rem_42",
            fileName = "exported.pdf",
            status = DownloadStatus.DONE,
            localPath = exported.absolutePath,
        )
        every { downloadManager.saveCompletedToDownloads(item) } returns exported

        val vm = createViewModel()
        val result = vm.saveToPublicDownloads(item)
        assertThat(result).isEqualTo(exported)
        verify(exactly = 1) { downloadManager.saveCompletedToDownloads(item) }
    }

    @Test
    fun `detectEncryptedFormat delegates to UploadManager`() = runTest {
        val sample = File(tempDir, "secret.tge2").apply { writeText("data") }
        every { uploadManager.detectEncryptedFormat(sample) } returns EncryptedFileFormat.PASSPHRASE_TGE2

        val vm = createViewModel()
        assertThat(vm.detectEncryptedFormat(sample)).isEqualTo(EncryptedFileFormat.PASSPHRASE_TGE2)
        verify(exactly = 1) { uploadManager.detectEncryptedFormat(sample) }
    }

    @Test
    fun `decryptLocalFile returns outcome from UploadManager`() = runTest {
        val encFile = File(tempDir, "doc.txt.tgenc").apply { writeText("cipher") }
        val decFile = File(tempDir, "doc.txt").apply { writeText("plain") }
        val success = DecryptOutcome.Success(
            file = decFile,
            displayName = "doc.txt",
            mimeType = "text/plain",
            savedToDownloads = false,
        )
        coEvery {
            uploadManager.decryptLocalFile(
                encryptedFile = encFile,
                originalDisplayName = "doc.txt.tgenc",
                passphrase = "secret",
                saveToDownloads = true,
                chatId = 10L,
                messageId = 20L,
                onProgress = any(),
            )
        } returns success

        val vm = createViewModel()
        val actual = vm.decryptLocalFile(
            encryptedFile = encFile,
            originalDisplayName = "doc.txt.tgenc",
            passphrase = "secret",
            saveToDownloads = true,
            chatId = 10L,
            messageId = 20L,
        )
        assertThat(actual).isEqualTo(success)
        coVerify(exactly = 1) {
            uploadManager.decryptLocalFile(
                encryptedFile = encFile,
                originalDisplayName = "doc.txt.tgenc",
                passphrase = "secret",
                saveToDownloads = true,
                chatId = 10L,
                messageId = 20L,
                onProgress = any(),
            )
        }
    }
}
