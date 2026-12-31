package com.tgdrive.feature.browser

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import com.tgdrive.designsystem.theme.TgShapes
import com.tgdrive.designsystem.theme.TgTypography
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

/**
 * Pinch-to-zoom grid column modifier with fresh state references (avoids stale closure capture)
 * and haptic feedback whenever columns step or zoom-level bounds are crossed.
 */
internal fun Modifier.pinchToAdjustColumns(
    currentColumns: () -> Int,
    minColumns: Int = 2,
    maxColumns: Int = 5,
    onColumnsChanged: (Int) -> Unit,
    onCrossMinBound: (() -> Unit)? = null,
    onCrossMaxBound: (() -> Unit)? = null,
): Modifier = composed {
    val haptics = LocalHapticFeedback.current
    val latestCols by rememberUpdatedState(currentColumns)
    val latestOnCols by rememberUpdatedState(onColumnsChanged)
    val latestOnMinBound by rememberUpdatedState(onCrossMinBound)
    val latestOnMaxBound by rememberUpdatedState(onCrossMaxBound)

    pointerInput(minColumns, maxColumns) {
        awaitEachGesture {
            awaitFirstDown(requireUnconsumed = false)
            var cumulativeZoom = 1f
            do {
                val event = awaitPointerEvent()
                val pressed = event.changes.count { it.pressed }
                if (pressed >= 2) {
                    val zoom = event.calculateZoom()
                    if (zoom != 1f) {
                        cumulativeZoom *= zoom
                        val cols = latestCols()
                        if (cumulativeZoom >= 1.25f) {
                            cumulativeZoom = 1f
                            val next = (cols - 1).coerceAtLeast(minColumns)
                            if (next != cols) {
                                latestOnCols(next)
                                haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            } else {
                                latestOnMinBound?.invoke()
                                haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            }
                        } else if (cumulativeZoom <= 0.78f) {
                            cumulativeZoom = 1f
                            val next = (cols + 1).coerceAtMost(maxColumns)
                            if (next != cols) {
                                latestOnCols(next)
                                haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            } else {
                                latestOnMaxBound?.invoke()
                                haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            }
                        }
                        event.changes.forEach { it.consume() }
                    }
                }
            } while (event.changes.any { it.pressed })
        }
    }
}

/**
 * Multi-item drag-select gesture for media grids once selection mode is active.
 */
internal fun Modifier.dragSelectGridItems(
    gridState: LazyGridState,
    selectionActive: Boolean,
    itemKeyAtIndex: (Int) -> Pair<Long, Long>?,
    onSetSelected: (Pair<Long, Long>, Boolean) -> Unit,
): Modifier = composed {
    val latestSelectionActive by rememberUpdatedState(selectionActive)
    val latestItemKeyAtIndex by rememberUpdatedState(itemKeyAtIndex)
    val latestOnSetSelected by rememberUpdatedState(onSetSelected)

    pointerInput(gridState) {
        var dragTargetSelect = true
        var lastTouchedKey: Pair<Long, Long>? = null
        fun hitKey(pos: Offset): Pair<Long, Long>? {
            val hitInfo = gridState.layoutInfo.visibleItemsInfo.firstOrNull { info ->
                pos.x >= info.offset.x &&
                    pos.x <= info.offset.x + info.size.width &&
                    pos.y >= info.offset.y &&
                    pos.y <= info.offset.y + info.size.height
            } ?: return null
            return latestItemKeyAtIndex(hitInfo.index)
        }
        detectDragGesturesAfterLongPress(
            onDragStart = { startOffset ->
                val hit = hitKey(startOffset)
                if (hit != null) {
                    dragTargetSelect = true
                    lastTouchedKey = hit
                    latestOnSetSelected(hit, true)
                }
            },
            onDragEnd = { lastTouchedKey = null },
            onDragCancel = { lastTouchedKey = null },
            onDrag = { change, _ ->
                if (latestSelectionActive) {
                    val hit = hitKey(change.position)
                    if (hit != null && hit != lastTouchedKey) {
                        lastTouchedKey = hit
                        latestOnSetSelected(hit, dragTargetSelect)
                    }
                    change.consume()
                }
            },
        )
    }
}

