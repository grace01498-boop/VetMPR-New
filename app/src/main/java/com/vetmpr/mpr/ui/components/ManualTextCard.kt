package com.vetmpr.mpr.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp

@Composable
fun ManualTextCard(onTextAnalyze: (String) -> Unit, modifier: Modifier = Modifier) {
    var text by remember { mutableStateOf("") }
    Card(modifier = modifier.fillMaxWidth(), shape = MaterialTheme.shapes.large,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = BorderStroke(1.2.dp, MaterialTheme.colorScheme.primary.copy(alpha=0.25f)),
        elevation = CardDefaults.cardElevation(defaultElevation=2.dp)) {
        Column(modifier = Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Surface(shape = androidx.compose.foundation.shape.RoundedCornerShape(8.dp), color = MaterialTheme.colorScheme.tertiaryContainer, contentColor = MaterialTheme.colorScheme.onTertiaryContainer) {
                    Icon(Icons.Default.Edit, contentDescription = null, modifier = Modifier.padding(6.dp).size(18.dp))
                }
                Column {
                    Text("Type karke data bharein (Manual)", style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onSurface)
                    Text("Text paste karein — AI sahi proforma/column mein rakhega", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            OutlinedTextField(value = text, onValueChange = { text = it }, label = { Text("Jaise: Gir mein 25, HS 360, Treat 25 gay 4 bhains") }, minLines = 3, modifier = Modifier.fillMaxWidth().testTag("manual_input_field"))
            Button(onClick = { onTextAnalyze(text) }, modifier = Modifier.fillMaxWidth().heightIn(min=48.dp).testTag("manual_fill_button")) {
                Text("Type kiye text se sheet bharein")
            }
            if (text.isNotBlank()) Text(text.take(200), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}
