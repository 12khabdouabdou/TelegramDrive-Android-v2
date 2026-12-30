package com.tgdrive.feature.player.html

import android.content.Context
import com.google.common.truth.Truth.assertThat
import com.tgdrive.core.common.DispatchersProvider
import com.tgdrive.core.db.dao.FileCacheDao
import com.tgdrive.core.db.dao.TrashEntryDao
import com.tgdrive.core.download.DownloadManager
import com.tgdrive.core.download.OfflinePinStore
import com.tgdrive.core.download.index.ZipIndexService
import com.tgdrive.core.download.sync.CloudSyncManager
import com.tgdrive.core.security.BackupCrypto
import com.tgdrive.core.telegram.TelegramClient
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import java.io.File
import java.nio.file.Files

@OptIn(ExperimentalCoroutinesApi::class)
class HtmlViewerViewModelTest {
    private lateinit var tempDir: File
    private lateinit var vm: HtmlViewerViewModel
    private val testDispatcher = StandardTestDispatcher()

    @BeforeEach
    fun setUp() {
        Dispatchers.setMain(testDispatcher)
        tempDir = Files.createTempDirectory("html_vm_test").toFile()
        val appContext: Context = mockk(relaxed = true) {
            every { cacheDir } returns tempDir
        }
        val dispatchers = object : DispatchersProvider {
            override val main: CoroutineDispatcher = testDispatcher
            override val io: CoroutineDispatcher = testDispatcher
            override val default: CoroutineDispatcher = testDispatcher
            override val unconfined: CoroutineDispatcher = testDispatcher
        }
        vm = HtmlViewerViewModel(
            telegramClient = mockk<TelegramClient>(relaxed = true),
            fileCacheDao = mockk<FileCacheDao>(relaxed = true),
            trashEntryDao = mockk<TrashEntryDao>(relaxed = true),
            cloudSyncManager = mockk<CloudSyncManager>(relaxed = true),
            downloadManager = mockk<DownloadManager>(relaxed = true),
            offlinePinStore = mockk<OfflinePinStore>(relaxed = true),
            zipIndexService = mockk<ZipIndexService>(relaxed = true),
            zipSessionPasswordStore = mockk(relaxed = true),
            backupCrypto = mockk<BackupCrypto>(relaxed = true) {
                every { hasVaultPassphrase() } returns false
            },
            dispatchers = dispatchers,
            appContext = appContext,
        )
    }

    @AfterEach
    fun tearDown() {
        Dispatchers.resetMain()
        tempDir.deleteRecursively()
    }

    @Test
    fun `javaScriptEnabled defaults to false`() {
        assertThat(vm.state.value.javaScriptEnabled).isFalse()
    }

    @Test
    fun `interceptRequestBlocking returns 503 after onCleared instead of throwing CancellationException`() =
        runTest {
            val cleared = vm.javaClass.getDeclaredMethod("onCleared")
            cleared.isAccessible = true
            cleared.invoke(vm)

            val res = vm.interceptRequestBlocking("https://tgdrive.local/chat/1/index.html", null)
            assertThat(res).isNotNull()
            assertThat(res!!.statusCode).isEqualTo(503)
        }
}
