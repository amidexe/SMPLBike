package com.amidexe.smplbike

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RangeSlider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlin.math.roundToInt

internal data class GaugeThresholds(val warning: Int, val upper: Int)

internal enum class GaugeMetric(
    val titleRes: Int,

    val axis: IntRange,
    val defaults: GaugeThresholds?,
) {
    Motor(R.string.motor_temperature, -20..150, GaugeThresholds(85, 120)),
    Controller(R.string.vesc_temperature, -20..150, GaugeThresholds(85, 95)),
    Power(R.string.battery_power, 0..3000, null);

    val title get() = t(titleRes)

    val unit get() = if (this == Power) t(R.string.unit_w) else "°C"


    fun value(sample: Telemetry?): Double? = when (this) {
        Motor -> sample?.motorC
        Controller -> sample?.controllerC
        Power -> sample?.let { it.voltage * it.batteryAmps }
    }

    fun accepts(value: GaugeThresholds): Boolean =
        value.warning in axis && value.upper in axis && value.warning < value.upper
}

@Composable
internal fun ZoneTrack(
    axis: IntRange,
    thresholds: List<Int>,
    colors: List<Color>,
    reading: Double?,
    markerColor: Color,
    description: String,
    height: Dp = 22.dp,
) {
    val backdrop = MaterialTheme.colorScheme.surfaceContainerLow
    val shimmer by animateColorAsState(markerColor, tween(200), label = t(R.string.marker_color))
    val position by animateFloatAsState(
        zonePosition(reading ?: axis.first.toDouble(), axis),
        tween(200),
        label = t(R.string.marker_position),
    )
    Canvas(Modifier.fillMaxWidth().height(height).semantics { contentDescription = description }) {
        val inset = minOf(7.dp, height / 2).toPx()
        val thickness = minOf(7.dp, height / 2).toPx()
        val width = (size.width - inset * 2).coerceAtLeast(0f)
        val gap = 2.dp.toPx()
        val boundaries = listOf(axis.first) + thresholds + axis.last
        for ((index, color) in colors.withIndex()) {
            val start = inset + width * zonePosition(boundaries[index].toDouble(), axis) + if (index == 0) 0f else gap
            val end = inset + width * zonePosition(boundaries[index + 1].toDouble(), axis) -
                if (index == colors.lastIndex) 0f else gap
            if (end > start) drawLine(color, Offset(start, center.y), Offset(end, center.y),
                strokeWidth = thickness, cap = StrokeCap.Butt)
        }
        if (reading != null) {
            val point = Offset(inset + width * position, center.y)
            drawCircle(backdrop, radius = inset, center = point)
            drawCircle(shimmer, radius = inset * 5f / 7f, center = point)
        }
    }
}

internal fun zonePosition(value: Double, axis: IntRange): Float =
    ((value - axis.first) / (axis.last.toDouble() - axis.first)).coerceIn(0.0, 1.0).toFloat()

@Composable
internal fun gaugeMarkerColor(thresholds: GaugeThresholds?, reading: Double?): Color {
    val colors = MaterialTheme.colorScheme
    val normal = pulseZoneColor(HeartRateZone.InRange)
    val warning = pulseZoneColor(HeartRateZone.Above)
    return when {
        reading == null -> colors.outlineVariant
        thresholds == null -> colors.primary
        reading < thresholds.warning -> lerp(
            normal, warning, zonePosition(reading, (thresholds.warning - 10)..thresholds.warning),
        )
        else -> lerp(warning, colors.error, zonePosition(reading, thresholds.warning..thresholds.upper))
    }
}

@Composable
internal fun ReactiveGaugeBar(
    axis: IntRange,
    reading: Double?,
    thresholds: List<Int>,
    color: Color,
    description: String,
    modifier: Modifier = Modifier,
) {
    val colors = MaterialTheme.colorScheme
    val fraction by animateFloatAsState(
        reading?.let { zonePosition(it, axis) } ?: 0f, tween(330), label = t(R.string.marker_position),
    )
    val accent by animateColorAsState(color, tween(420), label = t(R.string.marker_color))
    Canvas(modifier.fillMaxWidth().height(14.dp).semantics { contentDescription = description }) {
        val stroke = 6.dp.toPx()
        val start = stroke / 2
        val width = (size.width - stroke).coerceAtLeast(0f)
        val end = start + width
        val y = center.y
        drawLine(colors.outlineVariant, Offset(start, y), Offset(end, y), stroke, StrokeCap.Round)
        if (reading != null && fraction > 0f) {
            drawLine(accent.copy(alpha = 0.19f), Offset(start, y), Offset(start + width * fraction, y),
                10.dp.toPx(), StrokeCap.Round)
            drawLine(accent, Offset(start, y), Offset(start + width * fraction, y), stroke, StrokeCap.Round)
        }
        for (threshold in thresholds) {
            val x = start + width * zonePosition(threshold.toDouble(), axis)
            drawLine(colors.onSurface.copy(alpha = 0.70f), Offset(x, y - 4.dp.toPx()),
                Offset(x, y + 4.dp.toPx()), 1.dp.toPx(), StrokeCap.Round)
        }
    }
}

