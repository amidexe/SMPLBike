package com.amidexe.smplbike

internal const val HEART_RATE_FRESHNESS_MS = 5000L

internal data class HeartRateSample(val bpm: Int?)

internal fun decodeHeartRate(bytes: ByteArray): HeartRateSample? {
    if (bytes.size < 2) return null
    val flags = bytes[0].toInt() and 0xff
    val wide = flags and 1 != 0
    if (wide && bytes.size < 3) return null
    val low = bytes[1].toInt() and 0xff
    val bpm = if (wide) low or ((bytes[2].toInt() and 0xff) shl 8) else low
    val contactLost = flags and 0b110 == 0b100
    return HeartRateSample(bpm.takeUnless { it == 0 || contactLost })
}

internal data class HeartRateRange(val low: Int, val high: Int, val alert: Int? = null) {
    init {
        require(low > 0 && high > low && high <= 65535 && (alert == null || alert in (high + 1)..65535))
    }

    val target: Double get() = (low + high) / 2.0
    val tolerance: Double get() = (high - low) / 2.0

    fun zone(bpm: Int): HeartRateZone = when {
        alert != null && bpm >= alert -> HeartRateZone.Warning
        bpm < low -> HeartRateZone.Below
        bpm > high -> HeartRateZone.Above
        else -> HeartRateZone.InRange
    }

    companion object {
        fun around(target: Double?, tolerance: Double?, alert: Int?): HeartRateRange? {
            if (target == null || tolerance == null) return null
            val low = target - tolerance
            val high = target + tolerance
            if (low % 1 != 0.0 || high % 1 != 0.0 || low < 1 || high <= low || high > 65535) return null
            if (alert != null && alert !in (high.toInt() + 1)..65535) return null
            return HeartRateRange(low.toInt(), high.toInt(), alert)
        }
    }
}

internal enum class HeartRateZone(private val labelRes: Int, private val assistSuggestionRes: Int?) {
    Below(R.string.below_range, R.string.consider_less_assist),
    InRange(R.string.in_range, R.string.keep_assist),
    Above(R.string.above_range, R.string.consider_more_assist),
    Warning(R.string.warning_threshold_reached, null);

    val label get() = t(labelRes)

    val assistSuggestion get() = assistSuggestionRes?.let { t(it) }
}

internal data class ZoneChange(val from: HeartRateZone, val to: HeartRateZone, val bpm: Int, val epochMs: Long)

internal class HeartRateZones {
    var current: HeartRateZone? = null
        private set
    var changes: List<ZoneChange> = emptyList()
        private set

    var durationMs: Map<HeartRateZone, Long> = emptyMap()
        private set
    private var previousSampleMs: Long? = null

    fun observe(bpm: Int?, range: HeartRateRange?, epochMs: Long, monotonicMs: Long = epochMs) {
        val next = if (bpm != null) range?.zone(bpm) else null
        val previous = current
        val elapsed = previousSampleMs?.let { monotonicMs - it }
        if (previous != null && next != null && elapsed != null &&
            elapsed in 0..HEART_RATE_FRESHNESS_MS
        ) {
            if (elapsed > 0) {
                durationMs = durationMs + (previous to ((durationMs[previous] ?: 0L) + elapsed))
            }
            if (next != previous && bpm != null) {
                changes = (listOf(ZoneChange(previous, next, bpm, epochMs)) + changes).take(100)
            }
        }
        previousSampleMs = monotonicMs.takeIf { next != null }
        current = next
    }

    fun reset() {
        current = null
        changes = emptyList()
        durationMs = emptyMap()
        previousSampleMs = null
    }
}


internal data class PulseStats(val count: Long = 0, val total: Long = 0, val high: Int? = null) {
    val average get() = if (count == 0L) null else total.toDouble() / count

    fun withSample(bpm: Int) = PulseStats(count + 1, total + bpm, maxOf(high ?: bpm, bpm))
}
