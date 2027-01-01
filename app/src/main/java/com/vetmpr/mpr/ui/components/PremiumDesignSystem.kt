package com.vetmpr.mpr.ui.components

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.vetmpr.mpr.model.MprKpiSummary
import com.vetmpr.mpr.ui.theme.BrandGradientEnd
import com.vetmpr.mpr.ui.theme.BrandGradientMid
import com.vetmpr.mpr.ui.theme.BrandGradientStart
import com.vetmpr.mpr.ui.theme.Grid
import com.vetmpr.mpr.ui.theme.LocalIsDarkTheme
import com.vetmpr.mpr.ui.theme.Radii
import com.vetmpr.mpr.ui.theme.TabularTotalTextStyle

/**
 * Ambient Lighting backdrop (soft radial glows layered over theme background).
 * Lightweight Canvas rendering — smooth 60fps on every Android device (minSdk 24+).
 */
@Composable
fun AmbientGlowBackground(
    modifier: Modifier = Modifier,
    content: @Composable BoxScope.() -> Unit
) {
    val dark = LocalIsDarkTheme.current
    val baseBg = MaterialTheme.colorScheme.background
    val glowPurple = Color(0xFF7C3AFF).copy(alpha = 0.22f)
    val glowIndigo = Color(0xFF4F46E5).copy(alpha = 0.16f)
    val glowViolet = Color(0xFF9333EA).copy(alpha = 0.12f)

    Box(modifier = modifier.fillMaxSize().background(baseBg)) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val w = size.width
            val h = size.height
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(glowPurple, Color.Transparent),
                    center = Offset(w * 0.12f, h * 0.06f),
                    radius = w * 0.72f
                ),
                radius = w * 0.72f,
                center = Offset(w * 0.12f, h * 0.06f)
            )
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(glowIndigo, Color.Transparent),
                    center = Offset(w * 0.92f, h * 0.28f),
                    radius = w * 0.64f
                ),
                radius = w * 0.64f,
                center = Offset(w * 0.92f, h * 0.28f)
            )
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(glowViolet, Color.Transparent),
                    center = Offset(w * 0.35f, h * 0.85f),
                    radius = w * 0.68f
                ),
                radius = w * 0.68f,
                center = Offset(w * 0.35f, h * 0.85f)
            )
        }
        content()
    }
}

/**
 * Layered Glassmorphism card container (Charcoal #1A1D24 frosted fill + subtle purple hairline border).
 */
@Composable
fun GlassCard(
    modifier: Modifier = Modifier,
    cornerRadius: Dp = Radii.Medium,
    glowAccent: Color? = null,
    contentPadding: Dp = Grid.Base,
    elevation: Dp = 4.dp,
    content: @Composable ColumnScope.() -> Unit
) {
    val fillColor = MaterialTheme.colorScheme.surface.copy(alpha = 0.94f)
    val accent = glowAccent ?: Color(0xFF7C3AFF)
    val borderBrush = Brush.linearGradient(
        colors = listOf(
            accent.copy(alpha = 0.42f),
            MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.85f),
            accent.copy(alpha = 0.18f)
        )
    )
    val shape = androidx.compose.foundation.shape.RoundedCornerShape(cornerRadius)
    Surface(
        modifier = modifier
            .fillMaxWidth()
            .border(BorderStroke(1.dp, borderBrush), shape),
        shape = shape,
        color = fillColor,
        shadowElevation = elevation
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(contentPadding),
            content = content
        )
    }
}

/** Compact frosted pill badge used in headers, KPI cards, and dashboard insights. */
@Composable
fun GlassPill(
    text: String,
    accentColor: Color = Color(0xFFA78BFA),
    showDot: Boolean = false,
    modifier: Modifier = Modifier
) {
    Surface(
        modifier = modifier,
        shape = Radii.PillShape,
        color = accentColor.copy(alpha = 0.16f),
        border = BorderStroke(1.dp, accentColor.copy(alpha = 0.36f))
    ) {
        Row(
            modifier = Modifier.padding(horizontal = Grid.Unit, vertical = Grid.Half),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(Grid.Half)
        ) {
            if (showDot) {
                Box(
                    modifier = Modifier
                        .size(Grid.Unit)
                        .clip(CircleShape)
                        .background(accentColor)
                )
            }
            Text(
                text = text,
                style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                color = accentColor,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

/**
 * Live 4-Proforma visual overview bar dashboard (animated Compose Canvas bars).
 */
@Composable
fun ProformaActivityOverviewCard(
    kpi: MprKpiSummary,
    modifier: Modifier = Modifier
) {
    fun parseVal(s: String): Float = s.replace(",", "").replace("₹", "").trim().toFloatOrNull() ?: 0f
    val treat = parseVal(kpi.treatedTotalMonth)
    val vacc = parseVal(kpi.vaccinationsMonth)
    val conv = parseVal(kpi.conventionalAiMonth)
    val ss = parseVal(kpi.sexSortedAiMonth)
    val maxVal = maxOf(treat, vacc, conv, ss, 1f)
    val totalActivities = (treat + vacc + conv + ss).toInt()

    val items = listOf(
        Triple("1. उपचार", treat, Color(0xFF7C3AFF)),      // Electric Purple
        Triple("2. टीकाकरण", vacc, Color(0xFF34D399)),     // Crisp Emerald
        Triple("3. कन्वेंशन", conv, Color(0xFF818CF8)),    // Soft Indigo
        Triple("4. सेक्स सॉर्ट", ss, Color(0xFFC084FC))    // Vibrant Violet
    )

    GlassCard(
        modifier = modifier,
        cornerRadius = Radii.Medium,
        glowAccent = Color(0xFF7C3AFF),
        contentPadding = Grid.Base,
        elevation = 4.dp
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(
                text = "मासिक प्रगति सारांश (4 प्रपत्र)",
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.onSurface
            )
            GlassPill(
                text = "कुल: $totalActivities",
                accentColor = MaterialTheme.colorScheme.primary
            )
        }
        Spacer(modifier = Modifier.height(Grid.Unit))
        Column(verticalArrangement = Arrangement.spacedBy(Grid.Unit)) {
            items.forEach { (label, value, color) ->
                val targetRatio = (value / maxVal).coerceIn(0f, 1f)
                val animatedRatio by animateFloatAsState(
                    targetValue = targetRatio,
                    animationSpec = tween(durationMillis = 520),
                    label = "bar_$label"
                )
                val trackColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.7f)
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(Grid.Unit)
                ) {
                    Text(
                        text = label,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        modifier = Modifier.weight(0.32f)
                    )
                    Canvas(
                        modifier = Modifier
                            .weight(0.52f)
                            .height(Grid.Unit)
                    ) {
                        val radius = CornerRadius(size.height / 2f, size.height / 2f)
                        drawRoundRect(color = trackColor, cornerRadius = radius)
                        if (animatedRatio > 0f) {
                            drawRoundRect(
                                brush = Brush.horizontalGradient(
                                    colors = listOf(color.copy(alpha = 0.78f), color)
                                ),
                                size = Size(size.width * animatedRatio.coerceAtLeast(0.03f), size.height),
                                cornerRadius = radius
                            )
                        }
                    }
                    Text(
                        text = value.toInt().toString(),
                        style = TabularTotalTextStyle,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        modifier = Modifier.weight(0.16f)
                    )
                }
            }
        }
    }
}
