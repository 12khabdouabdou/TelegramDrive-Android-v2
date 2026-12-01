package com.tgdrive.core.download.ai

import com.google.common.truth.Truth.assertThat
import com.tgdrive.core.db.entity.FileCacheEntity
import org.junit.jupiter.api.Test
import java.time.LocalDate
import java.time.ZoneOffset

class MemoryEngineTest {

    private fun photo(
        id: Long,
        epochDay: LocalDate,
        lat: Double? = null,
        lng: Double? = null,
        aiTags: String? = null,
    ): FileCacheEntity = FileCacheEntity(
        messageId = id,
        chatId = 100L,
        fileName = "IMG_$id.jpg",
        fileSize = 2_000_000L,
        mimeType = "image/jpeg",
        thumbnailPath = null,
        date = epochDay.atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli(),
        exifLat = lat,
        exifLng = lng,
        aiTags = aiTags,
    )

    @Test
    fun `buildTripMemories detects multi-day trip over 50km from home median and themes match AI tags`() {
        val d0 = LocalDate.of(2026, 6, 1)
        val homePhotos = listOf(
            photo(1L, d0, 48.8566, 2.3522, "city, loc:paris"),
            photo(2L, d0.plusDays(1), 48.8570, 2.3510, "coffee, loc:paris"),
            photo(3L, d0.plusDays(2), 48.8550, 2.3530, "street, loc:paris"),
            photo(4L, d0.plusDays(3), 48.8560, 2.3540, "restaurant, food, loc:paris"),
            photo(5L, d0.plusDays(4), 48.8562, 2.3525, "park, city, loc:paris"),
        )
        val lyonTrip = listOf(
            photo(10L, d0.plusDays(10), 45.7640, 4.8357, "food, meal, loc:lyon"),
            photo(11L, d0.plusDays(11), 45.7650, 4.8365, "restaurant, food, loc:lyon"),
            photo(12L, d0.plusDays(11), 45.7660, 4.8370, "city, night, loc:lyon"),
            photo(13L, d0.plusDays(12), 45.7630, 4.8340, "sunset, river, loc:lyon"),
        )

        val trips = MemoryEngine.buildTripMemories(homePhotos + lyonTrip, ZoneOffset.UTC)
        assertThat(trips).hasSize(1)
        assertThat(trips.single().title).isEqualTo("Trip to Lyon")
        assertThat(trips.single().items).hasSize(4)

        val themes = MemoryEngine.buildThemeMemories(homePhotos + lyonTrip)
        assertThat(themes.any { it.title == "Food & Dining" && it.items.size >= 3 }).isTrue()
    }
}
