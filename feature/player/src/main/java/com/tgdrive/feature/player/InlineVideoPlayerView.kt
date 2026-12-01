package com.tgdrive.feature.player

import android.view.ViewGroup
import androidx.annotation.OptIn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.net.toUri
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import java.io.File

/**
 * Lightweight inline Media3 ExoPlayer surface for muted video previews in
 * MemoryStoryViewer and mixed-media image/video pagers.
 */
@OptIn(UnstableApi::class)
@Composable
fun InlineVideoPlayerView(
    localPath: String,
    playWhenReady: Boolean = true,
    muted: Boolean = true,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val player = remember(localPath) {
        ExoPlayer.Builder(context).build().apply {
            setMediaItem(MediaItem.fromUri(File(localPath).toUri()))
            repeatMode = Player.REPEAT_MODE_ONE
            volume = if (muted) 0f else 1f
            prepare()
        }
    }

    LaunchedEffect(player, playWhenReady, muted) {
        player.volume = if (muted) 0f else 1f
        player.playWhenReady = playWhenReady
    }

    DisposableEffect(player) {
        onDispose {
            runCatching { player.release() }
        }
    }

    AndroidView(
        factory = { ctx ->
            PlayerView(ctx).apply {
                useController = false
                resizeMode = AspectRatioFrameLayout.RESIZE_MODE_FIT
                layoutParams = ViewGroup.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.MATCH_PARENT,
                )
                this.player = player
            }
        },
        update = { view ->
            if (view.player !== player) {
                view.player = player
            }
        },
        modifier = modifier,
    )
}
