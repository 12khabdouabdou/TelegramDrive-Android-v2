package com.tgdrive.designsystem.components

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import com.tgdrive.designsystem.editorial.EditorialEmptyState

/** Generic empty-state view delegating to the unified [EditorialEmptyState]. */
@Composable
fun EmptyState(
    icon: ImageVector,
    title: String,
    description: String,
    modifier: Modifier = Modifier,
    actionLabel: String? = null,
    onAction: (() -> Unit)? = null,
) {
    Box(
        modifier = modifier.fillMaxSize(),
        contentAlignment = Alignment.Center,
    ) {
        EditorialEmptyState(
            icon = icon,
            title = title,
            description = description,
            actionLabel = actionLabel,
            onAction = onAction,
        )
    }
}
