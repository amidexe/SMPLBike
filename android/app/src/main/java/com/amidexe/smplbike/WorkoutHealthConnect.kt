package com.amidexe.smplbike

import android.os.Build
import androidx.health.connect.client.HealthConnectClient
import androidx.health.connect.client.permission.HealthPermission
import androidx.health.connect.client.records.CyclingPedalingCadenceRecord
import androidx.health.connect.client.records.DistanceRecord
import androidx.health.connect.client.records.ExerciseLap
import androidx.health.connect.client.records.ExerciseSessionRecord
import androidx.health.connect.client.records.HeartRateRecord
import androidx.health.connect.client.records.PowerRecord
import androidx.health.connect.client.records.Record
import androidx.health.connect.client.records.metadata.Device
import androidx.health.connect.client.records.metadata.DataOrigin
import androidx.health.connect.client.records.metadata.Metadata
import androidx.health.connect.client.request.ReadRecordsRequest
import androidx.health.connect.client.time.TimeRangeFilter
import androidx.health.connect.client.units.Length
import androidx.health.connect.client.units.Power
import java.time.Instant
import java.time.ZoneId
import kotlin.reflect.KClass

private const val MAX_SAMPLES_PER_RECORD = 600
private const val EXPORT_WINDOW_MS = 1_000L
internal const val MAX_RECORDS_PER_WRITE = 8

internal fun CyclingWorkout.healthRecords(
    estimatedNote: String? = null,
    title: String? = null,
    details: String? = null,
): List<Record> {
    val start = Instant.ofEpochMilli(startedMs)
    val end = Instant.ofEpochMilli(endedMs)
    val zone = ZoneId.systemDefault().rules
    val startOffset = zone.getOffset(start)
    val endOffset = zone.getOffset(end)
    val distance = outdoorDistance()
    return buildList {
        val pedals = pedaling.filter { it.timeMs in startedMs..endedMs }
        val notes = listOfNotNull(details, estimatedNote.takeIf { pedals.any { it.usableWatts != null } })
            .takeIf { it.isNotEmpty() }
        add(healthExerciseRecord(title, notes?.joinToString("\n")))
        pedals.forHealthSegments().flatMap { segment ->
            splitPedalSegment(segment.exportSamples(compactPedalExport, PedalSample::rpm))
        }.forEach { samples ->
            val (from, to) = samples.healthRecordBounds(end)
            add(CyclingPedalingCadenceRecord(from, zone.getOffset(from), to, zone.getOffset(to),
                samples.map { CyclingPedalingCadenceRecord.Sample(Instant.ofEpochMilli(it.timeMs), it.value) },
                metadata("cadence-${samples.first().fromMs}")))
        }
        // Split at non-power samples too; a separate interval preserves missing data.
        pedals.forHealthSegments(splitMissingPower = true).flatMap { segment ->
            splitPedalSegment(segment.exportSamples(compactPedalExport) { checkNotNull(it.usableWatts) })
        }.forEach { samples ->
            val (from, to) = samples.healthRecordBounds(end)
            add(PowerRecord(from, zone.getOffset(from), to, zone.getOffset(to),
                samples.map { PowerRecord.Sample(Instant.ofEpochMilli(it.timeMs), Power.watts(it.value)) },
                metadata("power-${samples.first().fromMs}")))
        }
        val readings = pulse.filter { it.timeMs in startedMs..endedMs }.map {
            HeartRateRecord.Sample(Instant.ofEpochMilli(it.timeMs), it.bpm.toLong())
        }
        val pulseChunks = readings.chunked(MAX_SAMPLES_PER_RECORD)
        pulseChunks.forEachIndexed { index, samples ->
            val first = samples.first().time
            val last = samples.last().time
            val from = if (index == 0) start else minOf(first, end.minusMillis(1))
            val to = if (index == pulseChunks.lastIndex) end else last
            val stream = if (index == 0) "pulse" else "pulse-${first.toEpochMilli()}"
            add(HeartRateRecord(from, zone.getOffset(from), to, zone.getOffset(to), samples, metadata(stream)))
        }
        if (distance != null) {
            add(DistanceRecord(start, startOffset, end, endOffset, Length.meters(distance), metadata("distance")))
        }
    }
}

