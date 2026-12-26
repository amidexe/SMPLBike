package com.amidexe.smplbike

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class RideRangeEstimatorTest {
    private val estimator = RideRangeEstimator(freshnessMs = 2_500)
    private var timeMs = 0L

    private fun sample(meters: Double, wh: Double, remainingWh: Double? = 300.0, uptimeMs: Long = timeMs) =
        Telemetry(20.0, 36.0, 35.0, 40.0, 64.0, 8.0, 12.0, meters, null,
            uptimeMs, wh, 0.0, batteryRemainingWh = remainingWh)

    private fun observe(meters: Double, wh: Double, profile: RideMode? = null, elapsed: Long = 1_000): Double? {
        timeMs += elapsed
        return estimator.observe(sample(meters, wh), timeMs, profile)
    }

    @Test fun recentDistanceReplacesEarlierConsumption() {
        observe(0.0, 0.0)
        repeat(6) { index -> observe((index + 1) * 250.0, (index + 1) * 5.0) }
        assertEquals(15_000.0, estimator.estimate(sample(1_500.0, 30.0), null)!!, 1e-6)
        // The window now holds 300 m at 20 Wh/km and 1,200 m at 10 Wh/km.
        assertEquals(25_000.0, observe(2_700.0, 42.0)!!, 1e-6)
        assertEquals(30_000.0, observe(3_000.0, 45.0)!!, 1e-6)
    }

    @Test fun gapsAndCounterResetsDoNotTrainTheWindow() {
        observe(0.0, 0.0)
        assertEquals(15_000.0, observe(500.0, 10.0)!!, 1e-6)
        assertEquals(15_000.0, observe(1_000.0, 75.0, elapsed = 4_000)!!, 1e-6)
        estimator.breakSegment()
        assertEquals(15_000.0, observe(1_500.0, 130.0)!!, 1e-6)
        assertNull(observe(0.0, 0.0))
        assertEquals(30_000.0, observe(500.0, 5.0)!!, 1e-6)
    }

    @Test fun coastingDoesNotInflateAssistedRange() {
        observe(0.0, 0.0)
        assertEquals(15_000.0, observe(500.0, 10.0)!!, 1e-6)
        assertEquals(15_000.0, observe(3_000.0, 10.0)!!, 1e-6)
        assertEquals(15_000.0, observe(3_500.0, 20.0)!!, 1e-6)
    }

    @Test fun confirmedProfileReusesItsOwnWindowAndInvalidatesOnEdit() {
        observe(0.0, 0.0, RideMode.Eco)
        assertEquals(30_000.0, observe(500.0, 5.0, RideMode.Eco)!!, 1e-6)
        observe(500.0, 5.0, RideMode.Turbo)
        assertEquals(15_000.0, observe(1_000.0, 15.0, RideMode.Turbo)!!, 1e-6)
        assertEquals(30_000.0, observe(1_000.0, 15.0, RideMode.Eco)!!, 1e-6)
        estimator.forgetProfile(RideMode.Eco)
        assertEquals(20_000.0, estimator.estimate(sample(1_000.0, 15.0), RideMode.Eco)!!, 1e-6)
    }

    @Test fun initialFallbackRequiresDistanceAndEnergy() {
        assertNull(estimator.estimate(sample(15.0, 2.0), null))
        assertNull(estimator.estimate(sample(1_000.0, 0.2), null))
        assertNull(estimator.estimate(sample(1_000.0, 20.0, remainingWh = null), null))
        assertEquals(15_000.0, estimator.estimate(sample(1_000.0, 20.0), null)!!, 1e-6)
        assertEquals(0.0, estimator.estimate(sample(0.0, 0.0, remainingWh = 0.0), null)!!, 0.0)
    }
}
