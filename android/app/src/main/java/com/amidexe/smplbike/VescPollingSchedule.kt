package com.amidexe.smplbike

internal enum class VescPollMode(val tickMs: Long, val telemetryMs: Long) {
    Ride(125, 250), App(250, 500), Idle(500, 1_000),
}

internal enum class VescPollRequest { Telemetry, Supplemental, Limits }

internal class VescPollingSchedule {
    private var lastTelemetryMs: Long? = null
    private var nextSupplementalCheckMs = 0L
    private var lastLimitsRequestMs = 0L

    fun reset(now: Long) {
        lastTelemetryMs = null
        nextSupplementalCheckMs = now
        lastLimitsRequestMs = now
    }

    fun dispatch(
        now: Long,
        mode: VescPollMode,
        live: Boolean,
        watchLimits: Boolean,
        send: (VescPollRequest) -> Boolean,
    ) {
        val telemetryDueMs = lastTelemetryMs?.plus(mode.telemetryMs) ?: now
        fun checkSupplemental(): Boolean {
            if (!live || now < nextSupplementalCheckMs) return false
            nextSupplementalCheckMs = now + SUPPLEMENTAL_INTERVAL_MS
            return send(VescPollRequest.Supplemental)
        }

        if (now >= telemetryDueMs) {
            // After a busy GATT write, give an older supplemental request a chance to catch up.
            if (lastTelemetryMs != null && now - nextSupplementalCheckMs >= SUPPLEMENTAL_INTERVAL_MS &&
                checkSupplemental()
            ) return
            if (send(VescPollRequest.Telemetry)) lastTelemetryMs = now
        } else if (live && watchLimits && now - lastLimitsRequestMs >= LIMITS_INTERVAL_MS) {
            lastLimitsRequestMs = now
            send(VescPollRequest.Limits)
        } else {
            checkSupplemental()
        }
    }

    private companion object {
        const val SUPPLEMENTAL_INTERVAL_MS = 250L
        const val LIMITS_INTERVAL_MS = 10_000L
    }
}
