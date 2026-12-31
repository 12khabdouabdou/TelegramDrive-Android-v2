package com.tgdrive.feature.player

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.TouchApp
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.tgdrive.designsystem.components.AuroraGradientProgressBar
import com.tgdrive.designsystem.components.AuroraIconTile
import com.tgdrive.designsystem.components.MidnightGradientButton
import com.tgdrive.designsystem.components.TgGlass
import com.tgdrive.designsystem.theme.TgColors
import com.tgdrive.designsystem.theme.TgShapes
import com.tgdrive.designsystem.theme.TgTypography
import java.util.Locale

internal data class VideoGestureHudState(
    val icon: ImageVector,
    val label: String,
    val fraction: Float? = null,
)

internal fun formatVideoTimestamp(ms: Long): String {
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
internal fun VideoGestureHud(
    state: VideoGestureHudState,
    modifier: Modifier = Modifier,
) {
    Surface(
        color = TgGlass.cinemaSurfaceElevatedColor,
        shape = TgShapes.XXLarge,
        border = BorderStroke(1.dp, TgGlass.cinemaBorderBrush),
        modifier = modifier,
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier.padding(horizontal = 24.dp, vertical = 16.dp),
        ) {
            AuroraIconTile(
                icon = state.icon,
                tint = TgColors.Primary,
                size = 44.dp,
                iconSize = 22.dp,
                shape = CircleShape,
            )
            Text(
                text = state.label,
                color = Color.White,
                style = TgTypography.Display.titleSmall.copy(fontFeatureSettings = "tnum"),
                fontWeight = FontWeight.SemiBold,
            )
            state.fraction?.let { frac ->
                AuroraGradientProgressBar(
                    progress = frac.coerceIn(0f, 1f),
                    height = 5.dp,
                    modifier = Modifier.width(128.dp),
                )
            }
        }
    }
}

@Composable
internal fun VideoGestureHintOverlay(
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Surface(
        color = TgGlass.cinemaSurfaceElevatedColor,
        shape = TgShapes.XXLarge,
        border = BorderStroke(1.dp, TgGlass.cinemaBorderBrush),
        modifier = modifier,
    ) {
        Column(
            modifier = Modifier.padding(22.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            AuroraIconTile(
                icon = Icons.Filled.TouchApp,
                tint = TgColors.Primary,
                size = 48.dp,
                iconSize = 24.dp,
                shape = TgShapes.XLarge,
            )
            Text(
                text = stringResource(R.string.player_video_gesture_hint_title),
                color = Color.White,
                style = TgTypography.Display.titleMedium,
                fontWeight = FontWeight.Bold,
                textAlign = TextAlign.Center,
            )
            Text(
                text = stringResource(R.string.player_video_gesture_hint_body),
                color = TgColors.TextMuted,
                style = TgTypography.Display.bodySmall,
                textAlign = TextAlign.Center,
            )
            Spacer(Modifier.height(2.dp))
            MidnightGradientButton(
                text = stringResource(R.string.player_video_gesture_hint_got_it),
                onClick = onDismiss,
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
}

@Composable
internal fun VideoTransportScrubberRow(
    durationMs: Long,
    seekSliderDesc: String,
    positionProvider: () -> Long,
    bufferedProvider: () -> Long,
    onScrubChange: (Long) -> Unit,
    onScrubFinished: () -> Unit,
) {
    val safeDur = durationMs.coerceAtLeast(1L)
    val displayPosMs = positionProvider()
    val bufferedPosMs = bufferedProvider()
    val progressFrac = (displayPosMs.toFloat() / safeDur.toFloat()).coerceIn(0f, 1f)
    val bufferedFrac = (bufferedPosMs.toFloat() / safeDur.toFloat()).coerceIn(0f, 1f)

    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Text(
            text = formatVideoTimestamp(displayPosMs),
            style = TgTypography.Mono.copy(fontFeatureSettings = "tnum"),
            color = Color.White,
            fontWeight = FontWeight.SemiBold,
        )
        Box(
            modifier = Modifier.weight(1f),
            contentAlignment = Alignment.Center,
        ) {
            // Subtle buffered range bar under the Slider track
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 6.dp)
                    .height(4.dp)
                    .clip(TgShapes.Pill)
                    .background(Color.White.copy(alpha = 0.16f)),
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth(bufferedFrac)
                        .fillMaxHeight()
                        .clip(TgShapes.Pill)
                        .background(Color.White.copy(alpha = 0.34f)),
                )
            }
            Slider(
                value = progressFrac,
                enabled = durationMs > 0L,
                onValueChange = { frac ->
                    onScrubChange((frac * safeDur).toLong().coerceIn(0L, safeDur))
                },
                onValueChangeFinished = onScrubFinished,
                colors = SliderDefaults.colors(
                    thumbColor = TgColors.Primary,
                    activeTrackColor = TgColors.Primary,
                    inactiveTrackColor = Color.Transparent,
                ),
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 48.dp)
                    .semantics {
                        contentDescription = seekSliderDesc
                        stateDescription = "${formatVideoTimestamp(displayPosMs)} / ${formatVideoTimestamp(durationMs)}"
                    },
            )
        }
        Text(
            text = formatVideoTimestamp(durationMs),
            style = TgTypography.Mono.copy(fontFeatureSettings = "tnum"),
            color = TgColors.TextMuted,
        )
    }
}
