package com.vetmpr.mpr.ui.theme

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * VetMPR v4.0 Unified Design System Tokens:
 * - Strict 8-point spatial grid (8 / 16 / 24 / 32 dp)
 * - Four-size typography scale (Small 12sp, Medium 14sp, Large 18sp, Extra Large 24sp)
 * - Consistent layered glass corner radii (8 / 16 / 24 dp)
 */
object Grid {
    val Half = 4.dp      // Hairline / micro icon-label alignment only
    val Unit = 8.dp      // 1x
    val Base = 16.dp     // 2x (standard card padding & section gutters)
    val Wide = 24.dp     // 3x (major vertical rhythm & dialog padding)
    val Section = 32.dp  // 4x (screen-level bottom breathing room)
}

object Radii {
    val Small = 8.dp
    val Medium = 16.dp
    val Large = 24.dp
    val Pill = 999.dp

    val SmallShape = RoundedCornerShape(Small)
    val MediumShape = RoundedCornerShape(Medium)
    val LargeShape = RoundedCornerShape(Large)
    val PillShape = RoundedCornerShape(Pill)
}

object TypeScale {
    val Small = 12.sp      // Secondary labels, badges, captions, hints
    val Medium = 14.sp     // Body text, controls, list items, inputs
    val Large = 18.sp      // Section headings, card titles, key figures
    val ExtraLarge = 24.sp // Main brand title, hero KPIs, lock screen title
}
