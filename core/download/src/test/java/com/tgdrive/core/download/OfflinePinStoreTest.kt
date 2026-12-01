package com.tgdrive.core.download

import android.content.Context
import com.google.common.truth.Truth.assertThat
import com.tgdrive.core.common.DispatchersProvider
import com.tgdrive.core.db.dao.FileCacheDao
import com.tgdrive.core.db.entity.FileCacheEntity
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File

@OptIn(ExperimentalCoroutinesApi::class)
class OfflinePinStoreTest {

    @TempDir
    lateinit var tempDir: File

    private fun testDispatchers(): DispatchersProvider {
        val d = UnconfinedTestDispatcher()
        return object : DispatchersProvider {
            override val io: CoroutineDispatcher = d
            override val default: CoroutineDispatcher = d
            override val main: CoroutineDispatcher = d
            override val unconfined: CoroutineDispatcher = d
        }
    }

    @Test
    fun `discovers pre-existing pinned file and supports pin unpin and clear`() = runTest {
        val pinsDir = File(tempDir, "offline_pins").apply { mkdirs() }
        val preExisting = File(pinsDir, "100_200_doc.pdf").apply {
            writeText("existing-content")
        }
        val ctx = mockk<Context>(relaxed = true) {
            every { filesDir } returns tempDir
        }
        val dao = mockk<FileCacheDao>(relaxed = true)
        val store = OfflinePinStore(ctx, dao, testDispatchers())

        // Pre-existing file is indexed on first lookup
        assertThat(store.getPinnedFilePathSync(100L, 200L)).isEqualTo(preExisting.absolutePath)
        assertThat(store.getPinnedFilePathSync(999L, 888L)).isNull()

        // pinFile copies source, updates O(1) index, and updates DB flag
        val src = File(tempDir, "source_photo.jpg").apply { writeText("photo-bytes") }
        val pinnedPath = store.pinFile(100L, 300L, src.absolutePath, "vacation.jpg")
        assertThat(pinnedPath).isNotNull()
        assertThat(File(pinnedPath!!).readText()).isEqualTo("photo-bytes")
        assertThat(store.getPinnedFilePathSync(100L, 300L)).isEqualTo(pinnedPath)
        coVerify { dao.setPinnedOffline(100L, 300L, true) }

        // unpinFile deletes file, evicts index, and clears DB flag
        store.unpinFile(100L, 300L)
        assertThat(store.getPinnedFilePathSync(100L, 300L)).isNull()
        assertThat(File(pinnedPath).exists()).isFalse()
        coVerify { dao.setPinnedOffline(100L, 300L, false) }

        // Another chat survives unpinChat(100L)
        val src2 = File(tempDir, "other.bin").apply { writeText("other-bytes") }
        val otherPinned = store.pinFile(555L, 666L, src2.absolutePath, "other.bin")
        assertThat(otherPinned).isNotNull()

        store.unpinChat(100L)
        assertThat(store.getPinnedFilePathSync(100L, 200L)).isNull()
        assertThat(preExisting.exists()).isFalse()
        assertThat(store.getPinnedFilePathSync(555L, 666L)).isEqualTo(otherPinned)

        // clearAll removes everything and resets DB rows
        coEvery { dao.getPinnedOffline() } returns listOf(
            FileCacheEntity(
                messageId = 666L,
                chatId = 555L,
                fileName = "other.bin",
                fileSize = 11L,
                mimeType = "application/octet-stream",
                thumbnailPath = null,
                bucket = "OTHER",
                date = 1L,
                isPinnedOffline = true,
            ),
        )
        store.clearAll()
        assertThat(store.getPinnedFilePathSync(555L, 666L)).isNull()
        assertThat(File(otherPinned!!).exists()).isFalse()
        coVerify { dao.setPinnedOffline(555L, 666L, false) }
    }
}
