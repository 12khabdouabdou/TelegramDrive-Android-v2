package com.tgdrive.feature.browser

import android.graphics.Bitmap
import android.view.WindowManager
import androidx.compose.foundation.Image
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.tgdrive.core.db.entity.FileCacheEntity
import com.tgdrive.core.security.BackupCrypto
import com.tgdrive.core.ui.SecureWindowEffect
import com.tgdrive.designsystem.theme.TgTypography

/**
 * RAM-only Vault media pager enforcing [WindowManager.LayoutParams.FLAG_SECURE].
 * Plaintext decrypted image bytes are decoded off the main thread and wiped immediately after decode.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun VaultGalleryScreen(
    items: List<FileCacheEntity>,
    initialIndex: Int = 0,
    decryptToBitmap: suspend (FileCacheEntity) -> Bitmap?,
    onClose: () -> Unit,
) {
    SecureWindowEffect(enabled = true)

    val safeItems = items.ifEmpty { return }
    val pagerState = rememberPagerState(
        initialPage = initialIndex.coerceIn(0, safeItems.lastIndex),
        pageCount = { safeItems.size },
    )
    var zoomedPage by remember { mutableStateOf<Int?>(null) }

    Scaffold(
        containerColor = Color.Black,
        topBar = {
            TopAppBar(
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = Color.Black.copy(alpha = 0.72f),
                    titleContentColor = Color.White,
                    navigationIconContentColor = Color.White,
                ),
                title = {
                    val cur = safeItems.getOrNull(pagerState.currentPage)
                    Column {
                        Text(
                            text = BackupCrypto.stripEncryptedExtension(cur?.fileName.orEmpty()),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            text = stringResource(
                                R.string.vault_gallery_page_counter,
                                pagerState.currentPage + 1,
                                safeItems.size,
                            ),
                            style = TgTypography.Caption,
                            color = Color.White.copy(alpha = 0.72f),
                        )
                    }
                },
                navigationIcon = {
                    IconButton(onClick = onClose) {
                        Icon(
                            Icons.Filled.Close,
                            contentDescription = stringResource(R.string.vault_gallery_close),
                        )
                    }
                },
            )
        },
    ) { padding ->
        HorizontalPager(
            state = pagerState,
            userScrollEnabled = zoomedPage != pagerState.currentPage,
            key = { idx -> "${safeItems[idx].chatId}_${safeItems[idx].messageId}" },
            modifier = Modifier
                .fillMaxSize()
                .padding(padding),
        ) { page ->
            val entity = safeItems[page]
            var bitmap by remember(entity.chatId, entity.messageId) { mutableStateOf<Bitmap?>(null) }
            var loading by remember(entity.chatId, entity.messageId) { mutableStateOf(true) }
            var scale by remember(entity.chatId, entity.messageId) { mutableFloatStateOf(1f) }
            var offset by remember(entity.chatId, entity.messageId) { mutableStateOf(Offset.Zero) }
            var containerSize by remember { mutableStateOf(IntSize.Zero) }

            LaunchedEffect(entity.chatId, entity.messageId) {
                loading = true
                bitmap = decryptToBitmap(entity)
                loading = false
            }

            LaunchedEffect(pagerState.currentPage) {
                if (pagerState.currentPage != page && scale != 1f) {
                    scale = 1f
                    offset = Offset.Zero
                }
            }

            LaunchedEffect(scale, pagerState.currentPage) {
                if (pagerState.currentPage == page) {
                    zoomedPage = if (scale > 1.02f) page else null
                }
            }

            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .onSizeChanged { containerSize = it },
                contentAlignment = Alignment.Center,
            ) {
                when {
                    loading -> CircularProgressIndicator(color = Color.White)
                    bitmap != null -> {
                        val bmp = bitmap ?: return@Box
                        val imageBitmap = remember(bmp) { bmp.asImageBitmap() }
                        Image(
                            bitmap = imageBitmap,
                            contentDescription = BackupCrypto.stripEncryptedExtension(entity.fileName),
                            modifier = Modifier
                                .fillMaxSize()
                                .pointerInput(entity.chatId, entity.messageId) {
                                    detectTapGestures(
                                        onDoubleTap = {
                                            if (scale > 1.02f) {
                                                scale = 1f
                                                offset = Offset.Zero
                                            } else {
                                                scale = 2.5f
                                            }
                                        },
                                    )
                                }
                                .pointerInput(entity.chatId, entity.messageId) {
                                    awaitEachGesture {
                                        while (true) {
                                            val event = awaitPointerEvent()
                                            val pressed = event.changes.count { it.pressed }
                                            if (pressed == 0) break
                                            val zoom = event.calculateZoom()
                                            val pan = event.calculatePan()
                                            if (pressed >= 2 || scale > 1.02f) {
                                                val nextScale = (scale * zoom).coerceIn(1f, 5f)
                                                scale = nextScale
                                                if (nextScale > 1.02f) {
                                                    val maxX = ((nextScale - 1f) * containerSize.width) / 2f
                                                    val maxY = ((nextScale - 1f) * containerSize.height) / 2f
                                                    offset = Offset(
                                                        x = (offset.x + pan.x).coerceIn(-maxX, maxX),
                                                        y = (offset.y + pan.y).coerceIn(-maxY, maxY),
                                                    )
                                                } else {
                                                    offset = Offset.Zero
                                                }
                                                event.changes.forEach { it.consume() }
                                            }
                                        }
                                    }
                                }
                                .graphicsLayer {
                                    scaleX = scale
                                    scaleY = scale
                                    translationX = offset.x
                                    translationY = offset.y
                                },
                            contentScale = ContentScale.Fit,
                        )
                    }
                    else -> Text(
                        text = stringResource(R.string.vault_gallery_unavailable),
                        color = Color.White.copy(alpha = 0.75f),
                        modifier = Modifier.padding(24.dp),
                    )
                }
            }
        }
    }
}
