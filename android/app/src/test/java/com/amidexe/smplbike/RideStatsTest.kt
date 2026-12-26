package com.amidexe.smplbike

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RideStatsTest {
    @Test fun reordersCardsWithinTheirOwnDashboard() {
        val original = RideDashboardCard.entries.toList()
        val moved = moveRideCard(original, RideDashboardCard.Power, -1)
        assertEquals(listOf(RideDashboardCard.Motor, RideDashboardCard.Power, RideDashboardCard.Controller),
            moved.filter { it.tab == RideDashboardTab.Motor })
        assertEquals(original.filter { it.tab == RideDashboardTab.Ride },
            moved.filter { it.tab == RideDashboardTab.Ride })
        assertEquals(moved, moveRideCard(moved, RideDashboardCard.Motor, -1))
    }
    @Test fun countsMovementEnergyAndChargingSeparately() {
        val stats = RideStats()
        stats.observe(sample(speed = 18.0, distance = 10.0, consumed = 3.0), 1000)
        stats.observe(sample(speed = 0.0, distance = 15.0, consumed = 3.1), 2000)
        stats.observe(sample(speed = -36.0, distance = 15.0, consumed = 3.1, charge = .05), 3000)
        assertEquals(2000, stats.summary.recordedMs)
        assertFalse(stats.summary.hasGaps)
        assertEquals(1000, stats.summary.movingMs)
        assertEquals(18.0, stats.summary.averageSpeed!!, .00001)
        assertEquals(36.0, stats.summary.maxSpeed!!, .00001)
        assertEquals(5.0, stats.summary.meters!!, .00001)
        assertEquals(.1, stats.summary.consumedWh!!, .00001)
        assertEquals(.05, stats.summary.regeneratedWh!!, .00001)
    }

    @Test fun excludesGapsAndRebootFromRideDistanceAndEnergy() {
        val stats = RideStats()
        stats.observe(sample(distance = 100.0, consumed = 10.0, uptime = 5000), 1000)
        stats.observe(sample(distance = 500.0, consumed = 40.0, uptime = 7000), 6000)
        stats.observe(sample(distance = 20.0, consumed = 2.0, uptime = 100), 7000)
        stats.observe(sample(distance = 22.0, consumed = 2.1, uptime = 1100), 8000)
        stats.breakSegment()
        stats.observe(sample(distance = 122.0, consumed = 9.0, uptime = 1200), 9000)
        assertEquals(1000, stats.summary.recordedMs)
        assertEquals(2.0, stats.summary.meters!!, .00001)
        assertTrue(stats.summary.hasGaps)
        assertEquals(.1, stats.summary.consumedWh!!, .00001)
        stats.reset()
        assertNull(stats.summary.maxSpeed)
        assertNull(stats.summary.meters)
    }

    @Test fun workoutDistanceUsesOdometerAndExcludesGapsAndCounterResets() {
        val stats = RideStats { it.odometerMeters?.toDouble() }
        val sample = sample(distance = 100.0, consumed = 0.0)
        stats.observe(sample.copy(odometerMeters = 10_000), 1_000)
        stats.observe(sample.copy(odometerMeters = 10_006, sessionMeters = 102.5), 2_000)
        stats.breakSegment()
        stats.observe(sample.copy(odometerMeters = 10_200, sessionMeters = 0.0), 3_000)
        stats.observe(sample.copy(odometerMeters = 10_210, sessionMeters = 8.0), 4_000)
        stats.observe(sample.copy(odometerMeters = 10, sessionMeters = 9.0), 5_000)
        stats.observe(sample.copy(odometerMeters = 14, sessionMeters = 10.0), 6_000)
        assertEquals(20.0, checkNotNull(stats.summary.meters), 0.0)
    }

    @Test fun acceptsEmptyProfileAndRejectsPedalCurrentAboveMotorLimit() {
        assertTrue(RideProfile(null, null, null).isValid())
        assertTrue(RideProfile(50.0, 45.0, 900).isValid())
        assertFalse(RideProfile(50.0, 51.0, 900).isValid())
        assertFalse(RideProfile(50.0, 45.0, -1).isValid())
    }

    @Test fun keepsSeparateTripTemperaturePeaksAfterTheyLeaveTheGraph() {
        val stats = RideStats()
        val initial = sample(distance = 0.0, consumed = 0.0)
        val readings = listOf(
            0L to initial.copy(motorC = 79.0),
            2_000L to initial.copy(controllerC = 72.0),
            301_000L to initial.copy(motorC = 46.0, controllerC = 39.0),
        )
        val history = readings.fold(emptyList<DriveSample>()) { previous, (time, sample) ->
            stats.observe(sample, time)
            previous.withDriveSample(sample, time)
        }
        assertEquals(listOf(2_000L, 301_000L), history.map { it.timeMs })
        assertEquals(79.0, stats.summary.peakMotorC!!, .001)
        assertEquals(72.0, stats.summary.peakControllerC!!, .001)
        stats.reset()
        assertNull(stats.summary.peakMotorC)
        assertNull(stats.summary.peakControllerC)
    }

    @Test fun validatesTuningAndBatteryCutoffOrdering() {
        val profile = RideProfile(50.0, 45.0, 900, mapOf(
            RideTuning.ThrottleStart to 0.52, RideTuning.ThrottleEnd to 2.8, RideTuning.ThrottleExpo to -1.0,
        ))
        assertTrue(profile.isValid())
        assertFalse(profile.copy(tuning = profile.tuning + (RideTuning.ThrottleEnd to 0.4)).isValid())
        assertFalse(profile.copy(tuning = profile.tuning + (RideTuning.PasRise to -0.1)).isValid())
        val battery = BatterySetting.entries.associateWith { it.savedValue }
        assertTrue(validBatterySettings(battery))
        assertFalse(validBatterySettings(battery + (BatterySetting.CutEnd to 35.0)))
        assertFalse(validBatterySettings(battery + (BatterySetting.Regen to -1.0)))
    }

    private fun sample(
        speed: Double = 20.0,
        distance: Double,
        consumed: Double,
        charge: Double = 0.0,
        uptime: Long? = null,
    ) = Telemetry(
        speed, 40.0, 35.0, 36.0, 70.0, 5.0, 10.0,
        distance, null, uptime, consumed, charge,
    )
}
