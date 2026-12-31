package com.tgdrive.core.ui

import android.view.ViewGroup
import androidx.annotation.OptIn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.net.toUri
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.ProgressiveMediaSource
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import com.tgdrive.core.telegram.ChunkedFileManifest
import com.tgdrive.core.telegram.TelegramClient
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import java.io.File

@Immutable
data class InlineVideoSource(
    val localPath: String? = null,
    val remoteId: String = "",
    val chatId: Long = 0L,
    val messageId: Long = 0L,
    val fallbackBytes: Long = 0L,
    val chunkManifestJson: String? = null,
)

/**
 * Lightweight inline Media3 ExoPlayer surface supporting both local files and on-demand
 * TDLib byte-range streaming for MemoryStoryViewer and mixed-media image/video pagers.
 */
@OptIn(UnstableApi::class)
@Composable
fun InlineVideoPlayerView(
    source: InlineVideoSource,
    playWhenReady: Boolean = true,
    muted: Boolean = true,
    modifier: Modifier = Modifier,
    useController: Boolean = false,
    loop: Boolean = true,
    onProgressChanged: ((positionMs: Long, durationMs: Long) -> Unit)? = null,
    onVideoEnded: (() -> Unit)? = null,
    onRelease: (() -> Unit)? = null,
    telegramClient: TelegramClient? = null,
    ioDispatcher: CoroutineDispatcher? = null,
) {
    val context = LocalContext.current
    val appContext = context.applicationContext
    val currentOnProgressChanged by rememberUpdatedState(onProgressChanged)
    val currentOnVideoEnded by rememberUpdatedState(onVideoEnded)
    val currentOnRelease by rememberUpdatedState(onRelease)
    val player = remember(
        source.localPath,
        source.remoteId,
        source.chatId,
        source.messageId,
        source.chunkManifestJson,
    ) {
        ExoPlayer.Builder(appContext).build().apply {
            val localFile = source.localPath?.let(::File)?.takeIf { it.isFile && it.length() > 0L }
            if (localFile != null) {
                setMediaItem(MediaItem.fromUri(localFile.toUri()))
            } else if (source.remoteId.isNotBlank() && telegramClient != null && ioDispatcher != null) {
                val parsedManifest = ChunkedFileManifest.fromJson(source.chunkManifestJson)
                val factory = DataSource.Factory {
                    TdLibVideoDataSource(
                        telegramClient = telegramClient,
                        remoteId = source.remoteId,
                        fallbackTotalBytes = source.fallbackBytes,
                        chatId = source.chatId,
                        messageId = source.messageId,
                        chunkManifest = parsedManifest,
                        ioDispatcher = ioDispatcher,
                    )
                }
                val mediaSource = ProgressiveMediaSource.Factory(factory)
                    .createMediaSource(MediaItem.fromUri("tgstream://${source.chatId}/${source.messageId}"))
                setMediaSource(mediaSource)
            }
            repeatMode = if (loop) Player.REPEAT_MODE_ONE else Player.REPEAT_MODE_OFF
            volume = if (muted) 0f else 1f
            prepare()
        }
    }

    var userPaused by remember(player) { mutableStateOf(false) }

    LaunchedEffect(player, playWhenReady, muted, loop) {
        player.repeatMode = if (loop) Player.REPEAT_MODE_ONE else Player.REPEAT_MODE_OFF
        player.volume = if (muted) 0f else 1f
        if (!playWhenReady) {
            userPaused = false
            player.playWhenReady = false
        } else if (!userPaused) {
            player.playWhenReady = true
        }
    }

    LaunchedEffect(player, playWhenReady, onProgressChanged != null) {
        if (onProgressChanged == null || !playWhenReady) return@LaunchedEffect
        while (isActive) {
            currentOnProgressChanged?.invoke(
                player.currentPosition.coerceAtLeast(0L),
                player.duration.coerceAtLeast(0L),
            )
            delay(100L)
        }
    }

    DisposableEffect(player) {
        val listener = object : Player.Listener {
            override fun onPlaybackStateChanged(playbackState: Int) {
                if (playbackState == Player.STATE_ENDED) {
                    currentOnVideoEnded?.invoke()
                }
            }

            override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
                if (reason == Player.PLAY_WHEN_READY_CHANGE_REASON_USER_REQUEST) {
                    userPaused = !playWhenReady
                }
            }
        }
        player.addListener(listener)
        onDispose {
            player.removeListener(listener)
        }
    }

    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner, player, playWhenReady) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_PAUSE, Lifecycle.Event.ON_STOP -> runCatching { player.pause() }
                Lifecycle.Event.ON_RESUME -> runCatching {
                    if (playWhenReady && !userPaused) {
                        player.playWhenReady = true
                    }
                }
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
        }
    }

    DisposableEffect(player) {
        onDispose {
            runCatching {
                player.stop()
                player.clearMediaItems()
                player.release()
            }
            currentOnRelease?.invoke()
        }
    }

    AndroidView(
        factory = { ctx ->
            PlayerView(ctx).apply {
                this.useController = useController
                resizeMode = AspectRatioFrameLayout.RESIZE_MODE_FIT
                layoutParams = ViewGroup.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.MATCH_PARENT,
                )
                this.player = player
            }
        },
        update = { view ->
            if (view.useController != useController) {
                view.useController = useController
            }
            if (view.player !== player) {
                view.player = player
            }
        },
        onRelease = { view ->
            view.player = null
        },
        modifier = modifier,
    )
}
