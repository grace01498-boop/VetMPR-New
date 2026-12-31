package com.vetmpr.mpr.ui.sheets

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.vetmpr.mpr.model.MprSchemaSpec
import com.vetmpr.mpr.ui.components.LedgerCellInput
import com.vetmpr.mpr.ui.components.LedgerHeaderCell
import com.vetmpr.mpr.ui.components.LedgerRowLabelCell
import com.vetmpr.mpr.ui.components.MetaTextField
import com.vetmpr.mpr.ui.components.MonthPickerField
import com.vetmpr.mpr.ui.components.SectionAccordionCard
import com.vetmpr.mpr.ui.components.SwipeLedgerHint
import com.vetmpr.mpr.ui.theme.OfficialGreyShade

private val VAC_AUTO_COLS = setOf(23, 27, 31, 32)

@Composable
fun Sheet4VaccinationView(
    computedCells: Map<String, String>,
    aiFilledKeys: Set<String>,
    onCellChange: (String, String) -> Unit
) {
    var targetsOpen by rememberSaveable { mutableStateOf(false) }
    var vacGridOpen by rememberSaveable { mutableStateOf(true) }
    var stockOpen by rememberSaveable { mutableStateOf(false) }

    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        // Header Metadata Card
        Card(
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
            elevation = CardDefaults.cardElevation(defaultElevation = 1.dp)
        ) {
            Column(modifier = Modifier.padding(14.dp)) {
                Text(
                    text = "प्रपत्र 2: टीकाकरण (Health Activities — Vaccination)",
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.primary
                )
                Text(
                    text = "सफ़ेद: भरें • हरे: फोटो से भरे • नीले/ग्रे: अपने-आप टोटल व नेट बैलेंस",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(modifier = Modifier.height(10.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    MetaTextField(
                        label = "ज़िला (District)",
                        value = computedCells["s4_dist"].orEmpty(),
                        onValueChange = { onCellChange("s4_dist", it) },
                        testTagName = "s4_dist_input",
                        modifier = Modifier.weight(1f)
                    )
                    MonthPickerField(
                        label = "माह (Month)",
                        value = computedCells["s4_month"].orEmpty(),
                        onValueChange = { onCellChange("s4_month", it) },
                        testTagName = "s4_month_input",
                        modifier = Modifier.weight(1f)
                    )
                }
            }
        }

        // VACCINATION TARGETS
        SectionAccordionCard(
            sectionNumber = "T",
            title = "रोग अनुसार लक्ष्य (Disease-Wise Targets)",
            subtitle = "HS, BQ, FMD, Brucella, LSD, ET, PPR, ARV, CSF",
            expanded = targetsOpen,
            onToggle = { targetsOpen = !targetsOpen }
        ) {
            val hScroll = rememberScrollState()
            Row(modifier = Modifier.horizontalScroll(hScroll)) {
                MprSchemaSpec.s4TargetFields.forEach { (id, lbl) ->
                    Column {
                        LedgerHeaderCell("$lbl Target", 76.dp, height = 34.dp)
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

        // MAIN 32-COLUMN VACCINATION TABLE
        SectionAccordionCard(
            sectionNumber = "6",
            title = "टीकाकरण व लाभान्वित पशुपालक (32 Columns)",
            subtitle = "A. संस्था • B. 15 शिविर • C. प्रकोप • कुल योग",
            summaryBadge = "Month: ${computedCells["s4_tot_dm_c23"].orEmpty().ifEmpty { "0" }}",
            expanded = vacGridOpen,
            onToggle = { vacGridOpen = !vacGridOpen }
        ) {
            SwipeLedgerHint()
            val hScroll = rememberScrollState()
            Column(modifier = Modifier.horizontalScroll(hScroll)) {
                // Header Row with Official Column Numbers (1..32)
                Row {
                    LedgerHeaderCell("1. Vaccination Done", 184.dp, height = 44.dp, alignStart = true)
                    MprSchemaSpec.s4VaccineCols.forEach { (colNum, colTitle) ->
                        LedgerHeaderCell("$colNum.\n$colTitle", 68.dp, height = 44.dp)
                    }
                }

                // A. In Institutions
                GroupDividerRow("A. In Institutions")
                VacDataRow("s4_r1", "(i) All Other Institutions", false, computedCells, aiFilledKeys, onCellChange)

                // B. In Camps (15 exact camp rows)
                GroupDividerRow("B. In Camps")
                MprSchemaSpec.s4CampLabels.forEach { (prefix, label) ->
                    VacDataRow(prefix, label, false, computedCells, aiFilledKeys, onCellChange)
                }

                // C. In Outbreaks
                GroupDividerRow("C. In OUTBREAKS")
                VacDataRow("s4_out", "Outbreak Vaccination", false, computedCells, aiFilledKeys, onCellChange)

                // Summary Rows
                GroupDividerRow("Monthly & Cumulative Totals")
                VacDataRow("s4_tot_dm", "Total Vaccination During Month", true, computedCells, aiFilledKeys, onCellChange)
                VacDataRow("s4_tot_lm", "Total Vaccination Upto Last Month", false, computedCells, aiFilledKeys, onCellChange)
                VacDataRow("s4_tot_tm", "Total Vaccination Upto This Month", true, computedCells, aiFilledKeys, onCellChange)
            }

            Spacer(modifier = Modifier.height(10.dp))
            // Official Registration Fee Notes Box (matching grey merged cells in Sheet 4)
            Surface(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(8.dp))
                    .border(0.8.dp, MaterialTheme.colorScheme.outline, RoundedCornerShape(8.dp)),
                color = OfficialGreyShade.copy(alpha = 0.35f)
            ) {
                Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    Text(
                        text = "Official Registration Fee Mapping Notes (Printed in Sheet 4):",
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Text(
                        text = "• FMD & PPR/ARV: Amount of Registration Fees will be shown along with Cattle head at no. 4",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Text(
                        text = "• BRUCELLA: Amount of Registration Fees will be shown along with Cattle head at no. 5",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                }
            }
        }

        // VACCINE STOCK LEDGER
        SectionAccordionCard(
            sectionNumber = "S",
            title = "Vaccine Stock & Net Balance (Cols 2–23)",
            subtitle = "Balance 1st Apr + Received − Vaccination − Issued = Net Balance",
            summaryBadge = "Net: ${computedCells["s4_st5_c23"].orEmpty().ifEmpty { "0" }}",
            expanded = stockOpen,
            onToggle = { stockOpen = !stockOpen }
        ) {
            SwipeLedgerHint()
            val hScroll = rememberScrollState()
            Column(modifier = Modifier.horizontalScroll(hScroll)) {
                Row {
                    LedgerHeaderCell("Stock Line Item", 184.dp, height = 40.dp, alignStart = true)
                    MprSchemaSpec.s4VaccineCols.filter { it.first <= 23 }.forEach { (colNum, colTitle) ->
                        LedgerHeaderCell("$colNum.\n$colTitle", 68.dp, height = 40.dp)
                    }
                }
                MprSchemaSpec.s4StockLabels.forEachIndexed { sIdx, (prefix, label) ->
                    val isNet = sIdx == 5
                    Row {
                        LedgerRowLabelCell(label, 184.dp, isBold = isNet, isHighlightRow = isNet)
                        for (c in 2..23) {
                            val id = "${prefix}_c$c"
                            LedgerCellInput(
                                cellId = id,
                                value = computedCells[id].orEmpty(),
                                onValueChange = { onCellChange(id, it) },
                                width = 68.dp,
                                readOnly = isNet,
                                isAiFilled = id in aiFilledKeys
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun GroupDividerRow(title: String) {
    Row(
        modifier = Modifier
            .background(MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.65f))
            .border(0.6.dp, MaterialTheme.colorScheme.outline)
            .padding(horizontal = 8.dp, vertical = 5.dp)
    ) {
        Text(
            text = title,
            style = MaterialTheme.typography.labelMedium,
            fontWeight = FontWeight.Bold,
            color = MaterialTheme.colorScheme.onSecondaryContainer
        )
    }
}

@Composable
private fun VacDataRow(
    prefix: String,
    label: String,
    isAutoRow: Boolean,
    computedCells: Map<String, String>,
    aiFilledKeys: Set<String>,
    onCellChange: (String, String) -> Unit
) {
    Row {
        LedgerRowLabelCell(
            text = label,
            width = 184.dp,
            isBold = isAutoRow,
            isHighlightRow = isAutoRow
        )
        for (c in 2..32) {
            val id = "${prefix}_c$c"
            LedgerCellInput(
                cellId = id,
                value = computedCells[id].orEmpty(),
                onValueChange = { onCellChange(id, it) },
                width = 68.dp,
                readOnly = isAutoRow || c in VAC_AUTO_COLS,
                isAiFilled = id in aiFilledKeys
            )
        }
    }
}
