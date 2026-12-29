package com.tgdrive.feature.browser

import android.graphics.Bitmap
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material3.CircularProgressIndicator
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
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.tgdrive.core.db.entity.FileCacheEntity
import com.tgdrive.core.security.BackupCrypto
import com.tgdrive.core.ui.SecureWindowEffect
import com.tgdrive.core.ui.SwipeDismissGalleryPager
import com.tgdrive.core.ui.ZoomableContentContainer
import com.tgdrive.designsystem.components.MidnightCinemaIconButton
import com.tgdrive.designsystem.components.MidnightCinemaPill
import com.tgdrive.designsystem.components.MidnightGlassStateCard
import com.tgdrive.designsystem.components.MidnightStatusPill
import com.tgdrive.designsystem.theme.TgColors
import com.tgdrive.designsystem.theme.TgTypography

/**
 * RAM-only Vault media pager enforcing [WindowManager.LayoutParams.FLAG_SECURE].
 * Plaintext decrypted image bytes are decoded off the main thread and wiped immediately after decode.
 */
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
    var showChrome by remember { mutableStateOf(true) }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black),
    ) {
        val isCurrentZoomed = zoomedPage == pagerState.currentPage
        SwipeDismissGalleryPager(
            pagerState = pagerState,
            isCurrentZoomed = isCurrentZoomed,
            onSwipeDownDismiss = onClose,
            pageKey = { idx -> "${safeItems[idx].chatId}_${safeItems[idx].messageId}" },
            modifier = Modifier.fillMaxSize(),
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
                onTap = { showChrome = !showChrome },
                resetKey = entity.chatId to entity.messageId,
            ) {
                val bmp = bitmap
                when {
                    loading -> CircularProgressIndicator(color = TgColors.Tertiary)
                    bmp != null && !bmp.isRecycled -> {
                        val imageBitmap = remember(bmp) { bmp.asImageBitmap() }
                        Image(
                            bitmap = imageBitmap,
                            contentDescription = BackupCrypto.stripEncryptedExtension(entity.fileName),
                            modifier = Modifier.fillMaxSize(),
                            contentScale = ContentScale.Fit,
                        )
                    }
                    else -> MidnightGlassStateCard(
                        icon = Icons.Filled.Lock,
                        title = stringResource(R.string.vault_gallery_unavailable),
                        tint = TgColors.Tertiary,
                        isDarkCinema = true,
                    )
                }
            }
        }

        AnimatedVisibility(
            visible = showChrome,
            enter = fadeIn(),
            exit = fadeOut(),
            modifier = Modifier.align(Alignment.TopStart),
        ) {
            val cur = safeItems.getOrNull(pagerState.currentPage)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(
                        Brush.verticalGradient(
                            colors = listOf(Color.Black.copy(alpha = 0.78f), Color.Transparent),
                        ),
                    )
                    .statusBarsPadding()
                    .padding(horizontal = 8.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                MidnightCinemaIconButton(
                    icon = Icons.Filled.Close,
                    contentDescription = stringResource(R.string.vault_gallery_close),
                    onClick = onClose,
                )
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    Text(
                        text = BackupCrypto.stripEncryptedExtension(cur?.fileName.orEmpty()),
                        style = TgTypography.Display.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = Color.White,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    MidnightStatusPill(
                        text = stringResource(R.string.vault_ram_only_badge),
                        tint = TgColors.Tertiary,
                        icon = Icons.Filled.Lock,
                    )
                }
                MidnightCinemaPill {
                    Text(
                        text = stringResource(
                            R.string.vault_gallery_page_counter,
                            pagerState.currentPage + 1,
                            safeItems.size,
                        ),
                        style = TgTypography.Caption.copy(fontFeatureSettings = "tnum"),
                        fontWeight = FontWeight.SemiBold,
                        color = Color.White,
                    )
                }
            }
        }
    }
}
