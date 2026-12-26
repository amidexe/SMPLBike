package com.amidexe.smplbike

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import java.text.DateFormat
import java.util.Date

@Composable
internal fun PulseRangeScreen(
    current: HeartRateRange?,
    liveBpm: Int?,
    modifier: Modifier,
    initialRange: HeartRateRange? = current,
    save: (HeartRateRange?) -> Unit,
) {
    var lowerText by rememberSaveable { mutableStateOf((initialRange?.low ?: 120).toString()) }
    var upperText by rememberSaveable { mutableStateOf((initialRange?.high ?: 140).toString()) }
    var alertEnabled by rememberSaveable { mutableStateOf(initialRange?.alert != null) }
    var alertText by rememberSaveable { mutableStateOf((initialRange?.alert ?: 160).toString()) }
    val lower = lowerText.toIntOrNull()
    val upper = upperText.toIntOrNull()
    val alert = alertText.toIntOrNull().takeIf { alertEnabled }
    val validBounds = lower != null && upper != null && lower > 0 && upper > lower && upper <= 65535
    val validAlert = !alertEnabled || (alert != null && upper != null && alert > upper && alert <= 65535)

    Column(
        modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        DashboardWidget {
            Text(t(R.string.target_range), style = MaterialTheme.typography.titleMedium)
            liveBpm?.let {
                Text(t(R.string.pulse_current_summary, it), style = MaterialTheme.typography.bodyLarge)
            }
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                PulseInput(t(R.string.pulse_lower_bound), lowerText, { lowerText = it }, Modifier.weight(1f))
                PulseInput(t(R.string.pulse_upper_bound), upperText, { upperText = it }, Modifier.weight(1f))
            }
            Text(t(R.string.unit_bpm), style = MaterialTheme.typography.bodyLarge)
            if (!validBounds) Text(t(R.string.pulse_bounds_invalid), color = MaterialTheme.colorScheme.error,
                style = MaterialTheme.typography.bodyLarge)
        }
        DashboardWidget {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(t(R.string.warning_threshold), Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
                Switch(alertEnabled, { alertEnabled = it },
                    modifier = Modifier.semantics { contentDescription = t(R.string.warning_threshold) })
            }
            if (alertEnabled) {
                PulseInput(t(R.string.alert_threshold_bpm), alertText, { alertText = it }, Modifier.fillMaxWidth())
                if (!validAlert) Text(t(R.string.pulse_alert_invalid), color = MaterialTheme.colorScheme.error,
                    style = MaterialTheme.typography.bodyLarge)
            }
        }
        Button(onClick = { save(HeartRateRange(checkNotNull(lower), checkNotNull(upper), alert)) },
            enabled = validBounds && validAlert, modifier = Modifier.fillMaxWidth()) { Text(t(R.string.save_zones)) }
        if (current != null) {
            TextButton(onClick = { save(null) }, modifier = Modifier.align(Alignment.CenterHorizontally)) {
                Text(t(R.string.reset_zones))
            }
        }
    }
}

internal fun pulseAxis(range: HeartRateRange?): IntRange {
    val min = minOf(40, (range?.low ?: 50) - 10).coerceAtLeast(1)
    val max = maxOf(220, (range?.alert ?: range?.high ?: 220) + 10).coerceAtMost(65535)
    return min..max
}

internal fun centeredPulseRange(center: Int, halfWidth: Int, axis: IntRange): IntRange {
    val half = halfWidth.coerceIn(1, (axis.last - axis.first) / 2)
    val value = center.coerceIn(axis.first + half, axis.last - half)
    return (value - half)..(value + half)
}

@Composable
private fun PulseInput(label: String, value: String, change: (String) -> Unit, modifier: Modifier) {
    OutlinedTextField(value, { change(it.filter { character -> character in '0'..'9' }.take(5)) },
        modifier = modifier, label = { Text(label, style = MaterialTheme.typography.bodyMedium) }, textStyle = MaterialTheme.typography.bodyLarge,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
        singleLine = true)
}

@Composable
internal fun pulseAccent(bpm: Int?, range: HeartRateRange?): Color {
    val colors = MaterialTheme.colorScheme
    if (bpm == null) return colors.outlineVariant
    if (range == null) return colors.primary
    val normal = pulseZoneColor(HeartRateZone.InRange)
    val warning = pulseZoneColor(HeartRateZone.Above)
    val alert = range.alert
    return when {
        bpm < range.low -> lerp(
            pulseZoneColor(HeartRateZone.Below), normal,
            zonePosition(bpm.toDouble(), (range.low - 8)..range.low),
        )
        bpm <= range.high -> normal
        alert == null -> lerp(normal, warning, zonePosition(bpm.toDouble(), range.high..(range.high + 12)))
        bpm >= alert -> colors.error
        else -> {
            val progress = zonePosition(bpm.toDouble(), range.high..alert)
            if (progress < 0.5f) lerp(normal, warning, progress * 2f)
            else lerp(warning, colors.error, (progress - 0.5f) * 2f)
        }
    }
}

@Composable
internal fun pulseZoneColor(zone: HeartRateZone?): Color {
    val dark = MaterialTheme.colorScheme.surface.luminance() < 0.45f
    return when (zone) {
        HeartRateZone.Below -> if (dark) Color(0xFFADCFFF) else Color(0xFF245E9C)
        HeartRateZone.InRange -> if (dark) Color(0xFF77D8B7) else Color(0xFF006B55)
        HeartRateZone.Above -> if (dark) Color(0xFFFFC47D) else Color(0xFF895015)
        HeartRateZone.Warning -> MaterialTheme.colorScheme.error
        null -> MaterialTheme.colorScheme.onSurface
    }
}

@Composable
internal fun ZoneHistoryDialog(
    changes: List<ZoneChange>,
    durationMs: Map<HeartRateZone, Long>,
    showWarning: Boolean,
    close: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = close,
        title = { Text(t(R.string.heart_rate_zones)) },
        text = {
            Column(
                Modifier.heightIn(max = 320.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                HeartRateZone.entries.filter { showWarning || it != HeartRateZone.Warning }.forEach { zone ->
                    val seconds = (durationMs[zone] ?: 0L) / 1000
                    val label = t(R.string.min_sec, seconds / 60, seconds % 60)
                    Text("${zone.label} · $label", style = MaterialTheme.typography.bodyMedium)
                }
                if (changes.isNotEmpty()) Text(t(R.string.zone_changes), style = MaterialTheme.typography.titleMedium)
                changes.forEach { change ->
                    Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                        val time = DateFormat.getTimeInstance(DateFormat.MEDIUM, BuddyPresentation.language.locale).format(Date(change.epochMs))
                        Text(t(R.string.bpm, time, change.bpm), style = MaterialTheme.typography.titleSmall)
                        Text("${change.from.label} → ${change.to.label.lowercase()}")
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = close) { Text(t(R.string.close)) } },
    )
}
