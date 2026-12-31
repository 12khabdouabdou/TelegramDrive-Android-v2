package com.tgdrive.designsystem.components

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.unit.dp
import com.tgdrive.designsystem.animation.rememberReducedMotion
import com.tgdrive.designsystem.theme.TgShapes

@Composable
fun rememberShimmerProgress(): State<Float> {
    if (rememberReducedMotion()) {
        return remember { mutableFloatStateOf(Float.NaN) }
    }
    val transition = rememberInfiniteTransition(label = "shimmer")
    return transition.animateFloat(
        initialValue = -1f,
        targetValue = 2f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 1100, easing = LinearEasing),
            repeatMode = RepeatMode.Restart,
        ),
        label = "shimmer_x",
    )
}

/**
 * Animated horizontal shimmer highlight over surface container tokens for loading skeletons,
 * sharing a single transition [progressState] across sibling skeleton boxes.
 */
fun Modifier.shimmerEffect(
    progressState: State<Float>,
    baseColor: Color,
    highlightColor: Color,
): Modifier = drawWithCache {
    val colors = listOf(baseColor, highlightColor, baseColor)
    val width = size.width.coerceAtLeast(1f)
    val height = size.height.coerceAtLeast(1f)
    val highlightBrush = Brush.linearGradient(
        colors = colors,
        start = Offset.Zero,
        end = Offset(width, height),
    )
    onDrawBehind {
        drawRect(color = baseColor)
        val p = progressState.value
        if (!p.isNaN()) {
            clipRect {
                translate(left = p * width) {
                    drawRect(brush = highlightBrush)
                }
            }
        }
    }
}

/**
 * Animated horizontal shimmer highlight over surface container tokens for loading skeletons.
 */
fun Modifier.shimmerEffect(): Modifier = composed {
    val baseColor = MaterialTheme.colorScheme.surfaceContainerHigh
    val highlightColor = MaterialTheme.colorScheme.surfaceContainerHighest
    val progress = rememberShimmerProgress()
    shimmerEffect(progress, baseColor, highlightColor)
}

/**
 * Adaptive shimmer grid matching file grid proportions during initial folder loads.
 */
@Composable
fun FileGridSkeleton(
    count: Int = 8,
    modifier: Modifier = Modifier,
) {
    val baseColor = MaterialTheme.colorScheme.surfaceContainerHigh
    val highlightColor = MaterialTheme.colorScheme.surfaceContainerHighest
    val shimmerProgress = rememberShimmerProgress()
    LazyVerticalGrid(
        columns = GridCells.Adaptive(minSize = 156.dp),
        modifier = modifier.fillMaxSize(),
        userScrollEnabled = false,
        contentPadding = PaddingValues(start = 12.dp, end = 12.dp, top = 12.dp, bottom = 96.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        items(count) {
            Surface(
                shape = TgShapes.XLarge,
                color = TgGlass.surfaceColor,
                border = BorderStroke(1.dp, TgGlass.borderBrush),
            ) {
                Column(modifier = Modifier.padding(10.dp)) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .aspectRatio(1.15f)
                            .clip(TgShapes.Large)
                            .shimmerEffect(shimmerProgress, baseColor, highlightColor),
                    )
                    Spacer(Modifier.height(10.dp))
                    Box(
                        modifier = Modifier
                            .fillMaxWidth(0.82f)
                            .height(14.dp)
                            .clip(TgShapes.Small)
                            .shimmerEffect(shimmerProgress, baseColor, highlightColor),
                    )
                    Spacer(Modifier.height(6.dp))
                    Box(
                        modifier = Modifier
                            .fillMaxWidth(0.45f)
                            .height(10.dp)
                            .clip(TgShapes.Small)
                            .shimmerEffect(shimmerProgress, baseColor, highlightColor),
                    )
                }
            }
        }
    }
}

/**
 * Shimmer list placeholders for loading file lists and Home recents.
 */
@Composable
fun FileListSkeleton(
    count: Int = 8,
    modifier: Modifier = Modifier,
) {
    val baseColor = MaterialTheme.colorScheme.surfaceContainerHigh
    val highlightColor = MaterialTheme.colorScheme.surfaceContainerHighest
    val shimmerProgress = rememberShimmerProgress()
    LazyColumn(
        modifier = modifier.fillMaxSize(),
        userScrollEnabled = false,
        contentPadding = PaddingValues(start = 12.dp, end = 12.dp, top = 12.dp, bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        items(count) {
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = TgShapes.XLarge,
                color = TgGlass.surfaceColor,
                border = BorderStroke(1.dp, TgGlass.borderBrush),
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(
                        modifier = Modifier
                            .size(40.dp)
                            .clip(TgShapes.Large)
                            .shimmerEffect(shimmerProgress, baseColor, highlightColor),
                    )
                    Spacer(Modifier.width(12.dp))
                    Column(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth(0.72f)
                                .height(14.dp)
                                .clip(TgShapes.Small)
                                .shimmerEffect(shimmerProgress, baseColor, highlightColor),
                        )
                        Box(
                            modifier = Modifier
                                .fillMaxWidth(0.38f)
                                .height(10.dp)
                                .clip(TgShapes.Small)
                                .shimmerEffect(shimmerProgress, baseColor, highlightColor),
                        )
                    }
                }
            }
        }
    }
}
