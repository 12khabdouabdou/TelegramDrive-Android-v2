package com.tgdrive.feature.browser

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.graphics.Bitmap
import android.view.WindowManager
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Box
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
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.tgdrive.core.db.entity.FileCacheEntity
import com.tgdrive.core.security.BackupCrypto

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
    val context = LocalContext.current
    DisposableEffect(context) {
        val window = context.findVaultGalleryActivity()?.window
        val hadSecure = ((window?.attributes?.flags ?: 0) and WindowManager.LayoutParams.FLAG_SECURE) != 0
        if (!hadSecure) window?.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        onDispose {
            if (!hadSecure) window?.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
        }
    }

    val safeItems = items.ifEmpty { return }
    val pagerState = rememberPagerState(
        initialPage = initialIndex.coerceIn(0, safeItems.lastIndex),
        pageCount = { safeItems.size },
    )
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
                    Text(
                        text = BackupCrypto.stripEncryptedExtension(cur?.fileName.orEmpty()),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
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
            key = { idx -> "${safeItems[idx].chatId}_${safeItems[idx].messageId}" },
            modifier = Modifier
                .fillMaxSize()
                .padding(padding),
        ) { page ->
            val entity = safeItems[page]
            var bitmap by remember(entity.chatId, entity.messageId) { mutableStateOf<Bitmap?>(null) }
            var loading by remember(entity.chatId, entity.messageId) { mutableStateOf(true) }

            LaunchedEffect(entity.chatId, entity.messageId) {
                loading = true
                bitmap = decryptToBitmap(entity)
                loading = false
            }

            Box(
                modifier = Modifier.fillMaxSize(),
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

private tailrec fun Context.findVaultGalleryActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findVaultGalleryActivity()
    else -> null
}