internal fun CyclingWorkout.healthExerciseRecord(title: String?, notes: String?): ExerciseSessionRecord {
    val start = Instant.ofEpochMilli(startedMs)
    val end = Instant.ofEpochMilli(endedMs)
    val zone = ZoneId.systemDefault().rules
    val exercise = when (type) {
        CyclingWorkoutType.Outdoor -> ExerciseSessionRecord.EXERCISE_TYPE_BIKING
        CyclingWorkoutType.Indoor -> ExerciseSessionRecord.EXERCISE_TYPE_BIKING_STATIONARY
    }
    val laps = outdoorDistance()?.let { listOf(ExerciseLap(start, end, Length.meters(it))) }.orEmpty()
    return ExerciseSessionRecord(start, zone.getOffset(start), end, zone.getOffset(end),
        metadata("exercise", version = 3), exercise, title = title, notes = notes, laps = laps)
}

internal fun CyclingWorkout.outdoorDistance(): Double? =
    meters?.takeIf { type == CyclingWorkoutType.Outdoor && it.isFinite() && it > 0.0 }

private fun List<PedalSample>.forHealthSegments(splitMissingPower: Boolean = false): List<List<PedalSample>> {
    val groups = mutableListOf<MutableList<PedalSample>>()
    var group = mutableListOf<PedalSample>()
    for (sample in this) {
        val last = group.lastOrNull()
        val missing = !sample.hasValidCadence || splitMissingPower && sample.usableWatts == null
        if (missing || sample.segmentStart || last != null && sample.timeMs - last.timeMs !in 1..PEDAL_GAP_MS) {
            if (group.isNotEmpty()) groups.add(group)
            group = mutableListOf()
        }
        if (!missing) group.add(sample)
    }
    if (group.isNotEmpty()) groups.add(group)
    return groups
}

private data class ExportPedalSample(val fromMs: Long, val toMs: Long, val value: Double) {
    val timeMs get() = fromMs + (toMs - fromMs) / 2
}

private fun List<PedalSample>.exportSamples(
    average: Boolean,
    value: (PedalSample) -> Double,
): List<ExportPedalSample> {
    if (!average || size < 2) return map { ExportPedalSample(it.timeMs, it.timeMs, value(it)) }
    val result = mutableListOf<ExportPedalSample>()
    var from = first().timeMs
    val end = last().timeMs
    var to = minOf(from + EXPORT_WINDOW_MS, end)
    var weightedValue = 0.0
    for (index in 1 until size) {
        val previous = this[index - 1]
        val current = this[index]
        val initial = value(previous)
        val slope = (value(current) - initial) / (current.timeMs - previous.timeMs)
        var cursor = previous.timeMs
        while (cursor < current.timeMs) {
            val next = minOf(to, current.timeMs)
            val midpoint = ((cursor - previous.timeMs) + (next - previous.timeMs)) / 2.0
            weightedValue += (initial + slope * midpoint) * (next - cursor)
            cursor = next
            if (cursor == to) {
                result.add(ExportPedalSample(from, to, weightedValue / (to - from)))
                from = to
                to = minOf(from + EXPORT_WINDOW_MS, end)
                weightedValue = 0.0
            }
        }
    }
    return result
}

private fun <T> splitPedalSegment(segment: List<T>): List<List<T>> {
    val chunks = segment.chunked(MAX_SAMPLES_PER_RECORD)
    if (chunks.size == 1 || chunks.last().size != 1) return chunks
    val previous = chunks[chunks.lastIndex - 1]
    return chunks.dropLast(2) + listOf(previous.dropLast(1), listOf(previous.last(), chunks.last().single()))
}

private fun List<ExportPedalSample>.healthRecordBounds(workoutEnd: Instant): Pair<Instant, Instant> {
    val firstTime = Instant.ofEpochMilli(first().fromMs)
    val lastTime = Instant.ofEpochMilli(last().toMs)
    if (firstTime != lastTime) return firstTime to lastTime

    // A series record requires a positive duration even for a single measurement.
    return if (firstTime < workoutEnd) firstTime to firstTime.plusMillis(1)
    else firstTime.minusMillis(1) to firstTime
}

