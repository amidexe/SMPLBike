package com.amidexe.smplbike

import java.nio.ByteBuffer

data class Telemetry(
    val speedKmh: Double,
    val motorC: Double,
    val controllerC: Double,
    val voltage: Double,
    val batteryPercent: Double?,
    val batteryAmps: Double,
    val motorAmps: Double,
    val sessionMeters: Double?,
    val odometerMeters: Long?,
    val uptimeMs: Long?,
    val consumedWh: Double? = null,
    val regeneratedWh: Double? = null,
    val dutyPercent: Double? = null,
    val motorErpm: Int? = null,
    val consumedAh: Double? = null,
    val regeneratedAh: Double? = null,
    val batteryRemainingWh: Double? = null,
    val faultCode: Int? = null,
    val positionControlDegrees: Double? = null,
)

internal data class MotorLimits(
    val currentScale: Float,
    val powerWatts: Float,
    val batteryAmps: Float?,
)

internal data class AdcVoltages(val first: Double, val second: Double)

internal object VescProtocol {
    const val VALUES_SETUP = 47
    const val SET_ODOMETER = 110
    private const val GET_MOTOR_LIMITS = 91
    private const val GET_DECODED_ADC = 32
    private val limitsFrame = request(GET_MOTOR_LIMITS)
    private val adcFrame = request(GET_DECODED_ADC)

    fun telemetryRequest() = request(VALUES_SETUP)

    fun motorLimitsRequest() = limitsFrame

    fun adcRequest() = adcFrame

    fun adcVoltages(payload: ByteArray): AdcVoltages? {
        if (payload.size < 17 || unsigned(payload[0]) != GET_DECODED_ADC) return null
        val fields = ByteBuffer.wrap(payload)
        return AdcVoltages(fields.getInt(5) / 1_000_000.0, fields.getInt(13) / 1_000_000.0)
    }

    fun request(commandId: Int): ByteArray = frame(byteArrayOf(commandId.toByte()))

    fun frame(payload: ByteArray): ByteArray {
        require(payload.size in 1..1024)
        val prefix = if (payload.size < 256) byteArrayOf(2, payload.size.toByte())
            else byteArrayOf(3, (payload.size shr 8).toByte(), payload.size.toByte())
        val crc = crc16(payload, 0, payload.size)
        return prefix + payload + byteArrayOf((crc shr 8).toByte(), crc.toByte(), 3)
    }

    fun adcThrottle(payload: ByteArray): Double? =
        if (payload.size >= 17 && unsigned(payload[0]) == GET_DECODED_ADC) {
            ByteBuffer.wrap(payload).getInt(1) / 1_000_000.0
        } else null

    fun motorLimits(payload: ByteArray): MotorLimits? {
        if (payload.size < 33 || unsigned(payload[0]) != GET_MOTOR_LIMITS) return null
        val fields = ByteBuffer.wrap(payload)
        val scale = fields.getFloat(5).takeIf { it.isFinite() && it in 0f..1f } ?: return null
        val watts = fields.getFloat(29).takeIf { it.isFinite() && it >= 0f } ?: return null
        val battery = if (payload.size < 41) null else fields.getFloat(37).takeIf { it.isFinite() && it >= 0f }
        return MotorLimits(scale, watts, battery)
    }

