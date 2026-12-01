package com.vetmpr.mpr.ui.components

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.vetmpr.mpr.domain.MprValidator
import com.vetmpr.mpr.viewmodel.PendingReview

@Composable
fun ReviewDialog(
    review: PendingReview,
    onEdit: (String, String) -> Unit,
    onRemove: (String) -> Unit,
    onApply: () -> Unit,
    onDiscard: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDiscard,
        title = { Text("Review karein — Sheet: ${review.detectedSheet}") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                Text("Padha gaya text:", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold)
                Surface(shape = MaterialTheme.shapes.small, color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha=0.7f)) {
                    Text(review.recognizedText.take(800).ifBlank { "(khaali)" }, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(8.dp))
                }
                Text("Proposed fills (${review.proposedCells.size}) — Edit/Remove karke Apply dabayein:", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold)
                val warnings = remember(review.proposedCells) {
                    MprValidator.validate(review.proposedCells)
                }
                warnings.forEach { w ->
                    Text("⚠ ${w.cellId}: ${w.message}", color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                }
                LazyColumn(modifier = Modifier.fillMaxWidth().heightIn(max=320.dp)) {
                    items(review.proposedCells.entries.toList()) { (id, value) ->
                        Row(modifier = Modifier.fillMaxWidth().padding(vertical=2.dp), horizontalArrangement = Arrangement.SpaceBetween) {
                            Text("$id", style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f))
                            OutlinedTextField(value = value, onValueChange = { onEdit(id, it) }, singleLine = true, modifier = Modifier.width(120.dp).testTag("review_edit_$id"))
                            TextButton(onClick = { onRemove(id) }) { Text("Remove") }
                        }
                    }
                }
                Text("Abhi Sheet mein kuch nahi bhara hai — Apply karne par hi bharega.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        },
        confirmButton = { Button(onClick = onApply, modifier = Modifier.testTag("review_apply_button")) { Text("Apply") } },
        dismissButton = { TextButton(onClick = onDiscard) { Text("Discard") } }
    )
}
