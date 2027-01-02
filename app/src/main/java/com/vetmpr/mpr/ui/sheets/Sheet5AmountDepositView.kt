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
import androidx.compose.material.icons.filled.Sync
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.vetmpr.mpr.model.MprSchemaSpec
import com.vetmpr.mpr.ui.components.DatePickerField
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
fun Sheet5AmountDepositView(
    computedCells: Map<String, String>,
    aiFilledKeys: Set<String>,
    onCellChange: (String, String) -> Unit,
    onSyncFromBreeding: () -> Unit
) {
    var convOpen by rememberSaveable { mutableStateOf(true) }
    var ssOpen by rememberSaveable { mutableStateOf(true) }
    var feeOpen by rememberSaveable { mutableStateOf(true) }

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
                    text = "प्रपत्र 5: कृत्रिम गर्भाधान एवं परिसेवा शुल्क",
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.primary
                )
                Text(
                    text = "15-Conventional, 16-Sex Sorted ब्रीडवार संख्या और 40-AI शुल्क (TOTAL अपने-आप)",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(modifier = Modifier.height(10.dp))
                Button(
                    onClick = onSyncFromBreeding,
                    shape = Radii.SmallShape,
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Icon(Icons.Default.Sync, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(Grid.Unit))
                    Text("प्रपत्र 3 व 4 से डेटा ऑटो-भरें (Sync AI & Fee)")
                }
                Spacer(modifier = Modifier.height(10.dp))
                MetaTextField(
                    label = "कार्यालय (Office)",
                    value = computedCells["s5_office"].orEmpty(),
                    onValueChange = { onCellChange("s5_office", it) },
                    testTagName = "s5_office_input",
                    modifier = Modifier.fillMaxWidth()
                )
                Spacer(modifier = Modifier.height(8.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    MetaTextField(
                        label = "क्रमांक (Order No.)",
                        value = computedCells["s5_kramank"].orEmpty(),
                        onValueChange = { onCellChange("s5_kramank", it) },
                        testTagName = "s5_kramank_input",
                        modifier = Modifier.weight(1f)
                    )
                    MonthPickerField(
                        label = "माह (Month)",
                        value = computedCells["s5_month"].orEmpty(),
                        onValueChange = { onCellChange("s5_month", it) },
                        testTagName = "s5_month_input",
                        modifier = Modifier.weight(1f)
                    )
                }
                Spacer(modifier = Modifier.height(8.dp))
                DatePickerField(
                    label = "दिनांक (Date)",
                    value = computedCells["s5_date"].orEmpty(),
                    onValueChange = { onCellChange("s5_date", it) },
                    testTagName = "s5_date_input",
                    modifier = Modifier.fillMaxWidth()
                )
            }
        }

        // Section 15: Conventional Semen
        SectionAccordionCard(
            sectionNumber = "15",
            title = "15-Artificial Insemination (Conventional Semen)",
            subtitle = "Cattle (Gir–JR 100%) एवं Buffalo (Murrah, Surti, OTHER)",
            summaryBadge = "कुल AI: ${computedCells["s5_c_tot"].orEmpty().ifEmpty { "0" }}",
            expanded = convOpen,
            onToggle = { convOpen = !convOpen }
        ) {
            BreedDepositGrid(
                sectionPrefix = "s5_c",
                totalId = "s5_c_tot",
                computedCells = computedCells,
                aiFilledKeys = aiFilledKeys,
                onCellChange = onCellChange
            )
        }

        // Section 16: Sex Sorted Semen
        SectionAccordionCard(
            sectionNumber = "16",
            title = "16-Artificial Insemination (Sex Sorted Semen)",
            subtitle = "Cattle (Gir–JR 100%) एवं Buffalo (Murrah, Surti, OTHER)",
            summaryBadge = "कुल AI: ${computedCells["s5_s_tot"].orEmpty().ifEmpty { "0" }}",
            expanded = ssOpen,
            onToggle = { ssOpen = !ssOpen }
        ) {
            BreedDepositGrid(
                sectionPrefix = "s5_s",
                totalId = "s5_s_tot",
                computedCells = computedCells,
                aiFilledKeys = aiFilledKeys,
                onCellChange = onCellChange
            )
        }

        // Section 40: AI Fee Deposit & TOTAL Rs/-
        SectionAccordionCard(
            sectionNumber = "40",
            title = "40-Artificial Insemination Fee (शुल्क विवरण ₹)",
            subtitle = "Conventional (@50/@10) एवं Sex Sorted (@70/@10) · TOTAL अपने-आप",
            summaryBadge = "₹${computedCells["s5_fee_total"].orEmpty().ifEmpty { "0" }}",
            expanded = feeOpen,
            onToggle = { feeOpen = !feeOpen }
        ) {
            SwipeLedgerHint()
            Column(modifier = Modifier.horizontalScroll(rememberScrollState())) {
                Row {
                    LedgerHeaderCell("Parameter Item Name", 132.dp)
                    LedgerHeaderCell("Parameter Item Sub Name", 176.dp)
                    LedgerHeaderCell("Amount (Rs/-)", 86.dp)
                }
                MprSchemaSpec.s5FeeRows.forEach { (cellId, grp, sub) ->
                    Row {
                        LedgerRowLabelCell(grp, 132.dp)
                        LedgerRowLabelCell(sub, 176.dp)
                        LedgerCellInput(
                            cellId = cellId,
                            value = computedCells[cellId].orEmpty(),
                            onValueChange = { onCellChange(cellId, it) },
                            width = 86.dp,
                            isAiFilled = cellId in aiFilledKeys
                        )
                    }
                }
                Row {
                    LedgerRowLabelCell("TOTAL Rs/-", 308.dp, isBold = true, isHighlightRow = true)
                    LedgerCellInput(
                        cellId = "s5_fee_total",
                        value = computedCells["s5_fee_total"].orEmpty(),
                        onValueChange = {},
                        width = 86.dp,
                        readOnly = true
                    )
                }
            }
        }
    }
}