    fun telemetry(payload: ByteArray): Telemetry? {
        if (payload.size < 25 || unsigned(payload[0]) != VALUES_SETUP) return null
        val data = ByteBuffer.wrap(payload)
        data.get()
        val controllerC = data.short / 10.0
        val motorC = data.short / 10.0
        val motorAmps = data.int / 100.0
        val batteryAmps = data.int / 100.0
        val dutyPercent = data.short / 10.0
        val motorErpm = data.int
        val speedKmh = data.int * 0.0036
        val voltage = data.short / 10.0
        val batteryLevel = if (data.remaining() >= 2) data.short / 10.0 else null

        // Older replies can omit trailing fields. A zero counter is still valid data.
        val absoluteDistance = if (payload.size >= 51) data.getInt(47) / 1000.0 else null
        val odometer = if (payload.size >= 66) Integer.toUnsignedLong(data.getInt(62)) else null
        val uptime = if (payload.size >= 70) Integer.toUnsignedLong(data.getInt(66)) else null
        return Telemetry(
            speedKmh, motorC, controllerC, voltage, batteryLevel?.takeIf { it in 0.0..100.0 },
            batteryAmps, motorAmps, absoluteDistance?.takeIf { it >= 0 }, odometer, uptime,
            consumedWh = counter(data, 35), regeneratedWh = counter(data, 39),
            dutyPercent = dutyPercent, motorErpm = motorErpm,
            consumedAh = counter(data, 27), regeneratedAh = counter(data, 31),
            batteryRemainingWh = counter(data, 58, 1_000.0),
            faultCode = if (payload.size >= 56) unsigned(payload[55]) else null,
            positionControlDegrees = counter(data, 51, 1_000_000.0)?.takeIf { it >= 0.0 && it < 360.0 },
        )
    }

    private fun counter(data: ByteBuffer, offset: Int, divisor: Double = 10_000.0): Double? =
        if (data.limit() >= offset + 4) (data.getInt(offset) / divisor).takeIf { it >= 0 } else null
}

/** Reassembles UART frames across arbitrary BLE notification boundaries. */
internal class VescFrameStream {
    private var pending = byteArrayOf()

    fun accept(bytes: ByteArray): List<ByteArray> {
        pending += bytes
        val frames = mutableListOf<ByteArray>()
        var start = 0
        while (start < pending.size) {
            val prefix = unsigned(pending[start])
            val width = when (prefix) {
                2 -> 1
                3 -> 2
                4 -> 3
                else -> {
                    start++
                    continue
                }
            }
            if (pending.size - start <= width) break
            var length = 0
            for (offset in 1..width) length = (length shl 8) or unsigned(pending[start + offset])
            val smallest = when (width) { 1 -> 1; 2 -> 256; else -> 65536 }
            if (length !in smallest..1024) {
                start++
                continue
            }
            val body = start + 1 + width
            val end = body + length
            if (end + 2 >= pending.size) break
            if (pending[end + 2] != 3.toByte()) {
                start++
                continue
            }
            val check = (unsigned(pending[end]) shl 8) or unsigned(pending[end + 1])
            if (crc16(pending, body, length) == check) frames += pending.copyOfRange(body, end)
            start = end + 3
        }
        pending = pending.copyOfRange(start, pending.size)
        return frames
    }

    fun clear() {
        pending = byteArrayOf()
    }
}

private fun unsigned(value: Byte): Int = value.toInt() and 0xff

private fun crc16(data: ByteArray, offset: Int, count: Int): Int {
    var remaining = 0
    for (i in offset until offset + count) {
        remaining = remaining xor (unsigned(data[i]) shl 8)
        repeat(8) {
            remaining = if ((remaining and 0x8000) != 0) (remaining shl 1) xor 0x1021 else remaining shl 1
            remaining = remaining and 0xffff
        }
    }
    return remaining
}

internal class TripCounter(initialMeters: Double = 0.0) {
    var meters = initialMeters
        private set
    private var previousDistance: Double? = null
    private var previousUptime: Long? = null

    fun observe(distance: Double?, uptime: Long?) {
        val previous = previousDistance
        val lastUptime = previousUptime
        if (distance != null && previous != null &&
            (uptime == null || lastUptime == null || uptime >= lastUptime)
        ) {
            meters += (distance - previous).coerceAtLeast(0.0)
        }
        previousDistance = distance
        previousUptime = uptime
    }

    fun disconnect() {
        previousDistance = null
        previousUptime = null
    }

    fun reset() {
        meters = 0.0
    }
}
