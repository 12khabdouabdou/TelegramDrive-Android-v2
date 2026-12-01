package com.tgdrive.feature.autobackup

import androidx.exifinterface.media.ExifInterface
import com.google.common.truth.Truth.assertThat
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import org.junit.jupiter.api.Test

class StagingManagerExifTest {

    @Test
    fun `PRESERVED_EXIF_TAGS includes GPS, capture time, and device tags`() {
        assertThat(StagingManager.PRESERVED_EXIF_TAGS).containsAtLeast(
            ExifInterface.TAG_DATETIME_ORIGINAL,
            ExifInterface.TAG_GPS_LATITUDE,
            ExifInterface.TAG_GPS_LATITUDE_REF,
            ExifInterface.TAG_GPS_LONGITUDE,
            ExifInterface.TAG_GPS_LONGITUDE_REF,
            ExifInterface.TAG_MAKE,
            ExifInterface.TAG_MODEL,
        )
    }

    @Test
    fun `copyExifMetadata copies non-blank preserved tags and skips blanks`() {
        val values = mapOf(
            ExifInterface.TAG_DATETIME_ORIGINAL to "2026:05:10 14:22:01",
            ExifInterface.TAG_GPS_LATITUDE to "37/1,46/1,2976/100",
            ExifInterface.TAG_GPS_LATITUDE_REF to "N",
            ExifInterface.TAG_GPS_LONGITUDE to "122/1,25/1,984/100",
            ExifInterface.TAG_GPS_LONGITUDE_REF to "W",
            ExifInterface.TAG_MAKE to "   ",
            ExifInterface.TAG_MODEL to null,
        )
        val src = mockk<ExifInterface>()
        every { src.getAttribute(any()) } answers { values[firstArg()] }
        val dst = mockk<ExifInterface>(relaxed = true)

        StagingManager.copyExifMetadata(src, dst)

        verify { dst.setAttribute(ExifInterface.TAG_DATETIME_ORIGINAL, "2026:05:10 14:22:01") }
        verify { dst.setAttribute(ExifInterface.TAG_GPS_LATITUDE, "37/1,46/1,2976/100") }
        verify { dst.setAttribute(ExifInterface.TAG_GPS_LATITUDE_REF, "N") }
        verify { dst.setAttribute(ExifInterface.TAG_GPS_LONGITUDE, "122/1,25/1,984/100") }
        verify { dst.setAttribute(ExifInterface.TAG_GPS_LONGITUDE_REF, "W") }
        verify(exactly = 0) { dst.setAttribute(ExifInterface.TAG_MAKE, any()) }
        verify(exactly = 0) { dst.setAttribute(ExifInterface.TAG_MODEL, any()) }
    }
}
