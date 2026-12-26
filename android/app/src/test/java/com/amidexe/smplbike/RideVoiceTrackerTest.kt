package com.amidexe.smplbike

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class RideVoiceTrackerTest {
    private val tracker = RideVoiceTracker()
    private val thresholds = GaugeThresholds(85, 120)
    private val settings = RideVoiceSettings(enabled = true, distanceKm = 2, speedKmh = 20)

    private fun observe(meters: Double?, speed: Double?, temperature: Double?, id: String = "ride",
        voice: RideVoiceSettings = settings) = tracker.observe(id, voice, meters, speed, temperature, thresholds)

    @Test fun distanceUsesCompletedIntervalsAndSkipsRecoveredMilestones() {
        assertNull(observe(2_100.0, null, null))
        assertNull(observe(3_999.0, null, null))
        assertEquals(RideVoiceCue.Distance2, observe(4_000.0, null, null))
        assertNull(observe(4_000.0, null, null))
        assertNull(observe(3_990.0, null, null))
        assertNull(observe(4_100.0, null, null))
        assertNull(observe(9_000.0, null, null, id = "restored"))
    }

    @Test fun speedRearmsOnlyAfterDroppingBelowTheHysteresisBand() {
        assertNull(observe(0.0, 19.9, null))
        assertEquals(RideVoiceCue.Speed20, observe(0.0, 20.0, null))
        assertNull(observe(0.0, 19.9, null))
        assertNull(observe(0.0, Double.NaN, null))
        assertNull(observe(0.0, 20.1, null))
        assertNull(observe(0.0, 17.9, null))
        assertEquals(RideVoiceCue.Speed20, observe(0.0, 20.0, null))
    }

    @Test fun thermalAlertWinsAndDoesNotRepeatUntilEscalationOrRecovery() {
        assertNull(observe(1_999.0, 19.0, 84.0))
        assertEquals(RideVoiceCue.MotorHeating, observe(2_000.0, 20.0, 85.0))
        assertNull(observe(2_100.0, 21.0, 84.5))
        assertNull(observe(2_100.0, 21.0, 85.5))
        assertEquals(RideVoiceCue.MotorOverheating, observe(2_100.0, 21.0, 120.0))
        assertNull(observe(2_100.0, 21.0, 119.0))
        assertNull(observe(2_100.0, 21.0, 110.0))
        assertNull(observe(2_100.0, 21.0, 82.0))
        assertEquals(RideVoiceCue.MotorHeating, observe(2_100.0, 21.0, 85.0))
    }

    @Test fun muteAndIntervalChangesDoNotPlayACatchUpCue() {
        assertNull(observe(0.0, 0.0, 20.0))
        assertNull(observe(2_100.0, 0.0, 20.0, voice = settings.copy(enabled = false)))
        assertNull(observe(2_100.0, 0.0, 20.0))
        assertNull(observe(2_100.0, 0.0, 20.0, voice = settings.copy(distanceKm = 1)))
        assertEquals(RideVoiceCue.Distance1, observe(3_000.0, 0.0, 20.0, voice = settings.copy(distanceKm = 1)))
    }
}
