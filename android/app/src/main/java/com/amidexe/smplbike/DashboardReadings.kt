package com.amidexe.smplbike

internal enum class ReadingGroup(private val titleRes: Int) {
    Power(R.string.battery), Pulse(R.string.heart_rate), Ride(R.string.ride), Motor(R.string.motor);

    val title get() = t(titleRes)
}

internal enum class DashboardReading(
    private val labelRes: Int,
    val group: ReadingGroup,
    val initiallyVisible: Boolean = false,
) {
    Charge(R.string.battery_2, ReadingGroup.Power, true),
    PowerNow(R.string.current_power, ReadingGroup.Power, true),
    Voltage(R.string.voltage, ReadingGroup.Power, true),
    BatteryCurrent(R.string.battery_current, ReadingGroup.Power, true),
    EnergyLeft(R.string.remaining_energy, ReadingGroup.Power),
    EnergyUsed(R.string.energy_used_since_power_on, ReadingGroup.Power, true),
    DischargedAh(R.string.discharge_since_power_on, ReadingGroup.Power),
    Trip(R.string.my_ride, ReadingGroup.Ride, true),
    SessionRecorded(R.string.with_telemetry, ReadingGroup.Ride, true),
    SessionMoving(R.string.moving, ReadingGroup.Ride, true),
    ControllerTrip(R.string.distance_since_power_on, ReadingGroup.Ride),
    Odometer(R.string.total_odometer, ReadingGroup.Ride, true),
    Uptime(R.string.time_since_power_on, ReadingGroup.Ride, true),
    Efficiency(R.string.average_consumption, ReadingGroup.Ride, true),
    InstantConsumption(R.string.instant_consumption, ReadingGroup.Ride, true),
    EstimatedRange(R.string.estimated_range, ReadingGroup.Ride, true),
    NetEnergy(R.string.net_energy, ReadingGroup.Power, true),
    MotorTemp(R.string.motor_temperature, ReadingGroup.Motor, true),
    ControllerTemp(R.string.vesc_temperature, ReadingGroup.Motor, true),
    MotorCurrent(R.string.motor_phase_current, ReadingGroup.Motor, true),
    Duty(R.string.duty_cycle, ReadingGroup.Motor),
    MotorRpm(R.string.motor_speed, ReadingGroup.Motor),
    Fault(R.string.controller_fault, ReadingGroup.Motor),
    HeartRate(R.string.heart_rate, ReadingGroup.Pulse, true);

    val label get() = t(labelRes)


    val gaugeMetric: GaugeMetric?
        get() = when (this) {
            PowerNow -> GaugeMetric.Power
            MotorTemp -> GaugeMetric.Motor
            ControllerTemp -> GaugeMetric.Controller
            else -> null
        }

    fun reading(sample: Telemetry?, trip: Double?, summary: RideSummary): String = when (this) {
        Charge -> value(sample?.batteryPercent, "%", 0)
        PowerNow -> value(sample?.let { it.voltage * it.batteryAmps }, t(R.string.unit_w), 0)
        Voltage -> value(sample?.voltage, t(R.string.unit_v))
        BatteryCurrent -> value(sample?.batteryAmps, t(R.string.unit_a))
        EnergyLeft -> value(sample?.batteryRemainingWh, t(R.string.unit_wh))
        EnergyUsed -> value(sample?.consumedWh, t(R.string.unit_wh))
        DischargedAh -> value(sample?.consumedAh, t(R.string.unit_ah), 2)
        Trip -> distance(trip)
        SessionRecorded -> time(summary.recordedMs.takeIf { summary.maxSpeed != null })
        SessionMoving -> time(summary.movingMs.takeIf { summary.maxSpeed != null })
        ControllerTrip -> distance(sample?.sessionMeters)
        Odometer -> distance(sample?.odometerMeters?.toDouble(), 1)
        Uptime -> time(sample?.uptimeMs)
        Efficiency -> value(VescRideMetrics.from(sample).whPerKm, t(R.string.unit_wh_km))
        InstantConsumption -> value(VescRideMetrics.from(sample).instantaneousWhPerKm, t(R.string.unit_wh_km))
        EstimatedRange -> distance(VescRideMetrics.from(sample).rangeMetres, 1)
        NetEnergy -> value(VescRideMetrics.from(sample).netWh, t(R.string.unit_wh))
        MotorTemp -> value(sample?.motorC, "°C")
        ControllerTemp -> value(sample?.controllerC, "°C")
        MotorCurrent -> value(sample?.motorAmps, t(R.string.unit_a))
        Duty -> value(sample?.dutyPercent, "%")
        MotorRpm -> value(sample?.motorErpm?.toDouble(), "eRPM", 0)
        Fault -> when (val code = sample?.faultCode) {
            null -> "—"
            0 -> t(R.string.none)
            else -> t(R.string.code, code)
        }
        HeartRate -> "—"
    }
}
