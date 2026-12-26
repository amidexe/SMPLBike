package com.amidexe.smplbike

import org.junit.Assert.*
import org.junit.Test

class VescRideMetricsTest {
    private val sample = Telemetry(20.0, 36.0, 35.0, 40.0, 64.0,
        8.0, 12.0, 5_000.0, null, null, 80.0, 5.0, batteryRemainingWh = 300.0)

    @Test fun usesNetDischargeForConsumptionAndRange() {
        val metrics = VescRideMetrics.from(sample)
        assertEquals(75.0, metrics.netWh!!, 1e-6)
        assertEquals(15.0, metrics.whPerKm!!, 1e-6)
        assertEquals(20_000.0, metrics.rangeMetres!!, 1e-6)
        assertEquals(16.0, metrics.instantaneousWhPerKm!!, 1e-6)
    }

    @Test fun rangeAndConsumptionDistinguishMissingCountersFromZeroEnergy() {
        assertNull(VescRideMetrics.from(sample.copy(consumedWh = null)).rangeMetres)
        assertNull(VescRideMetrics.from(sample.copy(sessionMeters = 0.0)).whPerKm)
        assertNull(VescRideMetrics.from(sample.copy(regeneratedWh = 100.0)).rangeMetres)
        assertNull(VescRideMetrics.from(sample.copy(speedKmh = 0.0)).instantaneousWhPerKm)
        assertEquals(0.0, VescRideMetrics.from(sample.copy(batteryRemainingWh = 0.0)).rangeMetres!!, 0.0)
    }
}
