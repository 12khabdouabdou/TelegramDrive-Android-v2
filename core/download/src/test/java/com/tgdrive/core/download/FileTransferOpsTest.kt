package com.tgdrive.core.download

import com.google.common.truth.Truth.assertThat
import com.tgdrive.core.common.DispatchersProvider
import com.tgdrive.core.db.dao.FileCacheDao
import com.tgdrive.core.db.dao.FolderDao
import com.tgdrive.core.db.entity.FileCacheEntity
import com.tgdrive.core.db.entity.FolderEntity
import com.tgdrive.core.download.sync.CloudSyncManager
import com.tgdrive.core.telegram.TelegramClient
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.mockk
import io.mockk.verify
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Test

class FileTransferOpsTest {

    private fun testDispatchers(d: CoroutineDispatcher) = object : DispatchersProvider {
        override val io: CoroutineDispatcher = d
        override val main: CoroutineDispatcher = d
        override val default: CoroutineDispatcher = d
        override val unconfined: CoroutineDispatcher = d
    }

    private fun sampleFile(
        chatId: Long = 100L,
        messageId: Long = 10L,
        fileName: String = "secret.jpg.tgenc",
        virtualPath: String = "docs",
        isPinnedOffline: Boolean = false,
        isEncrypted: Boolean = true,
    ) = FileCacheEntity(
        messageId = messageId,
        chatId = chatId,
        fileName = fileName,
        fileSize = 2048L,
        mimeType = "application/octet-stream",
        thumbnailPath = "/thumbs/old.tgethumb",
        remoteId = "rem_$messageId",
        date = 1_700_000_000_000L,
        virtualPath = virtualPath,
        isPinnedOffline = isPinnedOffline,
        isEncryptedVault = isEncrypted,
    )

    private fun folder(chatId: Long, role: String) = FolderEntity(
        channelId = chatId,
        title = "Folder $chatId",
        createdAt = 1L,
        accessRole = role,
    )

    @Test
    fun `moveFile rejects read-only MEMBER source or destination folder`() = runTest {
        val d = StandardTestDispatcher(testScheduler)
        val tg = mockk<TelegramClient>(relaxed = true)
        val fileDao = mockk<FileCacheDao>(relaxed = true)
        val folderDao = mockk<FolderDao>(relaxed = true) {
            coEvery { getByChannelId(100L) } returns folder(100L, "MEMBER")
            coEvery { getByChannelId(200L) } returns folder(200L, "OWNER")
            coEvery { getByChannelId(300L) } returns folder(300L, "MEMBER")
        }
        val ops = FileTransferOps(
            tg,
            fileDao,
            folderDao,
            mockk(relaxed = true),
            mockk(relaxed = true),
            mockk(relaxed = true),
            testDispatchers(d),
        )

        val blockedSource = ops.moveFile(sampleFile(chatId = 100L), targetChatId = 200L)
        assertThat(blockedSource).isInstanceOf(FileTransferOps.TransferResult.Rejected::class.java)

        val ownerItem = sampleFile(chatId = 200L)
        val blockedDest = ops.moveFile(ownerItem, targetChatId = 300L)
        assertThat(blockedDest).isInstanceOf(FileTransferOps.TransferResult.Rejected::class.java)
        coVerify(exactly = 0) { tg.moveFile(any(), any(), any()) }
    }

