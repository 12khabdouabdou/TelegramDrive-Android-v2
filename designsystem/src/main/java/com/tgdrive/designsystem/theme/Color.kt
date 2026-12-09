package com.tgdrive.designsystem.theme

import androidx.compose.ui.graphics.Color

/**
 * Obsidian & Amber Editorial Precision palette — single cool-obsidian /
 * crisp-alabaster neutral tonal family with one locked warm amber accent.
 * Semantic tertiary (emerald) is strictly reserved for verified/synced/done states.
 */
object TgColors {
    // ── Dark Backgrounds (cool obsidian neutral tonal ladder) ──
    val Background = Color(0xFF0A0E14)
    val Surface = Color(0xFF0A0E14)
    val SurfaceBright = Color(0xFF232D3B)
    val SurfaceContainer = Color(0xFF121821)
    val SurfaceContainerHigh = Color(0xFF1A222E)
    val SurfaceContainerHighest = Color(0xFF232D3B)
    val SurfaceContainerLow = Color(0xFF0E131B)
    val SurfaceContainerLowest = Color(0xFF070A0F)

    // ── Tonal surfaces (opaque replacement for legacy glassmorphism tokens) ──
    val GlassPanel = SurfaceContainer
    val GlassPanelBorder = Color(0xFF232D3B)

    // ── Cards (backward compat — maps to surface-container) ──
    val Card = SurfaceContainer
    val Border = Color(0xFF334155)

    // ── Dark Accents ──
    val Primary = Color(0xFFF5A623)            // warm amber — signature primary accent
    val OnPrimaryContainerDark = Color(0xFFFFD17A)
    val PrimaryContainer = OnPrimaryContainerDark // backward-compat alias
    val PrimaryContainerDark = Color(0xFF2B200D)
    val OnPrimary = Color(0xFF1A1100)
    val Secondary = Color(0xFF94A3B8)          // quiet slate — subdued secondary
    val OnSecondary = Color(0xFF0F172A)
    val SecondaryContainer = Color(0xFF334155)
    val SecondaryContainerDark = Color(0xFF1E293B)
    val OnSecondaryContainerDark = Color(0xFFE2E8F0)
    val Tertiary = Color(0xFF10B981)           // emerald — strictly Verified / Synced / Done
    val OnTertiary = Color(0xFF022C22)
    val TertiaryContainer = Color(0xFF34D399)
    val TertiaryContainerDark = Color(0xFF0B2921)
    val OnTertiaryContainerDark = Color(0xFF6EE7B7)
    val Error = Color(0xFFF87171)
    val OnError = Color(0xFF3B0A0A)
    val ErrorContainer = Color(0xFF2D1215)
    val OnErrorContainer = Color(0xFFFECACA)
    val Success = Tertiary

    // ── Legacy accent aliases (backward compat) ──
    val AccentBlue = Secondary
    val AccentTeal = Tertiary
    val AccentAmber = Primary
    val ErrorRed = Error

    // ── Dark Text ──
    val TextPrimary = Color(0xFFF1F5F9)
    val TextMuted = Color(0xFF94A3B8)
    val OnSurfaceVariant = Color(0xFF94A3B8)

    // ── Light Palette (cool alabaster neutral tonal ladder, WCAG AA) ──
    val LightBackground = Color(0xFFF6F8FB)
    val LightSurface = Color(0xFFF6F8FB)
    val LightSurfaceContainer = Color(0xFFFFFFFF)
    val LightSurfaceContainerHigh = Color(0xFFEDF1F7)
    val LightSurfaceContainerHighest = Color(0xFFE2E8F0)
    val LightSurfaceContainerLow = Color(0xFFF1F5F9)
    val LightGlassPanel = LightSurfaceContainer
    val LightGlassPanelBorder = Color(0xFFDCE3ED)
    val LightCard = LightSurfaceContainer
    val LightBorder = Color(0xFF94A3B8)
    val LightTextPrimary = Color(0xFF0F172A)
    val LightTextMuted = Color(0xFF475569)
    val LightPrimary = Color(0xFFD97706)
    val LightOnPrimary = Color(0xFFFFFFFF)
    val LightPrimaryContainer = Color(0xFFFEF3C7)
    val LightOnPrimaryContainer = Color(0xFF78350F)
    val LightSecondary = Color(0xFF475569)
    val LightOnSecondary = Color(0xFFFFFFFF)
    val LightSecondaryContainer = Color(0xFFE2E8F0)
    val LightOnSecondaryContainer = Color(0xFF1E293B)
    val LightTertiary = Color(0xFF059669)
    val LightOnTertiary = Color(0xFFFFFFFF)
    val LightTertiaryContainer = Color(0xFFD1FAE5)
    val LightOnTertiaryContainer = Color(0xFF065F46)
    val LightError = Color(0xFFDC2626)
    val LightOnError = Color(0xFFFFFFFF)
    val LightErrorContainer = Color(0xFFFEE2E2)
    val LightOnErrorContainer = Color(0xFF991B1B)
}
