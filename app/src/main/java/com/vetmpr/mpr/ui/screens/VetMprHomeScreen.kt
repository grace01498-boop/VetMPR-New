package com.vetmpr.mpr.ui.screens

import android.content.Intent
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Biotech
import androidx.compose.material.icons.filled.MedicalServices
import androidx.compose.material.icons.filled.Pets
import androidx.compose.material.icons.filled.Vaccines
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.Card
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.vetmpr.mpr.data.MprPdfExporter
import com.vetmpr.mpr.model.MprSheet
import com.vetmpr.mpr.ui.components.KpiMetricPill
import com.vetmpr.mpr.ui.components.ManualTextCard
import com.vetmpr.mpr.ui.components.PhotoScannerCard
import com.vetmpr.mpr.ui.components.ReviewDialog
import com.vetmpr.mpr.ui.components.VoiceInputCard
import com.vetmpr.mpr.ui.sheets.Sheet1TreatmentView
import com.vetmpr.mpr.ui.sheets.Sheet2And3BreedingView
import com.vetmpr.mpr.ui.sheets.Sheet4VaccinationView
import com.vetmpr.mpr.viewmodel.VetMprViewModel

private data class SheetTab(val sheet: MprSheet, val icon: ImageVector)

@Composable
fun VetMprHomeScreen(viewModel: VetMprViewModel) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val ctx = LocalContext.current
    var showClearDialog by rememberSaveable { mutableStateOf(false) }

    Scaffold(
        topBar = {},
        bottomBar = {
            Surface(tonalElevation = 3.dp, shadowElevation = 4.dp) {
                SheetBottomNav(
                    activeSheet = state.activeSheet,
                    filledCounts = state.sheetFilledCounts,
                    onSelect = { viewModel.selectSheet(it) }
                )
            }
        }
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            // Header
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Vet MPR (2025-26) v1.6",
                        style = MaterialTheme.typography.titleLarge,
                        color = MaterialTheme.colorScheme.primary
                    )
                    Text(
                        text = if (state.geminiSaved) {
                            "✨ Gemini 3.8 AI • Saved (Phone)"
                        } else {
                            "Offline Hindi+English OCR • Saved (Phone)"
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                TextButton(onClick = { showClearDialog = true }) {
                    Text("Clear data", color = MaterialTheme.colorScheme.error)
                }
            }

            // KPI pills
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
                    .padding(horizontal = 14.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                KpiMetricPill(
                    label = "Treated (M)",
                    value = state.kpiSummary.treatedTotalMonth,
                    icon = Icons.Default.MedicalServices,
                    containerColor = MaterialTheme.colorScheme.primaryContainer,
                    contentColor = MaterialTheme.colorScheme.onPrimaryContainer
                )
                KpiMetricPill(
                    label = "Sex Sorted AI",
                    value = state.kpiSummary.sexSortedAiMonth,
                    icon = Icons.Default.Biotech,
                    containerColor = MaterialTheme.colorScheme.secondaryContainer,
                    contentColor = MaterialTheme.colorScheme.onSecondaryContainer
                )
                KpiMetricPill(
                    label = "Conv. AI",
                    value = state.kpiSummary.conventionalAiMonth,
                    icon = Icons.Default.Pets,
                    containerColor = MaterialTheme.colorScheme.surfaceVariant,
                    contentColor = MaterialTheme.colorScheme.onSurfaceVariant
                )
                KpiMetricPill(
                    label = "Vaccination",
                    value = state.kpiSummary.vaccinationsMonth,
                    icon = Icons.Default.Vaccines,
                    containerColor = MaterialTheme.colorScheme.tertiaryContainer,
                    contentColor = MaterialTheme.colorScheme.onTertiaryContainer
                )
            }

            // Primary AI Photo Scanner (multi-photo, auto-routes to all 4 proformas)
            PhotoScannerCard(
                photos = state.photos,
                aiState = state.aiState,
                statusBanner = state.statusBanner,
                statusIsError = state.statusIsError,
                progressText = state.progressText,
                onPhotosAdded = { viewModel.onPhotosAdded(it) },
                onPhotoRemoved = { viewModel.onPhotoRemoved(it) },
                onClearPhotos = { viewModel.clearPhotos() },
                onAnalyzeClick = { viewModel.analyzePhotosAndFill() },
                geminiSaved = state.geminiSaved,
                maskedKey = state.maskedKey,
                thinkingMode = state.thinkingMode,
                isTestingKey = state.isTestingKey,
                onSaveKey = { viewModel.saveGeminiKey(it) },
                onClearKey = { viewModel.clearGeminiKey() },
                onTestKey = { viewModel.testGeminiKey() },
                onThinkingModeChange = { viewModel.setThinkingMode(it) },
                modifier = Modifier.padding(horizontal = 14.dp)
            )

            // Voice input (AI-powered when Gemini key is saved)
            VoiceInputCard(
                onVoiceText = { viewModel.analyzeVoiceAndFill(it) },
                modifier = Modifier.padding(horizontal = 14.dp)
            )

            // Manual typing input (AI-powered when Gemini key is saved)
            ManualTextCard(
                onTextAnalyze = { viewModel.analyzeTextAndReview(it) },
                modifier = Modifier.padding(horizontal = 14.dp)
            )

            // PDF Export Card (4 Proforma formatted tables + Single sheet PDF)
            Card(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp),
                shape = MaterialTheme.shapes.large
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text("Original Proforma PDF (4 Sheets)", style = MaterialTheme.typography.titleSmall)
                    Text(
                        "चारों प्रपत्रों की साफ़ टेबल वाली PDF — सही कॉलम और टोटल के साथ। Download / WhatsApp / Email से शेयर करें।",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        OutlinedButton(
                            onClick = {
                                try {
                                    val file = MprPdfExporter.exportAll(ctx, state.computedCells)
                                    viewModel.archiveCurrentMonth()?.let { msg ->
                                        viewModel.setStatusMessage(msg, isError = false)
                                    }
                                    val uri = FileProvider.getUriForFile(ctx, "${ctx.packageName}.fileprovider", file)
                                    val intent = Intent(Intent.ACTION_SEND).apply {
                                        type = "application/pdf"
                                        putExtra(Intent.EXTRA_STREAM, uri)
                                        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                                    }
                                    ctx.startActivity(Intent.createChooser(intent, "Share Vet MPR 4-Proforma PDF"))
                                } catch (e: Exception) {
                                    viewModel.setStatusMessage("PDF export error: ${e.message}", isError = true)
                                }
                            },
                            modifier = Modifier.weight(1f)
                        ) {
                            Text("All 4 Sheets PDF", maxLines = 1)
                        }
                        OutlinedButton(
                            onClick = {
                                try {
                                    val file = MprPdfExporter.exportOne(ctx, state.activeSheet, state.computedCells)
                                    viewModel.archiveCurrentMonth()?.let { msg ->
                                        viewModel.setStatusMessage(msg, isError = false)
                                    }
                                    val uri = FileProvider.getUriForFile(ctx, "${ctx.packageName}.fileprovider", file)
                                    val intent = Intent(Intent.ACTION_SEND).apply {
                                        type = "application/pdf"
                                        putExtra(Intent.EXTRA_STREAM, uri)
                                        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                                    }
                                    ctx.startActivity(Intent.createChooser(intent, "Share ${state.activeSheet.shortTitle} PDF"))
                                } catch (e: Exception) {
                                    viewModel.setStatusMessage("PDF export error: ${e.message}", isError = true)
                                }
                            },
                            modifier = Modifier.weight(1f)
                        ) {
                            Text("This Sheet PDF", maxLines = 1)
                        }
                    }
                }
            }


            // Month archive + yearly cumulative (v1.6)
            Card(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp),
                shape = MaterialTheme.shapes.large
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text("📁 Month Archive — साल भर का रिकॉर्ड", style = MaterialTheme.typography.titleSmall)
                    Text(
                        "PDF निकालते ही उस माह का डेटा अपने-आप यहाँ सेव हो जाता है। Yearly PDF में अप्रैल–मार्च का कुल जोड़ अलग फॉर्मेट में मिलेगा।",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    if (state.archiveRecords.isEmpty()) {
                        Text(
                            "अभी कोई माह सेव नहीं है — पहले डेटा भरकर PDF निकालें।",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    } else {
                        state.archiveRecords.forEach { record ->
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Text(
                                    "${record.month} ${record.financialYear}",
                                    style = MaterialTheme.typography.bodyMedium,
                                    modifier = Modifier.weight(1f)
                                )
                                TextButton(onClick = { viewModel.loadArchivedMonth(record) }) { Text("खोलें") }
                                TextButton(onClick = { viewModel.deleteArchivedMonth(record) }) {
                                    Text("हटाएँ", color = MaterialTheme.colorScheme.error)
                                }
                            }
                        }
                        val latestFy = state.archiveRecords.first().financialYear
                        val fyRecords = state.archiveRecords.filter { it.financialYear == latestFy }
                        OutlinedButton(
                            onClick = {
                                try {
                                    val file = MprPdfExporter.exportYearly(ctx, fyRecords)
                                    val uri = FileProvider.getUriForFile(ctx, "${ctx.packageName}.fileprovider", file)
                                    val intent = Intent(Intent.ACTION_SEND).apply {
                                        type = "application/pdf"
                                        putExtra(Intent.EXTRA_STREAM, uri)
                                        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                                    }
                                    ctx.startActivity(Intent.createChooser(intent, "Share Yearly Cumulative PDF $latestFy"))
                                } catch (e: Exception) {
                                    viewModel.setStatusMessage("Yearly PDF error: ${e.message}", isError = true)
                                }
                            },
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text("Yearly Cumulative PDF ($latestFy, ${fyRecords.size} माह)")
                        }
                    }
                }
            }

            // Active sheet
            when (state.activeSheet) {
                MprSheet.TREATMENT -> Sheet1TreatmentView(
                    computedCells = state.computedCells,
                    aiFilledKeys = state.aiFilledKeys,
                    onCellChange = { id, v -> viewModel.updateCell(id, v) }
                )
                MprSheet.SEX_SORTED -> Sheet2And3BreedingView(
                    isSexSorted = true,
                    computedCells = state.computedCells,
                    aiFilledKeys = state.aiFilledKeys,
                    onCellChange = { id, v -> viewModel.updateCell(id, v) }
                )
                MprSheet.CONVENTIONAL -> Sheet2And3BreedingView(
                    isSexSorted = false,
                    computedCells = state.computedCells,
                    aiFilledKeys = state.aiFilledKeys,
                    onCellChange = { id, v -> viewModel.updateCell(id, v) }
                )
                MprSheet.VACCINATION -> Sheet4VaccinationView(
                    computedCells = state.computedCells,
                    aiFilledKeys = state.aiFilledKeys,
                    onCellChange = { id, v -> viewModel.updateCell(id, v) }
                )
            }

            Spacer(modifier = Modifier.height(80.dp))
        }
    }

    state.pendingReview?.let { pr ->
        ReviewDialog(
            review = pr,
            existingEditableCells = state.editableCells,
            onEdit = { id, v -> viewModel.updatePendingCell(id, v) },
            onRemove = { viewModel.removePendingCell(it) },
            onMergeModeChange = { viewModel.setPendingMergeMode(it) },
            onRemapBreedingSheet = { viewModel.remapPendingBreedingSheet(it) },
            onApply = { viewModel.applyPendingReview() },
            onDiscard = { viewModel.discardPending() }
        )
    }

    if (showClearDialog) {
        AlertDialog(
            onDismissRequest = { showClearDialog = false },
            title = { Text("Saara data saaf karein?") },
            text = { Text("Phone mein saved form ka data mit jayega. Archive mein saved mahine nahi mitege — saal bhar ka record rahega.") },
            confirmButton = {
                TextButton(onClick = {
                    viewModel.clearAllData()
                    showClearDialog = false
                }) {
                    Text("Haan, saaf karein", color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = {
                TextButton(onClick = { showClearDialog = false }) { Text("Cancel") }
            }
        )
    }
}

@Composable
private fun SheetBottomNav(
    activeSheet: MprSheet,
    filledCounts: Map<MprSheet, Int>,
    onSelect: (MprSheet) -> Unit
) {
    val tabs = listOf(
        SheetTab(MprSheet.TREATMENT, Icons.Default.MedicalServices),
        SheetTab(MprSheet.SEX_SORTED, Icons.Default.Biotech),
        SheetTab(MprSheet.CONVENTIONAL, Icons.Default.Pets),
        SheetTab(MprSheet.VACCINATION, Icons.Default.Vaccines)
    )
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 6.dp, vertical = 6.dp),
        horizontalArrangement = Arrangement.SpaceAround,
        verticalAlignment = Alignment.CenterVertically
    ) {
        tabs.forEach { tab ->
            val selected = tab.sheet == activeSheet
            val count = filledCounts[tab.sheet] ?: 0
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                IconButton(
                    onClick = { onSelect(tab.sheet) },
                    modifier = Modifier.testTag("sheet_tab_${tab.sheet.index}")
                ) {
                    if (count > 0) {
                        BadgedBox(
                            badge = {
                                Badge(
                                    containerColor = if (selected) MaterialTheme.colorScheme.tertiary else MaterialTheme.colorScheme.secondary
                                ) {
                                    Text(if (count > 99) "99+" else count.toString())
                                }
                            }
                        ) {
                            Icon(
                                imageVector = tab.icon,
                                contentDescription = tab.sheet.shortTitle,
                                tint = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    } else {
                        Icon(
                            imageVector = tab.icon,
                            contentDescription = tab.sheet.shortTitle,
                            tint = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
                Text(
                    text = tab.sheet.shortTitle,
                    style = MaterialTheme.typography.labelSmall.copy(
                        fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal
                    ),
                    color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}
