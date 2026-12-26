package com.amidexe.smplbike

import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.withTimeoutOrNull
import java.nio.ByteBuffer
import kotlin.math.abs

internal enum class ProfileStatus {
    Offline, Loading, Ready, Unsupported, StationaryRequired, InvalidValues, Empty,
    Applying, Applied, Restored, Unconfirmed, Demo,
}

internal enum class EncoderCalibrationStage {
    Idle, Detecting, Measured, Saving, Saved, Unsupported, StationaryRequired, DetectionFailed, SaveUnconfirmed,
}

internal data class EncoderMeasurement(val controllerUid: String, val settings: VescProfileWire.EncoderSettings)

internal data class EncoderCalibration(
    val stage: EncoderCalibrationStage = EncoderCalibrationStage.Idle,
    val measurement: EncoderMeasurement? = null,
)

internal class VescProfileSession(
    private val transmitFrame: suspend (ByteArray) -> Boolean,
    private val packets: Channel<ByteArray>,
    private val motorCeiling: (VescProfileWire.Motor) -> VescProfileWire.Motor,
) {
    data class Snapshot(
        val app: ByteArray,
        val limits: ByteArray,
        val motor: VescProfileWire.Motor,
        val profile: RideProfile,
        val motorConfig: ByteArray,
    )

    var verifiedLuna: Snapshot? = null
        private set

    suspend fun snapshot(): Snapshot? {
        val motorConfig = read(VescProfileWire.MOTOR_CONFIG) ?: return null
        val motor = VescProfileWire.motor(motorConfig) ?: return null
        val limits = read(VescProfileWire.MOTOR_LIMITS) ?: return null
        val app = read(VescProfileWire.APP_CONFIG) ?: return null
        val profile = VescProfileWire.activeProfile(app, motor, limits) ?: return null
        motorCeiling(motor)
        return Snapshot(app, limits, motor, profile, motorConfig)
    }

    suspend fun setOdometer(meters: Long): ProfileStatus {
        if (meters !in 0..0xffffffffL) return ProfileStatus.InvalidValues
        val values = read(VescProtocol.VALUES_SETUP)?.let(VescProtocol::telemetry)
            ?: return ProfileStatus.Unsupported
        if (values.odometerMeters == null) return ProfileStatus.Unsupported
        if (values.speedKmh != 0.0 || values.motorErpm != 0) return ProfileStatus.StationaryRequired
        while (packets.tryReceive().isSuccess) Unit
        val setting = ByteBuffer.allocate(5).put(VescProtocol.SET_ODOMETER.toByte()).putInt(meters.toInt()).array()
        if (!transmitFrame(VescProtocol.frame(setting))) return ProfileStatus.Unconfirmed
        val result = read(VescProtocol.VALUES_SETUP)?.let(VescProtocol::telemetry)
        return if (result?.odometerMeters == meters) ProfileStatus.Applied else ProfileStatus.Unconfirmed
    }

    suspend fun readBattery(): ControllerBattery? = readBatteryConfig()?.first

    private suspend fun readBatteryConfig(): Pair<ControllerBattery, ByteArray>? {
        val version = read(0) ?: return null
        if (version.size < 4 || version[1] != 6.toByte() || version[2] != 6.toByte()) return null
        val end = version.indices.firstOrNull { it >= 3 && version[it] == 0.toByte() } ?: return null
        val hardware = version.decodeToString(3, end)
        val controller = BatteryController.entries.firstOrNull { it.wireName == hardware } ?: return null
        val uid = if (version.size >= end + 13) {
            version.copyOfRange(end + 1, end + 13).takeIf { bytes -> bytes.any { it != 0.toByte() } }
                ?.joinToString("") { "%02x".format(it) }
        } else null
        val config = read(VescProfileWire.MOTOR_CONFIG) ?: return null
        return (VescProfileWire.battery(config, controller, uid) ?: return null) to config
    }

    suspend fun applyBattery(
        pack: BatteryPack,
        profile: BatteryProfile,
        currentCeiling: (ControllerBattery) -> Double,
    ): BatteryApplyResult {
        if (!profile.complete || !profile.validFor(pack)) return BatteryApplyResult(BatteryApplyStatus.InvalidProfile)
        val (battery, previous) = readBatteryConfig() ?: return BatteryApplyResult(BatteryApplyStatus.Unsupported)
        fun stopped(status: BatteryApplyStatus) = BatteryApplyResult(status, battery)
        if (pack.chargedVolts > battery.compatibleVoltage) return stopped(BatteryApplyStatus.VoltageLimit)
        if (batteryVoltageField(profile.cutEnd) / 10.0 < battery.minInput) return stopped(BatteryApplyStatus.InvalidProfile)
        if (checkNotNull(profile.dischargeAmps).toFloat() > currentCeiling(battery).toFloat()) {
            return stopped(BatteryApplyStatus.CurrentLimit)
        }
        val stationary = stationaryReadings() ?: return stopped(BatteryApplyStatus.StationaryRequired)
        if (stationary.telemetry.voltage <= batteryVoltageField(profile.cutEnd) / 10.0 ||
            stationary.telemetry.voltage > minOf(battery.compatibleVoltage, pack.chargedVolts + 0.1)
        ) return stopped(BatteryApplyStatus.MeasuredVoltage)

        val target = VescProfileWire.batteryTarget(previous, pack, profile)
        if (target.contentEquals(previous)) return stopped(BatteryApplyStatus.Applied)
        val verified = writeMotorConfig(target, VescProfileWire::batteryMatches)
            ?.let { VescProfileWire.battery(it, battery.controller, battery.uid) }
        if (verified != null) return BatteryApplyResult(BatteryApplyStatus.Applied, verified)
        if (stationaryReadings() != null && writeMotorConfig(previous, VescProfileWire::batteryMatches) != null) {
            return stopped(BatteryApplyStatus.Restored)
        }
        return BatteryApplyResult(BatteryApplyStatus.Unconfirmed)
    }

    suspend fun readLunaProfile(): Snapshot? = if (isLunaRev5()) snapshot() else null

    private suspend fun isLunaRev5(): Boolean = lunaVersion() != null

    private suspend fun lunaVersion(): Pair<ByteArray, Int>? {
        val version = read(0) ?: return null
        val end = version.indices.firstOrNull { it >= 3 && version[it] == 0.toByte() }
            ?: return null
        if (version[1] != 6.toByte() || version[2] != 6.toByte() ||
            version.decodeToString(3, end) != BatteryController.Rev5.wireName
        ) return null
        return version to end + 1
    }

    private suspend fun encoderControllerUid(): String? {
        val (version, start) = lunaVersion() ?: return null
        return controllerUid(version, start)
    }

    private fun controllerUid(version: ByteArray, start: Int): String? {
        if (version.size < start + 12) return null
        val uid = version.copyOfRange(start, start + 12)
        return uid.takeIf { bytes -> bytes.any { it != 0.toByte() } }?.joinToString("") { "%02x".format(it) }
    }

    // FW_VERSION carries the controller UID, eight capability bytes and a NUL-terminated firmware name.
    private fun presetFirmwareName(version: ByteArray, uidStart: Int): String? {
        val first = uidStart + 12 + 8
        val last = (first until version.size).firstOrNull { version[it] == 0.toByte() } ?: return null
        return version.decodeToString(first, last)
    }

    suspend fun importM600Config(preset: M600ConfigPreset): M600ConfigStatus {
        val (version, uidStart) = lunaVersion() ?: return M600ConfigStatus.Unsupported
        val uid = controllerUid(version, uidStart) ?: return M600ConfigStatus.Unsupported
        if (!preset.supports(uid) || M600Release.fromFirmwareName(presetFirmwareName(version, uidStart)) != M600Release(0, 2, 1)) {
            return M600ConfigStatus.Unsupported
        }
        val motor = read(VescProfileWire.MOTOR_CONFIG) ?: return M600ConfigStatus.Unconfirmed
        val app = read(VescProfileWire.APP_CONFIG) ?: return M600ConfigStatus.Unconfirmed
        if (!VescProfileWire.canReadM600ImportTarget(motor, app)) return M600ConfigStatus.Unsupported

        val stationary = stationaryReadings(allowMotorOverTemperature = true) ?: return M600ConfigStatus.StationaryRequired
        val pack = checkNotNull(preset.battery.pack)
        if (stationary.telemetry.voltage <= preset.battery.profile.cutEnd || stationary.telemetry.voltage > pack.chargedVolts + 0.1) {
            return M600ConfigStatus.BatteryVoltage
        }
        val targetMotor = VescProfileWire.importedMotor(preset.motor, motor)
        val targetApp = VescProfileWire.importedApp(preset.app, app)
        if (!VescProfileWire.importedThrottleAtRest(targetApp, stationary.throttleVoltage)) return M600ConfigStatus.Throttle

        if (!VescProfileWire.importedMotorMatches(motor, targetMotor) &&
            writeMotorConfig(targetMotor, VescProfileWire::importedMotorMatches) == null
        ) return M600ConfigStatus.Unconfirmed
        if (!app.contentEquals(targetApp)) {
            val afterMotor = stationaryReadings(allowMotorOverTemperature = true) ?: return M600ConfigStatus.Unconfirmed
            if (!VescProfileWire.importedThrottleAtRest(targetApp, afterMotor.throttleVoltage) || writeLunaApp(targetApp) == null) {
                return M600ConfigStatus.Unconfirmed
            }
        }
        return M600ConfigStatus.Applied
    }

    suspend fun detectEncoder(): EncoderCalibration {
        val uid = encoderControllerUid() ?: return EncoderCalibration(EncoderCalibrationStage.Unsupported)
        val config = read(VescProfileWire.MOTOR_CONFIG)
        if (config?.let(VescProfileWire::mt6816Encoder) == null) return EncoderCalibration(EncoderCalibrationStage.Unsupported)
        if (stationaryReadings() == null) return EncoderCalibration(EncoderCalibrationStage.StationaryRequired)
        val settings = request(VescProfileWire.detectEncoderCommand(), VescProfileWire.DETECT_ENCODER, 75_000)
            ?.let(VescProfileWire::detectedEncoder)
        if (settings == null || stationaryReadings() == null) return EncoderCalibration(EncoderCalibrationStage.DetectionFailed)
        return EncoderCalibration(EncoderCalibrationStage.Measured, EncoderMeasurement(uid, settings))
    }

    suspend fun saveEncoder(measurement: EncoderMeasurement): EncoderCalibration {
        if (encoderControllerUid() != measurement.controllerUid) return EncoderCalibration(EncoderCalibrationStage.Unsupported)
        val config = read(VescProfileWire.MOTOR_CONFIG)
        val target = config?.let { VescProfileWire.encoderTarget(it, measurement.settings) }
            ?: return EncoderCalibration(EncoderCalibrationStage.Unsupported)
        if (stationaryReadings() == null) return EncoderCalibration(EncoderCalibrationStage.StationaryRequired, measurement)
        if (writeMotorConfig(target, VescProfileWire::encoderMatches) == null) {
            return EncoderCalibration(EncoderCalibrationStage.SaveUnconfirmed)
        }
        return EncoderCalibration(EncoderCalibrationStage.Saved, measurement)
    }

    suspend fun applyLuna(mode: RideMode, profile: RideProfile): ProfileStatus {
        verifiedLuna = null
        if (!isLunaRev5()) return ProfileStatus.Unsupported
        if (!profile.isValid()) return ProfileStatus.InvalidValues
        val old = snapshot() ?: return ProfileStatus.Unsupported
        val motor = VescProfileWire.lunaMotorTarget(old.motorConfig, profile) ?: return ProfileStatus.InvalidValues
        val app = VescProfileWire.lunaAppTarget(old.app, mode, profile) ?: return ProfileStatus.InvalidValues
        val actualMotor = writeLunaMotor(motor)
        if (actualMotor == null) {
            return restoreLuna(old, appWritten = false)
        }
        val actualApp = writeLunaApp(app)
        if (actualApp == null) {
            return restoreLuna(old, appWritten = true)
        }
        val fixed = if (profile.fixedThrottle == true) "fix_throttle 1" else "fix_throttle 0"
        val command = byteArrayOf(VescProfileWire.FIX_THROTTLE.toByte()) + fixed.encodeToByteArray() + byteArrayOf(0)
        // Luna's terminal command stores the hardware flag without a reply.
        if (!transmitFrame(VescProtocol.frame(command))) return ProfileStatus.Unconfirmed
        val limits = read(VescProfileWire.MOTOR_LIMITS) ?: return ProfileStatus.Unconfirmed
        val motorSettings = VescProfileWire.motor(actualMotor) ?: return ProfileStatus.Unconfirmed
        val active = VescProfileWire.activeProfile(actualApp, motorSettings, limits) ?: return ProfileStatus.Unconfirmed
        verifiedLuna = Snapshot(actualApp, limits, motorSettings, active, actualMotor)
        return ProfileStatus.Applied
    }

    private suspend fun writeLunaMotor(target: ByteArray): ByteArray? =
        writeMotorConfig(target, VescProfileWire::lunaMotorMatches)

    private suspend fun writeMotorConfig(target: ByteArray, matches: (ByteArray, ByteArray) -> Boolean): ByteArray? {
        request(VescProfileWire.configCommand(target, VescProfileWire.SET_MOTOR_CONFIG), VescProfileWire.SET_MOTOR_CONFIG, 4_500)
        return read(VescProfileWire.MOTOR_CONFIG)?.takeIf { matches(it, target) }
    }

    private suspend fun writeLunaApp(target: ByteArray): ByteArray? {
        request(VescProfileWire.configCommand(target, VescProfileWire.SET_APP_CONFIG), VescProfileWire.SET_APP_CONFIG, 4_500)
        return read(VescProfileWire.APP_CONFIG)?.takeIf { it.contentEquals(target) }
    }

    private suspend fun restoreLuna(snapshot: Snapshot, appWritten: Boolean): ProfileStatus {
        if (stationaryThrottleVoltage() == null || writeLunaMotor(snapshot.motorConfig) == null) {
            return ProfileStatus.Unconfirmed
        }
        if (appWritten && (stationaryThrottleVoltage() == null || writeLunaApp(snapshot.app) == null)) {
            return ProfileStatus.Unconfirmed
        }
        return ProfileStatus.Restored
    }

    suspend fun apply(profile: RideProfile): ProfileStatus {
        if (!profile.isValid() || profile.fixedThrottle != null ||
            profile.tuning.keys.any { !VescProfileWire.supportsTuning(it) }
        ) return ProfileStatus.InvalidValues
        if (profile == RideProfile(null, null, null)) return ProfileStatus.Empty
        val current = snapshot() ?: return ProfileStatus.Unsupported
        val motor = VescProfileWire.motorTarget(current.limits, current.motor, motorCeiling(current.motor), profile)
            ?: return ProfileStatus.InvalidValues
        val desiredApp = VescProfileWire.appTarget(current.app, profile, VescProfileWire.effectivePhase(motor, current.motor))
            ?: return ProfileStatus.InvalidValues
        val throttleVoltage = stationaryThrottleVoltage() ?: return ProfileStatus.StationaryRequired
        if (!VescProfileWire.throttleCalibrationSafe(current.app, desiredApp, throttleVoltage)) {
            return ProfileStatus.InvalidValues
        }
        val changeApp = !desiredApp.contentEquals(current.app)
        val changeMotor = !VescProfileWire.verifiedLimits(motor, current.limits)
        if (!changeApp && !changeMotor) return ProfileStatus.Applied
        if (changeApp && !applyApp(desiredApp)) return recover(current, app = true, motor = false)
        if (changeMotor) {
            if (stationaryThrottleVoltage() == null) return recover(current, app = changeApp, motor = false)
            if (!applyMotor(motor)) return recover(current, app = changeApp, motor = true)
        }
        return ProfileStatus.Applied
    }

    private suspend fun applyApp(target: ByteArray): Boolean {
        request(VescProfileWire.appCommand(target), VescProfileWire.SET_TEMP_APP)
        return read(VescProfileWire.APP_CONFIG)?.contentEquals(target) == true
    }

    private suspend fun applyMotor(target: ByteArray): Boolean {
        request(VescProfileWire.motorCommand(target), VescProfileWire.SET_TEMP_MOTOR)
        return read(VescProfileWire.MOTOR_LIMITS)?.let { VescProfileWire.verifiedLimits(it, target) } == true
    }

    private suspend fun recover(old: Snapshot, app: Boolean, motor: Boolean): ProfileStatus {
        if (!app && !motor) return ProfileStatus.StationaryRequired
        if (stationaryThrottleVoltage() == null) return ProfileStatus.Unconfirmed
        val motorRestored = !motor || applyMotor(old.limits)
        val appRestored = !app || (stationaryThrottleVoltage() != null && applyApp(old.app))
        return if (motorRestored && appRestored) ProfileStatus.Restored else ProfileStatus.Unconfirmed
    }

    private data class StationaryReadings(val throttleVoltage: Double, val telemetry: Telemetry)

    private suspend fun stationaryThrottleVoltage(): Double? = stationaryReadings()?.throttleVoltage

    private suspend fun stationaryReadings(allowMotorOverTemperature: Boolean = false): StationaryReadings? {
        val packet = read(VescProfileWire.ADC) ?: return null
        val adc = VescProtocol.adcThrottle(packet) ?: return null
        val voltage = VescProtocol.adcVoltages(packet)?.first ?: return null
        val values = read(VescProtocol.VALUES_SETUP)?.let(VescProtocol::telemetry) ?: return null
        return StationaryReadings(voltage, values).takeIf {
            adc in 0.0..0.02 && abs(values.speedKmh) < 0.5 && values.motorErpm == 0 &&
                (values.faultCode == 0 || allowMotorOverTemperature && values.faultCode == 6) && abs(values.motorAmps) < 1.0
        }
    }

    private suspend fun read(command: Int): ByteArray? = request(byteArrayOf(command.toByte()), command)

    private suspend fun request(payload: ByteArray, expected: Int, timeoutMs: Long = 1400): ByteArray? {
        while (packets.tryReceive().isSuccess) Unit
        if (!transmitFrame(VescProtocol.frame(payload))) return null
        return withTimeoutOrNull(timeoutMs) {
            var result = packets.receiveCatching().getOrNull()
            while (result != null && result.firstOrNull() != expected.toByte()) {
                result = packets.receiveCatching().getOrNull()
            }
            result
        }
    }
}

// Only the matching controller firmware can import a previously saved settings file.
private data class M600Release(val major: Int, val minor: Int, val patch: Int) {
    companion object {
        private val name = Regex("(?:SMPL M600|VeloAmigo|NWT|Northwest Trail) ([0-9]{1,3})\\.([0-9]{1,3})\\.([0-9]{1,3})")

        fun fromFirmwareName(value: String?): M600Release? = value?.let(name::matchEntire)?.let {
            M600Release(it.groupValues[1].toInt(), it.groupValues[2].toInt(), it.groupValues[3].toInt())
        }
    }
}
