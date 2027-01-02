package com.vetmpr.mpr.ui.screens

import android.content.Intent
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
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
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Biotech
import androidx.compose.material.icons.filled.CalendarMonth
import androidx.compose.material.icons.filled.CurrencyRupee
import androidx.compose.material.icons.filled.DeleteSweep
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Language
import androidx.compose.material.icons.filled.MedicalServices
import androidx.compose.material.icons.filled.People
import androidx.compose.material.icons.filled.Pets
import androidx.compose.material.icons.filled.Print
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Undo
import androidx.compose.material.icons.filled.Vaccines
import androidx.compose.material.icons.filled.VerifiedUser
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
import com.vetmpr.mpr.data.MprArchiveStore
import com.vetmpr.mpr.data.MprPdfExporter
import com.vetmpr.mpr.data.NetworkMonitor
import com.vetmpr.mpr.domain.MprValidator
import com.vetmpr.mpr.model.MprSheet
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.togetherWith
import androidx.compose.animation.core.tween
import com.vetmpr.mpr.ui.components.AmbientGlowBackground
import com.vetmpr.mpr.ui.components.CentreDetailsCard
import com.vetmpr.mpr.ui.components.PhotoScannerCard
import com.vetmpr.mpr.ui.components.PortalAutoFillDialog
import com.vetmpr.mpr.ui.components.ProformaActivityOverviewCard
import com.vetmpr.mpr.ui.components.ReviewDialog
import com.vetmpr.mpr.ui.components.SystemHubDialog
import com.vetmpr.mpr.ui.sheets.Sheet1TreatmentView
import com.vetmpr.mpr.ui.sheets.Sheet2And3BreedingView
import com.vetmpr.mpr.ui.sheets.Sheet4VaccinationView
import com.vetmpr.mpr.ui.sheets.Sheet5AmountDepositView
import com.vetmpr.mpr.ui.sheets.Sheet6AttendanceView
import com.vetmpr.mpr.ui.theme.Grid
import com.vetmpr.mpr.ui.theme.Radii
import com.vetmpr.mpr.ui.theme.TabularTotalTextStyle
import com.vetmpr.mpr.ui.theme.ThemeMode
import com.vetmpr.mpr.viewmodel.VetMprViewModel

private data class SheetTab(val sheet: MprSheet, val navLabel: String, val icon: ImageVector)

