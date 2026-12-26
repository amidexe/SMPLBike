package com.amidexe.smplbike

import kotlin.math.roundToInt

internal data class DemoRideFrame(
    val telemetry: Telemetry,
    val pulse: Int,
    val summary: RideSummary,
    val pedaling: LivePedaling,
)

internal class DemoRideSession {
    private data class Waypoint(
        val second: Int,
        val speed: Double,
        val amps: Double,
        val pulse: Int,
        val cadence: Double,
        val torqueCounts: Int,
    )

    private val route = listOf(
        Waypoint(0, 0.0, 0.0, 98, 0.0, 750),
        Waypoint(3, 14.0, 12.0, 105, 58.0, 1200),
        Waypoint(7, 30.0, 15.0, 128, 86.0, 1100),
        Waypoint(14, 27.0, 6.0, 136, 79.0, 1020),
        Waypoint(22, 16.0, 21.0, 158, 64.0, 1560),
        Waypoint(28, 20.0, 17.0, 167, 73.0, 1390),
        Waypoint(34, 38.0, 0.0, 145, 0.0, 750),
        Waypoint(42, 0.0, 0.0, 116, 0.0, 750),
        Waypoint(46, 0.0, 0.0, 98, 0.0, 750),
    )
    private val stats = RideStats()
    private val riderPower = RiderPowerEstimate()
    private var lastElapsedMs = 0L
    private var meters = 0.0
    private var consumedWh = 0.0
    private var consumedAh = 0.0
    private var motorC = 41.0
    private var controllerC = 35.0

    fun advance(elapsedMs: Long, profile: RideProfile): DemoRideFrame {
        val second = (elapsedMs % (route.last().second * 1000L)) / 1000.0
        val end = route.indexOfFirst { it.second > second }
        val start = route[end - 1]
        val next = route[end]
        val part = (second - start.second) / (next.second - start.second)
        val speed = start.speed + (next.speed - start.speed) * part
        val demand = start.amps + (next.amps - start.amps) * part
        val nominalVoltage = 39.4
        val amps = minOf(
            demand * (profile.pedalAmps ?: 60.0) / 60.0,
            (profile.motorAmps ?: 70.0) / 1.9,
            (profile.watts ?: 2000) / nominalVoltage,
        )
        val pulse = (start.pulse + (next.pulse - start.pulse) * part).roundToInt()
        val cadence = start.cadence + (next.cadence - start.cadence) * part
        val torque = (start.torqueCounts + (next.torqueCounts - start.torqueCounts) * part).roundToInt()
        val pedaling = checkNotNull(riderPower.sample(RawPedals(torque, cadence, fresh = true), elapsedMs, calibrated = true))
        val dt = (elapsedMs - lastElapsedMs).coerceIn(0L, 1000L) / 1000.0
        lastElapsedMs = elapsedMs
        val voltage = nominalVoltage - amps * 0.055
        val wh = amps * voltage * dt / 3600
        meters += speed / 3.6 * dt
        consumedWh += wh
        consumedAh += amps * dt / 3600
        val battery = (82.0 - consumedWh / 5.0).coerceIn(0.0, 100.0)
        motorC += (37.0 + amps.coerceAtLeast(0.0) * 3.8 - motorC) * dt * 0.075
        controllerC += (31.0 + amps.coerceAtLeast(0.0) * 1.6 - controllerC) * dt * 0.04
        val telemetry = Telemetry(
            speedKmh = speed,
            motorC = motorC,
            controllerC = controllerC,
            voltage = voltage,
            batteryPercent = battery,
            batteryAmps = amps,
            motorAmps = amps * 1.9,
            sessionMeters = meters,
            odometerMeters = 1_284_460L + meters.toLong(),
            uptimeMs = elapsedMs,
            consumedWh = consumedWh,
            regeneratedWh = 0.0,
            dutyPercent = if (amps > 0.0) speed / 45.0 * 100.0 else 0.0,
            motorErpm = if (amps > 0.0) (speed * 220).roundToInt() else 0,
            consumedAh = consumedAh,
            regeneratedAh = 0.0,
            batteryRemainingWh = battery * 5.0,
            faultCode = 0,
        )
        stats.observe(telemetry, elapsedMs)
        return DemoRideFrame(telemetry, pulse, stats.summary.copy(meters = meters), pedaling)
    }
}
