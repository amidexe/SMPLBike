package com.amidexe.smplbike

import android.annotation.SuppressLint
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCallback
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothGattDescriptor
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.bluetooth.BluetoothStatusCodes
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.content.Context
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeoutOrNull
import java.util.UUID
import android.os.ParcelUuid

internal data class NearbyDevice(
    val address: String,
    val label: String?,
    val advertisesService: Boolean,
    val addressType: Int? = null,
    val connectedToPhone: Boolean = false,
    val bondedToPhone: Boolean = false,
) {
    val likelyVesc: Boolean
        get() = advertisesService || label?.let { name ->
            name.contains("vesc", ignoreCase = true) ||
                name.startsWith("Luna", ignoreCase = true) || name.startsWith("MKS ESC", ignoreCase = true)
        } == true

    fun merge(discovery: NearbyDevice): NearbyDevice = copy(
        label = discovery.label?.takeIf(String::isNotBlank) ?: label,
        advertisesService = advertisesService || discovery.advertisesService,
        addressType = discovery.addressType ?: addressType,
        connectedToPhone = connectedToPhone || discovery.connectedToPhone,
        bondedToPhone = bondedToPhone || discovery.bondedToPhone,
    )

    fun displayName(knownLabel: () -> String, unknownLabel: () -> String): String =
        label?.takeIf(String::isNotBlank)
            ?: "${if (advertisesService) knownLabel() else unknownLabel()} · …${address.takeLast(5)}"

    fun displayName(profile: SensorProfile): String = displayName({ profile.label }, { t(R.string.unnamed_device) })
}

internal enum class LinkState { Idle, Scanning, Choosing, Connecting, Reading, Live, Error }

internal data class Connection(
    val state: LinkState = LinkState.Idle,
    val device: NearbyDevice? = null,
    val found: List<NearbyDevice> = emptyList(),
    val message: String? = null,
)

