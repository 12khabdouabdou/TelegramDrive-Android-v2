package com.tgdrive.feature.browser

import com.tgdrive.core.common.FileBucket
import com.tgdrive.core.common.classifyFile
import com.tgdrive.core.db.entity.FileCacheEntity
import com.tgdrive.core.download.ai.MediaQualityScorer
import kotlin.math.abs

internal data class HygieneSummary(
    val blurryOrDark: List<FileCacheEntity>,
    val burstExtras: List<FileCacheEntity>,
    val screenshots: List<FileCacheEntity>,
    val largeVideos: List<FileCacheEntity>,
    val duplicates: List<FileCacheEntity>,
) {
    val totalReclaimableBytes: Long
        get() = (blurryOrDark + burstExtras + duplicates)
            .distinctBy { it.chatId to it.messageId }
            .sumOf { it.fileSize }
}

/**
 * Pure off-UI analyzer computing blurry/dark shots, burst extras (keeping the
 * highest quality score per burst), duplicate groups (keeping highest quality /
 * starred), screenshots, and large videos.
 */
internal object HygieneAnalyzer {
    private const val BURST_WINDOW_MS = 3_500L
    private const val LARGE_VIDEO_MIN_BYTES = 50L * 1024L * 1024L

    fun analyze(media: List<FileCacheEntity>): HygieneSummary {
        val blurryOrDark = media.filter { MediaQualityScorer.isBlurryOrDark(it.qualityScore) }

        val sortedPhotos = media
            .filter { classifyFile(it.mimeType, it.fileName) == FileBucket.IMAGES }
            .sortedWith(
                compareBy<FileCacheEntity> { normalizeDateMs(it.date) }
                    .thenBy { it.chatId }
                    .thenBy { it.messageId },
            )
        val burstExtras = ArrayList<FileCacheEntity>()
        var i = 0
        while (i < sortedPhotos.size) {
            val anchor = sortedPhotos[i]
            val anchorMs = normalizeDateMs(anchor.date)
            var j = i + 1
            while (
                j < sortedPhotos.size &&
                abs(normalizeDateMs(sortedPhotos[j].date) - anchorMs) <= BURST_WINDOW_MS
            ) {
                j++
            }
            if (j - i > 1) {
                val group = sortedPhotos.subList(i, j)
                val keeper = pickBestKeeper(group, preferStarred = false)
                group.forEach { item ->
                    if (item !== keeper) burstExtras += item
                }
            }
            i = j
        }

        val screenshots = media.filter {
            val n = it.fileName.lowercase()
            n.contains("screenshot") || n.startsWith("scr_") || n.contains("screen_")
        }

        val largeVideos = media
            .filter {
                classifyFile(it.mimeType, it.fileName) == FileBucket.VIDEOS &&
                    it.fileSize >= LARGE_VIDEO_MIN_BYTES
            }
            .sortedByDescending { it.fileSize }

        val duplicates = ArrayList<FileCacheEntity>()
        media.groupBy { it.fileName.lowercase() to it.fileSize }.values.forEach { group ->
            if (group.size > 1) {
                val keeper = pickBestKeeper(group, preferStarred = true)
                group.forEach { item ->
                    if (item !== keeper) duplicates += item
                }
            }
        }

        return HygieneSummary(
            blurryOrDark = blurryOrDark,
            burstExtras = burstExtras,
            screenshots = screenshots,
            largeVideos = largeVideos,
            duplicates = duplicates,
        )
    }

    private fun pickBestKeeper(
        group: List<FileCacheEntity>,
        preferStarred: Boolean,
    ): FileCacheEntity {
        val comparator = Comparator<FileCacheEntity> { a, b ->
            if (preferStarred) {
                val starCmp = b.isStarred.compareTo(a.isStarred)
                if (starCmp != 0) return@Comparator starCmp
            }
            val scoreCmp = b.qualityScore.compareTo(a.qualityScore)
            if (scoreCmp != 0) return@Comparator scoreCmp
            val sizeCmp = b.fileSize.compareTo(a.fileSize)
            if (sizeCmp != 0) return@Comparator sizeCmp
            normalizeDateMs(a.date).compareTo(normalizeDateMs(b.date))
        }
        return group.minWith(comparator)
    }

    internal fun normalizeDateMs(raw: Long): Long = when {
        raw <= 0L -> 0L
        raw < 10_000_000_000L -> raw * 1000L
        else -> raw
    }
}
