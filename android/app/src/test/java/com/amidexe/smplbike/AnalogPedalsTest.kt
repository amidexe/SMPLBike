package com.amidexe.smplbike

import org.junit.Assert.*
import org.junit.Test

class AnalogPedalsTest {
    private fun packet(flags: Int, mv: Int, rpm100: Int) = byteArrayOf(
        119, 86, 65, 80, 1, flags.toByte(), (mv shr 8).toByte(), mv.toByte(),
        (rpm100 shr 8).toByte(), rpm100.toByte(),
    )

    @Test fun analogPacketKeepsMillivoltsAndCadenceSeparateFromCanCalibration() {
        val raw = checkNotNull(PedalWire.read(packet(0x81, 800, 6025)))
        assertEquals(PedalSignal.AnalogMillivolts, raw.signal)
        assertEquals(60.25, raw.cadence, 0.0)
        val meter = RiderPowerEstimate()
        for (calibrated in listOf(false, true)) {
            val value = checkNotNull(meter.sample(raw, 10, calibrated))
            assertEquals(800, value.torqueCounts)
            assertEquals(PedalSignal.AnalogMillivolts, value.signal)
            assertEquals(60.25, value.sample.rpm, 0.0)
            assertNull(value.torqueNm)
            assertNull(value.sample.watts)
        }
    }

    @Test fun staleAnalogDataBreaksTheRideAndUnknownFlagsAreRejected() {
        val raw = checkNotNull(PedalWire.read(packet(0x80, 0, 0)))
        assertFalse(raw.fresh)
        assertNull(RiderPowerEstimate().sample(raw, 0, true))
        for (flag in 0..255) {
            assertEquals(flag in listOf(0, 1, 128, 129), PedalWire.read(packet(flag, 0, 0)) != null)
        }
        assertNull(PedalWire.read(packet(0x81, 3301, 6000)))
        assertNull(PedalWire.read(packet(0x81, 1000, 6000).copyOf(9)))
        assertNull(PedalWire.read(packet(0x81, 1000, 6000).copyOf(11)))
    }

    @Test fun signedCadenceAndRangeLimitsArePreserved() {
        val meter = RiderPowerEstimate()
        val reverse = checkNotNull(PedalWire.read(packet(0x81, 1123, -2375)))
        assertEquals(-23.75, reverse.cadence, 0.0)
        assertEquals(0.0, checkNotNull(meter.sample(reverse, 1, true)).sample.rpm, 0.0)
        val high = checkNotNull(PedalWire.read(packet(0x81, 3300, 25000)))
        assertEquals(250.0, checkNotNull(meter.sample(high, 2, true)).sample.rpm, 0.0)
        assertNull(meter.sample(high.copy(cadence = 250.01), 3, true))
        assertNull(meter.sample(high.copy(cadence = -250.01), 4, true))
    }

    @Test fun analogSamplesCannotChangeCanZeroOrProducePowerInTheRecordedWorkout() {
        val meter = RiderPowerEstimate()
        val display = PedalDisplay()
        val recorded = mutableListOf<PedalSample>()
        for (index in 0..10) {
            val rpm = if (index < 8) 0 else 6000
            val raw = checkNotNull(PedalWire.read(packet(0x81, 756, rpm)))
            val sample = meter.sample(raw, index * 500L, true)
            display.show(sample, recorded::add)
        }
        assertEquals(750.0, meter.zero, 0.0)
        assertTrue(recorded.any { it.rpm == 60.0 })
        assertTrue(recorded.all { it.watts == null })
        val can = checkNotNull(PedalWire.read(packet(1, 1560, 6000)))
        assertEquals(PedalSignal.CanCounts, can.signal)
        assertEquals(167.39, checkNotNull(meter.sample(can, 6000, true)?.sample?.watts), 0.1)
    }
}
