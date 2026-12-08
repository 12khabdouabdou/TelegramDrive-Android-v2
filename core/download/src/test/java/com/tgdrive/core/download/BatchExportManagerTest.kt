package com.tgdrive.core.download

import android.content.Context
import com.google.common.truth.Truth.assertThat
import com.tgdrive.core.common.DispatchersProvider
import com.tgdrive.core.common.PublicDownloadsExporter
import com.tgdrive.core.db.entity.FileCacheEntity
import com.tgdrive.core.security.BackupCrypto
import com.tgdrive.core.security.KeystoreHelper
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File
import java.io.FileOutputStream
import java.io.OutputStream

class BatchExportManagerTest {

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
            every { getString(any(), any()) } answers { store[firstArg()] ?: secondArg<String?>() }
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

    private fun fsSink(outRoot: File): BatchExportSink = object : BatchExportSink {
        override fun writeStream(
            relativeSubdir: String,
            displayName: String,
            mimeType: String,
            writer: (OutputStream) -> Boolean,
        ): Boolean {
            val cleanSub = PublicDownloadsExporter.sanitizeSubDirectory(relativeSubdir)
            val dir = if (cleanSub.isEmpty()) outRoot else File(outRoot, cleanSub)
            dir.mkdirs()
            val safeName = PublicDownloadsExporter.sanitizeFileName(displayName)
            val dest = PublicDownloadsExporter.resolveUniqueFile(dir, safeName)
            val ok = try {
                FileOutputStream(dest).use { writer(it) }
            } catch (_: Throwable) {
                dest.delete()
                false
            }
            if (!ok) dest.delete()
            return ok
        }
    }

    @Test
    fun `computeRelativeSubdir strips base subfolder and preserves nested hierarchy`() {
        assertThat(
            BatchExportManager.computeRelativeSubdir("Trips/2026/Rome/Day1", "Trips/2026", true),
        ).isEqualTo("Rome/Day1")
        assertThat(
            BatchExportManager.computeRelativeSubdir("Trips/2026", "Trips/2026", true),
        ).isEmpty()
        assertThat(
            BatchExportManager.computeRelativeSubdir("Trips/2026/Rome", "Trips/2026", false),
        ).isEmpty()
    }

    @Test
    fun `batch export stream-decrypts mixed TGE2 and plain folder preserving subfolders with zero cache leak`(
        @TempDir tmp: File,
    ) = runTest {
        val d = StandardTestDispatcher(testScheduler)
        val ctx = fakeContext(tmp)
        val crypto = BackupCrypto(fakeKeystoreHelper()).apply {
            setVaultPassphrase("correct-batch-secret")
        }
        val localSrcDir = File(tmp, "dl_cache").apply { mkdirs() }
        val outRoot = File(tmp, "exported").apply { mkdirs() }

        val plainBytes = "Hello plain world!".toByteArray()
        val secretBytes = ("Top secret multi-chunk payload " + "A".repeat(4096)).toByteArray()
        val plainLocal = File(localSrcDir, "notes.txt").apply { writeBytes(plainBytes) }
        val encLocal = File(localSrcDir, "secret.png.tgenc")
        crypto.encryptFile(
            inputFile = File(tmp, "raw_secret.png").apply { writeBytes(secretBytes) },
            outputFile = encLocal,
        )

        val e1 = FileCacheEntity(
            messageId = 1L,
            chatId = 10L,
            fileName = "notes.txt",
            fileSize = plainBytes.size.toLong(),
            mimeType = "text/plain",
            thumbnailPath = null,
            remoteId = "r1",
            date = 100L,
            virtualPath = "Trip",
        )
        val e2 = FileCacheEntity(
            messageId = 2L,
            chatId = 10L,
            fileName = "secret.png.tgenc",
            fileSize = encLocal.length(),
            mimeType = "application/octet-stream",
            thumbnailPath = null,
            remoteId = "r2",
            date = 200L,
            virtualPath = "Trip/Day 1/Night",
            isEncryptedVault = true,
        )

        val queueFlow = MutableStateFlow(
            DownloadQueueState(
                items = listOf(
                    DownloadItem(
                        id = 1L,
                        chatId = 10L,
                        remoteId = "r1",
                        fileName = "notes.txt",
                        status = DownloadStatus.DONE,
                        localPath = plainLocal.absolutePath,
                    ),
                    DownloadItem(
                        id = 2L,
                        chatId = 10L,
                        remoteId = "r2",
                        fileName = "secret.png.tgenc",
                        status = DownloadStatus.DONE,
                        localPath = encLocal.absolutePath,
                    ),
                ),
            ),
        )
        val dm = mockk<DownloadManager>(relaxed = true) {
            every { state } returns queueFlow
            every { findItem(10L, 1L) } returns queueFlow.value.items[0]
            every { findItem(10L, 2L) } returns queueFlow.value.items[1]
        }
        val pinStore = mockk<OfflinePinStore>(relaxed = true) {
            every { getPinnedFilePathSync(any(), any()) } returns null
        }

        val manager = BatchExportManager(ctx, dm, pinStore, crypto, testDispatchers(d)).apply {
            keepAliveTrigger = null
            testSinkFactory = { fsSink(outRoot) }
        }

        manager.startBatchExport(
            BatchExportRequest(
                title = "Trip",
                items = listOf(e1, e2),
                baseVirtualPath = "Trip",
                destination = ExportDestination.PublicDownloadsSubfolder("Trip"),
                decryptEncrypted = true,
                preserveSubfolders = true,
            ),
        )
        advanceUntilIdle()

        val st = manager.state.value
        assertThat(st.isRunning).isFalse()
        assertThat(st.phase).isEqualTo(BatchExportPhase.DONE)
        assertThat(st.succeededCount).isEqualTo(2)
        assertThat(st.decryptedCount).isEqualTo(1)
        assertThat(st.failedCount).isEqualTo(0)

        assertThat(File(outRoot, "notes.txt").readBytes()).isEqualTo(plainBytes)
        val decryptedOut = File(outRoot, "Day 1/Night/secret.png")
        assertThat(decryptedOut.exists()).isTrue()
        assertThat(decryptedOut.readBytes()).isEqualTo(secretBytes)
        assertThat(File(ctx.cacheDir, "decrypted").exists()).isFalse()
    }

