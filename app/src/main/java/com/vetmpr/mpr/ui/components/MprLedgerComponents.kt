package com.vetmpr.mpr.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.vetmpr.mpr.domain.MprCalculator
import com.vetmpr.mpr.ui.theme.AiFilledCellDark
import com.vetmpr.mpr.ui.theme.AiFilledCellLight
import com.vetmpr.mpr.ui.theme.AutoCalcCellDark
import com.vetmpr.mpr.ui.theme.AutoCalcCellLight
import com.vetmpr.mpr.ui.theme.Grid
import com.vetmpr.mpr.ui.theme.LocalIsDarkTheme
import com.vetmpr.mpr.ui.theme.Radii
import com.vetmpr.mpr.ui.theme.TabularCellTextStyle
import com.vetmpr.mpr.ui.theme.TabularTotalTextStyle

@Composable
fun SectionAccordionCard(
    sectionNumber: String,
    title: String,
    subtitle: String? = null,
    summaryBadge: String? = null,
    expanded: Boolean,
    onToggle: () -> Unit,
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit
) {
    val dark = LocalIsDarkTheme.current
    Card(
        modifier = modifier.fillMaxWidth(),
        shape = Radii.MediumShape,
        colors = CardDefaults.cardColors(
            containerColor = if (dark) {
                MaterialTheme.colorScheme.surface.copy(alpha = 0.84f)
            } else {
                Color.White.copy(alpha = 0.90f)
            }
        ),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = if (dark) 0.24f else 0.14f)),
        elevation = CardDefaults.cardElevation(defaultElevation = 2.dp)
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable(onClick = onToggle)
                    .heightIn(min = 56.dp)
                    .padding(Grid.Base),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Surface(
                    shape = Radii.SmallShape,
                    color = MaterialTheme.colorScheme.primary,
                    contentColor = MaterialTheme.colorScheme.onPrimary,
                    shadowElevation = 1.dp
                ) {
                    Text(
                        text = sectionNumber,
                        style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Bold),
                        modifier = Modifier.padding(horizontal = Grid.Unit, vertical = Grid.Half)
                    )
                }
                Spacer(modifier = Modifier.width(Grid.Unit))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = title,
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                    if (!subtitle.isNullOrBlank()) {
                        Text(
                            text = subtitle,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
                if (!summaryBadge.isNullOrBlank()) {
                    Spacer(modifier = Modifier.width(Grid.Unit))
                    Surface(
                        shape = Radii.PillShape,
                        color = MaterialTheme.colorScheme.secondaryContainer,
                        contentColor = MaterialTheme.colorScheme.onSecondaryContainer
                    ) {
                        Text(
                            text = summaryBadge,
                            style = TabularTotalTextStyle,
                            modifier = Modifier.padding(horizontal = Grid.Unit, vertical = Grid.Half)
                        )
                    }
                }
                Spacer(modifier = Modifier.width(Grid.Unit))
                Icon(
                    imageVector = if (expanded) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
                    contentDescription = if (expanded) "Collapse section" else "Expand section",
                    tint = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            AnimatedVisibility(
                visible = expanded,
                enter = expandVertically(),
                exit = shrinkVertically()
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = Grid.Base, end = Grid.Base, bottom = Grid.Base),
                    content = content
                )
            }
        }
    }
}