@SuppressLint("MissingPermission") // The activity requests SCAN and CONNECT before opening the client.
internal class BluetoothTelemetryClient<T>(
    private val context: Context,
    private val onConnection: (Connection) -> Unit,
    private val onTelemetry: (T) -> Unit,
    private val profile: SensorProfile,
    private val decode: (ByteArray) -> List<T>,
    private val clearDecoder: () -> Unit = {},
    private val vescExtraRequest: (() -> ByteArray?)? = null,
    private val vescPollMode: () -> VescPollMode = { VescPollMode.Idle },
    private val watchVescLimits: () -> Boolean = { false },
) {
    private val main = Handler(Looper.getMainLooper())
    private val bluetoothManager = context.getSystemService(BluetoothManager::class.java)
    private val adapter = bluetoothManager?.adapter
    private var connection = Connection()
    private val found = linkedMapOf<String, NearbyDevice>()
    private val deviceHandles = mutableMapOf<String, BluetoothDevice>()
    private var scanCallback: ScanCallback? = null
    private var gatt: BluetoothGatt? = null
    private var input: BluetoothGattCharacteristic? = null
    private var writePending = false
    private var exclusiveGatt: BluetoothGatt? = null
    private var lastResponseMs = 0L
    private val vescPollSchedule = VescPollingSchedule()
    private var pulseSubscribed = false
    private var pulsePacketSeen = false
    private var pulseSampleReceived = false
    private var retiringGatt: BluetoothGatt? = null
    private var queuedPulseDevice: NearbyDevice? = null
    private val gattReleaseTimeout = Runnable { finishGattRelease() }
    private var pulseReconnects = 0
    private val reconnectPulse = Runnable {
        connection.device?.let(::openGatt)
    }

    private val finishScan = Runnable {
        stopScan()
        update(Connection(LinkState.Choosing, found = sortedDevices()))
    }
    private val connectTimeout = Runnable {
        fail(connection.message?.let { t(R.string.connection_timed_out, it) }
            ?: t(R.string.could_not_connect_check_that_the_device), retryPulse = true)
    }
    private val poll = object : Runnable {
        override fun run() {
            val client = gatt ?: return
            if (exclusiveGatt === client) {
                main.postDelayed(this, if (vescExtraRequest != null) 250 else 500)
                return
            }
            val characteristic = input
            val now = SystemClock.elapsedRealtime()
            val silentMs = now - lastResponseMs
            if (silentMs > profile.dropAfterMs) {
                fail(if (profile == SensorProfile.HeartRate) pulseSilenceMessage()
                    else t(R.string.is_not_sending_data_check_the_connection, profile.label), retryPulse = true)
                return
            }
            if (silentMs > profile.staleAfterMs && connection.state == LinkState.Live) {
                update(connection.copy(state = LinkState.Reading))
            }
            val live = connection.state == LinkState.Live
            val mode = if (profile == SensorProfile.Vesc && live) vescPollMode() else VescPollMode.Idle
            if (profile == SensorProfile.Vesc && !writePending && characteristic != null) {
                vescPollSchedule.dispatch(now, mode, live, watchVescLimits()) { request ->
                    val frame = when (request) {
                        VescPollRequest.Telemetry -> profile.request
                        VescPollRequest.Supplemental -> vescExtraRequest?.invoke()
                        VescPollRequest.Limits -> VescProtocol.motorLimitsRequest()
                    }
                    frame != null && sendReadRequest(client, characteristic, frame)
                }
            }
            if (gatt === client) main.postDelayed(this, mode.tickMs)
        }
    }

    fun beginVescExchange(): Boolean {
        val client = gatt ?: return false
        if (profile != SensorProfile.Vesc || input == null || connection.state != LinkState.Live ||
            exclusiveGatt != null
        ) return false
        exclusiveGatt = client
        return true
    }

    fun endVescExchange(resumeTelemetry: Boolean = false) {
        val client = exclusiveGatt
        exclusiveGatt = null
        if (resumeTelemetry && client != null && gatt === client && connection.state == LinkState.Live) {
            vescPollSchedule.reset(SystemClock.elapsedRealtime())
            main.removeCallbacks(poll)
            main.post(poll)
        }
    }

    suspend fun sendVescFrame(frame: ByteArray): Boolean {
        val client = exclusiveGatt ?: return false
        val characteristic = input ?: return false
        val withResponse = characteristic.properties and BluetoothGattCharacteristic.PROPERTY_WRITE != 0
        suspend fun waitForWrite(): Boolean = withTimeoutOrNull(900) {
            while (gatt === client && writePending) delay(12)
            gatt === client && exclusiveGatt === client
        } == true
        if (!waitForWrite()) return false
        // UART frames span GATT writes. Use the payload size supported by the minimum ATT MTU.
        val chunkSize = 20
        for (offset in frame.indices step chunkSize) {
            if (gatt !== client || exclusiveGatt !== client) return false
            val chunk = frame.copyOfRange(offset, minOf(offset + chunkSize, frame.size))
            if (!sendReadRequest(client, characteristic, chunk)) return false
            if (withResponse) {
                if (!waitForWrite()) return false
            } else {
                delay(32)
            }
        }
        return gatt === client && exclusiveGatt === client
    }

    fun isBluetoothEnabled(): Boolean = runCatching { adapter?.isEnabled == true }.getOrDefault(false)

    fun scan() {
        queuedPulseDevice = null
        close()
        found.clear()
        deviceHandles.clear()
        if (profile == SensorProfile.HeartRate) includeKnownBleDevices()
        val scanner = runCatching { adapter?.bluetoothLeScanner }.getOrNull()
        if (scanner == null) {
            fail(t(R.string.bluetooth_is_unavailable_turn_it_on_and))
            return
        }

        val callback = object : ScanCallback() {
            override fun onScanResult(callbackType: Int, result: ScanResult) = main.postUpdate {
                if (scanCallback !== this) return@postUpdate
                val known = result.scanRecord?.serviceUuids?.contains(ParcelUuid(profile.service)) == true
                val name = result.scanRecord?.deviceName ?: knownName(result.device)
                if (!result.isConnectable && !(profile == SensorProfile.HeartRate &&
                        (known || found[result.device.address]?.connectedToPhone == true))
                ) return@postUpdate
                includeDiscoveredDevice(result.device, name, known)
                update(connection.copy(found = sortedDevices()))
            }

            override fun onScanFailed(errorCode: Int) = main.postUpdate {
                if (scanCallback === this) fail(t(R.string.bluetooth_scan_failed, errorCode))
            }
        }
        scanCallback = callback
        update(Connection(LinkState.Scanning, found = sortedDevices()))
        try {
            scanner.startScan(null, ScanSettings.Builder().setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY).build(), callback)
            main.postDelayed(finishScan, if (profile == SensorProfile.HeartRate) 15_000 else 9000)
        } catch (_: SecurityException) {
            fail(t(R.string.android_denied_bluetooth_scanning))
        } catch (_: IllegalStateException) {
            fail(t(R.string.bluetooth_is_unavailable_turn_it_on_and))
        }
    }

    private fun includeKnownBleDevices() {
        // A peripheral can stop advertising while a different app holds its GATT link.
        val connected = runCatching { bluetoothManager?.getConnectedDevices(BluetoothProfile.GATT).orEmpty() }
            .getOrDefault(emptyList())
        val bonded = runCatching { adapter?.bondedDevices.orEmpty() }.getOrDefault(emptySet())
        bonded.filter { runCatching { it.type != BluetoothDevice.DEVICE_TYPE_CLASSIC }.getOrDefault(false) }
            .forEach { includeDiscoveredDevice(it, bonded = true) }
        connected.forEach { includeDiscoveredDevice(it, connected = true) }
    }

    private fun includeDiscoveredDevice(
        device: BluetoothDevice,
        name: String? = null,
        hasProfile: Boolean = false,
        connected: Boolean = false,
        bonded: Boolean = false,
    ) {
        val address = device.address
        val cachedProfile = if (!connected && !bonded) false else runCatching {
            device.uuids?.any { it.uuid == profile.service } == true
        }.getOrDefault(false)
        val addressType = if (Build.VERSION.SDK_INT >= 36)
            runCatching { device.addressType }.getOrNull() else null
        val discovery = NearbyDevice(address, name ?: knownName(device), hasProfile || cachedProfile, addressType,
            connectedToPhone = connected, bondedToPhone = bonded)
        deviceHandles[address] = device
        found[address] = found[address]?.merge(discovery) ?: discovery
    }

    private fun knownName(device: BluetoothDevice): String? =
        runCatching { device.name?.takeIf(String::isNotBlank) ?: device.alias }.getOrNull()

    fun connect(device: NearbyDevice) {
        pulseReconnects = 0
        queuedPulseDevice = null
        openGatt(device)
    }

    private fun openGatt(device: NearbyDevice) {
        val message = if (pulseReconnects > 0) t(R.string.reconnecting_heart_rate_sensor) else null
        update(Connection(LinkState.Connecting, device, sortedDevices(), message))
        close()
        if (retiringGatt != null) {
            queuedPulseDevice = device
            return
        }
        try {
            val remote = deviceHandles[device.address] ?: savedBluetoothDevice(device)
            gatt = remote?.connectGatt(context, false, callback, BluetoothDevice.TRANSPORT_LE)
            if (gatt == null) fail(t(R.string.the_device_connection_is_unavailable), retryPulse = true)
            else main.postDelayed(connectTimeout, 15000)
        } catch (_: SecurityException) {
            fail(t(R.string.android_denied_bluetooth_access))
        } catch (_: IllegalArgumentException) {
            fail(t(R.string.device_unavailable_scan_again))
        } catch (_: IllegalStateException) {
            fail(t(R.string.bluetooth_is_currently_unavailable))
        }
    }

    private fun savedBluetoothDevice(device: NearbyDevice): BluetoothDevice? {
        val type = device.addressType
        return if (Build.VERSION.SDK_INT >= 33 &&
            (type == BluetoothDevice.ADDRESS_TYPE_PUBLIC || type == BluetoothDevice.ADDRESS_TYPE_RANDOM)
        ) {
            adapter?.getRemoteLeDevice(device.address, type)
        } else {
            adapter?.getRemoteDevice(device.address)
        }
    }

    fun renameLocalAlias(device: NearbyDevice, name: String) {
        val manager = context.getSystemService(android.companion.CompanionDeviceManager::class.java) ?: return
        runCatching {
            if (!AutoRideCompanion.isAssociated(manager, device.address)) return
            val remote = savedBluetoothDevice(device) ?: return
            if (remote.bondState == BluetoothDevice.BOND_BONDED) remote.setAlias(name)
        }
    }

    fun disconnect() {
        queuedPulseDevice = null
        close()
        update(Connection())
    }

    private val callback = object : BluetoothGattCallback() {
        override fun onConnectionStateChange(client: BluetoothGatt, status: Int, newState: Int) = main.postUpdate {
            if (retiringGatt === client && newState == BluetoothProfile.STATE_DISCONNECTED) {
                finishGattRelease()
                return@postUpdate
            }
            if (gatt !== client) return@postUpdate
            if (status != BluetoothGatt.GATT_SUCCESS || newState == BluetoothProfile.STATE_DISCONNECTED) {
                fail(if (profile == SensorProfile.HeartRate) t(R.string.heart_rate_sensor_disconnected, status)
                    else t(R.string.bluetooth_disconnected), retryPulse = true)
            } else if (newState == BluetoothProfile.STATE_CONNECTED) {
                if (profile == SensorProfile.HeartRate) {
                    update(connection.copy(message = t(R.string.bluetooth_connected_looking_for_the_heart_rate)))
                }
                if (!runCatching { client.discoverServices() }.getOrDefault(false)) {
                    fail(t(R.string.could_not_read_device_services_2))
                }
            }
        }

        override fun onServicesDiscovered(client: BluetoothGatt, status: Int) = main.postUpdate {
            if (gatt !== client) return@postUpdate
            if (status != BluetoothGatt.GATT_SUCCESS) {
                fail(t(R.string.could_not_read_device_services, status))
            } else {
                subscribe(client)
            }
        }

        override fun onDescriptorWrite(client: BluetoothGatt, descriptor: BluetoothGattDescriptor, status: Int) =
            main.postUpdate {
                if (gatt !== client || descriptor.uuid != CCCD || descriptor.characteristic.uuid != profile.notifications) return@postUpdate
                if (status != BluetoothGatt.GATT_SUCCESS) {
                    fail(t(R.string.could_not_enable_bluetooth_notifications, status), retryPulse = true)
                } else {
                    main.removeCallbacks(connectTimeout)
                    if (profile == SensorProfile.HeartRate) {
                        pulseSubscribed = true
                        Log.d(PULSE_LOG, "Subscription accepted")
                    }
                    if (connection.state != LinkState.Live) {
                        update(connection.copy(state = LinkState.Reading, message = null))
                    }
                    lastResponseMs = SystemClock.elapsedRealtime()
                    vescPollSchedule.reset(lastResponseMs)
                    main.post(poll)
                }
            }

        override fun onCharacteristicWrite(client: BluetoothGatt, characteristic: BluetoothGattCharacteristic, status: Int) =
            main.postUpdate {
                if (gatt === client && characteristic.uuid == profile.requestCharacteristic) {
                    writePending = false
                    if (status != BluetoothGatt.GATT_SUCCESS) fail(t(R.string.could_not_request_telemetry, status))
                }
            }

        override fun onCharacteristicChanged(client: BluetoothGatt, characteristic: BluetoothGattCharacteristic, value: ByteArray) {
            receive(client, characteristic.uuid, value)
        }

        @Deprecated("Used on Android 12")
        @Suppress("DEPRECATION")
        override fun onCharacteristicChanged(client: BluetoothGatt, characteristic: BluetoothGattCharacteristic) {
            if (Build.VERSION.SDK_INT < 33) {
                characteristic.value?.let { receive(client, characteristic.uuid, it.copyOf()) }
            }
        }
    }

    @Suppress("DEPRECATION")
    private fun subscribe(client: BluetoothGatt) {
        val service = client.getService(profile.service)
        val rx = profile.requestCharacteristic?.let { service?.getCharacteristic(it) }
        val tx = service?.getCharacteristic(profile.notifications)
        val descriptor = tx?.getDescriptor(CCCD)
        val writable = rx != null &&
            rx.properties and (BluetoothGattCharacteristic.PROPERTY_WRITE or BluetoothGattCharacteristic.PROPERTY_WRITE_NO_RESPONSE) != 0
        if (tx == null || descriptor == null || (profile.request != null && !writable)) {
            if (profile == SensorProfile.HeartRate) {
                fail(t(R.string.bluetooth_heart_rate_service_is_unavailable_enable))
            } else {
                fail(t(R.string.this_device_does_not_offer_the_service, profile.label))
            }
            return
        }
        val value = when {
            tx.properties and BluetoothGattCharacteristic.PROPERTY_NOTIFY != 0 -> BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE
            tx.properties and BluetoothGattCharacteristic.PROPERTY_INDICATE != 0 -> BluetoothGattDescriptor.ENABLE_INDICATION_VALUE
            else -> null
        }
        input = rx
        if (profile == SensorProfile.HeartRate) {
            update(connection.copy(message = t(R.string.heart_rate_service_found_starting_streaming)))
        }
        val subscribed = runCatching {
            value != null && client.setCharacteristicNotification(tx, true) && writeDescriptor(client, descriptor, value)
        }.getOrDefault(false)
        if (!subscribed) fail(t(R.string.could_not_enable_bluetooth_notifications_2), retryPulse = true)
    }

    @Suppress("DEPRECATION")
    private fun writeDescriptor(client: BluetoothGatt, descriptor: BluetoothGattDescriptor, value: ByteArray): Boolean =
        if (Build.VERSION.SDK_INT >= 33) {
            client.writeDescriptor(descriptor, value) == BluetoothStatusCodes.SUCCESS
        } else {
            descriptor.value = value
            client.writeDescriptor(descriptor)
        }

    @Suppress("DEPRECATION")
    private fun sendReadRequest(client: BluetoothGatt, characteristic: BluetoothGattCharacteristic, request: ByteArray): Boolean {
        val withResponse = characteristic.properties and BluetoothGattCharacteristic.PROPERTY_WRITE != 0
        val writeType = if (withResponse) BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT
                        else BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE
        try {
            val accepted = if (Build.VERSION.SDK_INT >= 33) {
                client.writeCharacteristic(characteristic, request, writeType) == BluetoothStatusCodes.SUCCESS
            } else {
                characteristic.writeType = writeType
                characteristic.value = request
                client.writeCharacteristic(characteristic)
            }
            writePending = accepted && withResponse
            return accepted
        } catch (_: SecurityException) {
            fail(t(R.string.android_revoked_bluetooth_access))
            return false
        }
    }

    private fun receive(client: BluetoothGatt, uuid: UUID, bytes: ByteArray) = main.postUpdate {
        if (gatt !== client || uuid != profile.notifications) return@postUpdate
        // A configuration response keeps the link live while regular polling is suspended.
        if (exclusiveGatt === client && bytes.isNotEmpty()) lastResponseMs = SystemClock.elapsedRealtime()
        val decoded = decode(bytes)
        if (profile == SensorProfile.HeartRate) {
            if (!pulsePacketSeen) Log.d(PULSE_LOG, "First notification received; decoded=${decoded.isNotEmpty()}")
            pulsePacketSeen = true
            if (decoded.isNotEmpty()) {
                pulseSampleReceived = true
                if (decoded.any { it is HeartRateSample && it.bpm != null }) pulseReconnects = 0
            }
        }
        for (values in decoded) {
            lastResponseMs = SystemClock.elapsedRealtime()
            if (connection.state != LinkState.Live) update(connection.copy(state = LinkState.Live, message = null))
            onTelemetry(values)
        }
    }

    private fun pulseSilenceMessage(): String = when {
        pulseSampleReceived -> t(R.string.heart_rate_data_stopped)
        pulsePacketSeen -> t(R.string.bluetooth_is_sending_data_in_an_unrecognized)
        else -> t(R.string.the_heart_rate_sensor_connected_without_sending)
    }

    private fun sortedDevices() = found.values.sortedWith(
        compareByDescending<NearbyDevice> { it.advertisesService }
            .thenByDescending { profile == SensorProfile.Vesc && it.likelyVesc }
            .thenByDescending { it.connectedToPhone }
            .thenByDescending { it.bondedToPhone }
            .thenByDescending { !it.label.isNullOrBlank() }
            .thenBy { it.label ?: it.address },
    )

    private fun update(value: Connection) {
        if (connection != value) {
            connection = value
            onConnection(value)
        }
    }

    private fun fail(message: String, retryPulse: Boolean = false) {
        val retry = profile == SensorProfile.HeartRate && retryPulse &&
            connection.device != null && pulseReconnects < PULSE_RECONNECT_DELAYS_MS.size
        if (profile == SensorProfile.HeartRate) {
            Log.d(PULSE_LOG, "Closed: subscribed=$pulseSubscribed, packet=$pulsePacketSeen, sample=$pulseSampleReceived, reconnect=$retry. $message")
        }
        close()
        if (retry) {
            update(connection.copy(state = LinkState.Connecting, message = t(R.string.reconnecting_heart_rate_sensor)))
            main.postDelayed(reconnectPulse, PULSE_RECONNECT_DELAYS_MS[pulseReconnects++])
        } else {
            update(connection.copy(state = LinkState.Error, message = message, found = sortedDevices()))
        }
    }

    private fun stopScan() {
        main.removeCallbacks(finishScan)
        val active = scanCallback ?: return
        scanCallback = null
        runCatching { adapter?.bluetoothLeScanner?.stopScan(active) }
    }

    private fun close() {
        stopScan()
        main.removeCallbacks(connectTimeout)
        main.removeCallbacks(poll)
        main.removeCallbacks(reconnectPulse)
        clearDecoder()
        input = null
        exclusiveGatt = null
        writePending = false
        pulseSubscribed = false
        pulsePacketSeen = false
        pulseSampleReceived = false
        val client = gatt
        gatt = null
        if (client == null) return
        if (profile == SensorProfile.HeartRate) {
            retiringGatt = client
            if (runCatching { client.disconnect() }.isSuccess) {
                main.postDelayed(gattReleaseTimeout, 2_000)
            } else finishGattRelease()
        } else {
            runCatching { client.disconnect() }
            runCatching { client.close() }
        }
    }

    private fun finishGattRelease() {
        val client = retiringGatt ?: return
        retiringGatt = null
        main.removeCallbacks(gattReleaseTimeout)
        runCatching { client.close() }
        val next = queuedPulseDevice
        queuedPulseDevice = null
        if (next != null) openGatt(next)
    }

    private fun Handler.postUpdate(action: () -> Unit) {
        post { action() }
    }

    private companion object {
        const val PULSE_LOG = "DashboardPulse"
        val PULSE_RECONNECT_DELAYS_MS = longArrayOf(1_000L, 4_000L)
        val CCCD: UUID = UUID.fromString("00002902-0000-1000-8000-00805f9b34fb")
    }
}


internal enum class SensorProfile(
    private val labelRes: Int,
    val service: UUID,
    val notifications: UUID,
    val requestCharacteristic: UUID? = null,
    val request: ByteArray? = null,
    val staleAfterMs: Long = HEART_RATE_FRESHNESS_MS,
    val dropAfterMs: Long = 15000,
) {
    Vesc(
        R.string.vesc_name,
        UUID.fromString("6e400001-b5a3-f393-e0a9-e50e24dcca9e"),
        UUID.fromString("6e400003-b5a3-f393-e0a9-e50e24dcca9e"),
        UUID.fromString("6e400002-b5a3-f393-e0a9-e50e24dcca9e"),
        VescProtocol.telemetryRequest(),
        staleAfterMs = 2500,
        dropAfterMs = 7000,
    ),
    HeartRate(
        R.string.heart_rate_sensor,
        UUID.fromString("0000180d-0000-1000-8000-00805f9b34fb"),
        UUID.fromString("00002a37-0000-1000-8000-00805f9b34fb"),
    );

    val label get() = t(labelRes)
}
