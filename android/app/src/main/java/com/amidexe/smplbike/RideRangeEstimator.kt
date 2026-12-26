package com.amidexe.smplbike

/**
 * Estimates assisted range from the most recent measured distance and net energy.
 * VESC counters remain the initial estimate until the window has enough samples.
 */
internal class RideRangeEstimator(private val freshnessMs: Long) {
    private val recent = ConsumptionWindow()
    private val byProfile = mutableMapOf<RideMode, ConsumptionWindow>()
    private var previous: Reading? = null
    private var contiguous = false

    fun observe(sample: Telemetry, nowMs: Long, profile: RideMode?): Double? {
        val current = Reading.from(sample, nowMs, profile)
        val prior = previous
        if (current != null && prior != null) {
            if (current.resets(prior)) {
                reset()
            } else if (contiguous && nowMs - prior.timeMs in 1..freshnessMs) {
                val distance = current.meters - prior.meters
                val discharge = current.usedWh - prior.usedWh
                val recovered = current.recoveredWh - prior.recoveredWh
                if (distance > 0.0 && discharge > 0.0) {
                    val netWh = discharge - recovered
                    recent.add(distance, netWh)
                    if (profile != null && profile == prior.profile) {
                        byProfile.getOrPut(profile, ::ConsumptionWindow).add(distance, netWh)
                    }
                }
            }
        }
        if (current != null) previous = current
        contiguous = current != null
        return estimate(sample, profile)
    }

    fun estimate(sample: Telemetry, profile: RideMode?): Double? {
        val energy = sample.batteryRemainingWh?.takeIf { it.isFinite() && it >= 0.0 } ?: return null
        if (energy == 0.0) return 0.0
        val whPerKm = profile?.let { byProfile[it]?.whPerKm } ?: recent.whPerKm
            ?: VescRideMetrics.from(sample).takeIf {
                (sample.sessionMeters ?: 0.0) >= MIN_DISTANCE_M && (it.netWh ?: 0.0) >= MIN_ENERGY_WH
            }?.whPerKm
        return whPerKm?.takeIf { it.isFinite() && it > 0 }?.let { (energy / it * 1_000.0).takeIf(Double::isFinite) }
    }

    fun breakSegment() {
        contiguous = false
    }

    fun forgetProfile(mode: RideMode) {
        byProfile.remove(mode)
        // Energy measured across a change no longer belongs entirely to this profile.
        if (previous?.profile == mode) breakSegment()
    }

    fun reset() {
        recent.clear()
        byProfile.clear()
        previous = null
        breakSegment()
    }

    private data class Reading(
        val meters: Double, val usedWh: Double, val recoveredWh: Double,
        val timeMs: Long, val uptimeMs: Long?, val profile: RideMode?,
    ) {
        fun resets(prior: Reading) = meters < prior.meters || usedWh < prior.usedWh ||
            recoveredWh < prior.recoveredWh ||
            (uptimeMs != null && prior.uptimeMs != null && uptimeMs < prior.uptimeMs)

        companion object {
            fun from(sample: Telemetry, nowMs: Long, profile: RideMode?): Reading? {
                val meters = sample.sessionMeters?.takeIf { it.isFinite() && it >= 0.0 } ?: return null
                val used = sample.consumedWh?.takeIf { it.isFinite() && it >= 0.0 } ?: return null
                val recovered = sample.regeneratedWh?.takeIf { it.isFinite() && it >= 0.0 } ?: return null
                return Reading(meters, used, recovered, nowMs, sample.uptimeMs, profile)
            }
        }
    }

    private class ConsumptionWindow {
        private data class Segment(var meters: Double, var wh: Double)
        private val segments = ArrayDeque<Segment>()
        private var meters = 0.0
        private var wh = 0.0
        val whPerKm: Double?
            get() = if (meters >= MIN_DISTANCE_M && wh >= MIN_ENERGY_WH) wh * 1_000.0 / meters else null

        fun add(distance: Double, energy: Double) {
            // Group adjacent samples to keep the window bounded at walking speed.
            val tail = segments.lastOrNull()
            if (tail == null || tail.meters >= BUCKET_M) {
                segments.addLast(Segment(distance, energy))
            } else {
                tail.meters += distance
                tail.wh += energy
            }
            meters += distance
            wh += energy
            while (meters > WINDOW_M && segments.isNotEmpty()) {
                val first = segments.first()
                val excess = meters - WINDOW_M
                if (excess >= first.meters) {
                    segments.removeFirst()
                    meters -= first.meters
                    wh -= first.wh
                } else {
                    val removedWh = first.wh * excess / first.meters
                    first.meters -= excess
                    first.wh -= removedWh
                    meters = WINDOW_M
                    wh -= removedWh
                }
            }
        }

        fun clear() {
            segments.clear()
            meters = 0.0
            wh = 0.0
        }
    }

    private companion object {
        const val WINDOW_M = 1_500.0
        const val MIN_DISTANCE_M = 250.0
        const val MIN_ENERGY_WH = 1.0
        const val BUCKET_M = 15.0
    }
}
