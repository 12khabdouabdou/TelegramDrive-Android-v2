package com.tgdrive.feature.player

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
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
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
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
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.tgdrive.core.audio.AudioPlayerController
import com.tgdrive.core.audio.AudioQueueLogic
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
    var positionMs by remember { mutableIntStateOf(0) }
    var durationMs by remember { mutableIntStateOf(1) }
    var isSeeking by remember { mutableStateOf(false) }
    var seekFraction by remember { mutableFloatStateOf(0f) }
    var showQueueSheet by remember { mutableStateOf(false) }
    var showExpandedSheet by remember { mutableStateOf(false) }

    fun seekBy(deltaMs: Int) {
        val maxDur = controller.duration().coerceAtLeast(1)
        val target = (controller.currentPosition() + deltaMs).coerceIn(0, maxDur)
        controller.seekTo(target)
        durationMs = maxDur
        positionMs = target
        seekFraction = (target.toFloat() / maxDur.toFloat()).coerceIn(0f, 1f)
    }

    LaunchedEffect(state.path, state.isPlaying) {
        if (state.path == null) return@LaunchedEffect
        val initPos = controller.currentPosition().coerceAtLeast(0)
        val initDur = controller.duration().coerceAtLeast(1)
        positionMs = initPos
        durationMs = initDur
        if (!isSeeking) {
            seekFraction = (initPos.toFloat() / initDur.toFloat()).coerceIn(0f, 1f)
        }
        if (!state.isPlaying) return@LaunchedEffect
        while (isActive) {
            delay(250L)
            val pos = controller.currentPosition().coerceAtLeast(0)
            val dur = controller.duration().coerceAtLeast(1)
            positionMs = pos
            durationMs = dur
            if (!isSeeking) {
                seekFraction = (pos.toFloat() / dur.toFloat()).coerceIn(0f, 1f)
            }
        }
    }

    val isVisible = state.path != null
    val hasQueue = state.queue.size > 1
    val barModifier = Modifier
        .fillMaxWidth()
        .background(MaterialTheme.colorScheme.surfaceContainerHigh)
        .then(if (includeNavBarPadding) Modifier.navigationBarsPadding() else Modifier)

    AnimatedVisibility(
        visible = isVisible,
        enter = slideInVertically { it },
        exit = slideOutVertically { it },
    ) {
        Column(modifier = barModifier) {
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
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
                    Box(
                        modifier = Modifier
                            .size(36.dp)
                            .clip(TgShapes.Large)
                            .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.14f)),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            Icons.Filled.MusicNote,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(19.dp),
                        )
                    }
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
                            val displayedPosMs = if (isSeeking) (seekFraction * durationMs).toInt() else positionMs
                            Text(
                                text = "${formatAudioMs(displayedPosMs)} / ${formatAudioMs(durationMs)}",
                                style = TgTypography.Mono,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                            )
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
            val seekDesc = stringResource(R.string.player_audio_seek)
            Slider(
                value = seekFraction.coerceIn(0f, 1f),
                onValueChange = {
                    isSeeking = true
                    seekFraction = it
                },
                onValueChangeFinished = {
                    controller.seekTo((seekFraction * durationMs).toInt())
                    isSeeking = false
                },
                colors = SliderDefaults.colors(
                    thumbColor = MaterialTheme.colorScheme.primary,
                    activeTrackColor = MaterialTheme.colorScheme.primary,
                    inactiveTrackColor = MaterialTheme.colorScheme.surfaceContainerHighest,
                ),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(26.dp)
                    .padding(horizontal = 12.dp, vertical = 0.dp)
                    .semantics { contentDescription = seekDesc },
            )
        }
    }

    if (showExpandedSheet && isVisible) {
        ModalBottomSheet(
            onDismissRequest = { showExpandedSheet = false },
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
            shape = TgShapes.BottomSheet,
            containerColor = MaterialTheme.colorScheme.surfaceContainer,
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .navigationBarsPadding()
                    .padding(horizontal = 24.dp, vertical = 12.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = if (hasQueue) {
                            "${state.currentIndex + 1} / ${state.queue.size}"
                        } else {
                            stringResource(R.string.player_audio_now_playing)
                        },
                        style = TgTypography.Caption.copy(fontFeatureSettings = "tnum"),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    IconButton(
                        onClick = { showExpandedSheet = false },
                        modifier = Modifier.sizeIn(minWidth = 48.dp, minHeight = 48.dp),
                    ) {
                        Icon(
                            Icons.Filled.KeyboardArrowDown,
                            contentDescription = stringResource(R.string.player_audio_collapse),
                        )
                    }
                }
                Box(
                    modifier = Modifier
                        .size(112.dp)
                        .clip(TgShapes.XXLarge)
                        .background(MaterialTheme.colorScheme.primaryContainer),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        Icons.Filled.MusicNote,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onPrimaryContainer,
                        modifier = Modifier.size(52.dp),
                    )
                }
                Text(
                    text = state.title ?: "",
                    style = TgTypography.Display.titleMedium,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                Column(modifier = Modifier.fillMaxWidth()) {
                    Slider(
                        value = seekFraction.coerceIn(0f, 1f),
                        onValueChange = {
                            isSeeking = true
                            seekFraction = it
                        },
                        onValueChangeFinished = {
                            val target = (seekFraction * durationMs).toInt().coerceIn(0, durationMs)
                            controller.seekTo(target)
                            positionMs = target
                            isSeeking = false
                        },
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        val curMs = if (isSeeking) (seekFraction * durationMs).toInt() else positionMs
                        Text(formatAudioMs(curMs), style = TgTypography.Mono)
                        Text(formatAudioMs(durationMs), style = TgTypography.Mono)
                    }
                }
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
                        )
                    }
                    Surface(
                        shape = TgShapes.XLarge,
                        color = MaterialTheme.colorScheme.primary,
                    ) {
                        IconButton(
                            onClick = { controller.togglePlayPause() },
                            modifier = Modifier.size(56.dp),
                        ) {
                            Icon(
                                imageVector = if (state.isPlaying) Icons.Filled.Pause else Icons.Filled.PlayArrow,
                                contentDescription = stringResource(
                                    if (state.isPlaying) R.string.player_audio_pause else R.string.player_audio_play,
                                ),
                                tint = MaterialTheme.colorScheme.onPrimary,
                                modifier = Modifier.size(30.dp),
                            )
                        }
                    }
                    IconButton(
                        onClick = { seekBy(10_000) },
                        modifier = Modifier.sizeIn(minWidth = 48.dp, minHeight = 48.dp),
                    ) {
                        Icon(
                            Icons.Filled.Forward10,
                            contentDescription = stringResource(R.string.player_audio_seek_forward_10),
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
                            )
                        }
                    }
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceEvenly,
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
                                    MaterialTheme.colorScheme.primary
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
                            Icons.AutoMirrored.Filled.QueueMusic,
                            contentDescription = stringResource(R.string.player_audio_queue_title),
                        )
                    }
                }
            }
        }
    }

    if (showQueueSheet && isVisible) {
        val sleepChipColors = FilterChipDefaults.filterChipColors(
            selectedContainerColor = MaterialTheme.colorScheme.primaryContainer,
            selectedLabelColor = MaterialTheme.colorScheme.onPrimaryContainer,
            containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
            labelColor = MaterialTheme.colorScheme.onSurface,
        )
        ModalBottomSheet(
            onDismissRequest = { showQueueSheet = false },
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
            shape = TgShapes.BottomSheet,
            containerColor = MaterialTheme.colorScheme.surfaceContainer,
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .navigationBarsPadding()
                    .padding(horizontal = 20.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                val activeSleepLabel = AudioQueueLogic.formatSleepTimerLabel(
                    state.sleepTimerRemainingMs,
                    state.sleepTimerEndOfTrack,
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = stringResource(R.string.player_audio_sleep_timer),
                        style = TgTypography.Display.titleMedium,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    if (activeSleepLabel != null) {
                        Text(
                            text = activeSleepLabel,
                            style = TgTypography.Mono,
                            color = MaterialTheme.colorScheme.primary,
                            fontWeight = FontWeight.SemiBold,
                        )
                    }
                }
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    val offSelected = state.sleepTimerRemainingMs == 0L && !state.sleepTimerEndOfTrack
                    FilterChip(
                        selected = offSelected,
                        shape = TgShapes.Pill,
                        colors = sleepChipColors,
                        border = FilterChipDefaults.filterChipBorder(
                            enabled = true,
                            selected = offSelected,
                            borderColor = MaterialTheme.colorScheme.outlineVariant,
                            selectedBorderColor = MaterialTheme.colorScheme.primary,
                        ),
                        modifier = Modifier.heightIn(min = 48.dp),
                        onClick = { controller.cancelSleepTimer() },
                        label = { Text(stringResource(R.string.player_audio_sleep_off)) },
                    )
                    FilterChip(
                        selected = state.sleepTimerEndOfTrack,
                        shape = TgShapes.Pill,
                        colors = sleepChipColors,
                        border = FilterChipDefaults.filterChipBorder(
                            enabled = true,
                            selected = state.sleepTimerEndOfTrack,
                            borderColor = MaterialTheme.colorScheme.outlineVariant,
                            selectedBorderColor = MaterialTheme.colorScheme.primary,
                        ),
                        modifier = Modifier.heightIn(min = 48.dp),
                        onClick = { controller.setSleepTimerEndOfTrack() },
                        label = { Text(stringResource(R.string.player_audio_sleep_end_track)) },
                    )
                    for ((mins, strId) in listOf(
                        15 to R.string.player_audio_sleep_15m,
                        30 to R.string.player_audio_sleep_30m,
                        60 to R.string.player_audio_sleep_60m,
                    )) {
                        val selectedMins = ((state.sleepTimerRemainingMs + 59_999L) / 60_000L)
                            .toInt() == mins &&
                            !state.sleepTimerEndOfTrack && state.sleepTimerRemainingMs > 0L
                        FilterChip(
                            selected = selectedMins,
                            shape = TgShapes.Pill,
                            colors = sleepChipColors,
                            border = FilterChipDefaults.filterChipBorder(
                                enabled = true,
                                selected = selectedMins,
                                borderColor = MaterialTheme.colorScheme.outlineVariant,
                                selectedBorderColor = MaterialTheme.colorScheme.primary,
                            ),
                            modifier = Modifier.heightIn(min = 48.dp),
                            onClick = { controller.setSleepTimerMinutes(mins) },
                            label = { Text(stringResource(strId)) },
                        )
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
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

                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                Text(
                    text = "${stringResource(R.string.player_audio_queue_title)} (${state.queue.size})",
                    style = TgTypography.Display.titleMedium.copy(fontFeatureSettings = "tnum"),
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                LazyColumn(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 260.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    items(state.queue.size) { idx ->
                        val track = state.queue[idx]
                        val isCurrent = idx == state.currentIndex
                        Surface(
                            shape = TgShapes.Large,
                            color = if (isCurrent) {
                                MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.55f)
                            } else {
                                MaterialTheme.colorScheme.surfaceContainerHigh
                            },
                            border = BorderStroke(
                                width = 1.dp,
                                color = if (isCurrent) {
                                    MaterialTheme.colorScheme.primary
                                } else {
                                    MaterialTheme.colorScheme.outlineVariant
                                },
                            ),
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 48.dp)
                                .clip(TgShapes.Large)
                                .clickable { controller.playQueueIndex(idx) },
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(start = 12.dp, end = 4.dp, top = 4.dp, bottom = 4.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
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
