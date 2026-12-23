package com.tgdrive.designsystem.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.unit.dp
import com.tgdrive.designsystem.editorial.EditorialCard
import com.tgdrive.designsystem.theme.LocalDarkTheme
import com.tgdrive.designsystem.theme.TgShapes

/**
 * Frosted Midnight Glass tonal panel with a 1dp specular hairline border.
 * Delegates to [EditorialCard] so legacy callers stay source-compatible.
 */
@Composable
fun GlassPanel(
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    EditorialCard(modifier = modifier, content = content)
}

/**
 * Frosted tonal panel subtly accented toward [tint] with a specular tinted hairline border.
 */
@Composable
fun TintedGlassPanel(
    tint: Color,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    val isDark = LocalDarkTheme.current
    val baseSurface = TgGlass.surfaceColor
    val topBorder = lerp(if (isDark) Color.White.copy(alpha = 0.22f) else Color.White, tint, 0.42f)
    val bottomBorder = lerp(MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f), tint, 0.25f)
    Surface(
        modifier = modifier,
        shape = TgShapes.XLarge,
        color = lerp(baseSurface, tint, if (isDark) 0.11f else 0.07f),
        border = BorderStroke(1.dp, Brush.verticalGradient(listOf(topBorder, bottomBorder))),
        content = content,
    )
}
