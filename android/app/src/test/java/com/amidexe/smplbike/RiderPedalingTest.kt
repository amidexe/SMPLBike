package com.amidexe.smplbike

import org.junit.Assert.*
import org.junit.Test

class RiderPedalingTest {
    @Test fun checksPacketVersionFreshnessAndCalibration() {
        val bytes = byteArrayOf(119, 86, 65, 80, 1, 1, 0x06, 0x18, 0x17, 0x70)
        val raw = checkNotNull(PedalWire.read(bytes))
        assertEquals(1560, raw.count)
        assertEquals(60.0, raw.cadence, 0.0)
        assertTrue(PedalWire.read(bytes.copyOf().apply { this[4] = 2 }) == null)
        val meter = RiderPowerEstimate()
        val uncalibrated = checkNotNull(meter.sample(raw, 10, calibrated = false))
        assertEquals(1560, uncalibrated.torqueCounts)
        assertEquals(60.0, uncalibrated.sample.rpm, 0.0)
        assertNull(uncalibrated.sample.watts)
        assertNull(uncalibrated.torqueNm)
        val calibrated = checkNotNull(meter.sample(raw, 10, calibrated = true))
        assertEquals(26.64, checkNotNull(calibrated.torqueNm), 0.01)
        assertEquals(167.39, checkNotNull(calibrated.sample.watts), 0.1)
        assertNull(meter.sample(raw.copy(fresh = false), 11, calibrated = true))
    }

    @Test fun preservesARealZeroCadenceWithTorqueButWithoutPower() {
        val reading = checkNotNull(RiderPowerEstimate().sample(RawPedals(1560, 0.0, true), 0, calibrated = true))
        assertEquals(0.0, reading.sample.rpm, 0.0)
        assertEquals(0.0, checkNotNull(reading.sample.watts), 0.0)
        assertEquals(26.64, checkNotNull(reading.torqueNm), 0.01)
    }

    @Test fun zeroMovesOnlyOnStableUnloadedSignal() {
        val meter = RiderPowerEstimate()
        for (index in 0..15) meter.sample(RawPedals(815, 0.0, true), index * 500L, calibrated = true)
        assertEquals(750.0, meter.zero, 0.0)
        for (index in 16..30) meter.sample(RawPedals(754, 0.0, true), index * 500L, calibrated = true)
        assertTrue(meter.zero in 750.1..754.0)
        val baseline = meter.zero
        for (index in 31..47) meter.sample(RawPedals(758, 5.0, true), index * 500L, calibrated = true)
        assertEquals(baseline, meter.zero, 0.0)
    }

    @Test fun holdsBriefZeroCadenceAndItsPairedPowerOnTheDisplay() {
        val display = PedalDisplay()
        val moving = LivePedaling(PedalSample(10, 54.0, 120.0), 1300, 21.2)
        val flicker = LivePedaling(PedalSample(900, 0.0, 0.0), 1100, 11.5)
        assertEquals(moving, display.show(moving))
        val held = checkNotNull(display.show(flicker))
        assertEquals(54.0, held.sample.rpm, 0.0)
        assertEquals(120.0, checkNotNull(held.sample.watts), 0.0)
        assertEquals(1100, held.torqueCounts)
        assertEquals(0.0, flicker.sample.rpm, 0.0)

        val stopped = flicker.copy(sample = flicker.sample.copy(timeMs = 1600))
        assertEquals(stopped, display.show(stopped))
    }

    @Test fun aMissingFrameEndsTheDisplayHold() {
        val display = PedalDisplay()
        display.show(LivePedaling(PedalSample(10, 54.0, null), 750, null))
        assertNull(display.show(null))
        val zero = LivePedaling(PedalSample(200, 0.0, null), 750, null)
        assertEquals(zero, display.show(zero))
    }

    @Test fun holdsTheConfirmedFastCadenceAcrossTheObservedZeroInterval() {
        val display = PedalDisplay()
        display.show(LivePedaling(PedalSample(0, 83.0, 0.0), 750, 0.0))
        val lastZeroBeforeMotion = LivePedaling(PedalSample(1300, 0.0, 0.0), 750, 0.0)
        assertEquals(83.0, checkNotNull(display.show(lastZeroBeforeMotion)).sample.rpm, 0.0)
        val stopped = lastZeroBeforeMotion.copy(sample = lastZeroBeforeMotion.sample.copy(timeMs = 1501))
        assertEquals(stopped, display.show(stopped))
    }

