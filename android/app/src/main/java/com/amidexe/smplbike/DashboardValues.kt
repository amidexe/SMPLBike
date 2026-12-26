package com.amidexe.smplbike

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

internal data class DashboardValue(val label: String, val value: String, val unit: String? = null)

internal fun dashboardValue(
    label: String,
    number: Double,
    unit: String,
    decimals: Int = 0,
    approximate: Boolean = false,
): DashboardValue {
    val digits = format(displayedNumber(number, unit), decimals)
    return DashboardValue(label, if (approximate) "≈$digits" else digits, displayedUnit(unit))
}

@Composable
internal fun DashboardValueRows(values: List<DashboardValue>, modifier: Modifier = Modifier) {
    val type = MaterialTheme.typography
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    val unitColumn = 48.dp * LocalDensity.current.fontScale.coerceAtLeast(1f)
    Column(modifier.fillMaxWidth()) {
        for (reading in values) {
            Row(Modifier.fillMaxWidth().heightIn(min = 34.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(reading.label, Modifier.weight(1f).padding(end = 12.dp), style = type.bodyMedium, color = muted)
                DashboardNumber(reading.value, reading.unit, type.titleMedium, unitColumn)
            }
        }
    }
}

@Composable
internal fun DashboardNumber(
    value: String,
    unit: String?,
    style: TextStyle,
    unitWidth: Dp? = null,
    unitStyle: TextStyle = MaterialTheme.typography.bodySmall,
) {
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(value, Modifier.alignByBaseline(), style = style.withTabularDigits())
        // Reserve the same unit column for a clock value and for sensor readings.
        if (unit != null || unitWidth != null) {
            val width = if (unitWidth == null) Modifier else Modifier.width(unitWidth)
            Text(unit.orEmpty(), width.alignByBaseline(), style = unitStyle,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

internal fun TextStyle.withTabularDigits() = copy(
    fontFeatureSettings = listOfNotNull(fontFeatureSettings, "\"tnum\"").joinToString(", "),
)
