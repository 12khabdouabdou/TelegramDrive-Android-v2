package com.tgdrive.feature.player

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.QueueMusic
import androidx.compose.material.icons.filled.Bedtime
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Forward10
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Repeat
import androidx.compose.material.icons.filled.Replay10
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.SkipPrevious
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.tgdrive.core.audio.AudioPlayerController
import com.tgdrive.core.audio.AudioQueueLogic
import com.tgdrive.designsystem.components.AuroraIconTile
import com.tgdrive.designsystem.components.GlassPanel
import com.tgdrive.designsystem.components.MidnightSheetHeader
import com.tgdrive.designsystem.components.MidnightStatusPill
import com.tgdrive.designsystem.components.TgGlass
import com.tgdrive.designsystem.components.TintedGlassPanel
import com.tgdrive.designsystem.editorial.EditorialPillChip
import com.tgdrive.designsystem.theme.LocalDarkTheme
import com.tgdrive.designsystem.theme.TgShapes
import com.tgdrive.designsystem.theme.TgTypography
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import javax.inject.Inject

/**
 * ViewModel exposing the singleton [AudioPlayerController] to Compose.
 * Does NOT release playback on composition leave so listening persists across screens.
 */
@HiltViewModel
class AudioPlayerViewModel @Inject constructor(
    val controller: AudioPlayerController,
) : ViewModel()

/**
 * Persistent wrapper placing [MiniAudioPlayerBar] below [content] when [showMiniPlayer] is enabled.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun AudioPlayerScaffold(
    showMiniPlayer: Boolean = true,
    content: @Composable () -> Unit,
    vm: AudioPlayerViewModel = hiltViewModel(),
) {
    val state by vm.controller.state.collectAsStateWithLifecycle()
    val isVisible = showMiniPlayer && state.path != null

    Column(modifier = Modifier.fillMaxSize()) {
        Box(
            modifier = Modifier
                .weight(1f)
                .then(
                    if (isVisible) {
                        Modifier.consumeWindowInsets(
                            WindowInsets.navigationBars.only(WindowInsetsSides.Bottom),
                        )
                    } else {
                        Modifier
                    },
                ),
        ) {
            content()
        }

        if (showMiniPlayer) {
            MiniAudioPlayerBar(includeNavBarPadding = true, vm = vm)
        }
    }
}

@Stable
private class AudioPlaybackClock {
    var positionMs by mutableIntStateOf(0)
    var durationMs by mutableIntStateOf(1)
    var isSeeking by mutableStateOf(false)
    var seekFraction by mutableFloatStateOf(0f)
}

@Composable
private fun AudioMiniTimeReadout(clock: AudioPlaybackClock) {
    val displayedPosMs = if (clock.isSeeking) (clock.seekFraction * clock.durationMs).toInt() else clock.positionMs
    Text(
        text = "${formatAudioMs(displayedPosMs)} / ${formatAudioMs(clock.durationMs)}",
        style = TgTypography.Mono,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        maxLines = 1,
    )
}

@Composable
private fun AudioMiniSeekSlider(
    clock: AudioPlaybackClock,
    controller: AudioPlayerController,
) {
    val seekDesc = stringResource(R.string.player_audio_seek)
    val displayedPosMs = if (clock.isSeeking) (clock.seekFraction * clock.durationMs).toInt() else clock.positionMs
    val seekStateDesc = "${formatAudioMs(displayedPosMs)} / ${formatAudioMs(clock.durationMs)}"
    Slider(
        value = clock.seekFraction.coerceIn(0f, 1f),
        onValueChange = {
            clock.isSeeking = true
            clock.seekFraction = it
        },
        onValueChangeFinished = {
            controller.seekTo((clock.seekFraction * clock.durationMs).toInt())
            clock.isSeeking = false
        },
        colors = SliderDefaults.colors(
            thumbColor = MaterialTheme.colorScheme.primary,
            activeTrackColor = MaterialTheme.colorScheme.primary,
            inactiveTrackColor = MaterialTheme.colorScheme.surfaceContainerHighest,
        ),
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .padding(horizontal = 12.dp, vertical = 0.dp)
            .semantics {
                contentDescription = seekDesc
                stateDescription = seekStateDesc
            },
    )
}

@Composable
private fun AudioExpandedSeekCard(
    clock: AudioPlaybackClock,
    controller: AudioPlayerController,
    primary: Color,
) {
    val seekDesc = stringResource(R.string.player_audio_seek)
    val curMs = if (clock.isSeeking) (clock.seekFraction * clock.durationMs).toInt() else clock.positionMs
    val seekStateDesc = "${formatAudioMs(curMs)} / ${formatAudioMs(clock.durationMs)}"
    GlassPanel {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 10.dp),
        ) {
            Slider(
                value = clock.seekFraction.coerceIn(0f, 1f),
                onValueChange = {
                    clock.isSeeking = true
                    clock.seekFraction = it
                },
                onValueChangeFinished = {
                    val target = (clock.seekFraction * clock.durationMs).toInt().coerceIn(0, clock.durationMs)
                    controller.seekTo(target)
                    clock.positionMs = target
                    clock.isSeeking = false
                },
                colors = SliderDefaults.colors(
                    thumbColor = primary,
                    activeTrackColor = primary,
                    inactiveTrackColor = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f),
                ),
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 48.dp)
                    .semantics {
                        contentDescription = seekDesc
                        stateDescription = seekStateDesc
                    },
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    text = formatAudioMs(curMs),
                    style = TgTypography.Mono.copy(fontFeatureSettings = "tnum"),
                    color = MaterialTheme.colorScheme.onSurface,
                    fontWeight = FontWeight.SemiBold,
                )
                Text(
                    text = formatAudioMs(clock.durationMs),
                    style = TgTypography.Mono.copy(fontFeatureSettings = "tnum"),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

/**
 * Reusable docked mini audio bar with speed chip, transport controls, seek scrubber,
 * and sleep-timer/queue sheet. Can be docked above a bottom navigation bar with
 * [includeNavBarPadding] set to false to avoid double insets.
 */
