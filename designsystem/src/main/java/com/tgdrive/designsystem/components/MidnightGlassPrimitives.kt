package com.tgdrive.designsystem.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.tgdrive.designsystem.theme.LocalDarkTheme
import com.tgdrive.designsystem.theme.TgColors
import com.tgdrive.designsystem.theme.TgShapes
import com.tgdrive.designsystem.theme.TgTypography

/**
 * Shared Midnight Glass surface, specular border, and luminous gradient tokens.
 */
object TgGlass {
    val surfaceColor: Color
        @Composable get() = if (LocalDarkTheme.current) {
            TgColors.GlassPanel
        } else {
            TgColors.LightGlassPanel
        }

    val elevatedSurfaceColor: Color
        @Composable get() = if (LocalDarkTheme.current) {
            TgColors.GlassPanelElevatedDark
        } else {
            TgColors.GlassPanelElevatedLight
        }

    val borderBrush: Brush
        @Composable get() = if (LocalDarkTheme.current) {
            Brush.verticalGradient(
                listOf(TgColors.GlassBorderTopDark, TgColors.GlassBorderBottomDark),
            )
        } else {
            Brush.verticalGradient(
                listOf(TgColors.GlassBorderTopLight, TgColors.GlassBorderBottomLight),
            )
        }

    val primaryGradientBrush: Brush
        @Composable get() = Brush.linearGradient(
            colors = listOf(
                MaterialTheme.colorScheme.primary,
                MaterialTheme.colorScheme.secondary,
            ),
        )
}

/**
 * Opaque atmospheric backdrop for Midnight Glass.
 *
 * Always paints the solid opaque [MaterialTheme.colorScheme.background] first so lock gates
 * and overlays completely obscure content underneath, then layers two subtle radial aurora
 * glows (cyan/accent top-left and electric indigo upper-right) cached with [drawWithCache].
 */
@Composable
fun MidnightBackdrop(
    modifier: Modifier = Modifier,
    accentTint: Color? = null,
    content: @Composable BoxScope.() -> Unit,
) {
    val isDark = LocalDarkTheme.current
    val baseColor = MaterialTheme.colorScheme.background
    val primaryGlow = accentTint?.copy(alpha = if (isDark) 0.22f else 0.16f)
        ?: if (isDark) TgColors.AuroraCyanDark else TgColors.AuroraCyanLight
    val secondaryGlow = if (isDark) TgColors.AuroraIndigoDark else TgColors.AuroraIndigoLight

    Box(
        modifier = modifier.drawWithCache {
            val w = size.width.coerceAtLeast(1f)
            val h = size.height.coerceAtLeast(1f)
            val topLeftGlow = Brush.radialGradient(
                colors = listOf(primaryGlow, Color.Transparent),
                center = Offset(x = w * 0.16f, y = h * 0.08f),
                radius = maxOf(w, h) * 0.56f,
            )
            val rightGlow = Brush.radialGradient(
                colors = listOf(secondaryGlow, Color.Transparent),
                center = Offset(x = w * 0.88f, y = h * 0.24f),
                radius = maxOf(w, h) * 0.48f,
            )
            onDrawBehind {
                drawRect(color = baseColor)
                drawRect(brush = topLeftGlow)
                drawRect(brush = rightGlow)
            }
        },
        content = content,
    )
}

/**
 * Custom Midnight Glass brand emblem matching the adaptive launcher & splash icon:
 * radial cyan-to-indigo aura behind a frosted rounded tile with a crisp cloud + paper-plane glyph.
 */
