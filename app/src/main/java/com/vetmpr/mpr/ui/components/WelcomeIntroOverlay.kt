package com.vetmpr.mpr.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.filled.Analytics
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.VerifiedUser
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.scale
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.vetmpr.mpr.ui.theme.Grid
import com.vetmpr.mpr.ui.theme.Radii
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

/**
 * VetMPR Smooth Brand Launch & "Welcome Back" Entry Choreography:
 * Stage 1: Centered circular S-wave VetMPR emblem appears on deep obsidian/indigo backdrop.
 * Stage 2: Emblem glides left as the crisp "VetMPR" wordmark reveals beside it.
 * Stage 3: Lockup glides up-left into top header as layered vector wave ribbons sweep in,
 *          "Welcome Back" + subtitle slides horizontally from left, and the Charcoal workspace
 *          card rises cleanly from the bottom before transitioning seamlessly into the app.
 */
@Composable
fun WelcomeIntroOverlay(
    onFinished: () -> Unit,
    autoAdvance: Boolean = true
) {
    // 0 = centered icon, 1 = icon+wordmark, 2 = header dock + waves + Welcome Back + bottom sheet
    var stage by remember { mutableIntStateOf(0) }

    val logoAlpha = remember { Animatable(0f) }
    val logoScale = remember { Animatable(0.76f) }
    val dockProgress = remember { Animatable(0f) }
    val wordmarkAlpha = remember { Animatable(0f) }
    val wordmarkOffsetX = remember { Animatable(24f) }
    val autoProgress = remember { Animatable(0f) }

    LaunchedEffect(Unit) {
        // Stage 1: Centered Logo Reveal (0ms -> 550ms)
        launch { logoAlpha.animateTo(1f, tween(420, easing = FastOutSlowInEasing)) }
        logoScale.animateTo(1f, tween(460, easing = FastOutSlowInEasing))
        delay(220)

        // Stage 2: Wordmark reveal beside circle emblem
        stage = 1
        launch { wordmarkAlpha.animateTo(1f, tween(380, easing = FastOutSlowInEasing)) }
        wordmarkOffsetX.animateTo(0f, tween(400, easing = FastOutSlowInEasing))
        delay(420)

        // Stage 3: Lockup glides up-left + waves + Welcome Back slide + Charcoal card rise
        stage = 2
        dockProgress.animateTo(1f, tween(680, easing = FastOutSlowInEasing))

        if (autoAdvance) {
            autoProgress.animateTo(1f, tween(1350, easing = FastOutSlowInEasing))
            onFinished()
        }
    }

    val p = dockProgress.value

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color(0xFF0F1115))
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null
            ) {
                if (stage >= 2) onFinished()
            }
    ) {
        // Top Layered Diagonal Wave Header Canvas (Obsidian Black -> Deep Indigo -> Electric Purple)
        Canvas(modifier = Modifier.fillMaxSize()) {
            val w = size.width
            val h = size.height
            val headerLimit = h * 0.48f

            // Base indigo-purple radial glow behind upper canvas
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(Color(0xFF7C3AFF).copy(alpha = 0.28f), Color.Transparent),
                    center = Offset(w * 0.5f, h * 0.16f),
                    radius = w * 0.88f
                ),
                radius = w * 0.88f,
                center = Offset(w * 0.5f, h * 0.16f)
            )

            if (p > 0.01f) {
                // Wave Layer 1: Deep Indigo sweep
                val wave1 = Path().apply {
                    moveTo(0f, 0f)
                    lineTo(w, 0f)
                    lineTo(w, headerLimit * 0.72f * p)
                    cubicTo(
                        w * 0.68f, headerLimit * 0.96f * p,
                        w * 0.34f, headerLimit * 0.46f * p,
                        0f, headerLimit * 0.84f * p
                    )
                    close()
                }
                drawPath(
                    path = wave1,
                    brush = Brush.linearGradient(
                        colors = listOf(Color(0xFF1F1642), Color(0xFF3E248C))
                    )
                )

                // Wave Layer 2: Electric Purple smooth S-ribbon
                val wave2 = Path().apply {
                    moveTo(0f, headerLimit * 0.54f * p)
                    cubicTo(
                        w * 0.28f, headerLimit * 0.32f * p,
                        w * 0.64f, headerLimit * 0.90f * p,
                        w, headerLimit * 0.58f * p
                    )
                    lineTo(w, headerLimit * 0.92f * p)
                    cubicTo(
                        w * 0.62f, headerLimit * 1.12f * p,
                        w * 0.30f, headerLimit * 0.62f * p,
                        0f, headerLimit * 0.90f * p
                    )
                    close()
                }
                drawPath(
                    path = wave2,
                    brush = Brush.linearGradient(
                        colors = listOf(
                            Color(0xFF7C3AFF).copy(alpha = 0.52f * p),
                            Color(0xFF6366F1).copy(alpha = 0.38f * p)
                        )
                    )
                )

                // Wave Layer 3: Soft Lavender subtle highlight stroke
                val wave3 = Path().apply {
                    moveTo(0f, headerLimit * 0.78f * p)
                    cubicTo(
                        w * 0.36f, headerLimit * 0.52f * p,
                        w * 0.70f, headerLimit * 1.00f * p,
                        w, headerLimit * 0.72f * p
                    )
                }
                drawPath(
                    path = wave3,
                    color = Color(0xFFA78BFA).copy(alpha = 0.45f * p),
                    style = Stroke(width = 2.dp.toPx(), cap = StrokeCap.Round)
                )
            }
        }

        // Animated Brand Lockup: glides from centered Hero -> Top-Left Header Bar
        Box(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .padding(horizontal = Grid.Wide)
        ) {
            // Interpolate vertical position from center (~280.dp down) up to top header (20.dp)
            val lockupTopDp = (260f * (1f - p) + 20f).dp
            val lockupScale = 1.24f - (0.34f * p)
            val centerBias = 1f - p

            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = lockupTopDp)
                    .scale(lockupScale)
            ) {
                if (centerBias > 0.15f) {
                    Spacer(modifier = Modifier.weight(centerBias))
                }
                // S-Wave Bisected Circular VetMPR Emblem (inspired by Duet crisp geometric vector mark)
                VetMprWaveCircleLogo(
                    modifier = Modifier
                        .size(48.dp)
                        .alpha(logoAlpha.value)
                        .scale(logoScale.value)
                )
                if (stage >= 1) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier
                            .offset { IntOffset(wordmarkOffsetX.value.roundToInt(), 0) }
                            .alpha(wordmarkAlpha.value)
                    ) {
                        Text(
                            text = "VetMPR",
                            style = MaterialTheme.typography.headlineMedium.copy(
                                fontWeight = FontWeight.ExtraBold,
                                letterSpacing = (-0.5).sp
                            ),
                            color = Color(0xFFF5F6FA)
                        )
                        Surface(
                            shape = Radii.SmallShape,
                            color = Color(0xFF7C3AFF).copy(alpha = 0.24f),
                            border = BorderStroke(1.dp, Color(0xFFA78BFA).copy(alpha = 0.55f))
                        ) {
                            Text(
                                text = "2025-26",
                                style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                                color = Color(0xFFEDE9FE),
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp)
                            )
                        }
                    }
                }
                if (centerBias > 0.15f) {
                    Spacer(modifier = Modifier.weight(centerBias))
                }
            }

            // Stage 3: Horizontal Slide-In "Welcome Back" + Subtitle over layered waves
            AnimatedVisibility(
                visible = stage >= 2,
                enter = fadeIn(tween(420, delayMillis = 120)) +
                    slideInHorizontally(tween(460, delayMillis = 120, easing = FastOutSlowInEasing)) { -it / 2 },
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .padding(top = 132.dp)
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        text = "Welcome Back",
                        fontSize = 30.sp,
                        lineHeight = 36.sp,
                        fontWeight = FontWeight.ExtraBold,
                        letterSpacing = (-0.5).sp,
                        color = Color(0xFFFFFFFF)
                    )
                    Text(
                        text = "Pick up right where you left off · राजस्थान पशुपालन MPR",
                        style = MaterialTheme.typography.bodyMedium,
                        color = Color(0xFFD6DAF0)
                    )
                }
            }
        }

        // Stage 3: Rising Charcoal (#1A1D24) Workspace Card Sheet from bottom
        AnimatedVisibility(
            visible = stage >= 2,
            enter = fadeIn(tween(380)) +
                slideInVertically(tween(520, easing = FastOutSlowInEasing)) { it / 2 },
            modifier = Modifier.align(Alignment.BottomCenter)
        ) {
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
                color = Color(0xFF1A1D24),
                border = BorderStroke(1.dp, Color(0xFF2E3342)),
                shadowElevation = 12.dp
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = Grid.Wide, vertical = Grid.Section),
                    verticalArrangement = Arrangement.spacedBy(Grid.Base)
                ) {
                    Text(
                        text = "वर्कस्पेस तैयार है (Ready to Launch)",
                        style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
                        color = Color(0xFFF3F4F6)
                    )

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(Grid.Unit)
                    ) {
                        IntroFeaturePill(
                            icon = Icons.Default.Analytics,
                            label = "4 प्रपत्र + टोटल",
                            modifier = Modifier.weight(1f)
                        )
                        IntroFeaturePill(
                            icon = Icons.Default.AutoAwesome,
                            label = "Photo AI रीडर",
                            modifier = Modifier.weight(1f)
                        )
                        IntroFeaturePill(
                            icon = Icons.Default.VerifiedUser,
                            label = "मासिक रिकॉर्ड",
                            modifier = Modifier.weight(1f)
                        )
                    }

                    Button(
                        onClick = onFinished,
                        shape = Radii.MediumShape,
                        colors = ButtonDefaults.buttonColors(
                            containerColor = Color(0xFF7C3AFF),
                            contentColor = Color.White
                        ),
                        contentPadding = PaddingValues(vertical = 14.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            text = "Enter VetMPR Workspace",
                            style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Bold)
                        )
                        Spacer(modifier = Modifier.width(Grid.Unit))
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.ArrowForward,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp)
                        )
                    }

                    if (autoAdvance) {
                        LinearProgressIndicator(
                            progress = { autoProgress.value },
                            color = Color(0xFF7C3AFF),
                            trackColor = Color(0xFF252935),
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(3.dp)
                        )
                    }
                }
            }
        }
    }
}

