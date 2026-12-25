package com.vetmpr.mpr.ui.screens

import android.content.Intent
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Biotech
import androidx.compose.material.icons.filled.CurrencyRupee
import androidx.compose.material.icons.filled.DeleteSweep
import androidx.compose.material.icons.filled.DocumentScanner
import androidx.compose.material.icons.filled.EditNote
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.MedicalServices
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.Pets
import androidx.compose.material.icons.filled.PictureAsPdf
import androidx.compose.material.icons.filled.Vaccines
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.FileProvider
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.vetmpr.mpr.data.MprPdfExporter
import com.vetmpr.mpr.domain.MprValidator
import com.vetmpr.mpr.model.MprSheet
import com.vetmpr.mpr.ui.components.ManualTextCard
import com.vetmpr.mpr.ui.components.PhotoScannerCard
import com.vetmpr.mpr.ui.components.ReviewDialog
import com.vetmpr.mpr.ui.components.VoiceInputCard
import com.vetmpr.mpr.ui.sheets.Sheet1TreatmentView
import com.vetmpr.mpr.ui.sheets.Sheet2And3BreedingView
import com.vetmpr.mpr.ui.sheets.Sheet4VaccinationView
import com.vetmpr.mpr.ui.theme.TabularTotalTextStyle
import com.vetmpr.mpr.viewmodel.VetMprViewModel

private data class SheetTab(val sheet: MprSheet, val navLabel: String, val icon: ImageVector)

private enum class InputTool(val label: String, val icon: ImageVector) {
    SCAN("Scan", Icons.Default.DocumentScanner),
    VOICE("Voice", Icons.Default.Mic),
    TEXT("Type", Icons.Default.EditNote),
    PDF("PDF", Icons.Default.PictureAsPdf)
}

