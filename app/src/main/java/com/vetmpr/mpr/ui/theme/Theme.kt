package com.vetmpr.mpr.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.compositionLocalOf

val LocalIsDarkTheme = compositionLocalOf { true }

private val ColorWhite = androidx.compose.ui.graphics.Color(0xFFFFFFFF)

/** Single unified VetMPR v5.0 Theme: Obsidian Black (#0F1115) + Charcoal (#1A1D24) + Purple (#7C3AFF). */
private val BlackCharcoalPurpleScheme = darkColorScheme(
    primary = PurplePrimary,
    onPrimary = ColorWhite,
    primaryContainer = PurpleContainer,
    onPrimaryContainer = OnPurpleContainer,
    secondary = DarkSecondary,
    onSecondary = DarkOnSecondary,
    secondaryContainer = DarkSecondaryContainer,
    onSecondaryContainer = DarkOnSecondaryContainer,
    tertiary = EmeraldAccent,
    onTertiary = DarkOnTertiary,
    tertiaryContainer = EmeraldContainer,
    onTertiaryContainer = OnEmeraldContainer,
    background = ObsidianBackground,
    onBackground = CrispOnSurface,
    surface = CharcoalSurface,
    onSurface = CrispOnSurface,
    surfaceVariant = CharcoalSurfaceElevated,
    onSurfaceVariant = MutedOnSurfaceVariant,
    outline = CharcoalOutline,
    outlineVariant = CharcoalOutlineVariant,
    error = AlertRed,
    errorContainer = AlertRedContainer,
    onErrorContainer = AlertOnRedContainer
)

val VetMprShapes = Shapes(
    extraSmall = Radii.SmallShape,
    small = Radii.SmallShape,
    medium = Radii.MediumShape,
    large = Radii.MediumShape,
    extraLarge = Radii.LargeShape
)

@Composable
fun VetMprTheme(
    darkTheme: Boolean = true,
    content: @Composable () -> Unit
) {
    // Previous theme removed — always render unified Black + Charcoal + Purple theme
    CompositionLocalProvider(LocalIsDarkTheme provides true) {
        MaterialTheme(
            colorScheme = BlackCharcoalPurpleScheme,
            typography = VetMprTypography,
            shapes = VetMprShapes,
            content = content
        )
    }
}
