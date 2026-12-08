package com.tgdrive.feature.browser

import com.google.common.truth.Truth.assertThat
import com.tgdrive.core.db.entity.FileCacheEntity
import org.junit.jupiter.api.Test

class HygieneAnalyzerTest {

    @Test
    fun `burst groups keep highest qualityScore photo regardless of timestamp order`() {
        val t0 = 1_700_000_000_000L
        val lowFirst = mediaItem(id = 1L, name = "IMG_1.jpg", dateMs = t0, qualityScore = 0.25f)
        val sharpMiddle = mediaItem(id = 2L, name = "IMG_2.jpg", dateMs = t0 + 900L, qualityScore = 0.92f)
        val mediumLast = mediaItem(id = 3L, name = "IMG_3.jpg", dateMs = t0 + 1_800L, qualityScore = 0.64f)
        val separate = mediaItem(id = 4L, name = "IMG_4.jpg", dateMs = t0 + 10_000L, qualityScore = 0.50f)

        val summary = HygieneAnalyzer.analyze(listOf(lowFirst, sharpMiddle, mediumLast, separate))

        assertThat(summary.burstExtras.map { it.messageId }).containsExactly(1L, 3L)
        assertThat(summary.burstExtras.map { it.messageId }).doesNotContain(2L)
        assertThat(summary.burstExtras.map { it.messageId }).doesNotContain(4L)
    }

    @Test
    fun `duplicates keep starred or highest quality copy and flag others`() {
        val unstarredHigh = mediaItem(
            id = 10L,
            name = "Copy.jpg",
            size = 2048L,
            qualityScore = 0.90f,
            starred = false,
        )
        val starredLower = mediaItem(
            id = 11L,
            name = "copy.jpg",
            size = 2048L,
            qualityScore = 0.75f,
            starred = true,
        )

        val summary = HygieneAnalyzer.analyze(listOf(unstarredHigh, starredLower))

        assertThat(summary.duplicates.map { it.messageId }).containsExactly(10L)
    }

    @Test
    fun `classifies blurry screenshots large videos and deduplicates reclaimable bytes`() {
        val blurryDup1 = mediaItem(
            id = 20L,
            name = "Screenshot_2025.png",
            size = 5_000_000L,
            qualityScore = 0.15f,
        )
        val sharpKeeper = mediaItem(
            id = 21L,
            name = "Screenshot_2025.png",
            size = 5_000_000L,
            qualityScore = 0.85f,
        )
        val largeVideo = mediaItem(
            id = 22L,
            name = "trip.mp4",
            mime = "video/mp4",
            size = 60L * 1024L * 1024L,
            qualityScore = 0.80f,
        )

        val summary = HygieneAnalyzer.analyze(listOf(blurryDup1, sharpKeeper, largeVideo))

        assertThat(summary.blurryOrDark.map { it.messageId }).containsExactly(20L)
        assertThat(summary.duplicates.map { it.messageId }).containsExactly(20L)
        assertThat(summary.screenshots).hasSize(2)
        assertThat(summary.largeVideos.map { it.messageId }).containsExactly(22L)
        // blurryDup1 appears in both blurryOrDark and duplicates, counted once
        assertThat(summary.totalReclaimableBytes).isEqualTo(5_000_000L)
    }

    private fun mediaItem(
        id: Long,
        name: String,
        mime: String = "image/jpeg",
        size: Long = 1024L,
        dateMs: Long = 1_700_000_000_000L + id * 20_000L,
        qualityScore: Float = 0.8f,
        starred: Boolean = false,
    ): FileCacheEntity = FileCacheEntity(
        messageId = id,
        chatId = 100L,
        fileName = name,
        fileSize = size,
        mimeType = mime,
        thumbnailPath = null,
        date = dateMs,
        qualityScore = qualityScore,
        isStarred = starred,
    )
}
