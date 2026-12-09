package com.tgdrive.designsystem.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.tgdrive.designsystem.R
import com.tgdrive.designsystem.theme.TgTypography
import java.util.Locale
import kotlin.math.roundToInt

/**
 * Segmented donut chart + tabular legend for storage breakdown by file type.
 */
@Composable
fun StoragePieChart(
    segments: List<PieSegment>,
    totalBytes: Long,
    modifier: Modifier = Modifier,
) {
    val active = segments.filter { it.bytes > 0 }
    val total = active.sumOf { it.bytes }.coerceAtLeast(1)
    val trackColor = MaterialTheme.colorScheme.surfaceContainerHighest
    val mutedColor = MaterialTheme.colorScheme.onSurfaceVariant
    val primaryText = MaterialTheme.colorScheme.onSurface

    Column(modifier = modifier) {
        Box(
            modifier = Modifier.fillMaxWidth(),
            contentAlignment = Alignment.Center,
        ) {
            if (active.isEmpty() || totalBytes == 0L) {
                Box(
                    modifier = Modifier.size(168.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Canvas(modifier = Modifier.size(168.dp)) {
                        val stroke = Stroke(width = 22.dp.toPx(), cap = StrokeCap.Butt)
                        val diameter = minOf(size.width, size.height) - stroke.width
                        val topLeft = Offset(
                            (size.width - diameter) / 2f,
                            (size.height - diameter) / 2f,
                        )
                        drawArc(
                            color = trackColor,
                            startAngle = 0f,
                            sweepAngle = 360f,
                            useCenter = false,
                            topLeft = topLeft,
                            size = Size(diameter, diameter),
                            style = stroke,
                        )
                    }
                    Text(
                        stringResource(R.string.ds_storage_no_data),
                        style = TgTypography.Mono,
                        color = mutedColor,
                    )
                }
            } else {
                val chartDesc = stringResource(
                    R.string.ds_storage_breakdown_desc,
                    active.joinToString(", ") { "${it.label} ${it.bytes.toHumanSize()}" },
                )
                Canvas(
                    modifier = Modifier
                        .size(168.dp)
                        .semantics { contentDescription = chartDesc },
                ) {
                    val stroke = Stroke(width = 22.dp.toPx(), cap = StrokeCap.Butt)
                    val diameter = minOf(size.width, size.height) - stroke.width
                    val topLeft = Offset(
                        (size.width - diameter) / 2f,
                        (size.height - diameter) / 2f,
                    )
                    val arcSize = Size(diameter, diameter)

                    drawArc(
                        color = trackColor,
                        startAngle = 0f,
                        sweepAngle = 360f,
                        useCenter = false,
                        topLeft = topLeft,
                        size = arcSize,
                        style = stroke,
                    )

                    val gapDeg = if (active.size > 1) 2.5f else 0f
                    var start = -90f
                    for (seg in active) {
                        val sweep = (seg.bytes.toFloat() / total.toFloat()) * 360f
                        val effectiveGap = minOf(gapDeg, sweep * 0.25f)
                        val drawSweep = (sweep - effectiveGap).coerceAtLeast(minOf(sweep, 0.5f))
                        drawArc(
                            color = seg.color,
                            startAngle = start,
                            sweepAngle = drawSweep,
                            useCenter = false,
                            topLeft = topLeft,
                            size = arcSize,
                            style = stroke,
                        )
                        start += sweep
                    }
                }
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(
                        totalBytes.toHumanSize(),
                        style = TgTypography.Display.titleMedium.copy(fontFeatureSettings = "tnum"),
                        fontWeight = FontWeight.Bold,
                        color = primaryText,
                    )
                    Text(
                        stringResource(R.string.ds_storage_total),
                        style = TgTypography.Caption,
                        color = mutedColor,
                    )
                }
            }
        }

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            active.forEach { seg ->
                val rawPct = (seg.bytes.toDouble() / total.toDouble()) * 100.0
                val pctLabel = if (rawPct > 0.0 && rawPct < 1.0) "<1%" else "${rawPct.roundToInt()}%"
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Box(
                        modifier = Modifier
                            .size(10.dp)
                            .clip(CircleShape)
                            .background(seg.color),
                    )
                    Spacer(Modifier.width(8.dp))
                    Text(
                        seg.label,
                        style = TgTypography.Display.bodySmall,
                        color = primaryText,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    Text(
                        "${seg.bytes.toHumanSize()} · $pctLabel",
                        style = TgTypography.Mono,
                        color = mutedColor,
                    )
                }
            }
        }
    }
}

data class PieSegment(
    val label: String,
    val bytes: Long,
    val color: Color,
)

private fun Long.toHumanSize(): String {
    if (this <= 0) return "0 B"
    val units = arrayOf("B", "KB", "MB", "GB", "TB")
    val digitGroups = (Math.log10(toDouble()) / Math.log10(1024.0)).toInt()
        .coerceAtMost(units.lastIndex)
    val value = this / Math.pow(1024.0, digitGroups.toDouble())
    val formatted = if (digitGroups == 0) {
        String.format(Locale.US, "%.0f", value)
    } else {
        String.format(Locale.US, "%.1f", value).removeSuffix(".0")
    }
    return "$formatted ${units[digitGroups]}"
}
