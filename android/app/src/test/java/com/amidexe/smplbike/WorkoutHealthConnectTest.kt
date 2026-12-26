package com.amidexe.smplbike

import androidx.health.connect.client.HealthConnectClient
import androidx.health.connect.client.records.CyclingPedalingCadenceRecord
import androidx.health.connect.client.records.DistanceRecord
import androidx.health.connect.client.records.PowerRecord
import androidx.health.connect.client.records.ExerciseSessionRecord
import androidx.health.connect.client.records.HeartRateRecord
import androidx.health.connect.client.records.Record
import androidx.health.connect.client.records.metadata.DataOrigin
import androidx.health.connect.client.records.metadata.Metadata
import androidx.health.connect.client.request.ReadRecordsRequest
import androidx.health.connect.client.response.ReadRecordsResponse
import androidx.health.connect.client.units.Length
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.lang.reflect.Proxy
import java.time.Instant
import kotlin.reflect.KClass

class WorkoutHealthConnectTest {
    private val ride = CyclingWorkout(
        id = "test-session",
        type = CyclingWorkoutType.Outdoor,
        startedMs = 1_700_000_000_000,
        endedMs = 1_700_000_060_000,
        meters = 350.0,
        pulse = listOf(WorkoutPulse(1_700_000_010_000, 130)),
    )

    @Test fun outdoorExportContainsOnlyMeasuredStreamsAndUsesStableIds() {
        val records = ride.healthRecords(title = "Bike ride · 0.35 km")
        assertEquals(3, records.size)
        val exercise = records.filterIsInstance<ExerciseSessionRecord>().single()
        assertEquals(ExerciseSessionRecord.EXERCISE_TYPE_BIKING, exercise.exerciseType)
        assertEquals("Bike ride · 0.35 km", exercise.title)
        assertEquals(350.0, checkNotNull(exercise.laps.single().length).inMeters, 0.0)
        assertEquals(3L, exercise.metadata.clientRecordVersion)
        assertEquals(350.0, records.filterIsInstance<DistanceRecord>().single().distance.inMeters, 0.0)
        assertEquals(130L, records.filterIsInstance<HeartRateRecord>().single().samples.single().beatsPerMinute)
        val ids = records.map { it.metadata.clientRecordId }
        assertEquals(ids, ride.healthRecords().map { it.metadata.clientRecordId })
        assertEquals(records.size, ids.toSet().size)
    }

    @Test fun outdoorRideWithoutPulseExportsDistanceWithoutHeartRatePermission() {
        val records = ride.copy(pulse = emptyList()).healthRecords()
        assertEquals(2, records.size)
        assertEquals(350.0, records.filterIsInstance<DistanceRecord>().single().distance.inMeters, 0.0)
        assertEquals(setOf("android.permission.health.WRITE_EXERCISE", "android.permission.health.WRITE_DISTANCE"),
            records.writePermissions())
    }

    @Test fun deletionMatchesOnlyRecordsFromTheSelectedWorkoutAndApp() {
        val ownOrigin = ride.healthRecords().first().metadata.dataOrigin
        val originalExport = ride.copy(pedaling = listOf(
            PedalSample(ride.startedMs + 100, 55.0, 100.0),
        )).healthRecords()
        assertTrue(originalExport.all { ride.ownsHealthRecord(it.metadata, ownOrigin) })
        assertFalse(ride.ownsHealthRecord(originalExport.first().metadata, DataOrigin("another.app")))
        val overlappingRide = ride.copy(id = "test-session2").healthRecords()
        assertTrue(overlappingRide.none { ride.ownsHealthRecord(it.metadata, ownOrigin) })
    }

