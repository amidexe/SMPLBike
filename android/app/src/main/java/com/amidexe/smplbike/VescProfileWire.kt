package com.amidexe.smplbike

import java.nio.ByteBuffer
import kotlin.math.abs
import kotlin.math.roundToInt

/** The signed VESC 6.06 layouts. Offsets include the one-byte command. */
internal object VescProfileWire {
    const val MOTOR_CONFIG = 14
    const val APP_CONFIG = 17
    const val SET_MOTOR_CONFIG = 13
    const val SET_APP_CONFIG = 16
    const val FIX_THROTTLE = 20
    const val DETECT_ENCODER = 27
    const val SET_TEMP_MOTOR = 48
    const val MOTOR_LIMITS = 91
    const val SET_TEMP_APP = 149
    const val ADC = 32

    private const val MOTOR_SIGNATURE = 788332866
    private const val APP_SIGNATURE = 2099347128
    private const val MOTOR_SIZE = 484
    private const val APP_SIZE = 279

    // VESC 6.06 confgenerator_serialize_mcconf, including the packet command byte.
    private const val DISCHARGE_CURRENT = 17
    private const val INPUT_MIN_VOLTAGE = 51
    private const val INPUT_MAX_VOLTAGE = 53
    private const val BATTERY_CUT_START = 55
    private const val BATTERY_CUT_END = 57
    private const val MOTOR_TYPE = 7
    private const val FOC_MOTOR = 2
    private const val ENCODER_INVERTED = 140
    private const val FOC_ENCODER_OFFSET = 141
    private const val FOC_ENCODER_RATIO = 145
    private const val FOC_SENSOR_MODE = 149
    private const val POSITION_ANGLE_DIVIDER = 368
    private const val POSITION_OFFSET = 374
    private const val SENSOR_PORT_MODE = 416
    private const val MOTOR_DIRECTION_INVERTED = 417
    private const val FOC_ENCODER_MODE = 1
    private const val MT6816_SENSOR_PORT = 7
    private const val BATTERY_TYPE = 457
    private const val BATTERY_CELLS = 458
    private const val BATTERY_CAPACITY = 459
    private const val LI_ION = 0

    private const val APP_KIND = 34
    private const val ADC_KIND = 91
    private const val ADC_FLOOR = 100
    private const val ADC_CEILING = 102
    private const val ADC_INVERTED = 113
    private const val CURVE = 123
    private const val PAS_KIND = 195
    private const val PAS_SCALE = 197
    // VESC 6.06 fields that belong to the destination controller or its current assist level.
    private val currentScales = 82..85
    private val encoderCalibration = ENCODER_INVERTED until FOC_SENSOR_MODE
    private val focOffsets = 280..303
    private val imuOffsets = 255..278

    private data class Scalar(val offset: Int, val scale: Int = 0)
    private val tuningFields = mapOf(
        RideTuning.ThrottleDeadband to Scalar(92),
        RideTuning.ThrottleStart to Scalar(96, 1000),
        RideTuning.ThrottleEnd to Scalar(98, 1000),
        RideTuning.ThrottleExpo to Scalar(115),
        RideTuning.BrakeExpo to Scalar(119),
        RideTuning.ThrottleRise to Scalar(124),
        RideTuning.ThrottleFall to Scalar(128),
        RideTuning.PasRise to Scalar(207, 100),
        RideTuning.PasFall to Scalar(209, 100),
    )

    fun supportsTuning(field: RideTuning) = field in tuningFields || field == RideTuning.MotorErpm

    data class Motor(val basePhaseAmps: Float, val maximumPower: Float, val maximumErpm: Float)

    fun motor(config: ByteArray): Motor? {
        if (!valid(config, MOTOR_CONFIG, MOTOR_SIZE, MOTOR_SIGNATURE)) return null
        val data = ByteBuffer.wrap(config)
        val motor = Motor(data.getFloat(9), data.getFloat(74), data.getFloat(37))
        return motor.takeIf {
            it.basePhaseAmps.isFinite() && it.basePhaseAmps > 0f && it.maximumPower.isFinite() &&
                it.maximumPower >= 0f && it.maximumErpm.isFinite() && it.maximumErpm > 0f
        }
    }

