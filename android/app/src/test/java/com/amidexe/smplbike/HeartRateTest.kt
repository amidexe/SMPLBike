package com.amidexe.smplbike

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class HeartRateTest {
    @Test fun zoneScalesClampMarkersAndRetainExistingBoundaries() {
        val range = HeartRateRange(24, 230, 245)
        val axis = pulseAxis(range)
        assertTrue(24 in axis)
        assertTrue(245 in axis)
        assertEquals(0f, zonePosition(-10.0, axis))
        assertEquals(1f, zonePosition(1000.0, axis))
        assertEquals(40..60, centeredPulseRange(41, 10, 40..220))
        assertEquals(200..220, centeredPulseRange(219, 10, 40..220))
        assertTrue(GaugeMetric.Motor.accepts(GaugeThresholds(85, 120)))
        assertTrue(GaugeMetric.Controller.accepts(GaugeThresholds(85, 95)))
        assertFalse(GaugeMetric.Power.accepts(GaugeThresholds(900, 900)))
        assertNull(GaugeMetric.Power.defaults)
    }

    @Test fun retainsDisplayNameAndConnectionFlagsWithoutAssumingAHeartRateService() {
        val address = "02:AB:CD:EF:01:23"
        val paired = NearbyDevice(address, "Мой датчик", false, bondedToPhone = true)
        val connected = NearbyDevice(address, null, false, connectedToPhone = true)
        val merged = paired.merge(connected)
        assertFalse(merged.advertisesService)
        assertTrue(merged.connectedToPhone)
        assertTrue(merged.bondedToPhone)
        assertEquals("Мой датчик", merged.displayName(SensorProfile.HeartRate))
        assertTrue(merged.merge(connected.copy(advertisesService = true)).advertisesService)
    }

    @Test fun scanPrioritisesRecognisableControllersWithoutShowingFullAddressAsName() {
        val address = "02:AB:CD:EF:01:23"
        val unnamed = NearbyDevice(address, null, false)
        assertFalse(unnamed.likelyVesc)
        assertTrue(unnamed.copy(advertisesService = true).likelyVesc)
        assertTrue(unnamed.copy(label = "MKS ESC_BT").likelyVesc)
        assertTrue(unnamed.copy(label = "Luna M600").likelyVesc)
        assertFalse(unnamed.copy(label = "Fitbit Air").likelyVesc)
        val known = { "VESC" }
        val unknown = { "Устройство без имени" }
        assertEquals("Устройство без имени · …01:23", unnamed.displayName(known, unknown))
        assertEquals("VESC · …01:23", unnamed.copy(advertisesService = true).displayName(known, unknown))
    }

    @Test fun decodesStandardBluetoothPulsePackets() {
        assertEquals(200, decodeHeartRate(byteArrayOf(0, 200.toByte()))?.bpm)
        assertEquals(300, decodeHeartRate(byteArrayOf(1, 44, 1))?.bpm)
        assertEquals(HeartRateSample(null), decodeHeartRate(byteArrayOf(4, 122)))
        assertNull(decodeHeartRate(byteArrayOf(1, 54)))
    }

    @Test fun recordsRealTransitionsAndTreatsBoundariesAsInRange() {
        val range = HeartRateRange(120, 150)
        val zones = HeartRateZones()
        zones.observe(119, range, 1)
        assertTrue(zones.changes.isEmpty())
        zones.observe(120, range, 2)
        zones.observe(150, range, 3)
        zones.observe(151, range, 4)
        assertEquals(HeartRateZone.Above, zones.current)
        assertEquals(listOf(
            ZoneChange(HeartRateZone.InRange, HeartRateZone.Above, 151, 4),
            ZoneChange(HeartRateZone.Below, HeartRateZone.InRange, 120, 2),
        ), zones.changes)
    }

    @Test fun doesNotClaimATransitionAcrossAMissingReadingOrWithoutARange() {
        val range = HeartRateRange(120, 150)
        val zones = HeartRateZones()
        zones.observe(118, range, 1)
        zones.observe(null, range, 2)
        assertNull(zones.current)
        zones.observe(160, range, 3)
        zones.observe(130, null, 4)
        assertNull(zones.current)
        assertTrue(zones.changes.isEmpty())
    }

    @Test fun countsTimeOnlyBetweenFreshMeasurements() {
        val range = HeartRateRange(120, 150)
        val zones = HeartRateZones()
        zones.observe(130, range, 10000, 100)
        zones.observe(151, range, 9000, 1100)
        zones.observe(154, range, 11000, 2600)
        zones.observe(140, range, 30000, 26000)
        assertEquals(mapOf(HeartRateZone.InRange to 1000L, HeartRateZone.Above to 1500L), zones.durationMs)
        assertEquals(1, zones.changes.size)
        assertEquals(9000L, zones.changes.single().epochMs)
    }

    @Test fun derivesThreeZonesAndAnIndependentWarningFromTarget() {
        val range = checkNotNull(HeartRateRange.around(130.0, 10.0, 155))
        assertEquals(120, range.low)
        assertEquals(140, range.high)
        assertEquals(HeartRateZone.Below, range.zone(119))
        assertEquals(HeartRateZone.InRange, range.zone(140))
        assertEquals(HeartRateZone.Above, range.zone(154))
        assertEquals(HeartRateZone.Warning, range.zone(155))
        assertNull(HeartRateZone.Warning.assistSuggestion)
    }

    @Test fun restoresUnevenLegacyBoundsAndRejectsInvalidInputs() {
        val previous = HeartRateRange(117, 130)
        assertEquals(previous, HeartRateRange.around(previous.target, previous.tolerance, null))
        assertNull(HeartRateRange.around(130.0, 0.0, null))
        assertNull(HeartRateRange.around(130.0, 5.0, 135))
        assertNull(HeartRateRange.around(5.0, 10.0, null))
        assertNull(HeartRateRange.around(Double.NaN, 10.0, null))
    }
}
