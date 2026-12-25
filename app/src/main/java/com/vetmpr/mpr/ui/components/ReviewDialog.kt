package com.vetmpr.mpr.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.vetmpr.mpr.domain.MprCalculator
import com.vetmpr.mpr.domain.MprValidator
import com.vetmpr.mpr.model.MprFieldLabels
import com.vetmpr.mpr.model.MprSheet
import com.vetmpr.mpr.viewmodel.MergeMode
import com.vetmpr.mpr.viewmodel.PendingReview

@Composable
fun ReviewDialog(
    review: PendingReview,
    existingEditableCells: Map<String, String>,
    onEdit: (String, String) -> Unit,
    onRemove: (String) -> Unit,
    onMergeModeChange: (MergeMode) -> Unit,
    onRemapBreedingSheet: (MprSheet) -> Unit,
    onApply: () -> Unit,
    onDiscard: () -> Unit
) {
    val groupedBySheet = remember(review.proposedCells) {
        review.proposedCells.entries
            .groupBy { MprFieldLabels.sheetFor(it.key) ?: MprSheet.TREATMENT }
            .toSortedMap(compareBy { it.index })
    }

    val hasBreedingCells = remember(review.proposedCells) {
        review.proposedCells.keys.any { it.startsWith("s2_") || it.startsWith("s3_") }
    }

    val previewMerged = remember(review.proposedCells, review.mergeMode, existingEditableCells) {
        val merged = existingEditableCells.toMutableMap()
        review.proposedCells.forEach { (id, v) ->
            if (!MprFieldLabels.isValidEditableCellId(id)) return@forEach
            if (review.mergeMode == MergeMode.ADD && !MprFieldLabels.isTextField(id)) {
                val sum = MprCalculator.parseNumber(merged[id]) + MprCalculator.parseNumber(v)
                merged[id] = MprCalculator.formatNum(sum)
            } else {
                merged[id] = v
            }
        }
        MprCalculator.recalculate(merged)
    }

    val warnings = remember(previewMerged) {
        MprValidator.validate(previewMerged)
    }

    AlertDialog(
        onDismissRequest = onDiscard,
        title = {
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text("Review करें (${review.proposedCells.size} खाने)")
                Text(
                    text = "Detected: ${review.detectedSheet}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.primary
                )
            }
        },
        text = {
            Column(
                verticalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                // Source summary
                Surface(
                    shape = RoundedCornerShape(8.dp),
                    color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.7f),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = review.recognizedText.take(450).ifBlank { "(khaali)" },
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.padding(8.dp),
                        maxLines = 5,
                        overflow = TextOverflow.Ellipsis
                    )
                }

                // Merge Mode Toggle (Replace vs Add)
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    FilterChip(
                        selected = review.mergeMode == MergeMode.REPLACE,
                        onClick = { onMergeModeChange(MergeMode.REPLACE) },
                        label = { Text("Replace (बदलें)", style = MaterialTheme.typography.labelSmall) },
                        modifier = Modifier.weight(1f)
                    )
                    FilterChip(
                        selected = review.mergeMode == MergeMode.ADD,
                        onClick = { onMergeModeChange(MergeMode.ADD) },
                        label = { Text("Add (+) (जोड़ें)", style = MaterialTheme.typography.labelSmall) },
                        modifier = Modifier.weight(1f)
                    )
                }

                // Quick breeding sheet swap if s2/s3 detected
                if (hasBreedingCells) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("Breeding:", style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold)
                        FilterChip(
                            selected = groupedBySheet.containsKey(MprSheet.SEX_SORTED),
                            onClick = { onRemapBreedingSheet(MprSheet.SEX_SORTED) },
                            label = { Text("2. Sex Sorted", style = MaterialTheme.typography.labelSmall) }
                        )
                        FilterChip(
                            selected = groupedBySheet.containsKey(MprSheet.CONVENTIONAL),
                            onClick = { onRemapBreedingSheet(MprSheet.CONVENTIONAL) },
                            label = { Text("3. Conv.", style = MaterialTheme.typography.labelSmall) }
                        )
                    }
                }

                // Validation warnings (show top 3 cleanly)
                if (warnings.isNotEmpty()) {
                    Surface(
                        shape = RoundedCornerShape(8.dp),
                        color = MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.7f),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(modifier = Modifier.padding(8.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            warnings.take(3).forEach { w ->
                                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                    Icon(Icons.Default.Warning, contentDescription = null, modifier = Modifier.size(14.dp), tint = MaterialTheme.colorScheme.error)
                                    Text(
                                        text = "${MprFieldLabels.labelFor(w.cellId)}: ${w.message}",
                                        color = MaterialTheme.colorScheme.onErrorContainer,
                                        style = MaterialTheme.typography.labelSmall,
                                        maxLines = 2,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }
                            if (warnings.size > 3) {
                                Text(
                                    text = "+${warnings.size - 3} more checks",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onErrorContainer
                                )
                            }
                        }
                    }
                }

                // Grouped human-readable proposed entries
                LazyColumn(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 310.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    groupedBySheet.forEach { (sheet, entries) ->
                        item(key = "hdr_${sheet.name}") {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .background(MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.7f), RoundedCornerShape(6.dp))
                                    .padding(horizontal = 8.dp, vertical = 4.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = "${sheet.shortTitle} (${sheet.hindiHint})",
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = FontWeight.Bold,
                                    color = MaterialTheme.colorScheme.onPrimaryContainer
                                )
                                Text(
                                    text = "${entries.size} fields",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onPrimaryContainer
                                )
                            }
                        }
                        items(entries, key = { it.key }) { (id, value) ->
                            val existingVal = existingEditableCells[id].orEmpty()
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(vertical = 2.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = MprFieldLabels.labelFor(id),
                                        style = MaterialTheme.typography.bodySmall,
                                        fontWeight = FontWeight.SemiBold,
                                        maxLines = 2,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    val sub = buildString {
                                        append(id)
                                        if (existingVal.isNotBlank() && existingVal != value) {
                                            append(" • पहले: ").append(existingVal)
                                        }
                                    }
                                    Text(
                                        text = sub,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                                Spacer(modifier = Modifier.width(6.dp))
                                OutlinedTextField(
                                    value = value,
                                    onValueChange = { onEdit(id, it) },
                                    singleLine = true,
                                    modifier = Modifier
                                        .width(92.dp)
                                        .testTag("review_edit_$id")
                                )
                                IconButton(
                                    onClick = { onRemove(id) },
                                    modifier = Modifier.size(32.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.Close,
                                        contentDescription = "Remove $id",
                                        tint = MaterialTheme.colorScheme.error,
                                        modifier = Modifier.size(16.dp)
                                    )
                                }
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            Button(
                onClick = onApply,
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
                modifier = Modifier.testTag("review_apply_button")
            ) {
                Text("Apply (${review.proposedCells.size})")
            }
        },
        dismissButton = {
            TextButton(onClick = onDiscard) { Text("Discard") }
        }
    )
}