@OptIn(ExperimentalLayoutApi::class, ExperimentalMaterial3Api::class)
@Composable
fun MiniAudioPlayerBar(
    includeNavBarPadding: Boolean = true,
    vm: AudioPlayerViewModel = hiltViewModel(),
) {
    val controller = vm.controller
    val state by controller.state.collectAsStateWithLifecycle()
    val clock = remember { AudioPlaybackClock() }
    var showQueueSheet by remember { mutableStateOf(false) }
    var showExpandedSheet by remember { mutableStateOf(false) }

    fun seekBy(deltaMs: Int) {
        val maxDur = controller.duration().coerceAtLeast(1)
        val target = (controller.currentPosition() + deltaMs).coerceIn(0, maxDur)
        controller.seekTo(target)
        clock.durationMs = maxDur
        clock.positionMs = target
        clock.seekFraction = (target.toFloat() / maxDur.toFloat()).coerceIn(0f, 1f)
    }

    LaunchedEffect(state.path, state.isPlaying) {
        if (state.path == null) return@LaunchedEffect
        val initPos = controller.currentPosition().coerceAtLeast(0)
        val initDur = controller.duration().coerceAtLeast(1)
        clock.positionMs = initPos
        clock.durationMs = initDur
        if (!clock.isSeeking) {
            clock.seekFraction = (initPos.toFloat() / initDur.toFloat()).coerceIn(0f, 1f)
        }
        if (!state.isPlaying) {
            if (initDur <= 1) {
                var attempts = 0
                while (isActive && attempts < 12) {
                    delay(250L)
                    attempts++
                    val dur = controller.duration().coerceAtLeast(1)
                    if (dur > 1) {
                        val pos = controller.currentPosition().coerceAtLeast(0)
                        clock.positionMs = pos
                        clock.durationMs = dur
                        if (!clock.isSeeking) {
                            clock.seekFraction = (pos.toFloat() / dur.toFloat()).coerceIn(0f, 1f)
                        }
                        break
                    }
                }
            }
            return@LaunchedEffect
        }
        while (isActive) {
            delay(250L)
            val pos = controller.currentPosition().coerceAtLeast(0)
            val dur = controller.duration().coerceAtLeast(1)
            clock.positionMs = pos
            clock.durationMs = dur
            if (!clock.isSeeking) {
                clock.seekFraction = (pos.toFloat() / dur.toFloat()).coerceIn(0f, 1f)
            }
        }
    }

    val isVisible = state.path != null
    val hasQueue = state.queue.size > 1
    val barModifier = Modifier
        .fillMaxWidth()
        .then(if (includeNavBarPadding) Modifier.navigationBarsPadding() else Modifier)
        .padding(horizontal = 14.dp, vertical = 4.dp)

    AnimatedVisibility(
        visible = isVisible,
        enter = slideInVertically { it },
        exit = slideOutVertically { it },
    ) {
        androidx.compose.material3.Surface(
            modifier = barModifier,
            shape = TgShapes.XLarge,
            color = com.tgdrive.designsystem.components.TgGlass.elevatedSurfaceColor,
            border = androidx.compose.foundation.BorderStroke(
                1.dp,
                com.tgdrive.designsystem.components.TgGlass.borderBrush,
            ),
            shadowElevation = 8.dp,
        ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 10.dp, top = 4.dp, end = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                val expandDesc = stringResource(R.string.player_audio_expand)
                Row(
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 48.dp)
                        .clip(TgShapes.Large)
                        .semantics {
                            role = Role.Button
                            contentDescription = expandDesc
                        }
                        .clickable { showExpandedSheet = true }
                        .padding(vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    AuroraIconTile(
                        icon = Icons.Filled.MusicNote,
                        tint = MaterialTheme.colorScheme.primary,
                        size = 40.dp,
                        iconSize = 20.dp,
                        shape = TgShapes.Large,
                    )
                    Column(
                        modifier = Modifier
                            .weight(1f)
                            .padding(horizontal = 10.dp),
                    ) {
                        Text(
                            text = state.title ?: "",
                            style = TgTypography.Display.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurface,
                            fontWeight = FontWeight.Medium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            val subtitle = if (hasQueue) {
                                "${state.currentIndex + 1} / ${state.queue.size}"
                            } else {
                                stringResource(R.string.player_audio_now_playing)
                            }
                            Text(
                                text = subtitle,
                                style = TgTypography.Caption,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                            )
                            AudioMiniTimeReadout(clock = clock)
                        }
                    }
                    Icon(
                        Icons.Filled.KeyboardArrowUp,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(18.dp),
                    )
                }

                if (!hasQueue) {
                    AudioSpeedChip(
                        speed = state.playbackSpeed,
                        onClick = { controller.cyclePlaybackSpeed() },
                    )
                    IconButton(
                        onClick = { controller.togglePlayPause() },
                        modifier = Modifier.sizeIn(minWidth = 48.dp, minHeight = 48.dp),
                    ) {
                        Icon(
                            imageVector = if (state.isPlaying) Icons.Filled.Pause else Icons.Filled.PlayArrow,
                            contentDescription = stringResource(
                                if (state.isPlaying) R.string.player_audio_pause else R.string.player_audio_play,
                            ),
                            tint = MaterialTheme.colorScheme.primary,
                        )
                    }
                }

                val sleepBadge = AudioQueueLogic.formatSleepTimerLabel(
                    state.sleepTimerRemainingMs,
                    state.sleepTimerEndOfTrack,
                )
                IconButton(
                    onClick = { showQueueSheet = true },
                    modifier = Modifier.sizeIn(minWidth = 48.dp, minHeight = 48.dp),
                ) {
                    Icon(
                        imageVector = if (sleepBadge != null) {
                            Icons.Filled.Bedtime
                        } else {
                            Icons.AutoMirrored.Filled.QueueMusic
                        },
                        contentDescription = stringResource(R.string.player_audio_queue_title),
                        tint = if (sleepBadge != null) {
                            MaterialTheme.colorScheme.primary
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        },
                        modifier = Modifier.size(20.dp),
                    )
                }

                IconButton(
                    onClick = { controller.release() },
                    modifier = Modifier.sizeIn(minWidth = 48.dp, minHeight = 48.dp),
                ) {
                    Icon(
                        Icons.Filled.Close,
                        contentDescription = stringResource(R.string.player_audio_stop),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(20.dp),
                    )
                }
            }
            if (hasQueue) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 8.dp),
                    horizontalArrangement = Arrangement.SpaceEvenly,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    AudioSpeedChip(
                        speed = state.playbackSpeed,
                        onClick = { controller.cyclePlaybackSpeed() },
                    )
                    IconButton(
                        onClick = { controller.toggleRepeatAll() },
                        modifier = Modifier.sizeIn(minWidth = 48.dp, minHeight = 48.dp),
                    ) {
                        Icon(
                            Icons.Filled.Repeat,
                            contentDescription = stringResource(R.string.player_audio_repeat),
                            tint = if (state.repeatAll) {
                                MaterialTheme.colorScheme.primary
                            } else {
                                MaterialTheme.colorScheme.onSurfaceVariant
                            },
                            modifier = Modifier.size(20.dp),
                        )
                    }
                    IconButton(
                        onClick = { controller.playPrevious() },
                        modifier = Modifier.sizeIn(minWidth = 48.dp, minHeight = 48.dp),
                    ) {
                        Icon(
                            Icons.Filled.SkipPrevious,
                            contentDescription = stringResource(R.string.player_audio_prev),
                            tint = MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier.size(22.dp),
                        )
                    }
                    IconButton(
                        onClick = { controller.togglePlayPause() },
                        modifier = Modifier.sizeIn(minWidth = 48.dp, minHeight = 48.dp),
                    ) {
                        Icon(
                            imageVector = if (state.isPlaying) Icons.Filled.Pause else Icons.Filled.PlayArrow,
                            contentDescription = stringResource(
                                if (state.isPlaying) R.string.player_audio_pause else R.string.player_audio_play,
                            ),
                            tint = MaterialTheme.colorScheme.primary,
                        )
                    }
                    IconButton(
                        onClick = { controller.playNext() },
                        modifier = Modifier.sizeIn(minWidth = 48.dp, minHeight = 48.dp),
                    ) {
                        Icon(
                            Icons.Filled.SkipNext,
                            contentDescription = stringResource(R.string.player_audio_next),
                            tint = MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier.size(22.dp),
                        )
                    }
                }
            }
            AudioMiniSeekSlider(clock = clock, controller = controller)
        }
        }
    }

    if (showExpandedSheet && isVisible) {
        val isDark = LocalDarkTheme.current
        val primary = MaterialTheme.colorScheme.primary
        val secondary = MaterialTheme.colorScheme.secondary
        val activeSleepLabel = AudioQueueLogic.formatSleepTimerLabel(
            state.sleepTimerRemainingMs,
            state.sleepTimerEndOfTrack,
        )
        ModalBottomSheet(
            onDismissRequest = { showExpandedSheet = false },
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
            shape = TgShapes.BottomSheet,
            containerColor = TgGlass.sheetContainerColor,
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .navigationBarsPadding()
                    .padding(horizontal = 24.dp, vertical = 10.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                MidnightSheetHeader(
                    title = stringResource(R.string.player_audio_now_playing),
                    subtitle = if (hasQueue) "${state.currentIndex + 1} / ${state.queue.size}" else null,
                    icon = Icons.Filled.MusicNote,
                    trailing = {
                        if (activeSleepLabel != null) {
                            MidnightStatusPill(
                                text = activeSleepLabel,
                                tint = primary,
                                icon = Icons.Filled.Bedtime,
                            )
                        }
                        IconButton(
                            onClick = { showExpandedSheet = false },
                            modifier = Modifier.sizeIn(minWidth = 48.dp, minHeight = 48.dp),
                        ) {
                            Icon(
                                Icons.Filled.KeyboardArrowDown,
                                contentDescription = stringResource(R.string.player_audio_collapse),
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    },
                )

                // Luminous Midnight Glass Artwork Stage
                Box(
                    modifier = Modifier.size(168.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Canvas(modifier = Modifier.fillMaxSize()) {
                        drawCircle(
                            brush = Brush.radialGradient(
                                colors = listOf(
                                    primary.copy(alpha = if (isDark) 0.34f else 0.22f),
                                    secondary.copy(alpha = if (isDark) 0.18f else 0.12f),
                                    Color.Transparent,
                                ),
                                center = center,
                                radius = size.minDimension * 0.52f,
                            ),
                            radius = size.minDimension * 0.52f,
                            center = center,
                        )
                    }
                    Box(
                        modifier = Modifier
                            .size(132.dp)
                            .shadow(
                                elevation = 18.dp,
                                shape = TgShapes.XXLarge,
                                ambientColor = primary.copy(alpha = 0.35f),
                                spotColor = secondary.copy(alpha = 0.35f),
                            )
                            .clip(TgShapes.XXLarge)
                            .background(
                                Brush.linearGradient(
                                    colors = listOf(
                                        TgGlass.elevatedSurfaceColor,
                                        primary.copy(alpha = if (isDark) 0.22f else 0.14f),
                                    ),
                                ),
                            )
                            .border(
                                width = 1.5.dp,
                                brush = Brush.linearGradient(
                                    listOf(primary.copy(alpha = 0.78f), secondary.copy(alpha = 0.65f)),
                                ),
                                shape = TgShapes.XXLarge,
                            ),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            Icons.Filled.MusicNote,
                            contentDescription = null,
                            tint = primary,
                            modifier = Modifier.size(58.dp),
                        )
                    }
                }

                Text(
                    text = state.title ?: "",
                    style = TgTypography.Display.titleLarge,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSurface,
                    textAlign = TextAlign.Center,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )

                AudioExpandedSeekCard(
                    clock = clock,
                    controller = controller,
                    primary = primary,
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceEvenly,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (hasQueue) {
                        IconButton(
                            onClick = { controller.playPrevious() },
                            modifier = Modifier.sizeIn(minWidth = 48.dp, minHeight = 48.dp),
                        ) {
                            Icon(
                                Icons.Filled.SkipPrevious,
                                contentDescription = stringResource(R.string.player_audio_prev),
                                tint = MaterialTheme.colorScheme.onSurface,
                                modifier = Modifier.size(26.dp),
                            )
                        }
                    }
                    IconButton(
                        onClick = { seekBy(-10_000) },
                        modifier = Modifier.sizeIn(minWidth = 48.dp, minHeight = 48.dp),
                    ) {
                        Icon(
                            Icons.Filled.Replay10,
                            contentDescription = stringResource(R.string.player_audio_seek_back_10),
                            tint = MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier.size(26.dp),
                        )
                    }
                    Box(
                        modifier = Modifier
                            .size(64.dp)
                            .shadow(
                                elevation = 14.dp,
                                shape = CircleShape,
                                ambientColor = primary.copy(alpha = 0.45f),
                                spotColor = secondary.copy(alpha = 0.45f),
                            )
                            .clip(CircleShape)
                            .background(TgGlass.primaryGradientBrush)
                            .border(1.dp, Color.White.copy(alpha = 0.24f), CircleShape)
                            .clickable(role = Role.Button) { controller.togglePlayPause() },
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            imageVector = if (state.isPlaying) Icons.Filled.Pause else Icons.Filled.PlayArrow,
                            contentDescription = stringResource(
                                if (state.isPlaying) R.string.player_audio_pause else R.string.player_audio_play,
                            ),
                            tint = MaterialTheme.colorScheme.onPrimary,
                            modifier = Modifier.size(32.dp),
                        )
                    }
                    IconButton(
                        onClick = { seekBy(10_000) },
                        modifier = Modifier.sizeIn(minWidth = 48.dp, minHeight = 48.dp),
                    ) {
                        Icon(
                            Icons.Filled.Forward10,
                            contentDescription = stringResource(R.string.player_audio_seek_forward_10),
                            tint = MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier.size(26.dp),
                        )
                    }
                    if (hasQueue) {
                        IconButton(
                            onClick = { controller.playNext() },
                            modifier = Modifier.sizeIn(minWidth = 48.dp, minHeight = 48.dp),
                        ) {
                            Icon(
                                Icons.Filled.SkipNext,
                                contentDescription = stringResource(R.string.player_audio_next),
                                tint = MaterialTheme.colorScheme.onSurface,
                                modifier = Modifier.size(26.dp),
                            )
                        }
                    }
                }

                Surface(
                    shape = TgShapes.Pill,
                    color = TgGlass.surfaceColor,
                    border = BorderStroke(1.dp, TgGlass.borderBrush),
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp),
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        AudioSpeedChip(
                            speed = state.playbackSpeed,
                            onClick = { controller.cyclePlaybackSpeed() },
                        )
                        if (hasQueue) {
                            IconButton(
                                onClick = { controller.toggleRepeatAll() },
                                modifier = Modifier.sizeIn(minWidth = 48.dp, minHeight = 48.dp),
                            ) {
                                Icon(
                                    Icons.Filled.Repeat,
                                    contentDescription = stringResource(R.string.player_audio_repeat),
                                    tint = if (state.repeatAll) {
                                        primary
                                    } else {
                                        MaterialTheme.colorScheme.onSurfaceVariant
                                    },
                                )
                            }
                        }
                        IconButton(
                            modifier = Modifier.sizeIn(minWidth = 48.dp, minHeight = 48.dp),
                            onClick = {
                                showExpandedSheet = false
                                showQueueSheet = true
                            },
                        ) {
                            Icon(
                                imageVector = if (activeSleepLabel != null) {
                                    Icons.Filled.Bedtime
                                } else {
                                    Icons.AutoMirrored.Filled.QueueMusic
                                },
                                contentDescription = stringResource(R.string.player_audio_queue_title),
                                tint = if (activeSleepLabel != null) {
                                    primary
                                } else {
                                    MaterialTheme.colorScheme.onSurfaceVariant
                                },
                            )
                        }
                    }
                }
            }
        }
    }

    if (showQueueSheet && isVisible) {
        ModalBottomSheet(
            onDismissRequest = { showQueueSheet = false },
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
            shape = TgShapes.BottomSheet,
            containerColor = TgGlass.sheetContainerColor,
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .navigationBarsPadding()
                    .padding(horizontal = 20.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                val activeSleepLabel = AudioQueueLogic.formatSleepTimerLabel(
                    state.sleepTimerRemainingMs,
                    state.sleepTimerEndOfTrack,
                )
                MidnightSheetHeader(
                    title = "${stringResource(R.string.player_audio_queue_title)} (${state.queue.size})",
                    icon = Icons.AutoMirrored.Filled.QueueMusic,
                    trailing = {
                        if (activeSleepLabel != null) {
                            MidnightStatusPill(
                                text = activeSleepLabel,
                                tint = MaterialTheme.colorScheme.primary,
                                icon = Icons.Filled.Bedtime,
                            )
                        }
                    },
                )

                GlassPanel {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                Icon(
                                    Icons.Filled.Bedtime,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.size(18.dp),
                                )
                                Text(
                                    text = stringResource(R.string.player_audio_sleep_timer),
                                    style = TgTypography.Display.titleSmall,
                                    fontWeight = FontWeight.SemiBold,
                                    color = MaterialTheme.colorScheme.onSurface,
                                )
                            }
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                IconButton(
                                    onClick = { seekBy(-10_000) },
                                    modifier = Modifier.sizeIn(minWidth = 48.dp, minHeight = 48.dp),
                                ) {
                                    Icon(
                                        imageVector = Icons.Filled.Replay10,
                                        contentDescription = stringResource(R.string.player_audio_seek_back_10),
                                        tint = MaterialTheme.colorScheme.onSurface,
                                    )
                                }
                                IconButton(
                                    onClick = { seekBy(10_000) },
                                    modifier = Modifier.sizeIn(minWidth = 48.dp, minHeight = 48.dp),
                                ) {
                                    Icon(
                                        imageVector = Icons.Filled.Forward10,
                                        contentDescription = stringResource(R.string.player_audio_seek_forward_10),
                                        tint = MaterialTheme.colorScheme.onSurface,
                                    )
                                }
                            }
                        }
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            val offSelected = state.sleepTimerRemainingMs == 0L && !state.sleepTimerEndOfTrack
                            EditorialPillChip(
                                selected = offSelected,
                                onClick = { controller.cancelSleepTimer() },
                                label = stringResource(R.string.player_audio_sleep_off),
                            )
                            EditorialPillChip(
                                selected = state.sleepTimerEndOfTrack,
                                onClick = { controller.setSleepTimerEndOfTrack() },
                                label = stringResource(R.string.player_audio_sleep_end_track),
                            )
                            for ((mins, strId) in listOf(
                                15 to R.string.player_audio_sleep_15m,
                                30 to R.string.player_audio_sleep_30m,
                                60 to R.string.player_audio_sleep_60m,
                            )) {
                                val selectedMins = ((state.sleepTimerRemainingMs + 59_999L) / 60_000L)
                                    .toInt() == mins &&
                                    !state.sleepTimerEndOfTrack && state.sleepTimerRemainingMs > 0L
                                EditorialPillChip(
                                    selected = selectedMins,
                                    onClick = { controller.setSleepTimerMinutes(mins) },
                                    label = stringResource(strId),
                                )
                            }
                        }
                    }
                }

                LazyColumn(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 260.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    itemsIndexed(
                        state.queue,
                        key = { idx, track -> "${idx}_${track.path}" },
                    ) { idx, track ->
                        val isCurrent = idx == state.currentIndex
                        val rowContent: @Composable () -> Unit = {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .heightIn(min = 52.dp)
                                    .clickable { controller.playQueueIndex(idx) }
                                    .padding(start = 12.dp, end = 4.dp, top = 4.dp, bottom = 4.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                AuroraIconTile(
                                    icon = if (isCurrent && state.isPlaying) Icons.Filled.Pause else Icons.Filled.MusicNote,
                                    tint = if (isCurrent) {
                                        MaterialTheme.colorScheme.primary
                                    } else {
                                        MaterialTheme.colorScheme.onSurfaceVariant
                                    },
                                    size = 34.dp,
                                    iconSize = 17.dp,
                                    shape = TgShapes.Medium,
                                )
                                Text(
                                    text = "${idx + 1}. ${track.title}",
                                    style = TgTypography.Display.bodyMedium.copy(
                                        fontFeatureSettings = "tnum",
                                    ),
                                    fontWeight = if (isCurrent) FontWeight.SemiBold else FontWeight.Normal,
                                    color = if (isCurrent) {
                                        MaterialTheme.colorScheme.primary
                                    } else {
                                        MaterialTheme.colorScheme.onSurface
                                    },
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f),
                                )
                                IconButton(
                                    onClick = { controller.removeQueueTrack(idx) },
                                    modifier = Modifier.sizeIn(minWidth = 48.dp, minHeight = 48.dp),
                                ) {
                                    Icon(
                                        Icons.Filled.Close,
                                        contentDescription = stringResource(R.string.player_audio_remove_track),
                                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.size(18.dp),
                                    )
                                }
                            }
                        }
                        if (isCurrent) {
                            TintedGlassPanel(
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.fillMaxWidth().clip(TgShapes.XLarge),
                                content = rowContent,
                            )
                        } else {
                            GlassPanel(
                                modifier = Modifier.fillMaxWidth().clip(TgShapes.XLarge),
                                content = rowContent,
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun AudioSpeedChip(
    speed: Float,
    onClick: () -> Unit,
) {
    val speedLabel = AudioQueueLogic.formatSpeedLabel(speed)
    val speedDesc = "${stringResource(R.string.player_audio_speed)} $speedLabel"
    Surface(
        shape = TgShapes.Medium,
        color = MaterialTheme.colorScheme.surfaceContainerHighest,
        modifier = Modifier
            .heightIn(min = 48.dp)
            .clip(TgShapes.Medium)
            .semantics {
                role = Role.Button
                contentDescription = speedDesc
            }
            .clickable(
                onClickLabel = stringResource(R.string.player_audio_speed),
                onClick = onClick,
            ),
    ) {
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
        ) {
            Text(
                text = speedLabel,
                style = TgTypography.Mono,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.primary,
            )
        }
    }
}

private fun formatAudioMs(ms: Int): String {
    val totalSec = (ms / 1000).coerceAtLeast(0)
    val min = totalSec / 60
    val sec = totalSec % 60
    return "%d:%02d".format(min, sec)
}
