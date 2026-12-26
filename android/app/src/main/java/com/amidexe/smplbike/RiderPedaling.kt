package com.amidexe.smplbike

import java.nio.ByteBuffer
import kotlin.math.PI
import kotlin.math.abs

internal const val PEDAL_GAP_MS = 1_500L
private const val RIDER_POWER_WINDOW_MS = 3_000L

internal data class PedalSample(val timeMs: Long, val rpm: Double, val watts: Double?, val segmentStart: Boolean = false) {
    val hasValidCadence get() = rpm in 0.0..250.0
    val usableWatts get() = watts?.takeIf { hasValidCadence && it.isFinite() && it >= 0.0 }
}
internal enum class PedalSignal { CanCounts, AnalogMillivolts }

internal data class RawPedals(
    val count: Int, val cadence: Double, val fresh: Boolean,
    val signal: PedalSignal = PedalSignal.CanCounts,
)
internal data class LivePedaling(
    val sample: PedalSample, val torqueCounts: Int, val torqueNm: Double?,
    val signal: PedalSignal = PedalSignal.CanCounts,
)

internal object PedalWire {
    private val query = byteArrayOf(119, 'V'.code.toByte(), 'A'.code.toByte(), 'P'.code.toByte(), 1)
    val request = VescProtocol.frame(query)

    fun read(packet: ByteArray): RawPedals? {
        if (packet.size != 10 || query.indices.any { packet[it] != query[it] }) return null
        // VAP 1 uses bit 0 for availability and bit 7 for ADC2 millivolts.
        val flags = packet[5].toInt() and 0xff
        if (flags and 0x7e != 0) return null
        val signal = if (flags and 0x80 != 0) PedalSignal.AnalogMillivolts else PedalSignal.CanCounts
        val fields = ByteBuffer.wrap(packet)
        val raw = fields.getShort(6).toInt() and 0xffff
        val rpm = fields.getShort(8).toInt() / 100.0
        if (signal == PedalSignal.AnalogMillivolts && raw > 3300) return null
        return RawPedals(raw, rpm, flags and 1 != 0, signal)
    }
}

internal class RiderPowerEstimate {
    var zero = 750.0
        private set
    private var candidate: Int? = null
    private var candidateSince = 0L

    fun resetZeroCandidate() {
        candidate = null
    }

    fun sample(raw: RawPedals, atMs: Long, calibrated: Boolean): LivePedaling? {
        if (!raw.fresh || raw.cadence !in -250.0..250.0) {
            resetZeroCandidate()
            return null
        }
        // A saved CAN calibration can outlive a controller swap on the same BLE module.
        if (raw.signal == PedalSignal.AnalogMillivolts) {
            resetZeroCandidate()
            val sample = PedalSample(atMs, raw.cadence.coerceAtLeast(0.0), watts = null)
            return LivePedaling(sample, raw.count, torqueNm = null, signal = raw.signal)
        }
        if (calibrated && raw.cadence == 0.0 && abs(raw.count - zero) <= 12) {
            val previous = candidate
            if (previous == null || abs(raw.count - previous) > 4) {
                candidate = raw.count
                candidateSince = atMs
            } else if (atMs - candidateSince >= 3_000) {
                zero += 0.05 * (raw.count - zero)
                zero = zero.coerceIn(738.0, 762.0)
            }
        } else resetZeroCandidate()

        val forwardRpm = raw.cadence.coerceAtLeast(0.0)
        val torqueNm = if (calibrated) (raw.count - zero).coerceAtLeast(0.0) * 0.032890 else null
        val watts = torqueNm?.wattsAt(forwardRpm)
        return LivePedaling(PedalSample(atMs, forwardRpm, watts), raw.count, torqueNm)
    }
}

private fun Double.wattsAt(rpm: Double): Double = this * (2 * PI * rpm / 60)

internal class PedalDisplay {
    private var lastMoving: PedalSample? = null
    private val pendingTorque = mutableListOf<LivePedaling>()
    private val powerWindow = ArrayDeque<PedalSample>()

    fun reset() {
        lastMoving = null
        pendingTorque.clear()
        powerWindow.clear()
    }

    fun flushPending(record: (PedalSample) -> Unit) {
        pendingTorque.forEach { record(it.sample.copy(watts = null)) }
        pendingTorque.clear()
    }

