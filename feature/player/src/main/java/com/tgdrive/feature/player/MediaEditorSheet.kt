package com.tgdrive.feature.player

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.Matrix
import android.graphics.Paint
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Handler
import android.os.Looper
import androidx.compose.foundation.Canvas as ComposeCanvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Undo
import androidx.compose.material.icons.filled.Brush
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.CloudUpload
import androidx.compose.material.icons.filled.Crop
import androidx.compose.material.icons.filled.SaveAlt
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.RangeSlider
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix as ComposeColorMatrix
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.media3.common.MediaItem
import androidx.media3.common.util.UnstableApi
import androidx.media3.transformer.EditedMediaItem
import androidx.media3.transformer.ExportException
import androidx.media3.transformer.ExportResult
import androidx.media3.transformer.Transformer
import com.tgdrive.core.common.DispatchersProvider
import com.tgdrive.core.common.Log
import com.tgdrive.designsystem.theme.TgTypography
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Locale
import kotlin.coroutines.resume
import kotlin.math.roundToLong

enum class PhotoFilterPreset(val labelResId: Int) {
    ORIGINAL(R.string.editor_filter_original),
    VIVID(R.string.editor_filter_vivid),
    WARM(R.string.editor_filter_warm),
    COOL(R.string.editor_filter_cool),
    BW(R.string.editor_filter_bw),
    FADE(R.string.editor_filter_fade),
}

private data class EditorStroke(
    val normalizedPoints: List<Offset>,
    val isRedaction: Boolean,
)