    @Test fun copyVerificationRequiresTheSelectedAppsDistanceAndEveryExpectedStream() = runBlocking {
        val own = DataOrigin("com.amidexe.smplbike")
        val records = ride.healthRecords()
        val exercise = records.filterIsInstance<ExerciseSessionRecord>().single()
        val distance = records.filterIsInstance<DistanceRecord>().single()
        val pulse = records.filterIsInstance<HeartRateRecord>().single()
        fun storedDistance(meters: Double, origin: DataOrigin) = DistanceRecord(
            distance.startTime, distance.startZoneOffset, distance.endTime, distance.endZoneOffset, Length.meters(meters),
            storedMetadata("distance", distance, origin),
        )
        val session = ExerciseSessionRecord(
            exercise.startTime, exercise.startZoneOffset, exercise.endTime, exercise.endZoneOffset,
            storedMetadata("exercise", exercise, own), exercise.exerciseType,
        )
        var stored: List<Record> = listOf(session, storedDistance(350.0, DataOrigin("another.app")), storedDistance(1.0, own))
        val client = Proxy.newProxyInstance(javaClass.classLoader, arrayOf(HealthConnectClient::class.java)) { _, method, args ->
            check(method.name == "readRecords")
            val request = args[0] as ReadRecordsRequest<*>
            assertEquals(setOf(own), request.dataOriginFilter)
            ReadRecordsResponse(stored.filter { it::class == request.recordType }, null)
        } as HealthConnectClient

        assertEquals(listOf(pulse, distance), client.missingWorkoutRecords(ride, records, own.packageName))
        stored = listOf(session, storedDistance(350.0, own),
            HeartRateRecord(pulse.startTime, pulse.startZoneOffset, pulse.endTime, pulse.endZoneOffset,
                pulse.samples, storedMetadata("pulse", pulse, own)))
        assertTrue(client.missingWorkoutRecords(ride, records, own.packageName).isEmpty())
    }

    @Test fun retryDeletesRemainingRecordsWithoutDeletingAnOverlappingRide() {
        val selected = ride.copy(pedaling = listOf(PedalSample(ride.startedMs + 100, 60.0, 130.0)))
        val records = selected.healthRecords()
        val own = DataOrigin("com.amidexe.smplbike")
        val matching = records.mapIndexed { index, record ->
            record::class to storedHealthRecord("selected-$index", checkNotNull(record.metadata.clientRecordId), own)
        }
        val other = storedHealthRecord("overlapping", "nwt-another-ride-exercise", own)
        val oldPower = storedHealthRecord("old-power-chunk", "nwt-${ride.id}-power-1700000000101", own)
        val remote = (matching + listOf(ExerciseSessionRecord::class to other, PowerRecord::class to oldPower)).toMutableList()
        var failDistance = true
        val client = Proxy.newProxyInstance(javaClass.classLoader, arrayOf(HealthConnectClient::class.java)) { _, method, args ->
            when (method.name) {
                "readRecords" -> {
                    val request = args[0] as ReadRecordsRequest<*>
                    assertEquals(setOf(own), request.dataOriginFilter)
                    val matchingType = remote.filter { it.first == request.recordType }
                    val offset = request.pageToken?.toInt() ?: 0
                    ReadRecordsResponse(matchingType.drop(offset).take(1).map { it.second },
                        (offset + 1).toString().takeIf { offset + 1 < matchingType.size })
                }
                "deleteRecords" -> {
                    val recordType = args[0] as KClass<*>
                    val ids = args[1] as List<*>
                    assertTrue((args[2] as List<*>).isEmpty())
                    if (recordType == DistanceRecord::class && failDistance) throw IllegalStateException("Health Connect busy")
                    assertTrue(ids.all { id -> remote.any { it.first == recordType && it.second.metadata.id == id } })
                    remote.removeAll { it.first == recordType && it.second.metadata.id in ids }
                    Unit
                }
                else -> error("Unexpected call: ${method.name}")
            }
        } as HealthConnectClient

        assertThrows(IllegalStateException::class.java) {
            runBlocking { client.deleteWorkoutRecords(selected, records, own.packageName, canReadOwnRecords = true) }
        }
        assertEquals(setOf(DistanceRecord::class, ExerciseSessionRecord::class), remote.map { it.first }.toSet())
        failDistance = false
        runBlocking {
            client.deleteWorkoutRecords(selected, records, own.packageName, canReadOwnRecords = true)
            client.deleteWorkoutRecords(selected, records, own.packageName, canReadOwnRecords = true)
        }
        assertEquals(listOf("overlapping"), remote.map { it.second.metadata.id })
    }

