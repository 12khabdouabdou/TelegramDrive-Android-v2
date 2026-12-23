package com.tgdrive.designsystem.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.staticCompositionLocalOf

@Composable
fun TelegramDriveTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    content: @Composable () -> Unit,
) {
    val colors = if (darkTheme) DarkColorScheme else LightColorScheme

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
    onPrimaryContainer = TgColors.OnPrimaryContainerDark,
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
    surfaceBright = TgColors.SurfaceBright,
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
    surfaceBright = TgColors.LightSurfaceContainerHighest,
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
