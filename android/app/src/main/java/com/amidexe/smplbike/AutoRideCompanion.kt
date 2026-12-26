package com.amidexe.smplbike

import android.bluetooth.le.ScanFilter
import android.companion.AssociationInfo
import android.companion.AssociationRequest
import android.companion.BluetoothLeDeviceFilter
import android.companion.CompanionDeviceManager
import android.companion.CompanionDeviceService
import android.companion.DevicePresenceEvent
import android.companion.ObservingDevicePresenceRequest
import android.content.Context
import android.os.Build
import android.util.Log
import androidx.annotation.RequiresApi

internal const val AUTO_RIDE_LOG = "SMPLAutoRide"

internal object AutoRideCompanion {
    fun request(address: String): AssociationRequest = AssociationRequest.Builder()
        .setSingleDevice(true)
        .addDeviceFilter(BluetoothLeDeviceFilter.Builder()
            .setScanFilter(ScanFilter.Builder().setDeviceAddress(address).build()).build())
        .build()

    @Suppress("DEPRECATION")
    fun isAssociated(manager: CompanionDeviceManager, address: String): Boolean =
        if (Build.VERSION.SDK_INT >= 33) association(manager, address) != null
        else manager.associations.any { it.equals(address, ignoreCase = true) }

    @RequiresApi(33)
    private fun association(manager: CompanionDeviceManager, address: String): AssociationInfo? =
        manager.myAssociations.firstOrNull { it.deviceMacAddress?.toString().equals(address, ignoreCase = true) }

    @Suppress("DEPRECATION")
    fun observe(context: Context, address: String, enabled: Boolean): Boolean {
        val manager = context.getSystemService(CompanionDeviceManager::class.java) ?: return false
        return runCatching {
            if (Build.VERSION.SDK_INT >= 36) {
                val info = association(manager, address) ?: return false
                val request = ObservingDevicePresenceRequest.Builder().setAssociationId(info.id).build()
                if (enabled) manager.startObservingDevicePresence(request) else manager.stopObservingDevicePresence(request)
            } else {
                if (enabled) manager.startObservingDevicePresence(address) else manager.stopObservingDevicePresence(address)
            }
        }.onFailure { Log.w(AUTO_RIDE_LOG, "presence_observation_failed", it) }.isSuccess
    }
}

internal class AutoRidePresenceService : CompanionDeviceService() {
    @Suppress("DEPRECATION", "OVERRIDE_DEPRECATION")
    override fun onDeviceAppeared(address: String) = appeared(address)

    @Suppress("OVERRIDE_DEPRECATION")
    @RequiresApi(33)
    override fun onDeviceAppeared(associationInfo: AssociationInfo) {
        associationInfo.deviceMacAddress?.toString()?.let(::appeared)
    }

    @RequiresApi(36)
    override fun onDevicePresenceEvent(event: DevicePresenceEvent) {
        if (event.event != DevicePresenceEvent.EVENT_BLE_APPEARED && event.event != DevicePresenceEvent.EVENT_BT_CONNECTED) return
        getSystemService(CompanionDeviceManager::class.java)?.myAssociations
            ?.firstOrNull { it.id == event.associationId }?.deviceMacAddress?.toString()?.let(::appeared)
    }

    private fun appeared(address: String) {
        val model = (application as BuddyApplication).dashboardModel
        if (!model.activeBike.acceptsAutoRide(address)) return
        model.reconcileAutoPause()
        Log.i(AUTO_RIDE_LOG, "companion_present")
        if (model.waitingForAutoRide) {
            model.reconnectWaitingBike(address)
            return
        }
        if (!model.canWaitForAutoRide(address)) return
        WorkoutConnectionService.waitForBike(this, address)
    }
}
