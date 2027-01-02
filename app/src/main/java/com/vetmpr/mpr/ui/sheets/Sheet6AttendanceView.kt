package com.vetmpr.mpr.ui.sheets

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Calculate
import androidx.compose.material.icons.filled.DoneAll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.vetmpr.mpr.model.MprSchemaSpec
import com.vetmpr.mpr.ui.components.LedgerCellInput
import com.vetmpr.mpr.ui.components.LedgerHeaderCell
import com.vetmpr.mpr.ui.components.LedgerRowLabelCell
import com.vetmpr.mpr.ui.components.MetaTextField
import com.vetmpr.mpr.ui.components.MonthPickerField
import com.vetmpr.mpr.ui.components.SectionAccordionCard
import com.vetmpr.mpr.ui.components.SwipeLedgerHint
import com.vetmpr.mpr.ui.theme.Grid
import com.vetmpr.mpr.ui.theme.Radii

@Composable
fun Sheet6AttendanceView(
    computedCells: Map<String, String>,
    aiFilledKeys: Set<String>,
    onCellChange: (String, String) -> Unit,
    onFillAllPresentForRow: (Int) -> Unit,
    onCountLeavesFromGrid: () -> Unit
) {
    val activeRowsMax = (1..MprSchemaSpec.s6MaxStaffRows).lastOrNull { r ->
        !computedCells["s6_r${r}_name"].isNullOrBlank() ||
            !computedCells["s6_r${r}_post"].isNullOrBlank()
    } ?: MprSchemaSpec.s6DefaultStaffRows
    var visibleRows by rememberSaveable {
        mutableIntStateOf(maxOf(MprSchemaSpec.s6DefaultStaffRows, activeRowsMax))
    }
    var dailyOpen by rememberSaveable { mutableStateOf(true) }
    var leaveOpen by rememberSaveable { mutableStateOf(true) }

    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Card(
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
            shape = Radii.MediumShape,
            elevation = CardDefaults.cardElevation(defaultElevation = 1.dp)
        ) {
            Column(modifier = Modifier.padding(14.dp)) {
                Text(
                    text = "प्रपत्र 6: राजस्थान सरकार — उपस्थिति प्रतिवेदन (16 से 15)",
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.primary
                )
                Text(
                    text = "कोड: P = उपस्थित · CL = आकस्मिक · WO = साप्ताहिक · GH = राजकीय · PL/ML/CCL",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(modifier = Modifier.height(10.dp))
                MetaTextField(
                    label = "कार्यालय (Office)",
                    value = computedCells["s6_office"].orEmpty(),
                    onValueChange = { onCellChange("s6_office", it) },
                    testTagName = "s6_office_input",
                    modifier = Modifier.fillMaxWidth()
                )
                Spacer(modifier = Modifier.height(8.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    MonthPickerField(
                        label = "उपस्थिति प्रतिवेदन माह",
                        value = computedCells["s6_month"].orEmpty(),
                        onValueChange = { onCellChange("s6_month", it) },
                        testTagName = "s6_month_input",
                        modifier = Modifier.weight(1.3f)
                    )
                    MetaTextField(
                        label = "वार्षिक CL सीमा",
                        value = computedCells["s6_cl_quota"].orEmpty().ifEmpty { MprSchemaSpec.s6DefaultClQuota.toString() },
                        onValueChange = { onCellChange("s6_cl_quota", it) },
                        testTagName = "s6_cl_quota_input",
                        modifier = Modifier.weight(0.7f)
                    )
                }
            }
        }

        // Table 1: Daily Attendance 16..31 to 1..15
        SectionAccordionCard(
            sectionNumber = "1",
            title = "दैनिक उपस्थिति (तारीख 16 से 15 — 31 दिन)",
            subtitle = "कार्मिक का नाम, पद व दिनांक 16–31 एवं 1–15 उपस्थिति चिह्न",
            summaryBadge = "${visibleRows} पंक्तियाँ",
            expanded = dailyOpen,
            onToggle = { dailyOpen = !dailyOpen }
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                OutlinedButton(
                    onClick = { if (visibleRows < MprSchemaSpec.s6MaxStaffRows) visibleRows++ },
                    enabled = visibleRows < MprSchemaSpec.s6MaxStaffRows,
                    shape = Radii.SmallShape,
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(4.dp))
                    Text("स्टाफ़ पंक्ति बढ़ाएं", maxLines = 1)
                }
                Button(
                    onClick = onCountLeavesFromGrid,
                    shape = Radii.SmallShape,
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                    modifier = Modifier.weight(1.2f)
                ) {
                    Icon(Icons.Default.Calculate, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(4.dp))
                    Text("अवकाश ऑटो-गिनें", maxLines = 1)
                }
            }
            SwipeLedgerHint()
            Column(modifier = Modifier.horizontalScroll(rememberScrollState())) {
                Row {
                    LedgerHeaderCell("कार्मिक का नाम", 124.dp, height = 40.dp)
                    LedgerHeaderCell("पद (Post)", 88.dp, height = 40.dp)
                    LedgerHeaderCell("Quick", 64.dp, height = 40.dp)
                    MprSchemaSpec.s6AttendanceDays.forEach { d ->
                        LedgerHeaderCell(d.toString(), 48.dp, height = 40.dp)
                    }
                }
                for (r in 1..visibleRows) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        LedgerCellInput(
                            cellId = "s6_r${r}_name",
                            value = computedCells["s6_r${r}_name"].orEmpty(),
                            onValueChange = { onCellChange("s6_r${r}_name", it) },
                            width = 124.dp,
                            isTextField = true,
                            isAiFilled = "s6_r${r}_name" in aiFilledKeys,
                            placeholder = "नाम $r"
                        )
                        LedgerCellInput(
                            cellId = "s6_r${r}_post",
                            value = computedCells["s6_r${r}_post"].orEmpty(),
                            onValueChange = { onCellChange("s6_r${r}_post", it) },
                            width = 88.dp,
                            isTextField = true,
                            isAiFilled = "s6_r${r}_post" in aiFilledKeys,
                            placeholder = "पद"
                        )
                        OutlinedButton(
                            onClick = { onFillAllPresentForRow(r) },
                            shape = Radii.SmallShape,
                            contentPadding = PaddingValues(horizontal = 4.dp, vertical = 0.dp),
                            modifier = Modifier
                                .width(64.dp)
                                .height(42.dp)
                                .padding(horizontal = 2.dp, vertical = 2.dp)
                        ) {
                            Icon(Icons.Default.DoneAll, contentDescription = "All P", modifier = Modifier.size(12.dp))
                            Spacer(modifier = Modifier.width(2.dp))
                            Text("P", style = MaterialTheme.typography.labelSmall)
                        }
                        MprSchemaSpec.s6AttendanceDays.forEach { d ->
                            val id = "s6_r${r}_d$d"
                            LedgerCellInput(
                                cellId = id,
                                value = computedCells[id].orEmpty(),
                                onValueChange = { onCellChange(id, it.uppercase()) },
                                width = 48.dp,
                                isTextField = true,
                                isAiFilled = id in aiFilledKeys,
                                placeholder = "P"
                            )
                        }
                    }
                }
            }
        }

        // Table 2: Casual Leave & Other Leaves Summary
        SectionAccordionCard(
            sectionNumber = "2",
            title = "अवकाश का विवरण (आकस्मिक एवं अन्य अवकाश)",
            subtitle = "CL (माह में, गत माह तक, कुल, शेष) व राजकीय/PL/मेडिकल/CCL/साप्ताहिक",
            expanded = leaveOpen,
            onToggle = { leaveOpen = !leaveOpen }
        ) {
            SwipeLedgerHint()
            Column(modifier = Modifier.horizontalScroll(rememberScrollState())) {
                Row {
                    LedgerHeaderCell("कार्मिक का नाम", 120.dp, height = 46.dp)
                    LedgerHeaderCell("पद", 82.dp, height = 46.dp)
                    LedgerHeaderCell("CL\nमाह में", 58.dp, height = 46.dp)
                    LedgerHeaderCell("CL गत\nमाह तक", 58.dp, height = 46.dp)
                    LedgerHeaderCell("CL\nकुल", 56.dp, height = 46.dp)
                    LedgerHeaderCell("CL\nशेष", 56.dp, height = 46.dp)
                    MprSchemaSpec.s6OtherLeaveCols.forEach { (_, title) ->
                        LedgerHeaderCell(title, 76.dp, height = 46.dp)
                    }
                }
                for (r in 1..visibleRows) {
                    val staffName = computedCells["s6_r${r}_name"].orEmpty().ifEmpty { "कार्मिक $r" }
                    val staffPost = computedCells["s6_r${r}_post"].orEmpty().ifEmpty { "—" }
                    Row {
                        LedgerRowLabelCell(staffName, 120.dp)
                        LedgerRowLabelCell(staffPost, 82.dp)
                        LedgerCellInput(
                            cellId = "s6_r${r}_cl_m",
                            value = computedCells["s6_r${r}_cl_m"].orEmpty(),
                            onValueChange = { onCellChange("s6_r${r}_cl_m", it) },
                            width = 58.dp,
                            isAiFilled = "s6_r${r}_cl_m" in aiFilledKeys
                        )
                        LedgerCellInput(
                            cellId = "s6_r${r}_cl_lm",
                            value = computedCells["s6_r${r}_cl_lm"].orEmpty(),
                            onValueChange = { onCellChange("s6_r${r}_cl_lm", it) },
                            width = 58.dp,
                            isAiFilled = "s6_r${r}_cl_lm" in aiFilledKeys
                        )
                        LedgerCellInput(
                            cellId = "s6_r${r}_cl_tot",
                            value = computedCells["s6_r${r}_cl_tot"].orEmpty(),
                            onValueChange = {},
                            width = 56.dp,
                            readOnly = true
                        )
                        LedgerCellInput(
                            cellId = "s6_r${r}_cl_bal",
                            value = computedCells["s6_r${r}_cl_bal"].orEmpty(),
                            onValueChange = {},
                            width = 56.dp,
                            readOnly = true
                        )
                        MprSchemaSpec.s6OtherLeaveCols.forEach { (key, _) ->
                            val id = "s6_r${r}_$key"
                            LedgerCellInput(
                                cellId = id,
                                value = computedCells[id].orEmpty(),
                                onValueChange = { onCellChange(id, it) },
                                width = 76.dp,
                                isAiFilled = id in aiFilledKeys
                            )
                        }
                    }
                }
            }
        }
    }
}
