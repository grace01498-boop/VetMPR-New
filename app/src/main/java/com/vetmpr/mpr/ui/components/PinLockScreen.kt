package com.vetmpr.mpr.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Backspace
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.vetmpr.mpr.data.AuditCategory
import com.vetmpr.mpr.data.AuditLogStore
import com.vetmpr.mpr.security.AppLockManager
import com.vetmpr.mpr.ui.theme.BrandGradientEnd
import com.vetmpr.mpr.ui.theme.BrandGradientStart
import com.vetmpr.mpr.ui.theme.Grid
import com.vetmpr.mpr.ui.theme.Radii
import kotlinx.coroutines.delay

/** Optional PIN Lock screen backed by salted PBKDF2-SHA256 hash and exponential lockout. */
@Composable
fun PinLockScreen(
    onUnlocked: () -> Unit
) {
    val ctx = LocalContext.current
    var entered by remember { mutableStateOf("") }
    var errorMsg by remember { mutableStateOf("") }
    var lockoutSec by remember { mutableStateOf(AppLockManager.remainingLockoutSeconds(ctx)) }

    LaunchedEffect(lockoutSec) {
        if (lockoutSec > 0L) {
            delay(1000L)
            lockoutSec = AppLockManager.remainingLockoutSeconds(ctx)
            if (lockoutSec == 0L) errorMsg = ""
        }
    }

    val attemptUnlock: () -> Unit = {
        if (lockoutSec > 0L) {
            errorMsg = "बहुत गलत प्रयास — कृपया ${lockoutSec} सेकंड प्रतीक्षा करें।"
        } else if (AppLockManager.verifyPin(ctx, entered)) {
            AuditLogStore.log(ctx, AuditCategory.SECURITY, "App unlocked via PIN")
            onUnlocked()
        } else {
            entered = ""
            lockoutSec = AppLockManager.remainingLockoutSeconds(ctx)
            errorMsg = if (lockoutSec > 0L) {
                AuditLogStore.log(ctx, AuditCategory.SECURITY, "PIN lockout triggered", "${lockoutSec}s")
                "बहुत गलत प्रयास — ${lockoutSec}s के लिए लॉक।"
            } else {
                "गलत PIN — दोबारा कोशिश करें।"
            }
        }
    }

    AmbientGlowBackground {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(Grid.Wide),
            contentAlignment = Alignment.Center
        ) {
            GlassCard(
                modifier = Modifier.widthIn(max = 380.dp),
                cornerRadius = Radii.Large,
                glowAccent = BrandGradientEnd,
                contentPadding = Grid.Wide,
                elevation = 6.dp
            ) {
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Box(
                        modifier = Modifier
                            .size(64.dp)
                            .clip(CircleShape)
                            .background(Brush.linearGradient(listOf(BrandGradientStart, BrandGradientEnd))),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = Icons.Default.Lock,
                            contentDescription = "Locked",
                            tint = Color.White,
                            modifier = Modifier.size(32.dp)
                        )
                    }
                    Spacer(modifier = Modifier.height(Grid.Base))
                    Text(
                        text = "Vet MPR लॉक है",
                        style = MaterialTheme.typography.headlineMedium,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Spacer(modifier = Modifier.height(Grid.Unit))
                    Text(
                        text = "अपना 4–6 अंकों का PIN दर्ज करें",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        textAlign = TextAlign.Center
                    )
                    Spacer(modifier = Modifier.height(Grid.Wide))

                    // PIN dots (8-pt rhythm)
                    Row(horizontalArrangement = Arrangement.spacedBy(Grid.Base)) {
                        repeat(6) { idx ->
                            val filled = idx < entered.length
                            Box(
                                modifier = Modifier
                                    .size(16.dp)
                                    .clip(CircleShape)
                                    .background(
                                        if (filled) MaterialTheme.colorScheme.primary
                                        else MaterialTheme.colorScheme.outlineVariant
                                    )
                            )
                        }
                    }
                    Spacer(modifier = Modifier.height(Grid.Base))
                    if (errorMsg.isNotEmpty()) {
                        Text(
                            text = errorMsg,
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.error,
                            textAlign = TextAlign.Center
                        )
                    } else {
                        Spacer(modifier = Modifier.height(Grid.Base))
                    }
                    Spacer(modifier = Modifier.height(Grid.Base))

                    // Frosted Numeric Keypad
                    val rows = listOf(
                        listOf("1", "2", "3"),
                        listOf("4", "5", "6"),
                        listOf("7", "8", "9"),
                        listOf("OK", "0", "DEL")
                    )
                    Column(verticalArrangement = Arrangement.spacedBy(Grid.Unit)) {
                        rows.forEach { row ->
                            Row(horizontalArrangement = Arrangement.spacedBy(Grid.Base)) {
                                row.forEach { key ->
                                    val isOk = key == "OK"
                                    Surface(
                                        shape = Radii.MediumShape,
                                        color = if (isOk) {
                                            MaterialTheme.colorScheme.primary
                                        } else {
                                            MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.72f)
                                        },
                                        border = if (isOk) null else BorderStroke(
                                            1.dp,
                                            MaterialTheme.colorScheme.outlineVariant
                                        ),
                                        shadowElevation = if (isOk) 4.dp else 0.dp,
                                        onClick = {
                                            if (lockoutSec > 0L) return@Surface
                                            when (key) {
                                                "DEL" -> if (entered.isNotEmpty()) entered = entered.dropLast(1)
                                                "OK" -> if (entered.length >= 4) attemptUnlock()
                                                else -> {
                                                    if (entered.length < 6) {
                                                        entered += key
                                                        errorMsg = ""
                                                    }
                                                }
                                            }
                                        },
                                        modifier = Modifier.size(width = 72.dp, height = 56.dp)
                                    ) {
                                        Box(contentAlignment = Alignment.Center) {
                                            if (key == "DEL") {
                                                Icon(
                                                    imageVector = Icons.AutoMirrored.Filled.Backspace,
                                                    contentDescription = "Backspace",
                                                    tint = MaterialTheme.colorScheme.onSurfaceVariant
                                                )
                                            } else {
                                                Text(
                                                    text = key,
                                                    style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.Bold),
                                                    color = if (isOk) MaterialTheme.colorScheme.onPrimary
                                                    else MaterialTheme.colorScheme.onSurface
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
