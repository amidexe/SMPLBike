package com.amidexe.smplbike

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp

internal data class DriveSample(val timeMs: Long, val telemetry: Telemetry)

private const val TEMPERATURE_WINDOW_MS = 300_000L
private const val POWER_WINDOW_MS = 90_000L

internal fun List<DriveSample>.withDriveSample(sample: Telemetry, nowMs: Long): List<DriveSample> {
    val recent = takeLastWhile { nowMs - it.timeMs <= TEMPERATURE_WINDOW_MS }
    if (recent.lastOrNull()?.let { nowMs - it.timeMs < 350 } == true) return recent
    return recent + DriveSample(nowMs, sample)
}

@Composable
internal fun DriveTrend(points: List<DriveSample>, metric: GaugeMetric, accent: Color) {
    val isPower = metric == GaugeMetric.Power
    val window = if (isPower) POWER_WINDOW_MS else TEMPERATURE_WINDOW_MS
    val label = t(if (isPower) R.string.metric_last_90_seconds else R.string.metric_last_5_minutes, metric.title)
    val latest = points.lastOrNull()?.timeMs ?: return
    val values = points.takeLastWhile { latest - it.timeMs <= window }.mapNotNull { point ->
        metric.value(point.telemetry)?.takeIf(Double::isFinite)?.let { point.timeMs to it }
    }
    if (values.size < 2) return
    val last = values.last().first
    val min = values.minOf { it.second }
    val max = values.maxOf { it.second }
    val low = if (metric == GaugeMetric.Power) minOf(0.0, min) else min - 2.0
    val high = if (metric == GaugeMetric.Power) maxOf(1.0, max) else max + 2.0
    val baseline = if (isPower) 0.0 else low
    Canvas(Modifier.fillMaxWidth().height(30.dp).semantics { contentDescription = label }) {
        val inset = 4.dp.toPx()
        val height = (size.height - 2 * inset).coerceAtLeast(1f)
        val width = (size.width - 2 * inset).coerceAtLeast(1f)
        fun y(reading: Double) = inset + height * (1f - ((reading - low) / (high - low)).toFloat())
        fun x(time: Long) = inset + width * (1f - (last - time) / window.toFloat())
        val floor = y(baseline)
        val plot = values.map { (time, reading) -> Offset(x(time), y(reading)) }
        val line = Path().apply {
            moveTo(plot.first().x, plot.first().y)
            plot.zipWithNext().forEach { (from, to) ->
                val middle = (from.x + to.x) / 2
                cubicTo(middle, from.y, middle, to.y, to.x, to.y)
            }
        }
        val fill = Path().apply {
            addPath(line)
            lineTo(plot.last().x, floor)
            lineTo(plot.first().x, floor)
            close()
        }
        drawPath(fill, Brush.verticalGradient(listOf(accent.copy(alpha = 0.18f), Color.Transparent)))
        drawPath(line, accent, style = Stroke(2.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
    }
}