/**
 * Clean geometric circle emblem bisected by a sleek diagonal S-curve ribbon + crisp chevron V mark.
 */
@Composable
fun VetMprWaveCircleLogo(modifier: Modifier = Modifier) {
    Canvas(modifier = modifier) {
        val w = size.width
        val h = size.height
        val r = minOf(w, h) / 2f

        // Outer circular crisp badge
        drawCircle(
            brush = Brush.linearGradient(
                colors = listOf(Color(0xFFFFFFFF), Color(0xFFE9E4FF))
            ),
            radius = r
        )

        val circleClip = Path().apply {
            addOval(androidx.compose.ui.geometry.Rect(0f, 0f, w, h))
        }

        // Diagonal S-curve ribbon clipped cleanly inside the circular emblem
        clipPath(circleClip) {
            val ribbon = Path().apply {
                moveTo(0f, h * 0.72f)
                cubicTo(w * 0.34f, h * 0.78f, w * 0.42f, h * 0.22f, w, h * 0.26f)
                lineTo(w, h * 0.46f)
                cubicTo(w * 0.56f, h * 0.42f, w * 0.46f, h * 0.96f, 0f, h * 0.88f)
                close()
            }
            drawPath(
                path = ribbon,
                brush = Brush.linearGradient(
                    colors = listOf(Color(0xFF4F46E5), Color(0xFF7C3AFF))
                )
            )
        }

        // Inner crisp 'V' geometric stroke for VetMPR
        val chevron = Path().apply {
            moveTo(w * 0.32f, h * 0.34f)
            lineTo(w * 0.50f, h * 0.66f)
            lineTo(w * 0.68f, h * 0.34f)
        }
        drawPath(
            path = chevron,
            color = Color(0xFF1A1D24),
            style = Stroke(width = w * 0.09f, cap = StrokeCap.Round, join = StrokeJoin.Round)
        )
    }
}

@Composable
private fun IntroFeaturePill(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String,
    modifier: Modifier = Modifier
) {
    Surface(
        modifier = modifier,
        shape = Radii.SmallShape,
        color = Color(0xFF232732),
        border = BorderStroke(1.dp, Color(0xFF323746))
    ) {
        Column(
            modifier = Modifier.padding(vertical = 10.dp, horizontal = 8.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = Color(0xFFB79EFF),
                modifier = Modifier.size(18.dp)
            )
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                color = Color(0xFFD1D5DB),
                maxLines = 1
            )
        }
    }
}
