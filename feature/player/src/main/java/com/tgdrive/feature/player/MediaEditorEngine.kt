package com.tgdrive.feature.player

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.Matrix
import android.graphics.Paint
import android.net.Uri
import android.os.Handler
import android.os.Looper
import androidx.annotation.OptIn
import androidx.compose.ui.geometry.Offset
import androidx.media3.common.MediaItem
import androidx.media3.common.util.UnstableApi
import androidx.media3.transformer.Composition
import androidx.media3.transformer.EditedMediaItem
import androidx.media3.transformer.ExportException
import androidx.media3.transformer.ExportResult
import androidx.media3.transformer.Transformer
import com.tgdrive.core.common.DispatchersProvider
import com.tgdrive.core.common.Log
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.coroutines.resume

enum class PhotoFilterPreset(val labelResId: Int) {
    ORIGINAL(R.string.editor_filter_original),
    VIVID(R.string.editor_filter_vivid),
    WARM(R.string.editor_filter_warm),
    COOL(R.string.editor_filter_cool),
    BW(R.string.editor_filter_bw),
    FADE(R.string.editor_filter_fade),
}

internal data class EditorStroke(
    val normalizedPoints: List<Offset>,
    val isRedaction: Boolean,
)

internal fun filterMatrixValues(preset: PhotoFilterPreset): FloatArray = when (preset) {
    PhotoFilterPreset.ORIGINAL -> floatArrayOf(
        1f, 0f, 0f, 0f, 0f,
        0f, 1f, 0f, 0f, 0f,
        0f, 0f, 1f, 0f, 0f,
        0f, 0f, 0f, 1f, 0f,
    )
    PhotoFilterPreset.VIVID -> floatArrayOf(
        1.25f, -0.08f, -0.08f, 0f, 0f,
        -0.08f, 1.25f, -0.08f, 0f, 0f,
        -0.08f, -0.08f, 1.25f, 0f, 0f,
        0f, 0f, 0f, 1f, 0f,
    )
    PhotoFilterPreset.WARM -> floatArrayOf(
        1.14f, 0f, 0f, 0f, 12f,
        0f, 1.04f, 0f, 0f, 4f,
        0f, 0f, 0.88f, 0f, -8f,
        0f, 0f, 0f, 1f, 0f,
    )
    PhotoFilterPreset.COOL -> floatArrayOf(
        0.90f, 0f, 0f, 0f, -6f,
        0f, 1.02f, 0f, 0f, 2f,
        0f, 0f, 1.16f, 0f, 14f,
        0f, 0f, 0f, 1f, 0f,
    )
    PhotoFilterPreset.BW -> floatArrayOf(
        0.299f, 0.587f, 0.114f, 0f, 0f,
        0.299f, 0.587f, 0.114f, 0f, 0f,
        0.299f, 0.587f, 0.114f, 0f, 0f,
        0f, 0f, 0f, 1f, 0f,
    )
    PhotoFilterPreset.FADE -> floatArrayOf(
        0.88f, 0.06f, 0.06f, 0f, 20f,
        0.06f, 0.88f, 0.06f, 0f, 20f,
        0.06f, 0.06f, 0.88f, 0f, 20f,
        0f, 0f, 0f, 1f, 0f,
    )
}

internal fun decodePreviewBitmap(sourcePath: String, baseRotationDeg: Float, maxSide: Int): Bitmap? {
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeFile(sourcePath, bounds)
    if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
    var sample = 1
    while (bounds.outWidth / sample > maxSide || bounds.outHeight / sample > maxSide) {
        sample *= 2
    }
    val decoded = BitmapFactory.decodeFile(
        sourcePath,
        BitmapFactory.Options().apply { inSampleSize = sample },
    ) ?: return null
    val rot = ((baseRotationDeg % 360f) + 360f) % 360f
    return if (rot > 0.5f) {
        val m = Matrix().apply { postRotate(rot) }
        Bitmap.createBitmap(decoded, 0, 0, decoded.width, decoded.height, m, true).also {
            if (it !== decoded && !decoded.isRecycled) decoded.recycle()
        }
    } else {
        decoded
    }
}

