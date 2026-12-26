package com.amidexe.smplbike

internal enum class BatteryPack(val nominalVolts: Int, val cells: Int) {
    V36(36, 10), V48(48, 13), V60(60, 16);

    val label get() = t(R.string.battery_pack_voltage, nominalVolts)
    val chargedVolts get() = cells * 42 / 10.0

    // The VESC Tool Li-ion wizard scales both discharge thresholds by series count.
    fun template() = BatteryProfile(cutStart = cells * 34 / 10.0, cutEnd = cells * 31 / 10.0)
}

internal data class BatteryProfile(
    val cutStart: Double,
    val cutEnd: Double,
    val capacityAh: Double? = null,
    val dischargeAmps: Double? = null,
) {
    fun validFor(pack: BatteryPack): Boolean =
        cutEnd >= pack.cells * 3.0 && cutStart > cutEnd && cutStart < pack.chargedVolts &&
            batteryVoltageField(cutStart) > batteryVoltageField(cutEnd) &&
            batteryVoltageField(cutStart) < batteryVoltageField(pack.chargedVolts) &&
            listOfNotNull(capacityAh, dischargeAmps).all { it.toFloat().isFinite() && it.toFloat() > 0f }

    val complete get() = capacityAh != null && dischargeAmps != null

    fun sameSettings(other: BatteryProfile): Boolean =
        batteryVoltageField(cutStart) == batteryVoltageField(other.cutStart) &&
            batteryVoltageField(cutEnd) == batteryVoltageField(other.cutEnd) &&
            capacityAh?.toFloat() == other.capacityAh?.toFloat() &&
            dischargeAmps?.toFloat() == other.dischargeAmps?.toFloat()
}

internal fun batteryVoltageField(volts: Double): Short = kotlin.math.round(volts * 10).toInt().toShort()

internal enum class BatteryController(val wireName: String, val voltageLimit: Double) {
    Rev5("LUNA_M600_V2_Rev5", 60.0),
    Rev5_60V("LUNA_M600_V2_Rev5_60V", 72.0);
}

internal data class ControllerBattery(
    val controller: BatteryController,
    val uid: String?,
    val cells: Int,
    val profile: BatteryProfile,
    val minInput: Double,
    val maxInput: Double,
) {
    val compatibleVoltage get() = minOf(maxInput, controller.voltageLimit)
    val pack get() = BatteryPack.entries.firstOrNull { it.cells == cells }
}

internal enum class BatteryApplyStatus {
    Loading, Ready, Applying, Applied, Offline, Unsupported, InvalidProfile, VoltageLimit,
    MeasuredVoltage, CurrentLimit, StationaryRequired, Restored, Unconfirmed,
}

internal data class BatteryApplyResult(val status: BatteryApplyStatus, val battery: ControllerBattery? = null)
