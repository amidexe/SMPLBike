package com.amidexe.smplbike

import org.json.JSONArray
import org.json.JSONObject

internal fun encodeWorkout(session: CyclingWorkout, withSamples: Boolean = true): String {
    val samples = JSONArray()
    if (withSamples) session.pulse.forEach { samples.put(JSONArray().put(it.timeMs).put(it.bpm).put(it.segmentStart)) }
    val pedals = JSONArray()
    if (withSamples) session.pedaling.forEach { pedals.put(JSONArray().put(it.timeMs).put(it.rpm).put(it.watts ?: JSONObject.NULL).put(it.segmentStart)) }
    return JSONObject()
        .put("id", session.id)
        .put("type", session.type.name)
        .put("start", session.startedMs)
        .put("end", session.endedMs)
        .put("meters", session.meters)
        .put("moving", session.movingMs)
        .put("pulse", samples)
        .put("pedaling", pedals)
        .put("pausedSince", session.pausedSinceMs)
        .put("paused", session.pausedMs)
        .put("bikeAddress", session.bikeAddress)
        .put("lastBikeFrame", session.lastBikeFrameMs)
        .put("autoResumeUntil", session.autoResumeUntilMs)
        .put("pulseTarget", session.pulseTarget?.let { JSONArray().put(it.low).put(it.high).put(it.alert) })
        .put("compactPedalExport", session.compactPedalExport)
        .put("exported", session.exported)
        .put("healthExportAttempted", session.healthExportAttempted)
        .put("healthDeletionPending", session.healthDeletionPending)
        .toString()
}

internal fun decodeWorkout(value: String, id: String? = null): CyclingWorkout? = runCatching {
    val data = JSONObject(value)
    val start = data.getLong("start")
    val end = data.getLong("end")
    require(start <= end)
    val samples = data.getJSONArray("pulse")
    val pedals = data.optJSONArray("pedaling")
    val pausedSince = data.optLong("pausedSince").takeIf { it in start..end }
    CyclingWorkout(id ?: data.getString("id"), CyclingWorkoutType.valueOf(data.getString("type")),
        start, end, data.optDouble("meters").takeIf(Double::isFinite), data.optLong("moving"),
        List(samples.length()) { i ->
            val sample = samples.getJSONArray(i)
            WorkoutPulse(sample.getLong(0), sample.getInt(1), sample.optBoolean(2))
        }, data.optBoolean("exported"),
        List(pedals?.length() ?: 0) { i ->
            val sample = checkNotNull(pedals).getJSONArray(i)
            PedalSample(sample.getLong(0), sample.getDouble(1), sample.optDouble(2).takeIf(Double::isFinite), sample.optBoolean(3))
        }, pausedSince, data.optLong("paused"),
        data.optJSONArray("pulseTarget")?.let { HeartRateRange(it.getInt(0), it.getInt(1), it.optInt(2).takeIf { alert -> alert > 0 }) },
        compactPedalExport = data.optBoolean("compactPedalExport"),
        bikeAddress = data.optString("bikeAddress").takeIf { it.isNotBlank() },
        lastBikeFrameMs = data.optLong("lastBikeFrame").takeIf { it in start..end },
        autoResumeUntilMs = pausedSince?.let { since -> data.optLong("autoResumeUntil").takeIf { it > since } },
        healthExportAttempted = data.optBoolean("healthExportAttempted").takeIf { data.has("healthExportAttempted") },
        healthDeletionPending = data.optBoolean("healthDeletionPending"),
    )
}.getOrNull()
