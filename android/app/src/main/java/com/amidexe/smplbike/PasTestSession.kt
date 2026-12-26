package com.amidexe.smplbike

internal data class PasReading(val percent: Int, val active: Boolean, val epoch: Int)
internal data class PasTestStatus(val confirmed: PasReading?, val canAdjust: Boolean, val canRelease: Boolean)

internal object PasTestWire {
    private val prefix = byteArrayOf(119, 86, 65, 80, 2)

    fun request(operation: Int, percent: Int, epoch: Int): ByteArray =
        VescProtocol.frame(if (operation == 0) prefix else prefix + byteArrayOf(
            operation.toByte(), percent.toByte(), (epoch ushr 8).toByte(), epoch.toByte(),
        ))

    fun read(packet: ByteArray): PasReading? {
        if (packet.size != 9 || prefix.indices.any { packet[it] != prefix[it] }) return null
        val percent = packet[5].toInt()
        val active = packet[6].toInt()
        if (percent !in 0..100 || active !in 0..1 || active == 0 && percent != 100) return null
        val epoch = ((packet[7].toInt() and 255) shl 8) or (packet[8].toInt() and 255)
        return PasReading(percent, active == 1, epoch)
    }
}

internal class PasTestSession {
    private enum class Operation(val code: Int) { Read(0), Start(1), Renew(2), Release(3) }
    private data class Exchange(val operation: Operation, val sentAt: Long)

    var reading: PasReading? = null
        private set
    private var epoch: Int? = null
    private var requestedPercent: Int? = null
    private var needsStart = false
    private var exchange: Exchange? = null
    private var nextRequestAt = 0L
    private var lastReplyAt = 0L
    private val canAdjust get() = reading?.let {
        if (epoch == null) !it.active else requestedPercent != null
    } == true
    val status get() = PasTestStatus(reading, canAdjust, requestedPercent != null)

    fun select(percent: Int, now: Long) {
        val current = reading ?: return
        if (!canAdjust || percent !in 0..99 || now - lastReplyAt >= REPLY_TIMEOUT_MS) return
        if (epoch == null) {
            epoch = current.epoch
            needsStart = true
        }
        requestedPercent = percent
        nextRequestAt = 0
    }

    fun release() {
        if (requestedPercent == null) return
        requestedPercent = null
        needsStart = false
        nextRequestAt = 0
    }

    fun reset() {
        reading = null
        clearSession()
        exchange = null
        nextRequestAt = 0
    }

    fun nextRequest(now: Long, observe: Boolean): ByteArray? {
        exchange?.let {
            if (now - it.sentAt < REPLY_TIMEOUT_MS) return null
            exchange = null
            reading = null
            if (it.operation == Operation.Release) clearSession() else release()
        }
        if (reading != null && now - lastReplyAt >= REPLY_TIMEOUT_MS) {
            reading = null
            release()
        }
        if (!observe) release()
        val ownedEpoch = epoch
        if (now < nextRequestAt || !observe && ownedEpoch == null) return null
        val operation = when {
            ownedEpoch == null -> Operation.Read
            requestedPercent == null -> Operation.Release
            needsStart -> Operation.Start
            else -> Operation.Renew
        }
        needsStart = false
        exchange = Exchange(operation, now)
        nextRequestAt = now + REQUEST_INTERVAL_MS
        return PasTestWire.request(operation.code, requestedPercent ?: 100, ownedEpoch ?: 0)
    }

    fun receive(value: PasReading, now: Long) {
        val pending = exchange ?: return
        if (now - pending.sentAt >= REPLY_TIMEOUT_MS) return
        exchange = null
        reading = value
        lastReplyAt = now
        when (pending.operation) {
            Operation.Read -> if (epoch != null && (value.active || value.epoch != epoch)) clearSession()
            Operation.Start, Operation.Renew -> if (!value.active || value.epoch != epoch) clearSession()
            Operation.Release -> clearSession()
        }
    }

    private fun clearSession() {
        epoch = null
        requestedPercent = null
        needsStart = false
    }

    private companion object {
        const val REQUEST_INTERVAL_MS = 750L
        const val REPLY_TIMEOUT_MS = 1_500L
    }
}
