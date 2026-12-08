package com.tgdrive.designsystem.theme

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color

@Composable
fun TelegramDriveTheme(
    darkTheme: Boolean = true,
    content: @Composable () -> Unit,
) {
    val base = if (darkTheme) DarkColorScheme else LightColorScheme
    val spec = tween<Color>(durationMillis = 300)

    val colors = base.copy(
        background = animateColorAsState(base.background, spec, label = "bg").value,
        surface = animateColorAsState(base.surface, spec, label = "sf").value,
        surfaceVariant = animateColorAsState(base.surfaceVariant, spec, label = "sv").value,
        surfaceContainer = animateColorAsState(base.surfaceContainer, spec, label = "sc").value,
        surfaceContainerHigh = animateColorAsState(base.surfaceContainerHigh, spec, label = "sch").value,
        surfaceContainerHighest = animateColorAsState(base.surfaceContainerHighest, spec, label = "sche").value,
        surfaceContainerLow = animateColorAsState(base.surfaceContainerLow, spec, label = "scl").value,
        surfaceContainerLowest = animateColorAsState(base.surfaceContainerLowest, spec, label = "sclw").value,
        primary = animateColorAsState(base.primary, spec, label = "p").value,
        onPrimary = animateColorAsState(base.onPrimary, spec, label = "op").value,
        primaryContainer = animateColorAsState(base.primaryContainer, spec, label = "pc").value,
        onPrimaryContainer = animateColorAsState(base.onPrimaryContainer, spec, label = "opc").value,
        secondary = animateColorAsState(base.secondary, spec, label = "s").value,
        onSecondary = animateColorAsState(base.onSecondary, spec, label = "os").value,
        secondaryContainer = animateColorAsState(base.secondaryContainer, spec, label = "sc2").value,
        onSecondaryContainer = animateColorAsState(base.onSecondaryContainer, spec, label = "osc").value,
        tertiary = animateColorAsState(base.tertiary, spec, label = "t").value,
        onTertiary = animateColorAsState(base.onTertiary, spec, label = "ot").value,
        tertiaryContainer = animateColorAsState(base.tertiaryContainer, spec, label = "tc").value,
        onTertiaryContainer = animateColorAsState(base.onTertiaryContainer, spec, label = "otc").value,
        error = animateColorAsState(base.error, spec, label = "err").value,
        onError = animateColorAsState(base.onError, spec, label = "oerr").value,
        errorContainer = animateColorAsState(base.errorContainer, spec, label = "errc").value,
        onErrorContainer = animateColorAsState(base.onErrorContainer, spec, label = "oerrc").value,
        onBackground = animateColorAsState(base.onBackground, spec, label = "obg").value,
        onSurface = animateColorAsState(base.onSurface, spec, label = "osf").value,
        onSurfaceVariant = animateColorAsState(base.onSurfaceVariant, spec, label = "osv").value,
        outline = animateColorAsState(base.outline, spec, label = "o").value,
        outlineVariant = animateColorAsState(base.outlineVariant, spec, label = "ov").value,
    )

    CompositionLocalProvider(LocalDarkTheme provides darkTheme) {
        MaterialTheme(
            colorScheme = colors,
            typography = TgTypography.Display,
            shapes = TgShapes.MaterialShapes,
            content = content,
        )
    }
}

private val DarkColorScheme = darkColorScheme(
    primary = TgColors.Primary,
    onPrimary = TgColors.OnPrimary,
    primaryContainer = TgColors.PrimaryContainerDark,
    onPrimaryContainer = TgColors.PrimaryContainer,
    secondary = TgColors.Secondary,
    onSecondary = TgColors.OnSecondary,
    secondaryContainer = TgColors.SecondaryContainerDark,
    onSecondaryContainer = TgColors.OnSecondaryContainerDark,
    tertiary = TgColors.Tertiary,
    onTertiary = TgColors.OnTertiary,
    tertiaryContainer = TgColors.TertiaryContainerDark,
    onTertiaryContainer = TgColors.OnTertiaryContainerDark,
    background = TgColors.Background,
    onBackground = TgColors.TextPrimary,
    surface = TgColors.Surface,
    onSurface = TgColors.TextPrimary,
    surfaceVariant = TgColors.SurfaceContainerHigh,
    onSurfaceVariant = TgColors.TextMuted,
    surfaceContainer = TgColors.SurfaceContainer,
    surfaceContainerHigh = TgColors.SurfaceContainerHigh,
    surfaceContainerHighest = TgColors.SurfaceContainerHighest,
    surfaceContainerLow = TgColors.SurfaceContainerLow,
    surfaceContainerLowest = TgColors.SurfaceContainerLowest,
    error = TgColors.Error,
    onError = TgColors.OnError,
    errorContainer = TgColors.ErrorContainer,
    onErrorContainer = TgColors.OnErrorContainer,
    outline = TgColors.Border,
    outlineVariant = TgColors.GlassPanelBorder,
)

private val LightColorScheme = lightColorScheme(
    primary = TgColors.LightPrimary,
    onPrimary = TgColors.LightOnPrimary,
    primaryContainer = TgColors.LightPrimaryContainer,
    onPrimaryContainer = TgColors.LightOnPrimaryContainer,
    secondary = TgColors.LightSecondary,
    onSecondary = TgColors.LightOnSecondary,
    secondaryContainer = TgColors.LightSecondaryContainer,
    onSecondaryContainer = TgColors.LightOnSecondaryContainer,
    tertiary = TgColors.LightTertiary,
    onTertiary = TgColors.LightOnTertiary,
    tertiaryContainer = TgColors.LightTertiaryContainer,
    onTertiaryContainer = TgColors.LightOnTertiaryContainer,
    background = TgColors.LightBackground,
    onBackground = TgColors.LightTextPrimary,
    surface = TgColors.LightSurface,
    onSurface = TgColors.LightTextPrimary,
    surfaceVariant = TgColors.LightSurfaceContainerHigh,
    onSurfaceVariant = TgColors.LightTextMuted,
    surfaceContainer = TgColors.LightSurfaceContainer,
    surfaceContainerHigh = TgColors.LightSurfaceContainerHigh,
    surfaceContainerHighest = TgColors.LightSurfaceContainerHighest,
    surfaceContainerLow = TgColors.LightSurfaceContainerLow,
    surfaceContainerLowest = TgColors.LightSurfaceContainer,
    error = TgColors.LightError,
    onError = TgColors.LightOnError,
    errorContainer = TgColors.LightErrorContainer,
    onErrorContainer = TgColors.LightOnErrorContainer,
    outline = TgColors.LightBorder,
    outlineVariant = TgColors.LightGlassPanelBorder,
)

val LocalDarkTheme = staticCompositionLocalOf { true }