    data class RotorEncoder(val offsetDegrees: Double, private val rawPositionCorrection: Double?, private val reversed: Boolean) {
        // VESC reports the encoder position after applying both direction flags and the PID offset.
        fun angle(position: Double?): Double? {
            val correction = rawPositionCorrection ?: return null
            val adjusted = (position ?: return null) + correction
            return (if (reversed) -adjusted else adjusted).mod(360.0)
        }
    }

    fun mt6816Encoder(config: ByteArray): RotorEncoder? {
        if (!valid(config, MOTOR_CONFIG, MOTOR_SIZE, MOTOR_SIGNATURE) ||
            config[MOTOR_TYPE].toInt() != FOC_MOTOR ||
            config[FOC_SENSOR_MODE].toInt() != FOC_ENCODER_MODE ||
            config[SENSOR_PORT_MODE].toInt() != MT6816_SENSOR_PORT
        ) return null
        val data = ByteBuffer.wrap(config)
        val offset = data.getFloat(FOC_ENCODER_OFFSET).toDouble().takeIf { it in 0.0..360.0 } ?: return null
        val divider = data.getFloat(POSITION_ANGLE_DIVIDER)
        val correction = data.getFloat(POSITION_OFFSET).toDouble().takeIf { it.isFinite() && divider > 0.98f && divider < 1.02f }
        val reversed = (config[ENCODER_INVERTED].toInt() != 0) xor (config[MOTOR_DIRECTION_INVERTED].toInt() != 0)
        return RotorEncoder(offset, correction, reversed)
    }

    data class EncoderSettings(val offsetDegrees: Float, val ratio: Float, val inverted: Boolean)

    // COMM_DETECT_ENCODER takes milliamps and returns two values scaled by 1e6 and a direction flag.
    fun detectEncoderCommand(): ByteArray = ByteBuffer.allocate(5).put(DETECT_ENCODER.toByte()).putInt(10_000).array()

    fun detectedEncoder(packet: ByteArray): EncoderSettings? {
        if (packet.size != 10 || packet[0] != DETECT_ENCODER.toByte() || packet[9].toInt() !in 0..1) return null
        val data = ByteBuffer.wrap(packet)
        val offset = data.getInt(1) / 1_000_000f
        val ratio = data.getInt(5) / 1_000_000f
        if (offset !in 0f..360f || ratio <= 0f) return null
        return EncoderSettings(offset, ratio, packet[9] != 0.toByte())
    }

    fun encoderTarget(config: ByteArray, settings: EncoderSettings): ByteArray? {
        if (mt6816Encoder(config) == null) return null
        return config.copyOf().also {
            ByteBuffer.wrap(it).put(ENCODER_INVERTED, if (settings.inverted) 1 else 0)
                .putFloat(FOC_ENCODER_OFFSET, settings.offsetDegrees)
                .putFloat(FOC_ENCODER_RATIO, settings.ratio)
        }
    }

    fun encoderMatches(actual: ByteArray, expected: ByteArray): Boolean = mt6816Encoder(actual) != null &&
        (ENCODER_INVERTED until FOC_SENSOR_MODE).all { actual[it] == expected[it] }

    fun supportsApp(config: ByteArray) = valid(config, APP_CONFIG, APP_SIZE, APP_SIGNATURE) &&
        config[APP_KIND] == 10.toByte()

    fun validM600Import(config: ByteArray, app: ByteArray, battery: ControllerBattery): Boolean {
        val motor = motor(config) ?: return false
        val pack = battery.pack ?: return false
        if (mt6816Encoder(config) == null || config[279] != 1.toByte() || !supportsApp(app)) return false
        // Keep the BLE UART available after COMM_SET_APPCONF reconfigures the apps.
        if (app[22] != 1.toByte() || ByteBuffer.wrap(app).getInt(140) != 115_200) return false
        return motor.basePhaseAmps <= 100f && battery.profile.validFor(pack) &&
            pack.chargedVolts <= battery.compatibleVoltage && battery.profile.cutEnd >= battery.minInput &&
            checkNotNull(battery.profile.dischargeAmps) <= motor.basePhaseAmps &&
            app[ADC_KIND].toInt() in setOf(1, 8)
    }

    fun canReadM600ImportTarget(motor: ByteArray, app: ByteArray): Boolean =
        mt6816Encoder(motor) != null && valid(app, APP_CONFIG, APP_SIZE, APP_SIGNATURE)

