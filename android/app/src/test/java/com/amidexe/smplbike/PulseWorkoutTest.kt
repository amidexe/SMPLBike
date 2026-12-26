package com.amidexe.smplbike

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PulseWorkoutTest {
    @Test fun changesStagesOnActiveTimeBoundaries() {
        assertEquals(PulseWorkoutStep(PulseWorkoutStage.Warmup, 120_000), pulseWorkoutStep(0))
        assertEquals(PulseWorkoutStep(PulseWorkoutStage.Steady, 480_000), pulseWorkoutStep(120_000))
        assertEquals(PulseWorkoutStep(PulseWorkoutStage.Cooldown, 120_000), pulseWorkoutStep(600_000))
        assertNull(pulseWorkoutStep(720_000))
    }

    @Test fun excludesShortPausesAndLongDropoutsFromZoneTotals() {
        val pulses = listOf(
            WorkoutPulse(0, 105), WorkoutPulse(1500, 132),
            WorkoutPulse(3400, 135, segmentStart = true), WorkoutPulse(5400, 160),
            WorkoutPulse(12_000, 161), WorkoutPulse(13_000, 160),
        )
        assertEquals(mapOf(HeartRateZone.Below to 1500L, HeartRateZone.InRange to 2000L, HeartRateZone.Warning to 1000L),
            pulses.pulseZoneTime(HeartRateRange(120, 140, 155)))
    }
}
