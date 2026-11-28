package com.tgdrive.core.download

import com.google.common.truth.Truth.assertThat
import io.mockk.every
import io.mockk.mockk
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File

class LocalFileResolverTest {

    @Test
    fun `resolve prefers valid non-empty pinned file over completed download`(@TempDir dir: File) {
        val pinnedFile = File(dir, "pinned.mp4").apply { writeBytes(byteArrayOf(1, 2, 3)) }
        val dlFile = File(dir, "downloaded.mp4").apply { writeBytes(byteArrayOf(4, 5, 6)) }

        val pinStore = mockk<OfflinePinStore> {
            every { getPinnedFilePathSync(10L, 20L) } returns pinnedFile.absolutePath
        }
        val dlManager = mockk<DownloadManager> {
            every { findItem(10L, 20L) } returns DownloadItem(
                id = 20L,
                chatId = 10L,
                remoteId = "r20",
                fileName = "downloaded.mp4",
                localPath = dlFile.absolutePath,
                status = DownloadStatus.DONE,
            )
        }

        val resolved = LocalFileResolver.resolve(pinStore, dlManager, 10L, 20L)
        assertThat(resolved).isEqualTo(pinnedFile.absolutePath)
    }

    @Test
    fun `resolve falls back to DONE download and rejects empty or missing files`(@TempDir dir: File) {
        val emptyPin = File(dir, "empty.pdf").apply { writeBytes(ByteArray(0)) }
        val validDl = File(dir, "doc.pdf").apply { writeBytes("pdf-data".toByteArray()) }

        val pinStore = mockk<OfflinePinStore> {
            every { getPinnedFilePathSync(10L, 30L) } returns emptyPin.absolutePath
            every { getPinnedFilePathSync(10L, 31L) } returns File(dir, "missing.pdf").absolutePath
        }
        val dlManager = mockk<DownloadManager> {
            every { findItem(10L, 30L) } returns DownloadItem(
                id = 30L,
                chatId = 10L,
                remoteId = "r30",
                fileName = "doc.pdf",
                localPath = validDl.absolutePath,
                status = DownloadStatus.DONE,
            )
            every { findItem(10L, 31L) } returns DownloadItem(
                id = 31L,
                chatId = 10L,
                remoteId = "r31",
                fileName = "doc2.pdf",
                localPath = validDl.absolutePath,
                status = DownloadStatus.DOWNLOADING,
            )
        }

        assertThat(LocalFileResolver.resolve(pinStore, dlManager, 10L, 30L)).isEqualTo(validDl.absolutePath)
        assertThat(LocalFileResolver.resolve(pinStore, dlManager, 10L, 31L)).isNull()
    }
}
