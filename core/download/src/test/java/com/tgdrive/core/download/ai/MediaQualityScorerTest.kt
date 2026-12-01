package com.tgdrive.core.download.ai

import com.google.common.truth.Truth.assertThat
import org.junit.jupiter.api.Test

class MediaQualityScorerTest {

    @Test
    fun `sharp high-contrast grid scores noticeably higher than flat blurry or dark grids`() {
        val w = 32
        val h = 32
        val sharp = FloatArray(w * h) { i ->
            val x = i % w
            val y = i / w
            if ((x + y) % 2 == 0) 210f else 45f
        }
        val blurry = FloatArray(w * h) { 128f }
        val dark = FloatArray(w * h) { i ->
            val x = i % w
            val y = i / w
            if ((x + y) % 2 == 0) 14f else 6f
        }

        val sharpReport = MediaQualityScorer.scoreLumaGrid(sharp, w, h)
        val blurryReport = MediaQualityScorer.scoreLumaGrid(blurry, w, h)
        val darkReport = MediaQualityScorer.scoreLumaGrid(dark, w, h)

        assertThat(sharpReport.isBlurry).isFalse()
        assertThat(sharpReport.isTooDark).isFalse()
        assertThat(sharpReport.score).isGreaterThan(0.7f)

        assertThat(blurryReport.isBlurry).isTrue()
        assertThat(blurryReport.score).isLessThan(sharpReport.score)

        assertThat(darkReport.isTooDark).isTrue()
        assertThat(darkReport.isLowQuality).isTrue()
        assertThat(MediaQualityScorer.isBlurryOrDark(darkReport.score)).isTrue()
    }
}
