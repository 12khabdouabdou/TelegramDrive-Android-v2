package com.tgdrive.feature.browser

import com.google.common.truth.Truth.assertThat
import com.tgdrive.core.common.DispatchersProvider
import com.tgdrive.core.db.dao.FileCacheDao
import com.tgdrive.core.db.dao.TrashEntryDao
import com.tgdrive.core.db.entity.FileCacheEntity
import com.tgdrive.core.db.entity.TrashEntryEntity
import com.tgdrive.core.download.sync.CloudSyncManager
import com.tgdrive.core.telegram.TelegramClient
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import io.mockk.slot
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test

@OptIn(ExperimentalCoroutinesApi::class)
class TrashViewModelTest {

    private lateinit var testDispatcher: CoroutineDispatcher
    private lateinit var dispatchers: DispatchersProvider
    private val trashEntryDao: TrashEntryDao = mockk(relaxed = true)
    private val fileCacheDao: FileCacheDao = mockk(relaxed = true)
    private val telegramClient: TelegramClient = mockk(relaxed = true)
    private val cloudSyncManager: CloudSyncManager = mockk(relaxed = true)
    private val trashFlow = MutableStateFlow<List<TrashEntryEntity>>(emptyList())
    private val metaVersionFlow = MutableStateFlow(0)

    @BeforeEach
    fun setUp() {
        testDispatcher = UnconfinedTestDispatcher()
        Dispatchers.setMain(testDispatcher)
        dispatchers = object : DispatchersProvider {
            override val io: CoroutineDispatcher = testDispatcher
            override val default: CoroutineDispatcher = testDispatcher
            override val main: CoroutineDispatcher = testDispatcher
            override val unconfined: CoroutineDispatcher = testDispatcher
        }
        every { trashEntryDao.observeAll() } returns trashFlow
        every { cloudSyncManager.cloudMetaVersion } returns metaVersionFlow
        every { cloudSyncManager.getCloudVirtualPath(1L, 10L) } returns "Work/Invoices"
        every { cloudSyncManager.getCloudVirtualPath(1L, 20L) } returns "Photos/Summer"
        every { cloudSyncManager.getCloudVirtualPath(2L, 30L) } returns ""
        every { cloudSyncManager.getCloudChunkManifest(any(), any()) } returns null
    }

    @AfterEach
    fun tearDown() {
        Dispatchers.resetMain()
    }

    private fun sampleEntries(): List<TrashEntryEntity> = listOf(
        TrashEntryEntity(
            messageId = 10L,
            chatId = 1L,
            fileName = "alpha_invoice.pdf",
            fileSize = 500L,
            mimeType = "application/pdf",
            thumbnailPath = null,
            originalDate = 100L,
            deletedAt = 3_000L,
        ),
        TrashEntryEntity(
            messageId = 20L,
            chatId = 1L,
            fileName = "beta_beach.jpg",
            fileSize = 2_000L,
            mimeType = "image/jpeg",
            thumbnailPath = null,
            originalDate = 200L,
            deletedAt = 1_000L,
        ),
        TrashEntryEntity(
            messageId = 30L,
            chatId = 2L,
            fileName = "zeta_clip.mp4",
            fileSize = 4_000L,
            mimeType = "video/mp4",
            thumbnailPath = null,
            originalDate = 300L,
            deletedAt = 2_000L,
        ),
    )

    @Test
    fun `filters by query including virtual path and sorts accurately`() = runTest(testDispatcher) {
        trashFlow.value = sampleEntries()
        val vm = TrashViewModel(trashEntryDao, fileCacheDao, telegramClient, cloudSyncManager, dispatchers)
        val collectJob = backgroundScope.launch(testDispatcher) { vm.state.collect {} }

        // Default DATE_DESC order: 3_000 (10L), 2_000 (30L), 1_000 (20L)
        assertThat(vm.state.value.items.map { it.messageId }).containsExactly(10L, 30L, 20L).inOrder()
        assertThat(vm.state.value.virtualPaths[1L to 10L]).isEqualTo("Work/Invoices")

        // NAME_ASC: alpha (10L), beta (20L), zeta (30L)
        vm.setSort(TrashSort.NAME_ASC)
        assertThat(vm.state.value.items.map { it.messageId }).containsExactly(10L, 20L, 30L).inOrder()

        // SIZE_DESC: 4_000 (30L), 2_000 (20L), 500 (10L)
        vm.setSort(TrashSort.SIZE_DESC)
        assertThat(vm.state.value.items.map { it.messageId }).containsExactly(30L, 20L, 10L).inOrder()

        // Filter matches virtual path even when fileName does not match query
        vm.setQuery("invoices")
        assertThat(vm.state.value.items.map { it.messageId }).containsExactly(10L)

        vm.setQuery("")
        assertThat(vm.state.value.items).hasSize(3)
        collectJob.cancel()
    }

