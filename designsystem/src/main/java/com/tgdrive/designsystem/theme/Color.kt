package com.tgdrive.designsystem.theme

import androidx.compose.ui.graphics.Color

/**
 * Midnight Glass palette — deep midnight navy (dark) and airy frost (light)
 * tonal ladders with luminous Telegram cyan primary, electric indigo secondary,
 * and emerald strictly reserved for verified/synced/done states.
 */
object TgColors {
    // ── Dark Backgrounds (deep midnight navy tonal ladder) ──
    val Background = Color(0xFF070B14)
    val Surface = Color(0xFF070B14)
    val SurfaceBright = Color(0xFF283958)
    val SurfaceContainer = Color(0xFF101829)
    val SurfaceContainerHigh = Color(0xFF172236)
    val SurfaceContainerHighest = Color(0xFF202F4A)
    val SurfaceContainerLow = Color(0xFF0B111E)
    val SurfaceContainerLowest = Color(0xFF050810)

    // ── Frosted glass surfaces & specular borders ──
    val GlassPanel = Color(0xC20F172A)
    val GlassPanelElevatedDark = Color(0xD6172236)
    val GlassPanelBorder = Color(0xFF24344E)
    val GlassBorderTopDark = Color(0x2EFFFFFF)
    val GlassBorderBottomDark = Color(0x0D94A3B8)

    // ── Ambient aurora radial glow tokens ──
    val AuroraCyanDark = Color(0x3838BDF8)
    val AuroraIndigoDark = Color(0x2E818CF8)
    val AuroraCyanLight = Color(0x280EA5E9)
    val AuroraIndigoLight = Color(0x1F6366F1)

    // ── Cards (backward compat — maps to surface-container) ──
    val Card = SurfaceContainer
    val Border = Color(0xFF334155)

    // ── Dark Accents ──
    val Primary = Color(0xFF38BDF8)            // luminous Telegram cyan
    val OnPrimaryContainerDark = Color(0xFFBAE6FD)
    val PrimaryContainer = OnPrimaryContainerDark // backward-compat alias
    val PrimaryContainerDark = Color(0xFF0C253A)
    val OnPrimary = Color(0xFF041222)
    val Secondary = Color(0xFF818CF8)          // electric indigo
    val OnSecondary = Color(0xFF0B0D2B)
    val SecondaryContainer = Color(0xFF1C2047)
    val SecondaryContainerDark = Color(0xFF1C2047)
    val OnSecondaryContainerDark = Color(0xFFE0E7FF)
    val Tertiary = Color(0xFF34D399)           // emerald — strictly Verified / Synced / Done
    val OnTertiary = Color(0xFF022C22)
    val TertiaryContainer = Color(0xFF34D399)
    val TertiaryContainerDark = Color(0xFF092B22)
    val OnTertiaryContainerDark = Color(0xFFA7F3D0)
    val Error = Color(0xFFF87171)
    val OnError = Color(0xFF3B0A0A)
    val ErrorContainer = Color(0xFF2D1215)
    val OnErrorContainer = Color(0xFFFECACA)
    val Success = Tertiary

    // ── Legacy accent aliases (backward compat) ──
    val AccentBlue = Primary
    val AccentTeal = Tertiary
    val AccentAmber = Color(0xFFFBBF24)
    val ErrorRed = Error

    // ── Dark Text ──
    val TextPrimary = Color(0xFFF1F5F9)
    val TextMuted = Color(0xFF94A3B8)
    val OnSurfaceVariant = Color(0xFF94A3B8)

    // ── Light Palette (airy frost glass tonal ladder, WCAG AA) ──
    val LightBackground = Color(0xFFF0F5FC)
    val LightSurface = Color(0xFFF0F5FC)
    val LightSurfaceContainer = Color(0xFFFFFFFF)
    val LightSurfaceContainerHigh = Color(0xFFE5EEF9)
    val LightSurfaceContainerHighest = Color(0xFFD7E4F4)
    val LightSurfaceContainerLow = Color(0xFFF6F9FE)
    val LightGlassPanel = Color(0xDBFFFFFF)
    val GlassPanelElevatedLight = Color(0xEBFFFFFF)
    val LightGlassPanelBorder = Color(0xFFCEDAEB)
    val GlassBorderTopLight = Color(0xFFFFFFFF)
    val GlassBorderBottomLight = Color(0xFFCBD9EC)
    val LightCard = LightSurfaceContainer
    val LightBorder = Color(0xFF64748B)
    val LightTextPrimary = Color(0xFF0B1526)
    val LightTextMuted = Color(0xFF475569)
    val LightPrimary = Color(0xFF0369A1)
    val LightOnPrimary = Color(0xFFFFFFFF)
    val LightPrimaryContainer = Color(0xFFE0F2FE)
    val LightOnPrimaryContainer = Color(0xFF0C4A6E)
    val LightSecondary = Color(0xFF4F46E5)
    val LightOnSecondary = Color(0xFFFFFFFF)
    val LightSecondaryContainer = Color(0xFFE0E7FF)
    val LightOnSecondaryContainer = Color(0xFF312E81)
    val LightTertiary = Color(0xFF047857)
    val LightOnTertiary = Color(0xFFFFFFFF)
    val LightTertiaryContainer = Color(0xFFD1FAE5)
    val LightOnTertiaryContainer = Color(0xFF065F46)
    val LightError = Color(0xFFB91C1C)
    val LightOnError = Color(0xFFFFFFFF)
    val LightErrorContainer = Color(0xFFFEE2E2)
    val LightOnErrorContainer = Color(0xFF991B1B)

    // ── Theme-aware Warning tokens (WCAG AA on dark and light surfaces) ──
    val WarningDark = Color(0xFFFBBF24)
    val WarningLight = Color(0xFFB45309)
}

fun warningColor(darkTheme: Boolean): Color =
    if (darkTheme) TgColors.WarningDark else TgColors.WarningLight
