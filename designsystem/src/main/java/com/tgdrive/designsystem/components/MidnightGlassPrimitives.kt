package com.tgdrive.designsystem.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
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
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.tgdrive.designsystem.theme.LocalDarkTheme
import com.tgdrive.designsystem.theme.TgColors
import com.tgdrive.designsystem.theme.TgShapes
import com.tgdrive.designsystem.theme.TgTypography

private val DarkBorderBrush: Brush = Brush.verticalGradient(
    listOf(TgColors.GlassBorderTopDark, TgColors.GlassBorderBottomDark),
)
private val LightBorderBrush: Brush = Brush.verticalGradient(
    listOf(TgColors.GlassBorderTopLight, TgColors.GlassBorderBottomLight),
)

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

    val cinemaSurfaceColor: Color = Color(0xC8090F1E)

    val cinemaSurfaceElevatedColor: Color = Color(0xDE0E172A)

    val cinemaBorderBrush: Brush = Brush.verticalGradient(
        listOf(Color(0x3DFFFFFF), Color(0x1494A3B8)),
    )

    val sheetContainerColor: Color
        @Composable get() = if (LocalDarkTheme.current) {
            TgColors.SurfaceContainer
        } else {
            TgColors.LightSurfaceContainer
        }

    val borderBrush: Brush
        @Composable get() = if (LocalDarkTheme.current) DarkBorderBrush else LightBorderBrush

    val primaryGradientBrush: Brush
        @Composable get() {
            val primary = MaterialTheme.colorScheme.primary
            val secondary = MaterialTheme.colorScheme.secondary
            return remember(primary, secondary) {
                Brush.linearGradient(colors = listOf(primary, secondary))
            }
        }

    val warningColor: Color
        @Composable get() = com.tgdrive.designsystem.theme.warningColor(LocalDarkTheme.current)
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

/**
 * Circular gradient progress ring with centered bold tabular label for hero bento cards.
 */
