package com.tgdrive.feature.player

import android.net.Uri
import androidx.media3.datasource.DataSpec
import com.google.common.truth.Truth.assertThat
import com.tgdrive.core.telegram.StreamFileState
import com.tgdrive.core.telegram.TelegramClient
import io.mockk.coEvery
import io.mockk.mockk
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File

class TdLibVideoDataSourceTest {

    @Test
    fun `reopening closed data source succeeds for seek and moov reads`(@TempDir tmp: File) {
        val videoFile = File(tmp, "sample.mp4").apply {
            writeBytes("0123456789moov_atom_payload".toByteArray())
        }
        val tg = mockk<TelegramClient>(relaxed = true) {
            coEvery { openStreamFile("rem_seek") } returns StreamFileState(
                fileId = 77,
                size = videoFile.length(),
                localPath = videoFile.absolutePath,
                downloadedPrefixSize = videoFile.length(),
                isCompleted = true,
            )
        }
        val ds = TdLibVideoDataSource(
            telegramClient = tg,
            remoteId = "rem_seek",
            fallbackTotalBytes = videoFile.length(),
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
}