@Composable
fun MidnightBrandEmblem(
    modifier: Modifier = Modifier,
    size: Dp = 76.dp,
    showAura: Boolean = true,
) {
    val isDark = LocalDarkTheme.current
    val primary = MaterialTheme.colorScheme.primary
    val secondary = MaterialTheme.colorScheme.secondary
    val tileBg = if (isDark) Color(0xD90E172A) else Color(0xEBFFFFFF)
    val tileShape = RoundedCornerShape(size * 0.28f)
    val glyphBrush = Brush.linearGradient(listOf(primary, secondary))
    val cloudStroke = if (isDark) Color(0xFFBAE6FD).copy(alpha = 0.72f) else primary.copy(alpha = 0.65f)

    Box(
        modifier = modifier.size(size),
        contentAlignment = Alignment.Center,
    ) {
        if (showAura) {
            Canvas(modifier = Modifier.fillMaxSize()) {
                val auraRadius = this.size.minDimension * 0.92f
                drawCircle(
                    brush = Brush.radialGradient(
                        colors = listOf(
                            primary.copy(alpha = if (isDark) 0.40f else 0.26f),
                            secondary.copy(alpha = if (isDark) 0.22f else 0.14f),
                            Color.Transparent,
                        ),
                        center = center,
                        radius = auraRadius,
                    ),
                    radius = auraRadius,
                    center = center,
                )
            }
        }
        Box(
            modifier = Modifier
                .size(size)
                .shadow(
                    elevation = if (showAura) 16.dp else 4.dp,
                    shape = tileShape,
                    ambientColor = primary.copy(alpha = 0.35f),
                    spotColor = secondary.copy(alpha = 0.35f),
                )
                .clip(tileShape)
                .background(tileBg)
                .border(
                    width = 1.5.dp,
                    brush = Brush.linearGradient(
                        listOf(primary.copy(alpha = 0.92f), secondary.copy(alpha = 0.85f)),
                    ),
                    shape = tileShape,
                ),
            contentAlignment = Alignment.Center,
        ) {
            Canvas(modifier = Modifier.size(size * 0.68f)) {
                val s = this.size.minDimension / 100f
                val cloudPath = Path().apply {
                    moveTo(26f * s, 66f * s)
                    cubicTo(14f * s, 66f * s, 7f * s, 57f * s, 9f * s, 46f * s)
                    cubicTo(11f * s, 37f * s, 19f * s, 32f * s, 27f * s, 33f * s)
                    cubicTo(31f * s, 20f * s, 45f * s, 14f * s, 58f * s, 18f * s)
                    cubicTo(69f * s, 21f * s, 76f * s, 30f * s, 77f * s, 40f * s)
                    cubicTo(86f * s, 41f * s, 92f * s, 48f * s, 91f * s, 56f * s)
                    cubicTo(90f * s, 62f * s, 84f * s, 66f * s, 76f * s, 66f * s)
                    close()
                }
                drawPath(
                    path = cloudPath,
                    brush = Brush.linearGradient(
                        listOf(primary.copy(alpha = 0.16f), secondary.copy(alpha = 0.14f)),
                    ),
                )
                drawPath(
                    path = cloudPath,
                    color = cloudStroke,
                    style = Stroke(width = 4.2f * s, cap = StrokeCap.Round, join = StrokeJoin.Round),
                )

                val planePath = Path().apply {
                    moveTo(81f * s, 31f * s)
                    lineTo(20f * s, 54f * s)
                    lineTo(42f * s, 61f * s)
                    lineTo(50f * s, 82f * s)
                    lineTo(60f * s, 67f * s)
                    lineTo(75f * s, 78f * s)
                    close()
                }
                drawPath(path = planePath, brush = glyphBrush)

                // Fold highlight crease for depth
                val foldPath = Path().apply {
                    moveTo(81f * s, 31f * s)
                    lineTo(42f * s, 61f * s)
                    lineTo(50f * s, 82f * s)
                    lineTo(54f * s, 64f * s)
                    close()
                }
                drawPath(
                    path = foldPath,
                    color = Color.Black.copy(alpha = 0.22f),
                )
            }
        }
    }
}

/**
 * Primary luminous cyan-to-indigo gradient button matching Midnight Glass mockups.
 */
@Composable
fun MidnightGradientButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    loading: Boolean = false,
    leadingIcon: ImageVector? = null,
    shape: Shape = TgShapes.Large,
) {
    val active = enabled && !loading
    val contentColor = if (active) {
        MaterialTheme.colorScheme.onPrimary
    } else {
        MaterialTheme.colorScheme.onSurfaceVariant
    }
    val bgBrush = if (active) {
        TgGlass.primaryGradientBrush
    } else {
        Brush.linearGradient(
            listOf(
                MaterialTheme.colorScheme.surfaceContainerHighest,
                MaterialTheme.colorScheme.surfaceContainerHighest,
            ),
        )
    }

    Box(
        modifier = modifier
            .heightIn(min = 52.dp)
            .clip(shape)
            .background(bgBrush)
            .border(
                width = 1.dp,
                color = if (active) Color.White.copy(alpha = 0.18f) else MaterialTheme.colorScheme.outlineVariant,
                shape = shape,
            )
            .clickable(enabled = active, role = Role.Button, onClick = onClick)
            .padding(horizontal = 20.dp, vertical = 12.dp),
        contentAlignment = Alignment.Center,
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.Center,
        ) {
            if (loading) {
                CircularProgressIndicator(
                    modifier = Modifier.size(18.dp),
                    strokeWidth = 2.dp,
                    color = contentColor,
                )
                Spacer(Modifier.width(10.dp))
            } else if (leadingIcon != null) {
                Icon(
                    imageVector = leadingIcon,
                    contentDescription = null,
                    tint = contentColor,
                    modifier = Modifier.size(18.dp),
                )
                Spacer(Modifier.width(8.dp))
            }
            Text(
                text = text,
                style = TgTypography.Display.labelLarge,
                fontWeight = FontWeight.SemiBold,
                color = contentColor,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

/**
 * Compact translucent status pill badge with matching hairline border.
 */
@Composable
fun MidnightStatusPill(
    text: String,
    tint: Color,
    modifier: Modifier = Modifier,
    icon: ImageVector? = null,
) {
    Surface(
        modifier = modifier,
        shape = TgShapes.Pill,
        color = tint.copy(alpha = 0.14f),
        border = BorderStroke(1.dp, tint.copy(alpha = 0.34f)),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(5.dp),
        ) {
            if (icon != null) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = tint,
                    modifier = Modifier.size(13.dp),
                )
            }
            Text(
                text = text,
                style = TgTypography.Display.labelSmall,
                color = tint,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}