@Composable
fun VetMprHomeScreen(viewModel: VetMprViewModel) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val ctx = LocalContext.current
    var showClearDialog by rememberSaveable { mutableStateOf(false) }
    var activeTool by rememberSaveable { mutableStateOf(InputTool.SCAN) }
    var toolsExpanded by rememberSaveable { mutableStateOf(true) }

    val exportAllPdf: () -> Unit = {
        try {
            val file = MprPdfExporter.exportAll(ctx, state.computedCells)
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
    }

    val exportSinglePdf: () -> Unit = {
        try {
            val file = MprPdfExporter.exportOne(ctx, state.activeSheet, state.computedCells)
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
    }

    val warningsCount = remember(state.computedCells) {
        MprValidator.validate(state.computedCells).count {
            it.message.contains("mismatch", ignoreCase = true) ||
                it.message.contains("negative", ignoreCase = true)
        }
    }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            BrandTopBar(
                geminiActive = state.geminiSaved,
                onExportPdf = exportAllPdf,
                onClearClick = { showClearDialog = true }
            )
        },
        bottomBar = {
            ProfessionalBottomNav(
                activeSheet = state.activeSheet,
                filledCounts = state.sheetFilledCounts,
                onSelect = { viewModel.selectSheet(it) }
            )
        }
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Spacer(modifier = Modifier.height(2.dp))

            // Executive KPI Strip
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
                    .padding(horizontal = 14.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                ExecutiveKpiCard(
                    label = "Treated (M)",
                    value = state.kpiSummary.treatedTotalMonth,
                    icon = Icons.Default.MedicalServices,
                    accentColor = MaterialTheme.colorScheme.primary,
                    containerColor = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.55f)
                )
                ExecutiveKpiCard(
                    label = "Sex Sorted AI",
                    value = state.kpiSummary.sexSortedAiMonth,
                    icon = Icons.Default.Biotech,
                    accentColor = MaterialTheme.colorScheme.secondary,
                    containerColor = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.65f)
                )
                ExecutiveKpiCard(
                    label = "Conv. AI",
                    value = state.kpiSummary.conventionalAiMonth,
                    icon = Icons.Default.Pets,
                    accentColor = MaterialTheme.colorScheme.primary,
                    containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.75f)
                )
                ExecutiveKpiCard(
                    label = "Vaccination",
                    value = state.kpiSummary.vaccinationsMonth,
                    icon = Icons.Default.Vaccines,
                    accentColor = MaterialTheme.colorScheme.tertiary,
                    containerColor = MaterialTheme.colorScheme.tertiaryContainer.copy(alpha = 0.7f)
                )
                ExecutiveKpiCard(
                    label = "AI Fees (₹)",
                    value = state.kpiSummary.totalFeesDepositedRs,
                    icon = Icons.Default.CurrencyRupee,
                    accentColor = MaterialTheme.colorScheme.tertiary,
                    containerColor = MaterialTheme.colorScheme.tertiaryContainer.copy(alpha = 0.45f)
                )
            }

            // Smart Data Entry Hub (Segmented Tabs + Collapsible)
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = MaterialTheme.colorScheme.surface,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                    tonalElevation = 1.dp
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        InputTool.entries.forEach { tool ->
                            val selected = toolsExpanded && activeTool == tool
                            Surface(
                                onClick = {
                                    if (activeTool == tool && toolsExpanded) {
                                        toolsExpanded = false
                                    } else {
                                        activeTool = tool
                                        toolsExpanded = true
                                    }
                                },
                                shape = RoundedCornerShape(10.dp),
                                color = if (selected) {
                                    MaterialTheme.colorScheme.primary
                                } else {
                                    Color.Transparent
                                },
                                modifier = Modifier
                                    .weight(1f)
                                    .heightIn(min = 40.dp)
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 4.dp, vertical = 6.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.Center
                                ) {
                                    Icon(
                                        imageVector = tool.icon,
                                        contentDescription = tool.label,
                                        modifier = Modifier.size(16.dp),
                                        tint = if (selected) {
                                            MaterialTheme.colorScheme.onPrimary
                                        } else {
                                            MaterialTheme.colorScheme.onSurfaceVariant
                                        }
                                    )
                                    Spacer(modifier = Modifier.width(4.dp))
                                    Text(
                                        text = tool.label,
                                        style = MaterialTheme.typography.labelMedium.copy(
                                            fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium
                                        ),
                                        color = if (selected) {
                                            MaterialTheme.colorScheme.onPrimary
                                        } else {
                                            MaterialTheme.colorScheme.onSurfaceVariant
                                        },
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }
                        }
                        IconButton(
                            onClick = { toolsExpanded = !toolsExpanded },
                            modifier = Modifier.size(34.dp)
                        ) {
                            Icon(
                                imageVector = if (toolsExpanded) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
                                contentDescription = if (toolsExpanded) "Collapse tools" else "Expand tools",
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(18.dp)
                            )
                        }
                    }
                }

                AnimatedVisibility(visible = toolsExpanded) {
                    AnimatedContent(
                        targetState = activeTool,
                        transitionSpec = { fadeIn() togetherWith fadeOut() },
                        label = "InputToolTransition"
                    ) { tool ->
                        when (tool) {
                            InputTool.SCAN -> PhotoScannerCard(
                                photos = state.photos,
                                aiState = state.aiState,
                                statusBanner = state.statusBanner,
                                statusIsError = state.statusIsError,
                                progressText = state.progressText,
                                scanTargetSheet = state.scanTargetSheet,
                                onSelectTargetSheet = { viewModel.selectScanTargetSheet(it) },
                                onPhotosAdded = { viewModel.onPhotosAdded(it) },
                                onPhotoRemoved = { viewModel.onPhotoRemoved(it) },
                                onRotatePhoto = { viewModel.rotatePhoto90(it) },
                                onClearPhotos = { viewModel.clearPhotos() },
                                onAnalyzeClick = { viewModel.analyzePhotosAndFill() },
                                geminiSaved = state.geminiSaved,
                                maskedKey = state.maskedKey,
                                thinkingMode = state.thinkingMode,
                                isTestingKey = state.isTestingKey,
                                onSaveKey = { viewModel.saveGeminiKey(it) },
                                onClearKey = { viewModel.clearGeminiKey() },
                                onTestKey = { viewModel.testGeminiKey() },
                                onThinkingModeChange = { viewModel.setThinkingMode(it) }
                            )
                            InputTool.VOICE -> VoiceInputCard(
                                onVoiceText = { viewModel.analyzeVoiceAndFill(it) }
                            )
                            InputTool.TEXT -> ManualTextCard(
                                onTextAnalyze = { viewModel.analyzeTextAndReview(it) }
                            )
                            InputTool.PDF -> PdfExportCard(
                                activeSheetTitle = state.activeSheet.shortTitle,
                                onExportAll = exportAllPdf,
                                onExportOne = exportSinglePdf
                            )
                        }
                    }
                }
            }

            // Alert pill if calculation mismatch or negative stock balance exists
            if (warningsCount > 0) {
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.errorContainer,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp)
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.Warning,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.error,
                            modifier = Modifier.size(18.dp)
                        )
                        Text(
                            text = "$warningsCount टोटल/बैलेंस चेक ज़रूरी है — नीचे संबंधित शीट जाँचें।",
                            style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.SemiBold),
                            color = MaterialTheme.colorScheme.onErrorContainer
                        )
                    }
                }
            }

            // Active Official Proforma Header Strip
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .size(width = 4.dp, height = 16.dp)
                            .clip(RoundedCornerShape(2.dp))
                            .background(MaterialTheme.colorScheme.primary)
                    )
                    Text(
                        text = "${state.activeSheet.shortTitle} • ${state.activeSheet.hindiHint}",
                        style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
                        color = MaterialTheme.colorScheme.onBackground
                    )
                }
                val filled = state.sheetFilledCounts[state.activeSheet] ?: 0
                Surface(
                    shape = RoundedCornerShape(20.dp),
                    color = if (filled > 0) {
                        MaterialTheme.colorScheme.tertiaryContainer
                    } else {
                        MaterialTheme.colorScheme.surfaceVariant
                    }
                ) {
                    Text(
                        text = if (filled > 0) "$filled filled" else "Empty",
                        style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                        color = if (filled > 0) {
                            MaterialTheme.colorScheme.onTertiaryContainer
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        },
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                    )
                }
            }

            // Active Sheet View (with symmetrical 14.dp gutters)
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp)
            ) {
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
            }

            Spacer(modifier = Modifier.height(24.dp))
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
            shape = RoundedCornerShape(20.dp),
            title = { Text("सभी प्रपत्रों का डेटा साफ़ करें?") },
            text = { Text("फ़ोन में सेव किया हुआ पूरा MPR डेटा मिट जाएगा। यह वापस नहीं आ सकेगा।") },
            confirmButton = {
                TextButton(onClick = {
                    viewModel.clearAllData()
                    showClearDialog = false
                }) {
                    Text("हाँ, साफ़ करें", color = MaterialTheme.colorScheme.error, fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = {
                TextButton(onClick = { showClearDialog = false }) { Text("रद्द करें") }
            }
        )
    }
}

