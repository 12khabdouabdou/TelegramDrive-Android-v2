package com.tgdrive.core.ui

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.BrokenImage
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import coil.Coil
import coil.compose.AsyncImage
import coil.request.ImageRequest
import com.tgdrive.designsystem.components.MidnightCinemaIconButton
import com.tgdrive.designsystem.components.MidnightCinemaPill
import com.tgdrive.designsystem.theme.TgTypography
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/**
 * Full-screen swipeable image viewer with bounded pinch-zoom, double-tap
 * zoom toggle, safe multi-touch vs pager arbitration, and IO image decoding.
 */
@Composable
fun ImageViewer(
    imagePaths: List<String>,
    initialPage: Int = 0,
    onDismiss: () -> Unit,
    onToggleChrome: (() -> Unit)? = null,
) {
    if (onToggleChrome == null) {
        BackHandler(onBack = onDismiss)
    }

    val safeInitial = initialPage.coerceIn(0, (imagePaths.size - 1).coerceAtLeast(0))
    val pagerState = rememberPagerState(initialPage = safeInitial) { imagePaths.size }
    var isCurrentZoomed by remember { mutableStateOf(false) }

    LaunchedEffect(pagerState.currentPage) {
        isCurrentZoomed = false
    }

    Box(modifier = Modifier.fillMaxSize()) {
        SwipeDismissGalleryPager(
            pagerState = pagerState,
            isCurrentZoomed = isCurrentZoomed,
            onSwipeDownDismiss = onDismiss,
        ) { page ->
            val path = imagePaths[page]
            ZoomableImagePage(
                path = path,
                isActive = page == pagerState.currentPage,
                onZoomChanged = { zoomed ->
                    if (page == pagerState.currentPage) {
                        isCurrentZoomed = zoomed
                    }
                },
                onTap = { onToggleChrome?.invoke() },
            )
        }

        // Standalone overlay chrome when hosted without a caller chrome bar (e.g. ZipBrowser)
        if (onToggleChrome == null) {
            MidnightCinemaIconButton(
                icon = Icons.AutoMirrored.Filled.ArrowBack,
                contentDescription = stringResource(R.string.ui_viewer_back),
                onClick = onDismiss,
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .statusBarsPadding()
                    .padding(12.dp),
            )
            if (imagePaths.size > 1) {
                MidnightCinemaPill(
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .statusBarsPadding()
                        .padding(16.dp),
                ) {
                    Text(
                        text = "${pagerState.currentPage + 1} / ${imagePaths.size}",
                        color = Color.White,
                        style = TgTypography.Caption.copy(fontFeatureSettings = "tnum"),
                        fontWeight = FontWeight.SemiBold,
                    )
                }
            }
        }
    }
}