    @Test
    fun `restoreSelected and deleteSelectedForever handle multi-select targets`() = runTest(testDispatcher) {
        trashFlow.value = sampleEntries()
        val vm = TrashViewModel(trashEntryDao, fileCacheDao, telegramClient, cloudSyncManager, dispatchers)
        val collectJob = backgroundScope.launch(testDispatcher) { vm.state.collect {} }

        vm.toggleSelect(1L, 10L)
        assertThat(vm.state.value.selectedKeys).containsExactly(1L to 10L)

        vm.restoreSelected()
        advanceUntilIdle()

        val upsertedSlot = slot<List<FileCacheEntity>>()
        coVerify { fileCacheDao.upsertAll(capture(upsertedSlot)) }
        assertThat(upsertedSlot.captured).hasSize(1)
        assertThat(upsertedSlot.captured.first().messageId).isEqualTo(10L)
        assertThat(upsertedSlot.captured.first().virtualPath).isEqualTo("Work/Invoices")
        coVerify { trashEntryDao.deleteById(1L, 10L) }
        coVerify { cloudSyncManager.noteTrashRemoved(1L, 10L) }
        assertThat(vm.state.value.selectedKeys).isEmpty()

        // Select remaining items and delete forever
        vm.selectAll()
        assertThat(vm.state.value.selectedKeys).containsExactly(1L to 10L, 1L to 20L, 2L to 30L)
        vm.deleteSelectedForever()
        advanceUntilIdle()

        coVerify { telegramClient.deleteMessage(1L, 20L) }
        coVerify { telegramClient.deleteMessage(2L, 30L) }
        coVerify { trashEntryDao.deleteById(1L, 20L) }
        coVerify { trashEntryDao.deleteById(2L, 30L) }
        coVerify { cloudSyncManager.noteTrashRemoved(2L, 30L) }
        assertThat(vm.state.value.selectedKeys).isEmpty()
        collectJob.cancel()
    }

    @Test
    fun `restoreSelected restores chunk manifest and deleteSelectedForever deletes multi-part ids`() = runTest(testDispatcher) {
        val manifestJson = com.tgdrive.core.telegram.ChunkedFileManifest(
            fileName = "big.mp4",
            mimeType = "video/mp4",
            totalSize = 3000L,
            sha256 = "aa".repeat(32),
            isEncrypted = true,
            parts = listOf(
                com.tgdrive.core.telegram.ChunkPart(index = 0, messageId = 500L, remoteId = "r0", offset = 0L, size = 1500L, fileName = "p0"),
                com.tgdrive.core.telegram.ChunkPart(index = 1, messageId = 501L, remoteId = "r1", offset = 1500L, size = 1500L, fileName = "p1"),
            ),
        ).toJson()
        every { cloudSyncManager.getCloudChunkManifest(7L, 500L) } returns (manifestJson to 2)
        trashFlow.value = listOf(
            TrashEntryEntity(
                messageId = 500L,
                chatId = 7L,
                fileName = "big.mp4.tgenc",
                fileSize = 3000L,
                mimeType = "application/octet-stream",
                thumbnailPath = null,
                originalDate = 500L,
                deletedAt = 9_000L,
            ),
        )
        val vm = TrashViewModel(trashEntryDao, fileCacheDao, telegramClient, cloudSyncManager, dispatchers)
        val collectJob = backgroundScope.launch(testDispatcher) { vm.state.collect {} }

        vm.toggleSelect(7L, 500L)
        vm.restoreSelected()
        advanceUntilIdle()

        val upsertedSlot = slot<List<FileCacheEntity>>()
        coVerify { fileCacheDao.upsertAll(capture(upsertedSlot)) }
        assertThat(upsertedSlot.captured.single().chunkManifestJson).isEqualTo(manifestJson)
        assertThat(upsertedSlot.captured.single().cryptoVersion).isEqualTo(2)

        vm.toggleSelect(7L, 500L)
        vm.deleteSelectedForever()
        advanceUntilIdle()

        coVerify { telegramClient.deleteMessages(7L, listOf(500L, 501L)) }
        coVerify { cloudSyncManager.onFilesDeleted(7L, listOf(500L, 501L), permanent = true) }
        collectJob.cancel()
    }
}
