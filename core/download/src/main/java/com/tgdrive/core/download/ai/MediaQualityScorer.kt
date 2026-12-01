package com.tgdrive.core.download.ai

import android.graphics.Bitmap
import android.graphics.Color
import kotlin.math.sqrt

data class MediaQualityReport(
    val score: Float,
    val sharpnessVariance: Float,
    val meanLuma: Float,
    val isBlurry: Boolean,
    val isTooDark: Boolean,
) {
    val isLowQuality: Boolean get() = isBlurry || isTooDark || score < MediaQualityScorer.LOW_QUALITY_THRESHOLD
}

/**
 * Computes fast on-device Laplacian variance sharpness and mean luma darkness scores
 * (`0.0f..1.0f`) to power Unified Library Hygiene blurry/dark shot detection.
 */
object MediaQualityScorer {
    const val LOW_QUALITY_THRESHOLD = 0.28f
    private const val BLUR_VARIANCE_THRESHOLD = 110f
    private const val DARK_LUMA_THRESHOLD = 36f

    fun scoreBitmap(bitmap: Bitmap): Float {
        if (bitmap.width < 8 || bitmap.height < 8) return 0.5f
        val targetW = bitmap.width.coerceAtMost(96)
        val targetH = bitmap.height.coerceAtMost(96)
        val scaled = if (bitmap.width != targetW || bitmap.height != targetH) {
            Bitmap.createScaledBitmap(bitmap, targetW, targetH, true)
        } else {
            bitmap
        }
        return try {
            val n = targetW * targetH
            val pixels = IntArray(n)
            scaled.getPixels(pixels, 0, targetW, 0, 0, targetW, targetH)
            val luma = FloatArray(n) { i ->
                val p = pixels[i]
                0.299f * Color.red(p) + 0.587f * Color.green(p) + 0.114f * Color.blue(p)
            }
            scoreLumaGrid(luma, targetW, targetH).score
        } finally {
            if (scaled !== bitmap && !scaled.isRecycled) {
                scaled.recycle()
            }
        }
    }

    /**
     * Pure-Kotlin 4-neighbor Laplacian variance + luma scorer over `[0..255]` grayscale values.
     */
    fun scoreLumaGrid(luma: FloatArray, width: Int, height: Int): MediaQualityReport {
        if (width < 3 || height < 3 || luma.size < width * height) {
            return MediaQualityReport(
                score = 0.5f,
                sharpnessVariance = 0f,
                meanLuma = 128f,
                isBlurry = false,
                isTooDark = false,
            )
        }
        var sumLuma = 0.0
        for (i in 0 until width * height) {
            sumLuma += luma[i]
        }
        val meanLuma = (sumLuma / (width * height)).toFloat()

        var count = 0
        var sumLap = 0.0
        var sumLapSq = 0.0
        for (y in 1 until height - 1) {
            val row = y * width
            for (x in 1 until width - 1) {
                val idx = row + x
                val lap = (
                    luma[idx - width] +
                        luma[idx + width] +
                        luma[idx - 1] +
                        luma[idx + 1] -
                        4f * luma[idx]
                    ).toDouble()
                sumLap += lap
                sumLapSq += lap * lap
                count++
            }
        }
        val meanLap = if (count > 0) sumLap / count else 0.0
        val variance = if (count > 0) ((sumLapSq / count) - (meanLap * meanLap)).coerceAtLeast(0.0).toFloat() else 0f

        val sharpNorm = (sqrt(variance) / 28f).coerceIn(0f, 1f)
        val lumaNorm = when {
            meanLuma < 25f -> (meanLuma / 25f) * 0.35f
            meanLuma > 235f -> ((255f - meanLuma) / 20f).coerceIn(0.25f, 1f)
            else -> 1f
        }
        var combined = (sharpNorm * 0.72f + lumaNorm * 0.28f).coerceIn(0.01f, 1f)
        if (meanLuma < DARK_LUMA_THRESHOLD) {
            combined = minOf(combined, ((meanLuma / DARK_LUMA_THRESHOLD) * 0.25f).coerceIn(0.01f, 0.25f))
        }
        if (variance < BLUR_VARIANCE_THRESHOLD) {
            combined = minOf(combined, ((variance / BLUR_VARIANCE_THRESHOLD) * 0.27f).coerceIn(0.01f, 0.27f))
        }

        return MediaQualityReport(
            score = combined,
            sharpnessVariance = variance,
            meanLuma = meanLuma,
            isBlurry = variance < BLUR_VARIANCE_THRESHOLD,
            isTooDark = meanLuma < DARK_LUMA_THRESHOLD,
        )
    }

    fun isBlurryOrDark(qualityScore: Float): Boolean =
        qualityScore > 0f && qualityScore < LOW_QUALITY_THRESHOLD
}
