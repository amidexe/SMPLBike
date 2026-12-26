package com.amidexe.smplbike

import org.junit.Assert.*
import org.junit.Test

class BikeProfilesTest {
    private val firstAddress = "AA:BB:CC:00:00:01"
    private val secondAddress = "AA:BB:CC:00:00:02"
    private val first = bike("primary", "First", firstAddress, autoRide = true)
    private val second = bike("second", "Second", secondAddress, autoRide = false)
    private val bikes = Bikes(listOf(first, second), first.id)

    @Test fun riderPowerStartsEnabledAndTogglingOneBikeLeavesTheOtherAlone() {
        assertTrue(first.estimateRiderPower && second.estimateRiderPower)
        val changed = bikes.updateActive(first.copy(estimateRiderPower = false))
        val other = changed.select(second.id)
        assertTrue(other.active.estimateRiderPower)
        assertFalse(other.select(first.id).active.estimateRiderPower)
        assertFalse(other.updateActive(second.copy(estimateRiderPower = false)).active.estimateRiderPower)
    }

    @Test fun riderPowerRequiresMatchingBikeAndCanPedals() {
        assertTrue(first.supportsRiderPower(firstAddress.lowercase(), PedalSignal.CanCounts))
        assertTrue(second.supportsRiderPower(secondAddress, PedalSignal.CanCounts))
        assertFalse(first.supportsRiderPower(secondAddress, PedalSignal.CanCounts))
        assertFalse(first.supportsRiderPower(firstAddress, PedalSignal.AnalogMillivolts))
        assertFalse(first.supportsRiderPower(firstAddress, null))
        assertFalse(BikeProfile("new", "").supportsRiderPower(null, PedalSignal.CanCounts))
    }

    @Test fun activeProfileAloneControlsBackgroundRecording() {
        assertTrue(bikes.active.acceptsAutoRide(firstAddress.lowercase()))
        assertFalse(bikes.active.acceptsAutoRide(secondAddress))
        val selected = bikes.select(second.id)
        assertFalse(selected.active.acceptsAutoRide(firstAddress))
        assertFalse(selected.active.acceptsAutoRide(secondAddress))
        assertTrue(selected.select(first.id).active.acceptsAutoRide(firstAddress))
    }

    @Test fun unboundProfileCannotTakeAnExistingController() {
        val empty = BikeProfile("new", "New")
        val selected = Bikes(bikes.profiles + empty, empty.id)
        assertFalse(selected.canConnectActive(firstAddress.lowercase()))
        assertFalse(selected.canConnectActive(secondAddress))
        assertTrue(selected.canConnectActive("AA:BB:CC:00:00:03"))
        assertFalse(bikes.canConnectActive("AA:BB:CC:00:00:03"))
        assertTrue(bikes.canConnectActive(firstAddress))
    }

    @Test fun disablingAutomaticConnectionSuspendsOnlyThisBikesAutoStart() {
        val manual = first.copy(controller = checkNotNull(first.controller).copy(autoConnect = false))
        val updated = bikes.updateActive(manual)
        assertFalse(updated.active.acceptsAutoRide(firstAddress))
        assertTrue(updated.canConnectActive(firstAddress))
        assertTrue(updated.active.autoRide)
        assertEquals(second, updated.select(second.id).active)
        assertEquals(manual, updated.select(second.id).select(first.id).active)
    }

    private fun bike(id: String, name: String, address: String, autoRide: Boolean) = BikeProfile(
        id, name, controller = SavedDevice(NearbyDevice(address, "VESC", true), autoConnect = true), autoRide = autoRide,
    )
}
