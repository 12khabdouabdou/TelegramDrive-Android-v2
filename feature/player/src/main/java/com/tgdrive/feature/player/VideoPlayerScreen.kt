package com.tgdrive.feature.player

import android.content.Context
import android.media.AudioManager
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.provider.OpenableColumns
import android.view.View
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.filled.AspectRatio
import androidx.compose.material.icons.filled.Audiotrack
import androidx.compose.material.icons.filled.Brightness6
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.ClosedCaption
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.FastForward
import androidx.compose.material.icons.filled.FastRewind
import androidx.compose.material.icons.filled.Headphones
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.LockOpen
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Movie
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PhotoCamera
import androidx.compose.material.icons.filled.PictureInPictureAlt
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.SkipPrevious
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.TrackSelectionOverride
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.FileDataSource
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.MergingMediaSource
import androidx.media3.exoplayer.source.ProgressiveMediaSource
import androidx.media3.exoplayer.source.SingleSampleMediaSource
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import com.tgdrive.core.common.Log
import com.tgdrive.core.db.entity.FileCacheEntity
import com.tgdrive.core.download.DownloadStatus
import com.tgdrive.core.ui.SecureWindowEffect
import com.tgdrive.core.ui.TdLibVideoDataSource
import com.tgdrive.core.ui.findActivity
import com.tgdrive.designsystem.theme.TgShapes
import com.tgdrive.designsystem.theme.TgTypography
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Locale

/**
 * Video player screen supporting local cached playback and progressive TDLib range
 * streaming with speed control, aspect-ratio cycling, embedded & external subtitles,
 * tap/swipe seek/brightness/volume gestures, cloud-synced resume position, and PiP.
 */
@Composable
fun VideoPlayerScreen(
    messageId: Long,
    onBack: () -> Unit,
    chatId: Long = 0L,
    initialLocalPath: String? = null,
    vm: VideoPlayerViewModel = hiltViewModel(),
) {
    var activeMessageId by remember(chatId, messageId, initialLocalPath) { mutableLongStateOf(messageId) }
    var siblingVideos by remember(chatId, initialLocalPath) { mutableStateOf<List<FileCacheEntity>>(emptyList()) }

    LaunchedEffect(chatId, initialLocalPath) {
        if (chatId != 0L && initialLocalPath.isNullOrBlank()) {
            siblingVideos = vm.loadSiblingVideos(chatId)
        }
    }

    val currentIdx = siblingVideos.indexOfFirst { it.messageId == activeMessageId }
    val prevVideoId = if (currentIdx > 0) siblingVideos[currentIdx - 1].messageId else null
    val nextVideoId = if (currentIdx >= 0 && currentIdx < siblingVideos.lastIndex) siblingVideos[currentIdx + 1].messageId else null

    androidx.compose.runtime.key(chatId, activeMessageId, initialLocalPath) {
        VideoPlayerBody(
            messageId = activeMessageId,
            onBack = onBack,
            chatId = chatId,
            initialLocalPath = initialLocalPath,
            onPrevVideo = prevVideoId?.let { nextId -> { activeMessageId = nextId } },
            onNextVideo = nextVideoId?.let { nextId -> { activeMessageId = nextId } },
            vm = vm,
        )
    }
}

