package com.amidexe.smplbike

import android.content.Context
import android.content.SharedPreferences
import org.json.JSONArray
import org.json.JSONObject

private val bikeId = Regex("primary|[0-9a-f]{8}(-[0-9a-f]{4}){3}-[0-9a-f]{12}")
private val textSettings = setOf("theme", "layout", "ride-focus", "ride-scale-source", "ride-card-order",
    "bike-home-order", "rider-weight-kg")
private val toggleSettings = setOf("ride-voice-enabled", "ride-voice-temperature", "pulse-enabled",
    "keep-ride-screen-on", "lock-portrait", "ride-linear-scale", "ride-dark", "ride-max-brightness")
private val numberSettings = setOf("ride-voice-distance", "ride-voice-speed", "pulse-low", "pulse-high", "pulse-alert")
private val setSettings = setOf("dashboard-cards", "collapsed-cards")
private val profileSettings = buildSet {
    add("ride-mode")
    for (mode in RideMode.entries) for (field in listOf("motor", "pas", "pas-scale", "watts", "curve", "fixed-throttle") +
        RideTuning.entries.map { it.name }) add("ride-profile:${mode.name}:$field")
    for (pack in BatteryPack.entries) for (field in listOf("cut-start", "cut-end", "capacity", "discharge")) {
        add("battery-profile:${pack.name}:$field")
    }
    BatterySetting.entries.forEach { add("battery:36v:${it.name}") }
}

internal class PortableSettings(private val context: Context) {
    private val dashboard get() = prefs("dashboard")
    private val presentation get() = prefs("presentation")

    fun snapshot(): JSONObject {
        val bikes = JSONArray()
        for (id in ids(dashboard)) {
            val settings = ridePreferences(id)
            bikes.put(JSONObject()
                .put("id", id)
                .put("name", dashboard.getString("bike:$id:name", "").orEmpty())
                .put("showPhoto", dashboard.getBoolean("bike:$id:show-photo", true))
                .put("riderPower", dashboard.getBoolean("bike:$id:rider-power", true))
                .put("profiles", copyKeys(settings, profileSettings)))
        }
        return JSONObject()
            .put("presentation", copyKeys(presentation, setOf("language", "units")))
            .put("dashboard", copyKeys(dashboard, textSettings + toggleSettings + numberSettings + setSettings))
            .put("bikes", bikes)
            .put("activeBike", dashboard.getString("bikes:active", null))
    }

    fun restore(data: JSONObject) {
        validate(data)
        val settings = data.getJSONObject("dashboard")
        val bikes = data.getJSONArray("bikes")
        val restoredIds = List(bikes.length()) { bikes.getJSONObject(it).getString("id") }
        val current = ids(dashboard)
        val combined = (current + restoredIds).distinct()
        val active = dashboard.getString("bikes:active", null)?.takeIf { it in current }
            ?: data.optString("activeBike").takeIf { it in combined }
            ?: combined.firstOrNull()
        val editor = dashboard.edit()
        for (key in textSettings) if (settings.has(key)) editor.putString(key, settings.getString(key))
        for (key in toggleSettings) if (settings.has(key)) editor.putBoolean(key, settings.getBoolean(key))
        for (key in numberSettings) if (settings.has(key)) editor.putInt(key, settings.getInt(key))
        for (key in setSettings) if (settings.has(key)) {
            val array = settings.getJSONArray(key)
            editor.putStringSet(key, (0 until array.length()).map(array::getString).toSet())
        }
        if (combined.isNotEmpty()) editor.putString("bikes:ids", combined.joinToString(",")).putString("bikes:active", active)
        for (index in restoredIds.indices) {
            val id = restoredIds[index]
            val bike = bikes.getJSONObject(index)
            editor.putString("bike:$id:name", bike.getString("name"))
            editor.putBoolean("bike:$id:show-photo", bike.getBoolean("showPhoto"))
            if (bike.has("riderPower")) editor.putBoolean("bike:$id:rider-power", bike.getBoolean("riderPower"))
            val values = bike.getJSONObject("profiles")
            if (id == BikeProfiles.PRIMARY) {
                restoreProfiles(editor, values)
            } else {
                val profileEditor = ridePreferences(id).edit()
                restoreProfiles(profileEditor, values)
                check(profileEditor.commit())
            }
        }
        check(editor.commit())
        val look = data.getJSONObject("presentation")
        val lookEditor = presentation.edit()
        for (key in listOf("language", "units")) if (look.has(key)) lookEditor.putString(key, look.getString(key))
        check(lookEditor.commit())
    }

    private fun restoreProfiles(editor: SharedPreferences.Editor, values: JSONObject) {
        for (key in profileSettings) if (values.has(key)) editor.putString(key, values.getString(key))
    }

    private fun prefs(name: String): SharedPreferences = context.getSharedPreferences(name, Context.MODE_PRIVATE)
    private fun ridePreferences(id: String) = if (id == BikeProfiles.PRIMARY) dashboard else prefs("ride_profiles_$id")
    private fun ids(prefs: SharedPreferences) = prefs.getString("bikes:ids", null)
        ?.split(',').orEmpty().filter(bikeId::matches).distinct()

    private fun copyKeys(source: SharedPreferences, allowed: Set<String>) = JSONObject().apply {
        for ((key, value) in source.all) {
            if (key in allowed) put(key, if (value is Set<*>) JSONArray(value) else value)
        }
    }

    companion object {
        fun validate(data: JSONObject) {
            val look = data.getJSONObject("presentation")
            for (key in listOf("language", "units")) if (look.has(key)) require(look.get(key) is String)
            val settings = data.getJSONObject("dashboard")
            for (key in textSettings) if (settings.has(key)) require(settings.get(key) is String)
            for (key in toggleSettings) if (settings.has(key)) require(settings.get(key) is Boolean)
            for (key in numberSettings) if (settings.has(key)) require(settings.get(key) is Int)
            for (key in setSettings) if (settings.has(key)) {
                val array = settings.getJSONArray(key)
                require((0 until array.length()).all { array.get(it) is String })
            }
            val bikes = data.getJSONArray("bikes")
            val seen = mutableSetOf<String>()
            for (index in 0 until bikes.length()) {
                val bike = bikes.getJSONObject(index)
                val id = bike.getString("id")
                require(bikeId.matches(id) && seen.add(id) && bike.get("name") is String && bike.get("showPhoto") is Boolean)
                if (bike.has("riderPower")) require(bike.get("riderPower") is Boolean)
                val values = bike.getJSONObject("profiles")
                for (key in profileSettings) if (values.has(key)) require(values.get(key) is String)
            }
        }
    }
}