    fun importedMotor(reference: ByteArray, current: ByteArray): ByteArray = reference.copyOf().apply {
        for (range in listOf(currentScales, encoderCalibration, focOffsets)) {
            current.copyInto(this, range.first, range.first, range.last + 1)
        }
    }

    fun importedApp(reference: ByteArray, current: ByteArray): ByteArray = reference.copyOf().apply {
        current.copyInto(this, imuOffsets.first, imuOffsets.first, imuOffsets.last + 1)
    }

    fun importedMotorMatches(actual: ByteArray, expected: ByteArray): Boolean =
        valid(actual, MOTOR_CONFIG, MOTOR_SIZE, MOTOR_SIGNATURE) && actual.indices.all { i ->
            i in currentScales || i in focOffsets || actual[i] == expected[i]
        }

    fun importedThrottleAtRest(app: ByteArray, releasedVolts: Double): Boolean {
        val data = ByteBuffer.wrap(app)
        val start = data.getShort(96) / 1000.0
        val end = data.getShort(98) / 1000.0
        val deadband = data.getFloat(92)
        if (start >= end || deadband !in 0f..<1f ||
            releasedVolts < data.getShort(ADC_FLOOR) / 1000.0 || releasedVolts > data.getShort(ADC_CEILING) / 1000.0
        ) return false
        val level = ((releasedVolts - start) / (end - start)).coerceIn(0.0, 1.0)
        return (if (app[ADC_INVERTED] != 0.toByte()) 1.0 - level else level) <= deadband
    }

    fun activeProfile(config: ByteArray, motor: Motor, limits: ByteArray): RideProfile? {
        if (!supportsApp(config) || !validLimits(limits)) return null
        val data = ByteBuffer.wrap(config)
        val currentLimits = ByteBuffer.wrap(limits)
        val phase = motor.basePhaseAmps * currentLimits.getFloat(5)
        return RideProfile(
            motorAmps = phase.toDouble().takeIf { it > 0.0 },
            pedalAmps = if (config[PAS_KIND] != 0.toByte() && phase > 0) {
                (phase * data.getShort(PAS_SCALE) / 1000.0).takeIf { it >= 0.0 }
            } else null,
            watts = currentLimits.getFloat(29).roundToInt().takeIf { it > 0 },
            tuning = tuningFields.mapValues { (_, field) ->
                if (field.scale == 0) data.getFloat(field.offset).toDouble()
                else data.getShort(field.offset).toDouble() / field.scale
            } + (RideTuning.MotorErpm to currentLimits.getFloat(13).toDouble()),
            throttleCurve = ThrottleCurve.entries.getOrNull(config[CURVE].toInt()),
        )
    }

    fun lunaConfiguredProfile(app: ByteArray, motorConfig: ByteArray, limits: ByteArray): RideProfile? {
        val motor = motor(motorConfig) ?: return null
        val active = activeProfile(app, motor, limits) ?: return null
        val phase = motor.basePhaseAmps.toDouble()
        return active.copy(
            motorAmps = phase,
            pedalAmps = phase * ByteBuffer.wrap(app).getShort(PAS_SCALE) / 1000.0,
            watts = motor.maximumPower.roundToInt(),
            tuning = active.tuning + (RideTuning.FieldWeakening to ByteBuffer.wrap(motorConfig).getFloat(311).toDouble()),
        )
    }

    fun lunaMotorTarget(config: ByteArray, profile: RideProfile): ByteArray? {
        if (motor(config) == null) return null
        val current = profile.motorAmps?.takeIf { it in 20.0..100.0 } ?: return null
        val watts = profile.watts?.takeIf { it in 0..2500 } ?: return null
        val weakening = profile.tuning[RideTuning.FieldWeakening]?.takeIf { it in 0.0..7.0 } ?: return null
        return config.copyOf().also {
            ByteBuffer.wrap(it).putFloat(9, current.toFloat()).putFloat(74, watts.toFloat())
                .putFloat(311, weakening.toFloat())
        }
    }

    fun lunaMotorMatches(actual: ByteArray, expected: ByteArray): Boolean {
        if (motor(actual) == null) return false
        return listOf(9, 74, 311).all { offset ->
            ByteBuffer.wrap(actual).getFloat(offset) == ByteBuffer.wrap(expected).getFloat(offset)
        }
    }

