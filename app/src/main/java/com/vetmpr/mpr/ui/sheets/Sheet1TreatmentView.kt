package com.vetmpr.mpr.ui.sheets

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.vetmpr.mpr.model.MprSchemaSpec
import com.vetmpr.mpr.ui.components.LedgerCellInput
import com.vetmpr.mpr.ui.components.LedgerHeaderCell
import com.vetmpr.mpr.ui.components.LedgerRowLabelCell
import com.vetmpr.mpr.ui.components.DatePickerField
import com.vetmpr.mpr.ui.components.MetaTextField
import com.vetmpr.mpr.ui.components.MonthPickerField
import com.vetmpr.mpr.ui.components.SectionAccordionCard
import com.vetmpr.mpr.ui.components.SwipeLedgerHint
import com.vetmpr.mpr.ui.theme.OfficialBlueShade

private val TREAT_COL_HEADERS = listOf(
    "Cattle", "Buffalo", "Sheep", "Goat", "Equine", "Camel", "Other",
    "Total (A1)", "Dosing (A2)", "Dosing Upto (B1)", "Dusting (A3)", "Dusting Upto (B2)",
    "Total M (A1+A2+A3)", "Upto Last M (B3)", "Total Upto M",
    "M-SC", "M-ST", "M-OTH", "M-Total",
    "F-SC", "F-ST", "F-OTH", "F-Total",
    "Grand (M+F)"
)

private val TREAT_AUTO_COLS = setOf(7, 12, 14, 18, 22, 23)

private val OUTBREAK_COL_HEADERS = listOf(
    "Cattle", "Buffalo", "Sheep", "Goat", "Equine", "Camel", "Other",
    "Total", "Upto Last M", "Upto This M",
    "M-SC", "M-ST", "M-OTH", "M-Total",
    "F-SC", "F-ST", "F-OTH", "F-Total",
    "Grand (M+F)"
)

private val OUTBREAK_AUTO_COLS = setOf(7, 9, 13, 17, 18)