@Composable
fun AuroraProgressRing(
    progress: Float,
    centerLabel: String,
    modifier: Modifier = Modifier,
    size: Dp = 64.dp,
    strokeWidth: Dp = 6.dp,
    trackColor: Color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.30f),
    labelColor: Color = MaterialTheme.colorScheme.onSurface,
) {
    val clamped = progress.coerceIn(0f, 1f)
    val primary = MaterialTheme.colorScheme.primary
    val secondary = MaterialTheme.colorScheme.secondary
    val ringBrush = Brush.linearGradient(colors = listOf(primary, secondary))

    Box(
        modifier = modifier.size(size),
        contentAlignment = Alignment.Center,
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val strokePx = strokeWidth.toPx()
            val stroke = Stroke(width = strokePx, cap = StrokeCap.Round)
            val diameter = minOf(this.size.width, this.size.height) - strokePx
            val topLeft = Offset(
                x = (this.size.width - diameter) / 2f,
                y = (this.size.height - diameter) / 2f,
            )
            val arcSize = androidx.compose.ui.geometry.Size(diameter, diameter)
            drawArc(
                color = trackColor,
                startAngle = 0f,
                sweepAngle = 360f,
                useCenter = false,
                topLeft = topLeft,
                size = arcSize,
                style = stroke,
            )
            if (clamped > 0f) {
                drawArc(
                    brush = ringBrush,
                    startAngle = -90f,
                    sweepAngle = (clamped * 360f).coerceAtLeast(4f),
                    useCenter = false,
                    topLeft = topLeft,
                    size = arcSize,
                    style = stroke,
                )
            }
        }
        Text(
            text = centerLabel,
            style = TgTypography.Display.labelMedium.copy(fontFeatureSettings = "tnum"),
            fontWeight = FontWeight.Bold,
            color = labelColor,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/**
 * Frosted pill segmented tab bar with a luminous cyan-to-secondary active gradient pill.
 */
@Composable
fun AuroraSegmentedTabs(
    labels: List<String>,
    selectedIndex: Int,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    Surface(
        modifier = modifier,
        shape = TgShapes.Pill,
        color = TgGlass.surfaceColor,
        border = BorderStroke(1.dp, TgGlass.borderBrush),
    ) {
        Row(
            modifier = Modifier
                .padding(4.dp)
                .selectableGroup(),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            labels.forEachIndexed { index, label ->
                val selected = index == selectedIndex
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 44.dp)
                        .clip(TgShapes.Pill)
                        .then(
                            if (selected) {
                                Modifier.background(TgGlass.primaryGradientBrush)
                            } else {
                                Modifier.background(Color.Transparent)
                            },
                        )
                        .selectable(
                            selected = selected,
                            role = Role.Tab,
                            onClick = { onSelect(index) },
                        )
                        .padding(horizontal = 8.dp, vertical = 6.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = label,
                        style = TgTypography.Display.labelMedium.copy(fontFeatureSettings = "tnum"),
                        fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                        color = if (selected) {
                            MaterialTheme.colorScheme.onPrimary
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        },
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}

/**
 * Full-width rounded pill progress bar using the Midnight Glass gradient (or a solid status tint).
 */
@Composable
fun AuroraGradientProgressBar(
    progress: Float,
    modifier: Modifier = Modifier,
    height: Dp = 6.dp,
    solidTint: Color? = null,
) {
    val clamped = progress.coerceIn(0f, 1f)
    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(height)
            .clip(TgShapes.Pill)
            .background(MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.28f)),
    ) {
        if (clamped > 0f) {
            val fillModifier = Modifier
                .fillMaxWidth(clamped)
                .fillMaxHeight()
                .clip(TgShapes.Pill)
            Box(
                modifier = if (solidTint != null) {
                    fillModifier.background(solidTint)
                } else {
                    fillModifier.background(TgGlass.primaryGradientBrush)
                },
            )
        }
    }
}

/**
 * Tinted rounded square icon tile used across bento grids, folder covers, and settings rows.
 */
@Composable
fun AuroraIconTile(
    icon: ImageVector,
    tint: Color,
    modifier: Modifier = Modifier,
    size: Dp = 42.dp,
    iconSize: Dp = 20.dp,
    shape: Shape = TgShapes.Large,
) {
    Surface(
        modifier = modifier.size(size),
        shape = shape,
        color = tint.copy(alpha = 0.16f),
        border = BorderStroke(1.dp, tint.copy(alpha = 0.32f)),
    ) {
        Box(contentAlignment = Alignment.Center) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = tint,
                modifier = Modifier.size(iconSize),
            )
        }
    }
}

/**
 * Luminous circular floating action button for Aurora Bento primary creation actions.
 */
@Composable
fun AuroraFloatingActionButton(
    icon: ImageVector,
    contentDescription: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val primary = MaterialTheme.colorScheme.primary
    val secondary = MaterialTheme.colorScheme.secondary
    val shape = CircleShape
    Box(
        modifier = modifier
            .size(56.dp)
            .shadow(
                elevation = 12.dp,
                shape = shape,
                ambientColor = primary.copy(alpha = 0.4f),
                spotColor = secondary.copy(alpha = 0.4f),
            )
            .clip(shape)
            .background(TgGlass.primaryGradientBrush)
            .border(
                width = 1.dp,
                color = Color.White.copy(alpha = 0.18f),
                shape = shape,
            )
            .clickable(role = Role.Button, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = contentDescription,
            tint = MaterialTheme.colorScheme.onPrimary,
            modifier = Modifier.size(26.dp),
        )
    }
}

/**
 * Circular frosted dark-glass icon button for full-bleed black media canvases
 * (VideoPlayerScreen, ImagePlayerScreen, VaultGalleryScreen, ImageViewer, MemoryStoryViewer).
 */
@Composable
fun MidnightCinemaIconButton(
    icon: ImageVector,
    contentDescription: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    tint: Color = Color.White,
    active: Boolean = false,
    enabled: Boolean = true,
) {
    val borderBrush = if (active) {
        Brush.verticalGradient(
            listOf(TgColors.Primary.copy(alpha = 0.85f), TgColors.Secondary.copy(alpha = 0.55f)),
        )
    } else {
        TgGlass.cinemaBorderBrush
    }
    val containerColor = if (active) {
        TgColors.Primary.copy(alpha = 0.24f)
    } else {
        TgGlass.cinemaSurfaceColor
    }
    val effectiveTint = if (enabled) tint else tint.copy(alpha = 0.4f)

    IconButton(
        onClick = onClick,
        enabled = enabled,
        modifier = modifier.size(48.dp),
    ) {
        Surface(
            modifier = Modifier.size(42.dp),
            shape = CircleShape,
            color = containerColor,
            border = BorderStroke(1.dp, borderBrush),
        ) {
            Box(contentAlignment = Alignment.Center) {
                Icon(
                    imageVector = icon,
                    contentDescription = contentDescription,
                    tint = effectiveTint,
                    modifier = Modifier.size(21.dp),
                )
            }
        }
    }
}

/**
 * Frosted dark-glass capsule pill for counters, speed chips, lock hints, and status badges
 * over full-bleed black media canvases.
 */
@Composable
fun MidnightCinemaPill(
    modifier: Modifier = Modifier,
    active: Boolean = false,
    accentColor: Color = TgColors.Primary,
    onClick: (() -> Unit)? = null,
    content: @Composable RowScope.() -> Unit,
) {
    val bgColor = if (active) {
        accentColor.copy(alpha = 0.22f)
    } else {
        TgGlass.cinemaSurfaceColor
    }
    val borderBrush = if (active) {
        Brush.verticalGradient(
            listOf(accentColor.copy(alpha = 0.80f), accentColor.copy(alpha = 0.38f)),
        )
    } else {
        TgGlass.cinemaBorderBrush
    }

    val shape = TgShapes.Pill
    val baseMod = modifier.then(
        if (onClick != null) {
            Modifier
                .heightIn(min = 48.dp)
                .clip(shape)
                .clickable(role = Role.Button, onClick = onClick)
        } else {
            Modifier
        },
    )

    Surface(
        modifier = baseMod,
        shape = shape,
        color = bgColor,
        border = BorderStroke(1.dp, borderBrush),
    ) {
        Row(
            modifier = Modifier.padding(
                horizontal = 12.dp,
                vertical = if (onClick != null) 10.dp else 6.dp,
            ),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally),
            content = content,
        )
    }
}