@Composable
fun VetMprHomeScreen(
    viewModel: VetMprViewModel,
    themeMode: ThemeMode = ThemeMode.DARK,
    onThemeModeChange: (ThemeMode) -> Unit = {}
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val ctx = LocalContext.current
    var showClearDialog by rememberSaveable { mutableStateOf(false) }
    var showControlCenter by rememberSaveable { mutableStateOf(false) }
    var showPortalHub by rememberSaveable { mutableStateOf(false) }
    var showArchiveTab by rememberSaveable { mutableStateOf(false) }
    val isOnline = remember(state.aiState, showControlCenter, showPortalHub) { NetworkMonitor.isOnline(ctx) }

    val printAll: () -> Unit = {
        try {
            MprArchiveStore.saveCurrentMonth(ctx, state.editableCells)
            viewModel.refreshArchive()
            MprPdfExporter.printPdf(ctx, state.computedCells, null)
        } catch (e: Exception) {
            viewModel.setStatusMessage("Print error: ${e.message}", isError = true)
        }
    }

    val downloadAll: () -> Unit = {
        try {
            val savedRec = MprArchiveStore.saveCurrentMonth(ctx, state.editableCells)
            viewModel.refreshArchive()
            val savedName = MprPdfExporter.saveToDownloads(ctx, state.computedCells, null)
            val archNote = savedRec?.let { " • मासिक रिकॉर्ड सेव (${it.label})" }.orEmpty()
            viewModel.setStatusMessage("✅ PDF डाउनलोड हो गई (Downloads folder): $savedName$archNote", isError = false)
        } catch (e: Exception) {
            viewModel.setStatusMessage("Download error: ${e.message}", isError = true)
        }
    }

    val downloadYearly: () -> Unit = {
        try {
            // Ensure current month is included before generating yearly cumulative report
            MprArchiveStore.saveCurrentMonth(ctx, state.editableCells)
            viewModel.refreshArchive()
            val records = MprArchiveStore.list(ctx)
            if (records.isEmpty()) {
                viewModel.setStatusMessage("वार्षिक PDF के लिए पहले किसी महीने का डेटा भरकर सेव करें।", isError = true)
            } else {
                val savedName = MprPdfExporter.saveYearlyToDownloads(ctx, records)
                viewModel.setStatusMessage("✅ वार्षिक PDF (Apr–Mar, ${records.size} माह) Downloads में सेव: $savedName", isError = false)
            }
        } catch (e: Exception) {
            viewModel.setStatusMessage("Yearly PDF error: ${e.message}", isError = true)
        }
    }

    val downloadCurrent: () -> Unit = {
        try {
            val savedName = MprPdfExporter.saveToDownloads(ctx, state.computedCells, state.activeSheet)
            viewModel.setStatusMessage("✅ PDF डाउनलोड हो गई (Downloads folder): $savedName", isError = false)
        } catch (e: Exception) {
            viewModel.setStatusMessage("Download error: ${e.message}", isError = true)
        }
    }

    val shareAll: () -> Unit = {
        try {
            MprArchiveStore.saveCurrentMonth(ctx, state.editableCells)
            viewModel.refreshArchive()
            val file = MprPdfExporter.exportAll(ctx, state.computedCells)
            val uri = FileProvider.getUriForFile(ctx, "${ctx.packageName}.fileprovider", file)
            val intent = Intent(Intent.ACTION_SEND).apply {
                type = "application/pdf"
                putExtra(Intent.EXTRA_STREAM, uri)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            ctx.startActivity(Intent.createChooser(intent, "Share Vet MPR 4-Proforma PDF"))
        } catch (e: Exception) {
            viewModel.setStatusMessage("Share error: ${e.message}", isError = true)
        }
    }

    val warningsCount = remember(state.computedCells) {
        MprValidator.validate(state.computedCells).count {
            it.message.contains("mismatch", ignoreCase = true) ||
                it.message.contains("negative", ignoreCase = true)
        }
    }

    AmbientGlowBackground {
        Scaffold(
            containerColor = Color.Transparent,
            topBar = {
                BrandTopBar(
                    geminiActive = state.geminiSaved || state.serverProxyActive,
                    serverProxyActive = state.serverProxyActive,
                    isOnline = isOnline,
                    onControlCenterClick = { showControlCenter = true },
                    onPrintClick = printAll,
                    onClearClick = { showClearDialog = true }
                )
            },
            bottomBar = {
                ProfessionalBottomNav(
                    activeSheet = state.activeSheet,
                    isArchiveSelected = showArchiveTab,
                    filledCounts = state.sheetFilledCounts,
                    archiveCount = state.archivedRecords.size,
                    onSelect = { sheet ->
                        showArchiveTab = false
                        viewModel.selectSheet(sheet)
                    },
                    onSelectArchive = {
                        viewModel.refreshArchive()
                        showArchiveTab = true
                    }
                )
            }
        ) { padding ->
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(padding)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(Grid.Base)
            ) {
                Spacer(modifier = Modifier.height(Grid.Unit))

                if (showArchiveTab) {
                    SavedMprArchiveView(
                        records = state.archivedRecords,
                        onSaveCurrentMonth = { viewModel.saveCurrentMonthToArchive() },
                        onLoadRecord = { rec ->
                            viewModel.loadArchivedMonth(rec)
                            showArchiveTab = false
                        },
                        onPrintRecord = { rec ->
                            try {
                                val computed = com.vetmpr.mpr.domain.MprCalculator.recalculate(rec.cells)
                                MprPdfExporter.printPdf(ctx, computed, null)
                            } catch (e: Exception) {
                                viewModel.setStatusMessage("Print error: ${e.message}", isError = true)
                            }
                        },
                        onDownloadRecordPdf = { rec ->
                            try {
                                val computed = com.vetmpr.mpr.domain.MprCalculator.recalculate(rec.cells)
                                val savedName = MprPdfExporter.saveToDownloads(ctx, computed, null)
                                viewModel.setStatusMessage("✅ ${rec.label} PDF सेव: $savedName", isError = false)
                            } catch (e: Exception) {
                                viewModel.setStatusMessage("Download error: ${e.message}", isError = true)
                            }
                        },
                        onDownloadYearlyPdf = downloadYearly,
                        onDeleteRecord = { id -> viewModel.deleteArchivedMonth(id) },
                        modifier = Modifier.padding(horizontal = Grid.Base)
                    )
                    Spacer(modifier = Modifier.height(Grid.Section))
                    return@Column
                }

                // 1) Shared Centre / Institution Profile (applies to ALL 4 proformas & PDF print header)
                CentreDetailsCard(
                    centerName = state.editableCells["meta_center"].orEmpty(),
                    district = state.editableCells["meta_district"].orEmpty(),
                    block = state.editableCells["meta_block"].orEmpty(),
                    month = state.editableCells["meta_month"].orEmpty(),
                    date = state.editableCells["meta_date"].orEmpty(),
                    onCenterNameChange = { viewModel.updateCenterName(it) },
                    onDistrictChange = { viewModel.updateDistrict(it) },
                    onBlockChange = { viewModel.updateBlock(it) },
                    onMonthChange = { viewModel.updateAllMonths(it) },
                    onDateChange = { viewModel.updateSharedDate(it) },
                    modifier = Modifier.padding(horizontal = Grid.Base)
                )

                // 2) Executive KPI Summary Strip (8-point rhythm, exact 4-page order)
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState())
                        .padding(horizontal = Grid.Base),
                    horizontalArrangement = Arrangement.spacedBy(Grid.Unit)
                ) {
                    ExecutiveKpiCard(
                        label = "1. उपचार (M)",
                        value = state.kpiSummary.treatedTotalMonth,
                        icon = Icons.Default.MedicalServices,
                        accentColor = MaterialTheme.colorScheme.primary,
                        containerColor = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.6f)
                    )
                    ExecutiveKpiCard(
                        label = "2. टीकाकरण",
                        value = state.kpiSummary.vaccinationsMonth,
                        icon = Icons.Default.Vaccines,
                        accentColor = MaterialTheme.colorScheme.tertiary,
                        containerColor = MaterialTheme.colorScheme.tertiaryContainer.copy(alpha = 0.7f)
                    )
                    ExecutiveKpiCard(
                        label = "3. कन्वेंशन AI",
                        value = state.kpiSummary.conventionalAiMonth,
                        icon = Icons.Default.Pets,
                        accentColor = MaterialTheme.colorScheme.primary,
                        containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.78f)
                    )
                    ExecutiveKpiCard(
                        label = "4. सेक्स सॉर्ट AI",
                        value = state.kpiSummary.sexSortedAiMonth,
                        icon = Icons.Default.Biotech,
                        accentColor = MaterialTheme.colorScheme.secondary,
                        containerColor = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.68f)
                    )
                    ExecutiveKpiCard(
                        label = "5. शुल्क जमा (₹)",
                        value = state.kpiSummary.totalFeesDepositedRs,
                        icon = Icons.Default.CurrencyRupee,
                        accentColor = MaterialTheme.colorScheme.tertiary,
                        containerColor = MaterialTheme.colorScheme.tertiaryContainer.copy(alpha = 0.5f)
                    )
                    ExecutiveKpiCard(
                        label = "6. उपस्थिति (स्टाफ़)",
                        value = state.kpiSummary.staffPresentRows,
                        icon = Icons.Default.People,
                        accentColor = MaterialTheme.colorScheme.primary,
                        containerColor = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.52f)
                    )
                }

                // 2b) Live Visual Dashboard Overview (6-Proforma Animated Bar Chart)
                ProformaActivityOverviewCard(
                    kpi = state.kpiSummary,
                    modifier = Modifier.padding(horizontal = Grid.Base)
                )

                // 3) ONLY ONE Data Entry Option: Photo Capture / Upload (rough notes -> 6 proformas!)
                PhotoScannerCard(
                    photos = state.photos,
                    aiState = state.aiState,
                    statusBanner = state.statusBanner,
                    statusIsError = state.statusIsError,
                    progressText = state.progressText,
                    scanTargetSheet = state.scanTargetSheet,
                    activePageSheet = state.activeSheet,
                    onSelectTargetSheet = { viewModel.selectScanTargetSheet(it) },
                    onPhotosAdded = { viewModel.onPhotosAdded(it) },
                    onPhotoRemoved = { viewModel.onPhotoRemoved(it) },
                    onRotatePhoto = { viewModel.rotatePhoto90(it) },
                    onClearPhotos = { viewModel.clearPhotos() },
                    onAnalyzeClick = { viewModel.analyzePhotosAndFill() },
                    geminiSaved = state.geminiSaved,
                    maskedKey = state.maskedKey,
                    keyVerified = state.keyVerified,
                    verifiedModel = state.verifiedModel,
                    thinkingMode = state.thinkingMode,
                    isTestingKey = state.isTestingKey,
                    serverProxyUrl = state.serverProxyUrl,
                    serverProxyActive = state.serverProxyActive,
                    onSaveProxyUrl = { viewModel.saveServerProxyUrl(it) },
                    onClearProxyUrl = { viewModel.clearServerProxyUrl() },
                    onSaveKey = { viewModel.saveGeminiKey(it) },
                    onClearKey = { viewModel.clearGeminiKey() },
                    onTestKey = { viewModel.testGeminiKey() },
                    onThinkingModeChange = { viewModel.setThinkingMode(it) },
                    modifier = Modifier.padding(horizontal = Grid.Base)
                )

                // 4) Print / Download / Share / Yearly PDF / Online Portal Bar
                PrintExportBar(
                    activeSheetTitle = state.activeSheet.shortTitle,
                    onPrintAll = printAll,
                    onDownloadAll = downloadAll,
                    onDownloadCurrent = downloadCurrent,
                    onShareAll = shareAll,
                    onDownloadYearly = downloadYearly,
                    onOpenPortal = { showPortalHub = true },
                    modifier = Modifier.padding(horizontal = Grid.Base)
                )

                // 5) Validation Warning Pill (if any total mismatch / negative balance)
                if (warningsCount > 0) {
                    Surface(
                        shape = Radii.MediumShape,
                        color = MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.92f),
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.error.copy(alpha = 0.35f)),
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = Grid.Base)
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = Grid.Base, vertical = Grid.Unit),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(Grid.Unit)
                        ) {
                            Icon(
                                imageVector = Icons.Default.Warning,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.error,
                                modifier = Modifier.size(18.dp)
                            )
                            Text(
                                text = "$warningsCount टोटल/बैलेंस चेक ज़रूरी है — नीचे संबंधित प्रपत्र जाँचें।",
                                style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.SemiBold),
                                color = MaterialTheme.colorScheme.onErrorContainer
                            )
                        }
                    }
                }

                // 5b) Undo banner (restores state before last Photo Apply or Clear in 1 tap!)
                if (state.canUndo) {
                    Surface(
                        shape = Radii.MediumShape,
                        color = Color(0xFF2B2212),
                        border = BorderStroke(1.dp, Color(0xFFF5B74C).copy(alpha = 0.55f)),
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = Grid.Base)
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = Grid.Base, vertical = Grid.Unit),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(
                                text = state.undoLabel.ifBlank { "पिछला डेटा वापस लाएं" },
                                style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.Medium),
                                color = Color(0xFFFDE68A),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f)
                            )
                            TextButton(
                                onClick = { viewModel.undoLastAction() },
                                contentPadding = PaddingValues(horizontal = Grid.Unit, vertical = Grid.Half),
                                modifier = Modifier.testTag("undo_last_action_button")
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Undo,
                                    contentDescription = "Undo",
                                    tint = Color(0xFFF5B74C),
                                    modifier = Modifier.size(16.dp)
                                )
                                Spacer(modifier = Modifier.width(Grid.Half))
                                Text(
                                    text = "वापस लाएं",
                                    color = Color(0xFFF5B74C),
                                    fontWeight = FontWeight.Bold,
                                    style = MaterialTheme.typography.labelMedium
                                )
                            }
                        }
                    }
                }

                // 6) Active Official Proforma Header Strip + Visible Clear Button
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = Grid.Base),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(Grid.Unit),
                        modifier = Modifier.weight(1f)
                    ) {
                        Box(
                            modifier = Modifier
                                .size(width = Grid.Half, height = Grid.Base)
                                .clip(Radii.PillShape)
                                .background(MaterialTheme.colorScheme.primary)
                        )
                        Text(
                            text = "${state.activeSheet.shortTitle} • ${state.activeSheet.hindiHint}",
                            style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
                            color = MaterialTheme.colorScheme.onBackground,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    val filled = state.sheetFilledCounts[state.activeSheet] ?: 0
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(Grid.Unit)
                    ) {
                        Surface(
                            shape = Radii.PillShape,
                            color = if (filled > 0) {
                                MaterialTheme.colorScheme.tertiaryContainer
                            } else {
                                MaterialTheme.colorScheme.surfaceVariant
                            }
                        ) {
                            Text(
                                text = if (filled > 0) "$filled खाने" else "खाली",
                                style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                                color = if (filled > 0) {
                                    MaterialTheme.colorScheme.onTertiaryContainer
                                } else {
                                    MaterialTheme.colorScheme.onSurfaceVariant
                                },
                                modifier = Modifier.padding(horizontal = Grid.Unit, vertical = Grid.Half)
                            )
                        }
                        OutlinedButton(
                            onClick = { showClearDialog = true },
                            shape = Radii.PillShape,
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.error.copy(alpha = 0.6f)),
                            contentPadding = PaddingValues(horizontal = Grid.Unit, vertical = Grid.Half),
                            modifier = Modifier
                                .heightIn(min = Grid.Section)
                                .testTag("clear_data_button")
                        ) {
                            Icon(
                                imageVector = Icons.Default.DeleteSweep,
                                contentDescription = "Clear data",
                                tint = MaterialTheme.colorScheme.error,
                                modifier = Modifier.size(16.dp)
                            )
                            Spacer(modifier = Modifier.width(Grid.Half))
                            Text(
                                text = "साफ़ करें",
                                style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                                color = MaterialTheme.colorScheme.error,
                                maxLines = 1
                            )
                        }
                    }
                }

                // 7) Active Official Proforma View (smooth AnimatedContent transition + 16dp gutters)
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = Grid.Base)
                ) {
                    AnimatedContent(
                        targetState = state.activeSheet,
                        transitionSpec = {
                            (fadeIn(tween(240)) + slideInVertically(tween(240)) { it / 18 }) togetherWith
                                fadeOut(tween(180))
                        },
                        label = "proforma_transition"
                    ) { targetSheet ->
                        when (targetSheet) {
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
                            MprSheet.AMOUNT_DEPOSIT -> Sheet5AmountDepositView(
                                computedCells = state.computedCells,
                                aiFilledKeys = state.aiFilledKeys,
                                onCellChange = { id, v -> viewModel.updateCell(id, v) },
                                onSyncFromBreeding = { viewModel.syncAmountDepositFromBreeding() }
                            )
                            MprSheet.ATTENDANCE -> Sheet6AttendanceView(
                                computedCells = state.computedCells,
                                aiFilledKeys = state.aiFilledKeys,
                                onCellChange = { id, v -> viewModel.updateCell(id, v) },
                                onFillAllPresentForRow = { rowIdx -> viewModel.fillAllPresentForRow(rowIdx) },
                                onCountLeavesFromGrid = { viewModel.countAttendanceLeavesFromGrid() }
                            )
                        }
                    }
                }

                Spacer(modifier = Modifier.height(Grid.Section))
            }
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
        val activeSheet = state.activeSheet
        AlertDialog(
            onDismissRequest = { showClearDialog = false },
            shape = RoundedCornerShape(20.dp),
            title = {
                Text(
                    text = "डेटा साफ़ करें (Clear Data)",
                    style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold)
                )
            },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        text = "चुनें कि आप क्या साफ़ करना चाहते हैं (गलती होने पर 'वापस लाएं' से फिर वापस आ जाएगा):",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    // Option 1: Active sheet ONLY
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f),
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                        onClick = {
                            viewModel.clearActiveSheet()
                            showClearDialog = false
                        },
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("clear_active_sheet_option")
                    ) {
                        Column(modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp)) {
                            Text(
                                text = "सिर्फ़ ${activeSheet.shortTitle} साफ़ करें",
                                style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Bold),
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            Text(
                                text = "${activeSheet.hindiHint} के आँकड़े हटेंगे • बाकी 3 प्रपत्र सुरक्षित रहेंगे",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                    // Option 2: All 6 sheets (keep Centre details)
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.45f),
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.error.copy(alpha = 0.35f)),
                        onClick = {
                            viewModel.clearAllData()
                            showClearDialog = false
                        },
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("clear_all_sheets_option")
                    ) {
                        Column(modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp)) {
                            Text(
                                text = "सभी 6 प्रपत्रों का डेटा साफ़ करें",
                                style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Bold),
                                color = MaterialTheme.colorScheme.error
                            )
                            Text(
                                text = "नया महीना शुरू करें • केंद्र नाम, ब्लॉक और ज़िला सुरक्षित रहेंगे",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onErrorContainer
                            )
                        }
                    }
                    // Option 3: Full reset including Centre details (API key stays safe!)
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.85f),
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.error.copy(alpha = 0.6f)),
                        onClick = {
                            viewModel.clearAllIncludingCentre()
                            showClearDialog = false
                        },
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("clear_everything_option")
                    ) {
                        Column(modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp)) {
                            Text(
                                text = "सब कुछ साफ़ करें (केंद्र विवरण सहित)",
                                style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Bold),
                                color = MaterialTheme.colorScheme.error
                            )
                            Text(
                                text = "बिल्कुल खाली नया फॉर्म • आपकी saved API Key सुरक्षित रहेगी",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onErrorContainer
                            )
                        }
                    }
                }
            },
            confirmButton = {},
            dismissButton = {
                TextButton(onClick = { showClearDialog = false }) { Text("रद्द करें") }
            }
        )
    }

    if (showControlCenter) {
        SystemHubDialog(
            computedCells = state.computedCells,
            editableCells = state.editableCells,
            aiFilledKeys = state.aiFilledKeys,
            filledCounts = state.sheetFilledCounts,
            themeMode = themeMode,
            onThemeModeChange = onThemeModeChange,
            onJumpToSheet = { viewModel.selectSheet(it) },
            onSaveArchiveSnapshot = { label -> viewModel.saveArchiveSnapshot(label) },
            onRestoreArchive = { snap -> viewModel.restoreArchiveSnapshot(snap) },
            onImportBackupCells = { cells, added -> viewModel.importBackupCells(cells, added) },
            onStatusToast = { msg, err -> viewModel.setStatusMessage(msg, err) },
            onDismiss = { showControlCenter = false }
        )
    }

    if (showPortalHub) {
        PortalAutoFillDialog(
            computedCells = state.computedCells,
            onStatusToast = { msg, err -> viewModel.setStatusMessage(msg, err) },
            onDismiss = { showPortalHub = false }
        )
    }
}

