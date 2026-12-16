package com.tgdrive.feature.player.html

import android.content.Context
import com.google.common.truth.Truth.assertThat
import com.tgdrive.core.common.DispatchersProvider
import com.tgdrive.core.db.dao.FileCacheDao
import com.tgdrive.core.db.dao.TrashEntryDao
import com.tgdrive.core.db.entity.FileCacheEntity
import com.tgdrive.core.download.DownloadManager
import com.tgdrive.core.download.OfflinePinStore
import com.tgdrive.core.download.index.ZipIndexService
import com.tgdrive.core.download.index.ZipSessionPasswordStore
import com.tgdrive.core.download.sync.CloudSyncManager
import com.tgdrive.core.security.BackupCrypto
import com.tgdrive.core.telegram.StreamFileInfo
import com.tgdrive.core.telegram.StreamFileState
import com.tgdrive.core.telegram.TelegramClient
import com.tgdrive.core.telegram.TelegramConnectionState
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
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
class HtmlViewerViewModelTest {
    private val testDispatcher = UnconfinedTestDispatcher()
    private val dispatchers = object : DispatchersProvider {
        override val io: CoroutineDispatcher get() = testDispatcher
        override val default: CoroutineDispatcher get() = testDispatcher
        override val main: CoroutineDispatcher get() = testDispatcher
        override val unconfined: CoroutineDispatcher get() = testDispatcher
    }

    private val telegramClient: TelegramClient = mockk(relaxed = true)
    private val fileCacheDao: FileCacheDao = mockk(relaxed = true)
    private val trashEntryDao: TrashEntryDao = mockk(relaxed = true)
    private val cloudSyncManager: CloudSyncManager = mockk(relaxed = true)
    private val downloadManager: DownloadManager = mockk(relaxed = true)
    private val offlinePinStore: OfflinePinStore = mockk(relaxed = true)
    private val zipIndexService: ZipIndexService = mockk(relaxed = true)
    private val zipSessionPasswordStore: ZipSessionPasswordStore = mockk(relaxed = true)
    private val backupCrypto: BackupCrypto = mockk(relaxed = true)
    private val appContext: Context = mockk(relaxed = true)
    private val connectionFlow = MutableStateFlow(TelegramConnectionState.READY)

    private lateinit var tempDir: File
    private lateinit var cacheRoot: File

    @BeforeEach
    fun setUp() {
        Dispatchers.setMain(testDispatcher)
        tempDir = Files.createTempDirectory("html_vm_test").toFile()
        cacheRoot = File(tempDir, "cache").apply { mkdirs() }
        every { appContext.cacheDir } returns cacheRoot
        every { telegramClient.connectionState } returns connectionFlow
        every { backupCrypto.hasVaultPassphrase() } returns false
        every { downloadManager.findItem(any(), any()) } returns null
        every { offlinePinStore.getPinnedFilePathSync(any(), any()) } returns null
        every { cloudSyncManager.getCloudVirtualPath(any(), any()) } returns null
        coEvery { fileCacheDao.getById(any(), any()) } returns null
        coEvery { fileCacheDao.forChat(any()) } returns emptyList()
        coEvery { fileCacheDao.getAllZips() } returns emptyList()
        coEvery { trashEntryDao.getMessageIdsForChat(any()) } returns emptyList()
    }

    @AfterEach
    fun tearDown() {
        Dispatchers.resetMain()
        tempDir.deleteRecursively()
    }

    private fun createViewModel(): HtmlViewerViewModel =
        HtmlViewerViewModel(
            telegramClient = telegramClient,
            fileCacheDao = fileCacheDao,
            trashEntryDao = trashEntryDao,
            cloudSyncManager = cloudSyncManager,
            downloadManager = downloadManager,
            offlinePinStore = offlinePinStore,
            zipIndexService = zipIndexService,
            zipSessionPasswordStore = zipSessionPasswordStore,
            backupCrypto = backupCrypto,
            dispatchers = dispatchers,
            appContext = appContext,
        )

    @Test
    fun `loadLocalHtml sets entryUrl title and clears error for existing file`() {
        val htmlFile = File(tempDir, "sample.html").apply {
            writeText("<html><body>Hello</body></html>")
        }
        val vm = createViewModel()

        vm.loadLocalHtml(htmlFile.absolutePath, "Demo Page")

        val st = vm.state.value
        assertThat(st.loading).isFalse()
        assertThat(st.error).isNull()
        assertThat(st.title).isEqualTo("Demo Page")
        assertThat(st.entryUrl).isEqualTo("https://tgdrive.local/local/Demo%20Page")
        assertThat(st.isSecureContent).isFalse()
    }

    @Test
    fun `loadLocalHtml sets error when file does not exist`() {
        val vm = createViewModel()

        vm.loadLocalHtml(File(tempDir, "missing.html").absolutePath, "Missing")

        val st = vm.state.value
        assertThat(st.loading).isFalse()
        assertThat(st.entryUrl).isNull()
        assertThat(st.error).isEqualTo("Local HTML file not found")
    }