/**
 * Unified frosted Midnight Glass top bar for document, text, HTML, and archive viewers.
 */
@Composable
fun MidnightViewerTopBar(
    title: String,
    onBack: () -> Unit,
    backContentDescription: String,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    onTitleClick: (() -> Unit)? = null,
    badge: (@Composable () -> Unit)? = null,
    actions: @Composable RowScope.() -> Unit = {},
) {
    Surface(
        modifier = modifier.fillMaxWidth(),
        color = TgGlass.elevatedSurfaceColor,
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .statusBarsPadding()
                    .padding(horizontal = 6.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IconButton(
                    onClick = onBack,
                    modifier = Modifier.size(48.dp),
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                        contentDescription = backContentDescription,
                        tint = MaterialTheme.colorScheme.onSurface,
                    )
                }
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 48.dp)
                        .then(
                            if (onTitleClick != null) {
                                Modifier
                                    .clip(TgShapes.Medium)
                                    .clickable(role = Role.Button, onClick = onTitleClick)
                            } else {
                                Modifier
                            },
                        )
                        .padding(horizontal = 6.dp, vertical = 4.dp),
                    verticalArrangement = Arrangement.Center,
                ) {
                    Text(
                        text = title,
                        style = TgTypography.Display.titleMedium,
                        color = MaterialTheme.colorScheme.onSurface,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (badge != null || !subtitle.isNullOrBlank()) {
                        Spacer(Modifier.height(2.dp))
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            if (badge != null) {
                                badge()
                            }
                            if (!subtitle.isNullOrBlank()) {
                                Text(
                                    text = subtitle,
                                    style = TgTypography.Caption,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                    }
                }
                actions()
            }
            HorizontalDivider(
                thickness = 1.dp,
                color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f),
            )
        }
    }
}

/**
 * Centered frosted Midnight Glass state card for loading, download progress,
 * paused, failed, empty, and error states across viewers and players.
 */