    fun show(reading: LivePedaling?, record: (PedalSample) -> Unit = {}): LivePedaling? {
        if (reading == null) {
            flushPending(record)
            reset()
            return null
        }
        val sample = reading.sample
        val previous = lastMoving
        if (sample.rpm > 0) {
            val elapsed = previous?.let { sample.timeMs - it.timeMs }
            if (previous != null && elapsed != null && elapsed in 1..cadenceHoldMs(previous.rpm) + POLL_MARGIN_MS) {
                for (pending in pendingTorque) {
                    val position = (pending.sample.timeMs - previous.timeMs).toDouble() / elapsed
                    val rpm = previous.rpm + (sample.rpm - previous.rpm) * position
                    val sampleAtTorque = pending.sample.copy(rpm = rpm, watts = pending.torqueNm?.wattsAt(rpm))
                    powerWindow.addLast(sampleAtTorque)
                    record(sampleAtTorque)
                }
            } else {
                flushPending(record)
                powerWindow.clear()
            }
            pendingTorque.clear()
            lastMoving = sample
            powerWindow.addLast(sample)
            record(sample)
            return reading.copy(sample = sample.copy(watts = averagedPower(sample.timeMs)))
        }
        if (previous == null || sample.timeMs - previous.timeMs !in 1..cadenceHoldMs(previous.rpm)) {
            pendingTorque.forEach { record(it.sample) }
            reset()
            record(sample)
            return reading
        }
        pendingTorque.add(reading)
        return reading.copy(sample = sample.copy(rpm = previous.rpm, watts = averagedPower(sample.timeMs)))
    }

    private fun cadenceHoldMs(rpm: Double): Long {
        // Allow one crank revolution plus time for the next Bluetooth poll.
        return (60_000.0 / rpm + POLL_MARGIN_MS).coerceIn(1_500.0, 2_000.0).toLong()
    }

    private fun averagedPower(now: Long): Double? {
        while (powerWindow.size > 1 && powerWindow.first().timeMs < now - RIDER_POWER_WINDOW_MS) {
            powerWindow.removeFirst()
        }
        return powerWindow.riderWork().averageWatts ?: powerWindow.lastOrNull()?.watts
    }

    private companion object {
        const val POLL_MARGIN_MS = 350L
    }
}

internal data class RiderWork(val joules: Double, val measuredMs: Long) {
    val averageWatts: Double? get() = if (measuredMs > 0) joules * 1000 / measuredMs else null
}

internal fun List<PedalSample>.riderPowerWindows(): List<PedalSample> = buildList {
    val window = ArrayDeque<PedalSample>()
    var windowJoules = 0.0
    var segmentStart = true
    for (sample in this@riderPowerWindows) {
        val watts = sample.usableWatts
        val previous = window.lastOrNull()
        if (previous != null) {
            val elapsed = sample.timeMs - previous.timeMs
            if (sample.segmentStart || elapsed !in 1..PEDAL_GAP_MS || watts == null) {
                window.clear()
                windowJoules = 0.0
                segmentStart = true
            } else {
                windowJoules += pedalWork(checkNotNull(previous.watts), watts, elapsed)
            }
        }
        if (watts == null) continue
        window.addLast(sample)
        val cutoff = sample.timeMs - RIDER_POWER_WINDOW_MS
        while (window.size > 1 && window[1].timeMs <= cutoff) {
            val first = window.removeFirst()
            val second = window.first()
            windowJoules -= pedalWork(checkNotNull(first.watts), checkNotNull(second.watts), second.timeMs - first.timeMs)
        }
        val first = window.first()
        if (first.timeMs > cutoff) continue
        val second = window[1]
        val omittedMs = cutoff - first.timeMs
        val firstWatts = checkNotNull(first.watts)
        val fraction = omittedMs.toDouble() / (second.timeMs - first.timeMs)
        val cutoffWatts = firstWatts + (checkNotNull(second.watts) - firstWatts) * fraction
        val joules = (windowJoules - pedalWork(firstWatts, cutoffWatts, omittedMs)).coerceAtLeast(0.0)
        add(sample.copy(watts = joules * 1000 / RIDER_POWER_WINDOW_MS, segmentStart = segmentStart))
        segmentStart = false
    }
}

private fun pedalWork(start: Double, finish: Double, elapsedMs: Long): Double =
    (start + finish) / 2 * (elapsedMs / 1000.0)

internal fun List<PedalSample>.riderWork(): RiderWork {
    var joules = 0.0
    var measuredMs = 0L
    for (index in 1 until size) {
        val first = this[index - 1]
        val second = this[index]
        val elapsed = second.timeMs - first.timeMs
        val start = first.usableWatts
        val finish = second.usableWatts
        if (second.segmentStart || elapsed !in 1..PEDAL_GAP_MS || start == null || finish == null) continue
        joules += pedalWork(start, finish, elapsed)
        measuredMs += elapsed
    }
    return RiderWork(joules, measuredMs)
}