@Composable
private fun BreedDepositGrid(
    sectionPrefix: String,
    totalId: String,
    computedCells: Map<String, String>,
    aiFilledKeys: Set<String>,
    onCellChange: (String, String) -> Unit
) {
    SwipeLedgerHint()
    Column(modifier = Modifier.horizontalScroll(rememberScrollState())) {
        Row {
            LedgerHeaderCell("Item Name", 92.dp)
            LedgerHeaderCell("Item Sub Name (Breed)", 196.dp)
            LedgerHeaderCell("NO. OF AI", 82.dp)
        }
        MprSchemaSpec.s5CattleBreeds.forEachIndexed { idx, (colIdx, breed) ->
            val id = "${sectionPrefix}_c$colIdx"
            Row {
                LedgerRowLabelCell(if (idx == 0) "Cattle" else "", 92.dp, isBold = idx == 0)
                LedgerRowLabelCell(breed, 196.dp)
                LedgerCellInput(
                    cellId = id,
                    value = computedCells[id].orEmpty(),
                    onValueChange = { onCellChange(id, it) },
                    width = 82.dp,
                    isAiFilled = id in aiFilledKeys
                )
            }
        }
        MprSchemaSpec.s5BuffaloBreeds.forEachIndexed { idx, (colIdx, breed) ->
            val id = "${sectionPrefix}_c$colIdx"
            Row {
                LedgerRowLabelCell(if (idx == 0) "Buffalo" else "", 92.dp, isBold = idx == 0)
                LedgerRowLabelCell(breed, 196.dp)
                LedgerCellInput(
                    cellId = id,
                    value = computedCells[id].orEmpty(),
                    onValueChange = { onCellChange(id, it) },
                    width = 82.dp,
                    isAiFilled = id in aiFilledKeys
                )
            }
        }
        Row {
            LedgerRowLabelCell("Total AI Count (Auto)", 288.dp, isBold = true, isHighlightRow = true)
            LedgerCellInput(
                cellId = totalId,
                value = computedCells[totalId].orEmpty(),
                onValueChange = {},
                width = 82.dp,
                readOnly = true
            )
        }
    }
}