@Composable
fun ZoomableImagePage(
    path: String,
    isActive: Boolean,
    onZoomChanged: (Boolean) -> Unit,
    onTap: () -> Unit,
    rotationDegrees: Float = 0f,
) {
    val animatedRotation by animateFloatAsState(targetValue = rotationDegrees, label = "photo_rotation")
    var bitmap by remember(path) { mutableStateOf<Bitmap?>(null) }
    var decodeFailed by remember(path) { mutableStateOf(false) }
    var animatedFileExists by remember(path) { mutableStateOf(false) }
    val context = LocalContext.current
    val isAnimatedFormat = remember(path) {
        val ext = File(path).extension.lowercase()
        ext == "gif" || ext == "webp"
    }
    val sharedLoader = remember(context) { Coil.imageLoader(context) }

    DisposableEffect(path) {
        onDispose {
            val prev = bitmap
            bitmap = null
            if (prev != null && !prev.isRecycled) {
                prev.recycle()
            }
        }
    }

    LaunchedEffect(path, isAnimatedFormat) {
        val prev = bitmap
        bitmap = null
        if (prev != null && !prev.isRecycled) {
            prev.recycle()
        }
        decodeFailed = false
        if (isAnimatedFormat) {
            val exists = withContext(Dispatchers.IO) { File(path).isFile }
            animatedFileExists = exists
            if (!exists) decodeFailed = true
            return@LaunchedEffect
        }
        val decoded = withContext(Dispatchers.IO) { decodeSampledBitmap(path, 2048, 2048) }
        if (decoded != null) {
            bitmap = decoded
        } else {
            decodeFailed = true
        }
    }

    ZoomableContentContainer(
        isActive = isActive,
        onZoomChanged = onZoomChanged,
        onTap = onTap,
        resetKey = path,
        rotationDegrees = animatedRotation,
    ) {
        val bmp = bitmap
        when {
            decodeFailed -> {
                Box(contentAlignment = Alignment.Center) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Icon(
                            Icons.Filled.BrokenImage,
                            contentDescription = null,
                            tint = Color.White.copy(alpha = 0.7f),
                            modifier = Modifier.size(48.dp),
                        )
                        Text(
                            text = stringResource(R.string.ui_viewer_image_error),
                            color = Color.White.copy(alpha = 0.8f),
                            modifier = Modifier.padding(top = 8.dp),
                        )
                    }
                }
            }
            isAnimatedFormat && animatedFileExists -> {
                AsyncImage(
                    model = ImageRequest.Builder(context)
                        .data(File(path))
                        .build(),
                    imageLoader = sharedLoader,
                    contentDescription = stringResource(R.string.ui_viewer_image_desc),
                    contentScale = ContentScale.Fit,
                    onError = { decodeFailed = true },
                    modifier = Modifier.fillMaxSize(),
                )
            }
            bmp != null && !bmp.isRecycled -> {
                Image(
                    bitmap = bmp.asImageBitmap(),
                    contentDescription = stringResource(R.string.ui_viewer_image_desc),
                    contentScale = ContentScale.Fit,
                    modifier = Modifier.fillMaxSize(),
                )
            }
            else -> {
                CircularProgressIndicator(color = MaterialTheme.colorScheme.primary)
            }
        }
    }
}

private const val MAX_DECODED_BITMAP_BYTES = 32 * 1024 * 1024

private fun decodeSampledBitmap(path: String, reqWidth: Int, reqHeight: Int): Bitmap? {
    return try {
        val file = File(path)
        if (!file.isFile) return null
        val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(path, opts)
        val (h, w) = opts.outHeight to opts.outWidth
        if (h <= 0 || w <= 0) return null
        var inSampleSize = 1
        while (h / inSampleSize > reqHeight || w / inSampleSize > reqWidth) {
            inSampleSize *= 2
        }
        val decoded = BitmapFactory.decodeFile(
            path,
            BitmapFactory.Options().apply {
                this.inSampleSize = inSampleSize
                this.inPreferredConfig = Bitmap.Config.ARGB_8888
            },
        ) ?: return null
        val scaledOrDecoded = if (
            decoded.width > reqWidth ||
            decoded.height > reqHeight ||
            decoded.allocationByteCount > MAX_DECODED_BITMAP_BYTES
        ) {
            val scaleFactor = minOf(
                reqWidth.toFloat() / decoded.width.coerceAtLeast(1).toFloat(),
                reqHeight.toFloat() / decoded.height.coerceAtLeast(1).toFloat(),
                1f,
            )
            val targetW = (decoded.width * scaleFactor).toInt().coerceAtLeast(1)
            val targetH = (decoded.height * scaleFactor).toInt().coerceAtLeast(1)
            val scaled = Bitmap.createScaledBitmap(decoded, targetW, targetH, true)
            if (scaled !== decoded && !decoded.isRecycled) {
                decoded.recycle()
            }
            scaled
        } else {
            decoded
        }
        com.tgdrive.core.common.BitmapUtils.applyExifOrientationFromFile(path, scaledOrDecoded)
    } catch (_: Throwable) {
        null
    }
}