@androidx.annotation.OptIn(UnstableApi::class)
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun VideoPlayerBody(
    messageId: Long,
    onBack: () -> Unit,
    chatId: Long = 0L,
    initialLocalPath: String? = null,
    onPrevVideo: (() -> Unit)? = null,
    onNextVideo: (() -> Unit)? = null,
    vm: VideoPlayerViewModel,
) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val activity = remember(ctx) { ctx.findActivity() }
    val audioManager = remember(ctx) {
        ctx.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
    }
    val config = LocalConfiguration.current
    val inPip = remember(config, activity) {
        activity != null && vm.pipController.isInPip(activity)
    }
    val pipSupported = remember(ctx) { vm.pipController.isPipSupported(ctx) }

    val downloadState by vm.downloadManager.state.collectAsStateWithLifecycle()
    var cachedEntry by remember(chatId, messageId, initialLocalPath) { mutableStateOf<FileCacheEntity?>(null) }
    val isEncryptedEntry = initialLocalPath.isNullOrBlank() && cachedEntry?.let {
        it.isEncryptedVault || it.fileName.endsWith(".tgenc", ignoreCase = true)
    } == true
    SecureWindowEffect(
        enabled = cachedEntry?.isLocked == true ||
            cachedEntry?.isEncryptedVault == true ||
            initialLocalPath?.contains("/decrypted/") == true,
    )
    var localPath by remember(chatId, messageId, initialLocalPath) {
        mutableStateOf<String?>(initialLocalPath?.takeIf { it.isNotBlank() } ?: vm.getLocalPath(messageId, chatId))
    }
    var playbackError by remember(chatId, messageId, initialLocalPath) { mutableStateOf<String?>(null) }
    var playerInitError by remember(chatId, messageId, initialLocalPath) { mutableStateOf<String?>(null) }
    var useProgressiveStream by remember(chatId, messageId, initialLocalPath) { mutableStateOf(false) }
    var isStreamingBuffering by remember(chatId, messageId, initialLocalPath) { mutableStateOf(false) }
    var streamFileId by remember(chatId, messageId, initialLocalPath) { mutableIntStateOf(0) }
    var fellBackToDownload by remember(chatId, messageId, initialLocalPath) { mutableStateOf(false) }
    var initialCloudSeekApplied by remember(chatId, messageId, initialLocalPath) { mutableStateOf(false) }
    val encryptedErrorMsg = stringResource(R.string.player_video_encrypted_error)

    val downloadItem = downloadState.items.find {
        it.id == messageId && (chatId == 0L || it.chatId == 0L || it.chatId == chatId)
    }
    val isDownloading =
        initialLocalPath.isNullOrBlank() && (
            downloadItem?.status == DownloadStatus.DOWNLOADING ||
                downloadItem?.status == DownloadStatus.QUEUED
            )
    val isPaused = initialLocalPath.isNullOrBlank() && downloadItem?.status == DownloadStatus.PAUSED
    val isFailed = initialLocalPath.isNullOrBlank() && (
        downloadItem?.status == DownloadStatus.FAILED ||
            downloadItem?.status == DownloadStatus.CANCELLED
        )
    val downloadProgress = downloadItem?.progress?.takeIf { it.isFinite() }?.coerceIn(0f, 1f) ?: 0f

    val mainHandler = remember { Handler(Looper.getMainLooper()) }
    val exo = remember(chatId, messageId) {
        try {
            val loadControl = DefaultLoadControl.Builder()
                .setBufferDurationsMs(
                    /* minBufferMs = */ 10_000,
                    /* maxBufferMs = */ 25_000,
                    /* bufferForPlaybackMs = */ 1_000,
                    /* bufferForPlaybackAfterRebufferMs = */ 2_000,
                )
                .setBackBuffer(5_000, true)
                .build()
            ExoPlayer.Builder(ctx.applicationContext)
                .setLoadControl(loadControl)
                .setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(C.USAGE_MEDIA)
                        .setContentType(C.AUDIO_CONTENT_TYPE_MOVIE)
                        .build(),
                    true,
                )
                .setHandleAudioBecomingNoisy(true)
                .build()
        } catch (t: Throwable) {
            Log.w("VideoPlayer: failed to create ExoPlayer", t)
            playerInitError = t.localizedMessage ?: "Video player initialization failed"
            null
        }
    }
    var savedPositionMs by rememberSaveable(chatId, messageId) { mutableLongStateOf(0L) }
    var playbackSpeed by rememberSaveable(chatId, messageId) { mutableFloatStateOf(1f) }
    var resizeMode by rememberSaveable(chatId, messageId) {
        mutableIntStateOf(AspectRatioFrameLayout.RESIZE_MODE_FIT)
    }
    var externalSubtitle by remember(chatId, messageId) {
        mutableStateOf<MediaItem.SubtitleConfiguration?>(null)
    }
    var showSubtitleSheet by remember { mutableStateOf(false) }
    var showAudioTrackSheet by remember { mutableStateOf(false) }
    var showToolsSheet by remember { mutableStateOf(false) }
    var touchLocked by remember { mutableStateOf(false) }
    var controlsVisible by remember { mutableStateOf(true) }
    var playerViewRef by remember { mutableStateOf<PlayerView?>(null) }
    var gestureHudState by remember { mutableStateOf<VideoGestureHudState?>(null) }
    var gestureHudStamp by remember { mutableIntStateOf(0) }
    var containerSize by remember { mutableStateOf(IntSize.Zero) }
    val playerPrefs = remember(ctx) {
        ctx.getSharedPreferences(PLAYER_PREFS_NAME, Context.MODE_PRIVATE)
    }
    var backgroundAudioEnabled by remember {
        mutableStateOf(playerPrefs.getBoolean(PREF_BG_AUDIO, false))
    }
    var showGestureHint by remember {
        mutableStateOf(!playerPrefs.getBoolean(PREF_GESTURE_HINT_SEEN, false))
    }
    val lifecycleOwner = LocalLifecycleOwner.current

    val subPicker = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument(),
    ) { pickedUri: Uri? ->
        if (pickedUri == null) return@rememberLauncherForActivityResult
        scope.launch {
            val loaded = withContext(Dispatchers.IO) {
                copyExternalSubtitle(ctx, pickedUri, chatId, messageId)
            }
            if (loaded != null) {
                val (subFile, subMime, subLabel) = loaded
                exo?.currentPosition?.coerceAtLeast(0L)?.let { pos ->
                    if (pos > 0L) savedPositionMs = pos
                }
                externalSubtitle = MediaItem.SubtitleConfiguration.Builder(Uri.fromFile(subFile))
                    .setMimeType(subMime)
                    .setLanguage("en")
                    .setLabel(subLabel)
                    .setSelectionFlags(C.SELECTION_FLAG_DEFAULT)
                    .build()
                exo?.let { player ->
                    player.trackSelectionParameters = player.trackSelectionParameters
                        .buildUpon()
                        .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, false)
                        .build()
                }
            }
        }
    }

    LaunchedEffect(gestureHudStamp) {
        if (gestureHudStamp > 0) {
            delay(900L)
            gestureHudState = null
        }
    }

    LaunchedEffect(chatId, messageId, initialLocalPath) {
        cachedEntry = if (initialLocalPath.isNullOrBlank()) vm.getCachedEntry(chatId, messageId) else null
    }

    LaunchedEffect(cachedEntry?.playbackPositionMs, exo) {
        val resumeMs = cachedEntry?.playbackPositionMs ?: 0L
        if (!initialCloudSeekApplied && resumeMs > 0L) {
            initialCloudSeekApplied = true
            if (savedPositionMs == 0L) {
                savedPositionMs = resumeMs
                exo?.let { p ->
                    if (p.currentPosition < 2_000L) {
                        runCatching { p.seekTo(resumeMs) }
                    }
                }
            }
        }
    }

    LaunchedEffect(chatId, messageId, initialLocalPath, downloadState.items, cachedEntry) {
        if (!initialLocalPath.isNullOrBlank()) {
            localPath = initialLocalPath
            useProgressiveStream = false
            isStreamingBuffering = false
            return@LaunchedEffect
        }
        val path = vm.getLocalPath(messageId, chatId)
        if (isEncryptedEntry) {
            useProgressiveStream = false
            isStreamingBuffering = false
            playbackError = encryptedErrorMsg
            return@LaunchedEffect
        }
        if (path != null && path != localPath) {
            localPath = path
            useProgressiveStream = false
            isStreamingBuffering = false
            playbackError = null
        } else if (path == null &&
            !fellBackToDownload &&
            !isDownloading &&
            !isPaused &&
            !isFailed &&
            cachedEntry?.remoteId?.isNotEmpty() == true
        ) {
            useProgressiveStream = true
            isStreamingBuffering = true
        }
    }

    var preparedSignature by remember(exo) { mutableStateOf<String?>(null) }

    LaunchedEffect(localPath, useProgressiveStream, cachedEntry?.remoteId, exo, externalSubtitle) {
        val player = exo ?: return@LaunchedEffect
        val path = localPath
        val subConfig = externalSubtitle
        if (path != null) {
            val sig = "local:$path|sub:${subConfig?.uri}"
            if (preparedSignature == sig) return@LaunchedEffect
            try {
                val file = File(path)
                if (!file.exists()) return@LaunchedEffect
                playbackError = null
                val itemBuilder = MediaItem.Builder().setUri(Uri.fromFile(file))
                if (subConfig != null) {
                    itemBuilder.setSubtitleConfigurations(listOf(subConfig))
                }
                player.setMediaItem(itemBuilder.build())
                if (savedPositionMs > 0L) player.seekTo(savedPositionMs)
                player.setPlaybackSpeed(playbackSpeed)
                player.prepare()
                player.playWhenReady = true
                preparedSignature = sig
            } catch (t: Throwable) {
                Log.w("VideoPlayer: failed to prepare local media", t)
                playbackError = t.localizedMessage ?: "Playback error"
            }
            return@LaunchedEffect
        }

        val entry = cachedEntry
        if (useProgressiveStream && entry != null && entry.remoteId.isNotEmpty() && !isEncryptedEntry) {
            val sig = "stream:${entry.remoteId}|sub:${subConfig?.uri}"
            if (preparedSignature == sig) return@LaunchedEffect
            try {
                playbackError = null
                val factory = DataSource.Factory {
                    TdLibVideoDataSource(
                        telegramClient = vm.telegramClient,
                        remoteId = entry.remoteId,
                        fallbackTotalBytes = entry.fileSize,
                        chatId = entry.chatId,
                        messageId = entry.messageId,
                        onOpenedFileId = { fid -> mainHandler.post { streamFileId = fid } },
                        chunkManifest = com.tgdrive.core.telegram.ChunkedFileManifest.fromJson(entry.chunkManifestJson),
                        ioDispatcher = vm.ioDispatcher,
                    )
                }
                val videoSource = ProgressiveMediaSource.Factory(factory)
                    .createMediaSource(MediaItem.fromUri("tgstream://video/$chatId/$messageId"))
                val finalSource = if (subConfig != null) {
                    val subSource = SingleSampleMediaSource.Factory(FileDataSource.Factory())
                        .createMediaSource(subConfig, C.TIME_UNSET)
                    MergingMediaSource(videoSource, subSource)
                } else {
                    videoSource
                }
                player.setMediaSource(finalSource)
                if (savedPositionMs > 0L) player.seekTo(savedPositionMs)
                player.setPlaybackSpeed(playbackSpeed)
                player.prepare()
                player.playWhenReady = true
                preparedSignature = sig
            } catch (t: Throwable) {
                Log.w("VideoPlayer: progressive stream setup failed — falling back to download", t)
                useProgressiveStream = false
                isStreamingBuffering = false
                fellBackToDownload = true
                vm.ensureDownloaded(entry)
            }
        }
    }

    val hasActiveVideo = localPath != null || useProgressiveStream

    LaunchedEffect(exo, hasActiveVideo, chatId, messageId) {
        val player = exo ?: return@LaunchedEffect
        if (!hasActiveVideo || chatId == 0L || messageId == 0L) return@LaunchedEffect
        while (true) {
            delay(15_000L)
            if (player.isPlaying) {
                val pos = player.currentPosition.coerceAtLeast(0L)
                val dur = player.duration.coerceAtLeast(0L)
                savedPositionMs = pos
                vm.savePlaybackPosition(chatId, messageId, pos, dur)
            }
        }
    }

    LaunchedEffect(hasActiveVideo, playbackError, playerInitError) {
        vm.pipController.setActive(
            hasActiveVideo && playbackError == null && playerInitError == null,
        )
    }

    val initialScreenBrightness = remember(activity) {
        activity?.window?.attributes?.screenBrightness
    }
    DisposableEffect(activity) {
        onDispose {
            if (activity != null && initialScreenBrightness != null) {
                runCatching {
                    val lp = activity.window.attributes
                    lp.screenBrightness = initialScreenBrightness
                    activity.window.attributes = lp
                }
            }
        }
    }

    DisposableEffect(lifecycleOwner, exo, activity, backgroundAudioEnabled) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_STOP && exo != null) {
                runCatching {
                    val pos = exo.currentPosition.coerceAtLeast(0L)
                    val dur = exo.duration.coerceAtLeast(0L)
                    savedPositionMs = pos
                    if (chatId != 0L && messageId != 0L) vm.savePlaybackPosition(chatId, messageId, pos, dur)
                    val inPipNow = activity != null && vm.pipController.isInPip(activity)
                    if (!inPipNow && !backgroundAudioEnabled) exo.pause()
                }
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    DisposableEffect(exo) {
        val listener = object : Player.Listener {
            override fun onPlaybackStateChanged(playbackState: Int) {
                isStreamingBuffering = useProgressiveStream && playbackState == Player.STATE_BUFFERING
            }

            override fun onPlayerError(error: PlaybackException) {
                Log.w("VideoPlayer: ExoPlayer error (streaming=$useProgressiveStream)", error)
                val entry = cachedEntry
                if (useProgressiveStream && !fellBackToDownload && entry != null) {
                    // Progressive seek/codec failure on partial stream -> download cleanly instead
                    useProgressiveStream = false
                    isStreamingBuffering = false
                    fellBackToDownload = true
                    playbackError = null
                    vm.ensureDownloaded(entry)
                } else {
                    isStreamingBuffering = false
                    playbackError = error.localizedMessage ?: "Playback error"
                }
            }
        }
        exo?.let { runCatching { it.addListener(listener) } }
        onDispose {
            runCatching {
                exo?.let {
                    val pos = it.currentPosition.coerceAtLeast(0L)
                    val dur = it.duration.coerceAtLeast(0L)
                    savedPositionMs = pos
                    if (chatId != 0L && messageId != 0L) vm.savePlaybackPosition(chatId, messageId, pos, dur)
                    it.removeListener(listener)
                    it.release()
                }
            }
            if (streamFileId != 0) {
                vm.cancelStream(streamFileId)
            }
            vm.pipController.setActive(false)
        }
    }

    val activeError = playerInitError ?: playbackError
    val seekBackText = stringResource(R.string.player_video_seek_back)
    val seekForwardText = stringResource(R.string.player_video_seek_forward)
    val fitText = stringResource(R.string.player_video_resize_fit)
    val zoomText = stringResource(R.string.player_video_resize_zoom)
    val fillText = stringResource(R.string.player_video_resize_fill)

    Box(
        modifier = Modifier
            .fillMaxSize()
            .onSizeChanged { containerSize = it }
            .background(Color.Black),
    ) {
        when {
            activeError != null -> {
                Column(
                    modifier = Modifier.align(Alignment.Center).padding(24.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Icon(
                        Icons.Filled.ErrorOutline,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.error,
                        modifier = Modifier.size(48.dp),
                    )
                    Spacer(Modifier.height(12.dp))
                    Text(
                        text = activeError.ifBlank { stringResource(R.string.player_video_error) },
                        color = Color.White,
                        style = TgTypography.Display.bodyMedium,
                    )
                    if (playerInitError == null && exo != null && !isEncryptedEntry) {
                        Spacer(Modifier.height(16.dp))
                        Button(onClick = {
                            playbackError = null
                            preparedSignature = null
                            runCatching {
                                exo.prepare()
                                exo.playWhenReady = true
                            }.onFailure { err ->
                                playbackError = err.localizedMessage ?: "Playback error"
                            }
                        }) {
                            Text(stringResource(R.string.player_retry))
                        }
                    } else if (isEncryptedEntry) {
                        Spacer(Modifier.height(16.dp))
                        Button(onClick = onBack) {
                            Text(stringResource(R.string.player_back))
                        }
                    }
                }
            }
            hasActiveVideo && exo != null -> {
                val targetResizeMode = resizeMode
                AndroidView(
                    factory = { viewCtx ->
                        PlayerView(viewCtx).apply {
                            player = exo
                            useController = !inPip && !touchLocked
                            this.resizeMode = targetResizeMode
                            setControllerVisibilityListener(
                                PlayerView.ControllerVisibilityListener { visibility ->
                                    controlsVisible = visibility == View.VISIBLE
                                },
                            )
                            playerViewRef = this
                        }
                    },
                    update = { view ->
                        if (view.player !== exo) view.player = exo
                        view.useController = !inPip && !touchLocked
                        view.resizeMode = targetResizeMode
                        playerViewRef = view
                    },
                    onRelease = { view ->
                        view.setControllerVisibilityListener(null as PlayerView.ControllerVisibilityListener?)
                        view.player = null
                        if (playerViewRef === view) playerViewRef = null
                    },
                    modifier = Modifier.fillMaxSize(),
                )
                if (!inPip && !touchLocked) {
                    var dragIsLeft by remember { mutableStateOf(true) }
                    var brightnessAccum by remember { mutableFloatStateOf(-1f) }
                    var volumeAccum by remember { mutableFloatStateOf(0f) }
                    var seekStartMs by remember { mutableLongStateOf(0L) }
                    var seekDeltaMs by remember { mutableLongStateOf(0L) }
                    var seekTargetMs by remember { mutableLongStateOf(0L) }

                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(top = 68.dp, bottom = 108.dp)
                            .pointerInput(exo, containerSize) {
                                detectTapGestures(
                                    onTap = {
                                        playerViewRef?.let { pv ->
                                            if (pv.isControllerFullyVisible) {
                                                pv.hideController()
                                            } else {
                                                pv.showController()
                                            }
                                        }
                                    },
                                    onDoubleTap = { tapOffset ->
                                        val w = containerSize.width.coerceAtLeast(1)
                                        val dur = exo.duration.takeIf { it > 0L } ?: Long.MAX_VALUE
                                        if (tapOffset.x < w * 0.42f) {
                                            exo.seekTo((exo.currentPosition - 10_000L).coerceAtLeast(0L))
                                            gestureHudState = VideoGestureHudState(
                                                icon = Icons.Filled.FastRewind,
                                                label = seekBackText,
                                            )
                                            gestureHudStamp++
                                        } else if (tapOffset.x > w * 0.58f) {
                                            exo.seekTo((exo.currentPosition + 10_000L).coerceAtMost(dur))
                                            gestureHudState = VideoGestureHudState(
                                                icon = Icons.Filled.FastForward,
                                                label = seekForwardText,
                                            )
                                            gestureHudStamp++
                                        } else {
                                            if (exo.isPlaying) exo.pause() else exo.play()
                                        }
                                    },
                                )
                            }
                            .pointerInput(exo, containerSize) {
                                detectHorizontalDragGestures(
                                    onDragStart = {
                                        seekStartMs = exo.currentPosition.coerceAtLeast(0L)
                                        seekDeltaMs = 0L
                                        seekTargetMs = seekStartMs
                                    },
                                    onDragEnd = {
                                        if (kotlin.math.abs(seekDeltaMs) >= 400L) {
                                            exo.seekTo(seekTargetMs)
                                        }
                                    },
                                    onHorizontalDrag = { _, dragAmount ->
                                        val w = containerSize.width.coerceAtLeast(200)
                                        val dur = exo.duration.takeIf { it > 0L } ?: Long.MAX_VALUE
                                        val spanMs = minOf(dur, 120_000L).coerceAtLeast(20_000L)
                                        seekDeltaMs += ((dragAmount / w.toFloat()) * spanMs).toLong()
                                        seekTargetMs = (seekStartMs + seekDeltaMs).coerceIn(0L, dur)
                                        val label = ctx.getString(
                                            R.string.player_video_seek_preview,
                                            formatVideoTimestamp(seekTargetMs),
                                        )
                                        gestureHudState = VideoGestureHudState(
                                            icon = if (seekDeltaMs >= 0L) {
                                                Icons.Filled.FastForward
                                            } else {
                                                Icons.Filled.FastRewind
                                            },
                                            label = label,
                                        )
                                        gestureHudStamp++
                                    },
                                )
                            }
                            .pointerInput(activity, audioManager, containerSize) {
                                detectVerticalDragGestures(
                                    onDragStart = { start ->
                                        val w = containerSize.width.coerceAtLeast(1)
                                        dragIsLeft = start.x < w * 0.5f
                                        if (dragIsLeft && activity != null) {
                                            val cur = activity.window.attributes.screenBrightness
                                            brightnessAccum = if (cur in 0f..1f) cur else 0.5f
                                        } else if (!dragIsLeft && audioManager != null) {
                                            val cur = audioManager.getStreamVolume(AudioManager.STREAM_MUSIC)
                                            val max = audioManager.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
                                                .coerceAtLeast(1)
                                            volumeAccum = cur.toFloat() / max.toFloat()
                                        }
                                    },
                                    onVerticalDrag = { _, dragAmount ->
                                        val h = containerSize.height.coerceAtLeast(200)
                                        val delta = -dragAmount / h.toFloat()
                                        if (dragIsLeft && activity != null) {
                                            val next = (brightnessAccum + delta).coerceIn(0.05f, 1f)
                                            brightnessAccum = next
                                            val lp = activity.window.attributes
                                            lp.screenBrightness = next
                                            activity.window.attributes = lp
                                            gestureHudState = VideoGestureHudState(
                                                icon = Icons.Filled.Brightness6,
                                                label = ctx.getString(
                                                    R.string.player_video_brightness,
                                                    (next * 100).toInt(),
                                                ),
                                                fraction = next,
                                            )
                                            gestureHudStamp++
                                        } else if (!dragIsLeft && audioManager != null) {
                                            val next = (volumeAccum + delta).coerceIn(0f, 1f)
                                            volumeAccum = next
                                            val max = audioManager.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
                                                .coerceAtLeast(1)
                                            val targetIdx = Math.round(next * max).coerceIn(0, max)
                                            audioManager.setStreamVolume(AudioManager.STREAM_MUSIC, targetIdx, 0)
                                            gestureHudState = VideoGestureHudState(
                                                icon = Icons.AutoMirrored.Filled.VolumeUp,
                                                label = ctx.getString(
                                                    R.string.player_video_volume,
                                                    (next * 100).toInt(),
                                                ),
                                                fraction = next,
                                            )
                                            gestureHudStamp++
                                        }
                                    },
                                )
                            },
                    )
                }
                if (touchLocked && !inPip) {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .pointerInput(Unit) {
                                detectTapGestures(onTap = {})
                            },
                    ) {
                        Surface(
                            color = Color.Black.copy(alpha = 0.7f),
                            shape = TgShapes.Pill,
                            modifier = Modifier
                                .align(Alignment.BottomCenter)
                                .navigationBarsPadding()
                                .padding(bottom = 28.dp)
                                .heightIn(min = 48.dp)
                                .clip(TgShapes.Pill)
                                .clickable { touchLocked = false },
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                Icon(
                                    Icons.Filled.Lock,
                                    contentDescription = null,
                                    tint = Color.White,
                                    modifier = Modifier.size(16.dp),
                                )
                                Text(
                                    text = stringResource(R.string.player_video_touch_locked_hint),
                                    color = Color.White,
                                    style = TgTypography.Caption,
                                    fontWeight = FontWeight.SemiBold,
                                )
                            }
                        }
                    }
                }
                if (isStreamingBuffering && !inPip) {
                    Surface(
                        color = Color.Black.copy(alpha = 0.65f),
                        shape = TgShapes.XLarge,
                        modifier = Modifier
                            .align(Alignment.TopCenter)
                            .statusBarsPadding()
                            .padding(top = 64.dp),
                    ) {
                        Text(
                            text = stringResource(R.string.player_video_streaming),
                            color = Color.White,
                            style = TgTypography.Caption,
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                        )
                    }
                }
                gestureHudState?.takeIf { !inPip }?.let { hud ->
                    VideoGestureHud(
                        state = hud,
                        modifier = Modifier.align(Alignment.Center),
                    )
                }
                if (showGestureHint && !inPip && !touchLocked) {
                    VideoGestureHintOverlay(
                        onDismiss = {
                            showGestureHint = false
                            playerPrefs.edit().putBoolean(PREF_GESTURE_HINT_SEEN, true).apply()
                        },
                        modifier = Modifier
                            .align(Alignment.Center)
                            .padding(horizontal = 24.dp),
                    )
                }
            }
            isPaused -> {
                Column(
                    modifier = Modifier.align(Alignment.Center).padding(24.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Icon(
                        Icons.Filled.Pause,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(48.dp),
                    )
                    Spacer(Modifier.height(12.dp))
                    Text(
                        text = stringResource(R.string.player_download_paused),
                        color = Color.White,
                        style = TgTypography.Display.bodyMedium,
                    )
                    Spacer(Modifier.height(16.dp))
                    Button(
                        onClick = { downloadItem?.let { vm.downloadManager.enqueue(it) } },
                        shape = TgShapes.Large,
                        modifier = Modifier.heightIn(min = 48.dp),
                    ) {
                        Text(stringResource(R.string.player_download_resume))
                    }
                }
            }
            isFailed -> {
                Column(
                    modifier = Modifier.align(Alignment.Center).padding(24.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Icon(
                        Icons.Filled.ErrorOutline,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.error,
                        modifier = Modifier.size(48.dp),
                    )
                    Spacer(Modifier.height(12.dp))
                    Text(
                        text = downloadItem?.errorMessage ?: stringResource(R.string.player_download_failed),
                        color = Color.White,
                        style = TgTypography.Display.bodyMedium,
                    )
                    Spacer(Modifier.height(16.dp))
                    Button(
                        onClick = { downloadItem?.let { vm.downloadManager.enqueue(it) } },
                        shape = TgShapes.Large,
                        modifier = Modifier.heightIn(min = 48.dp),
                    ) {
                        Text(stringResource(R.string.player_retry))
                    }
                }
            }
            isDownloading -> {
                Column(
                    modifier = Modifier.align(Alignment.Center).padding(32.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Icon(
                        Icons.Filled.Movie,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(48.dp),
                    )
                    CircularProgressIndicator(color = MaterialTheme.colorScheme.primary)
                    Text(
                        text = stringResource(R.string.player_downloading_pct, (downloadProgress * 100).toInt()),
                        style = TgTypography.Tabular,
                        color = Color.White,
                        fontWeight = FontWeight.Medium,
                    )
                    LinearProgressIndicator(
                        progress = { downloadProgress },
                        color = MaterialTheme.colorScheme.primary,
                        trackColor = Color.White.copy(alpha = 0.2f),
                        strokeCap = StrokeCap.Round,
                        modifier = Modifier
                            .fillMaxWidth(0.7f)
                            .height(6.dp)
                            .clip(TgShapes.Pill),
                    )
                }
            }
            else -> {
                CircularProgressIndicator(
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.align(Alignment.Center),
                )
            }
        }

        AnimatedVisibility(
            visible = !inPip && !touchLocked && controlsVisible,
            enter = fadeIn(),
            exit = fadeOut(),
            modifier = Modifier.align(Alignment.TopStart),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(
                        Brush.verticalGradient(
                            colors = listOf(Color.Black.copy(alpha = 0.65f), Color.Transparent),
                        ),
                    )
                    .statusBarsPadding()
                    .padding(horizontal = 8.dp, vertical = 8.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(
                    modifier = Modifier.weight(1f),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    IconButton(
                        onClick = onBack,
                        modifier = Modifier
                            .size(48.dp)
                            .clip(CircleShape)
                            .background(Color.Black.copy(alpha = 0.45f)),
                    ) {
                        Icon(
                            Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = stringResource(R.string.player_back),
                            tint = Color.White,
                        )
                    }
                    cachedEntry?.fileName?.let { title ->
                        Text(
                            text = title,
                            color = Color.White,
                            style = TgTypography.Display.titleSmall,
                            fontWeight = FontWeight.Medium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                    }
                }

                Row(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (hasActiveVideo && exo != null) {
                        val speedLabel = if (playbackSpeed == playbackSpeed.toInt().toFloat()) {
                            "${playbackSpeed.toInt()}×"
                        } else {
                            "${playbackSpeed}×"
                        }
                        Surface(
                            color = Color.Black.copy(alpha = 0.5f),
                            shape = TgShapes.Pill,
                            modifier = Modifier
                                .heightIn(min = 48.dp)
                                .clip(TgShapes.Pill)
                                .clickable {
                                    val speeds = floatArrayOf(0.5f, 0.75f, 1f, 1.25f, 1.5f, 2f)
                                    val idx = speeds.indexOfFirst { kotlin.math.abs(it - playbackSpeed) < 0.05f }
                                    val next = speeds[(idx + 1) % speeds.size]
                                    playbackSpeed = next
                                    exo.setPlaybackSpeed(next)
                                },
                        ) {
                            Box(
                                contentAlignment = Alignment.Center,
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                            ) {
                                Text(
                                    text = speedLabel,
                                    color = Color.White,
                                    style = TgTypography.Mono,
                                    fontWeight = FontWeight.SemiBold,
                                )
                            }
                        }
                        IconButton(
                            onClick = {
                                touchLocked = true
                                playerViewRef?.hideController()
                            },
                            modifier = Modifier
                                .size(48.dp)
                                .clip(CircleShape)
                                .background(Color.Black.copy(alpha = 0.45f)),
                        ) {
                            Icon(
                                Icons.Filled.LockOpen,
                                contentDescription = stringResource(R.string.player_video_touch_lock),
                                tint = Color.White,
                            )
                        }
                    }
                    if (pipSupported && hasActiveVideo && activity != null) {
                        IconButton(
                            onClick = { vm.pipController.enterPip(activity) },
                            modifier = Modifier
                                .size(48.dp)
                                .clip(CircleShape)
                                .background(Color.Black.copy(alpha = 0.45f)),
                        ) {
                            Icon(
                                Icons.Filled.PictureInPictureAlt,
                                contentDescription = stringResource(R.string.player_video_pip),
                                tint = Color.White,
                            )
                        }
                    }
                    IconButton(
                        onClick = { showToolsSheet = true },
                        modifier = Modifier
                            .size(48.dp)
                            .clip(CircleShape)
                            .background(Color.Black.copy(alpha = 0.45f)),
                    ) {
                        Icon(
                            Icons.Filled.MoreVert,
                            contentDescription = stringResource(R.string.player_video_more_tools),
                            tint = Color.White,
                        )
                    }
                }
            }
        }
    }

    if (showToolsSheet) {
        VideoToolsSheet(
            hasActiveVideo = hasActiveVideo && exo != null,
            canCaptureFrame = hasActiveVideo && exo != null && localPath != null,
            canDownloadFull = localPath == null && cachedEntry != null && !isDownloading && !isEncryptedEntry,
            hasExternalSubtitle = externalSubtitle != null,
            backgroundAudioEnabled = backgroundAudioEnabled,
            onPrevVideo = onPrevVideo,
            onNextVideo = onNextVideo,
            onOpenAudioTracks = {
                showToolsSheet = false
                showAudioTrackSheet = true
            },
            onOpenSubtitles = {
                showToolsSheet = false
                showSubtitleSheet = true
            },
            onCycleAspectRatio = {
                val nextMode = when (resizeMode) {
                    AspectRatioFrameLayout.RESIZE_MODE_FIT -> AspectRatioFrameLayout.RESIZE_MODE_ZOOM
                    AspectRatioFrameLayout.RESIZE_MODE_ZOOM -> AspectRatioFrameLayout.RESIZE_MODE_FILL
                    else -> AspectRatioFrameLayout.RESIZE_MODE_FIT
                }
                resizeMode = nextMode
                gestureHudState = VideoGestureHudState(
                    icon = Icons.Filled.AspectRatio,
                    label = when (nextMode) {
                        AspectRatioFrameLayout.RESIZE_MODE_ZOOM -> zoomText
                        AspectRatioFrameLayout.RESIZE_MODE_FILL -> fillText
                        else -> fitText
                    },
                )
                gestureHudStamp++
                showToolsSheet = false
            },
            onCaptureFrame = {
                val srcPath = localPath
                val player = exo
                if (srcPath != null && player != null) {
                    val posMs = player.currentPosition.coerceAtLeast(0L)
                    scope.launch {
                        val frame = withContext(Dispatchers.IO) {
                            val retriever = MediaMetadataRetriever()
                            try {
                                retriever.setDataSource(srcPath)
                                retriever.getFrameAtTime(
                                    posMs * 1000L,
                                    MediaMetadataRetriever.OPTION_CLOSEST_SYNC,
                                )
                            } catch (_: Throwable) {
                                null
                            } finally {
                                runCatching { retriever.release() }
                            }
                        }
                        val ok = if (frame != null) {
                            try {
                                vm.saveBitmapToPublicDownloads(
                                    frame,
                                    "frame_${messageId}_${posMs}.jpg",
                                )
                            } finally {
                                if (!frame.isRecycled) frame.recycle()
                            }
                        } else {
                            false
                        }
                        gestureHudState = VideoGestureHudState(
                            icon = Icons.Filled.PhotoCamera,
                            label = ctx.getString(
                                if (ok) R.string.player_video_frame_saved else R.string.player_save_failed,
                            ),
                        )
                        gestureHudStamp++
                    }
                }
                showToolsSheet = false
            },
            onDownloadFull = {
                cachedEntry?.let { vm.ensureDownloaded(it) }
                showToolsSheet = false
            },
            onToggleBackgroundAudio = { enabled ->
                backgroundAudioEnabled = enabled
                playerPrefs.edit().putBoolean(PREF_BG_AUDIO, enabled).apply()
            },
            onDismiss = { showToolsSheet = false },
        )
    }

    if (showAudioTrackSheet && exo != null) {
        val audioGroups = exo.currentTracks.groups.filter { it.type == C.TRACK_TYPE_AUDIO }
        ModalBottomSheet(
            onDismissRequest = { showAudioTrackSheet = false },
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
            shape = TgShapes.BottomSheet,
            containerColor = MaterialTheme.colorScheme.surfaceContainer,
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .navigationBarsPadding()
                    .padding(horizontal = 20.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    text = stringResource(R.string.player_video_audio_tracks),
                    style = TgTypography.Display.titleLarge,
                    color = MaterialTheme.colorScheme.onSurface,
                    fontWeight = FontWeight.Bold,
                )
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                audioGroups.forEachIndexed { gIdx, group ->
                    for (tIdx in 0 until group.length) {
                        val fmt = group.getTrackFormat(tIdx)
                        val trackName = listOfNotNull(
                            fmt.label?.takeIf { it.isNotBlank() },
                            fmt.language?.takeIf { it.isNotBlank() },
                            fmt.channelCount.takeIf { it > 0 }?.let { "${it}ch" },
                        ).joinToString(" · ").ifBlank { "Audio ${gIdx + 1}.${tIdx + 1}" }
                        val selected = group.isTrackSelected(tIdx)
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 48.dp)
                                .clip(TgShapes.Large)
                                .clickable {
                                    exo.trackSelectionParameters = exo.trackSelectionParameters
                                        .buildUpon()
                                        .setTrackTypeDisabled(C.TRACK_TYPE_AUDIO, false)
                                        .setOverrideForType(TrackSelectionOverride(group.mediaTrackGroup, tIdx))
                                        .build()
                                    showAudioTrackSheet = false
                                }
                                .padding(horizontal = 12.dp, vertical = 12.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(trackName, color = MaterialTheme.colorScheme.onSurface)
                            if (selected) {
                                Icon(
                                    Icons.Filled.Check,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.primary,
                                )
                            }
                        }
                    }
                }
                Spacer(Modifier.height(12.dp))
            }
        }
    }

    if (showSubtitleSheet && exo != null) {
        val textGroups = exo.currentTracks.groups.filter { it.type == C.TRACK_TYPE_TEXT }
        val textDisabled = exo.trackSelectionParameters.disabledTrackTypes.contains(C.TRACK_TYPE_TEXT)
        ModalBottomSheet(
            onDismissRequest = { showSubtitleSheet = false },
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
            shape = TgShapes.BottomSheet,
            containerColor = MaterialTheme.colorScheme.surfaceContainer,
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .navigationBarsPadding()
                    .padding(horizontal = 20.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    text = stringResource(R.string.player_video_subtitles),
                    style = TgTypography.Display.titleLarge,
                    color = MaterialTheme.colorScheme.onSurface,
                    fontWeight = FontWeight.Bold,
                )
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 48.dp)
                        .clip(TgShapes.Large)
                        .clickable {
                            exo.trackSelectionParameters = exo.trackSelectionParameters
                                .buildUpon()
                                .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, true)
                                .build()
                            showSubtitleSheet = false
                        }
                        .padding(horizontal = 12.dp, vertical = 12.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = stringResource(R.string.player_video_subtitles_off),
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    if (textDisabled) {
                        Icon(
                            Icons.Filled.Check,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                        )
                    }
                }
                textGroups.forEachIndexed { gIdx, group ->
                    for (tIdx in 0 until group.length) {
                        val fmt = group.getTrackFormat(tIdx)
                        val trackName = listOfNotNull(
                            fmt.label?.takeIf { it.isNotBlank() },
                            fmt.language?.takeIf { it.isNotBlank() },
                        ).joinToString(" · ").ifBlank { "Track ${gIdx + 1}.${tIdx + 1}" }
                        val selected = !textDisabled && group.isTrackSelected(tIdx)
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 48.dp)
                                .clip(TgShapes.Large)
                                .clickable {
                                    exo.trackSelectionParameters = exo.trackSelectionParameters
                                        .buildUpon()
                                        .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, false)
                                        .setOverrideForType(TrackSelectionOverride(group.mediaTrackGroup, tIdx))
                                        .build()
                                    showSubtitleSheet = false
                                }
                                .padding(horizontal = 12.dp, vertical = 12.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(trackName, color = MaterialTheme.colorScheme.onSurface)
                            if (selected) {
                                Icon(
                                    Icons.Filled.Check,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.primary,
                                )
                            }
                        }
                    }
                }
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                Button(
                    shape = TgShapes.Large,
                    onClick = {
                        showSubtitleSheet = false
                        subPicker.launch(arrayOf("*/*"))
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 48.dp),
                ) {
                    Text(stringResource(R.string.player_video_subtitles_load))
                }
                Spacer(Modifier.height(12.dp))
            }
        }
    }
}