@Composable
internal fun GaugeScale(
    metric: GaugeMetric,
    thresholds: GaugeThresholds?,
    reading: Double?,
    showLabels: Boolean = true,
    openSettings: (() -> Unit)? = null,
) {
    val labelColor = MaterialTheme.colorScheme.onSurfaceVariant
    val marker = gaugeMarkerColor(thresholds, reading)
    val description = gaugeDescription(metric, reading, thresholds)
    Column(if (openSettings == null) Modifier else Modifier.clickable(onClick = openSettings)) {
        ReactiveGaugeBar(metric.axis, reading, thresholds?.let { listOf(it.warning, it.upper) }.orEmpty(),
            marker, description)
        if (showLabels) Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            thresholds?.let {
                Text(value(it.warning.toDouble(), metric.unit, 0), color = labelColor, style = MaterialTheme.typography.labelSmall)
                Text(value(it.upper.toDouble(), metric.unit, 0), color = labelColor, style = MaterialTheme.typography.labelSmall)
            } ?: Text(if (openSettings == null) t(R.string.no_thresholds_2) else t(R.string.set_thresholds),
                color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.labelSmall)
        }
    }
}

internal fun gaugeDescription(metric: GaugeMetric, reading: Double?, thresholds: GaugeThresholds?): String {
    val readingLabel = value(reading, metric.unit, 0)
    return when {
        reading == null -> t(R.string.no_reading)
        thresholds == null -> t(R.string.no_thresholds, readingLabel)
        reading >= thresholds.upper -> t(R.string.upper_threshold, readingLabel)
        reading >= thresholds.warning -> t(R.string.warning_zone, readingLabel)
        else -> t(R.string.below_threshold, readingLabel)
    }
}

@Composable
internal fun GaugeThresholdScreen(
    metric: GaugeMetric,
    thresholds: GaugeThresholds?,
    reading: Double?,
    modifier: Modifier,
    save: (GaugeThresholds?) -> Unit,
) {
    val initial = thresholds ?: GaugeThresholds(metric.axis.first, metric.axis.last)
    var warning by rememberSaveable { mutableIntStateOf(initial.warning) }
    var upper by rememberSaveable { mutableIntStateOf(initial.upper) }
    val draft = GaugeThresholds(warning, upper)
    val configured = thresholds != null || draft != initial
    val units = BuddyPresentation.units
    fun display(value: Int) = if (metric == GaugeMetric.Power) value.toFloat()
        else units.temperature(value.toDouble()).toFloat()
    fun canonical(value: Float) = if (metric == GaugeMetric.Power) value.roundToInt()
        else units.celsius(value.toDouble()).roundToInt()
    Column(
        modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        DashboardWidget {
            Text(metric.title, style = MaterialTheme.typography.titleMedium)
            Text(if (configured) "${value(warning.toDouble(), metric.unit, 0)} – ${value(upper.toDouble(), metric.unit, 0)}" else t(R.string.no_thresholds_2),
                style = MaterialTheme.typography.displaySmall)
            RangeSlider(
                value = display(warning)..display(upper),
                onValueChange = {
                    val next = GaugeThresholds(canonical(it.start), canonical(it.endInclusive))
                    if (metric.accepts(next)) {
                        warning = next.warning
                        upper = next.upper
                    }
                },
                colors = SliderDefaults.colors(activeTrackColor = pulseZoneColor(HeartRateZone.Above)),
                valueRange = display(metric.axis.first)..display(metric.axis.last),
                modifier = Modifier.semantics { contentDescription = t(R.string.warning_and_upper_thresholds) },
            )
            GaugeScale(metric, draft.takeIf { configured }, reading)
            Text(
                if (metric.defaults == null) t(R.string.set_display_thresholds_manually)
                else t(R.string.these_display_thresholds_apply_on_this_phone),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Button(onClick = { save(draft) }, modifier = Modifier.fillMaxWidth(), enabled = configured) {
            Text(t(R.string.save_thresholds))
        }
        if (thresholds != metric.defaults) {
            TextButton(onClick = { save(metric.defaults) }) {
                Text(if (metric.defaults == null) t(R.string.remove_thresholds) else t(R.string.restore_simple_defaults))
            }
        }
    }
}
