package com.vetmpr.mpr.ui.theme

import androidx.compose.ui.graphics.Color

// VetMPR v5.0 — Exclusive Black / Charcoal / Electric Purple Theme (previous theme removed)
val BrandGradientStart = Color(0xFF0F1115)   // Deep Obsidian Black
val BrandGradientMid = Color(0xFF1A1D24)     // Rich Charcoal
val BrandGradientEnd = Color(0xFF7C3AFF)     // Electric Purple Accent

// Primary accent palette (Purple #7C3AFF)
val PurplePrimary = Color(0xFF7C3AFF)
val PurplePrimarySoft = Color(0xFFA78BFA)
val PurpleContainer = Color(0xFF281C47)
val OnPurpleContainer = Color(0xFFEDE9FE)

// Secondary / neutral highlights
val IndigoAccent = Color(0xFF6366F1)
val IndigoContainer = Color(0xFF1E2238)
val OnIndigoContainer = Color(0xFFE0E7FF)

// Status / AI-ready accent (crisp emerald on dark charcoal)
val EmeraldAccent = Color(0xFF34D399)
val EmeraldContainer = Color(0xFF142E24)
val OnEmeraldContainer = Color(0xFFD1FAE5)

// Core Black & Charcoal Surfaces (zero white glare!)
val ObsidianBackground = Color(0xFF0F1115)
val CharcoalSurface = Color(0xFF1A1D24)
val CharcoalSurfaceElevated = Color(0xFF232732)
val CrispOnSurface = Color(0xFFF5F6FA)
val MutedOnSurfaceVariant = Color(0xFFB4B9C9)
val CharcoalOutline = Color(0xFF323746)
val CharcoalOutlineVariant = Color(0xFF262A36)

val AlertRed = Color(0xFFEF4444)
val AlertRedContainer = Color(0xFF3D191E)
val AlertOnRedContainer = Color(0xFFFECACA)

// Semantic Ledger Colors (tuned for Black + Charcoal + Purple readability)
val AiFilledCellLight = Color(0xFF231B3D)
val AiFilledCellBorderLight = Color(0xFF7C3AFF)
val AiFilledCellDark = Color(0xFF231B3D)
val AutoCalcCellLight = Color(0xFF1E2433)
val AutoCalcCellDark = Color(0xFF1E2433)
val OfficialBlueShade = Color(0xFF7C3AFF)
val OfficialGreyShade = Color(0xFF323746)

// Legacy symbol aliases mapped cleanly to Black + Charcoal + Purple so all sheets stay unified
val DarkPrimary = PurplePrimarySoft
val DarkOnPrimary = Color(0xFF110B22)
val DarkPrimaryContainer = PurpleContainer
val DarkOnPrimaryContainer = OnPurpleContainer

val DarkSecondary = Color(0xFFF5B74C)
val DarkOnSecondary = Color(0xFF2B1A00)
val DarkSecondaryContainer = Color(0xFF382A14)
val DarkOnSecondaryContainer = Color(0xFFFDE68A)

val DarkTertiary = EmeraldAccent
val DarkOnTertiary = Color(0xFF062519)
val DarkTertiaryContainer = EmeraldContainer
val DarkOnTertiaryContainer = OnEmeraldContainer

val DarkBackground = ObsidianBackground
val DarkSurface = CharcoalSurface
val DarkSurfaceVariant = CharcoalSurfaceElevated
val DarkOnSurface = CrispOnSurface
val DarkOnSurfaceVariant = MutedOnSurfaceVariant
val DarkOutline = CharcoalOutline
val DarkOutlineVariant = CharcoalOutlineVariant
