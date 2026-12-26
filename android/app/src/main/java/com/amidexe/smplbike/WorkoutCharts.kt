package com.amidexe.smplbike

import android.text.format.DateUtils
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.PointerInputScope
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.unit.dp
import java.text.DateFormat
import java.util.Date
import java.util.TimeZone
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.roundToLong

private data class WorkoutPlotPoint(val time: Long, val value: Double, val startsSegment: Boolean)
private data class WorkoutPlot(
    val title: Int,
    val unit: Int,
    val points: List<WorkoutPlotPoint>,
    val average: Double?,
)

private val plotInset = 4.dp

@Composable
internal fun WorkoutCharts(session: CyclingWorkout, load: WorkoutLoad) {
    val plots = remember(session, load) {
        val watts = session.pedaling.riderPowerWindows().map { sample ->
            WorkoutPlotPoint(sample.timeMs, checkNotNull(sample.watts), sample.segmentStart)
        }
        listOf(
            WorkoutPlot(R.string.workout_plot_rider_power, R.string.unit_w, watts, load.work.averageWatts),
            WorkoutPlot(R.string.cadence, R.string.workout_rpm,
                session.pedaling.map { WorkoutPlotPoint(it.timeMs, it.rpm, it.segmentStart) }, load.cadence),
            WorkoutPlot(R.string.heart_rate, R.string.unit_bpm,
                session.pulse.map { WorkoutPlotPoint(it.timeMs, it.bpm.toDouble(), it.segmentStart) }, session.averagePulse),
        ).filter { it.points.size > 1 }
    }
    if (plots.isEmpty() || session.endedMs <= session.startedMs) return
    var selectedPosition by rememberSaveable(session.id) { mutableStateOf<Float?>(null) }
    val span = session.endedMs - session.startedMs
    val selectedTime = selectedPosition?.let { session.startedMs + (span * it.toDouble()).roundToLong() }
    fun selectTime(time: Long) {
        selectedPosition = ((time - session.startedMs).toDouble() / span).toFloat()
    }

    val locale = BuddyPresentation.language.locale
    val zone = TimeZone.getDefault()
    val clock = remember(locale, zone) {
        DateFormat.getTimeInstance(DateFormat.MEDIUM, locale).apply { timeZone = zone }
    }
    val type = MaterialTheme.typography
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(selectedTime?.let { t(R.string.workout_plot_time, plotTime(it - session.startedMs), clock.format(Date(it))) }
                ?: t(R.string.workout_plot_averages), Modifier.weight(1f), style = type.bodySmall, color = muted)
            if (selectedTime == null) {
                Text(t(R.string.workout_plot_hint), style = type.bodySmall, color = muted)
            }
        }
        plots.forEach { plot ->
            val power = plot.unit == R.string.unit_w
            val highest = remember(plot) { plot.points.maxBy { it.value } }
            val limit = if (power) ceil(highest.value).coerceAtLeast(25.0) else highest.value.coerceAtLeast(1.0)
            val nearest = selectedTime?.let { at ->
                plot.points.closestTo(at)?.takeIf { abs(it.time - at) <= 2500 }
            }
            val reading = if (selectedTime == null) plot.average else nearest?.value
            SettingsGroup {
                Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text(t(plot.title), style = type.titleSmall)
                            if (reading != null) {
                                Text(plotReading(reading, plot.unit), style = type.bodyLarge)
                            } else if (selectedTime != null) {
                                Text(t(R.string.workout_plot_no_data), style = type.bodySmall, color = muted)
                            }
                        }
                        TextButton(onClick = { selectTime(highest.time) }) {
                            Text(t(R.string.workout_maximum, plotReading(highest.value, plot.unit)),
                                style = type.labelLarge)
                        }
                    }
                    WorkoutGraph(plot, session.startedMs, span, limit, selectedTime, nearest, ::selectTime)
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text(plotTime(0L), style = type.bodySmall, color = muted)
                        if (power) Text(t(R.string.workout_plot_range, value(limit, t(plot.unit), 0)),
                            style = type.bodySmall, color = muted)
                        Text(plotTime(span), style = type.bodySmall, color = muted)
                    }
                }
            }
        }
    }
}

private fun plotReading(reading: Double, unit: Int): String =
    if (unit == R.string.unit_w) "≈${value(reading, t(unit), if (reading in 0.0..<10.0) 1 else 0)}"
    else value(reading, t(unit), 0)

private fun plotTime(milliseconds: Long): String = DateUtils.formatElapsedTime(milliseconds / 1000)

