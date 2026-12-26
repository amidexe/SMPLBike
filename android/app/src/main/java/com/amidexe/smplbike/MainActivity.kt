package com.amidexe.smplbike

import android.Manifest
import android.bluetooth.BluetoothAdapter
import android.companion.AssociationInfo
import android.companion.CompanionDeviceManager
import android.content.Intent
import android.content.IntentSender
import android.content.pm.ActivityInfo
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material.ripple.RippleAlpha
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.LocalRippleConfiguration
import androidx.compose.material3.RippleConfiguration
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.annotation.RequiresApi
import androidx.core.view.WindowCompat

@OptIn(ExperimentalMaterial3Api::class)
private val touchRipple = RippleConfiguration(
    rippleAlpha = RippleAlpha(
        draggedAlpha = 0.16f,
        focusedAlpha = 0.10f,
        hoveredAlpha = 0.08f,
        pressedAlpha = 0f,
    ),
)

internal const val ACTION_OPEN_RIDE = "com.amidexe.smplbike.OPEN_RIDE"

class MainActivity : ComponentActivity() {
    private lateinit var model: DashboardModel
    private var pendingProfile = SensorProfile.Vesc
    private var pendingAutoRideAddress: String? = null
    private var pendingBikeConnectAddress: String? = null
    private var bluetoothMessage by mutableStateOf<String?>(null)
    private var openRideRequested by mutableStateOf(false)
    private val permissions = arrayOf(Manifest.permission.BLUETOOTH_SCAN, Manifest.permission.BLUETOOTH_CONNECT)

