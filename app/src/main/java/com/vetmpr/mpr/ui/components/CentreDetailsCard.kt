package com.vetmpr.mpr.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Apartment
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.vetmpr.mpr.ui.theme.Grid
import com.vetmpr.mpr.ui.theme.LocalIsDarkTheme
import com.vetmpr.mpr.ui.theme.Radii

/**
 * Shared Centre / Institution Profile card whose values automatically populate
 * all 4 MPR proformas and print on the header of every exported PDF page.
 */
@Composable
fun CentreDetailsCard(
    centerName: String,
    district: String,
    block: String,
    month: String,
    date: String,
    onCenterNameChange: (String) -> Unit,
    onDistrictChange: (String) -> Unit,
    onBlockChange: (String) -> Unit,
    onMonthChange: (String) -> Unit,
    onDateChange: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    var expanded by rememberSaveable { mutableStateOf(centerName.isBlank()) }
    val dark = LocalIsDarkTheme.current

    val summaryText = buildString {
        if (centerName.isNotBlank()) append(centerName) else append("केंद्र का नाम भरें")
        if (block.isNotBlank()) append(" • ").append(block)
        if (district.isNotBlank()) append(" • ").append(district)
    }
    val periodText = buildString {
        if (month.isNotBlank()) append(month)
        if (date.isNotBlank()) {
            if (isNotEmpty()) append(" • ")
            append(date)
        }
        if (isEmpty()) append("माह / दिनांक चुनें")
    }

    Card(
        modifier = modifier.fillMaxWidth(),
        shape = Radii.MediumShape,
        colors = CardDefaults.cardColors(
            containerColor = if (dark) {
                MaterialTheme.colorScheme.surface.copy(alpha = 0.84f)
            } else {
                androidx.compose.ui.graphics.Color.White.copy(alpha = 0.90f)
            }
        ),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = if (dark) 0.30f else 0.16f)),
        elevation = CardDefaults.cardElevation(defaultElevation = 3.dp)
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { expanded = !expanded }
                    .padding(Grid.Base),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(Grid.Unit)
            ) {
                Surface(
                    shape = Radii.SmallShape,
                    color = MaterialTheme.colorScheme.primary,
                    contentColor = MaterialTheme.colorScheme.onPrimary,
                    shadowElevation = 2.dp,
                    modifier = Modifier.size(40.dp)
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            imageVector = Icons.Default.Apartment,
                            contentDescription = "Centre details",
                            modifier = Modifier.size(20.dp)
                        )
                    }
                }
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = summaryText,
                        style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = "प्रपत्र केंद्र विवरण • $periodText",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                Icon(
                    imageVector = if (expanded) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
                    contentDescription = if (expanded) "Collapse centre details" else "Edit centre details",
                    tint = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            AnimatedVisibility(visible = expanded) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = Grid.Base, end = Grid.Base, bottom = Grid.Base),
                    verticalArrangement = Arrangement.spacedBy(Grid.Unit)
                ) {
                    Text(
                        text = "यहाँ भरा गया केंद्र विवरण चारों प्रपत्रों और प्रिंट/PDF के ऊपर अपने-आप लगेगा।",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.primary
                    )
                    OutlinedTextField(
                        value = centerName,
                        onValueChange = { onCenterNameChange(it.take(80)) },
                        label = { Text("पशुचिकित्सा केंद्र / संस्था का नाम (Centre Name)") },
                        placeholder = { Text("जैसे: VH / Sub Center / Polyclinic...") },
                        singleLine = true,
                        trailingIcon = {
                            if (centerName.isNotEmpty()) {
                                IconButton(onClick = { onCenterNameChange("") }) {
                                    Icon(
                                        imageVector = Icons.Default.Close,
                                        contentDescription = "Clear centre name",
                                        modifier = Modifier.size(18.dp)
                                    )
                                }
                            }
                        },
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("meta_center_input")
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        OutlinedTextField(
                            value = block,
                            onValueChange = { onBlockChange(it.take(50)) },
                            label = { Text("ब्लॉक / तहसील") },
                            singleLine = true,
                            trailingIcon = {
                                if (block.isNotEmpty()) {
                                    IconButton(onClick = { onBlockChange("") }) {
                                        Icon(
                                            imageVector = Icons.Default.Close,
                                            contentDescription = "Clear block",
                                            modifier = Modifier.size(18.dp)
                                        )
                                    }
                                }
                            },
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier
                                .weight(1f)
                                .testTag("meta_block_input")
                        )
                        OutlinedTextField(
                            value = district,
                            onValueChange = { onDistrictChange(it.take(50)) },
                            label = { Text("ज़िला (District)") },
                            singleLine = true,
                            trailingIcon = {
                                if (district.isNotEmpty()) {
                                    IconButton(onClick = { onDistrictChange("") }) {
                                        Icon(
                                            imageVector = Icons.Default.Close,
                                            contentDescription = "Clear district",
                                            modifier = Modifier.size(18.dp)
                                        )
                                    }
                                }
                            },
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier
                                .weight(1f)
                                .testTag("meta_district_input")
                        )
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        MonthPickerField(
                            label = "माह (Month)",
                            value = month,
                            onValueChange = onMonthChange,
                            testTagName = "meta_month_picker",
                            modifier = Modifier.weight(1f)
                        )
                        DatePickerField(
                            label = "दिनांक (Date)",
                            value = date,
                            onValueChange = onDateChange,
                            testTagName = "meta_date_picker",
                            modifier = Modifier.weight(1f)
                        )
                    }
                }
            }
        }
    }
}