@Composable
fun LedgerHeaderCell(
    text: String,
    width: Dp,
    height: Dp = 36.dp,
    backgroundColor: Color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.55f),
    textColor: Color = MaterialTheme.colorScheme.onPrimaryContainer,
    alignStart: Boolean = false
) {
    Box(
        modifier = Modifier
            .width(width)
            .height(height)
            .background(backgroundColor)
            .border(0.6.dp, MaterialTheme.colorScheme.outline)
            .padding(horizontal = 4.dp, vertical = 2.dp),
        contentAlignment = if (alignStart) Alignment.CenterStart else Alignment.Center
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.labelSmall.copy(
                fontWeight = FontWeight.Bold,
                lineHeight = 12.sp
            ),
            color = textColor,
            textAlign = if (alignStart) TextAlign.Start else TextAlign.Center,
            maxLines = 3,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
fun LedgerRowLabelCell(
    text: String,
    width: Dp,
    height: Dp = 44.dp,
    isBold: Boolean = false,
    isHighlightRow: Boolean = false
) {
    val bg = if (isHighlightRow) {
        MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.4f)
    } else {
        MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f)
    }
    Box(
        modifier = Modifier
            .width(width)
            .height(height)
            .background(bg)
            .border(0.6.dp, MaterialTheme.colorScheme.outline)
            .padding(horizontal = 6.dp, vertical = 2.dp),
        contentAlignment = Alignment.CenterStart
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.bodySmall.copy(
                fontWeight = if (isBold || isHighlightRow) FontWeight.Bold else FontWeight.Medium,
                lineHeight = 13.sp
            ),
            color = MaterialTheme.colorScheme.onSurface,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
fun LedgerCellInput(
    cellId: String,
    value: String,
    onValueChange: (String) -> Unit,
    width: Dp = 66.dp,
    height: Dp = 44.dp,
    readOnly: Boolean = false,
    isAiFilled: Boolean = false,
    isTextField: Boolean = false,
    placeholder: String = ""
) {
    val dark = LocalIsDarkTheme.current
    val bgColor = when {
        readOnly -> if (dark) AutoCalcCellDark else AutoCalcCellLight
        isAiFilled -> if (dark) AiFilledCellDark else AiFilledCellLight
        else -> MaterialTheme.colorScheme.surface
    }
    val textColor = when {
        readOnly -> MaterialTheme.colorScheme.primary
        else -> MaterialTheme.colorScheme.onSurface
    }
    val style = if (readOnly) TabularTotalTextStyle else TabularCellTextStyle

    val cellBorderColor = when {
        isAiFilled && !readOnly && !dark -> com.vetmpr.mpr.ui.theme.AiFilledCellBorderLight
        else -> MaterialTheme.colorScheme.outline
    }
    val cellBorderWidth = if (isAiFilled && !readOnly) 1.dp else 0.6.dp

    Box(
        modifier = Modifier
            .width(width)
            .height(height)
            .background(bgColor)
            .border(cellBorderWidth, cellBorderColor)
            .padding(horizontal = 4.dp),
        contentAlignment = Alignment.Center
    ) {
        if (readOnly) {
            Text(
                text = value.ifEmpty { "0" },
                style = style,
                color = textColor,
                textAlign = TextAlign.Center,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.testTag("cell_$cellId")
            )
        } else {
            BasicTextField(
                value = value,
                onValueChange = { incoming ->
                    // v1.4: convert Devanagari digits to ASCII before filtering,
                    // so Hindi typing (२५) stores as "25" and totals compute.
                    val ascii = MprCalculator.normalizeDigits(incoming)
                    val cleaned = if (isTextField) {
                        ascii.take(120)
                    } else {
                        ascii.filter { it.isDigit() || it == '.' || it == '-' }.take(12)
                    }
                    onValueChange(cleaned)
                },
                singleLine = true,
                textStyle = style.copy(
                    color = textColor,
                    textAlign = if (isTextField) TextAlign.Start else TextAlign.Center
                ),
                cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                keyboardOptions = KeyboardOptions(
                    keyboardType = if (isTextField) KeyboardType.Text else KeyboardType.Decimal
                ),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("cell_$cellId"),
                decorationBox = { innerTextField ->
                    Box(
                        modifier = Modifier.fillMaxWidth(),
                        contentAlignment = if (isTextField) Alignment.CenterStart else Alignment.Center
                    ) {
                        if (value.isEmpty() && placeholder.isNotEmpty()) {
                            Text(
                                text = placeholder,
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.55f),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        innerTextField()
                    }
                }
            )
        }
    }
}

@Composable
fun MetaTextField(
    label: String,
    value: String,
    onValueChange: (String) -> Unit,
    testTagName: String,
    modifier: Modifier = Modifier
) {
    OutlinedTextField(
        value = value,
        onValueChange = { onValueChange(it.take(80)) },
        label = { Text(label, maxLines = 1, overflow = TextOverflow.Ellipsis) },
        singleLine = true,
        textStyle = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.SemiBold),
        modifier = modifier.testTag(testTagName)
    )
}

@Composable
fun KpiMetricPill(
    label: String,
    value: String,
    icon: ImageVector,
    containerColor: Color,
    contentColor: Color,
    modifier: Modifier = Modifier
) {
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(12.dp),
        color = containerColor,
        contentColor = contentColor
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 11.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Icon(
                imageVector = icon,
                contentDescription = label,
                modifier = Modifier.size(18.dp)
            )
            Column {
                Text(
                    text = label,
                    style = MaterialTheme.typography.labelSmall,
                    color = contentColor.copy(alpha = 0.85f),
                    maxLines = 1
                )
                Text(
                    text = value,
                    style = TabularTotalTextStyle.copy(fontSize = 14.sp),
                    color = contentColor,
                    maxLines = 1
                )
            }
        }
    }
}

@Composable
fun SwipeLedgerHint() {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(bottom = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Text(
            text = "← Scroll table horizontally to view all official columns →",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            LegendDot(
                color = if (isSystemInDarkTheme()) AiFilledCellDark else AiFilledCellLight,
                label = "AI Filled"
            )
            LegendDot(
                color = if (isSystemInDarkTheme()) AutoCalcCellDark else AutoCalcCellLight,
                label = "Auto Total"
            )
        }
    }
}

@Composable
private fun LegendDot(color: Color, label: String) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(
            modifier = Modifier
                .size(10.dp)
                .clip(RoundedCornerShape(2.dp))
                .background(color)
                .border(0.6.dp, MaterialTheme.colorScheme.outline, RoundedCornerShape(2.dp))
        )
        Spacer(modifier = Modifier.width(4.dp))
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}