private const val PLAYER_PREFS_NAME = "tgdrive_player_prefs"
private const val PREF_BG_AUDIO = "video_bg_audio"
private const val PREF_GESTURE_HINT_SEEN = "video_gesture_hint_seen"

private data class VideoGestureHudState(
    val icon: ImageVector,
    val label: String,
    val fraction: Float? = null,
)

private fun formatVideoTimestamp(ms: Long): String {
    val totalSec = (ms / 1000L).coerceAtLeast(0L)
    val hrs = totalSec / 3600L
    val mins = (totalSec % 3600L) / 60L
    val secs = totalSec % 60L
    return if (hrs > 0L) {
        String.format(Locale.US, "%d:%02d:%02d", hrs, mins, secs)
    } else {
        String.format(Locale.US, "%02d:%02d", mins, secs)
    }
}

@Composable
private fun VideoGestureHud(
    state: VideoGestureHudState,
    modifier: Modifier = Modifier,
) {
    Surface(
        color = Color.Black.copy(alpha = 0.78f),
        shape = TgShapes.XLarge,
        modifier = modifier,
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier.padding(horizontal = 20.dp, vertical = 14.dp),
        ) {
            Icon(
                imageVector = state.icon,
                contentDescription = null,
                tint = Color.White,
                modifier = Modifier.size(26.dp),
            )
            Text(
                text = state.label,
                color = Color.White,
                style = TgTypography.Display.titleSmall,
                fontWeight = FontWeight.SemiBold,
            )
            state.fraction?.let { frac ->
                LinearProgressIndicator(
                    progress = { frac.coerceIn(0f, 1f) },
                    color = MaterialTheme.colorScheme.primary,
                    trackColor = Color.White.copy(alpha = 0.25f),
                    strokeCap = StrokeCap.Round,
                    modifier = Modifier
                        .width(120.dp)
                        .height(5.dp)
                        .clip(TgShapes.Pill),
                )
            }
        }
    }
}