    @Test
    fun `loadChannelHtml loads entry and serves bytes through interceptRequestBlocking`() {
        val chatId = 55L
        val msgId = 99L
        val htmlBytes = "<html><h1>Channel Site</h1></html>".toByteArray()
        val rawFile = File(tempDir, "entry.html").apply { writeBytes(htmlBytes) }
        val row = FileCacheEntity(
            messageId = msgId,
            chatId = chatId,
            fileName = "index.html",
            fileSize = htmlBytes.size.toLong(),
            mimeType = "text/html",
            thumbnailPath = null,
            remoteId = "rem_99",
            date = 1L,
            virtualPath = "site",
        )
        coEvery { fileCacheDao.getById(chatId, msgId) } returns row
        coEvery { fileCacheDao.forChat(chatId) } returns listOf(row)
        coEvery { telegramClient.openStreamFile("rem_99") } returns StreamFileInfo(
            fileId = 701,
            size = htmlBytes.size.toLong(),
            localPath = rawFile.absolutePath,
            isCompleted = false,
        )
        coEvery { telegramClient.ensureFileRangeDownloaded(701, any(), any()) } returns StreamFileState(
            localPath = rawFile.absolutePath,
            downloadOffset = 0L,
            downloadedPrefixSize = htmlBytes.size.toLong(),
            isCompleted = false,
        )

        val vm = createViewModel()
        vm.loadChannelHtml(chatId, msgId)

        val st = vm.state.value
        assertThat(st.loading).isFalse()
        assertThat(st.entryUrl).isEqualTo("https://tgdrive.local/chat/$chatId/site/index.html")

        val res = vm.interceptRequestBlocking(st.entryUrl!!, null)
        assertThat(res).isNotNull()
        assertThat(res!!.statusCode).isEqualTo(200)
        assertThat(res.openStream().readBytes().decodeToString()).contains("Channel Site")
    }

    @Test
    fun `interceptRequestBlocking blocks external URLs tracks unique 404s ignores favicon and resets on reload`() {
        val htmlFile = File(tempDir, "index.html").apply {
            writeText("<html><body>Test</body></html>")
        }
        val vm = createViewModel()
        vm.loadLocalHtml(htmlFile.absolutePath, "Test")

        val extBlocked = vm.interceptRequestBlocking("https://example.com/script.js", null)
        assertThat(extBlocked?.statusCode).isEqualTo(403)
        assertThat(vm.state.value.blockedExternalCount).isEqualTo(1)

        val favicon404 = vm.interceptRequestBlocking("https://tgdrive.local/favicon.ico", null)
        assertThat(favicon404?.statusCode).isEqualTo(404)
        assertThat(vm.state.value.missingAssetCount).isEqualTo(0)
        assertThat(vm.state.value.missingAssets).isEmpty()

        val css404 = vm.interceptRequestBlocking("https://tgdrive.local/styles/missing.css", null)
        val css404Dup = vm.interceptRequestBlocking("https://tgdrive.local/styles/missing.css", null)
        assertThat(css404?.statusCode).isEqualTo(404)
        assertThat(css404Dup?.statusCode).isEqualTo(404)
        assertThat(vm.state.value.missingAssetCount).isEqualTo(2)
        assertThat(vm.state.value.missingAssets).containsExactly("styles/missing.css")

        val genBeforeReload = vm.state.value.reloadGeneration
        vm.triggerReload()
        assertThat(vm.state.value.reloadGeneration).isEqualTo(genBeforeReload + 1)
        assertThat(vm.state.value.blockedExternalCount).isEqualTo(0)
        assertThat(vm.state.value.missingAssetCount).isEqualTo(0)
        assertThat(vm.state.value.missingAssets).isEmpty()

        vm.toggleExternalNetwork()
        assertThat(vm.state.value.allowExternalNetwork).isTrue()
        assertThat(vm.interceptRequestBlocking("https://example.com/script.js", null)).isNull()
    }

    @Test
    fun `toggleJavaScript and toggleDesktopMode update flags and increment reloadGeneration`() {
        val vm = createViewModel()
        assertThat(vm.state.value.javaScriptEnabled).isTrue()
        assertThat(vm.state.value.desktopMode).isFalse()

        vm.toggleJavaScript()
        assertThat(vm.state.value.javaScriptEnabled).isFalse()
        assertThat(vm.state.value.reloadGeneration).isEqualTo(1)

        vm.toggleDesktopMode()
        assertThat(vm.state.value.desktopMode).isTrue()
        assertThat(vm.state.value.reloadGeneration).isEqualTo(2)
    }

    @Test
    fun `connectionState reflects telegramClient connectionState`() {
        val vm = createViewModel()
        assertThat(vm.connectionState.value).isEqualTo(TelegramConnectionState.READY)

        connectionFlow.value = TelegramConnectionState.WAITING_FOR_NETWORK
        assertThat(vm.connectionState.value).isEqualTo(TelegramConnectionState.WAITING_FOR_NETWORK)

        connectionFlow.value = TelegramConnectionState.CONNECTING
        assertThat(vm.connectionState.value).isEqualTo(TelegramConnectionState.CONNECTING)
    }

    @Test
    fun `prepareShareableHtmlFile creates shareable html copy under html_share cache`() = runTest {
        val htmlFile = File(tempDir, "notes_export").apply {
            writeText("<html><body>Exported</body></html>")
        }
        val vm = createViewModel()
        vm.loadLocalHtml(htmlFile.absolutePath, "Notes")

        val shareFile = vm.prepareShareableHtmlFile()
        assertThat(shareFile).isNotNull()
        assertThat(shareFile!!.isFile).isTrue()
        assertThat(shareFile.name).endsWith(".html")
        assertThat(shareFile.parentFile?.name).isEqualTo("html_share")
        assertThat(shareFile.readText()).contains("Exported")
    }
}
