package com.tgdrive.core.download

import android.content.Context
import com.google.common.truth.Truth.assertThat
import com.tgdrive.core.common.DispatchersProvider
import com.tgdrive.core.db.dao.FileCacheDao
import com.tgdrive.core.db.dao.FolderDao
import com.tgdrive.core.db.entity.FileCacheEntity
import com.tgdrive.core.db.entity.FolderEntity
import com.tgdrive.core.download.sync.CloudSyncManager
import com.tgdrive.core.telegram.TelegramClient
import com.tgdrive.core.telegram.TelegramMessage
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import io.mockk.slot
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File

class SavedMessagesHashtagRouterTest {

    @Test
    fun `parses hashtags and routes to non-vault folder by slug or prefix`() {
        val tags = SavedMessagesInboxService.parseHashtags("Tax return #Taxes_2026 #Urgent receipt #taxes_2026")
        assertThat(tags).containsExactly("taxes_2026", "urgent").inOrder()

        val vault = FolderEntity(id = 1L, channelId = 10L, title = "Taxes 2026", createdAt = 1L, isVault = true)
        val realTaxes = FolderEntity(id = 2L, channelId = 20L, title = "Taxes 2026", createdAt = 2L, isVault = false)
        val work = FolderEntity(id = 3L, channelId = 30L, title = "Work Documents", createdAt = 3L, isVault = false)

        val picked = SavedMessagesInboxService.routeHashtagToFolder(tags, listOf(vault, realTaxes, work))
        assertThat(picked?.channelId).isEqualTo(20L)

        val workPicked = SavedMessagesInboxService.routeHashtagToFolder(
            SavedMessagesInboxService.parseHashtags("forward #work"),
            listOf(vault, realTaxes, work),
        )
        assertThat(workPicked?.channelId).isEqualTo(30L)
    }

    @Test
    fun `scanAndRouteSavedMessages preserves millisecond date and deduplicates repeat scans`(@TempDir tmp: File) = runTest {
        val d = StandardTestDispatcher(testScheduler)
        val dispatchers = object : DispatchersProvider {
            override val io: CoroutineDispatcher = d
            override val main: CoroutineDispatcher = d
            override val default: CoroutineDispatcher = d
            override val unconfined: CoroutineDispatcher = d
        }
        val ctx = mockk<Context>(relaxed = true) {
            every { filesDir } returns tmp
        }
        val expectedTsMs = 1_710_000_123_456L
        val msg = TelegramMessage(
            id = 55L,
            chatId = 100L,
            fileName = "invoice.pdf",
            fileSize = 2048L,
            mimeType = "application/pdf",
            date = expectedTsMs,
            thumbnailPath = null,
            fileRemoteId = "rem_55",
            isVideo = false,
            isImage = false,
            isAudio = false,
            isDocument = true,
            caption = "Important #work",
        )
        val workFolder = FolderEntity(id = 1L, channelId = 777L, title = "Work", createdAt = 1L, isVault = false)
        val tg = mockk<TelegramClient>(relaxed = true) {
            coEvery { myUserId() } returns 100L
            coEvery { fetchMessages(100L, 0L, 50) } returns listOf(msg)
            coEvery { copyFile(100L, 55L, 777L) } returns 999L
        }
        val folderDao = mockk<FolderDao> {
            coEvery { getAll() } returns listOf(workFolder)
        }
        val fileDao = mockk<FileCacheDao>(relaxed = true) {
            coEvery { forChat(777L) } returns emptyList()
        }
        val cloudSync = mockk<CloudSyncManager>(relaxed = true)

        val service = SavedMessagesInboxService(ctx, tg, folderDao, fileDao, cloudSync, dispatchers)
        val firstCount = service.scanAndRouteSavedMessages()
        val secondCount = service.scanAndRouteSavedMessages()

        assertThat(firstCount).isEqualTo(1)
        assertThat(secondCount).isEqualTo(0)
        val upsertSlot = slot<List<FileCacheEntity>>()
        coVerify(exactly = 1) { fileDao.upsertAll(capture(upsertSlot)) }
        assertThat(upsertSlot.captured.single().date).isEqualTo(expectedTsMs)
        coVerify(exactly = 1) { tg.copyFile(100L, 55L, 777L) }
    }
}