@Composable
private fun VideoGestureHintOverlay(
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Surface(
        color = Color.Black.copy(alpha = 0.85f),
        shape = TgShapes.XLarge,
        modifier = modifier,
    ) {
        Column(
            modifier = Modifier.padding(20.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                text = stringResource(R.string.player_video_gesture_hint_title),
                color = Color.White,
                style = TgTypography.Display.titleMedium,
                fontWeight = FontWeight.Bold,
            )
            Text(
                text = stringResource(R.string.player_video_gesture_hint_body),
                color = Color.White.copy(alpha = 0.82f),
                style = TgTypography.Display.bodySmall,
            )
            TextButton(
                onClick = onDismiss,
                modifier = Modifier.heightIn(min = 48.dp),
            ) {
                Text(stringResource(R.string.player_video_gesture_hint_got_it))
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun VideoToolsSheet(
    hasActiveVideo: Boolean,
    canCaptureFrame: Boolean,
    canDownloadFull: Boolean,
    hasExternalSubtitle: Boolean,
    backgroundAudioEnabled: Boolean,
    onPrevVideo: (() -> Unit)?,
    onNextVideo: (() -> Unit)?,
    onOpenAudioTracks: () -> Unit,
    onOpenSubtitles: () -> Unit,
    onCycleAspectRatio: () -> Unit,
    onCaptureFrame: () -> Unit,
    onDownloadFull: () -> Unit,
    onToggleBackgroundAudio: (Boolean) -> Unit,
    onDismiss: () -> Unit,
) {
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        shape = TgShapes.BottomSheet,
        containerColor = MaterialTheme.colorScheme.surfaceContainer,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .navigationBarsPadding()
                .padding(horizontal = 20.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Text(
                text = stringResource(R.string.player_video_tools_title),
                style = TgTypography.Display.titleLarge,
                color = MaterialTheme.colorScheme.onSurface,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.padding(bottom = 8.dp),
            )
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            if (onPrevVideo != null) {
                VideoToolSheetRow(
                    icon = Icons.Filled.SkipPrevious,
                    label = stringResource(R.string.player_video_prev),
                    onClick = {
                        onDismiss()
                        onPrevVideo()
                    },
                )
            }
            if (onNextVideo != null) {
                VideoToolSheetRow(
                    icon = Icons.Filled.SkipNext,
                    label = stringResource(R.string.player_video_next),
                    onClick = {
                        onDismiss()
                        onNextVideo()
                    },
                )
            }
            if (hasActiveVideo) {
                VideoToolSheetRow(
                    icon = Icons.Filled.Audiotrack,
                    label = stringResource(R.string.player_video_audio_tracks),
                    onClick = onOpenAudioTracks,
                )
                VideoToolSheetRow(
                    icon = Icons.Filled.ClosedCaption,
                    label = stringResource(R.string.player_video_subtitles),
                    highlighted = hasExternalSubtitle,
                    onClick = onOpenSubtitles,
                )
                VideoToolSheetRow(
                    icon = Icons.Filled.AspectRatio,
                    label = stringResource(R.string.player_video_resize),
                    onClick = onCycleAspectRatio,
                )
                if (canCaptureFrame) {
                    VideoToolSheetRow(
                        icon = Icons.Filled.PhotoCamera,
                        label = stringResource(R.string.player_video_capture_frame),
                        onClick = onCaptureFrame,
                    )
                }
            }
            if (canDownloadFull) {
                VideoToolSheetRow(
                    icon = Icons.Filled.Download,
                    label = stringResource(R.string.player_video_download_full),
                    onClick = onDownloadFull,
                )
            }
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 52.dp)
                    .clip(TgShapes.Large)
                    .toggleable(
                        value = backgroundAudioEnabled,
                        role = Role.Switch,
                        onValueChange = onToggleBackgroundAudio,
                    )
                    .padding(horizontal = 12.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Icon(
                    Icons.Filled.Headphones,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                )
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = stringResource(R.string.player_video_bg_audio),
                        style = TgTypography.Display.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    Text(
                        text = stringResource(R.string.player_video_bg_audio_desc),
                        style = TgTypography.Caption,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Switch(
                    checked = backgroundAudioEnabled,
                    onCheckedChange = null,
                )
            }
            Spacer(Modifier.height(12.dp))
        }
    }
}

@Composable
private fun VideoToolSheetRow(
    icon: ImageVector,
    label: String,
    highlighted: Boolean = false,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .clip(TgShapes.Large)
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = if (highlighted) {
                MaterialTheme.colorScheme.primary
            } else {
                MaterialTheme.colorScheme.onSurfaceVariant
            },
        )
        Text(
            text = label,
            style = TgTypography.Display.bodyMedium,
            color = MaterialTheme.colorScheme.onSurface,
        )
    }
}

private fun copyExternalSubtitle(
    context: Context,
    uri: Uri,
    chatId: Long,
    messageId: Long,
): Triple<File, String, String>? {
    return try {
        var displayName: String? = null
        context.contentResolver.query(
            uri,
            arrayOf(OpenableColumns.DISPLAY_NAME),
            null,
            null,
            null,
        )?.use { c ->
            if (c.moveToFirst()) {
                val idx = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                if (idx >= 0) displayName = c.getString(idx)
            }
        }
        val cleanName = (displayName ?: uri.lastPathSegment?.substringAfterLast('/') ?: "subtitle.srt")
            .replace('/', '_')
            .replace('\\', '_')
        val ext = cleanName.substringAfterLast('.', "srt").lowercase()
        val mime = when (ext) {
            "vtt" -> MimeTypes.TEXT_VTT
            "ass", "ssa" -> MimeTypes.TEXT_SSA
            "ttml", "dfxp" -> MimeTypes.APPLICATION_TTML
            else -> MimeTypes.APPLICATION_SUBRIP
        }
        val subsDir = File(context.cacheDir, "subs").apply { mkdirs() }
        val outFile = File(subsDir, "sub_${chatId}_${messageId}_$cleanName")
        context.contentResolver.openInputStream(uri)?.use { input ->
            outFile.outputStream().use { out -> input.copyTo(out) }
        } ?: return null
        Triple(outFile, mime, cleanName)
    } catch (t: Throwable) {
        Log.w("VideoPlayer: failed loading subtitle URI", t)
        null
    }
}