    private fun storedHealthRecord(id: String, clientId: String, origin: DataOrigin): Record = object : Record {
        override val metadata = Metadata::class.java.constructors.single { it.parameterCount == 7 }
            .newInstance(Metadata.RECORDING_METHOD_ACTIVELY_RECORDED, id, origin, Instant.EPOCH, clientId, 1L, null) as Metadata
    }

    private fun storedMetadata(id: String, record: Record, origin: DataOrigin): Metadata =
        Metadata::class.java.constructors.single { it.parameterCount == 7 }.newInstance(
            Metadata.RECORDING_METHOD_ACTIVELY_RECORDED, id, origin, Instant.EPOCH,
            record.metadata.clientRecordId, record.metadata.clientRecordVersion, record.metadata.device,
        ) as Metadata

    @Test fun separatePedalingStreamsEncodeAReconnectAsAGap() {
        val start = ride.startedMs
        val sessions = ride.copy(pedaling = listOf(
            PedalSample(start + 100, 57.0, 120.0),
            PedalSample(start + 600, 58.0, 130.0),
            PedalSample(start + 1100, 60.0, null, segmentStart = true),
            PedalSample(start + 1600, 60.0, null),
        )).healthRecords("Estimated")
        val cadence = sessions.filterIsInstance<CyclingPedalingCadenceRecord>()
        val power = sessions.filterIsInstance<PowerRecord>()
        assertEquals(2, cadence.size)
        assertEquals(1, power.size)
        assertEquals(130.0, power.single().samples.last().power.inWatts, 0.0)
        assertEquals("Estimated", sessions.filterIsInstance<ExerciseSessionRecord>().single().notes)
    }

    @Test fun longRideExportsEverySampleInBoundedRecordsWithoutChangingIdsOnRetry() {
        val start = ride.startedMs
        val longRide = ride.copy(
            endedMs = start + 1_201_000,
            pedaling = List(2401) { i -> PedalSample(start + i * 500L, 60.0, 145.0) },
            pulse = List(1201) { i -> WorkoutPulse(start + i * 1000L, 120) },
        )
        val records = longRide.healthRecords()
        val cadence = records.filterIsInstance<CyclingPedalingCadenceRecord>()
        val power = records.filterIsInstance<PowerRecord>()
        val pulse = records.filterIsInstance<HeartRateRecord>()
        assertEquals(2401, cadence.sumOf { it.samples.size })
        assertEquals(2401, power.sumOf { it.samples.size })
        assertEquals(1201, pulse.sumOf { it.samples.size })
        assertTrue(cadence.all { it.samples.size in 2..600 })
        assertTrue(power.all { it.samples.size in 2..600 })
        assertTrue(pulse.all { it.samples.size in 1..600 })
        assertTrue(records.size > MAX_RECORDS_PER_WRITE)
        val ids = records.map { it.metadata.clientRecordId }
        assertEquals(ids, longRide.healthRecords().map { it.metadata.clientRecordId })
        assertEquals(ids.size, ids.toSet().size)
    }

