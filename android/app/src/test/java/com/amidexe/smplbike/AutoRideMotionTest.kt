package com.amidexe.smplbike

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AutoRideMotionTest {
    @Test
    fun sustainedMovementStartsWithoutCadenceOrPulse() {
        val motion = AutoRideMotion()
        for (second in 0L..4L) assertFalse(motion.observe(second * 1_000, 12.0, second * 3.0))
        assertTrue(motion.observe(5_000, 12.0, 15.0))
    }

    @Test
    fun stationaryBikeAndStuckDistanceDoNotStart() {
        val motion = AutoRideMotion()
        for (second in 0L..9L) assertFalse(motion.observe(second * 1_000, 0.0, 50.0))
        for (second in 10L..19L) assertFalse(motion.observe(second * 1_000, 15.0, 50.0))
    }

    @Test
    fun staleSamplesCannotBeCombinedWithNewMovement() {
        val motion = AutoRideMotion()
        assertFalse(motion.observe(0, 14.0, 0.0))
        assertFalse(motion.observe(1_000, 14.0, 4.0))
        for (second in 8L..12L) assertFalse(motion.observe(second * 1_000, 14.0, second * 4.0))
        assertTrue(motion.observe(13_000, 14.0, 52.0))
    }

    @Test
    fun waitsForMovementFromTelemetryReadiness() {
        val wait = AutoRideWaitWindow(1_000)
        assertEquals(91_000L, wait.deadlineMs)
        wait.connected(41_000)
        assertEquals(131_000L, wait.deadlineMs)
    }

    @Test
    fun reconnectsDoNotKeepThePhoneAwakeIndefinitely() {
        val wait = AutoRideWaitWindow(1_000)
        wait.connected(81_000)
        wait.connected(161_000)
        assertEquals(181_000L, wait.deadlineMs)
    }

    @Test
    fun manualStopRequiresAStopAndNewMotionBeforeRestart() {
        val motion = AutoRideMotion()
        motion.suppress(0)
        for (second in 0L..8L) assertFalse(motion.observe(second * 1_000, 18.0, second * 5.0))
        for (second in 9L..13L) assertFalse(motion.observe(second * 1_000, 0.0, 40.0))
        for (second in 14L..18L) assertFalse(motion.observe(second * 1_000, 18.0, second * 5.0))
        assertTrue(motion.observe(19_000, 18.0, 95.0))
    }
}