@Composable
private fun BrandTopBar(
    geminiActive: Boolean,
    serverProxyActive: Boolean = false,
    isOnline: Boolean,
    onControlCenterClick: () -> Unit,
    onPrintClick: () -> Unit,
    onClearClick: () -> Unit
) {
    Surface(
        color = Color.Transparent,
        contentColor = Color.White,
        shadowElevation = 6.dp
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .background(
                    brush = androidx.compose.ui.graphics.Brush.linearGradient(
                        colors = listOf(
                            com.vetmpr.mpr.ui.theme.BrandGradientStart,
                            com.vetmpr.mpr.ui.theme.BrandGradientMid,
                            com.vetmpr.mpr.ui.theme.BrandGradientEnd
                        )
                    )
                )
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .statusBarsPadding()
                .padding(horizontal = Grid.Base, vertical = Grid.Unit),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(Grid.Unit),
                    modifier = Modifier.weight(1f)
                ) {
                    Surface(
                        shape = Radii.SmallShape,
                        color = Color.White.copy(alpha = 0.2f),
                        border = BorderStroke(1.dp, Color.White.copy(alpha = 0.36f)),
                        contentColor = Color.White,
                        modifier = Modifier.size(40.dp)
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                imageVector = Icons.Default.MedicalServices,
                                contentDescription = "Vet MPR Logo",
                                modifier = Modifier.size(22.dp)
                            )
                        }
                    }
                    Column {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(Grid.Unit)
                        ) {
                            Text(
                                text = "Vet MPR",
                                style = MaterialTheme.typography.titleLarge.copy(
                                    fontWeight = FontWeight.ExtraBold,
                                    letterSpacing = (-0.2).sp
                                ),
                                color = Color.White
                            )
                            Surface(
                                shape = Radii.PillShape,
                                color = Color.White.copy(alpha = 0.22f),
                                border = BorderStroke(0.6.dp, Color.White.copy(alpha = 0.32f))
                            ) {
                                Text(
                                    text = "v5.0",
                                    style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                                    color = Color.White,
                                    modifier = Modifier.padding(horizontal = Grid.Unit, vertical = 2.dp)
                                )
                            }
                        }
                        Spacer(modifier = Modifier.height(2.dp))
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(Grid.Half)
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(Grid.Unit)
                                    .clip(CircleShape)
                                    .background(if (isOnline) Color(0xFF4ADE80) else Color(0xFFFBBF24))
                            )
                            Text(
                                text = when {
                                    !isOnline -> "Offline Mode • Auto-Save Ready"
                                    serverProxyActive -> "Online • Server AI (No Key Needed)"
                                    geminiActive -> "Online • Cloud + Offline AI"
                                    else -> "Online • Offline AI Ready"
                                },
                                style = MaterialTheme.typography.labelSmall,
                                color = Color.White.copy(alpha = 0.92f),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(0.dp)
                ) {
                    IconButton(
                        onClick = onControlCenterClick,
                        modifier = Modifier.testTag("control_center_button")
                    ) {
                        Icon(
                            imageVector = Icons.Default.VerifiedUser,
                            contentDescription = "Analytics, Search, Backup & Security",
                            tint = Color.White
                        )
                    }
                    IconButton(onClick = onPrintClick) {
                        Icon(
                            imageVector = Icons.Default.Print,
                            contentDescription = "Print all 4 proformas",
                            tint = Color.White
                        )
                    }
                    IconButton(onClick = onClearClick) {
                        Icon(
                            imageVector = Icons.Default.DeleteSweep,
                            contentDescription = "Clear monthly data",
                            tint = Color.White.copy(alpha = 0.92f)
                        )
                    }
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
    val dark = com.vetmpr.mpr.ui.theme.LocalIsDarkTheme.current
    Surface(
        shape = Radii.MediumShape,
        color = MaterialTheme.colorScheme.surface.copy(alpha = if (dark) 0.90f else 0.94f),
        border = BorderStroke(1.dp, accentColor.copy(alpha = if (dark) 0.36f else 0.24f)),
        shadowElevation = 3.dp
    ) {
        Row(
            modifier = Modifier.padding(end = Grid.Base),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .width(Grid.Half)
                    .height(56.dp)
                    .background(accentColor)
            )
            Spacer(modifier = Modifier.width(Grid.Unit))
            Row(
                modifier = Modifier.padding(vertical = Grid.Unit),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(Grid.Unit)
            ) {
                Surface(
                    shape = Radii.SmallShape,
                    color = containerColor,
                    contentColor = accentColor,
                    modifier = Modifier.size(36.dp)
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            imageVector = icon,
                            contentDescription = label,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }
                Column {
                    Text(
                        text = label,
                        style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Medium),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1
                    )
                    Text(
                        text = value,
                        style = TabularTotalTextStyle.copy(
                            fontSize = com.vetmpr.mpr.ui.theme.TypeScale.Large,
                            lineHeight = 22.sp,
                            fontWeight = FontWeight.ExtraBold
                        ),
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1
                    )
                }
            }
        }
    }
}

