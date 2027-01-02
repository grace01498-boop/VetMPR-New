package com.vetmpr.mpr.ui.components

import android.content.Intent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Analytics
import androidx.compose.material.icons.filled.Backup
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Restore
import androidx.compose.material.icons.filled.Save
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Security
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.UploadFile
import androidx.compose.material.icons.filled.VerifiedUser
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.core.content.FileProvider
import com.vetmpr.mpr.BuildConfig
import com.vetmpr.mpr.data.ArchiveBackupStore
import com.vetmpr.mpr.data.ArchivedMonth
import com.vetmpr.mpr.data.AuditCategory
import com.vetmpr.mpr.data.AuditLogStore
import com.vetmpr.mpr.data.BackupImportResult
import com.vetmpr.mpr.data.GeminiKeyStore
import com.vetmpr.mpr.data.GeminiPhotoReader
import com.vetmpr.mpr.data.NetworkMonitor
import com.vetmpr.mpr.domain.MprCalculator
import com.vetmpr.mpr.model.MprFieldLabels
import com.vetmpr.mpr.model.MprSheet
import com.vetmpr.mpr.security.AppLockManager
import com.vetmpr.mpr.ui.theme.TabularTotalTextStyle
import com.vetmpr.mpr.ui.theme.ThemeMode
import kotlinx.coroutines.delay

/**
 * Full-screen Enterprise System Hub keeping the main Photo-Only workspace clean:
 *  - Analytics: live Canvas Bar Chart + Species Donut + Completion progress bars
 *  - Search: debounced (200ms) global search across all 4 proformas with inline jump/edit
 *  - Backup & Archive: SHA-256 verified snapshots, soft-delete/restore, JSON export/import, CSV
 *  - Security & Health: Theme (System/Light/Dark), PBKDF2 PIN Lock, AI latency/circuit breaker,
 *    AES-256-GCM encryption indicator, redacted Audit Log & Crash Report viewer.
 */
