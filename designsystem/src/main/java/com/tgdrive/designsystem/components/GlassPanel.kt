package com.tgdrive.designsystem.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.unit.dp
import com.tgdrive.designsystem.editorial.EditorialCard
import com.tgdrive.designsystem.theme.TgShapes

/**
 * Crisp opaque tonal panel with a 1dp hairline border.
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
 * Tonal panel subtly accented toward [tint] with a tinted hairline border.
 */
@Composable
fun TintedGlassPanel(
    tint: Color,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    val baseSurface = MaterialTheme.colorScheme.surfaceContainer
    val baseBorder = MaterialTheme.colorScheme.outlineVariant
    Surface(
        modifier = modifier,
        shape = TgShapes.XLarge,
        color = lerp(baseSurface, tint, 0.08f),
        border = BorderStroke(1.dp, lerp(baseBorder, tint, 0.35f)),
        content = content,
    )
}