internal fun List<Record>.writePermissions(): Set<String> =
    map { HealthPermission.getWritePermission(it::class) }.toSet()

internal val canReadOwnHealthRecords: Boolean
    get() = Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE

internal suspend fun HealthConnectClient.missingWorkoutRecords(
    workout: CyclingWorkout,
    records: List<Record>,
    packageName: String,
): List<Record> = buildList {
    for ((type, expected) in records.groupBy { it::class }) {
        val remaining = expected.associateBy { it.metadata.clientRecordId }.toMutableMap()
        visitWorkoutRecords(workout, type, packageName) { actual ->
            val id = actual.metadata.clientRecordId
            val record = remaining[id]
            if (record != null && actual.matchesWorkoutRecord(record)) remaining.remove(id)
            remaining.isNotEmpty()
        }
        addAll(remaining.values)
    }
}

private fun Record.matchesWorkoutRecord(expected: Record): Boolean =
    metadata.clientRecordVersion >= expected.metadata.clientRecordVersion && when {
        this is DistanceRecord && expected is DistanceRecord ->
            startTime == expected.startTime && endTime == expected.endTime &&
                kotlin.math.abs(distance.inMeters - expected.distance.inMeters) < 0.001
        this is ExerciseSessionRecord && expected is ExerciseSessionRecord ->
            startTime == expected.startTime && endTime == expected.endTime && exerciseType == expected.exerciseType
        else -> true
    }

internal suspend fun HealthConnectClient.deleteWorkoutRecords(
    workout: CyclingWorkout,
    records: List<Record>,
    packageName: String,
    canReadOwnRecords: Boolean = canReadOwnHealthRecords,
) {
    val byType = records.groupBy { it::class }
    // Keep the session visible in Health Connect until its measurements have been deleted.
    val types = byType.keys.filterNot { it == ExerciseSessionRecord::class } + ExerciseSessionRecord::class
    for (type in types) {
        if (canReadOwnRecords) {
            // Write access also allows reading our own records on Android 14+. This finds
            // older segments and omits records already removed by the user or a prior retry.
            val ids = buildList {
                visitWorkoutRecords(workout, type, packageName) { record ->
                    add(record.metadata.id)
                    true
                }
            }
            for (batch in ids.chunked(MAX_RECORDS_PER_WRITE)) {
                deleteRecords(type, recordIdsList = batch, clientRecordIdsList = emptyList())
            }
        } else {
            val ids = byType.getValue(type).map { checkNotNull(it.metadata.clientRecordId) }
            for (batch in ids.chunked(MAX_RECORDS_PER_WRITE)) {
                deleteRecords(type, recordIdsList = emptyList(), clientRecordIdsList = batch)
            }
        }
    }
}

private suspend fun HealthConnectClient.visitWorkoutRecords(
    workout: CyclingWorkout,
    type: KClass<out Record>,
    packageName: String,
    visit: (Record) -> Boolean,
) {
    val origin = DataOrigin(packageName)
    val timeRange = TimeRangeFilter.between(Instant.ofEpochMilli(workout.startedMs), Instant.ofEpochMilli(workout.endedMs))
    var page: String? = null
    do {
        val result = readRecords(ReadRecordsRequest(type, timeRange, setOf(origin),
            pageSize = MAX_RECORDS_PER_WRITE, pageToken = page))
        for (record in result.records) {
            if (workout.ownsHealthRecord(record.metadata, origin) && !visit(record)) return
        }
        page = result.pageToken?.takeIf { it.isNotEmpty() }
    } while (page != null)
}

internal fun CyclingWorkout.ownsHealthRecord(metadata: Metadata, origin: DataOrigin): Boolean =
    metadata.dataOrigin == origin && metadata.clientRecordId?.startsWith(healthRecordId("")) == true

private fun CyclingWorkout.healthRecordId(stream: String) = "nwt-$id-$stream"

private fun CyclingWorkout.metadata(stream: String, version: Long = 2) =
    Metadata.activelyRecorded(
        device = Device(type = Device.TYPE_PHONE),
        clientRecordId = healthRecordId(stream),
        clientRecordVersion = version,
    )