    fun lunaAppTarget(config: ByteArray, mode: RideMode, profile: RideProfile): ByteArray? {
        val phase = profile.motorAmps ?: return null
        val pasRise = profile.tuning[RideTuning.PasRise]?.takeIf { it in 0.3..1.5 } ?: return null
        if (profile.tuning[RideTuning.ThrottleRise]?.let { it in 0.3..3.0 } != true ||
            profile.tuning[RideTuning.ThrottleExpo]?.let { it in -5.0..0.0 } != true
        ) return null
        return appTarget(config, profile.copy(
            tuning = profile.tuning.filterKeys {
                it == RideTuning.ThrottleRise || it == RideTuning.ThrottleExpo || it == RideTuning.PasRise
            } + (RideTuning.PasFall to mode.pasFall(pasRise)),
        ), phase)
    }

    fun matchingLunaMode(motorConfig: ByteArray, appConfig: ByteArray, profiles: Map<RideMode, RideProfile>): RideMode? =
        RideMode.entries.filter { mode ->
            val profile = profiles.getValue(mode)
            if (!profile.isValid()) return@filter false
            val desiredMotor = lunaMotorTarget(motorConfig, profile) ?: return@filter false
            val desiredApp = lunaAppTarget(appConfig, mode, profile) ?: return@filter false
            lunaMotorMatches(motorConfig, desiredMotor) && appConfig.contentEquals(desiredApp)
        }.singleOrNull()

    fun battery(config: ByteArray, controller: BatteryController, uid: String?): ControllerBattery? {
        if (!valid(config, MOTOR_CONFIG, MOTOR_SIZE, MOTOR_SIGNATURE) || config[BATTERY_TYPE].toInt() != LI_ION) return null
        val data = ByteBuffer.wrap(config)
        val cells = config[BATTERY_CELLS].toInt() and 0xff
        val capacity = data.getFloat(BATTERY_CAPACITY).toDouble()
        val discharge = data.getFloat(DISCHARGE_CURRENT).toDouble()
        val minInput = data.getShort(INPUT_MIN_VOLTAGE) / 10.0
        val maxInput = data.getShort(INPUT_MAX_VOLTAGE) / 10.0
        if (cells == 0 || minInput < 0 || maxInput <= minInput ||
            !capacity.isFinite() || capacity <= 0 || !discharge.isFinite() || discharge < 0
        ) return null
        return ControllerBattery(controller, uid, cells, BatteryProfile(
            cutStart = data.getShort(BATTERY_CUT_START) / 10.0,
            cutEnd = data.getShort(BATTERY_CUT_END) / 10.0,
            capacityAh = capacity,
            dischargeAmps = discharge,
        ), minInput, maxInput)
    }

    fun batteryTarget(config: ByteArray, pack: BatteryPack, profile: BatteryProfile): ByteArray {
        return config.copyOf().also {
            ByteBuffer.wrap(it)
                .putFloat(DISCHARGE_CURRENT, checkNotNull(profile.dischargeAmps).toFloat())
                .putShort(BATTERY_CUT_START, batteryVoltageField(profile.cutStart))
                .putShort(BATTERY_CUT_END, batteryVoltageField(profile.cutEnd))
                .put(BATTERY_CELLS, pack.cells.toByte())
                .putFloat(BATTERY_CAPACITY, checkNotNull(profile.capacityAh).toFloat())
        }
    }

    fun batteryMatches(actual: ByteArray, expected: ByteArray): Boolean =
        valid(actual, MOTOR_CONFIG, MOTOR_SIZE, MOTOR_SIGNATURE) && lunaMotorMatches(actual, expected) &&
            sequenceOf(DISCHARGE_CURRENT..24, INPUT_MIN_VOLTAGE..62, BATTERY_TYPE..462).all { range ->
                range.all { actual[it] == expected[it] }
            }

    fun configCommand(config: ByteArray, command: Int) = config.copyOf().also { it[0] = command.toByte() }