@Composable
private fun BrandTopBar(
    geminiActive: Boolean,
    onExportPdf: () -> Unit,
    onClearClick: () -> Unit
) {
    Surface(
        color = MaterialTheme.colorScheme.primary,
        contentColor = MaterialTheme.colorScheme.onPrimary,
        shadowElevation = 3.dp
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .statusBarsPadding()
                .padding(horizontal = 14.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier.weight(1f)
            ) {
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = Color.White.copy(alpha = 0.16f),
                    contentColor = Color.White,
                    modifier = Modifier.size(38.dp)
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            imageVector = Icons.Default.MedicalServices,
                            contentDescription = "Vet MPR Logo",
                            modifier = Modifier.size(21.dp)
                        )
                    }
                }
                Column {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Text(
                            text = "Vet MPR",
                            style = MaterialTheme.typography.titleLarge.copy(
                                fontWeight = FontWeight.Bold,
                                letterSpacing = (-0.2).sp
                            ),
                            color = Color.White
                        )
                        Surface(
                            shape = RoundedCornerShape(6.dp),
                            color = Color.White.copy(alpha = 0.18f)
                        ) {
                            Text(
                                text = "2025-26",
                                style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                                color = Color.White,
                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                            )
                        }
                    }
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(5.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .size(6.dp)
                                .clip(CircleShape)
                                .background(Color(0xFF4ADE80))
                        )
                        Text(
                            text = if (geminiActive) {
                                "Cloud + Offline AI • Auto Saved"
                            } else {
                                "Offline AI Ready • Auto Saved"
                            },
                            style = MaterialTheme.typography.labelSmall,
                            color = Color.White.copy(alpha = 0.86f),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = onExportPdf) {
                    Icon(
                        imageVector = Icons.Default.PictureAsPdf,
                        contentDescription = "Export 4-Proforma PDF",
                        tint = Color.White
                    )
                }
                IconButton(onClick = onClearClick) {
                    Icon(
                        imageVector = Icons.Default.DeleteSweep,
                        contentDescription = "Clear all data",
                        tint = Color.White.copy(alpha = 0.9f)
                    )
                }
            }
        }
    }
}