private fun List<WorkoutPlotPoint>.closestTo(time: Long): WorkoutPlotPoint? {
    val index = binarySearchBy(time, selector = WorkoutPlotPoint::time)
    if (index >= 0) return this[index]
    val next = -index - 1
    val left = getOrNull(next - 1) ?: return getOrNull(next)
    val right = getOrNull(next) ?: return left
    return if (time - left.time <= right.time - time) left else right
}

@Composable
private fun WorkoutGraph(
    plot: WorkoutPlot,
    start: Long,
    span: Long,
    limit: Double,
    selectedTime: Long?,
    nearest: WorkoutPlotPoint?,
    onSelect: (Long) -> Unit,
) {
    val accent = MaterialTheme.colorScheme.primary
    val surface = MaterialTheme.colorScheme.surfaceContainerLow
    val cursor by rememberUpdatedState(selectedTime)
    val marker by rememberUpdatedState(nearest)
    val selectTime by rememberUpdatedState(onSelect)
    val segments = remember(plot) {
        val result = mutableListOf<MutableList<WorkoutPlotPoint>>()
        plot.points.forEachIndexed { index, point ->
            val previous = plot.points.getOrNull(index - 1)
            if (previous == null || point.startsSegment || point.time - previous.time > 3500) result.add(mutableListOf())
            result.last().add(point)
        }
        result
    }
    val peaks = remember(plot, segments) {
        if (plot.unit != R.string.unit_w) emptyList()
        else segments.flatMap { segment ->
            segment.filterIndexed { index, point ->
                val left = segment.getOrNull(index - 1)
                val right = segment.getOrNull(index + 1)
                left != null && right != null && point.value >= maxOf(left.value, right.value) &&
                    point.value > minOf(left.value, right.value)
            }
        }
    }
    val label = t(plot.title)

    val selectAt: PointerInputScope.(Float) -> Unit = { x ->
        val inset = plotInset.toPx()
        val plotWidth = (size.width - inset * 2).coerceAtLeast(1f)
        val fraction = ((x - inset) / plotWidth).coerceIn(0f, 1f)
        val time = start + (span * fraction.toDouble()).roundToLong()
        val tolerance = span * (8.dp.toPx() / plotWidth).toDouble()
        selectTime(peaks.closestTo(time)?.takeIf { abs(it.time - time) <= tolerance }?.time ?: time)
    }

    Spacer(Modifier.fillMaxWidth().height(76.dp)
        .pointerInput(plot, start, span) {
            detectTapGestures { selectAt(it.x) }
        }
        .pointerInput(plot, start, span) {
            detectHorizontalDragGestures(onDragStart = { selectAt(it.x) }) { change, _ ->
                selectAt(change.position.x)
            }
        }
        .semantics {
            contentDescription = label
            val progress = selectedTime?.let { (it - start).toDouble() / span }?.toFloat() ?: 0f
            progressBarRangeInfo = ProgressBarRangeInfo(progress.coerceIn(0f, 1f), 0f..1f)
            setProgress {
                onSelect(start + (span * it.coerceIn(0f, 1f).toDouble()).roundToLong())
                true
            }
        }
        .drawWithCache {
            val inset = plotInset.toPx()
            val width = (size.width - inset * 2).coerceAtLeast(1f)
            val floor = size.height - inset
            fun xAt(time: Long) =
                inset + width * ((time - start).toDouble() / span).toFloat().coerceIn(0f, 1f)
            fun point(sample: WorkoutPlotPoint) = Offset(
                xAt(sample.time),
                floor - (floor - inset) * (sample.value / limit).toFloat().coerceIn(0f, 1f),
            )

            val curve = Path()
            val dots = mutableListOf<Offset>()
            for (segment in segments) {
                var previous = point(segment.first())
                if (segment.size == 1) {
                    dots.add(previous)
                } else {
                    curve.moveTo(previous.x, previous.y)
                    for (index in 1 until segment.size) {
                        val next = point(segment[index])
                        val middle = (previous.x + next.x) / 2
                        curve.cubicTo(middle, previous.y, middle, next.y, next.x, next.y)
                        previous = next
                    }
                }
            }
            val stroke = Stroke(1.25.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round)
            val markerRadius = 4.dp.toPx()
            onDrawBehind {
                drawPath(curve, accent, style = stroke)
                for (dot in dots) drawCircle(accent, 1.5.dp.toPx(), center = dot)
                cursor?.let {
                    val x = xAt(it)
                    drawLine(accent.copy(alpha = .45f), Offset(x, inset), Offset(x, floor), 1.dp.toPx())
                }
                marker?.let {
                    val center = point(it)
                    drawCircle(surface, markerRadius, center)
                    drawCircle(accent, markerRadius, center, style = Stroke(1.5.dp.toPx()))
                }
            }
        }
    )
}