    fun appTarget(config: ByteArray, profile: RideProfile, phase: Double): ByteArray? {
        if (!supportsApp(config)) return null
        if ((profile.pasScale != null || profile.pedalAmps != null || RideTuning.PasRise in profile.tuning ||
                RideTuning.PasFall in profile.tuning) && config[PAS_KIND] == 0.toByte()
        ) return null
        if ((profile.throttleCurve != null || profile.tuning.keys.any { it.name.startsWith("Throttle") ||
                it == RideTuning.BrakeExpo }) && config[ADC_KIND] == 0.toByte()
        ) return null
        val target = config.copyOf()
        val data = ByteBuffer.wrap(target)
        val requestedScale = profile.pasScale ?: profile.pedalAmps?.let { amps ->
            if (phase == 0.0 && amps == 0.0) 0.0 else amps / phase
        }
        requestedScale?.let { scale ->
            if (scale !in 0.0..1.0) return null
            data.putShort(PAS_SCALE, (scale * 1000).roundToInt().toShort())
        }
        for ((kind, number) in profile.tuning) {
            val field = tuningFields[kind] ?: continue
            if (number !in kind.minimumForEditor..kind.maximumForEditor) return null
            if (field.scale == 0) data.putFloat(field.offset, number.toFloat())
            else data.putShort(field.offset, (number * field.scale).roundToInt().toShort())
        }
        profile.throttleCurve?.let { target[CURVE] = it.ordinal.toByte() }
        if (RideTuning.ThrottleStart in profile.tuning || RideTuning.ThrottleEnd in profile.tuning) {
            val start = data.getShort(96)
            val end = data.getShort(98)
            if (start >= end || start < data.getShort(ADC_FLOOR) || end > data.getShort(ADC_CEILING)) return null
        }
        return target
    }

    fun throttleCalibrationSafe(before: ByteArray, after: ByteArray, releasedVolts: Double): Boolean {
        val old = ByteBuffer.wrap(before)
        val next = ByteBuffer.wrap(after)
        val start = next.getShort(96)
        val end = next.getShort(98)
        if (old.getShort(96) == start && old.getShort(98) == end) return true
        // ADC current, without reverse, optionally with a separate brake channel.
        if (after[ADC_KIND].toInt() !in setOf(1, 8)) return false
        return if (after[ADC_INVERTED] == 0.toByte()) releasedVolts <= start / 1000.0
        else releasedVolts >= end / 1000.0
    }

    fun motorTarget(limits: ByteArray, motor: Motor, ceiling: Motor, profile: RideProfile): ByteArray? {
        if (!validLimits(limits)) return null
        val target = limits.copyOf()
        val data = ByteBuffer.wrap(target)
        profile.motorAmps?.let {
            if (it > motor.basePhaseAmps) return null
            data.putFloat(5, (it / motor.basePhaseAmps).toFloat())
        }
        profile.watts?.let {
            if (it > ceiling.maximumPower) return null
            data.putFloat(29, it.toFloat())
        }
        profile.tuning[RideTuning.MotorErpm]?.let {
            if (it <= 0.0 || it > ceiling.maximumErpm) return null
            data.putFloat(13, it.toFloat())
        }
        return target
    }

    fun effectivePhase(target: ByteArray, motor: Motor): Double =
        motor.basePhaseAmps.toDouble() * ByteBuffer.wrap(target).getFloat(5)

    fun appCommand(target: ByteArray) = target.copyOf().also { it[0] = SET_TEMP_APP.toByte() }

    fun motorCommand(target: ByteArray): ByteArray =
        byteArrayOf(SET_TEMP_MOTOR.toByte(), 0, 0, 1, 0) + target.copyOfRange(1, 41)

    fun verifiedLimits(actual: ByteArray, desired: ByteArray, ignoreAssistScale: Boolean = false): Boolean {
        if (!validLimits(actual) || !validLimits(desired)) return false
        val a = ByteBuffer.wrap(actual)
        val b = ByteBuffer.wrap(desired)
        return (1..37 step 4).all {
            // Luna's display updates current max scale when it applies the PAS level.
            (ignoreAssistScale && it == 5) ||
                abs(a.getFloat(it) - b.getFloat(it)) <= maxOf(0.0002f, abs(b.getFloat(it)) * 0.0001f)
        }
    }

    fun validLimits(data: ByteArray): Boolean {
        if (data.size < 41 || data[0] != MOTOR_LIMITS.toByte()) return false
        val packet = ByteBuffer.wrap(data)
        return (1..37 step 4).all { packet.getFloat(it).isFinite() } &&
            packet.getFloat(1) in 0f..1f && packet.getFloat(5) in 0f..1f &&
            packet.getFloat(13) > 0f && packet.getFloat(29) >= 0f && packet.getFloat(37) >= 0f
    }

    private fun valid(data: ByteArray, command: Int, size: Int, signature: Int) =
        data.size == size && data[0] == command.toByte() && ByteBuffer.wrap(data).getInt(1) == signature
}