    @Test
    fun `cross-chat moveFile migrates offline pin and encrypted thumbnail`() = runTest {
        val d = StandardTestDispatcher(testScheduler)
        val tg = mockk<TelegramClient>(relaxed = true) {
            coEvery { moveFile(100L, 10L, 200L) } returns 99L
        }
        val fileDao = mockk<FileCacheDao>(relaxed = true)
        val folderDao = mockk<FolderDao>(relaxed = true) {
            coEvery { getByChannelId(100L) } returns folder(100L, "OWNER")
            coEvery { getByChannelId(200L) } returns folder(200L, "ADMIN")
        }
        val pinStore = mockk<OfflinePinStore>(relaxed = true) {
            coEvery { getPinnedFilePathSync(100L, 10L) } returns "/pins/100_10"
            coEvery { pinFile(200L, 99L, "/pins/100_10", "secret.jpg.tgenc") } returns "/pins/200_99"
        }
        val thumbCache = mockk<MediaThumbnailCache>(relaxed = true) {
            coEvery {
                migrateOrCloneEncryptedThumb(100L, 10L, 200L, 99L, deleteOld = true)
            } returns "/thumbs/200_99.tgethumb"
        }
        val cloudSync = mockk<CloudSyncManager>(relaxed = true)
        val ops = FileTransferOps(tg, fileDao, folderDao, pinStore, thumbCache, cloudSync, testDispatchers(d))

        val res = ops.moveFile(sampleFile(chatId = 100L, isPinnedOffline = true), targetChatId = 200L, "/work/")
        assertThat(res).isInstanceOf(FileTransferOps.TransferResult.Success::class.java)
        val moved = (res as FileTransferOps.TransferResult.Success).resultEntity
        assertThat(moved.chatId).isEqualTo(200L)
        assertThat(moved.messageId).isEqualTo(99L)
        assertThat(moved.virtualPath).isEqualTo("work")
        assertThat(moved.thumbnailPath).isEqualTo("/thumbs/200_99.tgethumb")
        assertThat(moved.isPinnedOffline).isTrue()

        coVerify { pinStore.unpinFile(100L, 10L) }
        coVerify { fileDao.deleteById(100L, 10L) }
        verify { cloudSync.noteVirtualPathChanged(200L, 99L, "work") }
        verify { cloudSync.schedulePushMetadata() }
    }

    @Test
    fun `copyFile allows copying from MEMBER source to writable target and blocks MEMBER destination`() = runTest {
        val d = StandardTestDispatcher(testScheduler)
        val tg = mockk<TelegramClient>(relaxed = true) {
            coEvery { copyFile(100L, 10L, 200L) } returns 55L
        }
        val fileDao = mockk<FileCacheDao>(relaxed = true)
        val folderDao = mockk<FolderDao>(relaxed = true) {
            coEvery { getByChannelId(100L) } returns folder(100L, "MEMBER")
            coEvery { getByChannelId(200L) } returns folder(200L, "OWNER")
        }
        val thumbCache = mockk<MediaThumbnailCache>(relaxed = true) {
            coEvery {
                migrateOrCloneEncryptedThumb(100L, 10L, 200L, 55L, deleteOld = false)
            } returns "/thumbs/200_55.tgethumb"
        }
        val cloudSync = mockk<CloudSyncManager>(relaxed = true)
        val ops = FileTransferOps(
            tg,
            fileDao,
            folderDao,
            mockk(relaxed = true),
            thumbCache,
            cloudSync,
            testDispatchers(d),
        )

        val blocked = ops.copyFile(sampleFile(chatId = 200L), targetChatId = 100L)
        assertThat(blocked).isInstanceOf(FileTransferOps.TransferResult.Rejected::class.java)

        val ok = ops.copyFile(sampleFile(chatId = 100L, isPinnedOffline = true), targetChatId = 200L)
        assertThat(ok).isInstanceOf(FileTransferOps.TransferResult.Success::class.java)
        val copied = (ok as FileTransferOps.TransferResult.Success).resultEntity
        assertThat(copied.messageId).isEqualTo(55L)
        assertThat(copied.isPinnedOffline).isFalse()
        coVerify(exactly = 0) { fileDao.deleteById(any(), any()) }
    }

    @Test
    fun `moveFile clears stale thumbnailPath when encrypted thumb migration returns null`() = runTest {
        val d = StandardTestDispatcher(testScheduler)
        val tg = mockk<TelegramClient>(relaxed = true) {
            coEvery { moveFile(100L, 10L, 200L) } returns 99L
        }
        val fileDao = mockk<FileCacheDao>(relaxed = true)
        val folderDao = mockk<FolderDao>(relaxed = true) {
            coEvery { getByChannelId(100L) } returns folder(100L, "OWNER")
            coEvery { getByChannelId(200L) } returns folder(200L, "OWNER")
        }
        val thumbCache = mockk<MediaThumbnailCache>(relaxed = true) {
            coEvery {
                migrateOrCloneEncryptedThumb(100L, 10L, 200L, 99L, deleteOld = true)
            } returns null
        }
        val ops = FileTransferOps(
            tg,
            fileDao,
            folderDao,
            mockk(relaxed = true),
            thumbCache,
            mockk(relaxed = true),
            testDispatchers(d),
        )

        val res = ops.moveFile(sampleFile(chatId = 100L), targetChatId = 200L)
        assertThat(res).isInstanceOf(FileTransferOps.TransferResult.Success::class.java)
        val moved = (res as FileTransferOps.TransferResult.Success).resultEntity
        assertThat(moved.thumbnailPath).isNull()
    }
}
