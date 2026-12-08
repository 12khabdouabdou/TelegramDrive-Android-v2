package com.tgdrive.feature.autobackup

import java.time.Instant
import java.time.ZoneId

internal object BackupPathUtils {
    private val YEAR_SEGMENT_REGEX = Regex("^(19|20)\\d{2}$")
    private val FLOOD_WAIT_REGEX = Regex("(?:FLOOD_WAIT_|retry after\\s+)(\\d+)", RegexOption.IGNORE_CASE)

    fun parseFloodWaitSeconds(message: String?): Int? {
        if (message.isNullOrBlank()) return null
        return FLOOD_WAIT_REGEX.find(message)?.groupValues?.getOrNull(1)?.toIntOrNull()
    }

    fun buildVirtualPath(
        rootFolderTitle: String,
        relativeDir: String,
        organizeByDate: Boolean,
        captureTimestampMs: Long,
    ): String {
        val segments = ArrayList<String>(4)
        fun appendClean(raw: String) {
            raw.trim('/').split('/').filter { it.isNotBlank() && it != "." && it != ".." }.forEach { segments += it }
        }
        if (rootFolderTitle.isNotBlank()) appendClean(rootFolderTitle)
        val afterRootIdx = segments.size
        if (relativeDir.isNotBlank()) {
            appendClean(relativeDir)
        }
        val hasYearSegment = segments.subList(afterRootIdx, segments.size).any { YEAR_SEGMENT_REGEX.matches(it) }
        if (organizeByDate && captureTimestampMs > 0L && !hasYearSegment) {
            val z = Instant.ofEpochMilli(captureTimestampMs).atZone(ZoneId.systemDefault())
            segments += z.year.toString()
            segments += z.monthValue.toString().padStart(2, '0')
        }
        return segments.joinToString("/")
    }

    fun formatEtaShort(seconds: Long): String {
        if (seconds < 60L) return "${seconds}s"
        val mins = seconds / 60L
        val remSec = seconds % 60L
        if (mins < 60L) return "${mins}m ${remSec}s"
        val hrs = mins / 60L
        val remMin = mins % 60L
        return "${hrs}h ${remMin}m"
    }
}