    private val requestPermissions = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        if (hasBluetoothPermission()) ensureBluetoothEnabled()
        else {
            pendingBikeConnectAddress = null
            bluetoothMessage = t(R.string.allow_nearby_device_access_in_android_settings)
        }
    }

    private val enableBluetooth = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        if (model.isBluetoothEnabled()) performBluetoothAction()
        else {
            pendingBikeConnectAddress = null
            bluetoothMessage = t(R.string.bluetooth_is_off)
        }
    }

    private val autoRideAssociation = registerForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) { result ->
        val address = pendingAutoRideAddress ?: return@registerForActivityResult
        val manager = getSystemService(CompanionDeviceManager::class.java)
        finishAutoRideAssociation(address.takeIf {
            result.resultCode == RESULT_OK && manager != null && AutoRideCompanion.isAssociated(manager, it)
        })
    }

    private val autoRideNotifications = registerForActivityResult(ActivityResultContracts.RequestPermission()) { }

    @OptIn(ExperimentalMaterial3Api::class)
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        model = (application as BuddyApplication).dashboardModel
        model.reconcileAutoPause()
        openRideRequested = savedInstanceState?.getBoolean("open-ride-requested")
            ?: (intent.action == ACTION_OPEN_RIDE)
        if (model.workouts.active?.pausedSinceMs != null) RideNotification.syncStopped(this)
        applyOrientation(model.portraitLocked)
        pendingProfile = savedInstanceState?.getString("bluetooth-profile")?.let(SensorProfile::valueOf)
            ?: SensorProfile.Vesc
        pendingAutoRideAddress = savedInstanceState?.getString("auto-ride-association-address")
        pendingBikeConnectAddress = savedInstanceState?.getString("bluetooth-connect-address")
        model.refreshActiveBikePresence()
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.auto(android.graphics.Color.TRANSPARENT, android.graphics.Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.auto(android.graphics.Color.TRANSPARENT, android.graphics.Color.TRANSPARENT),
        )
        val originalBrightness = window.attributes.screenBrightness
        setContent {
            val portraitLocked = model.portraitLocked
            val dark = when (model.theme) {
                ThemeMode.System -> isSystemInDarkTheme()
                ThemeMode.Light -> false
                ThemeMode.Dark -> true
            }
            SideEffect { applyOrientation(portraitLocked) }
            BikeTheme(dark) {
                CompositionLocalProvider(LocalRippleConfiguration provides touchRipple) {
                    DashboardApp(
                        model = model,
                        bluetoothMessage = bluetoothMessage,
                        openRideRequested = openRideRequested,
                        appDark = dark,
                        updateWindowAppearance = { darkBars, boostBrightness ->
                            WindowCompat.getInsetsController(window, window.decorView).apply {
                                isAppearanceLightStatusBars = !darkBars
                                isAppearanceLightNavigationBars = !darkBars
                            }
                            val brightness = if (boostBrightness) WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_FULL else originalBrightness
                            val attributes = window.attributes
                            if (attributes.screenBrightness != brightness) {
                                attributes.screenBrightness = brightness
                                window.attributes = attributes
                            }
                        },
                        onRideRequestHandled = { openRideRequested = false },
                        scan = ::startScan,
                        connectKnownBike = ::startConnectKnownBike,
                        configureAutoRide = ::configureAutoRide,
                        cancelScan = { profile ->
                            bluetoothMessage = null
                            model.stopScan(profile)
                        },
                    )
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        if (intent.action == ACTION_OPEN_RIDE) openRideRequested = true
    }

    private fun applyOrientation(portraitLocked: Boolean) {
        val orientation = if (portraitLocked) ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
            else ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
        if (requestedOrientation != orientation) requestedOrientation = orientation
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putBoolean("open-ride-requested", openRideRequested)
        outState.putString("bluetooth-profile", pendingProfile.name)
        outState.putString("auto-ride-association-address", pendingAutoRideAddress)
        outState.putString("bluetooth-connect-address", pendingBikeConnectAddress)
    }

    override fun onResume() {
        super.onResume()
        model.activityVisible = true
        model.reconcileAutoPause()
        model.healthSync.sync()
        if (hasBluetoothPermission()) {
            if (model.workouts.active?.let { it.pausedSinceMs == null } == true) WorkoutConnectionService.start(this)
            model.restoreConnections()
        }
    }

    override fun onStop() {
        super.onStop()
        model.activityVisible = false
        model.persistRideDistance()
        model.workouts.checkpoint()
    }

    override fun onDestroy() {
        if (isFinishing) {
            model.autoRideServiceScreenOpen = false
            if (model.workouts.active == null && !model.waitingForAutoRide) model.disconnectAll()
        }
        super.onDestroy()
    }

    private fun hasBluetoothPermission() = permissions.all { checkSelfPermission(it) == PackageManager.PERMISSION_GRANTED }

    @Suppress("DEPRECATION")
    private fun configureAutoRide(enabled: Boolean) {
        if (!enabled) {
            model.disableAutoRide()
            return
        }
        val address = model.rememberedDevice(SensorProfile.Vesc)?.address ?: return
        if (!model.canConfigureAutoRide || pendingAutoRideAddress != null) return
        val manager = getSystemService(CompanionDeviceManager::class.java)
        if (manager == null || !hasBluetoothPermission() || !model.isBluetoothEnabled()) {
            model.completeAutoRideSetup(null)
            return
        }
        pendingAutoRideAddress = address
        if (AutoRideCompanion.isAssociated(manager, address)) {
            finishAutoRideAssociation(address)
            return
        }
        model.beginAutoRideSetup()
        val callback = object : CompanionDeviceManager.Callback() {
            override fun onAssociationPending(intentSender: IntentSender) = showBikeAssociation(intentSender)

            @Suppress("OVERRIDE_DEPRECATION")
            override fun onDeviceFound(chooserLauncher: IntentSender) = showBikeAssociation(chooserLauncher)

            @RequiresApi(33)
            override fun onAssociationCreated(associationInfo: AssociationInfo) {
                if (associationInfo.deviceMacAddress?.toString().equals(address, ignoreCase = true)) {
                    finishAutoRideAssociation(address)
                } else finishAutoRideAssociation(null)
            }

            override fun onFailure(error: CharSequence?) = finishAutoRideAssociation(null)
        }
        runCatching {
            val request = AutoRideCompanion.request(address)
            if (Build.VERSION.SDK_INT >= 33) manager.associate(request, mainExecutor, callback)
            else manager.associate(request, callback, null)
        }.onFailure { finishAutoRideAssociation(null) }
    }

    private fun showBikeAssociation(sender: IntentSender) {
        if (pendingAutoRideAddress == null) return
        runCatching { autoRideAssociation.launch(IntentSenderRequest.Builder(sender).build()) }
            .onFailure { finishAutoRideAssociation(null) }
    }

    private fun finishAutoRideAssociation(address: String?) {
        if (pendingAutoRideAddress == null) return
        pendingAutoRideAddress = null
        model.completeAutoRideSetup(address)
        if (address != null && model.autoRideAddress == address && Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            autoRideNotifications.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }

    private fun startScan(profile: SensorProfile) {
        pendingProfile = profile
        pendingBikeConnectAddress = null
        requestBluetoothAccess()
    }

    private fun startConnectKnownBike() {
        pendingBikeConnectAddress = model.activeBike.controllerAddress ?: return
        requestBluetoothAccess()
    }

    private fun requestBluetoothAccess() {
        bluetoothMessage = null
        if (hasBluetoothPermission()) ensureBluetoothEnabled()
        else requestPermissions.launch(permissions)
    }

    private fun ensureBluetoothEnabled() {
        if (model.isBluetoothEnabled()) performBluetoothAction()
        else runCatching { enableBluetooth.launch(Intent(BluetoothAdapter.ACTION_REQUEST_ENABLE)) }
            .onFailure {
                pendingBikeConnectAddress = null
                bluetoothMessage = t(R.string.turn_on_bluetooth_in_android_settings_and)
            }
    }

    private fun performBluetoothAction() {
        val address = pendingBikeConnectAddress
        pendingBikeConnectAddress = null
        if (address == null) model.scan(pendingProfile)
        else if (model.activeBike.controllerAddress.equals(address, ignoreCase = true)) {
            model.connectRemembered(SensorProfile.Vesc)
        }
    }
}
