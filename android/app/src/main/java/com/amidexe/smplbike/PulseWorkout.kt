package com.amidexe.smplbike

internal enum class PulseWorkoutStage(val durationMs: Long, val titleRes: Int) {
    Warmup(120_000, R.string.workout_warmup),
    Steady(480_000, R.string.workout_steady),
    Cooldown(120_000, R.string.workout_cooldown),
}

internal data class PulseWorkoutStep(val stage: PulseWorkoutStage, val remainingMs: Long)

internal fun pulseWorkoutStep(elapsedMs: Long): PulseWorkoutStep? {
    var elapsed = elapsedMs.coerceAtLeast(0)
    for (stage in PulseWorkoutStage.entries) {
        if (elapsed < stage.durationMs) return PulseWorkoutStep(stage, stage.durationMs - elapsed)
        elapsed -= stage.durationMs
    }
    return null
}

internal fun List<WorkoutPulse>.pulseZoneTime(range: HeartRateRange): Map<HeartRateZone, Long> = buildMap {
    for (index in 1..lastIndex) {
        val previous = this@pulseZoneTime[index - 1]
        val current = this@pulseZoneTime[index]
        val elapsed = current.timeMs - previous.timeMs
        if (!current.segmentStart && elapsed in 1..HEART_RATE_FRESHNESS_MS) {
            val zone = range.zone(previous.bpm)
            put(zone, (get(zone) ?: 0L) + elapsed)
        }
    }
}
