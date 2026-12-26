package com.amidexe.smplbike

import android.content.SharedPreferences

internal enum class RideMode(private val labelRes: Int, val lunaName: String) {
    Eco(R.string.eco, "Street Legal"),
    Trail(R.string.trail, "Trail"),
    Turbo(R.string.turbo, "Ludicrous");

    val label get() = t(labelRes)

    fun lunaPreset(): RideProfile = when (this) {
        Eco -> luna(30.0, 20.0, 500, 0.9, 100.0, 0.8, 2.0)
        Trail -> luna(70.0, 60.0, 2000, 0.4, 100.0, 0.6, 7.0)
        Turbo -> luna(100.0, 90.0, 2500, 0.3, 95.0, 0.3, 7.0)
    }

    fun pasFall(rise: Double) = if (this == Turbo) rise / 8.0 + 0.15 else rise / 2.0

    private fun luna(throttleAmps: Double, pasAmps: Double, watts: Int, throttleResponse: Double,
                     linearity: Double, pasResponse: Double, fieldWeakening: Double): RideProfile =
        RideProfile(throttleAmps, pasAmps, watts, mapOf(
            RideTuning.ThrottleRise to throttleResponse,
            RideTuning.ThrottleExpo to (linearity - 100.0) / 20.0,
            RideTuning.PasRise to pasResponse,
            RideTuning.FieldWeakening to fieldWeakening,
        ), fixedThrottle = false)
}

internal enum class RideTuning(
    private val labelRes: Int,
    val minimum: Double? = 0.0,
    val maximumForEditor: Double = 10.0,
    val step: Double = 0.05,
) {
    FieldWeakening(R.string.field_weakening_current_a),
    MotorErpm(R.string.motor_speed_limit_erpm, 0.0, 150_000.0, 500.0),
    PasRise(R.string.pas_ramp_up_s),
    PasFall(R.string.pas_ramp_down_s),
    ThrottleRise(R.string.throttle_ramp_up_s),
    ThrottleFall(R.string.throttle_ramp_down_s),
    ThrottleExpo(R.string.vesc_throttle_exponential, null, 10.0, 0.1),
    BrakeExpo(R.string.vesc_brake_exponential, null, 10.0, 0.1),
    ThrottleDeadband(R.string.throttle_deadband_0_1, 0.0, 1.0, 0.01),
    ThrottleStart(R.string.throttle_start_voltage_v, 0.0, 3.3, 0.01),
    ThrottleEnd(R.string.full_throttle_voltage_v, 0.0, 3.3, 0.01);

    val label get() = t(labelRes)
    val minimumForEditor get() = minimum ?: -10.0
}

internal enum class ThrottleCurve(private val labelRes: Int) {
    Exponential(R.string.exponential), Natural(R.string.natural), Polynomial(R.string.polynomial);

    val label get() = t(labelRes)
}

internal data class RideProfile(
    val motorAmps: Double?,
    val pedalAmps: Double?,
    val watts: Int?,
    val tuning: Map<RideTuning, Double> = emptyMap(),
    val throttleCurve: ThrottleCurve? = null,
    val fixedThrottle: Boolean? = null,
    val pasScale: Double? = null,
) {
    fun isValid(): Boolean = (motorAmps == null || motorAmps.isFinite() && motorAmps > 0) &&
        (pedalAmps == null || pedalAmps.isFinite() && pedalAmps >= 0 && (motorAmps == null || pedalAmps <= motorAmps)) &&
        (pasScale == null || pedalAmps == null && pasScale in 0.0..1.0) &&
        (watts == null || watts >= 0) &&
        tuning.all { (field, value) -> value.isFinite() && (field.minimum == null || value >= field.minimum) } &&
        (tuning[RideTuning.ThrottleDeadband] ?: 0.0) <= 1.0 &&
        (tuning[RideTuning.ThrottleStart] ?: 0.0) < (tuning[RideTuning.ThrottleEnd] ?: Double.POSITIVE_INFINITY)
}

internal enum class BatterySetting(private val labelRes: Int, val savedValue: Double) {
    Capacity(R.string.capacity_ah, 14.5),
    Discharge(R.string.battery_discharge_limit_a, 25.0),
    Regen(R.string.battery_regeneration_limit_a, 0.0),
    CutStart(R.string.power_reduction_starts_v, 34.0),
    CutEnd(R.string.final_cutoff_v, 31.0),
    MaxInput(R.string.controller_overvoltage_threshold_v, 60.0);

