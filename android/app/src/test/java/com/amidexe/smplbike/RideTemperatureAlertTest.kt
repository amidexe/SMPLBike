package com.amidexe.smplbike

import org.junit.Assert.assertEquals
import org.junit.Test

class RideTemperatureAlertTest {
    private val thresholds = GaugeThresholds(85, 95)

    @Test fun warningAndCriticalStatesStartAtTheConfiguredThresholds() {
        assertEquals(RideAlertLevel.Normal, temperatureAlertLevel(84.9, thresholds))
        assertEquals(RideAlertLevel.Warning, temperatureAlertLevel(85.0, thresholds))
        assertEquals(RideAlertLevel.Warning, temperatureAlertLevel(94.9, thresholds))
        assertEquals(RideAlertLevel.Critical, temperatureAlertLevel(95.0, thresholds))
    }

    @Test fun absentReadingsAndDisabledThresholdsDoNotRaiseAnAlert() {
        assertEquals(RideAlertLevel.Normal, temperatureAlertLevel(null, thresholds))
        assertEquals(RideAlertLevel.Normal, temperatureAlertLevel(Double.NaN, thresholds))
        assertEquals(RideAlertLevel.Normal, temperatureAlertLevel(105.0, null))
    }
}