@Composable
private fun PrintExportBar(
    activeSheetTitle: String,
    onPrintAll: () -> Unit,
    onDownloadAll: () -> Unit,
    onDownloadCurrent: () -> Unit,
    onShareAll: () -> Unit,
    onDownloadYearly: () -> Unit,
    onOpenPortal: () -> Unit,
    modifier: Modifier = Modifier
) {
    val dark = com.vetmpr.mpr.ui.theme.LocalIsDarkTheme.current
    Card(
        modifier = modifier.fillMaxWidth(),
        shape = Radii.MediumShape,
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surface.copy(alpha = if (dark) 0.90f else 0.94f)
        ),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = if (dark) 0.30f else 0.18f)),
        elevation = CardDefaults.cardElevation(defaultElevation = 3.dp)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(Grid.Base),
            verticalArrangement = Arrangement.spacedBy(Grid.Unit)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "प्रिंट, डाउनलोड व ऑनलाइन पोर्टल",
                    style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
                    color = MaterialTheme.colorScheme.onSurface
                )
                Text(
                    text = "हस्ताक्षर व मुहर सहित",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(Grid.Unit)
            ) {
                Button(
                    onClick = onPrintAll,
                    shape = Radii.SmallShape,
                    contentPadding = PaddingValues(horizontal = Grid.Unit, vertical = Grid.Unit),
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 48.dp)
                ) {
                    Icon(Icons.Default.Print, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(Grid.Half))
                    Text("प्रिंट", maxLines = 1)
                }
                Button(
                    onClick = onDownloadAll,
                    shape = Radii.SmallShape,
                    contentPadding = PaddingValues(horizontal = Grid.Unit, vertical = Grid.Unit),
                    modifier = Modifier
                        .weight(1.25f)
                        .heightIn(min = 48.dp)
                ) {
                    Icon(Icons.Default.Download, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(Grid.Half))
                    Text("डाउनलोड PDF", maxLines = 1)
                }
                OutlinedButton(
                    onClick = onShareAll,
                    shape = Radii.SmallShape,
                    contentPadding = PaddingValues(horizontal = Grid.Unit, vertical = Grid.Unit),
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 48.dp)
                ) {
                    Icon(Icons.Default.Share, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(Grid.Half))
                    Text("शेयर", maxLines = 1)
                }
            }
            OutlinedButton(
                onClick = onOpenPortal,
                shape = Radii.SmallShape,
                border = BorderStroke(1.2.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.65f)),
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 48.dp)
                    .testTag("open_portal_autofill_button")
            ) {
                Icon(
                    imageVector = Icons.Default.Language,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(18.dp)
                )
                Spacer(modifier = Modifier.width(Grid.Unit))
                Text(
                    text = "ऑनलाइन पोर्टल पर AI से डेटा भरें",
                    style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Bold),
                    color = MaterialTheme.colorScheme.primary,
                    maxLines = 1
                )
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                TextButton(
                    onClick = onDownloadYearly,
                    contentPadding = PaddingValues(horizontal = Grid.Half, vertical = 0.dp)
                ) {
                    Icon(Icons.Default.Download, contentDescription = null, modifier = Modifier.size(14.dp))
                    Spacer(modifier = Modifier.width(Grid.Half))
                    Text("वार्षिक PDF (Apr–Mar)", style = MaterialTheme.typography.labelSmall)
                }
                TextButton(
                    onClick = onDownloadCurrent,
                    contentPadding = PaddingValues(horizontal = Grid.Half, vertical = 0.dp)
                ) {
                    Icon(Icons.Default.Download, contentDescription = null, modifier = Modifier.size(14.dp))
                    Spacer(modifier = Modifier.width(Grid.Half))
                    Text("सिर्फ़ $activeSheetTitle डाउनलोड", style = MaterialTheme.typography.labelSmall)
                }
            }
        }
    }
}