    val label get() = t(labelRes)
}

internal fun validBatterySettings(values: Map<BatterySetting, Double>): Boolean =
    BatterySetting.entries.all { field ->
        val value = values[field] ?: return@all false
        value.isFinite() && if (field == BatterySetting.Regen) value >= 0 else value > 0
    } && values.getValue(BatterySetting.CutEnd) < values.getValue(BatterySetting.CutStart) &&
        values.getValue(BatterySetting.CutStart) < values.getValue(BatterySetting.MaxInput)

internal class RideProfiles(private val preferences: SharedPreferences) {
    fun selected(): RideMode? =
        RideMode.entries.firstOrNull { it.name == preferences.getString("ride-mode", null) }

    fun select(mode: RideMode) {
        preferences.edit().putString("ride-mode", mode.name).apply()
    }

    fun hasSaved(mode: RideMode) = preferences.contains("ride-profile:${mode.name}:motor")

    fun read(mode: RideMode): RideProfile {
        val key = "ride-profile:${mode.name}"
        val preset = mode.lunaPreset()
        val motor = preferences.getString("$key:motor", null)?.toDoubleOrNull() ?: preset.motorAmps
        val storedScale = preferences.getString("$key:pas-scale", null)?.toDoubleOrNull()
        val storedPas = preferences.getString("$key:pas", null)?.toDoubleOrNull()
        return preset.copy(
            motorAmps = motor,
            pedalAmps = (storedPas ?: storedScale?.let { scale -> motor?.times(scale) } ?: preset.pedalAmps)
                ?.coerceAtMost(motor ?: Double.POSITIVE_INFINITY),
            watts = preferences.getString("$key:watts", null)?.toIntOrNull() ?: preset.watts,
            tuning = preset.tuning.mapValues { (field, baseline) ->
                preferences.getString("$key:${field.name}", null)?.toDoubleOrNull() ?: baseline
            },
            fixedThrottle = preferences.getString("$key:fixed-throttle", null)?.toBooleanStrictOrNull()
                ?: preset.fixedThrottle,
        )
    }

    fun save(mode: RideMode, values: RideProfile) {
        require(values.isValid())
        val key = "ride-profile:${mode.name}"
        preferences.edit()
            .putString("$key:motor", values.motorAmps?.toString())
            .putString("$key:pas", values.pedalAmps?.toString())
            .putString("$key:pas-scale", values.pasScale?.toString())
            .putString("$key:watts", values.watts?.toString())
            .putString("$key:curve", values.throttleCurve?.name)
            .putString("$key:fixed-throttle", values.fixedThrottle?.toString())
            .also { edit ->
                RideTuning.entries.forEach { field -> edit.putString("$key:${field.name}", values.tuning[field]?.toString()) }
            }
            .apply()
    }

    fun readBattery() = BatterySetting.entries.associateWith { field ->
        preferences.getString("battery:36v:${field.name}", null)?.toDoubleOrNull() ?: field.savedValue
    }

    fun saveBattery(values: Map<BatterySetting, Double>) {
        require(validBatterySettings(values))
        preferences.edit().also { edit ->
            values.forEach { (field, number) -> edit.putString("battery:36v:${field.name}", number.toString()) }
        }.apply()
    }

    fun savedBatteryProfile(pack: BatteryPack): BatteryProfile? {
        val key = "battery-profile:${pack.name}"
        val cutStart = preferences.getString("$key:cut-start", null)?.toDoubleOrNull() ?: return null
        val cutEnd = preferences.getString("$key:cut-end", null)?.toDoubleOrNull() ?: return null
        return BatteryProfile(cutStart, cutEnd,
            preferences.getString("$key:capacity", null)?.toDoubleOrNull(),
            preferences.getString("$key:discharge", null)?.toDoubleOrNull(),
        ).takeIf { it.validFor(pack) }
    }

    fun saveBatteryProfile(pack: BatteryPack, profile: BatteryProfile) {
        require(profile.validFor(pack))
        val key = "battery-profile:${pack.name}"
        preferences.edit()
            .putString("$key:cut-start", profile.cutStart.toString())
            .putString("$key:cut-end", profile.cutEnd.toString())
            .putString("$key:capacity", profile.capacityAh?.toString())
            .putString("$key:discharge", profile.dischargeAmps?.toString())
            .apply()
    }
}
