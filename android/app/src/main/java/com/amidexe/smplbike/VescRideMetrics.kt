package com.amidexe.smplbike

import kotlin.math.abs

internal data class VescRideMetrics(
    val netWh: Double?,
    val whPerKm: Double?,
    val rangeMetres: Double?,
    val instantaneousWhPerKm: Double?,
) {
    companion object {
        fun from(sample: Telemetry?): VescRideMetrics {
            val used = sample?.consumedWh
            val recovered = sample?.regeneratedWh
            val net = if (used != null && recovered != null) used - recovered else null
            val kilometres = sample?.sessionMeters?.takeIf { it > 0 }?.div(1000)
            val average = if (net != null && kilometres != null) net / kilometres else null
            val range = sample?.batteryRemainingWh?.let { remaining ->
                when {
                    remaining == 0.0 -> 0.0
                    average != null && average > 0 -> (remaining / average * 1000).takeIf(Double::isFinite)
                    else -> null
                }
            }
            val instantaneous = sample?.takeIf { abs(it.speedKmh) >= 1.0 }
                ?.let { it.voltage * it.batteryAmps / abs(it.speedKmh) }
            return VescRideMetrics(net, average, range, instantaneous)
        }
    }
}
