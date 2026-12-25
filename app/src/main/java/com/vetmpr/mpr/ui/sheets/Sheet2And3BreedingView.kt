package com.vetmpr.mpr.ui.sheets

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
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
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.vetmpr.mpr.domain.MprCalculator
import com.vetmpr.mpr.model.MprSchemaSpec
import com.vetmpr.mpr.ui.components.LedgerCellInput
import com.vetmpr.mpr.ui.components.LedgerHeaderCell
import com.vetmpr.mpr.ui.components.LedgerRowLabelCell
import com.vetmpr.mpr.ui.components.MetaTextField
import com.vetmpr.mpr.ui.components.MonthPickerField
import com.vetmpr.mpr.ui.components.SectionAccordionCard
import com.vetmpr.mpr.ui.components.SwipeLedgerHint

private val BREEDING_AUTO_COLS = setOf(11, 14, 15, 17)

@Composable
fun Sheet2And3BreedingView(
    isSexSorted: Boolean,
    computedCells: Map<String, String>,
    aiFilledKeys: Set<String>,
    onCellChange: (String, String) -> Unit
) {
    val prefix = if (isSexSorted) "s2" else "s3"
    val sheetTitle = if (isSexSorted) {
        "प्रपत्र 2: सेक्स सॉर्टेड सीमेन (Sex Sorted AI)"
    } else {
        "प्रपत्र 3: कन्वेंशनल सीमेन (Conventional AI)"
    }
    val rowDefs = if (isSexSorted) MprSchemaSpec.s2RowDefs else MprSchemaSpec.s3RowDefs
    val autoRows = if (isSexSorted) setOf(5, 11) else setOf(5, 9)
    val feeAuthority = if (isSexSorted) "Jdah sgnr (@Rs 70)" else "NODAL OFFICE (@Rs 50)"

    var gridOpen by rememberSaveable(prefix) { mutableStateOf(true) }
    var feeOpen by rememberSaveable(prefix) { mutableStateOf(true) }
    var benOpen by rememberSaveable(prefix) { mutableStateOf(true) }
    var bpOpen by rememberSaveable(prefix) { mutableStateOf(true) }
    var casOpen by rememberSaveable(prefix) { mutableStateOf(false) }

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
                    text = sheetTitle,
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.primary
                )
                Text(
                    text = "सफ़ेद: भरें • हरे: फोटो से भरे • नीले/ग्रे: अपने-आप टोटल व शुल्क (₹)",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(modifier = Modifier.height(10.dp))
                MetaTextField(
                    label = "कार्यालय / केंद्र (Office)",
                    value = computedCells["${prefix}_office"].orEmpty(),
                    onValueChange = { onCellChange("${prefix}_office", it) },
                    testTagName = "${prefix}_office_input",
                    modifier = Modifier.fillMaxWidth()
                )
                Spacer(modifier = Modifier.height(8.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    MetaTextField(
                        label = "ज़िला (District)",
                        value = computedCells["${prefix}_district"].orEmpty(),
                        onValueChange = { onCellChange("${prefix}_district", it) },
                        testTagName = "${prefix}_district_input",
                        modifier = Modifier.weight(1f)
                    )
                    MonthPickerField(
                        label = "माह (Month)",
                        value = computedCells["${prefix}_month"].orEmpty(),
                        onValueChange = { onCellChange("${prefix}_month", it) },
                        testTagName = "${prefix}_month_input",
                        modifier = Modifier.weight(1f)
                    )
                }
            }
        }

        // SECTIONS 1-4: AI PROGRESS, PD FOLLOW UP, CALF BORN, FROZEN SEMEN STATUS
        SectionAccordionCard(
            sectionNumber = "1–4",
            title = "AI प्रगति, PD जाँच, बछड़े जन्म व सीमेन स्टॉक",
            subtitle = "देसी गाय, क्रॉस-ब्रीड, विदेशी गाय और भैंस (Total अपने-आप)",
            summaryBadge = "AI(M): ${computedCells["${prefix}_r0_c15"].orEmpty().ifEmpty { "0" }}",
            expanded = gridOpen,
            onToggle = { gridOpen = !gridOpen }
        ) {
            SwipeLedgerHint()
            val hScroll = rememberScrollState()
            Column(modifier = Modifier.horizontalScroll(hScroll)) {
                Row {
                    LedgerHeaderCell("Particulars", 176.dp, height = 42.dp, alignStart = true)
                    LedgerHeaderCell("AI Target /\nSub-Row", 86.dp, height = 42.dp)
                    MprSchemaSpec.breedingColHeaders.forEach { (_, colTitle) ->
                        LedgerHeaderCell(colTitle, 68.dp, height = 42.dp)
                    }
                }
                rowDefs.forEach { (rIdx, groupLabel, subLabel) ->
                    val isAutoRow = rIdx in autoRows
                    Row {
                        LedgerRowLabelCell(
                            text = if (rIdx == 0) groupLabel else "$groupLabel · $subLabel",
                            width = 176.dp,
                            isBold = isAutoRow || rIdx == 0,
                            isHighlightRow = isAutoRow
                        )
                        if (rIdx == 0) {
                            val tgtId = "${prefix}_r0_c0"
                            LedgerCellInput(
                                cellId = tgtId,
                                value = computedCells[tgtId].orEmpty(),
                                onValueChange = { onCellChange(tgtId, it) },
                                width = 86.dp,
                                isAiFilled = tgtId in aiFilledKeys,
                                placeholder = "Target"
                            )
                        } else {
                            LedgerRowLabelCell(
                                text = subLabel,
                                width = 86.dp,
                                isBold = isAutoRow,
                                isHighlightRow = isAutoRow
                            )
                        }
                        for (c in 1..17) {
                            val id = "${prefix}_r${rIdx}_c$c"
                            LedgerCellInput(
                                cellId = id,
                                value = computedCells[id].orEmpty(),
                                onValueChange = { onCellChange(id, it) },
                                width = 68.dp,
                                readOnly = isAutoRow || c in BREEDING_AUTO_COLS,
                                isAiFilled = id in aiFilledKeys
                            )
                        }
                    }
                }
            }
        }

        // SECTION 5: AI FEE DETAILS
        val dmFees = MprCalculator.parseNumber(computedCells["${prefix}_f2_dm"]) +
            MprCalculator.parseNumber(computedCells["${prefix}_f4_dm"])
        SectionAccordionCard(
            sectionNumber = "5",
            title = "AI Fee Details",
            subtitle = "$feeAuthority & Govt. Pariseva (@Rs 10)",
            summaryBadge = "₹${dmFees.toLong()}",
            expanded = feeOpen,
            onToggle = { feeOpen = !feeOpen }
        ) {
            val hScroll = rememberScrollState()
            Column(modifier = Modifier.horizontalScroll(hScroll)) {
                Row {
                    LedgerHeaderCell("AI Fee Head", 190.dp, alignStart = true)
                    LedgerHeaderCell("During Month", 96.dp)
                    LedgerHeaderCell("Upto Month", 96.dp)
                }
                FeeInputRow(
                    label = "$feeAuthority — No. of AI",
                    dmId = "${prefix}_f1_dm",
                    umId = "${prefix}_f1_um",
                    computedCells = computedCells,
                    aiFilledKeys = aiFilledKeys,
                    readOnly = false,
                    onCellChange = onCellChange
                )
                FeeInputRow(
                    label = "Amount Deposited (Auto ₹)",
                    dmId = "${prefix}_f2_dm",
                    umId = "${prefix}_f2_um",
                    computedCells = computedCells,
                    aiFilledKeys = aiFilledKeys,
                    readOnly = true,
                    onCellChange = onCellChange
                )
                FeeInputRow(
                    label = "Doorstep AI (Pariseva) — No. of AI",
                    dmId = "${prefix}_f3_dm",
                    umId = "${prefix}_f3_um",
                    computedCells = computedCells,
                    aiFilledKeys = aiFilledKeys,
                    readOnly = false,
                    onCellChange = onCellChange
                )
                FeeInputRow(
                    label = "Doorstep Amount (@Rs 10, Auto ₹)",
                    dmId = "${prefix}_f4_dm",
                    umId = "${prefix}_f4_um",
                    computedCells = computedCells,
                    aiFilledKeys = aiFilledKeys,
                    readOnly = true,
                    onCellChange = onCellChange
                )
            }
        }

        // BENEFICIARIES (Section 7 on Sheet 2, Section 6 on Sheet 3)
        SectionAccordionCard(
            sectionNumber = if (isSexSorted) "7" else "6",
            title = "No. of AI Beneficiaries",
            subtitle = "ST, SC, General — Male & Female (During & Upto Month)",
            summaryBadge = "M: ${computedCells["${prefix}_ben_2_c3"].orEmpty().ifEmpty { "0" }}",
            expanded = benOpen,
            onToggle = { benOpen = !benOpen }
        ) {
            SwipeLedgerHint()
            val hScroll = rememberScrollState()
            Column(modifier = Modifier.horizontalScroll(hScroll)) {
                Row {
                    LedgerHeaderCell("Gender", 84.dp, alignStart = true)
                    LedgerHeaderCell("DM ST", 62.dp)
                    LedgerHeaderCell("DM SC", 62.dp)
                    LedgerHeaderCell("DM Gen", 62.dp)
                    LedgerHeaderCell("DM Tot", 66.dp)
                    LedgerHeaderCell("UM ST", 62.dp)
                    LedgerHeaderCell("UM SC", 62.dp)
                    LedgerHeaderCell("UM Gen", 62.dp)
                    LedgerHeaderCell("UM Tot", 66.dp)
                }
                listOf("Male", "Female", "Total").forEachIndexed { gIdx, gLabel ->
                    val isTot = gIdx == 2
                    Row {
                        LedgerRowLabelCell(gLabel, 84.dp, isBold = true, isHighlightRow = isTot)
                        for (c in 0..7) {
                            val id = "${prefix}_ben_${gIdx}_c$c"
                            LedgerCellInput(
                                cellId = id,
                                value = computedCells[id].orEmpty(),
                                onValueChange = { onCellChange(id, it) },
                                width = if (c == 3 || c == 7) 66.dp else 62.dp,
                                readOnly = isTot || c == 3 || c == 7,
                                isAiFilled = id in aiFilledKeys
                            )
                        }
                    }
                }
            }
        }

        // BHARAT PASHUDHAN ENTRY (Section 6 on Sheet 2, Section 8 on Sheet 3)
        SectionAccordionCard(
            sectionNumber = if (isSexSorted) "6" else "8",
            title = "Entry on Bharat Pashudhan",
            subtitle = "No. of AI vs Uploaded on Bharat Pashudhan",
            expanded = bpOpen,
            onToggle = { bpOpen = !bpOpen }
        ) {
            val hScroll = rememberScrollState()
            Column(modifier = Modifier.horizontalScroll(hScroll)) {
                Row {
                    LedgerHeaderCell("DM: No. of AI", 92.dp)
                    LedgerHeaderCell("DM: Uploaded", 96.dp)
                    LedgerHeaderCell("UM: No. of AI", 92.dp)
                    LedgerHeaderCell("UM: Uploaded", 96.dp)
                }
                Row {
                    listOf(1 to 92.dp, 2 to 96.dp, 3 to 92.dp, 4 to 96.dp).forEach { (idx, w) ->
                        val id = "${prefix}_bp$idx"
                        LedgerCellInput(
                            cellId = id,
                            value = computedCells[id].orEmpty(),
                            onValueChange = { onCellChange(id, it) },
                            width = w,
                            isAiFilled = id in aiFilledKeys
                        )
                    }
                }
            }
        }

        // SECTION 7: CASTRATION (Sheet 3 ONLY)
        if (!isSexSorted) {
            SectionAccordionCard(
                sectionNumber = "7",
                title = "Castration",
                subtitle = "Small Animal & Large Animal",
                expanded = casOpen,
                onToggle = { casOpen = !casOpen }
            ) {
                val hScroll = rememberScrollState()
                Column(modifier = Modifier.horizontalScroll(hScroll)) {
                    Row {
                        LedgerHeaderCell("Animal Category", 148.dp, alignStart = true)
                        LedgerHeaderCell("During Month", 104.dp)
                        LedgerHeaderCell("Upto Month", 104.dp)
                    }
                    Row {
                        LedgerRowLabelCell("Small Animal", 148.dp, isBold = true)
                        LedgerCellInput(
                            cellId = "s3_cas_s_dm",
                            value = computedCells["s3_cas_s_dm"].orEmpty(),
                            onValueChange = { onCellChange("s3_cas_s_dm", it) },
                            width = 104.dp,
                            isAiFilled = "s3_cas_s_dm" in aiFilledKeys
                        )
                        LedgerCellInput(
                            cellId = "s3_cas_s_um",
                            value = computedCells["s3_cas_s_um"].orEmpty(),
                            onValueChange = { onCellChange("s3_cas_s_um", it) },
                            width = 104.dp,
                            isAiFilled = "s3_cas_s_um" in aiFilledKeys
                        )
                    }
                    Row {
                        LedgerRowLabelCell("Large Animal", 148.dp, isBold = true)
                        LedgerCellInput(
                            cellId = "s3_cas_l_dm",
                            value = computedCells["s3_cas_l_dm"].orEmpty(),
                            onValueChange = { onCellChange("s3_cas_l_dm", it) },
                            width = 104.dp,
                            isAiFilled = "s3_cas_l_dm" in aiFilledKeys
                        )
                        LedgerCellInput(
                            cellId = "s3_cas_l_um",
                            value = computedCells["s3_cas_l_um"].orEmpty(),
                            onValueChange = { onCellChange("s3_cas_l_um", it) },
                            width = 104.dp,
                            isAiFilled = "s3_cas_l_um" in aiFilledKeys
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun FeeInputRow(
    label: String,
    dmId: String,
    umId: String,
    computedCells: Map<String, String>,
    aiFilledKeys: Set<String>,
    readOnly: Boolean,
    onCellChange: (String, String) -> Unit
) {
    Row {
        LedgerRowLabelCell(label, 190.dp, isBold = readOnly, isHighlightRow = readOnly)
        LedgerCellInput(
            cellId = dmId,
            value = computedCells[dmId].orEmpty(),
            onValueChange = { onCellChange(dmId, it) },
            width = 96.dp,
            readOnly = readOnly,
            isAiFilled = dmId in aiFilledKeys
        )
        LedgerCellInput(
            cellId = umId,
            value = computedCells[umId].orEmpty(),
            onValueChange = { onCellChange(umId, it) },
            width = 96.dp,
            readOnly = readOnly,
            isAiFilled = umId in aiFilledKeys
        )
    }
}