    @Test fun usesTorqueFromAnIntermittentZeroOnlyAfterCadenceReturns() {
        val display = PedalDisplay()
        val unloaded = LivePedaling(PedalSample(0, 60.0, 0.0), 750, 0.0)
        val loaded = LivePedaling(PedalSample(500, 0.0, 0.0), 1500, 20.0)
        val workout = mutableListOf<PedalSample>()
        display.show(unloaded, workout::add)
        assertEquals(0.0, checkNotNull(display.show(loaded, workout::add)?.sample?.watts), 0.0)
        assertEquals(listOf(0L), workout.map(PedalSample::timeMs))
        val next = unloaded.copy(sample = unloaded.sample.copy(timeMs = 1_000))
        assertEquals(62.83, checkNotNull(display.show(next, workout::add)?.sample?.watts), 0.01)
        assertEquals(listOf(0L, 500L, 1000L), workout.map(PedalSample::timeMs))
        assertEquals(60.0, workout[1].rpm, 0.0)
        assertEquals(125.66, checkNotNull(workout[1].watts), 0.01)
        assertEquals(0.0, checkNotNull(loaded.sample.watts), 0.0)
    }

    @Test fun writesUnconfirmedZerosInOrderAtTheEndOfASegment() {
        val display = PedalDisplay()
        val workout = mutableListOf<PedalSample>()
        val moving = LivePedaling(PedalSample(0, 60.0, 50.0), 1_100, 8.0)
        val zero = LivePedaling(PedalSample(500, 0.0, 0.0), 1_200, 12.0)
        display.show(moving, workout::add)
        display.show(zero, workout::add)
        display.flushPending(workout::add)
        display.show(null, workout::add)
        assertEquals(listOf(moving.sample, zero.sample.copy(watts = null)), workout)
    }

    @Test fun consecutiveFreshZerosCanStillConfirmAStop() {
        val display = PedalDisplay()
        val workout = mutableListOf<PedalSample>()
        val moving = LivePedaling(PedalSample(0, 60.0, 50.0), 1_100, 8.0)
        val zero = LivePedaling(PedalSample(500, 0.0, 0.0), 1_200, 12.0)
        val stopped = zero.copy(sample = zero.sample.copy(timeMs = 1_501))
        display.show(moving, workout::add)
        display.show(zero, workout::add)
        display.show(stopped, workout::add)
        assertEquals(listOf(moving.sample, zero.sample, stopped.sample), workout)
    }

    @Test fun separatesGapsAndCountsMeasuredZero() {
        val work = listOf(
            PedalSample(0, 60.0, 200.0),
            PedalSample(500, 60.0, 200.0),
            PedalSample(1000, 0.0, 0.0, segmentStart = true),
            PedalSample(1500, 0.0, 0.0),
            PedalSample(3000, 60.0, null),
            PedalSample(9000, 60.0, 200.0),
        ).riderWork()
        assertEquals(100.0, work.joules, 0.0)
        assertEquals(1000L, work.measuredMs)
        assertEquals(100.0, checkNotNull(work.averageWatts), 0.0)
    }

    @Test fun plotsPowerOverThreeMeasuredSecondsInsteadOfOneHighReading() {
        val samples = listOf(
            PedalSample(0, 60.0, 0.0),
            PedalSample(1_000, 60.0, 0.0),
            PedalSample(2_000, 121.0, 830.0),
            PedalSample(3_000, 60.0, 0.0),
        )
        val window = samples.riderPowerWindows().single()
        assertEquals(3_000L, window.timeMs)
        assertEquals(830.0 / 3, checkNotNull(window.watts), 0.001)
        assertEquals(830.0, checkNotNull(samples[2].watts), 0.0)
    }

    @Test fun clipsTheFirstIntervalAndRestartsPowerWindowsAtSegmentBoundaries() {
        val before = listOf(
            PedalSample(0, 60.0, 0.0),
            PedalSample(1_000, 60.0, 100.0),
            PedalSample(2_200, 60.0, 200.0),
            PedalSample(3_500, 60.0, 200.0),
        )
        val after = (4_000L..7_000 step 1_000).map { time ->
            PedalSample(time, 60.0, 70.0, segmentStart = time == 4_000L)
        }
        val windows = (before + after).riderPowerWindows()
        assertEquals(listOf(3_500L, 7_000L), windows.map { it.timeMs })
        assertEquals(477.5 / 3, checkNotNull(windows[0].watts), 0.001)
        assertEquals(70.0, checkNotNull(windows[1].watts), 0.001)
        assertTrue(windows.all { it.segmentStart })
        assertEquals(1, (before + after[0].copy(watts = null) + after.drop(1)).riderPowerWindows().size)
    }
}
