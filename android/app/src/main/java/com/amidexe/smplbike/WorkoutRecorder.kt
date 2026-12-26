package com.amidexe.smplbike

import android.os.SystemClock
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.UUID

internal enum class CyclingWorkoutType { Outdoor, Indoor }

private const val BIKE_RECONNECT_MS = 60_000L
private const val BIKE_RESUME_WINDOW_MS = 45 * 60_000L

internal data class WorkoutPulse(val timeMs: Long, val bpm: Int, val segmentStart: Boolean = false)

internal data class CyclingWorkout(
    val id: String,
    val type: CyclingWorkoutType,
    val startedMs: Long,
    val endedMs: Long,
    val meters: Double? = null,
    val movingMs: Long = 0,
    val pulse: List<WorkoutPulse> = emptyList(),
    val exported: Boolean = false,
    val pedaling: List<PedalSample> = emptyList(),
    val pausedSinceMs: Long? = null,
    val pausedMs: Long = 0,
    val pulseTarget: HeartRateRange? = null,
    val compactPedalExport: Boolean = false,
    val bikeAddress: String? = null,
    val lastBikeFrameMs: Long? = null,
    val autoResumeUntilMs: Long? = null,
    val healthExportAttempted: Boolean? = null,
    val healthDeletionPending: Boolean = false,
) {
    val durationMs get() = (endedMs - startedMs - pausedMs).coerceAtLeast(0L)
    val averagePulse get() = pulse.takeIf { it.isNotEmpty() }?.let { it.sumOf(WorkoutPulse::bpm).toDouble() / it.size }
    val maximumPulse get() = pulse.maxOfOrNull { it.bpm }?.toDouble()
}