internal suspend fun renderEditedPhotoFile(
    ctx: Context,
    sourcePath: String,
    baseRotationDeg: Float,
    straightenDeg: Float,
    aspectRatio: Float?,
    cropMargin: Float,
    preset: PhotoFilterPreset,
    strokes: List<EditorStroke>,
    dispatchers: DispatchersProvider,
): File? = withContext(dispatchers.io) {
    val base = decodePreviewBitmap(sourcePath, baseRotationDeg + straightenDeg, maxSide = 2560)
        ?: return@withContext null
    var cropped: Bitmap? = null
    return@withContext try {
        val marginScale = (1f - cropMargin * 0.45f).coerceIn(0.4f, 1f)
        val innerW = (base.width * marginScale).toInt().coerceIn(1, base.width)
        val innerH = (base.height * marginScale).toInt().coerceIn(1, base.height)
        val (cropW, cropH) = if (aspectRatio != null && aspectRatio > 0f) {
            val cur = innerW.toFloat() / innerH.toFloat().coerceAtLeast(1f)
            if (cur > aspectRatio) (innerH * aspectRatio).toInt().coerceIn(1, innerW) to innerH
            else innerW to (innerW / aspectRatio).toInt().coerceIn(1, innerH)
        } else {
            innerW to innerH
        }
        val x = ((base.width - cropW) / 2).coerceAtLeast(0)
        val y = ((base.height - cropH) / 2).coerceAtLeast(0)
        val canvasBmp = Bitmap.createBitmap(cropW, cropH, Bitmap.Config.ARGB_8888).also { cropped = it }
        val canvas = Canvas(canvasBmp)
        val filterPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            colorFilter = ColorMatrixColorFilter(ColorMatrix(filterMatrixValues(preset)))
        }
        canvas.drawBitmap(
            base,
            android.graphics.Rect(x, y, x + cropW, y + cropH),
            android.graphics.Rect(0, 0, cropW, cropH),
            filterPaint,
        )

        for (st in strokes) {
            if (st.normalizedPoints.size < 2) continue
            val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = if (st.isRedaction) android.graphics.Color.BLACK else android.graphics.Color.rgb(255, 64, 129)
                style = Paint.Style.STROKE
                strokeCap = Paint.Cap.ROUND
                strokeWidth = if (st.isRedaction) cropW * 0.045f else cropW * 0.015f
            }
            val p = android.graphics.Path().apply {
                moveTo(st.normalizedPoints.first().x * cropW, st.normalizedPoints.first().y * cropH)
                st.normalizedPoints.drop(1).forEach { lineTo(it.x * cropW, it.y * cropH) }
            }
            canvas.drawPath(p, paint)
        }

        val outFile = File(ctx.cacheDir, "edited_${System.currentTimeMillis()}.jpg")
        val ok = outFile.outputStream().use { canvasBmp.compress(Bitmap.CompressFormat.JPEG, 94, it) }
        if (ok) outFile else null
    } catch (t: Throwable) {
        Log.w("PhotoEditorSheet: render failed", t)
        null
    } finally {
        if (!base.isRecycled) base.recycle()
        cropped?.let { if (!it.isRecycled) it.recycle() }
    }
}

@OptIn(UnstableApi::class)
internal suspend fun transcodeTrimmedVideo(
    ctx: Context,
    sourcePath: String,
    startMs: Long,
    endMs: Long,
    muteAudio: Boolean,
    dispatchers: DispatchersProvider,
): File? {
    val srcFile = File(sourcePath)
    val srcExists = withContext(dispatchers.io) { srcFile.isFile }
    if (!srcExists) return null
    val outFile = withContext(dispatchers.io) {
        File(ctx.cacheDir, "trimmed_${System.currentTimeMillis()}.mp4")
    }
    val mediaItem = MediaItem.Builder()
        .setUri(Uri.fromFile(srcFile))
        .setClippingConfiguration(
            MediaItem.ClippingConfiguration.Builder()
                .setStartPositionMs(startMs.coerceAtLeast(0L))
                .setEndPositionMs(endMs.coerceAtLeast(startMs + 250L))
                .build(),
        )
        .build()
    val edited = EditedMediaItem.Builder(mediaItem)
        .setRemoveAudio(muteAudio)
        .build()

    val ok = withContext(dispatchers.main) {
        suspendCancellableCoroutine<Boolean> { cont ->
            val mainHandler = Handler(Looper.getMainLooper())
            val transformer = Transformer.Builder(ctx)
                .addListener(
                    object : Transformer.Listener {
                        override fun onCompleted(
                            composition: Composition,
                            exportResult: ExportResult,
                        ) {
                            if (cont.isActive) cont.resume(true)
                        }

                        override fun onError(
                            composition: Composition,
                            exportResult: ExportResult,
                            exportException: ExportException,
                        ) {
                            Log.w("VideoEditorSheet: Transformer error", exportException)
                            if (cont.isActive) cont.resume(false)
                        }
                    },
                )
                .build()
            mainHandler.post {
                runCatching { transformer.start(edited, outFile.absolutePath) }
                    .onFailure { if (cont.isActive) cont.resume(false) }
            }
            cont.invokeOnCancellation {
                mainHandler.post { runCatching { transformer.cancel() } }
            }
        }
    }
    return withContext(dispatchers.io) {
        if (ok && outFile.isFile && outFile.length() > 0L) {
            outFile
        } else {
            runCatching { outFile.delete() }
            null
        }
    }
}