@Composable
fun SystemHubDialog(
    computedCells: Map<String, String>,
    editableCells: Map<String, String>,
    aiFilledKeys: Set<String>,
    filledCounts: Map<MprSheet, Int>,
    themeMode: ThemeMode,
    onThemeModeChange: (ThemeMode) -> Unit,
    onJumpToSheet: (MprSheet) -> Unit,
    onSaveArchiveSnapshot: (String) -> String,
    onRestoreArchive: (ArchivedMonth) -> Unit,
    onImportBackupCells: (Map<String, String>, Int) -> Unit,
    onStatusToast: (String, Boolean) -> Unit,
    onDismiss: () -> Unit
) {
    var selectedTab by remember { mutableIntStateOf(0) }
    val tabs = listOf("चार्ट", "खोज", "बैकअप", "सुरक्षा")

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(
            color = MaterialTheme.colorScheme.background,
            modifier = Modifier.fillMaxSize()
        ) {
            Column(modifier = Modifier.fillMaxSize()) {
                // Header
                Surface(
                    color = MaterialTheme.colorScheme.primary,
                    contentColor = MaterialTheme.colorScheme.onPrimary,
                    shadowElevation = 2.dp
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 14.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Icon(Icons.Default.VerifiedUser, contentDescription = null, tint = Color.White)
                            Column {
                                Text(
                                    text = "Vet MPR Control Center",
                                    style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                                    color = Color.White
                                )
                                Text(
                                    text = "Analytics • Search • Verified Backup • Security",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = Color.White.copy(alpha = 0.85f)
                                )
                            }
                        }
                        IconButton(onClick = onDismiss) {
                            Icon(Icons.Default.Close, contentDescription = "Close", tint = Color.White)
                        }
                    }
                }

                TabRow(selectedTabIndex = selectedTab) {
                    tabs.forEachIndexed { index, title ->
                        val icon = when (index) {
                            0 -> Icons.Default.Analytics
                            1 -> Icons.Default.Search
                            2 -> Icons.Default.Backup
                            else -> Icons.Default.Security
                        }
                        Tab(
                            selected = selectedTab == index,
                            onClick = { selectedTab = index },
                            text = { Text(title, maxLines = 1, style = MaterialTheme.typography.labelMedium) },
                            icon = { Icon(icon, contentDescription = title, modifier = Modifier.size(18.dp)) }
                        )
                    }
                }

                Box(modifier = Modifier.weight(1f)) {
                    when (selectedTab) {
                        0 -> AnalyticsTab(computedCells, filledCounts, onJumpToSheet, onDismiss)
                        1 -> GlobalSearchTab(computedCells, aiFilledKeys, onJumpToSheet, onDismiss)
                        2 -> BackupArchiveTab(
                            editableCells = editableCells,
                            computedCells = computedCells,
                            onSaveSnapshot = onSaveArchiveSnapshot,
                            onRestoreArchive = onRestoreArchive,
                            onImportBackupCells = onImportBackupCells,
                            onStatusToast = onStatusToast,
                            onDismiss = onDismiss
                        )
                        else -> SecurityHealthTab(
                            themeMode = themeMode,
                            onThemeModeChange = onThemeModeChange,
                            onStatusToast = onStatusToast
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun AnalyticsTab(
    computed: Map<String, String>,
    filledCounts: Map<MprSheet, Int>,
    onJumpToSheet: (MprSheet) -> Unit,
    onDismiss: () -> Unit
) {
    val treat = MprCalculator.parseNumber(computed["s1_t1_c12"]) +
        MprCalculator.parseNumber(computed["s1_t2_tot_c12"]) +
        MprCalculator.parseNumber(computed["s1_t3_tot_c7"])
    val ssAi = MprCalculator.parseNumber(computed["s2_r0_c15"])
    val convAi = MprCalculator.parseNumber(computed["s3_r0_c15"])
    val vacc = MprCalculator.parseNumber(computed["s4_tot_dm_c23"])

    val cattle = MprCalculator.parseNumber(computed["s1_t1_c0"]) + MprCalculator.parseNumber(computed["s1_t2_tot_c0"])
    val buffalo = MprCalculator.parseNumber(computed["s1_t1_c1"]) + MprCalculator.parseNumber(computed["s1_t2_tot_c1"])
    val sheepGoat = MprCalculator.parseNumber(computed["s1_t1_c2"]) + MprCalculator.parseNumber(computed["s1_t1_c3"]) +
        MprCalculator.parseNumber(computed["s1_t2_tot_c2"]) + MprCalculator.parseNumber(computed["s1_t2_tot_c3"])
    val otherSp = MprCalculator.parseNumber(computed["s1_t1_c4"]) + MprCalculator.parseNumber(computed["s1_t1_c5"]) +
        MprCalculator.parseNumber(computed["s1_t1_c6"])

    var startAnim by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { startAnim = true }
    val progress by animateFloatAsState(
        targetValue = if (startAnim) 1f else 0f,
        animationSpec = tween(durationMillis = 650),
        label = "chart_anim"
    )

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        // Bar Chart across all 6 proformas
        Card(
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
        ) {
            Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    text = "मुख्य प्रपत्रों का तुलनात्मक चार्ट (इस माह)",
                    style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold)
                )
                val barItems = listOf(
                    Triple("उपचार", treat, Color(0xFF1B3B6F)),
                    Triple("SS AI", ssAi, Color(0xFFB4690E)),
                    Triple("Conv AI", convAi, Color(0xFF2563EB)),
                    Triple("टीकाकरण", vacc, Color(0xFF15803D))
                )
                val maxVal = (barItems.maxOfOrNull { it.second } ?: 1.0).coerceAtLeast(1.0)
                if (barItems.all { it.second <= 0.0 }) {
                    Text(
                        text = "अभी कोई आँकड़े नहीं हैं — फ़ोटो स्कैन करने पर यह चार्ट अपने-आप अपडेट होगा।",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                } else {
                    Canvas(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(150.dp)
                            .padding(top = 8.dp)
                    ) {
                        val barCount = barItems.size
                        val slotW = size.width / barCount
                        val barW = slotW * 0.48f
                        barItems.forEachIndexed { i, (_, value, color) ->
                            val frac = ((value / maxVal).toFloat() * progress).coerceIn(0f, 1f)
                            val barH = (size.height - 14f) * frac
                            val x = i * slotW + (slotW - barW) / 2f
                            val y = size.height - barH
                            drawRoundRect(
                                color = color.copy(alpha = 0.14f),
                                topLeft = Offset(x, 0f),
                                size = Size(barW, size.height),
                                cornerRadius = CornerRadius(12f, 12f)
                            )
                            if (barH > 0f) {
                                drawRoundRect(
                                    color = color,
                                    topLeft = Offset(x, y),
                                    size = Size(barW, barH),
                                    cornerRadius = CornerRadius(12f, 12f)
                                )
                            }
                        }
                    }
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
                        barItems.forEach { (label, value, color) ->
                            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                Text(
                                    text = MprCalculator.formatNum(value),
                                    style = TabularTotalTextStyle.copy(fontSize = 13.sp),
                                    color = color
                                )
                                Text(
                                    text = label,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }
                }
            }
        }

        // Species Donut Chart
        val spTotal = cattle + buffalo + sheepGoat + otherSp
        Card(
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
        ) {
            Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    text = "उपचार — पशु वर्ग विभाजन",
                    style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold)
                )
                val slices = listOf(
                    Triple("गाय (Cattle)", cattle, Color(0xFF1B3B6F)),
                    Triple("भैंस (Buffalo)", buffalo, Color(0xFF15803D)),
                    Triple("भेड़/बकरी", sheepGoat, Color(0xFFB4690E)),
                    Triple("अन्य", otherSp, Color(0xFF64748B))
                )
                if (spTotal <= 0.0) {
                    Text(
                        text = "शीट 1 में पशुओं के आँकड़े भरने पर यहाँ प्रतिशत दिखेगा।",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                } else {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(16.dp)
                    ) {
                        Canvas(modifier = Modifier.size(110.dp)) {
                            var start = -90f
                            val strokeW = 24f
                            slices.forEach { (_, v, color) ->
                                if (v > 0.0) {
                                    val sweep = (v / spTotal * 360.0).toFloat() * progress
                                    drawArc(
                                        color = color,
                                        startAngle = start,
                                        sweepAngle = sweep,
                                        useCenter = false,
                                        style = Stroke(width = strokeW, cap = StrokeCap.Butt)
                                    )
                                    start += sweep
                                }
                            }
                        }
                        Column(verticalArrangement = Arrangement.spacedBy(5.dp), modifier = Modifier.weight(1f)) {
                            slices.forEach { (label, v, color) ->
                                val pct = if (spTotal > 0) ((v / spTotal) * 100).toInt() else 0
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                        Box(modifier = Modifier.size(10.dp).clip(CircleShape).background(color))
                                        Text(label, style = MaterialTheme.typography.bodySmall)
                                    }
                                    Text(
                                        "${MprCalculator.formatNum(v)} ($pct%)",
                                        style = TabularTotalTextStyle.copy(fontSize = 12.sp)
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }

        // Proforma Completion Progress Cards
        Card(
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
        ) {
            Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    text = "प्रपत्र पूर्णता स्थिति (टैप करके खोलें)",
                    style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold)
                )
                MprSheet.entries.forEach { sh ->
                    val count = filledCounts[sh] ?: 0
                    val target = when (sh) {
                        MprSheet.TREATMENT -> 20f
                        MprSheet.SEX_SORTED -> 14f
                        MprSheet.CONVENTIONAL -> 14f
                        MprSheet.VACCINATION -> 16f
                        MprSheet.AMOUNT_DEPOSIT -> 18f
                        MprSheet.ATTENDANCE -> 24f
                    }
                    val pct = (count / target).coerceIn(0f, 1f)
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(8.dp))
                            .clickable {
                                onJumpToSheet(sh)
                                onDismiss()
                            }
                            .padding(vertical = 4.dp)
                    ) {
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            Text("${sh.shortTitle} (${sh.hindiHint})", style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.SemiBold)
                            Text("$count खाने", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
                        }
                        Spacer(modifier = Modifier.height(4.dp))
                        LinearProgressIndicator(
                            progress = { pct },
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(6.dp)
                                .clip(RoundedCornerShape(3.dp))
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun GlobalSearchTab(
    computedCells: Map<String, String>,
    aiFilledKeys: Set<String>,
    onJumpToSheet: (MprSheet) -> Unit,
    onDismiss: () -> Unit
) {
    var rawQuery by remember { mutableStateOf("") }
    var debouncedQuery by remember { mutableStateOf("") }
    var filterMode by remember { mutableIntStateOf(0) } // 0=Filled, 1=AI Filled, 2=All
    var sheetFilter by remember { mutableStateOf<MprSheet?>(null) }

    LaunchedEffect(rawQuery) {
        delay(200L)
        debouncedQuery = rawQuery.trim().lowercase()
    }

    val results = remember(computedCells, aiFilledKeys, debouncedQuery, filterMode, sheetFilter) {
        computedCells.entries
            .filter { (id, v) ->
                val sh = MprFieldLabels.sheetFor(id) ?: return@filter false
                if (sheetFilter != null && sh != sheetFilter) return@filter false
                if (filterMode == 0 && v.isBlank()) return@filter false
                if (filterMode == 1 && id !in aiFilledKeys) return@filter false
                if (debouncedQuery.isEmpty()) return@filter true
                val label = MprFieldLabels.labelFor(id).lowercase()
                label.contains(debouncedQuery) || id.lowercase().contains(debouncedQuery) ||
                    v.lowercase().contains(debouncedQuery) || sh.shortTitle.lowercase().contains(debouncedQuery)
            }
            .sortedWith(compareBy({ MprFieldLabels.sheetFor(it.key)?.index ?: 99 }, { it.key }))
            .take(150)
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        OutlinedTextField(
            value = rawQuery,
            onValueChange = { rawQuery = it },
            leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
            trailingIcon = {
                if (rawQuery.isNotEmpty()) {
                    IconButton(onClick = { rawQuery = "" }) {
                        Icon(Icons.Default.Close, contentDescription = "Clear search")
                    }
                }
            },
            label = { Text("खोजें: Gir, HS, Buffalo, गाय, टीका, OBC...") },
            singleLine = true,
            shape = RoundedCornerShape(12.dp),
            modifier = Modifier.fillMaxWidth()
        )
        Row(
            modifier = Modifier.horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            FilterChip(selected = filterMode == 0, onClick = { filterMode = 0 }, label = { Text("भरे हुए", style = MaterialTheme.typography.labelSmall) })
            FilterChip(selected = filterMode == 1, onClick = { filterMode = 1 }, label = { Text("AI से भरे", style = MaterialTheme.typography.labelSmall) })
            FilterChip(selected = filterMode == 2, onClick = { filterMode = 2 }, label = { Text("सभी", style = MaterialTheme.typography.labelSmall) })
            MprSheet.entries.forEach { sh ->
                FilterChip(
                    selected = sheetFilter == sh,
                    onClick = { sheetFilter = if (sheetFilter == sh) null else sh },
                    label = { Text(sh.shortTitle, style = MaterialTheme.typography.labelSmall) }
                )
            }
        }
        Text(
            text = "${results.size} परिणाम मिले",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        if (results.isEmpty()) {
            Box(modifier = Modifier.fillMaxWidth().weight(1f), contentAlignment = Alignment.Center) {
                Text(
                    text = "कोई मिलता हुआ डेटा नहीं मिला।",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        } else {
            LazyColumn(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                items(results, key = { it.key }) { (id, value) ->
                    val sh = MprFieldLabels.sheetFor(id)
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = MaterialTheme.colorScheme.surface,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                        onClick = {
                            if (sh != null) {
                                onJumpToSheet(sh)
                                onDismiss()
                            }
                        },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 9.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = MprFieldLabels.labelFor(id),
                                    style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.SemiBold),
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Text(
                                    text = "${sh?.shortTitle.orEmpty()} • $id" + if (MprCalculator.isReadOnlyId(id)) " (Auto Total)" else "",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(
                                text = value,
                                style = TabularTotalTextStyle.copy(fontSize = 14.sp),
                                color = MaterialTheme.colorScheme.primary
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun BackupArchiveTab(
    editableCells: Map<String, String>,
    computedCells: Map<String, String>,
    onSaveSnapshot: (String) -> String,
    onRestoreArchive: (ArchivedMonth) -> Unit,
    onImportBackupCells: (Map<String, String>, Int) -> Unit,
    onStatusToast: (String, Boolean) -> Unit,
    onDismiss: () -> Unit
) {
    val ctx = LocalContext.current
    var snapLabel by remember { mutableStateOf("") }
    var showTrash by remember { mutableStateOf(false) }
    var refreshTick by remember { mutableIntStateOf(0) }

    val archives = remember(refreshTick, showTrash) {
        ArchiveBackupStore.loadAll(ctx, includeDeleted = showTrash)
            .filter { if (showTrash) it.deleted else !it.deleted }
    }

    val importLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            try {
                val raw = ctx.contentResolver.openInputStream(uri)?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }
                    ?: throw IllegalStateException("फ़ाइल खाली है।")
                when (val res = ArchiveBackupStore.parseBackupJson(raw)) {
                    is BackupImportResult.Success -> {
                        val addedArch = ArchiveBackupStore.applyImportedArchives(ctx, raw)
                        onImportBackupCells(res.activeCells, addedArch)
                        AuditLogStore.log(ctx, AuditCategory.BACKUP, "Backup imported", "cells=${res.activeCells.size}, arch=$addedArch, verified=${res.checksumVerified}")
                        refreshTick++
                    }
                    is BackupImportResult.Failure -> {
                        AuditLogStore.log(ctx, AuditCategory.ERROR, "Backup import failed", res.reason)
                        onStatusToast("⚠ ${res.reason}", true)
                    }
                }
            } catch (e: Exception) {
                onStatusToast("⚠ फ़ाइल नहीं पढ़ी जा सकी: ${e.message}", true)
            }
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        // Export / Import Verified Backup Card
        Card(
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
        ) {
            Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = "वेरिफाइड बैकअप व रीस्टोर (SHA-256)",
                    style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold)
                )
                Text(
                    text = "सुरक्षा नियम: आपकी API Key और PIN कभी भी बैकअप फ़ाइल में शामिल नहीं होते।",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.tertiary
                )
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(
                        onClick = {
                            try {
                                val allArch = ArchiveBackupStore.loadAll(ctx, includeDeleted = false)
                                val json = ArchiveBackupStore.buildBackupJson(editableCells, allArch)
                                val fname = "VetMPR_Backup_${System.currentTimeMillis()}.json"
                                val saved = ArchiveBackupStore.saveTextToDownloads(ctx, fname, "application/json", json)
                                AuditLogStore.log(ctx, AuditCategory.BACKUP, "JSON backup saved", saved)
                                onStatusToast("✅ बैकअप Downloads में सेव: $saved", false)
                            } catch (e: Exception) {
                                onStatusToast("⚠ बैकअप error: ${e.message}", true)
                            }
                        },
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 8.dp),
                        modifier = Modifier.weight(1f)
                    ) {
                        Icon(Icons.Default.Download, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(4.dp))
                        Text("JSON सेव", style = MaterialTheme.typography.labelMedium, maxLines = 1)
                    }
                    OutlinedButton(
                        onClick = {
                            try {
                                val allArch = ArchiveBackupStore.loadAll(ctx, includeDeleted = false)
                                val json = ArchiveBackupStore.buildBackupJson(editableCells, allArch)
                                val file = ArchiveBackupStore.writeTempShareFile(ctx, "VetMPR_Backup.json", json)
                                val uri = FileProvider.getUriForFile(ctx, "${ctx.packageName}.fileprovider", file)
                                val intent = Intent(Intent.ACTION_SEND).apply {
                                    type = "application/json"
                                    putExtra(Intent.EXTRA_STREAM, uri)
                                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                                }
                                ctx.startActivity(Intent.createChooser(intent, "Share VetMPR Backup"))
                            } catch (e: Exception) {
                                onStatusToast("⚠ शेयर error: ${e.message}", true)
                            }
                        },
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 8.dp),
                        modifier = Modifier.weight(1f)
                    ) {
                        Icon(Icons.Default.Share, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(4.dp))
                        Text("शेयर", style = MaterialTheme.typography.labelMedium, maxLines = 1)
                    }
                }
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(
                        onClick = { importLauncher.launch(arrayOf("application/json", "text/plain", "*/*")) },
                        modifier = Modifier.weight(1f),
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 8.dp)
                    ) {
                        Icon(Icons.Default.UploadFile, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(4.dp))
                        Text("रीस्टोर करें", style = MaterialTheme.typography.labelMedium, maxLines = 1)
                    }
                    OutlinedButton(
                        onClick = {
                            try {
                                val csv = ArchiveBackupStore.buildCsvExport(computedCells)
                                val fname = "VetMPR_Data_${System.currentTimeMillis()}.csv"
                                val saved = ArchiveBackupStore.saveTextToDownloads(ctx, fname, "text/csv", csv)
                                AuditLogStore.log(ctx, AuditCategory.BACKUP, "CSV exported", saved)
                                onStatusToast("✅ Excel CSV Downloads में सेव: $saved", false)
                            } catch (e: Exception) {
                                onStatusToast("⚠ CSV error: ${e.message}", true)
                            }
                        },
                        modifier = Modifier.weight(1f),
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 8.dp)
                    ) {
                        Icon(Icons.Default.Download, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(4.dp))
                        Text("Excel CSV", style = MaterialTheme.typography.labelMedium, maxLines = 1)
                    }
                }
            }
        }

        // Save Monthly Snapshot Card
        Card(
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
        ) {
            Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = "मासिक रिकॉर्ड सुरक्षित रखें (Archive History)",
                    style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold)
                )
                OutlinedTextField(
                    value = snapLabel,
                    onValueChange = { snapLabel = it.take(60) },
                    label = { Text("नाम (वैकल्पिक — जैसे: Nov 2026 Final)") },
                    singleLine = true,
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier.fillMaxWidth()
                )
                Button(
                    onClick = {
                        val savedLabel = onSaveSnapshot(snapLabel)
                        snapLabel = ""
                        showTrash = false
                        refreshTick++
                        onStatusToast("✅ सुरक्षित हुआ: $savedLabel", false)
                    },
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Icon(Icons.Default.Save, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("वर्तमान महीने का स्नैपशॉट सेव करें")
                }
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = if (showTrash) "कचरा (Soft-Deleted)" else "सहेजे गए रिकॉर्ड (${archives.size})",
                style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold)
            )
            TextButton(onClick = { showTrash = !showTrash }) {
                Text(if (showTrash) "मुख्य सूची देखें" else "कचरा देखें")
            }
        }

        if (archives.isEmpty()) {
            Text(
                text = if (showTrash) "कचरे में कोई रिकॉर्ड नहीं है।" else "अभी कोई मासिक रिकॉर्ड सेव नहीं है।",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        } else {
            archives.forEach { snap ->
                val ok = ArchiveBackupStore.verifyIntegrity(snap)
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.surface,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(snap.label, style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Bold))
                        Text(
                            text = "${snap.formattedDate()} • ${snap.dataFieldCount()} खाने • ${if (ok) "✓ SHA-256 सही" else "⚠ Checksum बदला"}",
                            style = MaterialTheme.typography.labelSmall,
                            color = if (ok) MaterialTheme.colorScheme.tertiary else MaterialTheme.colorScheme.error
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            if (!showTrash) {
                                TextButton(onClick = {
                                    onRestoreArchive(snap)
                                    onDismiss()
                                }) {
                                    Icon(Icons.Default.Restore, contentDescription = null, modifier = Modifier.size(16.dp))
                                    Spacer(modifier = Modifier.width(4.dp))
                                    Text("खोलें")
                                }
                                TextButton(onClick = {
                                    ArchiveBackupStore.softDelete(ctx, snap.id)
                                    AuditLogStore.log(ctx, AuditCategory.DATA, "Archive moved to trash", snap.label)
                                    refreshTick++
                                }) {
                                    Icon(Icons.Default.Delete, contentDescription = null, tint = MaterialTheme.colorScheme.error, modifier = Modifier.size(16.dp))
                                    Spacer(modifier = Modifier.width(4.dp))
                                    Text("हटाएं", color = MaterialTheme.colorScheme.error)
                                }
                            } else {
                                TextButton(onClick = {
                                    ArchiveBackupStore.restoreFromTrash(ctx, snap.id)
                                    refreshTick++
                                }) {
                                    Text("वापस लाएं")
                                }
                                TextButton(onClick = {
                                    ArchiveBackupStore.purgePermanently(ctx, snap.id)
                                    refreshTick++
                                }) {
                                    Text("हमेशा हटाएं", color = MaterialTheme.colorScheme.error)
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SecurityHealthTab(
    themeMode: ThemeMode,
    onThemeModeChange: (ThemeMode) -> Unit,
    onStatusToast: (String, Boolean) -> Unit
) {
    val ctx = LocalContext.current
    var lockEnabled by remember { mutableStateOf(AppLockManager.isEnabled(ctx)) }
    var timeoutMin by remember { mutableIntStateOf(AppLockManager.getTimeoutMinutes(ctx)) }
    var pinInput by remember { mutableStateOf("") }
    var logTick by remember { mutableIntStateOf(0) }
    var catFilter by remember { mutableStateOf<AuditCategory?>(null) }

    val online = remember(logTick) { NetworkMonitor.isOnline(ctx) }
    val encryptedAtRest = remember(logTick) { GeminiKeyStore.isEncryptedAtRest(ctx) }
    val aiHealth = remember(logTick) { GeminiPhotoReader.healthSnapshot() }
    val logs = remember(logTick, catFilter) {
        AuditLogStore.loadAll(ctx).filter { catFilter == null || it.category == catFilter }.take(60)
    }
    val crashReport = remember(logTick) { AuditLogStore.getLastCrashReport(ctx) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        // Active Theme (unified Black + Charcoal + Purple — previous theme removed)
        Card(
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.45f))
        ) {
            Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("थीम (Appearance)", style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold))
                Text(
                    text = "● Black (#0F1115) • Charcoal (#1A1D24) • Purple (#7C3AFF)",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }

        // System Health & AI Circuit Breaker
        Card(
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
        ) {
            Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("सिस्टम हेल्थ व सुरक्षा स्थिति", style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold))
                HealthRow("App Version", "v${BuildConfig.VERSION_NAME} (Code ${BuildConfig.VERSION_CODE})")
                HealthRow("Internet", if (online) "● Online" else "● Offline Mode Active")
                HealthRow("API Key Vault", if (encryptedAtRest) "AES-256-GCM Encrypted" else "Not set / Local")
                HealthRow("AI Calls (OK / Fail)", "${aiHealth.totalCalls} (${aiHealth.successCount} / ${aiHealth.failureCount})")
                HealthRow("Avg AI Latency", if (aiHealth.avgLatencyMs > 0L) "${aiHealth.avgLatencyMs} ms" else "—")
                HealthRow(
                    "Circuit Breaker",
                    if (aiHealth.circuitOpenSecondsLeft > 0L) "Open (${aiHealth.circuitOpenSecondsLeft}s left)" else "Closed (Healthy)"
                )
                if (aiHealth.circuitOpenSecondsLeft > 0L) {
                    OutlinedButton(onClick = {
                        GeminiPhotoReader.resetCircuitBreaker()
                        logTick++
                    }) {
                        Text("Reset AI Circuit Breaker")
                    }
                }
            }
        }

        // Optional PIN Lock
        Card(
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
        ) {
            Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Icon(Icons.Default.Lock, contentDescription = null, modifier = Modifier.size(18.dp))
                    Text("ऐप लॉक (PBKDF2-SHA256 PIN)", style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold))
                }
                if (lockEnabled) {
                    Text("✓ PIN लॉक चालू है।", color = MaterialTheme.colorScheme.tertiary, style = MaterialTheme.typography.bodySmall)
                    Text("ऑटो-लॉक निष्क्रियता समय:", style = MaterialTheme.typography.labelSmall)
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        AppLockManager.TIMEOUT_OPTIONS.forEach { min ->
                            FilterChip(
                                selected = timeoutMin == min,
                                onClick = {
                                    AppLockManager.setTimeoutMinutes(ctx, min)
                                    timeoutMin = min
                                },
                                label = { Text(if (min == 0) "Restart" else "${min}m") }
                            )
                        }
                    }
                    OutlinedButton(onClick = {
                        AppLockManager.disable(ctx)
                        lockEnabled = false
                        AuditLogStore.log(ctx, AuditCategory.SECURITY, "PIN Lock disabled")
                        onStatusToast("PIN लॉक बंद कर दिया गया।", false)
                        logTick++
                    }) {
                        Text("PIN लॉक हटाएं", color = MaterialTheme.colorScheme.error)
                    }
                } else {
                    OutlinedTextField(
                        value = pinInput,
                        onValueChange = { pinInput = it.filter(Char::isDigit).take(6) },
                        label = { Text("नया 4–6 अंकों का PIN") },
                        singleLine = true,
                        visualTransformation = PasswordVisualTransformation(),
                        modifier = Modifier.fillMaxWidth()
                    )
                    Button(
                        onClick = {
                            if (AppLockManager.enableWithPin(ctx, pinInput)) {
                                pinInput = ""
                                lockEnabled = true
                                AuditLogStore.log(ctx, AuditCategory.SECURITY, "PIN Lock enabled")
                                onStatusToast("✅ PIN लॉक चालू हो गया।", false)
                                logTick++
                            } else {
                                onStatusToast("कम से कम 4 अंकों का PIN डालें।", true)
                            }
                        },
                        enabled = pinInput.length in 4..6
                    ) {
                        Text("PIN लॉक चालू करें")
                    }
                }
            }
        }

        // Crash Report (only visible if a crash was captured)
        if (crashReport.isNotBlank()) {
            Card(
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.error.copy(alpha = 0.4f))
            ) {
                Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("पिछली क्रैश रिपोर्ट (Safe Redacted)", style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold), color = MaterialTheme.colorScheme.error)
                    Text(crashReport, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onErrorContainer)
                    TextButton(onClick = {
                        AuditLogStore.clearCrashReport(ctx)
                        logTick++
                    }) {
                        Text("रिपोर्ट साफ़ करें")
                    }
                }
            }
        }

        // Audit Log Viewer
        Card(
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
        ) {
            Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("ऑडिट लॉग (${logs.size})", style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold))
                    TextButton(onClick = {
                        AuditLogStore.clearLogs(ctx)
                        logTick++
                    }) {
                        Text("साफ़ करें", color = MaterialTheme.colorScheme.error)
                    }
                }
                Row(
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    FilterChip(selected = catFilter == null, onClick = { catFilter = null }, label = { Text("All") })
                    AuditCategory.entries.forEach { cat ->
                        FilterChip(
                            selected = catFilter == cat,
                            onClick = { catFilter = if (catFilter == cat) null else cat },
                            label = { Text(cat.label, style = MaterialTheme.typography.labelSmall) }
                        )
                    }
                }
                if (logs.isEmpty()) {
                    Text("अभी कोई गतिविधि लॉग नहीं है।", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                } else {
                    logs.forEachIndexed { idx, entry ->
                        if (idx > 0) HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f))
                        Column(modifier = Modifier.padding(vertical = 4.dp)) {
                            Text(
                                text = "[${entry.category.label}] ${entry.action}",
                                style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold)
                            )
                            if (entry.detail.isNotBlank()) {
                                Text(entry.detail, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            Text(entry.formattedTime(), style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp), color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun HealthRow(label: String, value: String) {
    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        Text(label, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(value, style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.SemiBold))
    }
}