@Composable
private fun ExecutiveKpiCard(
    label: String,
    value: String,
    icon: ImageVector,
    accentColor: Color,
    containerColor: Color
) {
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        shadowElevation = 1.dp
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(9.dp)
        ) {
            Surface(
                shape = RoundedCornerShape(10.dp),
                color = containerColor,
                contentColor = accentColor,
                modifier = Modifier.size(32.dp)
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        imageVector = icon,
                        contentDescription = label,
                        modifier = Modifier.size(17.dp)
                    )
                }
            }
            Column {
                Text(
                    text = label,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1
                )
                Text(
                    text = value,
                    style = TabularTotalTextStyle.copy(fontSize = 15.sp),
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1
                )
            }
        }
    }
}

@Composable
private fun PdfExportCard(
    activeSheetTitle: String,
    onExportAll: () -> Unit,
    onExportOne: () -> Unit
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.large,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        elevation = CardDefaults.cardElevation(defaultElevation = 2.dp)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = MaterialTheme.colorScheme.primaryContainer,
                    contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                    modifier = Modifier.size(36.dp)
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(Icons.Default.PictureAsPdf, contentDescription = null, modifier = Modifier.size(20.dp))
                    }
                }
                Column {
                    Text(
                        text = "Official Proforma PDF Report",
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Text(
                        text = "A4 Landscape • सभी कॉलम व Auto Totals सहित",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Button(
                    onClick = onExportAll,
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 46.dp),
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp)
                ) {
                    Icon(Icons.Default.PictureAsPdf, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("All 4 Sheets", maxLines = 1)
                }
                OutlinedButton(
                    onClick = onExportOne,
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 46.dp),
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp)
                ) {
                    Text(activeSheetTitle, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
        }
    }
}

@Composable
private fun ProfessionalBottomNav(
    activeSheet: MprSheet,
    filledCounts: Map<MprSheet, Int>,
    onSelect: (MprSheet) -> Unit
) {
    val tabs = listOf(
        SheetTab(MprSheet.TREATMENT, "Treatment", Icons.Default.MedicalServices),
        SheetTab(MprSheet.SEX_SORTED, "Sex Sorted", Icons.Default.Biotech),
        SheetTab(MprSheet.CONVENTIONAL, "Conv. AI", Icons.Default.Pets),
        SheetTab(MprSheet.VACCINATION, "Vaccination", Icons.Default.Vaccines)
    )
    NavigationBar(
        containerColor = MaterialTheme.colorScheme.surface,
        tonalElevation = 6.dp
    ) {
        tabs.forEach { tab ->
            val selected = tab.sheet == activeSheet
            val count = filledCounts[tab.sheet] ?: 0
            NavigationBarItem(
                selected = selected,
                onClick = { onSelect(tab.sheet) },
                modifier = Modifier.testTag("sheet_tab_${tab.sheet.index}"),
                icon = {
                    if (count > 0) {
                        BadgedBox(
                            badge = {
                                Badge(
                                    containerColor = if (selected) {
                                        MaterialTheme.colorScheme.tertiary
                                    } else {
                                        MaterialTheme.colorScheme.secondary
                                    }
                                ) {
                                    Text(if (count > 99) "99+" else count.toString())
                                }
                            }
                        ) {
                            Icon(imageVector = tab.icon, contentDescription = tab.navLabel)
                        }
                    } else {
                        Icon(imageVector = tab.icon, contentDescription = tab.navLabel)
                    }
                },
                label = {
                    Text(
                        text = tab.navLabel,
                        style = MaterialTheme.typography.labelSmall.copy(
                            fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium
                        ),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                },
                colors = NavigationBarItemDefaults.colors(
                    selectedIconColor = MaterialTheme.colorScheme.primary,
                    selectedTextColor = MaterialTheme.colorScheme.primary,
                    indicatorColor = MaterialTheme.colorScheme.primaryContainer,
                    unselectedIconColor = MaterialTheme.colorScheme.onSurfaceVariant,
                    unselectedTextColor = MaterialTheme.colorScheme.onSurfaceVariant
                )
            )
        }
    }
}