@Composable
private fun ProfessionalBottomNav(
    activeSheet: MprSheet,
    isArchiveSelected: Boolean = false,
    filledCounts: Map<MprSheet, Int>,
    archiveCount: Int = 0,
    onSelect: (MprSheet) -> Unit,
    onSelectArchive: () -> Unit = {}
) {
    val dark = com.vetmpr.mpr.ui.theme.LocalIsDarkTheme.current
    val tabs = listOf(
        SheetTab(MprSheet.TREATMENT, "1. उपचार", Icons.Default.MedicalServices),
        SheetTab(MprSheet.VACCINATION, "2. टीकाकरण", Icons.Default.Vaccines),
        SheetTab(MprSheet.CONVENTIONAL, "3. कन्वेंशन", Icons.Default.Pets),
        SheetTab(MprSheet.SEX_SORTED, "4. सेक्स सॉर्ट", Icons.Default.Biotech),
        SheetTab(MprSheet.AMOUNT_DEPOSIT, "5. शुल्क जमा", Icons.Default.CurrencyRupee),
        SheetTab(MprSheet.ATTENDANCE, "6. उपस्थिति", Icons.Default.People)
    )
    Surface(
        color = MaterialTheme.colorScheme.surface.copy(alpha = if (dark) 0.94f else 0.96f),
        border = BorderStroke(0.8.dp, MaterialTheme.colorScheme.outlineVariant),
        shadowElevation = 8.dp
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = 6.dp, vertical = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            tabs.forEach { tab ->
                val selected = !isArchiveSelected && tab.sheet == activeSheet
                val count = filledCounts[tab.sheet] ?: 0
                BottomNavTabPill(
                    label = tab.navLabel,
                    icon = tab.icon,
                    selected = selected,
                    badgeCount = count,
                    badgeColor = if (selected) MaterialTheme.colorScheme.tertiary else MaterialTheme.colorScheme.secondary,
                    tag = "sheet_tab_${tab.sheet.index}",
                    onClick = { onSelect(tab.sheet) }
                )
            }
            // 7th Tab: Saved Monthly MPR Archive (Date / Month Lookup!)
            BottomNavTabPill(
                label = "7. रिकॉर्ड",
                icon = Icons.Default.CalendarMonth,
                selected = isArchiveSelected,
                badgeCount = archiveCount,
                badgeColor = if (isArchiveSelected) MaterialTheme.colorScheme.tertiary else MaterialTheme.colorScheme.primary,
                tag = "archive_tab",
                onClick = onSelectArchive
            )
        }
    }
}

@Composable
private fun BottomNavTabPill(
    label: String,
    icon: ImageVector,
    selected: Boolean,
    badgeCount: Int,
    badgeColor: Color,
    tag: String,
    onClick: () -> Unit
) {
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(12.dp),
        color = if (selected) MaterialTheme.colorScheme.primaryContainer else Color.Transparent,
        modifier = Modifier
            .widthIn(min = 76.dp)
            .testTag(tag)
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
            horizontalAlignment = androidx.compose.ui.Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(3.dp)
        ) {
            if (badgeCount > 0) {
                BadgedBox(
                    badge = {
                        Badge(containerColor = badgeColor) {
                            Text(if (badgeCount > 99) "99+" else badgeCount.toString())
                        }
                    }
                ) {
                    Icon(
                        imageVector = icon,
                        contentDescription = label,
                        tint = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(20.dp)
                    )
                }
            } else {
                Icon(
                    imageVector = icon,
                    contentDescription = label,
                    tint = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(20.dp)
                )
            }
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall.copy(
                    fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium
                ),
                color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}
