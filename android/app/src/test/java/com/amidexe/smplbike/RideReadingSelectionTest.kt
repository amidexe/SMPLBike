package com.amidexe.smplbike

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class RideReadingSelectionTest {
    @Test fun missingPulseFallsBackToSpeedWhenTheScaleFollowsTheCenter() {
        assertEquals(RideFocus.Speed, RideFocus.Pulse.withPulseAvailable(false))
        assertEquals(RideFocus.Speed, RideScaleSource.FollowCenter.resolve(RideFocus.Pulse, false))
        assertEquals(RideFocus.Pulse, RideFocus.Pulse.withPulseAvailable(true))
        assertEquals(RideFocus.Pulse, RideScaleSource.FollowCenter.resolve(RideFocus.Pulse, true))
    }

    @Test fun separatelySelectedPulseScaleIsHiddenUntilAMeasurementArrives() {
        assertEquals(RideFocus.Motor, RideFocus.Motor.withPulseAvailable(false))
        assertNull(RideScaleSource.Pulse.resolve(RideFocus.Motor, false))
        assertEquals(RideFocus.Pulse, RideScaleSource.Pulse.resolve(RideFocus.Motor, true))
    }

    @Test fun bikeOnlyReadingsKeepTheirChosenScale() {
        assertEquals(RideFocus.Distance, RideFocus.Distance.withPulseAvailable(false))
        assertEquals(RideFocus.Motor, RideScaleSource.Motor.resolve(RideFocus.Distance, false))
        assertNull(RideScaleSource.FollowCenter.resolve(RideFocus.Distance, false))
        assertNull(RideScaleSource.Hidden.resolve(RideFocus.Speed, false))
    }
}
