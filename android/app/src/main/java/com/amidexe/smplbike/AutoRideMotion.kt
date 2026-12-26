package com.amidexe.smplbike

import kotlin.math.abs

internal class AutoRideMotion {
    private data class Sample(val timeMs: Long, val meters: Double)
    private var first: Sample? = null
    private var previous: Sample? = null
    private var stoppedSince: Long? = null
    private var suppressedUntil = 0L

    fun resetEvidence() {
        first = null
        previous = null
        stoppedSince = null
    }

    fun suppress(now: Long) {
        resetEvidence()
        suppressedUntil = now + 120_000
    }

    fun clearSuppression() {
        resetEvidence()
        suppressedUntil = 0
    }

    fun observe(now: Long, speedKmh: Double?, sessionMeters: Double?): Boolean {
        val speed = speedKmh?.takeIf(Double::isFinite)?.let(::abs)
        if (now < suppressedUntil) {
            stoppedSince = if (speed != null && speed < 1.0) stoppedSince ?: now else null
            if (stoppedSince?.let { now - it >= 4_000 } == true) suppressedUntil = 0L
            return false
        }
        if (speed == null || speed < 5.0 || sessionMeters == null || !sessionMeters.isFinite() || sessionMeters < 0) {
            resetEvidence()
            return false
        }
        val sample = Sample(now, sessionMeters)
        val last = previous
        if (last == null || now - last.timeMs !in 1L..2_500L || sessionMeters < last.meters) first = sample
        previous = sample
        val start = checkNotNull(first)
        return now - start.timeMs >= 5_000 && sessionMeters - start.meters >= 8.0
    }
}

internal class AutoRideWaitWindow(private val startedMs: Long) {
    var deadlineMs = startedMs + WAIT_MS
        private set

    fun connected(now: Long) {
        deadlineMs = (now + WAIT_MS).coerceAtMost(startedMs + 2 * WAIT_MS)
    }

    private companion object {
        const val WAIT_MS = 90_000L
    }
}
