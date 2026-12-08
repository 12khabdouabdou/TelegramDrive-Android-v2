package com.tgdrive.feature.browser

import android.content.Context
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import coil.memory.MemoryCache
import coil.request.CachePolicy
import coil.request.ImageRequest
import coil.size.Size
import com.tgdrive.core.db.entity.FileCacheEntity
import com.tgdrive.core.download.EncryptedThumbRequest
import com.tgdrive.core.security.BackupCrypto
import java.io.File

internal fun isEncryptedThumbnailCandidate(item: FileCacheEntity): Boolean =
    item.isEncryptedVault ||
        BackupCrypto.isEncryptedFileName(item.fileName) ||
        item.thumbnailPath?.endsWith(".tgethumb", ignoreCase = true) == true

/**
 * Builds a Coil [ImageRequest] while preserving the `.tgethumb` isolation boundary:
 * encrypted items ONLY decode via [EncryptedThumbRequest] when [encryptedPreviewFingerprint]
 * is explicitly supplied (Vault, Folders, Global Search), and never fall through to
 * plaintext [File] requests.
 */
internal fun buildFileThumbnailRequest(
    context: Context,
    item: FileCacheEntity,
    sizePx: Int,
    encryptedPreviewFingerprint: String? = null,
    thumbRefreshNonce: Int = 0,
    thumbVersion: Int = 0,
    lastGoodMemoryKey: MemoryCache.Key? = null,
    disableDiskCacheOnPlain: Boolean = true,
): ImageRequest? {
    if (isEncryptedThumbnailCandidate(item)) {
        val fp = encryptedPreviewFingerprint ?: return null
        val req = EncryptedThumbRequest(
            chatId = item.chatId,
            messageId = item.messageId,
            localPath = item.thumbnailPath,
            passphraseFingerprint = fp,
            retryVersion = thumbRefreshNonce + thumbVersion,
            remoteId = item.remoteId,
            fileName = item.fileName,
            fileSize = item.fileSize,
        )
        return ImageRequest.Builder(context)
            .data(req)
            .size(Size(sizePx, sizePx))
            .diskCachePolicy(CachePolicy.DISABLED)
            .crossfade(false)
            .build()
    }
    val path = item.thumbnailPath
        ?.takeIf { it.isNotBlank() && !it.endsWith(".tgethumb", ignoreCase = true) }
        ?: return null
    val file = File(path).takeIf { it.isFile && it.length() > 0L } ?: return null
    return ImageRequest.Builder(context)
        .data(file)
        .size(Size(sizePx, sizePx))
        .apply {
            if (disableDiskCacheOnPlain) {
                diskCachePolicy(CachePolicy.DISABLED)
            }
            if (thumbVersion > 0) {
                memoryCacheKey("$path#v$thumbVersion")
            }
            lastGoodMemoryKey?.let { placeholderMemoryCacheKey(it) }
        }
        .crossfade(false)
        .build()
}

@Composable
internal fun FileThumbnail(
    item: FileCacheEntity,
    fallbackIcon: ImageVector,
    fallbackTint: Color,
    sizePx: Int,
    modifier: Modifier = Modifier,
    encryptedPreviewFingerprint: String? = null,
    thumbRefreshNonce: Int = 0,
    thumbVersion: Int = 0,
    fallbackIconSize: Dp = 20.dp,
    contentDescription: String = item.fileName,
    onRequestThumbnail: ((Boolean) -> Unit)? = null,
) {
    val context = LocalContext.current
    val isEnc = remember(item) { isEncryptedThumbnailCandidate(item) }
    if (onRequestThumbnail != null) {
        val needsInitialThumb = remember(item.thumbnailPath, isEnc, encryptedPreviewFingerprint) {
            val p = item.thumbnailPath
            if (isEnc) {
                encryptedPreviewFingerprint != null &&
                    (p.isNullOrBlank() || !p.endsWith(".tgethumb", ignoreCase = true))
            } else {
                p.isNullOrBlank() || p.contains("/minithumbs/")
            }
        }
        LaunchedEffect(
            item.chatId,
            item.messageId,
            item.thumbnailPath,
            encryptedPreviewFingerprint,
            thumbRefreshNonce,
            needsInitialThumb,
        ) {
            if (needsInitialThumb || (thumbRefreshNonce > 0 && (!isEnc || encryptedPreviewFingerprint != null))) {
                onRequestThumbnail(thumbRefreshNonce > 0 && isEnc)
            }
        }
    }

    var loadFailed by remember(
        item.chatId,
        item.messageId,
        item.thumbnailPath,
        encryptedPreviewFingerprint,
        thumbRefreshNonce,
        thumbVersion,
    ) { mutableStateOf(false) }

    val request = remember(
        item.chatId,
        item.messageId,
        item.thumbnailPath,
        item.remoteId,
        item.fileName,
        item.fileSize,
        sizePx,
        encryptedPreviewFingerprint,
        thumbRefreshNonce,
        thumbVersion,
        context,
    ) {
        buildFileThumbnailRequest(
            context = context,
            item = item,
            sizePx = sizePx,
            encryptedPreviewFingerprint = encryptedPreviewFingerprint,
            thumbRefreshNonce = thumbRefreshNonce,
            thumbVersion = thumbVersion,
        )
    }

    if (!loadFailed && request != null) {
        AsyncImage(
            model = request,
            contentDescription = contentDescription,
            contentScale = ContentScale.Crop,
            onError = {
                loadFailed = true
                if (onRequestThumbnail != null && (!isEnc || encryptedPreviewFingerprint != null)) {
                    onRequestThumbnail(true)
                }
            },
            modifier = modifier.fillMaxSize(),
        )
    } else {
        Icon(
            imageVector = fallbackIcon,
            contentDescription = null,
            tint = fallbackTint,
            modifier = Modifier.size(fallbackIconSize),
        )
    }
}
