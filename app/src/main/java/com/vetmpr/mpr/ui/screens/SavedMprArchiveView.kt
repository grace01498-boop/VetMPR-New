package com.vetmpr.mpr.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CalendarMonth
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.Print
import androidx.compose.material.icons.filled.Save
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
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
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.vetmpr.mpr.domain.MprArchiveLookup
import com.vetmpr.mpr.domain.MprCalculator
import com.vetmpr.mpr.domain.MprMonthRecord
import com.vetmpr.mpr.ui.components.DatePickerField
import com.vetmpr.mpr.ui.components.MonthPickerField
import com.vetmpr.mpr.ui.theme.BrandGradientEnd
import com.vetmpr.mpr.ui.theme.BrandGradientStart
import com.vetmpr.mpr.ui.theme.TabularTotalTextStyle

/**
 * Dedicated Saved Monthly MPR Archive Tab:
 * - Every month's MPR is auto-saved when filled/edited/exported.
 * - Pick any Date (e.g. 16/06/2026) and/or Month (e.g. June / February) to
 *   instantly find, open back into all 4 proformas, or print/export its PDF.
 */
@Composable
fun SavedMprArchiveView(
    records: List<MprMonthRecord>,
    onSaveCurrentMonth: () -> Unit,
    onLoadRecord: (MprMonthRecord) -> Unit,
    onPrintRecord: (MprMonthRecord) -> Unit,
    onDownloadRecordPdf: (MprMonthRecord) -> Unit,
    onDownloadYearlyPdf: () -> Unit,
    onDeleteRecord: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    var filterMonth by rememberSaveable { mutableStateOf("") }
    var filterDate by rememberSaveable { mutableStateOf("") }
    var filterFy by rememberSaveable { mutableStateOf("") }
    var pendingDelete by remember { mutableStateOf<MprMonthRecord?>(null) }

    val availableFys = remember(records) {
        records.map { it.financialYear }.filter { it.isNotBlank() }.distinct().sortedDescending()
    }

    val filtered = remember(records, filterMonth, filterDate, filterFy) {
        MprArchiveLookup.filter(
            records = records,
            monthFilter = filterMonth,
            dateFilter = filterDate,
            fyFilter = filterFy
        )
    }

    val hasActiveFilter = filterMonth.isNotBlank() || filterDate.isNotBlank() || filterFy.isNotBlank()

    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        // 1) Attractive Hero Card with Date & Month Finder
        Card(
            shape = RoundedCornerShape(18.dp),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
            border = BorderStroke(1.2.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.22f)),
            elevation = CardDefaults.cardElevation(defaultElevation = 3.dp),
            modifier = Modifier.fillMaxWidth()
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
                    Box(
                        modifier = Modifier
                            .size(38.dp)
                            .clip(RoundedCornerShape(12.dp))
                            .background(Brush.linearGradient(listOf(BrandGradientStart, BrandGradientEnd))),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = Icons.Default.CalendarMonth,
                            contentDescription = "Saved MPR Archive",
                            tint = Color.White,
                            modifier = Modifier.size(21.dp)
                        )
                    }
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "मासिक रिकॉर्ड (Saved MPR History)",
                            style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Text(
                            text = "तारीख या माह चुनें (जैसे 16 तारीख + जून, या फरवरी) — तुरंत MPR निकालें",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }

                // Month & Date Picker Row
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    MonthPickerField(
                        label = "माह चुनें (June / Feb...)",
                        value = filterMonth,
                        onValueChange = { filterMonth = it },
                        testTagName = "archive_filter_month",
                        modifier = Modifier.weight(1f)
                    )
                    DatePickerField(
                        label = "तारीख (जैसे 16/06/2026)",
                        value = filterDate,
                        onValueChange = { picked ->
                            filterDate = picked
                            val mo = MprArchiveLookup.monthFromDate(picked)
                            if (mo.isNotEmpty()) filterMonth = mo
                        },
                        testTagName = "archive_filter_date",
                        modifier = Modifier.weight(1f)
                    )
                }

                // Financial Year filter chips
                if (availableFys.isNotEmpty()) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        FilterChip(
                            selected = filterFy.isEmpty(),
                            onClick = { filterFy = "" },
                            label = { Text("सभी वर्ष", style = MaterialTheme.typography.labelSmall) }
                        )
                        availableFys.forEach { fy ->
                            FilterChip(
                                selected = filterFy == fy,
                                onClick = { filterFy = fy },
                                label = { Text(fy, style = MaterialTheme.typography.labelSmall) }
                            )
                        }
                    }
                }

                // Save Current + Clear Filter + Yearly PDF Row
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Button(
                        onClick = onSaveCurrentMonth,
                        shape = RoundedCornerShape(12.dp),
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp),
                        modifier = Modifier
                            .weight(1.25f)
                            .heightIn(min = 44.dp)
                    ) {
                        Icon(Icons.Default.Save, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("वर्तमान माह सेव करें", maxLines = 1, style = MaterialTheme.typography.labelMedium)
                    }
                    OutlinedButton(
                        onClick = onDownloadYearlyPdf,
                        shape = RoundedCornerShape(12.dp),
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp),
                        modifier = Modifier
                            .weight(1f)
                            .heightIn(min = 44.dp)
                    ) {
                        Icon(Icons.Default.Download, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(5.dp))
                        Text("वार्षिक PDF", maxLines = 1, style = MaterialTheme.typography.labelMedium)
                    }
                }

                if (hasActiveFilter) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "${filtered.size} रिकॉर्ड मिले",
                            style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                            color = MaterialTheme.colorScheme.primary
                        )
                        TextButton(
                            onClick = {
                                filterMonth = ""
                                filterDate = ""
                                filterFy = ""
                            },
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp)
                        ) {
                            Icon(Icons.Default.Close, contentDescription = null, modifier = Modifier.size(14.dp))
                            Spacer(modifier = Modifier.width(4.dp))
                            Text("फ़िल्टर हटाएं", style = MaterialTheme.typography.labelSmall)
                        }
                    }
                }
            }
        }

        // 2) Saved Records List or Empty State
        if (filtered.isEmpty()) {
            Card(
                shape = RoundedCornerShape(18.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(24.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.CalendarMonth,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary.copy(alpha = 0.5f),
                        modifier = Modifier.size(44.dp)
                    )
                    Text(
                        text = if (records.isEmpty()) {
                            "अभी कोई मासिक रिकॉर्ड सेव नहीं है"
                        } else {
                            "इस तारीख / माह का कोई रिकॉर्ड नहीं मिला"
                        },
                        style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Text(
                        text = if (records.isEmpty()) {
                            "जैसे ही आप किसी माह की MPR भरेंगे, वह अपने-आप यहाँ सेव हो जाएगी — फिर तारीख या माह डालकर कभी भी निकाल सकते हैं।"
                        } else {
                            "दूसरा माह या तारीख चुनें, या 'फ़िल्टर हटाएं' दबाएं।"
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        } else {
            filtered.forEach { record ->
                ArchivedMonthCard(
                    record = record,
                    onLoad = { onLoadRecord(record) },
                    onPrint = { onPrintRecord(record) },
                    onDownload = { onDownloadRecordPdf(record) },
                    onDelete = { pendingDelete = record }
                )
            }
        }
    }

    pendingDelete?.let { target ->
        AlertDialog(
            onDismissRequest = { pendingDelete = null },
            shape = RoundedCornerShape(20.dp),
            title = { Text("${target.label} हटाएं?") },
            text = {
                Text("यह सेव किया हुआ मासिक रिकॉर्ड (${target.label}) आर्काइव से हट जाएगा।")
            },
            confirmButton = {
                Button(onClick = {
                    onDeleteRecord(target.id)
                    pendingDelete = null
                }) { Text("हटाएं") }
            },
            dismissButton = {
                TextButton(onClick = { pendingDelete = null }) { Text("रद्द करें") }
            }
        )
    }
}

@Composable
private fun ArchivedMonthCard(
    record: MprMonthRecord,
    onLoad: () -> Unit,
    onPrint: () -> Unit,
    onDownload: () -> Unit,
    onDelete: () -> Unit
) {
    val computed = remember(record.cells) { MprCalculator.recalculate(record.cells) }
    val kpi = remember(computed) { MprCalculator.computeKpiSummary(computed) }
    val centre = record.cells["meta_center"].orEmpty()
        .ifBlank { record.cells["s1_t1_lbl"].orEmpty() }
        .ifBlank { record.cells["s3_office"].orEmpty() }
    val dateStr = record.cells["meta_date"].orEmpty().ifBlank { record.cells["s1_date"].orEmpty() }

    Card(
        shape = RoundedCornerShape(18.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.16f)),
        elevation = CardDefaults.cardElevation(defaultElevation = 2.dp),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = MaterialTheme.colorScheme.primaryContainer,
                        contentColor = MaterialTheme.colorScheme.onPrimaryContainer
                    ) {
                        Text(
                            text = record.label,
                            style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Bold),
                            modifier = Modifier.padding(horizontal = 9.dp, vertical = 5.dp)
                        )
                    }
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = centre.ifBlank { "पशुचिकित्सा केंद्र" },
                            style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.SemiBold),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = if (dateStr.isNotBlank()) "दिनांक: $dateStr" else "FY ${record.financialYear}",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
                IconButton(onClick = onDelete) {
                    Icon(
                        imageVector = Icons.Default.Delete,
                        contentDescription = "Delete ${record.label}",
                        tint = MaterialTheme.colorScheme.error.copy(alpha = 0.85f),
                        modifier = Modifier.size(20.dp)
                    )
                }
            }

            // Mini KPI strip for all 4 proformas
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                ArchiveMiniPill("1. उपचार", kpi.treatedTotalMonth)
                ArchiveMiniPill("2. टीकाकरण", kpi.vaccinationsMonth)
                ArchiveMiniPill("3. कन्वें.", kpi.conventionalAiMonth)
                ArchiveMiniPill("4. सेक्स सॉर्ट", kpi.sexSortedAiMonth)
                ArchiveMiniPill("शुल्क", "₹${kpi.totalFeesDepositedRs}")
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Button(
                    onClick = onLoad,
                    shape = RoundedCornerShape(12.dp),
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 7.dp),
                    modifier = Modifier
                        .weight(1.25f)
                        .heightIn(min = 42.dp)
                ) {
                    Icon(Icons.Default.FolderOpen, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("खोलें (Load)", maxLines = 1, style = MaterialTheme.typography.labelMedium)
                }
                OutlinedButton(
                    onClick = onPrint,
                    shape = RoundedCornerShape(12.dp),
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 7.dp),
                    modifier = Modifier
                        .weight(0.9f)
                        .heightIn(min = 42.dp)
                ) {
                    Icon(Icons.Default.Print, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(4.dp))
                    Text("प्रिंट", maxLines = 1, style = MaterialTheme.typography.labelMedium)
                }
                OutlinedButton(
                    onClick = onDownload,
                    shape = RoundedCornerShape(12.dp),
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 7.dp),
                    modifier = Modifier
                        .weight(0.9f)
                        .heightIn(min = 42.dp)
                ) {
                    Icon(Icons.Default.Download, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(4.dp))
                    Text("PDF", maxLines = 1, style = MaterialTheme.typography.labelMedium)
                }
            }
        }
    }
}

@Composable
private fun ArchiveMiniPill(label: String, value: String) {
    Surface(
        shape = RoundedCornerShape(10.dp),
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.7f)
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 9.dp, vertical = 5.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1
            )
            Text(
                text = value,
                style = TabularTotalTextStyle.copy(fontSize = 12.5.sp, fontWeight = FontWeight.Bold),
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1
            )
        }
    }
}
