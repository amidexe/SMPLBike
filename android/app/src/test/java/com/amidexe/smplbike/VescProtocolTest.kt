package com.amidexe.smplbike

import java.nio.ByteBuffer
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class VescProtocolTest {
    @Test fun decodesBothLiveAdcVoltages() {
        val reply = ByteBuffer.allocate(17).put(32.toByte()).putInt(500_000).putInt(2_800_000)
            .putInt(200_000).putInt(520_000).array()
        assertEquals(AdcVoltages(2.8, 0.52), VescProtocol.adcVoltages(reply))
        assertEquals(0.5, VescProtocol.adcThrottle(reply)!!, 0.000001)
        assertNull(VescProtocol.adcVoltages(reply.copyOf(16)))
        assertEquals(32.toByte(), VescProtocol.adcRequest()[2])
    }

    @Test fun readsOffsetAndReconstructsTheLiveAngleForRecognizedMt6816Config() {
        val payload = ByteBuffer.allocate(484).put(14).putInt(788332866).apply {
            put(7, 2)
            put(140, 1)
            putFloat(141, 172.5f)
            put(149, 1)
            putFloat(368, 1f)
            putFloat(374, 10f)
            put(416, 7)
        }.array()
        val encoder = checkNotNull(VescProfileWire.mt6816Encoder(payload))
        assertEquals(172.5, encoder.offsetDegrees, 0.000001)
        assertEquals(0.0, encoder.angle(350.0)!!, 0.000001)
        assertEquals(45.0, encoder.angle(305.0)!!, 0.000001)
        payload[417] = 1
        assertEquals(315.0, VescProfileWire.mt6816Encoder(payload)!!.angle(305.0)!!, 0.000001)
        ByteBuffer.wrap(payload).putFloat(368, 2f)
        assertNull(VescProfileWire.mt6816Encoder(payload)?.angle(305.0))
        assertNull(VescProfileWire.mt6816Encoder(payload.copyOf(483)))
        assertNull(VescProfileWire.mt6816Encoder(payload.copyOf().apply { this[416] = 2 }))
        assertNull(VescProfileWire.mt6816Encoder(payload.copyOf().apply { this[149] = 0 }))
        assertNull(VescProfileWire.mt6816Encoder(payload.copyOf().apply { this[1] = 0 }))
    }

    // Wire fixture built using big-endian scalars and an independent CRC-16/XMODEM encoder.
    private val frame = hex(
        "02462f014c01820000071cfffffc5400000000119400001dbb018302d000000000000000000000000000000000" +
            "fffff83000d9972000000000000a0100000000fffffff0000082dc674003",
    )

    @Test fun sendsReadOnlySetupRequest() {
        assertArrayEquals(hex("02012fd58d03"), VescProtocol.telemetryRequest())
    }

    @Test fun readsBigEndianValuesAndUnsignedOdometer() {
        val message = VescFrameStream().accept(frame).single()
        val values = checkNotNull(VescProtocol.telemetry(message))
        assertEquals(27.3996, values.speedKmh, .00001)
        assertEquals(38.6, values.motorC, .00001)
        assertEquals(33.2, values.controllerC, .00001)
        assertEquals(38.7, values.voltage, .00001)
        assertEquals(72.0, values.batteryPercent!!, .00001)
        assertEquals(-9.4, values.batteryAmps, .00001)
        assertEquals(18.2, values.motorAmps, .00001)
        assertEquals(14260.0, values.sessionMeters!!, .00001)
        assertEquals(4_294_967_280L, values.odometerMeters)
        assertEquals(33500L, values.uptimeMs)
    }

    @Test fun readsDashboardCountersAndOmitsUnsupportedTrailingFields() {
        val payload = VescFrameStream().accept(frame).single()
        ByteBuffer.wrap(payload).apply {
            putShort(13, 287)
            putInt(15, 6_150)
            putInt(27, 49_000)
            putInt(31, 1_100)
            putInt(51, 305_000_000)
            put(55, 3.toByte())
            putInt(58, 391_000)
        }
        val values = checkNotNull(VescProtocol.telemetry(payload))
        assertEquals(28.7, values.dutyPercent!!, .001)
        assertEquals(6_150, values.motorErpm)
        assertEquals(4.9, values.consumedAh!!, .001)
        assertEquals(0.11, values.regeneratedAh!!, .001)
        assertEquals(3, values.faultCode)
        assertEquals(391.0, values.batteryRemainingWh!!, .001)
        assertEquals(305.0, values.positionControlDegrees!!, .001)
        val older = checkNotNull(VescProtocol.telemetry(payload.copyOf(51)))
        assertNull(older.faultCode)
        assertNull(older.batteryRemainingWh)
        assertNull(older.positionControlDegrees)
    }

    @Test fun handlesFragmentedAndCoalescedNotifications() {
        val bytewise = VescFrameStream()
        val messages = frame.flatMap { bytewise.accept(byteArrayOf(it)) }
        assertEquals(1, messages.size)
        val combined = VescFrameStream().accept(hex("ff0066") + frame + frame)
        assertEquals(2, combined.size)
        assertArrayEquals(messages.single(), combined.last())
    }

    @Test fun rejectsCorruptionAndClearsPartialFrameBetweenSessions() {
        val stream = VescFrameStream()
        val corrupted = frame.copyOf().also { it[it.lastIndex - 1] = 0 }
        assertTrue(stream.accept(corrupted).isEmpty())
        assertEquals(1, stream.accept(corrupted + frame).size)
        stream.clear()
        assertTrue(stream.accept(frame.copyOfRange(0, 12)).isEmpty())
        stream.clear()
        assertEquals(1, stream.accept(frame).size)
    }

    @Test fun allowsOlderRepliesWithoutCountersButRejectsIncompleteCore() {
        val message = VescFrameStream().accept(frame).single()
        assertNull(VescProtocol.telemetry(message.copyOf(24)))
        assertNull(VescProtocol.telemetry(message.copyOf().also { it[0] = 4 }))
        val old = checkNotNull(VescProtocol.telemetry(message.copyOf(27)))
        assertNull(old.sessionMeters)
        assertNull(old.odometerMeters)
        assertNull(old.uptimeMs)
    }

    @Test fun tripDoesNotJumpAfterRestartOrReconnect() {
        val trip = TripCounter(25.0)
        trip.observe(1000.0, 1000)
        trip.observe(1010.0, 2000)
        trip.observe(2.0, 10)
        trip.observe(3.0, 20)
        trip.disconnect()
        trip.observe(9000.0, 50000)
        assertEquals(36.0, trip.meters, 0.0)
        trip.reset()
        trip.observe(9010.0, 51000)
        assertEquals(10.0, trip.meters, 0.0)
    }

    @Test fun decodesSeparateVescEnergyCountersInWattHours() {
        val message = VescFrameStream().accept(frame).single()
        ByteBuffer.wrap(message).putInt(35, 420_000).putInt(39, 15_000)
        val values = checkNotNull(VescProtocol.telemetry(message))
        assertEquals(42.0, values.consumedWh!!, .00001)
        assertEquals(1.5, values.regeneratedWh!!, .00001)
        assertNull(VescProtocol.telemetry(message.copyOf(27))?.consumedWh)
    }

    @Test fun readsActualMotorLimitsWithoutAWriteCommand() {
        assertArrayEquals(hex("02015beb9e03"), VescProtocol.motorLimitsRequest())
        val payload = ByteBuffer.allocate(41).put(91)
            .putFloat(5, 0.75f).putFloat(29, 1234f).putFloat(37, 25f).array()
        assertEquals(MotorLimits(.75f, 1234f, 25f), VescProtocol.motorLimits(payload))
        assertEquals(MotorLimits(.75f, 1234f, null), VescProtocol.motorLimits(payload.copyOf(33)))
        assertNull(VescProtocol.motorLimits(payload.copyOf(32)))
    }

    private fun hex(text: String) = text.chunked(2).map { it.toInt(16).toByte() }.toByteArray()
}
