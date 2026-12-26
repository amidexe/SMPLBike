package com.amidexe.smplbike

import kotlin.math.abs

internal data class RideSummary(
    val recordedMs: Long = 0,
    val movingMs: Long = 0,
    val meters: Double? = null,
    val maxSpeed: Double? = null,
    val averageSpeed: Double? = null,
    val startBattery: Double? = null,
    val endBattery: Double? = null,
    val consumedWh: Double? = null,
    val regeneratedWh: Double? = null,
    val peakBatteryWatts: Double? = null,
    val hasGaps: Boolean = false,
    val peakMotorC: Double? = null,
    val peakControllerC: Double? = null,
)

internal class RideStats(private val distanceReading: (Telemetry) -> Double? = Telemetry::sessionMeters) {
    private var previous: Telemetry? = null
    private var previousMs: Long = 0
    private var integratedMovingSpeed = 0.0
    var summary = RideSummary()
        private set

    fun observe(sample: Telemetry, nowMs: Long) {
        val prior = previous
        val elapsed = nowMs - previousMs
        val continuous = prior != null && elapsed in 1..SensorProfile.Vesc.staleAfterMs &&
            (sample.uptimeMs == null || prior.uptimeMs == null || sample.uptimeMs >= prior.uptimeMs)
        val moving = continuous && prior != null && abs(prior.speedKmh) > 0.0
        if (moving && prior != null) integratedMovingSpeed += abs(prior.speedKmh) * elapsed
        val movingMs = summary.movingMs + if (moving) elapsed else 0
        val netPower = sample.voltage * sample.batteryAmps
        summary = summary.copy(
            recordedMs = summary.recordedMs + if (continuous) elapsed else 0,
            movingMs = movingMs,
            meters = accumulate(summary.meters, distanceReading(sample), prior?.let(distanceReading), continuous),
            maxSpeed = maxOf(summary.maxSpeed ?: 0.0, abs(sample.speedKmh)),
            averageSpeed = if (movingMs > 0) integratedMovingSpeed / movingMs else null,
            startBattery = summary.startBattery ?: sample.batteryPercent,
            endBattery = sample.batteryPercent ?: summary.endBattery,
            consumedWh = accumulate(summary.consumedWh, sample.consumedWh, prior?.consumedWh, continuous),
            regeneratedWh = accumulate(summary.regeneratedWh, sample.regeneratedWh, prior?.regeneratedWh, continuous),
            peakBatteryWatts = maxOf(summary.peakBatteryWatts ?: 0.0, netPower),
            hasGaps = summary.hasGaps || (summary.maxSpeed != null && !continuous),
            peakMotorC = peakTemperature(summary.peakMotorC, sample.motorC),
            peakControllerC = peakTemperature(summary.peakControllerC, sample.controllerC),
        )
        previous = sample
        previousMs = nowMs
    }

    fun breakSegment() {
        previous = null
    }

    fun reset() {
        breakSegment()
        integratedMovingSpeed = 0.0
        summary = RideSummary()
    }

    private fun peakTemperature(previous: Double?, reading: Double?): Double? =
        reading?.takeIf(Double::isFinite)?.let { maxOf(previous ?: it, it) } ?: previous

    private fun accumulate(total: Double?, current: Double?, prior: Double?, continuous: Boolean): Double? {
        if (current == null) return total
        val delta = if (continuous && prior != null) (current - prior).coerceAtLeast(0.0) else 0.0
        return (total ?: 0.0) + delta
    }
}