    @Test
    fun `wrong passphrase cleans partial output and retryFailed with right passphrase succeeds`(
        @TempDir tmp: File,
    ) = runTest {
        val d = StandardTestDispatcher(testScheduler)
        val ctx = fakeContext(tmp)
        val crypto = BackupCrypto(fakeKeystoreHelper())
        val secretBytes = "Confidential PDF bytes".toByteArray()
        val encLocal = File(tmp, "doc.pdf.tgenc")
        crypto.encryptFile(
            inputFile = File(tmp, "raw.pdf").apply { writeBytes(secretBytes) },
            outputFile = encLocal,
            passphrase = "real-secret-passphrase",
        )
        val outRoot = File(tmp, "exported").apply { mkdirs() }
        val entity = FileCacheEntity(
            messageId = 9L,
            chatId = 20L,
            fileName = "doc.pdf.tgenc",
            fileSize = encLocal.length(),
            mimeType = "application/pdf",
            thumbnailPath = null,
            remoteId = "r9",
            date = 900L,
            virtualPath = "Docs",
            isEncryptedVault = true,
        )
        val dlItem = DownloadItem(
            id = 9L,
            chatId = 20L,
            remoteId = "r9",
            fileName = "doc.pdf.tgenc",
            status = DownloadStatus.DONE,
            localPath = encLocal.absolutePath,
        )
        val dm = mockk<DownloadManager>(relaxed = true) {
            every { state } returns MutableStateFlow(DownloadQueueState(listOf(dlItem)))
            every { findItem(20L, 9L) } returns dlItem
        }
        val pinStore = mockk<OfflinePinStore>(relaxed = true) {
            every { getPinnedFilePathSync(any(), any()) } returns null
        }

        val manager = BatchExportManager(ctx, dm, pinStore, crypto, testDispatchers(d)).apply {
            keepAliveTrigger = null
            testSinkFactory = { fsSink(outRoot) }
        }

        manager.startBatchExport(
            BatchExportRequest(
                title = "Docs",
                items = listOf(entity),
                baseVirtualPath = "Docs",
                destination = ExportDestination.PublicDownloadsSubfolder("Docs"),
                passphrase = "wrong-password",
                decryptEncrypted = true,
            ),
        )
        advanceUntilIdle()

        val firstState = manager.state.value
        assertThat(firstState.succeededCount).isEqualTo(0)
        assertThat(firstState.failedCount).isEqualTo(1)
        assertThat(firstState.failures.first().kind).isEqualTo(BatchExportErrorKind.WRONG_PASSPHRASE)
        assertThat(File(outRoot, "doc.pdf").exists()).isFalse()

        manager.retryFailed(overridePassphrase = "real-secret-passphrase")
        advanceUntilIdle()

        val retryState = manager.state.value
        assertThat(retryState.succeededCount).isEqualTo(1)
        assertThat(retryState.failedCount).isEqualTo(0)
        assertThat(File(outRoot, "doc.pdf").readBytes()).isEqualTo(secretBytes)
    }

    @Test
    fun `LocalFileResolver awaitDownloadTerminal stops on PAUSED when stopOnPause is true`() = runTest {
        val stateFlow = MutableStateFlow(
            DownloadQueueState(
                listOf(
                    DownloadItem(
                        id = 55L,
                        chatId = 10L,
                        remoteId = "r55",
                        fileName = "wait.zip",
                        status = DownloadStatus.PAUSED,
                        autoPausedForWifi = true,
                    ),
                ),
            ),
        )
        val dm = mockk<DownloadManager>(relaxed = true) {
            every { state } returns stateFlow
        }
        val item = LocalFileResolver.awaitDownloadTerminal(dm, 10L, 55L, stopOnPause = true)
        assertThat(item?.status).isEqualTo(DownloadStatus.PAUSED)
    }

    @Test
    fun `resolveUniqueFile avoids overwriting existing files`(@TempDir tmp: File) {
        File(tmp, "photo.jpg").writeText("a")
        File(tmp, "photo (1).jpg").writeText("b")
        val next = PublicDownloadsExporter.resolveUniqueFile(tmp, "photo.jpg")
        assertThat(next.name).isEqualTo("photo (2).jpg")
    }
}
