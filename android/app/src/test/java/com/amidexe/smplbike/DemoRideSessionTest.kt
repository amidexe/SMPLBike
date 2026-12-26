package com.amidexe.smplbike

import kotlin.math.PI
import org.junit.Assert.*
import org.junit.Test

class DemoRideSessionTest {
    @Test fun demoCoastsWithoutChargingTheBatteryAndKeepsDistanceAcrossLaps() {
        val session = DemoRideSession()
        val profile = RideMode.Trail.lunaPreset()
        val frames = (0L..52_000L step 500L).associateWith { session.advance(it, profile) }
        val start = frames.getValue(0)
        val climbing = frames.getValue(22_000)
        val coastStart = frames.getValue(34_000)
        val coasting = frames.getValue(35_000)
        val paused = frames.getValue(44_000)
        val nextLap = frames.getValue(52_000)

        assertEquals(0.0, start.telemetry.speedKmh, 0.0)
        assertTrue(climbing.telemetry.speedKmh > 0.0)
        assertTrue(climbing.pulse > start.pulse)
        assertTrue(climbing.telemetry.motorC > start.telemetry.motorC)
        val warning = checkNotNull(GaugeMetric.Motor.defaults).warning
        assertTrue(start.telemetry.motorC < warning)
        assertTrue(frames.getValue(28_000).telemetry.motorC >= warning)
        assertTrue(paused.telemetry.motorC < warning)
        assertTrue(coasting.telemetry.speedKmh > 0.0)
        assertEquals(0.0, coasting.telemetry.batteryAmps, 0.0)
        assertEquals(0, coasting.telemetry.motorErpm)
        assertEquals(0.0, coasting.telemetry.regeneratedAh!!, 0.0)
        assertEquals(coastStart.telemetry.batteryPercent!!, coasting.telemetry.batteryPercent!!, 0.0)
        assertTrue(climbing.telemetry.consumedAh!! > 0.0)
        assertEquals(0.0, paused.telemetry.speedKmh, 0.0)
        assertTrue(nextLap.summary.meters!! > paused.summary.meters!!)
        assertTrue(nextLap.summary.consumedWh!! > 0.0)
        assertEquals(0.0, nextLap.summary.regeneratedWh!!, 0.0)
        assertTrue(nextLap.summary.movingMs < nextLap.summary.recordedMs)
    }

    @Test fun pedalsProducePowerOnTheClimbAndStopWhileCoasting() {
        val session = DemoRideSession()
        val profile = RideMode.Trail.lunaPreset()
        val uphill = session.advance(22_000, profile).pedaling
        assertTrue(uphill.sample.rpm > 0)
        assertTrue(uphill.torqueNm!! > 0)
        assertEquals(uphill.torqueNm * uphill.sample.rpm * 2 * PI / 60, uphill.sample.watts!!, 1e-9)

        val coasting = session.advance(35_000, profile)
        assertTrue(coasting.telemetry.speedKmh > 0)
        assertEquals(0.0, coasting.pedaling.sample.rpm, 0.0)
        assertEquals(0.0, coasting.pedaling.sample.watts!!, 0.0)
    }

    @Test fun profilesChangeBatteryDrawWithoutRestartingTheDemo() {
        val session = DemoRideSession()
        val eco = session.advance(21_000, RideMode.Eco.lunaPreset())
        val normal = session.advance(21_500, RideMode.Trail.lunaPreset())
        val turbo = session.advance(22_000, RideMode.Turbo.lunaPreset())
        assertTrue(normal.telemetry.batteryAmps > eco.telemetry.batteryAmps)
        assertTrue(turbo.telemetry.batteryAmps > normal.telemetry.batteryAmps)
        assertTrue(turbo.telemetry.sessionMeters!! > normal.telemetry.sessionMeters!!)
        assertTrue(turbo.telemetry.consumedWh!! > normal.telemetry.consumedWh!!)
    }

    @Test fun usUnitsConvertFromCanonicalMeasurements() {
        val units = BuddyUnits.US
        assertEquals(1.0, units.speed(1.609344), 1e-9)
        assertEquals(1.0, units.distance(1.609344), 1e-9)
        assertEquals(1.609344, units.consumption(1.0), 1e-9)
        assertEquals(86.0, units.temperature(30.0), 1e-9)
        assertEquals(30.0, units.celsius(86.0), 1e-9)
    }
}
