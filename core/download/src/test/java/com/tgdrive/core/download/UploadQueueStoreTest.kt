package com.tgdrive.core.download

import com.google.common.truth.Truth.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File

class UploadQueueStoreTest {

    @TempDir
    lateinit var tempDir: File

    @Test
    fun `round trip preserves history and normalizes stale active states to PAUSED`() {
        val storeFile = File(tempDir, "upload_queue.json")
        val store = UploadQueueStore.createForTest(storeFile)
        val original = listOf(
            UploadItem(
                id = "ul_active",
                chatId = -10011L,
                fileName = "archive \"spring\"\\clip.mp4.tgenc",
                totalBytes = 10_000L,
                uploadedBytes = 4_000L,
                progress = 0.4f,
                status = UploadStatus.UPLOADING,
                isEncrypted = true,
                startedAtMs = 1_000L,
            ),
            UploadItem(
                id = "ul_packing",
                chatId = -10011L,
                fileName = "Trip.zip",
                totalBytes = 5_000L,
                uploadedBytes = 0L,
                progress = 0.25f,
                status = UploadStatus.PACKING,
                statusDetail = "Packing 2/4",
                startedAtMs = 2_000L,
            ),
            UploadItem(
                id = "ul_done",
                chatId = -10012L,
                fileName = "report.pdf",
                totalBytes = 20_000L,
                uploadedBytes = 20_000L,
                progress = 1f,
                status = UploadStatus.DONE,
                statusDetail = "Uploaded",
                canCancel = false,
                canRetry = false,
                startedAtMs = 3_000L,
            ),
            UploadItem(
                id = "ul_failed",
                chatId = -10012L,
                fileName = "huge.mkv",
                totalBytes = 50_000L,
                uploadedBytes = 12_000L,
                progress = 0.24f,
                status = UploadStatus.FAILED,
                errorMessage = "FLOOD_WAIT_10",
                canCancel = false,
                canRetry = true,
                startedAtMs = 4_000L,
            ),
            UploadItem(
                id = "ul_cancelled",
                chatId = -10013L,
                fileName = "old.log",
                totalBytes = 500L,
                uploadedBytes = 100L,
                progress = 0.2f,
                status = UploadStatus.CANCELLED,
                canCancel = false,
                canRetry = true,
                startedAtMs = 5_000L,
            ),
        )

        store.save(original)
        val loaded = store.load()

        assertThat(loaded).hasSize(5)
        assertThat(loaded[0].fileName).isEqualTo("archive \"spring\"\\clip.mp4.tgenc")
        assertThat(loaded[0].status).isEqualTo(UploadStatus.PAUSED)
        assertThat(loaded[0].statusDetail).isEqualTo(UploadQueueStore.RESTART_DETAIL)
        assertThat(loaded[0].isEncrypted).isTrue()

        assertThat(loaded[1].status).isEqualTo(UploadStatus.PAUSED)
        assertThat(loaded[1].statusDetail).isEqualTo("Packing 2/4")

        assertThat(loaded[2].status).isEqualTo(UploadStatus.DONE)
        assertThat(loaded[2].progress).isEqualTo(1f)
        assertThat(loaded[2].canCancel).isFalse()

        assertThat(loaded[3].status).isEqualTo(UploadStatus.FAILED)
        assertThat(loaded[3].errorMessage).isEqualTo("FLOOD_WAIT_10")
        assertThat(loaded[3].canRetry).isTrue()

        assertThat(loaded[4].status).isEqualTo(UploadStatus.CANCELLED)
    }

    @Test
    fun `retention cap keeps all queued items plus newest 1000 terminal records`() {
        val active = listOf(
            UploadItem(id = "paused_keep", chatId = 1L, fileName = "keep.bin", status = UploadStatus.PAUSED),
            UploadItem(id = "active_keep", chatId = 1L, fileName = "keep2.bin", status = UploadStatus.UPLOADING),
        )
        val terminal = (1..1050).map { idx ->
            UploadItem(
                id = "done_$idx",
                chatId = 1L,
                fileName = "f_$idx.txt",
                status = UploadStatus.DONE,
                startedAtMs = idx.toLong(),
            )
        }
        val capped = UploadQueueStore.applyRetentionCap(active + terminal)
        assertThat(capped).hasSize(1002)
        assertThat(capped.any { it.id == "paused_keep" }).isTrue()
        assertThat(capped.any { it.id == "active_keep" }).isTrue()
        assertThat(capped.any { it.id == "done_1" }).isFalse()
        assertThat(capped.any { it.id == "done_50" }).isFalse()
        assertThat(capped.any { it.id == "done_51" }).isTrue()
        assertThat(capped.any { it.id == "done_1050" }).isTrue()
    }
}
