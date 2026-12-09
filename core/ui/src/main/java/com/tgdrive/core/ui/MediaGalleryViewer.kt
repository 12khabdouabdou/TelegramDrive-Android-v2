package com.tgdrive.core.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.PagerScope
import androidx.compose.foundation.pager.PagerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalViewConfiguration
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Shared zoomable/pannable surface with double-tap toggle and pager-safe multi-touch
 * arbitration (only consumes pointer events when 2+ pointers are down or zoomed in).
 */
@Composable
fun ZoomableContentContainer(
    isActive: Boolean,
    onZoomChanged: (Boolean) -> Unit,
    onTap: () -> Unit = {},
    resetKey: Any? = Unit,
    minScale: Float = 1f,
    maxScale: Float = 5f,
    doubleTapScale: Float = 2.5f,
    rotationDegrees: Float = 0f,
    modifier: Modifier = Modifier,
    content: @Composable BoxScope.() -> Unit,
) {
    var scale by remember(resetKey) { mutableFloatStateOf(1f) }
    var offset by remember(resetKey) { mutableStateOf(Offset.Zero) }
    var containerSize by remember { mutableStateOf(IntSize.Zero) }
    val currentOnTap by rememberUpdatedState(onTap)
    val currentOnZoomChanged by rememberUpdatedState(onZoomChanged)
    val touchSlop = LocalViewConfiguration.current.touchSlop

    LaunchedEffect(isActive) {
        if (!isActive && scale != 1f) {
            scale = 1f
            offset = Offset.Zero
            currentOnZoomChanged(false)
        }
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .onSizeChanged { containerSize = it }
            .pointerInput(resetKey) {
                detectTapGestures(
                    onTap = { currentOnTap() },
                    onDoubleTap = { tapOffset ->
                        if (scale > 1.05f) {
                            scale = 1f
                            offset = Offset.Zero
                            currentOnZoomChanged(false)
                        } else {
                            val targetScale = doubleTapScale.coerceIn(minScale, maxScale)
                            val cx = containerSize.width / 2f
                            val cy = containerSize.height / 2f
                            val maxX = ((containerSize.width * (targetScale - 1f)) / 2f).coerceAtLeast(0f)
                            val maxY = ((containerSize.height * (targetScale - 1f)) / 2f).coerceAtLeast(0f)
                            val dx = ((cx - tapOffset.x) * (targetScale - 1f)).coerceIn(-maxX, maxX)
                            val dy = ((cy - tapOffset.y) * (targetScale - 1f)).coerceIn(-maxY, maxY)
                            scale = targetScale
                            offset = Offset(dx, dy)
                            currentOnZoomChanged(true)
                        }
                    },
                )
            }
            .pointerInput(resetKey, touchSlop) {
                awaitEachGesture {
                    awaitFirstDown(requireUnconsumed = false)
                    var panMovedPastSlop = false
                    var accumulatedPan = Offset.Zero
                    do {
                        val event = awaitPointerEvent()
                        val pointerCount = event.changes.count { it.pressed }
                        val zoom = event.calculateZoom()
                        val pan = event.calculatePan()
                        if (pointerCount >= 2 || scale > 1.02f) {
                            accumulatedPan += pan
                            if (pointerCount >= 2 ||
                                abs(zoom - 1f) > 0.02f ||
                                accumulatedPan.getDistance() > touchSlop
                            ) {
                                panMovedPastSlop = true
                            }
                            if (panMovedPastSlop) {
                                val nextScale = (scale * zoom).coerceIn(minScale, maxScale)
                                val maxX = ((containerSize.width * (nextScale - 1f)) / 2f).coerceAtLeast(0f)
                                val maxY = ((containerSize.height * (nextScale - 1f)) / 2f).coerceAtLeast(0f)
                                scale = nextScale
                                offset = if (nextScale <= 1.02f) {
                                    Offset.Zero
                                } else {
                                    Offset(
                                        x = (offset.x + pan.x).coerceIn(-maxX, maxX),
                                        y = (offset.y + pan.y).coerceIn(-maxY, maxY),
                                    )
                                }
                                currentOnZoomChanged(nextScale > 1.05f)
                                event.changes.forEach { it.consume() }
                            }
                        }
                    } while (event.changes.any { it.pressed })
                }
            },
        contentAlignment = Alignment.Center,
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .graphicsLayer(
                    scaleX = scale,
                    scaleY = scale,
                    translationX = offset.x,
                    translationY = offset.y,
                    rotationZ = rotationDegrees,
                ),
            contentAlignment = Alignment.Center,
            content = content,
        )
    }
}

/**
 * Full-screen gallery pager with spring-backed vertical drag-to-dismiss, dimming scrim,
 * optional swipe-up action, and automatic horizontal swipe locking while zoomed.
 */
@Composable
fun SwipeDismissGalleryPager(
    pagerState: PagerState,
    isCurrentZoomed: Boolean,
    onSwipeDownDismiss: () -> Unit,
    onSwipeUp: (() -> Unit)? = null,
    pageKey: ((Int) -> Any)? = null,
    pageSpacing: Dp = 16.dp,
    scrimColor: Color = Color.Black,
    modifier: Modifier = Modifier,
    pageContent: @Composable PagerScope.(page: Int) -> Unit,
) {
    val dragOffsetY = remember { Animatable(0f) }
    val scope = rememberCoroutineScope()
    val currentOnSwipeDownDismiss by rememberUpdatedState(onSwipeDownDismiss)
    val currentOnSwipeUp by rememberUpdatedState(onSwipeUp)
    val minDrag = if (onSwipeUp != null) -220f else 0f

    LaunchedEffect(pagerState.currentPage) {
        dragOffsetY.snapTo(0f)
    }

    val bgAlpha = (1f - (dragOffsetY.value.coerceAtLeast(0f) / 480f)).coerceIn(0.3f, 1f)
    Box(
        modifier = modifier
            .fillMaxSize()
            .background(scrimColor.copy(alpha = bgAlpha))
            .pointerInput(pagerState.currentPage, isCurrentZoomed, onSwipeUp != null) {
                if (!isCurrentZoomed) {
                    detectVerticalDragGestures(
                        onDragEnd = {
                            when {
                                dragOffsetY.value > 180f -> currentOnSwipeDownDismiss()
                                currentOnSwipeUp != null && dragOffsetY.value < -140f -> {
                                    currentOnSwipeUp?.invoke()
                                    scope.launch {
                                        dragOffsetY.animateTo(
                                            0f,
                                            spring(stiffness = Spring.StiffnessMediumLow),
                                        )
                                    }
                                }
                                else -> {
                                    scope.launch {
                                        dragOffsetY.animateTo(
                                            0f,
                                            spring(stiffness = Spring.StiffnessMediumLow),
                                        )
                                    }
                                }
                            }
                        },
                        onDragCancel = {
                            scope.launch {
                                dragOffsetY.animateTo(
                                    0f,
                                    spring(stiffness = Spring.StiffnessMediumLow),
                                )
                            }
                        },
                    ) { _, dragAmount ->
                        scope.launch {
                            dragOffsetY.snapTo((dragOffsetY.value + dragAmount).coerceIn(minDrag, 520f))
                        }
                    }
                }
            },
    ) {
        HorizontalPager(
            state = pagerState,
            key = pageKey,
            beyondViewportPageCount = 1,
            pageSpacing = pageSpacing,
            userScrollEnabled = !isCurrentZoomed && pagerState.pageCount > 1,
            modifier = Modifier
                .fillMaxSize()
                .offset { IntOffset(0, dragOffsetY.value.roundToInt()) },
            pageContent = pageContent,
        )
    }
}