@Composable
internal fun BoxScope.ZoomColumnsHudOverlay(
    label: String,
    visible: Boolean,
    modifier: Modifier = Modifier,
) {
    AnimatedVisibility(
        visible = visible,
        enter = fadeIn(),
        exit = fadeOut(),
        modifier = modifier
            .align(Alignment.TopCenter)
            .padding(top = 12.dp),
    ) {
        Surface(
            shape = TgShapes.Pill,
            color = MaterialTheme.colorScheme.inverseSurface.copy(alpha = 0.9f),
            contentColor = MaterialTheme.colorScheme.inverseOnSurface,
            tonalElevation = 4.dp,
            shadowElevation = 4.dp,
        ) {
            Text(
                text = label,
                style = TgTypography.Caption,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.padding(horizontal = 14.dp, vertical = 6.dp),
            )
        }
    }
}

/**
 * Shared right-edge fast-scroll scrubber with floating label bubble and haptic ticks
 * for flat media grids (Albums, Places, People sub-grids).
 */
@Composable
internal fun BoxScope.SimpleFastScrollBar(
    gridState: LazyGridState,
    itemCount: Int,
    labelForIndex: (Int) -> String,
    modifier: Modifier = Modifier,
) {
    if (itemCount < 18) return
    val scope = rememberCoroutineScope()
    val haptics = LocalHapticFeedback.current
    val currentLabelForIndex by rememberUpdatedState(labelForIndex)
    var trackHeightPx by remember { mutableIntStateOf(1) }
    var dragging by remember { mutableStateOf(false) }
    var dragFraction by remember { mutableFloatStateOf(0f) }
    var activeLabel by remember { mutableStateOf("") }
    var lastIndex by remember { mutableIntStateOf(-1) }

    val fraction = if (dragging) {
        dragFraction
    } else {
        (gridState.firstVisibleItemIndex.toFloat() / (itemCount - 1).coerceAtLeast(1).toFloat())
            .coerceIn(0f, 1f)
    }

    Box(
        modifier = modifier
            .align(Alignment.CenterEnd)
            .fillMaxHeight()
            .padding(vertical = 24.dp, horizontal = 4.dp)
            .width(36.dp)
            .onSizeChanged { trackHeightPx = it.height.coerceAtLeast(1) }
            .pointerInput(itemCount) {
                detectVerticalDragGestures(
                    onDragStart = { offset ->
                        dragging = true
                        dragFraction = (offset.y / trackHeightPx.toFloat()).coerceIn(0f, 1f)
                    },
                    onDragEnd = { dragging = false },
                    onDragCancel = { dragging = false },
                    onVerticalDrag = { change, _ ->
                        val frac = (change.position.y / trackHeightPx.toFloat()).coerceIn(0f, 1f)
                        dragFraction = frac
                        val idx = (frac * (itemCount - 1).coerceAtLeast(0)).roundToInt()
                            .coerceIn(0, (itemCount - 1).coerceAtLeast(0))
                        if (idx != lastIndex) {
                            lastIndex = idx
                            activeLabel = currentLabelForIndex(idx)
                            haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            scope.launch { gridState.scrollToItem(idx) }
                        }
                        change.consume()
                    },
                )
            },
    ) {
        val thumbOffsetY = ((trackHeightPx - 96).coerceAtLeast(0) * fraction).roundToInt()
        Row(
            modifier = Modifier
                .align(Alignment.TopEnd)
                .offset { IntOffset(0, thumbOffsetY) },
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            if (dragging && activeLabel.isNotBlank()) {
                Surface(
                    shape = TgShapes.Large,
                    color = MaterialTheme.colorScheme.inverseSurface,
                    contentColor = MaterialTheme.colorScheme.inverseOnSurface,
                    shadowElevation = 4.dp,
                ) {
                    Text(
                        text = activeLabel,
                        style = TgTypography.Caption,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier
                            .padding(horizontal = 10.dp, vertical = 5.dp)
                            .fillMaxWidth(0.35f),
                    )
                }
            }
            Box(
                modifier = Modifier
                    .width(6.dp)
                    .height(40.dp)
                    .background(
                        color = if (dragging) {
                            MaterialTheme.colorScheme.primary
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.45f)
                        },
                        shape = TgShapes.Pill,
                    ),
            )
        }
    }
}