@Composable
fun MidnightGlassStateCard(
    icon: ImageVector,
    title: String,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    tint: Color = MaterialTheme.colorScheme.primary,
    progress: Float? = null,
    indeterminate: Boolean = false,
    actionLabel: String? = null,
    onAction: (() -> Unit)? = null,
    secondaryActionLabel: String? = null,
    onSecondaryAction: (() -> Unit)? = null,
    isDarkCinema: Boolean = false,
) {
    val containerColor = if (isDarkCinema) {
        TgGlass.cinemaSurfaceElevatedColor
    } else {
        TgGlass.surfaceColor
    }
    val borderBrush = if (isDarkCinema) {
        TgGlass.cinemaBorderBrush
    } else {
        TgGlass.borderBrush
    }
    val titleColor = if (isDarkCinema) {
        TgColors.TextPrimary
    } else {
        MaterialTheme.colorScheme.onSurface
    }
    val subtitleColor = if (isDarkCinema) {
        TgColors.TextMuted
    } else {
        MaterialTheme.colorScheme.onSurfaceVariant
    }

    Surface(
        modifier = modifier
            .padding(horizontal = 24.dp)
            .widthIn(min = 240.dp, max = 380.dp)
            .fillMaxWidth(),
        shape = TgShapes.XXLarge,
        color = containerColor,
        border = BorderStroke(1.dp, borderBrush),
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 24.dp, vertical = 22.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            when {
                progress != null -> {
                    val clamped = progress.takeIf { it.isFinite() }?.coerceIn(0f, 1f) ?: 0f
                    Box(contentAlignment = Alignment.Center) {
                        AuroraProgressRing(
                            progress = clamped,
                            centerLabel = "${(clamped * 100).toInt()}%",
                            size = 76.dp,
                            strokeWidth = 6.dp,
                            trackColor = if (isDarkCinema) {
                                Color.White.copy(alpha = 0.16f)
                            } else {
                                MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.30f)
                            },
                            labelColor = titleColor,
                        )
                    }
                }
                indeterminate -> {
                    Box(contentAlignment = Alignment.Center) {
                        AuroraIconTile(
                            icon = icon,
                            tint = tint,
                            size = 56.dp,
                            iconSize = 26.dp,
                            shape = TgShapes.XLarge,
                        )
                        CircularProgressIndicator(
                            modifier = Modifier.size(68.dp),
                            strokeWidth = 2.5.dp,
                            color = tint,
                        )
                    }
                }
                else -> {
                    AuroraIconTile(
                        icon = icon,
                        tint = tint,
                        size = 56.dp,
                        iconSize = 26.dp,
                        shape = TgShapes.XLarge,
                    )
                }
            }
            Text(
                text = title,
                style = TgTypography.Display.titleMedium,
                fontWeight = FontWeight.Bold,
                color = titleColor,
                textAlign = TextAlign.Center,
            )
            if (!subtitle.isNullOrBlank()) {
                Text(
                    text = subtitle,
                    style = TgTypography.Display.bodySmall,
                    color = subtitleColor,
                    textAlign = TextAlign.Center,
                )
            }
            if (progress != null) {
                AuroraGradientProgressBar(
                    progress = progress,
                    height = 6.dp,
                    modifier = Modifier.fillMaxWidth(0.88f),
                )
            }
            if (actionLabel != null && onAction != null) {
                Spacer(Modifier.height(2.dp))
                MidnightGradientButton(
                    text = actionLabel,
                    onClick = onAction,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            if (secondaryActionLabel != null && onSecondaryAction != null) {
                OutlinedButton(
                    onClick = onSecondaryAction,
                    shape = TgShapes.Large,
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 48.dp),
                ) {
                    Text(
                        text = secondaryActionLabel,
                        color = if (isDarkCinema) TgColors.TextPrimary else MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}

/**
 * Unified Midnight Glass header for modal bottom sheets.
 */
@Composable
fun MidnightSheetHeader(
    title: String,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    icon: ImageVector? = null,
    iconTint: Color = MaterialTheme.colorScheme.primary,
    trailing: @Composable RowScope.() -> Unit = {},
) {
    Column(modifier = modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(bottom = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            if (icon != null) {
                AuroraIconTile(
                    icon = icon,
                    tint = iconTint,
                    size = 42.dp,
                    iconSize = 20.dp,
                    shape = TgShapes.Large,
                )
            }
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = title,
                    style = TgTypography.Display.titleLarge,
                    color = MaterialTheme.colorScheme.onSurface,
                    fontWeight = FontWeight.Bold,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                if (!subtitle.isNullOrBlank()) {
                    Text(
                        text = subtitle,
                        style = TgTypography.Caption.copy(fontFeatureSettings = "tnum"),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            trailing()
        }
        HorizontalDivider(
            thickness = 1.dp,
            color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f),
        )
    }
}

