package com.tgdrive.feature.player

import android.net.Uri
import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSpec
import com.google.common.truth.Truth.assertThat
import com.tgdrive.core.telegram.ChunkPart
import com.tgdrive.core.telegram.ChunkedFileManifest
import com.tgdrive.core.telegram.StreamFileInfo
import com.tgdrive.core.telegram.TelegramClient
import io.mockk.coEvery
import io.mockk.mockk
import kotlinx.coroutines.Dispatchers
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File

@OptIn(UnstableApi::class)
class TdLibVideoDataSourceTest {

    @Test
    fun `reopening closed data source succeeds for seek and moov reads`(@TempDir tmp: File) {
        val videoFile = File(tmp, "sample.mp4").apply {
            writeBytes("0123456789moov_atom_payload".toByteArray())
        }
        val tg = mockk<TelegramClient>(relaxed = true) {
            coEvery { openStreamFile("rem_seek") } returns StreamFileInfo(
                fileId = 77,
                size = videoFile.length(),
                localPath = videoFile.absolutePath,
                isCompleted = true,
            )
        }
        val ds = TdLibVideoDataSource(
            telegramClient = tg,
            remoteId = "rem_seek",
            fallbackTotalBytes = videoFile.length(),
            ioDispatcher = Dispatchers.Unconfined,
        )
        val uri = mockk<Uri>(relaxed = true)

        ds.open(DataSpec.Builder().setUri(uri).setPosition(0L).setLength(10L).build())
        val firstBuf = ByteArray(10)
        val n1 = ds.read(firstBuf, 0, firstBuf.size)
        ds.close()

        assertThat(n1).isEqualTo(10)
        assertThat(String(firstBuf)).isEqualTo("0123456789")

        // ExoPlayer reuses the same DataSource across close() -> open(newPosition) on seek
        ds.open(DataSpec.Builder().setUri(uri).setPosition(10L).setLength(17L).build())
        val seekBuf = ByteArray(17)
        val n2 = ds.read(seekBuf, 0, seekBuf.size)
        ds.close()

        assertThat(n2).isEqualTo(17)
        assertThat(String(seekBuf)).isEqualTo("moov_atom_payload")
    }

    @Test
    fun `streams arbitrary byte ranges and seeks seamlessly across multi-chunk manifest`(@TempDir tmp: File) {
        val c0 = File(tmp, "p0.bin").apply { writeBytes("AAAAAAAAAA".toByteArray()) }
        val c1 = File(tmp, "p1.bin").apply { writeBytes("BBBBBBBBBB".toByteArray()) }
        val c2 = File(tmp, "p2.bin").apply { writeBytes("CCCCCC".toByteArray()) }
        val manifest = ChunkedFileManifest(
            fileName = "big_4k_film.mp4",
            mimeType = "video/mp4",
            totalSize = 26L,
            parts = listOf(
                ChunkPart(0, 11L, "r0", 0L, 10L, "p0"),
                ChunkPart(1, 12L, "r1", 10L, 10L, "p1"),
                ChunkPart(2, 13L, "r2", 20L, 6L, "p2"),
            ),
        )
        val tg = mockk<TelegramClient>(relaxed = true) {
            coEvery { openStreamFile("r0") } returns StreamFileInfo(1, 10L, c0.absolutePath, isCompleted = true)
            coEvery { openStreamFile("r1") } returns StreamFileInfo(2, 10L, c1.absolutePath, isCompleted = true)
            coEvery { openStreamFile("r2") } returns StreamFileInfo(3, 6L, c2.absolutePath, isCompleted = true)
        }
        val ds = TdLibVideoDataSource(
            telegramClient = tg,
            remoteId = "r0",
            fallbackTotalBytes = 26L,
            chunkManifest = manifest,
            ioDispatcher = Dispatchers.Unconfined,
        )
        val uri = mockk<Uri>(relaxed = true)

        ds.open(DataSpec.Builder().setUri(uri).setPosition(7L).setLength(16L).build())
        val out = ByteArray(16)
        var total = 0
        while (total < 16) {
            val n = ds.read(out, total, 16 - total)
            if (n <= 0) break
            total += n
        }
        ds.close()

        assertThat(total).isEqualTo(16)
        assertThat(String(out)).isEqualTo("AAABBBBBBBBBBCCC")
    }
}
