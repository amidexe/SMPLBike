package com.amidexe.smplbike

import java.nio.ByteBuffer
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class VescProfileSessionTest {
    private class Controller(
        private val moving: Boolean = false,
        private val refuseFirstMotorWrite: Boolean = false,
        private val unsupported: Boolean = false,
        private val hardware: BatteryController = BatteryController.Rev5,
        private val inputLimit: Int = 600,
        private val busVoltage: Int = 395,
        private val batteryType: Byte = 0,
        private val corruptBatteryWrites: Int = 0,
    ) {
        val writes = mutableListOf<Int>()
        val requests = mutableListOf<Int>()
        var throttleHeld = false
        var uidSeed = 1
        var detectedOffset = 117_500_000
        var ignoreEncoderWrite = false
        var ignoreAppWrite = false
        var hardwareName = hardware.wireName
        var firmwareName = ""
        var faultCode = 0.toByte()
        var throttleMicrovolts = 510_000
        val replies = Channel<ByteArray>(32)
        var app = ByteBuffer.allocate(279).put(17).putInt(if (unsupported) 0 else 2099347128).apply {
            put(34, 10)
            put(91, 8)
            putShort(96, 520)
            putShort(98, 2800)
            putShort(102, 3000)
            put(195, 2)
            putShort(197, 900)
            putShort(207, 30)
        }.array()
            private set
        var limits = ByteBuffer.allocate(50).put(91).apply {
            listOf(1f, 1f, -100_000f, 100_000f, 0.01f, .95f, -2500f, 2500f, 0f, 25f)
                .forEach { putFloat(it) }
        }.array()
            private set
        var motor = ByteBuffer.allocate(484).put(14).putInt(788332866).apply {
            putFloat(9, 50f)
            putFloat(17, 25f)
            putFloat(21, 0f)
            putFloat(37, 100_000f)
            putShort(51, 300)
            putShort(53, inputLimit.toShort())
            putShort(55, 340)
            putShort(57, 310)
            putFloat(74, 2500f)
            put(457, batteryType)
            put(458, 10)
            putFloat(459, 14.5f)
        }.array()
        private var ceiling: VescProfileWire.Motor? = null
        private var odometer = 458639
        val session = VescProfileSession(::send, replies) { ceiling ?: it.also { ceiling = it } }

        fun configureEncoder() {
            ByteBuffer.wrap(motor).put(7, 2).put(149, 1).put(416, 7)
                .putFloat(141, 360f).putFloat(145, 4f)
        }

        private suspend fun send(frame: ByteArray): Boolean {
            val payload = VescFrameStream().accept(frame).single()
            val code = payload.first().toInt() and 0xff
            requests += code
            val response = when (code) {
                0 -> byteArrayOf(0, 6, 6) + hardwareName.encodeToByteArray() + byteArrayOf(0) +
                    ByteArray(12) { (it + uidSeed).toByte() } + ByteArray(8) + firmwareName.encodeToByteArray() + byteArrayOf(0)
                13 -> {
                    writes += code
                    if (!ignoreEncoderWrite) motor = payload.copyOf().apply { this[0] = 14 }
                    if (writes.count { it == 13 } <= corruptBatteryWrites) {
                        ByteBuffer.wrap(motor).putFloat(459, 1f)
                    }
                    byteArrayOf(13)
                }
                16 -> {
                    writes += code
                    if (!ignoreAppWrite) app = payload.copyOf().apply { this[0] = 17 }
                    byteArrayOf(16)
                }
                20 -> {
                    writes += code
                    assertEquals("fix_throttle 0", payload.copyOfRange(1, payload.lastIndex).decodeToString())
                    return true
                }
                14 -> motor
                17 -> app
                27 -> {
                    assertEquals(10_000, ByteBuffer.wrap(payload).getInt(1))
                    ByteBuffer.allocate(10).put(27).putInt(detectedOffset).putInt(4_000_000).put(1).array()
                }
                91 -> limits
                32 -> ByteBuffer.allocate(17).put(32).putInt(if (throttleHeld) 250_000 else 0).putInt(throttleMicrovolts).array()
                47 -> ByteBuffer.allocate(70).put(47).apply {
                    putShort(23, busVoltage.toShort())
                    put(55, faultCode)
                    putInt(62, odometer)
                    if (moving) {
                        putInt(15, 7000)
                        putInt(19, 6000)
                    }
                }.array()
                VescProtocol.SET_ODOMETER -> {
                    writes += code
                    odometer = ByteBuffer.wrap(payload).getInt(1)
                    return true // The controller responds only to the subsequent read.
                }
                149 -> {
                    writes += code
                    app = payload.copyOf().apply { this[0] = 17 }
                    byteArrayOf(149.toByte())
                }
                48 -> {
                    writes += code
                    assertArrayEquals(byteArrayOf(0, 0, 1, 0),payload.copyOfRange(1,5))
                    if (!refuseFirstMotorWrite || writes.count { it == 48 } > 1) {
                        limits = limits.copyOf().apply { payload.copyInto(this,1,5) }
                    }
                    byteArrayOf(48)
                }
                else -> error("Unexpected command: $code")
            }
            replies.send(response.copyOf())
            return true
        }
    }

    private fun savedM600(): M600ConfigPreset {
        val reference = Controller().apply { configureEncoder() }
        ByteBuffer.wrap(reference.motor).putFloat(9, 48f).putFloat(141, 117.5f).put(279, 1)
        ByteBuffer.wrap(reference.app).put(22, 1).putInt(140, 115_200).putFloat(92, 0.02f)
        return checkNotNull(M600ConfigPreset.create("Workshop profile", setOf("0102030405060708090a0b0c"), reference.motor, reference.app))
    }

    @Test fun m560CanNeverStartM600CalibrationOrWriteM600Profiles() = runBlocking {
        // Match a permitted controller and firmware on purpose. The board alone must stop the write.
        val controller = Controller().apply {
            hardwareName = "SMPL_M560_Rev5"
            firmwareName = "SMPL M600 0.2.1"
            configureEncoder()
        }
        assertNull(controller.session.readBattery())
        assertNull(controller.session.readLunaProfile())
        assertEquals(ProfileStatus.Unsupported, controller.session.applyLuna(RideMode.Trail, eco))
        assertEquals(M600ConfigStatus.Unsupported, controller.session.importM600Config(savedM600()))
        assertEquals(EncoderCalibrationStage.Unsupported, controller.session.detectEncoder().stage)
        assertTrue(controller.writes.isEmpty())
        assertEquals(listOf(0, 0, 0, 0, 0), controller.requests)
    }

    @Test fun m600ProfileImportAcceptsTheNewNameAndEarlierReleaseNames() = runBlocking {
        val preset = savedM600()
        for (prefix in listOf("SMPL M600", "VeloAmigo", "NWT", "Northwest Trail")) {
            val controller = Controller().apply {
                configureEncoder()
                firmwareName = "$prefix 0.2.1"
            }
            assertEquals(prefix, M600ConfigStatus.Applied, controller.session.importM600Config(preset))
            assertEquals(prefix, listOf(13, 16), controller.writes)
        }
    }

    @Test fun similarNamesAndWrongVersionsAreRejectedBeforeWriting() = runBlocking {
        val preset = savedM600()
        for (name in listOf("SMPL M560 0.2.1", "SMPL 0.2.1", "SMPL M600 0.2.1 beta",
                "SMPL M600 0.2.0", "SMPL M600 0.2", "SMPL M600 0.2.2")) {
            val controller = Controller().apply { configureEncoder(); firmwareName = name }
            assertEquals(name, M600ConfigStatus.Unsupported, controller.session.importM600Config(preset))
            assertTrue(name, controller.writes.isEmpty())
        }
    }

    @Test fun m600FileImportsBothConfigsWithFalseMotorOverheatAndKeepsUnitCalibration() = runBlocking {
        val controller = Controller().apply {
            configureEncoder()
            firmwareName = "SMPL M600 0.2.1"
            faultCode = 6
            throttleMicrovolts = 526_000
        }
        ByteBuffer.wrap(controller.motor).putFloat(141, 92.5f).putFloat(280, 2100f)
        ByteBuffer.wrap(controller.app).putFloat(255, 0.125f)
        val preset = savedM600()

        assertEquals(M600ConfigStatus.Applied, controller.session.importM600Config(preset))
        assertEquals(listOf(13, 16), controller.writes)
        assertEquals(48f, ByteBuffer.wrap(controller.motor).getFloat(9))
        assertEquals(92.5f, ByteBuffer.wrap(controller.motor).getFloat(141))
        assertEquals(2100f, ByteBuffer.wrap(controller.motor).getFloat(280))
        assertEquals(0.125f, ByteBuffer.wrap(controller.app).getFloat(255))
        assertEquals(115_200, ByteBuffer.wrap(controller.app).getInt(140))
    }

    @Test fun m600FileResumesAfterAppWriteIsUnconfirmed() = runBlocking {
        val controller = Controller().apply {
            configureEncoder()
            firmwareName = "VeloAmigo 0.2.1"
            ignoreAppWrite = true
        }
        val preset = savedM600()
        assertEquals(M600ConfigStatus.Unconfirmed, controller.session.importM600Config(preset))
        assertEquals(listOf(13, 16), controller.writes)
        controller.ignoreAppWrite = false
        assertEquals(M600ConfigStatus.Applied, controller.session.importM600Config(preset))
        assertEquals(listOf(13, 16, 16), controller.writes)
    }

    @Test fun m600FileDoesNotWriteToOtherUidWithWrongBatteryOrWithOpenThrottle() = runBlocking {
        val preset = savedM600()
        val other = Controller().apply { configureEncoder(); firmwareName = "SMPL M600 0.2.1"; uidSeed = 2 }
        assertEquals(M600ConfigStatus.Unsupported, other.session.importM600Config(preset))
        val otherFirmware = Controller().apply { configureEncoder(); firmwareName = "VeloAmigo 0.1.0" }
        assertEquals(M600ConfigStatus.Unsupported, otherFirmware.session.importM600Config(preset))
        val wrongBattery = Controller(busVoltage = 490).apply { configureEncoder(); firmwareName = "VeloAmigo 0.2.1" }
        assertEquals(M600ConfigStatus.BatteryVoltage, wrongBattery.session.importM600Config(preset))
        val throttle = Controller().apply { configureEncoder(); firmwareName = "VeloAmigo 0.2.1"; throttleMicrovolts = 650_000 }
        assertEquals(M600ConfigStatus.Throttle, throttle.session.importM600Config(preset))
        assertTrue(listOf(other, otherFirmware, wrongBattery, throttle).all { it.writes.isEmpty() })
    }

    @Test fun encoderDetectionAndSaveUseStockCommandAndOnlyChangeEncoderFields() = runBlocking {
        val controller = Controller().apply { configureEncoder() }
        val before = controller.motor.copyOf()
        val measured = controller.session.detectEncoder()

        assertEquals(EncoderCalibrationStage.Measured, measured.stage)
        val measurement = checkNotNull(measured.measurement)
        assertEquals(VescProfileWire.EncoderSettings(117.5f, 4f, true), measurement.settings)
        assertTrue(controller.writes.isEmpty())
        assertArrayEquals(before, controller.motor)

        ByteBuffer.wrap(controller.motor).putFloat(9, 40f) // An unrelated setting changed since measurement.
        val expected = controller.motor.copyOf()
        ByteBuffer.wrap(expected).put(140, 1).putFloat(141, 117.5f).putFloat(145, 4f)
        assertEquals(EncoderCalibrationStage.Saved, controller.session.saveEncoder(measurement).stage)
        assertEquals(listOf(13), controller.writes)
        assertArrayEquals(expected, controller.motor)
        assertEquals(VescProfileWire.MOTOR_CONFIG, controller.requests.last())
    }

    @Test fun encoderDetectRejectsMovementAnUnconfiguredEncoderAndFirmwareFailure() = runBlocking {
        val moving = Controller(moving = true).apply { configureEncoder() }
        assertEquals(EncoderCalibrationStage.StationaryRequired, moving.session.detectEncoder().stage)
        assertFalse(VescProfileWire.DETECT_ENCODER in moving.requests)

        val unconfigured = Controller()
        assertEquals(EncoderCalibrationStage.Unsupported, unconfigured.session.detectEncoder().stage)
        assertFalse(VescProfileWire.DETECT_ENCODER in unconfigured.requests)

        val failed = Controller().apply { configureEncoder(); detectedOffset = 1_001_000_000 }
        val result = failed.session.detectEncoder()
        assertEquals(EncoderCalibrationStage.DetectionFailed, result.stage)
        assertNull(result.measurement)
        assertTrue(failed.writes.isEmpty())
    }

    @Test fun encoderSaveRejectsAnotherControllerAndRequiresReadback() = runBlocking {
        val controller = Controller().apply { configureEncoder() }
        val measurement = checkNotNull(controller.session.detectEncoder().measurement)
        controller.uidSeed = 4
        assertEquals(EncoderCalibrationStage.Unsupported, controller.session.saveEncoder(measurement).stage)
        assertTrue(controller.writes.isEmpty())

        controller.uidSeed = 1
        controller.throttleHeld = true
        assertEquals(EncoderCalibrationStage.StationaryRequired, controller.session.saveEncoder(measurement).stage)
        assertTrue(controller.writes.isEmpty())

        controller.throttleHeld = false
        controller.ignoreEncoderWrite = true
        assertEquals(EncoderCalibrationStage.SaveUnconfirmed, controller.session.saveEncoder(measurement).stage)
        assertEquals(listOf(13), controller.writes)
    }

    private val eco = RideProfile(
        25.0, 12.5, 600,
        mapOf(RideTuning.PasRise to 0.55, RideTuning.ThrottleRise to 0.45, RideTuning.MotorErpm to 50_000.0),
        ThrottleCurve.Natural,
    )

    @Test fun batteryPresetsUseVescDischargeThresholdsWithoutAssumingCapacityOrCurrent() {
        assertEquals(BatteryProfile(34.0, 31.0), BatteryPack.V36.template())
        assertEquals(BatteryProfile(44.2, 40.3), BatteryPack.V48.template())
        assertEquals(BatteryProfile(54.4, 49.6), BatteryPack.V60.template())
        assertEquals(67.2, BatteryPack.V60.chargedVolts, 0.0)
        assertFalse(BatteryPack.V36.template().copy(cutStart = 31.04).validFor(BatteryPack.V36))
    }

    @Test fun appliesOnlyBatteryFieldsAndConfirmsThemFromVesc() = runBlocking {
        val controller = Controller(busVoltage = 525)
        val before = controller.motor.copyOf()
        val pack = BatteryPack.V48
        val desired = pack.template().copy(capacityAh = 17.5, dischargeAmps = 18.0)
        val result = controller.session.applyBattery(pack, desired) { 25.0 }
        assertEquals(BatteryApplyStatus.Applied, result.status)
        assertEquals(desired, result.battery?.profile)
        assertEquals(13, result.battery?.cells)
        assertEquals("0102030405060708090a0b0c", result.battery?.uid)
        assertEquals(listOf(13), controller.writes)
        assertEquals(2, controller.requests.count { it == 14 })
        assertEquals(18f, ByteBuffer.wrap(controller.motor).getFloat(17), 0f)
        assertEquals(442, ByteBuffer.wrap(controller.motor).getShort(55).toInt())
        assertEquals(403, ByteBuffer.wrap(controller.motor).getShort(57).toInt())
        for (i in before.indices) {
            if (i !in 17..20 && i !in 55..58 && i !in 458..462) {
                assertEquals("Motor byte $i", before[i], controller.motor[i])
            }
        }
    }

    @Test fun protectsConfiguredAndHardwareInputLimits() = runBlocking {
        val target = BatteryPack.V60
        val profile = target.template().copy(capacityAh = 15.0, dischargeAmps = 20.0)
        val standard = Controller(inputLimit = 720, busVoltage = 640)
        assertEquals(BatteryApplyStatus.VoltageLimit, standard.session.applyBattery(target, profile) { 25.0 }.status)
        assertTrue(standard.writes.isEmpty())
        val limited = Controller(hardware = BatteryController.Rev5_60V, busVoltage = 590)
        assertEquals(BatteryApplyStatus.VoltageLimit, limited.session.applyBattery(target, profile) { 25.0 }.status)
        assertTrue(limited.writes.isEmpty())
        val sixty = Controller(hardware = BatteryController.Rev5_60V, inputLimit = 720, busVoltage = 640)
        assertEquals(BatteryApplyStatus.Applied, sixty.session.applyBattery(target, profile) { 25.0 }.status)
    }

    @Test fun blocksBatteryWritesForIncompleteDraftExcessCurrentWrongVoltageOrMovement() = runBlocking {
        val pack = BatteryPack.V36
        val draft = pack.template()
        val desired = draft.copy(capacityAh = 14.5, dischargeAmps = 20.0)
        val controller = Controller()
        assertEquals(BatteryApplyStatus.InvalidProfile, controller.session.applyBattery(pack, draft) { 25.0 }.status)
        assertEquals(BatteryApplyStatus.CurrentLimit, controller.session.applyBattery(pack, desired) { 18.0 }.status)
        assertTrue(controller.writes.isEmpty())
        val high = Controller(busVoltage = 485)
        assertEquals(BatteryApplyStatus.MeasuredVoltage, high.session.applyBattery(pack, desired) { 25.0 }.status)
        assertTrue(high.writes.isEmpty())
        val moving = Controller(moving = true)
        assertEquals(BatteryApplyStatus.StationaryRequired, moving.session.applyBattery(pack, desired) { 25.0 }.status)
        assertTrue(moving.writes.isEmpty())
        val incompatible = Controller(batteryType = 1)
        assertEquals(BatteryApplyStatus.Unsupported, incompatible.session.applyBattery(pack, desired) { 25.0 }.status)
        assertTrue(incompatible.writes.isEmpty())
    }

    @Test fun restoresOriginalBatteryConfigurationAfterFailedReadback() = runBlocking {
        val controller = Controller(corruptBatteryWrites = 1)
        val before = controller.motor.copyOf()
        val pack = BatteryPack.V36
        val desired = pack.template().copy(capacityAh = 15.0, dischargeAmps = 20.0)
        val result = controller.session.applyBattery(pack, desired) { 25.0 }
        assertEquals(BatteryApplyStatus.Restored, result.status)
        assertArrayEquals(before, controller.motor)
        assertEquals(listOf(13, 13), controller.writes)
    }

    @Test fun reportsUnknownBatteryStateWhenRestorationCannotBeConfirmed() = runBlocking {
        val controller = Controller(corruptBatteryWrites = 2)
        val pack = BatteryPack.V36
        val desired = pack.template().copy(capacityAh = 15.0, dischargeAmps = 20.0)
        val result = controller.session.applyBattery(pack, desired) { 25.0 }
        assertEquals(BatteryApplyStatus.Unconfirmed, result.status)
        assertNull(result.battery)
    }

    @Test fun persistsOnlyTheEmbeddedLunaProfileFields() = runBlocking {
        val controller = Controller()
        val beforeMotor = controller.motor.copyOf()
        val beforeApp = controller.app.copyOf()
        val profile = RideMode.Trail.lunaPreset()
        assertEquals(ProfileStatus.Applied, controller.session.applyLuna(RideMode.Trail, profile))
        assertEquals(listOf(13, 16, 20), controller.writes)
        assertEquals(2, controller.requests.count { it == 14 })
        assertEquals(2, controller.requests.count { it == 17 })
        assertArrayEquals(controller.app, controller.session.verifiedLuna?.app)
        assertArrayEquals(controller.motor, controller.session.verifiedLuna?.motorConfig)
        val motor = ByteBuffer.wrap(controller.motor)
        val app = ByteBuffer.wrap(controller.app)
        assertEquals(70f, motor.getFloat(9), 0f)
        assertEquals(2000f, motor.getFloat(74), 0f)
        assertEquals(7f, motor.getFloat(311), 0f)
        assertEquals(857, app.getShort(197).toInt())
        assertEquals(60, app.getShort(207).toInt())
        assertEquals(30, app.getShort(209).toInt())
        assertEquals(0.4f, app.getFloat(124), 0f)
        for (index in beforeMotor.indices) {
            if (index !in 9..12 && index !in 74..77 && index !in 311..314) {
                assertEquals("Motor byte $index", beforeMotor[index], controller.motor[index])
            }
        }
        for (index in beforeApp.indices) {
            if (index !in 115..118 && index !in 124..127 && index !in 197..198 && index !in 207..210) {
                assertEquals("App byte $index", beforeApp[index], controller.app[index])
            }
        }
    }

    @Test fun selectsStoredLunaModeWhileMovingUsingTheFirmwareWritePath() = runBlocking {
        val controller = Controller(moving = true)
        controller.throttleHeld = true
        val mode = RideMode.Eco
        assertEquals(ProfileStatus.Applied, controller.session.applyLuna(mode, mode.lunaPreset()))
        assertEquals(listOf(13, 16, 20), controller.writes)
        assertTrue(controller.requests.none { it == 32 || it == 47 })
    }

    @Test fun identifiesOnlyAUniqueStoredLunaModeWithoutWriting() = runBlocking {
        val controller = Controller()
        val profiles = RideMode.entries.associateWith(RideMode::lunaPreset)
        val mode = RideMode.Trail
        assertEquals(ProfileStatus.Applied, controller.session.applyLuna(mode, profiles.getValue(mode)))
        controller.writes.clear()
        val readback = checkNotNull(controller.session.readLunaProfile())
        assertEquals(mode, VescProfileWire.matchingLunaMode(readback.motorConfig, readback.app, profiles))
        val ambiguous = profiles + (RideMode.Eco to profiles.getValue(mode))
        assertNull(VescProfileWire.matchingLunaMode(readback.motorConfig, readback.app, ambiguous))
        val custom = readback.app.copyOf().also { ByteBuffer.wrap(it).putShort(207, 25) }
        assertNull(VescProfileWire.matchingLunaMode(readback.motorConfig, custom, profiles))
        assertTrue(controller.writes.isEmpty())
    }

    @Test fun lunaReadbackAllowsDisplayAssistChangesAndStillChecksConfiguredLimits() {
        val expected = Controller().limits
        val actual = expected.copyOf()
        ByteBuffer.wrap(actual).putFloat(5, 4f / 9f)
        assertTrue(VescProfileWire.verifiedLimits(actual, expected, ignoreAssistScale = true))
        assertFalse(VescProfileWire.verifiedLimits(actual, expected))
        ByteBuffer.wrap(actual).putFloat(29, 2000f)
        assertFalse(VescProfileWire.verifiedLimits(actual, expected, ignoreAssistScale = true))
    }

    @Test fun writesOdometerInMetersAndConfirmsByReadingController() = runBlocking {
        val controller = Controller()
        assertEquals(ProfileStatus.Applied, controller.session.setOdometer(10_000L))
        assertEquals(listOf(VescProtocol.SET_ODOMETER), controller.writes)
    }

    @Test fun doesNotWriteOdometerWhileWheelIsMoving() = runBlocking {
        val controller = Controller(moving = true)
        assertEquals(ProfileStatus.StationaryRequired, controller.session.setOdometer(10_000L))
        assertTrue(controller.writes.isEmpty())
    }

    @Test fun writesOnlyTemporaryCommandsAndConfirmsBothReadbacks() = runBlocking {
        val controller = Controller()
        assertEquals(ProfileStatus.Applied, controller.session.apply(eco))
        assertEquals(listOf(149,48),controller.writes)
        val actual = checkNotNull(controller.session.snapshot()).profile
        assertEquals(25.0, actual.motorAmps!!, 1e-4)
        assertEquals(12.5, actual.pedalAmps!!, 1e-4)
        assertEquals(600, actual.watts)
        assertEquals(0.55, actual.tuning.getValue(RideTuning.PasRise), 1e-4)
        assertEquals(0.45, actual.tuning.getValue(RideTuning.ThrottleRise), 1e-4)
        assertEquals(50_000.0, actual.tuning.getValue(RideTuning.MotorErpm), 1e-4)
        assertEquals(ThrottleCurve.Natural, actual.throttleCurve)
    }

    @Test fun pedalAssistPercentUpdatesPasWithoutChangingMotorLimits() = runBlocking {
        val controller = Controller()
        val before = controller.limits.copyOf()
        val profile = RideProfile(null, null, null, pasScale = 0.37)
        assertEquals(ProfileStatus.Applied, controller.session.apply(profile))
        assertEquals(listOf(149), controller.writes)
        assertEquals(370.toShort(), ByteBuffer.wrap(controller.app).getShort(197))
        assertArrayEquals(before, controller.limits)
    }

    @Test fun noWriteWhenMovingConfigIsIncompatibleOrThrottleWouldActivate() = runBlocking {
        val moving = Controller(moving = true)
        assertEquals(ProfileStatus.StationaryRequired, moving.session.apply(eco))
        assertTrue(moving.writes.isEmpty())
        val unsupported = Controller(unsupported = true)
        assertEquals(ProfileStatus.Unsupported, unsupported.session.apply(eco))
        assertTrue(unsupported.writes.isEmpty())
        val unsafeThrottle = Controller()
        val changed = eco.copy(tuning = eco.tuning + (RideTuning.ThrottleStart to 0.4))
        assertEquals(ProfileStatus.InvalidValues, unsafeThrottle.session.apply(changed))
        assertTrue(unsafeThrottle.writes.isEmpty())
    }

    @Test fun restoresBothSettingsWhenMotorAcknowledgesButReadbackDisagrees() = runBlocking {
        val controller = Controller(refuseFirstMotorWrite = true)
        val before = checkNotNull(controller.session.snapshot())
        assertEquals(ProfileStatus.Restored, controller.session.apply(eco))
        assertEquals(listOf(149,48,48,149),controller.writes)
        assertArrayEquals(before.app,controller.app)
        assertArrayEquals(before.limits,controller.limits)
    }
}
