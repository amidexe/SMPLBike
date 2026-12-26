package com.amidexe.smplbike

import android.content.SharedPreferences

internal data class SavedDevice(val device: NearbyDevice, val autoConnect: Boolean)

internal class RememberedDevices(private val preferences: SharedPreferences) {
    fun load(profile: SensorProfile): SavedDevice? {
        val key = key(profile)
        val address = preferences.getString("$key:address", null) ?: return null
        val device = NearbyDevice(
            address,
            preferences.getString("$key:name", null),
            true,
            preferences.getInt("$key:address-type", -1).takeIf { it >= 0 },
        )
        return SavedDevice(device, preferences.getBoolean("$key:auto-connect", true))
    }

    fun remember(profile: SensorProfile, device: NearbyDevice): SavedDevice {
        val key = key(profile)
        preferences.edit()
            .putString("$key:address", device.address)
            .putString("$key:name", device.label)
            .putInt("$key:address-type", device.addressType ?: -1)
            .putBoolean("$key:auto-connect", true)
            .apply()
        return SavedDevice(device, true)
    }

    fun disableAutoConnect(profile: SensorProfile): SavedDevice? {
        val current = load(profile) ?: return null
        preferences.edit().putBoolean("${key(profile)}:auto-connect", false).apply()
        return current.copy(autoConnect = false)
    }

    fun forget(profile: SensorProfile) {
        val key = key(profile)
        preferences.edit()
            .remove("$key:address")
            .remove("$key:name")
            .remove("$key:address-type")
            .remove("$key:auto-connect")
            .apply()
    }

    private fun key(profile: SensorProfile) = "bluetooth:${profile.name}"
}