private fun filterMatrixValues(preset: PhotoFilterPreset): FloatArray = when (preset) {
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

/**
 * Interactive non-destructive Photo Editor sheet: aspect crop + crop margin,
 * straighten slider (-15..+15 deg), ColorMatrix presets, freehand brush / black
 * redaction markup, Download export, and Save as Copy upload to Telegram Drive.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PhotoEditorSheet(
    sourcePath: String,
    originalName: String,
    baseRotationDeg: Float,
    dispatchers: DispatchersProvider,
    onExportDownloads: suspend (File, String) -> Boolean,
    onSaveCopyToDrive: suspend (File, String) -> Unit,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var previewBitmap by remember { mutableStateOf<Bitmap?>(null) }
    var aspectRatio by remember { mutableStateOf<Float?>(null) }
    var cropMargin by remember { mutableFloatStateOf(0f) }
    var straightenDeg by remember { mutableFloatStateOf(0f) }
    var selectedFilter by remember { mutableStateOf(PhotoFilterPreset.ORIGINAL) }
    var brushRedaction by remember { mutableStateOf(false) }
    var brushEnabled by remember { mutableStateOf(false) }
    var saving by remember { mutableStateOf(false) }
    val strokes = remember { mutableStateListOf<EditorStroke>() }
    var activePoints by remember { mutableStateOf<List<Offset>>(emptyList()) }

    LaunchedEffect(sourcePath, baseRotationDeg) {
        previewBitmap = withContext(dispatchers.io) {
            decodePreviewBitmap(sourcePath, baseRotationDeg, maxSide = 1280)
        }
    }

    ModalBottomSheet(
        onDismissRequest = { if (!saving) onDismiss() },
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    stringResource(R.string.editor_photo_title),
                    style = TgTypography.Display.titleMedium,
                    fontWeight = FontWeight.Bold,
                )
                Row {
                    if (strokes.isNotEmpty()) {
                        IconButton(onClick = { strokes.removeAt(strokes.lastIndex) }) {
                            Icon(
                                Icons.AutoMirrored.Filled.Undo,
                                contentDescription = stringResource(R.string.editor_undo_stroke),
                            )
                        }
                    }
                    IconButton(onClick = onDismiss, enabled = !saving) {
                        Icon(Icons.Filled.Close, contentDescription = null)
                    }
                }
            }

            BoxWithConstraints(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(270.dp)
                    .clip(RoundedCornerShape(14.dp))
                    .background(Color.Black),
                contentAlignment = Alignment.Center,
            ) {
                val bmp = previewBitmap
                if (bmp == null) {
                    CircularProgressIndicator()
                } else {
                    val cropScale = 1f / (1f - cropMargin * 0.45f).coerceIn(0.4f, 1f)
                    val colorFilter = remember(selectedFilter) {
                        ColorFilter.colorMatrix(ComposeColorMatrix(filterMatrixValues(selectedFilter)))
                    }
                    val targetAspect = aspectRatio ?: (bmp.width.toFloat() / bmp.height.toFloat().coerceAtLeast(1f))
                    val containerRatio = constraints.maxWidth.toFloat() / constraints.maxHeight.coerceAtLeast(1).toFloat()
                    val (fitWpx, fitHpx) = if (containerRatio > targetAspect) {
                        val h = constraints.maxHeight.coerceAtLeast(1)
                        val w = (h * targetAspect).toInt().coerceIn(1, constraints.maxWidth.coerceAtLeast(1))
                        w to h
                    } else {
                        val w = constraints.maxWidth.coerceAtLeast(1)
                        val h = (w / targetAspect.coerceAtLeast(0.01f)).toInt().coerceIn(1, constraints.maxHeight.coerceAtLeast(1))
                        w to h
                    }
                    val density = LocalDensity.current
                    val fitW = with(density) { fitWpx.toDp() }
                    val fitH = with(density) { fitHpx.toDp() }
                    Box(
                        modifier = Modifier
                            .size(fitW, fitH)
                            .clip(RoundedCornerShape(4.dp))
                            .pointerInput(brushEnabled, brushRedaction) {
                                if (!brushEnabled) return@pointerInput
                                detectDragGestures(
                                    onDragStart = { start ->
                                        val norm = Offset(
                                            (start.x / size.width.coerceAtLeast(1)).coerceIn(0f, 1f),
                                            (start.y / size.height.coerceAtLeast(1)).coerceIn(0f, 1f),
                                        )
                                        activePoints = listOf(norm)
                                    },
                                    onDrag = { change, _ ->
                                        val p = change.position
                                        val norm = Offset(
                                            (p.x / size.width.coerceAtLeast(1)).coerceIn(0f, 1f),
                                            (p.y / size.height.coerceAtLeast(1)).coerceIn(0f, 1f),
                                        )
                                        activePoints = activePoints + norm
                                        change.consume()
                                    },
                                    onDragEnd = {
                                        if (activePoints.size >= 2) {
                                            strokes += EditorStroke(activePoints, brushRedaction)
                                        }
                                        activePoints = emptyList()
                                    },
                                    onDragCancel = { activePoints = emptyList() },
                                )
                            },
                    ) {
                        Image(
                            bitmap = bmp.asImageBitmap(),
                            contentDescription = originalName,
                            contentScale = ContentScale.Crop,
                            colorFilter = colorFilter,
                            modifier = Modifier
                                .fillMaxSize()
                                .graphicsLayer {
                                    rotationZ = straightenDeg
                                    scaleX = cropScale
                                    scaleY = cropScale
                                },
                        )
                        ComposeCanvas(modifier = Modifier.fillMaxSize()) {
                            val drawOne: (List<Offset>, Boolean) -> Unit = { pts, redact ->
                                if (pts.size >= 2) {
                                    val path = Path().apply {
                                        moveTo(pts.first().x * size.width, pts.first().y * size.height)
                                        pts.drop(1).forEach { lineTo(it.x * size.width, it.y * size.height) }
                                    }
                                    drawPath(
                                        path = path,
                                        color = if (redact) Color.Black else Color(0xFFFF4081),
                                        style = Stroke(
                                            width = if (redact) size.width * 0.045f else size.width * 0.015f,
                                            cap = StrokeCap.Round,
                                        ),
                                    )
                                }
                            }
                            strokes.forEach { drawOne(it.normalizedPoints, it.isRedaction) }
                            if (activePoints.size >= 2) drawOne(activePoints, brushRedaction)
                        }
                    }
                }
            }

            // Aspect + Brush toggles
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                listOf(
                    null to stringResource(R.string.editor_aspect_free),
                    1f to "1:1",
                    4f / 3f to "4:3",
                    16f / 9f to "16:9",
                ).forEach { (ratio, label) ->
                    FilterChip(
                        selected = aspectRatio == ratio && !brushEnabled,
                        onClick = {
                            aspectRatio = ratio
                            brushEnabled = false
                        },
                        leadingIcon = { Icon(Icons.Filled.Crop, contentDescription = null) },
                        label = { Text(label) },
                    )
                }
                FilterChip(
                    selected = brushEnabled && !brushRedaction,
                    onClick = {
                        brushEnabled = !(brushEnabled && !brushRedaction)
                        brushRedaction = false
                    },
                    leadingIcon = { Icon(Icons.Filled.Brush, contentDescription = null) },
                    label = { Text(stringResource(R.string.editor_brush_draw)) },
                )
                FilterChip(
                    selected = brushEnabled && brushRedaction,
                    onClick = {
                        brushEnabled = !(brushEnabled && brushRedaction)
                        brushRedaction = true
                    },
                    label = { Text(stringResource(R.string.editor_brush_redact)) },
                )
            }

            // Filter strip
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                PhotoFilterPreset.entries.forEach { preset ->
                    FilterChip(
                        selected = selectedFilter == preset,
                        onClick = { selectedFilter = preset },
                        label = { Text(stringResource(preset.labelResId)) },
                    )
                }
            }

            Column {
                Text(
                    stringResource(
                        R.string.editor_straighten_crop,
                        straightenDeg,
                        (cropMargin * 45).toInt(),
                    ),
                    style = TgTypography.Caption,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Slider(
                    value = straightenDeg,
                    onValueChange = { straightenDeg = it },
                    valueRange = -15f..15f,
                )
                Slider(
                    value = cropMargin,
                    onValueChange = { cropMargin = it },
                    valueRange = 0f..0.75f,
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                OutlinedButton(
                    enabled = !saving && previewBitmap != null,
                    modifier = Modifier.weight(1f),
                    onClick = {
                        saving = true
                        scope.launch {
                            val rendered = renderEditedPhotoFile(
                                ctx = context,
                                sourcePath = sourcePath,
                                baseRotationDeg = baseRotationDeg,
                                straightenDeg = straightenDeg,
                                aspectRatio = aspectRatio,
                                cropMargin = cropMargin,
                                preset = selectedFilter,
                                strokes = strokes.toList(),
                                dispatchers = dispatchers,
                            )
                            if (rendered != null) {
                                val outName = "${originalName.substringBeforeLast('.')}_edited.jpg"
                                onExportDownloads(rendered, outName)
                                runCatching { rendered.delete() }
                            }
                            saving = false
                            onDismiss()
                        }
                    },
                ) {
                    Icon(Icons.Filled.SaveAlt, contentDescription = null)
                    Spacer(Modifier.width(6.dp))
                    Text(stringResource(R.string.editor_save_copy))
                }
                Button(
                    enabled = !saving && previewBitmap != null,
                    modifier = Modifier.weight(1f),
                    onClick = {
                        saving = true
                        scope.launch {
                            val rendered = renderEditedPhotoFile(
                                ctx = context,
                                sourcePath = sourcePath,
                                baseRotationDeg = baseRotationDeg,
                                straightenDeg = straightenDeg,
                                aspectRatio = aspectRatio,
                                cropMargin = cropMargin,
                                preset = selectedFilter,
                                strokes = strokes.toList(),
                                dispatchers = dispatchers,
                            )
                            if (rendered != null) {
                                val outName = "${originalName.substringBeforeLast('.')}_edited.jpg"
                                onSaveCopyToDrive(rendered, outName)
                            }
                            saving = false
                            onDismiss()
                        }
                    },
                ) {
                    Icon(Icons.Filled.CloudUpload, contentDescription = null)
                    Spacer(Modifier.width(6.dp))
                    Text(stringResource(R.string.editor_upload_copy))
                }
            }
        }
    }
}

/**
 * Media3 Transformer Video Editor sheet supporting start/end trimming and audio muting,
 * exporting to Downloads or uploading back to Telegram Drive.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun VideoEditorSheet(
    sourcePath: String,
    originalName: String,
    dispatchers: DispatchersProvider,
    onExportDownloads: suspend (File, String) -> Boolean,
    onSaveCopyToDrive: suspend (File, String) -> Unit,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var durationMs by remember(sourcePath) { mutableStateOf(0L) }
    var range by remember(sourcePath) { mutableStateOf(0f..1f) }
    var muteAudio by remember { mutableStateOf(false) }
    var exporting by remember { mutableStateOf(false) }

    LaunchedEffect(sourcePath) {
        durationMs = withContext(dispatchers.io) {
            val mmr = MediaMetadataRetriever()
            try {
                mmr.setDataSource(sourcePath)
                mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
            } catch (_: Throwable) {
                0L
            } finally {
                runCatching { mmr.release() }
            }
        }
    }

    ModalBottomSheet(
        onDismissRequest = { if (!exporting) onDismiss() },
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 20.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    stringResource(R.string.editor_video_title),
                    style = TgTypography.Display.titleMedium,
                    fontWeight = FontWeight.Bold,
                )
                IconButton(onClick = onDismiss, enabled = !exporting) {
                    Icon(Icons.Filled.Close, contentDescription = null)
                }
            }

            val totalSec = (durationMs / 1000.0).coerceAtLeast(1.0)
            val startMs = (range.start * durationMs).roundToLong()
            val endMs = (range.endInclusive * durationMs).roundToLong()
            Text(
                text = stringResource(
                    R.string.editor_video_trim_range,
                    startMs / 1000.0,
                    endMs / 1000.0,
                    totalSec,
                ),
                style = TgTypography.Mono,
            )
            RangeSlider(
                value = range,
                onValueChange = { next ->
                    if (next.endInclusive - next.start >= 0.05f) range = next
                },
                enabled = durationMs > 0L && !exporting,
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(stringResource(R.string.editor_video_mute_audio), style = TgTypography.Display.bodyMedium)
                Switch(checked = muteAudio, onCheckedChange = { muteAudio = it }, enabled = !exporting)
            }

            if (exporting) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.Center,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    CircularProgressIndicator()
                    Spacer(Modifier.width(12.dp))
                    Text(stringResource(R.string.editor_video_exporting))
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                OutlinedButton(
                    enabled = !exporting && durationMs > 0L,
                    modifier = Modifier.weight(1f),
                    onClick = {
                        exporting = true
                        scope.launch {
                            val out = transcodeTrimmedVideo(context, sourcePath, startMs, endMs, muteAudio, dispatchers)
                            if (out != null) {
                                val outName = "${originalName.substringBeforeLast('.')}_trimmed.mp4"
                                onExportDownloads(out, outName)
                                runCatching { out.delete() }
                            }
                            exporting = false
                            onDismiss()
                        }
                    },
                ) {
                    Text(stringResource(R.string.editor_save_copy))
                }
                Button(
                    enabled = !exporting && durationMs > 0L,
                    modifier = Modifier.weight(1f),
                    onClick = {
                        exporting = true
                        scope.launch {
                            val out = transcodeTrimmedVideo(context, sourcePath, startMs, endMs, muteAudio, dispatchers)
                            if (out != null) {
                                val outName = "${originalName.substringBeforeLast('.')}_trimmed.mp4"
                                onSaveCopyToDrive(out, outName)
                            }
                            exporting = false
                            onDismiss()
                        }
                    },
                ) {
                    Text(stringResource(R.string.editor_upload_copy))
                }
            }
        }
    }
}

private fun decodePreviewBitmap(sourcePath: String, baseRotationDeg: Float, maxSide: Int): Bitmap? {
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

private suspend fun renderEditedPhotoFile(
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

@androidx.annotation.OptIn(UnstableApi::class)
private suspend fun transcodeTrimmedVideo(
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
                            composition: androidx.media3.transformer.Composition,
                            exportResult: ExportResult,
                        ) {
                            if (cont.isActive) cont.resume(true)
                        }

                        override fun onError(
                            composition: androidx.media3.transformer.Composition,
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
