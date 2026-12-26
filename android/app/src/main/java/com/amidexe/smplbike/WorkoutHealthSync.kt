package com.amidexe.smplbike

import android.content.Context
import android.content.SharedPreferences
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.health.connect.client.HealthConnectClient
import androidx.health.connect.client.permission.HealthPermission
import androidx.health.connect.client.records.DistanceRecord
import androidx.health.connect.client.records.ExerciseSessionRecord
import androidx.health.connect.client.records.HeartRateRecord
import androidx.health.connect.client.records.PowerRecord
import androidx.health.connect.client.records.Record
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

internal enum class HealthSyncStatus { Idle, Syncing, PermissionRequired, Unavailable, Failed }

internal data class WorkoutDeletion(
    val workoutId: String,
    val status: HealthSyncStatus,
    val missingPermissions: Set<String> = emptySet(),
)

internal enum class WorkoutCopyStatus { Working, Present, Restored, Sent, PermissionRequired, Unavailable, Failed }

internal data class WorkoutCopy(
    val workoutId: String,
    val status: WorkoutCopyStatus,
    val missingPermissions: Set<String> = emptySet(),
)

internal class WorkoutHealthSync(
    private val context: Context,
    private val preferences: SharedPreferences,
    private val workouts: WorkoutRecorder,
    private val scope: CoroutineScope,
) {
    var enabled by mutableStateOf(preferences.getBoolean("health-auto-sync", false))
        private set
    var status by mutableStateOf(HealthSyncStatus.Idle)
        private set
    var deletion by mutableStateOf<WorkoutDeletion?>(null)
        private set
    var copy by mutableStateOf<WorkoutCopy?>(null)
        private set
    val workoutActionInProgress get() =
        deletion?.status == HealthSyncStatus.Syncing || copy?.status == WorkoutCopyStatus.Working
    private val transfer = Mutex()
    private var job: Job? = null
    private var syncAgain = false

    fun updateEnabled(value: Boolean) {
        preferences.edit().putBoolean("health-auto-sync", value).apply()
        enabled = value
        if (value) sync() else {
            syncAgain = false
            status = HealthSyncStatus.Idle
        }
    }

    fun sync() {
        if (!enabled) return
        if (job?.isActive == true) {
            syncAgain = true
            return
        }
        job = scope.launch {
            do {
                syncAgain = false
                val result = try {
                    sendPending()
                } catch (error: CancellationException) {
                    throw error
                } catch (_: SecurityException) {
                    HealthSyncStatus.PermissionRequired
                } catch (_: Exception) {
                    HealthSyncStatus.Failed
                }
                status = if (enabled) result else HealthSyncStatus.Idle
            } while (enabled && syncAgain)
        }
    }

    fun mayHaveExport(session: CyclingWorkout): Boolean =
        session.healthDeletionPending || session.exported || session.healthExportAttempted == true ||
            session.healthExportAttempted == null && preferences.contains("health-auto-sync")

    fun deleteWorkout(id: String) {
        if (workoutActionInProgress) return
        deletion = WorkoutDeletion(id, HealthSyncStatus.Syncing)
        scope.launch {
            deletion = try {
                transfer.withLock {
                    val session = workouts.history.firstOrNull { it.id == id } ?: return@withLock null
                    if (mayHaveExport(session)) {
                        deleteExport(session)?.let { return@withLock it }
                    }
                    workouts.deleteFromHistory(id)
                    null
                }
            } catch (error: CancellationException) {
                throw error
            } catch (_: Exception) {
                WorkoutDeletion(id, HealthSyncStatus.Failed)
            }
        }
    }

    fun recoverWorkoutCopy(id: String) {
        if (workoutActionInProgress) return
        copy = WorkoutCopy(id, WorkoutCopyStatus.Working)
        scope.launch {
            copy = try {
                transfer.withLock { recoverCopy(id) }
            } catch (error: CancellationException) {
                throw error
            } catch (_: Exception) {
                WorkoutCopy(id, WorkoutCopyStatus.Failed)
            }
        }
    }

    private suspend fun recoverCopy(id: String): WorkoutCopy {
        val workout = workouts.loadWorkout(id)
            ?.takeUnless { it.healthDeletionPending }
            ?: return WorkoutCopy(id, WorkoutCopyStatus.Failed)
        if (HealthConnectClient.getSdkStatus(context) != HealthConnectClient.SDK_AVAILABLE) {
            return WorkoutCopy(id, WorkoutCopyStatus.Unavailable)
        }
        val client = HealthConnectClient.getOrCreate(context)
        val expected = workout.exportHealthRecords()
        val missingPermissions = expected.writePermissions() - client.permissionController.getGrantedPermissions()
        if (missingPermissions.isNotEmpty()) return WorkoutCopy(id, WorkoutCopyStatus.PermissionRequired, missingPermissions)
        val readBack = canReadOwnHealthRecords
        val pending = if (readBack) client.missingWorkoutRecords(workout, expected, context.packageName) else expected
        if (pending.isNotEmpty()) {
            client.writeWorkoutRecords(workout, pending)
            if (readBack) check(client.missingWorkoutRecords(workout, expected, context.packageName).isEmpty())
        }
        if (!workout.exported) workouts.markExported(id)
        return WorkoutCopy(id, when {
            !readBack -> WorkoutCopyStatus.Sent
            pending.isEmpty() -> WorkoutCopyStatus.Present
            else -> WorkoutCopyStatus.Restored
        })
    }

    private suspend fun HealthConnectClient.writeWorkoutRecords(
        workout: CyclingWorkout,
        records: List<Record>,
        keepWriting: () -> Boolean = { true },
    ): Boolean {
        if (workout.healthExportAttempted != true) {
            workouts.persistHealthState(workout.copy(healthExportAttempted = true))
        }
        for (batch in records.chunked(MAX_RECORDS_PER_WRITE)) {
            if (!keepWriting()) return false
            insertRecords(batch)
        }
        return true
    }

    private suspend fun deleteExport(session: CyclingWorkout): WorkoutDeletion? {
        if (!session.healthDeletionPending) {
            workouts.persistHealthState(session.copy(healthDeletionPending = true))
        }
        if (HealthConnectClient.getSdkStatus(context) != HealthConnectClient.SDK_AVAILABLE) {
            return WorkoutDeletion(session.id, HealthSyncStatus.Unavailable)
        }
        val client = HealthConnectClient.getOrCreate(context)
        val records = checkNotNull(workouts.loadWorkout(session.id)).healthRecords()
        val required = records.writePermissions()
        val missing = required - client.permissionController.getGrantedPermissions()
        if (missing.isNotEmpty()) return WorkoutDeletion(session.id, HealthSyncStatus.PermissionRequired, missing)
        client.deleteWorkoutRecords(session, records, context.packageName)
        return null
    }

    private suspend fun sendPending(): HealthSyncStatus {
        if (HealthConnectClient.getSdkStatus(context) != HealthConnectClient.SDK_AVAILABLE) {
            return HealthSyncStatus.Unavailable
        }
        val client = HealthConnectClient.getOrCreate(context)
        val granted = client.permissionController.getGrantedPermissions()
        var failed = false
        for (id in workouts.history.asReversed().map { it.id }) {
            if (!enabled) break
            try {
                transfer.withLock {
                    val session = workouts.history.firstOrNull { it.id == id } ?: return@withLock
                    if (!enabled || session.exported || session.healthDeletionPending || deletion?.workoutId == id) return@withLock
                    val workout = workouts.loadWorkout(id) ?: return@withLock
                    val records = workout.exportHealthRecords()
                    if (!granted.containsAll(records.writePermissions())) return@withLock
                    status = HealthSyncStatus.Syncing
                    if (!client.writeWorkoutRecords(workout, records) { enabled && deletion?.workoutId != id }) return@withLock
                    if (canReadOwnHealthRecords) {
                        val essentials = records.filter { it is ExerciseSessionRecord || it is DistanceRecord }
                        check(client.missingWorkoutRecords(workout, essentials, context.packageName).isEmpty())
                    }
                    workouts.markExported(id)
                }
            } catch (error: CancellationException) {
                throw error
            } catch (error: SecurityException) {
                throw error
            } catch (_: Exception) {
                failed = true
            }
        }
        return when {
            failed -> HealthSyncStatus.Failed
            !granted.containsAll(workoutHealthPermissions) -> HealthSyncStatus.PermissionRequired
            else -> HealthSyncStatus.Idle
        }
    }
}

internal val workoutHealthPermissions = setOf(
    HealthPermission.getWritePermission(ExerciseSessionRecord::class),
    HealthPermission.getWritePermission(DistanceRecord::class),
    HealthPermission.getWritePermission(HeartRateRecord::class),
    HealthPermission.getWritePermission(PowerRecord::class),
)
