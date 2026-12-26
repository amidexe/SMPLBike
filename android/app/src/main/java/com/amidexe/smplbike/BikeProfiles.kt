package com.amidexe.smplbike

import android.content.SharedPreferences
import java.util.UUID

internal data class BikeProfile(
    val id: String,
    val name: String,
    val showPhoto: Boolean = true,
    val photoUri: String? = null,
    val controller: SavedDevice? = null,
    val autoRide: Boolean = false,
    val estimateRiderPower: Boolean = true,
) {
    val controllerAddress get() = controller?.device?.address
    val autoRideAddress get() = controllerAddress.takeIf { autoRide }

    fun acceptsAutoRide(address: String) = controller?.autoConnect == true && autoRideAddress.equals(address, ignoreCase = true)

    fun supportsRiderPower(address: String?, signal: PedalSignal?) =
        signal == PedalSignal.CanCounts && address != null && controllerAddress.equals(address, ignoreCase = true)
}

internal data class Bikes(val profiles: List<BikeProfile>, val activeId: String) {
    val active get() = profiles.first { it.id == activeId }

    fun canConnectActive(address: String): Boolean =
        (active.controllerAddress == null || active.controllerAddress.equals(address, ignoreCase = true)) &&
            profiles.none { it.id != activeId && it.controllerAddress.equals(address, ignoreCase = true) }

    fun updateActive(profile: BikeProfile) = copy(profiles = profiles.map { if (it.id == activeId) profile else it })

    fun select(id: String): Bikes = if (profiles.any { it.id == id }) copy(activeId = id) else this
}

internal class BikeProfiles(private val dashboard: SharedPreferences, private val legacyIdentity: SharedPreferences) {
    fun load(): Bikes {
        val ids = dashboard.getString("bikes:ids", null)?.split(',').orEmpty().filter(String::isNotEmpty)
        val profiles = ids.map { id ->
            val key = "bike:$id"
            val address = dashboard.getString("$key:address", null)
            val device = address?.let {
                NearbyDevice(it, dashboard.getString("$key:ble-name", null), true,
                    dashboard.getInt("$key:address-type", -1).takeIf { it >= 0 })
            }
            BikeProfile(id, dashboard.getString("$key:name", "").orEmpty(),
                dashboard.getBoolean("$key:show-photo", true), dashboard.getString("$key:photo", null),
                device?.let { SavedDevice(it, dashboard.getBoolean("$key:auto-connect", true)) },
                dashboard.getBoolean("$key:auto-ride", false) && device != null,
                dashboard.getBoolean("$key:rider-power", true))
        }
        if (profiles.isNotEmpty()) {
            val active = dashboard.getString("bikes:active", null)
            return Bikes(profiles, profiles.firstOrNull { it.id == active }?.id ?: profiles.first().id)
        }
        val controller = RememberedDevices(dashboard).load(SensorProfile.Vesc)
        val autoRideAddress = dashboard.getString("auto-ride-address", null)
        val bike = BikeProfile(PRIMARY, legacyIdentity.getString("name", null) ?: BuddyPresentation.suggestedBikeNames().random(),
            legacyIdentity.getBoolean("show_photo", true), legacyIdentity.getString("photo", null), controller,
            controller != null && controller.device.address.equals(autoRideAddress, ignoreCase = true))
        return Bikes(listOf(bike), bike.id).also(::save)
    }

    fun save(bikes: Bikes) {
        dashboard.edit().apply {
            putString("bikes:ids", bikes.profiles.joinToString(",") { it.id })
            putString("bikes:active", bikes.activeId)
            for (bike in bikes.profiles) {
                val key = "bike:${bike.id}"
                val controller = bike.controller
                putString("$key:name", bike.name)
                putBoolean("$key:show-photo", bike.showPhoto)
                putString("$key:photo", bike.photoUri)
                putString("$key:address", controller?.device?.address)
                putString("$key:ble-name", controller?.device?.label)
                putInt("$key:address-type", controller?.device?.addressType ?: -1)
                putBoolean("$key:auto-connect", controller?.autoConnect == true)
                putBoolean("$key:auto-ride", bike.autoRide)
                putBoolean("$key:rider-power", bike.estimateRiderPower)
            }
        }.apply()
    }

    fun newBike(existing: List<BikeProfile>): BikeProfile {
        val name = BuddyPresentation.suggestedBikeNames().filter { suggestion -> existing.none { it.name == suggestion } }
            .randomOrNull() ?: "${t(R.string.bike_tab)} ${existing.size + 1}"
        return BikeProfile(UUID.randomUUID().toString(), name)
    }

    companion object {
        const val PRIMARY = "primary"
    }
}