@Composable
fun Sheet1TreatmentView(
    computedCells: Map<String, String>,
    aiFilledKeys: Set<String>,
    onCellChange: (String, String) -> Unit
) {
    var sec1Open by rememberSaveable { mutableStateOf(true) }
    var sec2Open by rememberSaveable { mutableStateOf(true) }
    var sec3Open by rememberSaveable { mutableStateOf(false) }
    var sec4Open by rememberSaveable { mutableStateOf(true) }

    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        // Metadata Card
        Card(
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
            elevation = CardDefaults.cardElevation(defaultElevation = 1.dp)
        ) {
            Column(modifier = Modifier.padding(14.dp)) {
                Text(
                    text = "प्रपत्र 1: उपचार (Health Activities — Treatment)",
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.primary
                )
                Text(
                    text = "सफ़ेद खाने: भरें • हरे खाने: फोटो से भरे • नीले/ग्रे खाने: अपने-आप टोटल",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(modifier = Modifier.height(10.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    MonthPickerField(
                        label = "माह (Month)",
                        value = computedCells["s1_month"].orEmpty(),
                        onValueChange = { onCellChange("s1_month", it) },
                        testTagName = "s1_month_input",
                        modifier = Modifier.weight(1f)
                    )
                    DatePickerField(
                        label = "दिनांक (Date)",
                        value = computedCells["s1_date"].orEmpty(),
                        onValueChange = { onCellChange("s1_date", it) },
                        testTagName = "s1_date_input",
                        modifier = Modifier.weight(1f)
                    )
                }
            }
        }

        // SECTION 1: VETERINARY INSTITUTIONS
        SectionAccordionCard(
            sectionNumber = "1",
            title = "संस्था में उपचारित पशु (Institutions — Species Wise)",
            subtitle = "उपचार, डोजिंग, डस्टिंग और लाभान्वित पशुपालक (SC/ST/OTH)",
            summaryBadge = "Total: ${computedCells["s1_t1_c12"].orEmpty().ifEmpty { "0" }}",
            expanded = sec1Open,
            onToggle = { sec1Open = !sec1Open }
        ) {
            SwipeLedgerHint()
            val hScroll = rememberScrollState()
            Column(modifier = Modifier.horizontalScroll(hScroll)) {
                Row {
                    LedgerHeaderCell("SNO", 40.dp)
                    LedgerHeaderCell("Institution / Particular", 140.dp, alignStart = true)
                    TREAT_COL_HEADERS.forEach { hdr ->
                        LedgerHeaderCell(hdr, 68.dp)
                    }
                }
                Row {
                    LedgerRowLabelCell("1", 40.dp, isBold = true)
                    LedgerCellInput(
                        cellId = "s1_t1_lbl",
                        value = computedCells["s1_t1_lbl"].orEmpty(),
                        onValueChange = { onCellChange("s1_t1_lbl", it) },
                        width = 140.dp,
                        isAiFilled = "s1_t1_lbl" in aiFilledKeys,
                        isTextField = true,
                        placeholder = "Institution"
                    )
                    for (c in 0 until 24) {
                        val id = "s1_t1_c$c"
                        LedgerCellInput(
                            cellId = id,
                            value = computedCells[id].orEmpty(),
                            onValueChange = { onCellChange(id, it) },
                            width = 68.dp,
                            readOnly = c in TREAT_AUTO_COLS,
                            isAiFilled = id in aiFilledKeys
                        )
                    }
                }
            }
        }

        // SECTION 2: TREATMENT IN ALL CAMPS
        SectionAccordionCard(
            sectionNumber = "2",
            title = "Treatment in All Camps",
            subtitle = "Gaushala, VHF/VH, Sub Center, DMU & Other Camps",
            summaryBadge = "Total: ${computedCells["s1_t2_tot_c12"].orEmpty().ifEmpty { "0" }}",
            expanded = sec2Open,
            onToggle = { sec2Open = !sec2Open }
        ) {
            SwipeLedgerHint()
            val hScroll = rememberScrollState()
            Column(modifier = Modifier.horizontalScroll(hScroll)) {
                Row {
                    LedgerHeaderCell("Camp Category", 148.dp, alignStart = true)
                    LedgerHeaderCell("Annual Target", 66.dp)
                    LedgerHeaderCell("Camps (M)", 66.dp)
                    LedgerHeaderCell("Camps Upto", 66.dp)
                    TREAT_COL_HEADERS.forEach { hdr ->
                        LedgerHeaderCell(hdr, 66.dp)
                    }
                }
                MprSchemaSpec.s1CampRows.forEach { (prefix, label) ->
                    Row {
                        LedgerRowLabelCell(label, 148.dp, isBold = true)
                        listOf("tgt", "cdm", "cum").forEach { key ->
                            val id = "${prefix}_$key"
                            LedgerCellInput(
                                cellId = id,
                                value = computedCells[id].orEmpty(),
                                onValueChange = { onCellChange(id, it) },
                                width = 66.dp,
                                isAiFilled = id in aiFilledKeys
                            )
                        }
                        for (c in 0 until 24) {
                            val id = "${prefix}_c$c"
                            LedgerCellInput(
                                cellId = id,
                                value = computedCells[id].orEmpty(),
                                onValueChange = { onCellChange(id, it) },
                                width = 66.dp,
                                readOnly = c in TREAT_AUTO_COLS,
                                isAiFilled = id in aiFilledKeys
                            )
                        }
                    }
                }
                // TOTAL row
                Row {
                    LedgerRowLabelCell("TOTAL", 148.dp, isBold = true, isHighlightRow = true)
                    listOf("tgt", "cdm", "cum").forEach { key ->
                        val id = "s1_t2_tot_$key"
                        LedgerCellInput(
                            cellId = id,
                            value = computedCells[id].orEmpty(),
                            onValueChange = {},
                            width = 66.dp,
                            readOnly = true
                        )
                    }
                    for (c in 0 until 24) {
                        val id = "s1_t2_tot_c$c"
                        LedgerCellInput(
                            cellId = id,
                            value = computedCells[id].orEmpty(),
                            onValueChange = {},
                            width = 66.dp,
                            readOnly = true
                        )
                    }
                }
            }
        }

        // SECTION 3: SUSPECTED OUTBREAKS
        SectionAccordionCard(
            sectionNumber = "3",
            title = "Animals Treated in Suspected Outbreaks",
            subtitle = "HS, BQ, FMD, SPV, ETV, PPR & Any Other",
            summaryBadge = "Treated: ${computedCells["s1_t3_tot_c7"].orEmpty().ifEmpty { "0" }}",
            expanded = sec3Open,
            onToggle = { sec3Open = !sec3Open }
        ) {
            SwipeLedgerHint()
            val hScroll = rememberScrollState()
            Column(modifier = Modifier.horizontalScroll(hScroll)) {
                Row {
                    LedgerHeaderCell("SNO", 38.dp)
                    LedgerHeaderCell("Type of Outbreak", 124.dp, alignStart = true)
                    LedgerHeaderCell("Mortality", 66.dp)
                    LedgerHeaderCell("Morbidity", 66.dp)
                    OUTBREAK_COL_HEADERS.forEach { hdr ->
                        LedgerHeaderCell(hdr, 66.dp)
                    }
                }
                for (r in 1..4) {
                    Row {
                        LedgerRowLabelCell("$r", 38.dp, isBold = true)
                        val typeId = "s1_t3_r${r}_type"
                        LedgerCellInput(
                            cellId = typeId,
                            value = computedCells[typeId].orEmpty(),
                            onValueChange = { onCellChange(typeId, it) },
                            width = 124.dp,
                            isTextField = true,
                            isAiFilled = typeId in aiFilledKeys,
                            placeholder = "HS / FMD..."
                        )
                        listOf("mort", "morb").forEach { k ->
                            val id = "s1_t3_r${r}_$k"
                            LedgerCellInput(
                                cellId = id,
                                value = computedCells[id].orEmpty(),
                                onValueChange = { onCellChange(id, it) },
                                width = 66.dp,
                                isAiFilled = id in aiFilledKeys
                            )
                        }
                        for (c in 0 until 19) {
                            val id = "s1_t3_r${r}_c$c"
                            LedgerCellInput(
                                cellId = id,
                                value = computedCells[id].orEmpty(),
                                onValueChange = { onCellChange(id, it) },
                                width = 66.dp,
                                readOnly = c in OUTBREAK_AUTO_COLS,
                                isAiFilled = id in aiFilledKeys
                            )
                        }
                    }
                }
                Row {
                    LedgerRowLabelCell("", 38.dp, isHighlightRow = true)
                    LedgerRowLabelCell("TOTAL", 124.dp, isBold = true, isHighlightRow = true)
                    listOf("mort", "morb").forEach { k ->
                        val id = "s1_t3_tot_$k"
                        LedgerCellInput(
                            cellId = id,
                            value = computedCells[id].orEmpty(),
                            onValueChange = {},
                            width = 66.dp,
                            readOnly = true
                        )
                    }
                    for (c in 0 until 19) {
                        val id = "s1_t3_tot_c$c"
                        LedgerCellInput(
                            cellId = id,
                            value = computedCells[id].orEmpty(),
                            onValueChange = {},
                            width = 66.dp,
                            readOnly = true
                        )
                    }
                }
            }
        }

        // SECTION 4: CATTLE HEADS & REGISTRATION FEES
        SectionAccordionCard(
            sectionNumber = "4",
            title = "Cattle Heads & Registration Fees",
            subtitle = "Vet Institutions, Camps & FMD/PPR/Brucella/ARV Vaccination",
            summaryBadge = "Upto M: ${computedCells["s1_t4_r3_c7"].orEmpty().ifEmpty { "0" }}",
            expanded = sec4Open,
            onToggle = { sec4Open = !sec4Open }
        ) {
            SwipeLedgerHint()
            val hScroll = rememberScrollState()
            Column(modifier = Modifier.horizontalScroll(hScroll)) {
                Row {
                    LedgerHeaderCell("Period", 156.dp, height = 46.dp, alignStart = true)
                    LedgerHeaderCell("Inst.\nCharged", 74.dp, height = 46.dp)
                    LedgerHeaderCell("Inst.\nNot Chg", 74.dp, height = 46.dp)
                    LedgerHeaderCell("Camps\nCharged", 74.dp, height = 46.dp)
                    LedgerHeaderCell("Camps\nNot Chg", 74.dp, height = 46.dp)
                    LedgerHeaderCell("Vacc.\nCharged", 74.dp, height = 46.dp)
                    LedgerHeaderCell("Vacc.\nNot Chg", 74.dp, height = 46.dp)
                    LedgerHeaderCell("Total\nCharged", 74.dp, height = 46.dp)
                    LedgerHeaderCell("Total\nNot Chg", 74.dp, height = 46.dp)
                    LedgerHeaderCell("Rx Fee (Rs.)", 74.dp, height = 46.dp)
                }
                MprSchemaSpec.s1FeeRows.forEachIndexed { idx, (prefix, label) ->
                    val isTot = idx == 2
                    Row {
                        LedgerRowLabelCell(label, 156.dp, isBold = true, isHighlightRow = isTot)
                        for (c in 1..8) {
                            val id = "${prefix}_c$c"
                            LedgerCellInput(
                                cellId = id,
                                value = computedCells[id].orEmpty(),
                                onValueChange = { onCellChange(id, it) },
                                width = 74.dp,
                                readOnly = isTot || c >= 7,
                                isAiFilled = id in aiFilledKeys
                            )
                        }
                        Box(
                            modifier = Modifier
                                .width(74.dp)
                                .height(44.dp)
                                .background(OfficialBlueShade)
                                .border(0.6.dp, MaterialTheme.colorScheme.outline),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = "—",
                                color = Color.White,
                                fontWeight = FontWeight.Bold
                            )
                        }
                    }
                }
            }
        }
    }
}
