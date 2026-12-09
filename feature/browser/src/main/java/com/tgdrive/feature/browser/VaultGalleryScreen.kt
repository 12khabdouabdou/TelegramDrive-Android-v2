package com.tgdrive.feature.browser

import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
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
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.tgdrive.core.db.entity.FileCacheEntity
import com.tgdrive.core.security.BackupCrypto
import com.tgdrive.core.ui.SecureWindowEffect
import com.tgdrive.core.ui.SwipeDismissGalleryPager
import com.tgdrive.core.ui.ZoomableContentContainer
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
                            style = TgTypography.Tabular,
                            color = Color.White.copy(alpha = 0.72f),
                        )
                    }
                },
                navigationIcon = {
                    IconButton(
                        onClick = onClose,
                        modifier = Modifier.size(48.dp),
                    ) {
                        Icon(
                            Icons.Filled.Close,
                            contentDescription = stringResource(R.string.vault_gallery_close),
                        )
                    }
                },
            )
        },
    ) { padding ->
        val isCurrentZoomed = zoomedPage == pagerState.currentPage
        SwipeDismissGalleryPager(
            pagerState = pagerState,
            isCurrentZoomed = isCurrentZoomed,
            onSwipeDownDismiss = onClose,
            pageKey = { idx -> "${safeItems[idx].chatId}_${safeItems[idx].messageId}" },
            modifier = Modifier
                .fillMaxSize()
                .padding(padding),
        ) { page ->
            val entity = safeItems[page]
            var bitmap by remember(entity.chatId, entity.messageId) { mutableStateOf<Bitmap?>(null) }
            var loading by remember(entity.chatId, entity.messageId) { mutableStateOf(true) }

            DisposableEffect(entity.chatId, entity.messageId) {
                onDispose {
                    val prev = bitmap
                    bitmap = null
                    if (prev != null && !prev.isRecycled) {
                        prev.recycle()
                    }
                }
            }

            LaunchedEffect(entity.chatId, entity.messageId) {
                loading = true
                val next = decryptToBitmap(entity)
                val prev = bitmap
                bitmap = next
                if (prev != null && prev !== next && !prev.isRecycled) {
                    prev.recycle()
                }
                loading = false
            }

            ZoomableContentContainer(
                isActive = pagerState.currentPage == page,
                onZoomChanged = { zoomed ->
                    if (pagerState.currentPage == page) {
                        zoomedPage = if (zoomed) page else null
                    }
                },
                resetKey = entity.chatId to entity.messageId,
            ) {
                val bmp = bitmap
                when {
                    loading -> CircularProgressIndicator(color = Color.White)
                    bmp != null && !bmp.isRecycled -> {
                        val imageBitmap = remember(bmp) { bmp.asImageBitmap() }
                        Image(
                            bitmap = imageBitmap,
                            contentDescription = BackupCrypto.stripEncryptedExtension(entity.fileName),
                            modifier = Modifier.fillMaxSize(),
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
