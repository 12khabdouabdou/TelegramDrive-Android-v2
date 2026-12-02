package com.tgdrive.core.download.ai

import com.tgdrive.core.db.entity.FileCacheEntity
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.asin
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

enum class MemoryKind {
    ON_THIS_DAY,
    TRIP,
    THEME,
}

data class SmartMemoryGroup(
    val id: String,
    val title: String,
    val subtitle: String,
    val kind: MemoryKind,
    val items: List<FileCacheEntity>,
)

/**
 * Pure-Kotlin generator for Smart Trip memories (GPS clusters >50 km from home median
 * spanning >=2 days) and AI Theme memories (Food, Nature, Pets, Receipts, Night).
 */
object MemoryEngine {
    private const val TRIP_MIN_HOME_KM = 50.0
    private const val TRIP_CLUSTER_RADIUS_KM = 60.0
    private const val TRIP_MIN_ITEMS = 3

    fun haversineKm(lat1: Double, lng1: Double, lat2: Double, lng2: Double): Double {
        val r = 6371.0
        val dLat = Math.toRadians(lat2 - lat1)
        val dLng = Math.toRadians(lng2 - lng1)
        val a = sin(dLat / 2) * sin(dLat / 2) +
            cos(Math.toRadians(lat1)) * cos(Math.toRadians(lat2)) *
            sin(dLng / 2) * sin(dLng / 2)
        return 2.0 * r * asin(sqrt(a.coerceIn(0.0, 1.0)))
    }

    fun buildTripMemories(
        media: List<FileCacheEntity>,
        zone: ZoneId = ZoneId.systemDefault(),
    ): List<SmartMemoryGroup> {
        val geo = media.filter { it.exifLat != null && it.exifLng != null }
            .sortedBy { normalizeMillis(it.date) }
        if (geo.size < TRIP_MIN_ITEMS) return emptyList()

        val homeCluster = geo.groupBy { item ->
            ((item.exifLat ?: 0.0) * 2.0).toInt() to ((item.exifLng ?: 0.0) * 2.0).toInt()
        }.values.maxByOrNull { it.size }.orEmpty()
        val homeLat = homeCluster.mapNotNull { it.exifLat }.average()
        val homeLng = homeCluster.mapNotNull { it.exifLng }.average()

        val away = geo.filter { item ->
            haversineKm(homeLat, homeLng, item.exifLat!!, item.exifLng!!) >= TRIP_MIN_HOME_KM
        }
        if (away.size < TRIP_MIN_ITEMS) return emptyList()

        val dateFmt = DateTimeFormatter.ofPattern("MMM yyyy", Locale.getDefault())
        val trips = ArrayList<MutableList<FileCacheEntity>>()
        for (item in away) {
            val itemDate = toLocalDate(item.date, zone)
            val anchor = trips.lastOrNull()
            if (anchor == null) {
                trips += mutableListOf(item)
            } else {
                val lastItem = anchor.last()
                val lastDate = toLocalDate(lastItem.date, zone)
                val distKm = haversineKm(
                    lastItem.exifLat!!,
                    lastItem.exifLng!!,
                    item.exifLat!!,
                    item.exifLng!!,
                )
                val daysGap = kotlin.math.abs(itemDate.toEpochDay() - lastDate.toEpochDay())
                if (distKm <= TRIP_CLUSTER_RADIUS_KM && daysGap <= 4L) {
                    anchor += item
                } else {
                    trips += mutableListOf(item)
                }
            }
        }

        return trips.mapNotNull { group ->
            if (group.size < TRIP_MIN_ITEMS) return@mapNotNull null
            val days = group.map { toLocalDate(it.date, zone) }.distinct()
            if (days.size < 2) return@mapNotNull null
            val firstDate = days.min()
            val locTitle = extractTopLocation(group) ?: "Trip"
            SmartMemoryGroup(
                id = "trip_${firstDate}_${locTitle.lowercase(Locale.US).replace(' ', '_')}",
                title = "Trip to $locTitle",
                subtitle = "${dateFmt.format(firstDate)} · ${group.size} items",
                kind = MemoryKind.TRIP,
                items = group.sortedByDescending { normalizeMillis(it.date) },
            )
        }
    }

    fun buildThemeMemories(media: List<FileCacheEntity>): List<SmartMemoryGroup> {
        if (media.size < 3) return emptyList()
        val themes = listOf(
            "food" to ("Food & Dining" to setOf("food", "dish", "meal", "restaurant", "coffee", "cake", "pizza")),
            "nature" to ("Nature & Outdoors" to setOf("mountain", "beach", "sea", "forest", "sunset", "sky", "tree")),
            "pets" to ("Pets & Animals" to setOf("dog", "cat", "pet", "puppy", "kitten", "animal", "pet_face")),
            "docs" to ("Receipts & Documents" to setOf("receipt", "invoice", "document", "paper", "passport", "text")),
            "night" to ("Night & Cityscapes" to setOf("night", "city", "neon", "street", "building", "fireworks")),
        )
        val haystacks = media.map { item ->
            item to "${item.aiTags.orEmpty()} ${item.ocrText.orEmpty()}".lowercase(Locale.US)
        }
        return themes.mapNotNull { (key, spec) ->
            val (title, keywords) = spec
            val matched = haystacks.mapNotNull { (item, hay) ->
                if (keywords.any { kw -> hay.contains(kw) }) item else null
            }
            if (matched.size >= 3) {
                SmartMemoryGroup(
                    id = "theme_$key",
                    title = title,
                    subtitle = "${matched.size} highlights",
                    kind = MemoryKind.THEME,
                    items = matched.sortedByDescending { normalizeMillis(it.date) },
                )
            } else {
                null
            }
        }
    }

    private fun extractTopLocation(items: List<FileCacheEntity>): String? {
        val counts = LinkedHashMap<String, Int>()
        for (item in items) {
            val tag = item.aiTags.orEmpty()
                .split(',')
                .map { it.trim() }
                .firstOrNull { it.startsWith("loc:", ignoreCase = true) }
                ?.substringAfter(':')
                ?.trim()
                ?.takeIf { it.isNotEmpty() }
                ?: continue
            counts[tag] = (counts[tag] ?: 0) + 1
        }
        val raw = counts.maxByOrNull { it.value }?.key ?: return null
        return raw.split(' ')
            .filter { it.isNotEmpty() }
            .joinToString(" ") { w -> w.replaceFirstChar { c -> c.titlecase(Locale.getDefault()) } }
    }

    private fun toLocalDate(rawEpoch: Long, zone: ZoneId): LocalDate =
        Instant.ofEpochMilli(normalizeMillis(rawEpoch)).atZone(zone).toLocalDate()

    private fun normalizeMillis(rawEpoch: Long): Long = when {
        rawEpoch <= 0L -> 0L
        rawEpoch < 10_000_000_000L -> rawEpoch * 1000L
        else -> rawEpoch
    }
}
