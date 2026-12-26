package com.amidexe.smplbike

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WorkoutLinkPauseTest {
    private val now = 1_800_000_000_000L
    private var elapsed = 0L
    private val recorder = WorkoutRecorder(elapsedNow = { elapsed }, wallNow = { now })

    @Test fun shortDisconnectCanContinueTheSameWorkoutWithoutInventingDistance() {
        recorder.start(bikeAddress = "bike-one")
        val id = recorder.active?.id
        sampleAt(1_000, 100)
        sampleAt(2_000, 105)
        recorder.breakSegment()
        elapsed = 61_999
        assertFalse(recorder.pauseIfBikeMissing())
        sampleAt(61_999, 300)
        sampleAt(62_999, 306)
        assertEquals(id, recorder.active?.id)
        assertNull(recorder.active?.pausedSinceMs)
        assertEquals(11.0, recorder.snapshot()?.meters)
    }

    @Test fun linkPauseFreezesAtLastBikeFrameAndKeepsOnlySamplesInsideTheRide() {
        recorder.start(bikeAddress = "bike-one")
        sampleAt(1_000, 100)
        recorder.observePulse(116, 1_000)
        sampleAt(2_000, 105)
        recorder.observePulse(120, 4_000)
        elapsed = 62_000
        assertTrue(recorder.pauseIfBikeMissing())
        val paused = checkNotNull(recorder.snapshot())
        assertEquals(now + 2_000, paused.pausedSinceMs)
        assertEquals(2_000L, paused.durationMs)
        assertEquals(5.0, paused.meters)
        assertEquals(listOf(116), paused.pulse.map(WorkoutPulse::bpm))
        assertEquals(now + 2_000 + 45 * 60_000, paused.autoResumeUntilMs)
        assertTrue(recorder.canAutoResume("BIKE-ONE"))
        assertFalse(recorder.canAutoResume("bike-two"))
        elapsed = 2_702_000
        assertFalse(recorder.canAutoResume("bike-one"))
        recorder.finish()
        assertEquals(2_000L, recorder.history.single().durationMs)
        assertNull(recorder.history.single().autoResumeUntilMs)
    }

    @Test fun resumingPreservesTheWorkoutIdAndExcludesTheRest() {
        recorder.start(bikeAddress = "bike-one")
        val id = recorder.active?.id
        sampleAt(10_000, 110)
        elapsed = 70_000
        assertTrue(recorder.pauseIfBikeMissing())
        elapsed = 10_000 + 30 * 60_000
        assertTrue(recorder.canAutoResume("bike-one"))
        recorder.resume()
        elapsed += 1_000
        assertFalse(recorder.pauseIfBikeMissing())
        val resumed = checkNotNull(recorder.snapshot())
        assertEquals(id, resumed.id)
        assertEquals(11_000L, resumed.durationMs)
        assertNull(resumed.pausedSinceMs)
        assertNull(resumed.autoResumeUntilMs)
    }

    @Test fun manualPauseHasNoDeadlineOrAutomaticResume() {
        recorder.start(bikeAddress = "bike-one")
        sampleAt(10_000, 110)
        recorder.pause()
        elapsed = 60 * 60_000
        assertNull(recorder.autoResumeRemainingMs())
        assertFalse(recorder.canAutoResume("bike-one"))
        assertFalse(recorder.pauseIfBikeMissing())
        assertEquals(10_000L, recorder.snapshot()?.durationMs)
    }

    @Test fun discardingWorkoutLeavesNoSessionToExportEvenAfterAutomaticPause() {
        for (autoPause in listOf(false, true)) {
            recorder.start(bikeAddress = "bike-one")
            val id = recorder.active?.id
            sampleAt(10_000, 110)
            assertTrue(checkNotNull(recorder.snapshot()).durationMs > 0)
            if (autoPause) {
                elapsed = 70_000
                assertTrue(recorder.pauseIfBikeMissing())
            }
            recorder.cancel()
            assertNull(recorder.snapshot())
            assertFalse(recorder.canAutoResume("bike-one"))
            recorder.finish()
            assertFalse(recorder.history.any { it.id == id })
            elapsed = 0
        }
    }

    private fun sampleAt(time: Long, odometer: Long) {
        elapsed = time
        recorder.observe(Telemetry(18.0, 40.0, 35.0, 37.0, 70.0, 2.0, 5.0,
            sessionMeters = null, odometerMeters = odometer, uptimeMs = time), time)
    }
}
