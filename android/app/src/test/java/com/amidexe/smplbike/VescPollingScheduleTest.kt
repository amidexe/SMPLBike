package com.amidexe.smplbike

import org.junit.Assert.assertEquals
import org.junit.Test

class VescPollingScheduleTest {
    @Test fun liveTelemetryKeepsItsIntervalDuringLimitsReadback() {
        val requests = collect(VescPollMode.Ride, watchLimits = true, sendSupplemental = true)
        assertEquals((0L..12_000L step 250).toList(), requests.times(VescPollRequest.Telemetry))
        assertEquals(listOf(10_125L), requests.times(VescPollRequest.Limits))
        val pedalGaps = requests.times(VescPollRequest.Supplemental).zipWithNext { a, b -> b - a }
        assertEquals(setOf(250L, 500L), pedalGaps.toSet())
    }

    @Test fun idleWaitingKeepsMotionReadingsWithoutPedalOrLimitsTraffic() {
        val requests = collect(VescPollMode.Idle, watchLimits = false, sendSupplemental = false)
        assertEquals((0L..12_000L step 1_000).toList(), requests.times(VescPollRequest.Telemetry))
        assertEquals(requests.size, requests.times(VescPollRequest.Telemetry).size)
    }

    @Test fun noProfileWatchMeansNoLimitReadsWhileRecording() {
        val requests = collect(VescPollMode.Ride, watchLimits = false, sendSupplemental = true)
        assertEquals(emptyList<Long>(), requests.times(VescPollRequest.Limits))
        assertEquals((125L..12_000L step 250).toList(), requests.times(VescPollRequest.Supplemental))
    }

    @Test fun aBusyWriteDoesNotStarveAnOverdueSupplementalRequest() {
        val schedule = VescPollingSchedule().apply { reset(0) }
        val requests = mutableListOf<VescPollRequest>()
        // GATT is busy at the 125 ms tick, so no dispatch happens there.
        for (time in listOf(0L, 250L, 375L)) {
            schedule.dispatch(time, VescPollMode.Ride, live = true, watchLimits = false) {
                requests += it
                true
            }
        }
        assertEquals(listOf(VescPollRequest.Telemetry, VescPollRequest.Supplemental, VescPollRequest.Telemetry), requests)
    }

    @Test fun finishingAConfigExchangeReopensTelemetryImmediately() {
        val schedule = VescPollingSchedule().apply { reset(10_200) }
        val requests = mutableListOf<VescPollRequest>()
        schedule.dispatch(10_200, VescPollMode.Ride, live = true, watchLimits = true) {
            requests += it
            true
        }
        assertEquals(listOf(VescPollRequest.Telemetry), requests)
    }

    private fun collect(mode: VescPollMode, watchLimits: Boolean, sendSupplemental: Boolean) = buildList {
        val schedule = VescPollingSchedule().apply { reset(0) }
        for (time in 0L..12_000L step mode.tickMs) {
            schedule.dispatch(time, mode, live = true, watchLimits = watchLimits) { command ->
                if (command == VescPollRequest.Supplemental && !sendSupplemental) false else {
                    add(time to command)
                    true
                }
            }
        }
    }

    private fun List<Pair<Long, VescPollRequest>>.times(request: VescPollRequest) =
        filter { it.second == request }.map { it.first }
}