    @Test fun invalidPowerCannotInflateAnyWorkoutStatisticOrReachHealthConnect() {
        val start = ride.startedMs
        val pedals = List(12) { index ->
            val rpm = if (index == 4) 251.0 else 60.0
            val watts = when (index) {
                4 -> 830.0
                6 -> Double.NaN
                else -> 90.0
            }
            PedalSample(start + index * 1_000L, rpm, watts)
        }
        val work = pedals.riderWork()
        assertEquals(7_000L, work.measuredMs)
        assertEquals(630.0, work.joules, 0.001)
        assertEquals(90.0, work.averageWatts!!, 0.001)
        assertEquals(listOf(start + 3_000, start + 10_000, start + 11_000), pedals.riderPowerWindows().map { it.timeMs })
        val exported = ride.copy(pedaling = pedals).healthRecords()
        val power = exported.filterIsInstance<PowerRecord>()
        assertEquals(3, power.size)
        assertTrue(power.flatMap { it.samples }.all { it.power.inWatts == 90.0 })
        val cadence = exported.filterIsInstance<CyclingPedalingCadenceRecord>()
        assertEquals(11, cadence.sumOf { it.samples.size })
        assertEquals(350.0, exported.filterIsInstance<DistanceRecord>().single().distance.inMeters, 0.0)
    }

    @Test fun exportsIsolatedSamplesAtWorkoutBoundariesWithoutFillingTheGap() {
        val records = ride.copy(pedaling = listOf(
            PedalSample(ride.startedMs, 0.0, 0.0),
            PedalSample(ride.endedMs, 60.0, 140.0, segmentStart = true),
        )).healthRecords("Estimated")

        val cadence = records.filterIsInstance<CyclingPedalingCadenceRecord>()
        val power = records.filterIsInstance<PowerRecord>()
        assertEquals(listOf(0.0, 60.0), cadence.map { it.samples.single().revolutionsPerMinute })
        assertEquals(listOf(0.0, 140.0), power.map { it.samples.single().power.inWatts })
        assertEquals(setOf("android.permission.health.WRITE_EXERCISE"), cadence.writePermissions())
        assertEquals(ride.startedMs, cadence.first().startTime.toEpochMilli())
        assertEquals(ride.startedMs + 1, cadence.first().endTime.toEpochMilli())
        assertEquals(ride.endedMs - 1, power.last().startTime.toEpochMilli())
        assertEquals(ride.endedMs, power.last().endTime.toEpochMilli())
    }

    @Test fun averagesNewPedalExportsByTimeAndPreservesTheGap() {
        val start = ride.startedMs
        val workout = ride.copy(compactPedalExport = true, pedaling = listOf(
            PedalSample(start, 60.0, 0.0),
            PedalSample(start + 250, 60.0, 200.0),
            PedalSample(start + 500, 60.0, 0.0),
            PedalSample(start + 1000, 60.0, 0.0),
            PedalSample(start + 1300, 60.0, 150.0),
            PedalSample(start + 4000, 80.0, 100.0, segmentStart = true),
            PedalSample(start + 5000, 80.0, 100.0),
        ))
        val records = workout.healthRecords()
        val power = records.filterIsInstance<PowerRecord>()
        val first = power.first().samples
        assertEquals(2, power.size)
        assertEquals(listOf(start + 500, start + 1150), first.map { it.time.toEpochMilli() })
        assertEquals(50.0, first.first().power.inWatts, 0.001)
        assertEquals(75.0, first.last().power.inWatts, 0.001)
        assertEquals(start + 1300, power.first().endTime.toEpochMilli())
        assertEquals(start + 4000, power.last().startTime.toEpochMilli())
        assertEquals(100.0, power.last().samples.single().power.inWatts, 0.0)
        assertEquals(listOf(60.0, 60.0, 80.0), records.filterIsInstance<CyclingPedalingCadenceRecord>()
            .flatMap { it.samples }.map { it.revolutionsPerMinute })
        assertEquals(records.map { it.metadata.clientRecordId }, workout.healthRecords().map { it.metadata.clientRecordId })
    }

    @Test fun stationaryExportDoesNotUseWheelDistanceOrInventHeartRate() {
        val records = ride.copy(type = CyclingWorkoutType.Indoor, pulse = emptyList()).healthRecords()
        assertEquals(1, records.size)
        assertTrue(records.single() is ExerciseSessionRecord)
        assertEquals(ExerciseSessionRecord.EXERCISE_TYPE_BIKING_STATIONARY,
            (records.single() as ExerciseSessionRecord).exerciseType)
    }
}