internal class WorkoutRecorder(
    private val store: WorkoutDatabase? = null,
    private val elapsedNow: () -> Long = SystemClock::elapsedRealtime,
    private val wallNow: () -> Long = System::currentTimeMillis,
    private val onDeleted: (String) -> Unit = {},
) {
    var active by mutableStateOf(store?.loadActive())
        private set
    var history by mutableStateOf(store?.loadHistory().orEmpty())
        private set
    private val stats = RideStats { it.odometerMeters?.toDouble() }
    private val pulseSamples = active?.pulse.orEmpty().toMutableList()
    private val pedalSamples = active?.pedaling.orEmpty().toMutableList()
    private var anchorElapsedMs = elapsedNow()
    private var anchorEpochMs = maxOf(active?.endedMs ?: 0, wallNow())
    private var lastBikeFrameMs = active?.lastBikeFrameMs ?: active?.endedMs
    private var recoveredMeters = active?.meters
    val distanceMeters get() = stats.summary.meters?.plus(recoveredMeters ?: 0.0) ?: recoveredMeters
    private var pedalingBreak = true
    private var pulseBreak = true
    private var recoveredMovingMs = active?.movingMs ?: 0L

    fun start(pulseTarget: HeartRateRange? = null, bikeAddress: String? = null) {
        if (active != null) return
        stats.reset()
        pulseSamples.clear()
        pedalSamples.clear()
        recoveredMeters = null
        recoveredMovingMs = 0
        pedalingBreak = true
        pulseBreak = true
        anchorElapsedMs = elapsedNow()
        anchorEpochMs = wallNow()
        lastBikeFrameMs = anchorEpochMs
        active = CyclingWorkout(UUID.randomUUID().toString(), CyclingWorkoutType.Outdoor, anchorEpochMs, anchorEpochMs,
            pulseTarget = pulseTarget, compactPedalExport = true, bikeAddress = bikeAddress)
        checkpoint()
    }

    fun observe(sample: Telemetry, elapsedMs: Long, bikeAddress: String? = null) {
        val session = active?.takeIf { it.type == CyclingWorkoutType.Outdoor && it.pausedSinceMs == null } ?: return
        stats.observe(sample, elapsedMs)
        lastBikeFrameMs = epochAt(elapsedMs)
        if (session.bikeAddress == null && bikeAddress != null) active = session.copy(bikeAddress = bikeAddress)
    }

    fun breakSegment() {
        stats.breakSegment()
        breakPedaling()
    }

    fun breakPedaling() {
        pedalingBreak = true
    }

    fun breakPulse() {
        pulseBreak = true
    }

    fun observePulse(bpm: Int, elapsedMs: Long) {
        val session = active?.takeIf { it.pausedSinceMs == null } ?: return
        val time = anchorEpochMs + (elapsedMs - anchorElapsedMs)
        if (bpm !in 1..300 || time < session.startedMs ||
            pulseSamples.lastOrNull()?.let { time - it.timeMs < 1000 } == true
        ) return
        pulseSamples.add(WorkoutPulse(time, bpm, pulseBreak))
        pulseBreak = false
    }

    fun observePedaling(sample: PedalSample): PedalSample? {
        val session = active?.takeIf { it.pausedSinceMs == null } ?: return null
        val time = anchorEpochMs + (sample.timeMs - anchorElapsedMs)
        if (time < session.startedMs ||
            pedalSamples.lastOrNull()?.let { time <= it.timeMs } == true
        ) return null
        val accepted = sample.copy(timeMs = time, watts = sample.usableWatts, segmentStart = pedalingBreak)
        pedalSamples.add(accepted)
        pedalingBreak = false
        return accepted
    }

    fun pause() {
        val session = snapshot()?.takeIf { it.pausedSinceMs == null } ?: return
        pauseAt(session, session.endedMs, autoResumeUntilMs = null)
    }

    fun pauseIfBikeMissing(beforePause: () -> Unit = {}): Boolean {
        val running = active?.takeIf { it.pausedSinceMs == null } ?: return false
        val lastFrame = lastBikeFrameMs ?: running.startedMs
        if (epochAt(elapsedNow()) - lastFrame < BIKE_RECONNECT_MS) return false
        beforePause()
        val session = snapshot() ?: return false
        pulseSamples.removeAll { it.timeMs > lastFrame }
        pedalSamples.removeAll { it.timeMs > lastFrame }
        pauseAt(session, lastFrame, autoResumeUntilMs = lastFrame + BIKE_RESUME_WINDOW_MS)
        return true
    }

    fun autoResumeRemainingMs(): Long? = active?.autoResumeUntilMs?.minus(epochAt(elapsedNow()))

    fun canAutoResume(bikeAddress: String): Boolean =
        active?.bikeAddress.equals(bikeAddress, ignoreCase = true) && autoResumeRemainingMs()?.let { it > 0 } == true

    private fun pauseAt(session: CyclingWorkout, atMs: Long, autoResumeUntilMs: Long?) {
        breakSegment()
        breakPulse()
        active = session.copy(endedMs = atMs, pausedSinceMs = atMs, autoResumeUntilMs = autoResumeUntilMs)
        checkpoint()
    }

    fun resume() {
        val session = active ?: return
        val pausedSince = session.pausedSinceMs ?: return
        val now = epochAt(elapsedNow())
        lastBikeFrameMs = now
        active = session.copy(endedMs = now, pausedSinceMs = null,
            pausedMs = session.pausedMs + (now - pausedSince).coerceAtLeast(0L), autoResumeUntilMs = null)
        checkpoint()
    }

    fun snapshot(): CyclingWorkout? {
        val session = active ?: return null
        val end = session.pausedSinceMs ?: epochAt(elapsedNow())
        return session.copy(endedMs = end, meters = distanceMeters, movingMs = recoveredMovingMs + stats.summary.movingMs,
            pulse = pulseSamples, pedaling = pedalSamples, lastBikeFrameMs = lastBikeFrameMs)
    }

    fun epochAt(elapsedMs: Long) = anchorEpochMs + (elapsedMs - anchorElapsedMs).coerceAtLeast(0L)

    fun checkpoint(): CyclingWorkout? {
        val store = store ?: return null
        val session = snapshot() ?: return null
        store.saveRecording(session, active = true)
        return session
    }

    fun finish() {
        val session = snapshot() ?: return
        if (session.durationMs > 0) {
            val finished = session.copy(pausedSinceMs = null, bikeAddress = null, lastBikeFrameMs = null,
                autoResumeUntilMs = null, healthExportAttempted = false)
            store?.saveRecording(finished, active = false)
            val item = if (store != null) finished.copy(pulse = emptyList(), pedaling = emptyList())
                else finished.copy(pulse = pulseSamples.toList(), pedaling = pedalSamples.toList())
            history = listOf(item) + history
        } else {
            store?.delete(session.id)
            onDeleted(session.id)
        }
        active = null
    }

    fun cancel() {
        val session = active ?: return
        store?.delete(session.id)
        active = null
        onDeleted(session.id)
    }

    fun deleteFromHistory(id: String) {
        store?.delete(id)
        history = history.filterNot { it.id == id }
        onDeleted(id)
    }

    suspend fun loadWorkout(id: String): CyclingWorkout? {
        val header = history.firstOrNull { it.id == id } ?: return null
        return if (store == null) header else withContext(Dispatchers.IO) { store.loadWorkout(id) }
    }

    fun reloadHistory() {
        store?.let { history = it.loadHistory() }
    }

    suspend fun markExported(id: String) {
        val session = history.firstOrNull { it.id == id } ?: return
        val exported = session.copy(exported = true)
        store?.let { withContext(Dispatchers.IO) { it.updateHeader(exported) } }
        history = history.map { if (it.id == id) exported else it }
    }

    suspend fun persistHealthState(session: CyclingWorkout) {
        val header = history.firstOrNull { it.id == session.id }?.copy(
            healthDeletionPending = session.healthDeletionPending, healthExportAttempted = session.healthExportAttempted,
        ) ?: return
        store?.let { withContext(Dispatchers.IO) { it.updateHeader(header) } }
        history = history.map { if (it.id == session.id) header else it }
    }
}
