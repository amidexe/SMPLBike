package com.amidexe.smplbike

import android.app.Application
import android.net.Uri
import android.os.SystemClock
import android.util.Log
import android.widget.Toast
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

private const val PEDAL_DIAGNOSTIC_TAG = "NWTPedal"
private const val RIDE_DIAGNOSTIC_TAG = "NWTRideTrace"

internal enum class ThemeMode(private val labelRes: Int) { System(R.string.system_default), Light(R.string.light), Dark(R.string.dark);

    val label get() = t(labelRes)
}
internal enum class DashboardLayout(private val labelRes: Int) { Digital(R.string.digital), Compact(R.string.compact);

    val label get() = t(labelRes)
}

internal data class BikeChargeSnapshot(val percent: Double, val measuredAtMs: Long)

internal enum class BackupOperation { Exported, Imported, Failed }
internal data class BackupNotice(val operation: BackupOperation, val inserted: Int = 0, val skipped: Int = 0)

internal class DashboardModel(application: Application) : AndroidViewModel(application) {
    private val preferences = application.getSharedPreferences("dashboard", 0)
    private val bikeProfiles = BikeProfiles(preferences, application.getSharedPreferences("bike_identity", 0))
    var bikes by mutableStateOf(bikeProfiles.load())
        private set
    val activeBike get() = bikes.active
    private var trip = TripCounter()
    private var tripDevice: String? = null
    private var lastOdometer by mutableStateOf<Pair<String, Long>?>(null)
    private var odometerSavedAtMs = 0L
    private var lastCharge: Pair<String, BikeChargeSnapshot>? = null
    private var chargeSavedAtMs = 0L
    private var chargeNeedsSaving = false
    private val rideStats = RideStats()
    private fun loadRiderWeight() =
        preferences.getString("rider-weight-kg", null)?.toDoubleOrNull()?.takeIf { it.isFinite() && it > 0 } ?: 80.0
    var riderWeightKg by mutableStateOf(loadRiderWeight())
        private set

    fun saveRiderWeight(kg: Double) {
        if (!kg.isFinite() || kg <= 0) return
        preferences.edit().putString("rider-weight-kg", kg.toString()).apply()
        riderWeightKg = kg
    }

    val workoutDatabase = WorkoutDatabase(application).apply { migrateLegacy() }
    private val traceStore = WorkoutPedalTrace(
        application.noBackupFilesDir.resolve("pedal-traces"), BuildConfig.VERSION_NAME,
    )
    private val traceActions by lazy {
        Channel<() -> Unit>(256).also { actions ->
            viewModelScope.launch(Dispatchers.IO) {
                for (action in actions) {
                    try {
                        action()
                    } catch (error: Exception) {
                        if (error is CancellationException) throw error
                        Log.w(RIDE_DIAGNOSTIC_TAG, "Workout trace operation failed", error)
                    }
                }
            }
        }
    }
    val workouts = WorkoutRecorder(workoutDatabase, onDeleted = ::deleteWorkoutTrace)
    private val demoWorkouts = WorkoutRecorder()
    val displayWorkouts get() = if (demo) demoWorkouts else workouts
    private fun loadVoiceSettings() = RideVoiceSettings(
        enabled = preferences.getBoolean("ride-voice-enabled", false),
        distanceKm = preferences.getInt("ride-voice-distance", 1).takeIf { it in voiceDistanceOptions } ?: 1,
        speedKmh = preferences.getInt("ride-voice-speed", 0).takeIf { it in voiceSpeedOptions } ?: 0,
        motorTemperature = preferences.getBoolean("ride-voice-temperature", true),
    )
    var rideVoice by mutableStateOf(loadVoiceSettings())
        private set
    var rideVoiceCaption by mutableStateOf<RideVoiceCue?>(null)
        private set
    private val rideVoiceTracker = RideVoiceTracker()
    private var rideVoicePlayer: RideVoicePlayer? = null
    private var voiceCaptionTimeout: Job? = null
    private var bikeConnectionReported = false

    fun updateRideVoice(value: RideVoiceSettings) {
        rideVoice = value
        preferences.edit().putBoolean("ride-voice-enabled", value.enabled)
            .putInt("ride-voice-distance", value.distanceKm).putInt("ride-voice-speed", value.speedKmh)
            .putBoolean("ride-voice-temperature", value.motorTemperature).apply()
        if (!value.enabled) stopRideVoice()
    }

    fun previewRideVoice(cue: RideVoiceCue) {
        playRideVoice(cue, preview = true)
    }

    private fun playRideVoice(cue: RideVoiceCue, preview: Boolean = false) {
        val player = rideVoicePlayer ?: RideVoicePlayer(getApplication()).also { rideVoicePlayer = it }
        player.play(cue, preview)
    }

    private fun observeRideVoice(recorder: WorkoutRecorder, sample: Telemetry) {
        val workout = recorder.active?.takeIf { it.pausedSinceMs == null } ?: return
        val cue = rideVoiceTracker.observe(workout.id, rideVoice, recorder.distanceMeters,
            sample.speedKmh, sample.motorC, gaugeZones[GaugeMetric.Motor]) ?: return
        playRideVoice(cue)
        rideVoiceCaption = cue
        voiceCaptionTimeout?.cancel()
        voiceCaptionTimeout = viewModelScope.launch {
            delay(5_000L)
            rideVoiceCaption = null
        }
    }

    private fun stopRideVoice() {
        rideVoicePlayer?.stop()
        voiceCaptionTimeout?.cancel()
        rideVoiceCaption = null
    }

    val healthSync = WorkoutHealthSync(application, preferences, workouts, viewModelScope)
    var backupBusy by mutableStateOf(false)
        private set
    var backupNotice by mutableStateOf<BackupNotice?>(null)
        private set
    val canTransferBackup get() = canSwitchBike && !backupBusy && !healthSync.workoutActionInProgress

    fun transferBackup(uri: Uri, restore: Boolean) {
        if (!canTransferBackup) return
        backupBusy = true
        backupNotice = null
        val app = getApplication<Application>()
        viewModelScope.launch {
            try {
                val result = withContext(Dispatchers.IO) {
                    val settings = PortableSettings(app)
                    if (restore) {
                        val restored = checkNotNull(app.contentResolver.openInputStream(uri)).use { input ->
                            workoutDatabase.importHistory { add -> WorkoutArchive.read(input, add) }
                        }
                        settings.restore(restored.settings)
                        BackupNotice(BackupOperation.Imported, restored.inserted, restored.skipped)
                    } else {
                        val output = checkNotNull(app.contentResolver.openOutputStream(uri, "wt"))
                        output.use { WorkoutArchive.write(it, settings.snapshot(), workoutDatabase::exportHistory) }
                        BackupNotice(BackupOperation.Exported)
                    }
                }
                if (restore) {
                    workouts.reloadHistory()
                    reloadPortableSettings()
                }
                backupNotice = result
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                if (restore) workouts.reloadHistory()
                Log.w("SMPLBackup", "Archive operation failed", error)
                backupNotice = BackupNotice(BackupOperation.Failed)
            } finally {
                backupBusy = false
            }
        }
    }

    private fun reloadPortableSettings() {
        BuddyPresentation.initialize(getApplication())
        bikes = bikeProfiles.load()
        liveRideMode = rideProfiles.selected()
        liveProfiles = RideMode.entries.associateWith(rideProfiles::read)
        savedBatteryProfiles = BatteryPack.entries.associateWith(rideProfiles::savedBatteryProfile)
        riderWeightKg = loadRiderWeight()
        rideVoice = loadVoiceSettings()
        pulseEnabled = preferences.getBoolean("pulse-enabled", true)
        selectHeartRateRange(loadHeartRateRange())
        theme = enumPreference("theme", ThemeMode.System)
        layout = enumPreference("layout", DashboardLayout.Digital)
        dashboardCards = loadDashboardCards()
        rideCardOrder = enumOrder("ride-card-order")
        bikeHomeOrder = enumOrder("bike-home-order")
        collapsedCards = preferences.getStringSet("collapsed-cards", null).orEmpty().toSet()
        keepRideScreenOn = preferences.getBoolean("keep-ride-screen-on", true)
        portraitLocked = preferences.getBoolean("lock-portrait", true)
        rideLinearScale = preferences.getBoolean("ride-linear-scale", false)
        rideDark = preferences.getBoolean("ride-dark", true)
        rideMaxBrightness = preferences.getBoolean("ride-max-brightness", false)
        rideFocus = enumPreference("ride-focus", RideFocus.Speed)
        rideScaleSource = enumPreference("ride-scale-source", RideScaleSource.FollowCenter)
    }

    private inline fun <reified T : Enum<T>> enumPreference(key: String, default: T): T =
        enumValues<T>().find { it.name == preferences.getString(key, null) } ?: default

    private inline fun <reified T : Enum<T>> enumOrder(key: String): List<T> {
        val values = enumValues<T>()
        val saved = preferences.getString(key, null)?.split(',').orEmpty()
        return (saved.mapNotNull { name -> values.firstOrNull { it.name == name } } + values).distinct()
    }

    private var workoutCheckpoint: Job? = null
    var onWorkoutCheckpoint: ((CyclingWorkout) -> Unit)? = null
    private val workoutControlsAvailable get() = !backupBusy && batteryStatus != BatteryApplyStatus.Applying
    val canStartWorkout get() = workoutControlsAvailable && displayWorkouts.active == null
    private var autoPauseExpiry: Job? = null
    val autoRideAddress get() = activeBike.autoRideAddress
    var autoRideSetupFailed by mutableStateOf(false)
        private set
    var autoRidePairing by mutableStateOf(false)
        private set
    var waitingForAutoRide = false
        private set
    var activityVisible = false
        set(value) {
            field = value
            if (!value) clearInputDiagnostics()
        }
    var liveRideReadingsVisible = false
    var autoRideServiceScreenOpen = false
    private var autoRideOwnsConnection = false
    private var autoRideWaitingAddress: String? = null
    private var autoRideOnReady: (() -> Unit)? = null
    private var autoRideReady = false
    private var nextAutoRideDiagnosticMs = 0L
    private var autoRideBaselineMeters: Double? = null
    private var nextAutoRideWaitMs = 0L
    private val autoRideMotion = AutoRideMotion()
    private val recordingWorkout get() = workouts.active?.let { it.pausedSinceMs == null } == true
    private fun vescPollMode() = when {
        recordingWorkout -> VescPollMode.Ride
        waitingForAutoRide || !activityVisible -> VescPollMode.Idle
        liveRideReadingsVisible -> VescPollMode.Ride
        else -> VescPollMode.App
    }
    val canConfigureAutoRide get() = canSwitchBike && activeBike.controller?.autoConnect == true
    val canSwitchBike get() = !demo && workouts.active == null && !profileBusy &&
        !batteryBusy && !autoRidePairing && exchangePackets == null

    private fun saveBikes(updated: Bikes) {
        bikeProfiles.save(updated)
        bikes = updated
    }

    fun selectBike(id: String) {
        val selected = bikes.select(id)
        if (selected.activeId != bikes.activeId) switchBike(selected)
    }

    fun addBike() {
        if (!canSwitchBike) return
        val bike = bikeProfiles.newBike(bikes.profiles)
        switchBike(Bikes(bikes.profiles + bike, bike.id))
    }

    private fun switchBike(selected: Bikes) {
        if (!canSwitchBike) return
        stopBikePresence()
        closeConnection(SensorProfile.Vesc)
        saveTrip()
        tripDevice = null
        tripMeters = null
        rideStats.reset()
        rideSummary = rideStats.summary
        liveRange.reset()
        saveBikes(selected)
        liveRideMode = rideProfiles.selected()
        liveProfiles = RideMode.entries.associateWith(rideProfiles::read)
        savedBatteryProfiles = BatteryPack.entries.associateWith(rideProfiles::savedBatteryProfile)
        odometerStatus = null
        refreshActiveBikePresence()
        if (activityVisible) restoreConnections()
    }

    fun renameBike(value: String) {
        val name = value.trim().take(40).takeIf(String::isNotEmpty) ?: return
        saveBikes(bikes.updateActive(activeBike.copy(name = name)))
        activeBike.controller?.device?.let { vesc.renameLocalAlias(it, name) }
    }

    fun setBikePhotoVisible(visible: Boolean) = saveBikes(bikes.updateActive(activeBike.copy(showPhoto = visible)))

    fun setBikePhoto(id: String, uri: String?) {
        if (id == activeBike.id) saveBikes(bikes.updateActive(activeBike.copy(photoUri = uri)))
    }

    fun bikeCanUseController(address: String) = bikes.canConnectActive(address)

    fun setBikeAutoConnect(enabled: Boolean) {
        val device = activeBike.controller ?: return
        if (enabled == device.autoConnect) return
        if (!enabled) stopBikePresence()
        saveBikes(bikes.updateActive(activeBike.copy(controller = device.copy(autoConnect = enabled))))
        if (enabled) {
            refreshActiveBikePresence()
            if (activityVisible) restoreConnections()
        }
    }

    fun forgetBikeController() {
        if (!canSwitchBike) return
        stopBikePresence()
        closeConnection(SensorProfile.Vesc)
        saveBikes(bikes.updateActive(activeBike.copy(controller = null, autoRide = false)))
    }

    fun refreshActiveBikePresence() {
        val address = autoRideAddress
        autoRideSetupFailed = address != null && activeBike.controller?.autoConnect == true &&
            !AutoRideCompanion.observe(getApplication(), address, enabled = true)
    }

    private fun stopBikePresence() {
        autoRideAddress?.let { AutoRideCompanion.observe(getApplication(), it, enabled = false) }
        autoRideWaitingAddress?.let { address ->
            endAutoRideWait(address)
            WorkoutConnectionService.finish(getApplication())
        }
        nextAutoRideWaitMs = 0L
        autoRideMotion.resetEvidence()
        autoRideMotion.clearSuppression()
        autoRideSetupFailed = false
    }

    fun beginAutoRideSetup() {
        autoRidePairing = true
        autoRideSetupFailed = false
        closeConnection(SensorProfile.Vesc)
    }

    fun completeAutoRideSetup(address: String?) {
        autoRidePairing = false
        autoRideSetupFailed = address == null || !activeBike.controllerAddress.equals(address, ignoreCase = true) ||
            !AutoRideCompanion.observe(getApplication(), address, enabled = true)
        if (!autoRideSetupFailed && address != null) {
            saveBikes(bikes.updateActive(activeBike.copy(autoRide = true)))
            Log.i(AUTO_RIDE_LOG, "presence_observation_enabled")
        }
        if (activityVisible) restoreConnections()
    }

    fun disableAutoRide() {
        val address = autoRideAddress
        saveBikes(bikes.updateActive(activeBike.copy(autoRide = false)))
        autoRideSetupFailed = false
        if (address != null) AutoRideCompanion.observe(getApplication(), address, enabled = false)
        autoRideMotion.resetEvidence()
        if (waitingForAutoRide && !recordingWorkout) WorkoutConnectionService.finish(getApplication())
    }

    private fun canAutoRide(address: String): Boolean {
        val canStartOrResume = workouts.active == null || workouts.canAutoResume(address)
        return !demo && workoutControlsAvailable && canStartOrResume && !profileBusy && !autoRidePairing && !autoRideServiceScreenOpen &&
            activeBike.acceptsAutoRide(address)
    }

    fun canWaitForAutoRide(address: String): Boolean = canAutoRide(address) && !waitingForAutoRide &&
        SystemClock.elapsedRealtime() >= nextAutoRideWaitMs && isBluetoothEnabled() &&
        (connection.state == LinkState.Idle || connection.state == LinkState.Error ||
            connection.device?.address.equals(address, ignoreCase = true))

    fun beginAutoRideWait(address: String, onReady: () -> Unit) {
        waitingForAutoRide = true
        autoRideWaitingAddress = address
        autoRideOnReady = onReady
        reconnectWaitingBike(address)
        if (connection.device?.address.equals(address, ignoreCase = true) && connection.state == LinkState.Live) {
            reportAutoRideReady()
        }
    }

    private fun reportAutoRideReady() {
        if (autoRideReady) return
        autoRideReady = true
        nextAutoRideDiagnosticMs = 0L
        autoRideBaselineMeters = null
        Log.i(AUTO_RIDE_LOG, "bike_telemetry_ready")
        autoRideOnReady?.invoke()
    }

    fun reconnectWaitingBike(address: String) {
        if (waitingForAutoRide && autoRideWaitingAddress.equals(address, ignoreCase = true) && canAutoRide(address) &&
            (connection.state == LinkState.Idle || connection.state == LinkState.Error)
        ) {
            autoRideOwnsConnection = true
            autoRideReady = false
            Log.i(AUTO_RIDE_LOG, "bike_connection_requested")
            connectRemembered(SensorProfile.Vesc)
        }
    }

    fun endAutoRideWait(address: String) {
        if (!autoRideWaitingAddress.equals(address, ignoreCase = true)) return
        waitingForAutoRide = false
        if (workouts.active == null) nextAutoRideWaitMs = SystemClock.elapsedRealtime() + 60_000
        val close = autoRideOwnsConnection && !activityVisible && !recordingWorkout &&
            connection.device?.address.equals(autoRideWaitingAddress, ignoreCase = true)
        autoRideOwnsConnection = false
        autoRideWaitingAddress = null
        autoRideOnReady = null
        autoRideReady = false
        autoRideBaselineMeters = null
        if (close) closeConnection(SensorProfile.Vesc)
    }

    private fun observeAutoRide(sample: Telemetry, now: Long) {
        reconcileAutoPause()
        val address = connection.device?.address
        if (address == null || connection.state != LinkState.Live || !canAutoRide(address) ||
            (!activityVisible && !waitingForAutoRide)
        ) {
            autoRideMotion.resetEvidence()
            return
        }
        val sessionMeters = sample.sessionMeters
        if (waitingForAutoRide) {
            if (autoRideBaselineMeters == null) autoRideBaselineMeters = sessionMeters
            if (now >= nextAutoRideDiagnosticMs) {
                val delta = autoRideBaselineMeters?.let { start -> sessionMeters?.minus(start) }
                Log.i(AUTO_RIDE_LOG, "waiting_sample speed_kmh=${sample.speedKmh} distance_delta_m=$delta")
                nextAutoRideDiagnosticMs = now + 5_000L
            }
        }
        if (autoRideMotion.observe(now, sample.speedKmh, sessionMeters)) {
            if (workouts.canAutoResume(address)) {
                Log.i(AUTO_RIDE_LOG, "motion_confirmed_workout_resume")
                resumeWorkout()
            } else {
                Log.i(AUTO_RIDE_LOG, "motion_confirmed_workout_start")
                startWorkout()
            }
        }
    }

    fun startWorkout() = startWorkout(null)

    fun startPulseWorkout() {
        displayPulseRange?.let(::startWorkout)
    }

    private fun startWorkout(pulseTarget: HeartRateRange?) {
        if (!canStartWorkout) return
        if (!demo) {
            nextPedalProbeMs = 0L
            breakPedalRecording()
        }
        displayWorkouts.start(pulseTarget, connection.device?.address.takeUnless { demo })
        if (!demo) {
            traceRide { "event=start mode=${liveRideMode?.name} verified_mode=${verifiedMode?.name}" }
            startWorkoutLinks()
        }
        if (rideVoice.enabled && displayWorkouts.active != null) playRideVoice(RideVoiceCue.WorkoutStarted)
    }

    fun resumeWorkout() {
        if (!demo) reconcileAutoPause()
        if (displayWorkouts.active?.pausedSinceMs == null) return
        if (!demo) breakPedalRecording()
        displayWorkouts.resume()
        if (!demo) {
            traceRide { "event=resume mode=${liveRideMode?.name} verified_mode=${verifiedMode?.name}" }
            clearAutoPauseDeadline()
            startWorkoutLinks()
        }
    }

    private fun startWorkoutLinks() {
        WorkoutConnectionService.start(getApplication())
        resumeWorkoutLinks()
    }

    fun resumeWorkoutLinks() {
        if (workouts.active == null || workouts.active?.pausedSinceMs != null ||
            workoutCheckpoint?.isActive == true) return
        workoutCheckpoint = viewModelScope.launch {
            while (isActive) {
                if (workouts.pauseIfBikeMissing {
                    breakPedalRecording()
                    traceRide { "event=pause reason=link_timeout" }
                }) {
                    Log.i(AUTO_RIDE_LOG, "workout_paused_after_link_loss")
                    stopRideVoice()
                    stopWorkoutLinks(suppressMotion = false)
                    closeConnection(SensorProfile.Vesc)
                    reconcileAutoPause()
                    return@launch
                }
                restoreConnections()
                val session = workouts.checkpoint()
                if (session != null) onWorkoutCheckpoint?.invoke(session)
                delay(5_000)
            }
        }
    }

    fun reconcileAutoPause() {
        val remaining = workouts.autoResumeRemainingMs() ?: return
        if (remaining <= 0) {
            traceRide(includePaused = true) { "event=finish reason=link_timeout" }
            workouts.finish()
            clearAutoPauseDeadline()
            autoRideMotion.clearSuppression()
            if (waitingForAutoRide) RideNotification.updateWaiting(getApplication(), autoRideReady)
            else RideNotification.syncStopped(getApplication())
            healthSync.sync()
            Log.i(AUTO_RIDE_LOG, "workout_saved_after_auto_pause")
        } else if (autoPauseExpiry?.isActive != true) {
            WorkoutPauseAlarm.schedule(getApplication(), remaining)
            autoPauseExpiry = viewModelScope.launch {
                delay(remaining)
                autoPauseExpiry = null
                reconcileAutoPause()
            }
        }
    }

    private fun clearAutoPauseDeadline() {
        autoPauseExpiry?.cancel()
        autoPauseExpiry = null
        WorkoutPauseAlarm.cancel(getApplication())
    }

    fun pauseWorkout() {
        if (!demo) {
            breakPedalRecording()
            traceRide { "event=pause reason=manual" }
        }
        displayWorkouts.pause()
        stopRideVoice()
        if (!demo) stopWorkoutLinks()
    }

    fun finishWorkout() {
        if (!demo) {
            breakPedalRecording()
            traceRide(includePaused = true) { "event=finish reason=manual" }
        }
        displayWorkouts.finish()
        stopRideVoice()
        if (demo) return
        clearAutoPauseDeadline()
        stopWorkoutLinks()
        healthSync.sync()
    }

    fun cancelWorkout() {
        displayWorkouts.cancel()
        stopRideVoice()
        if (!demo) {
            clearAutoPauseDeadline()
            stopWorkoutLinks()
        }
    }

    private fun stopWorkoutLinks(suppressMotion: Boolean = true) {
        if (suppressMotion) autoRideMotion.suppress(SystemClock.elapsedRealtime()) else autoRideMotion.clearSuppression()
        workoutCheckpoint?.cancel()
        workoutCheckpoint = null
        WorkoutConnectionService.finish(getApplication())
        closeConnection(SensorProfile.HeartRate)
    }

    private val rideProfiles get() = RideProfiles(if (activeBike.id == BikeProfiles.PRIMARY) preferences
        else getApplication<Application>().getSharedPreferences("ride_profiles_${activeBike.id}", 0))
    private val rememberedDevices = RememberedDevices(preferences)
    private var savedPulseDevice by mutableStateOf(rememberedDevices.load(SensorProfile.HeartRate))

    var motorLimits by mutableStateOf<MotorLimits?>(null)
        private set

    var rideSummary by mutableStateOf(RideSummary())
        private set
    private var liveRideMode by mutableStateOf(rideProfiles.selected())
    private var liveProfiles by mutableStateOf(RideMode.entries.associateWith(rideProfiles::read))
    private var demoRideMode by mutableStateOf(RideMode.Trail)
    private var demoProfiles by mutableStateOf(RideMode.entries.associateWith(RideMode::lunaPreset))
    private var appliedDemoProfile = demoProfiles.getValue(demoRideMode)
    val rideMode get() = if (demo) demoRideMode else liveRideMode
    val dashboardAssistMode get() = if (demo) demoRideMode else verifiedMode ?: detectedRideMode
    val canSelectDashboardAssist get() = demo || connection.state == LinkState.Live &&
        !profileBusy
    val profiles get() = if (demo) demoProfiles else liveProfiles
    var profileStatus by mutableStateOf(ProfileStatus.Offline)
        private set
    private var pendingRideMode: RideMode? = null
    var controllerProfile by mutableStateOf<RideProfile?>(null)
        private set
    var verifiedMode by mutableStateOf<RideMode?>(null)
        private set
    private var detectedRideMode by mutableStateOf<RideMode?>(null)
    var profileCeiling by mutableStateOf<VescProfileWire.Motor?>(null)
        private set
    private var exchangePackets: Channel<ByteArray>? = null
    var odometerStatus by mutableStateOf<ProfileStatus?>(null)
        private set
    var encoderCalibration by mutableStateOf(EncoderCalibration())
        private set
    val encoderCalibrationBusy get() = encoderCalibration.stage == EncoderCalibrationStage.Detecting ||
        encoderCalibration.stage == EncoderCalibrationStage.Saving
    var m600ConfigPreset by mutableStateOf<M600ConfigPreset?>(null)
        private set
    var m600ConfigStatus by mutableStateOf(M600ConfigStatus.Idle)
        private set
    private var savedBatteryProfiles by mutableStateOf(BatteryPack.entries.associateWith(rideProfiles::savedBatteryProfile))
    var controllerBattery by mutableStateOf<ControllerBattery?>(null)
        private set
    var batteryStatus by mutableStateOf(BatteryApplyStatus.Offline)
        private set
    val batteryBusy get() = batteryStatus == BatteryApplyStatus.Loading || batteryStatus == BatteryApplyStatus.Applying
    val canReadBattery get() = !profileBusy &&
        !demo && connection.state == LinkState.Live
    val canApplyBattery get() = canReadBattery && workouts.active == null && controllerBattery != null
    val batteryCurrentCeiling get() = controllerBattery?.let(::knownDischargeCeiling)
    val canEditControllerOdometer get() = !profileBusy && !demo && workouts.active == null && connection.state == LinkState.Live
    private var verifiedLimits: ByteArray? = null
    private var pedalDisplayGraceUntilMs = 0L
    val profileBusy get() = profileStatus == ProfileStatus.Loading || profileStatus == ProfileStatus.Applying
    // Preserve the PIN from versions that used it for the individual motor settings.
    private val servicePinKey = "motor-pin-digest"

    fun checkServicePin(pin: String): Boolean =
        pinDigest(pin) == (preferences.getString(servicePinKey, null) ?: pinDigest("0000"))

    fun changeServicePin(pin: String) {
        require(pin.length == 4 && pin.all { it in '0'..'9' })
        preferences.edit().putString(servicePinKey, pinDigest(pin)).apply()
    }

    private fun pinDigest(pin: String): String = android.util.Base64.encodeToString(
        java.security.MessageDigest.getInstance("SHA-256").digest(pin.toByteArray()),
        android.util.Base64.NO_WRAP,
    )

    var connection by mutableStateOf(Connection())
        private set
    var pulseConnection by mutableStateOf(Connection())
        private set
    var pulseEnabled by mutableStateOf(preferences.getBoolean("pulse-enabled", true))
        private set
    var bpm by mutableStateOf<Int?>(null)
        private set
    var pulseStats by mutableStateOf(PulseStats())
        private set
    var heartRateRange by mutableStateOf(loadHeartRateRange())
        private set
    var gaugeZones by mutableStateOf(GaugeMetric.entries.associateWith(::loadGaugeThresholds))
        private set
    private val zones = HeartRateZones()
    var currentZone by mutableStateOf<HeartRateZone?>(null)
        private set
    var zoneChanges by mutableStateOf<List<ZoneChange>>(emptyList())
        private set
    var zoneDurationMs by mutableStateOf<Map<HeartRateZone, Long>>(emptyMap())
        private set
    var telemetry by mutableStateOf<Telemetry?>(null)
        private set
    var tripMeters by mutableStateOf<Double?>(null)
        private set
    var theme by mutableStateOf(enumPreference("theme", ThemeMode.System))
        private set
    var layout by mutableStateOf(enumPreference("layout", DashboardLayout.Digital))
        private set
    private fun loadDashboardCards() = DashboardReading.entries.filterTo(linkedSetOf()) { reading ->
        preferences.getStringSet("dashboard-cards", null)?.contains(reading.name) ?: reading.initiallyVisible
    }.toSet()
    var dashboardCards by mutableStateOf(loadDashboardCards())
        private set
    var rideCardOrder by mutableStateOf(enumOrder<RideDashboardCard>("ride-card-order"))
        private set
    var bikeHomeOrder by mutableStateOf(enumOrder<BikeHomeCard>("bike-home-order"))
        private set

    private var collapsedCards by mutableStateOf(preferences.getStringSet("collapsed-cards", null).orEmpty().toSet())
    private var demoFrame by mutableStateOf<DemoRideFrame?>(null)
    private var demoJob: Job? = null
    private var demoDriveHistory by mutableStateOf(emptyList<DriveSample>())
    private var liveDriveHistory by mutableStateOf(emptyList<DriveSample>())
    private val demoRange = RideRangeEstimator(SensorProfile.Vesc.staleAfterMs)
    private val liveRange = RideRangeEstimator(SensorProfile.Vesc.staleAfterMs)
    private var demoRangeMetres by mutableStateOf<Double?>(null)
    private var liveRangeMetres by mutableStateOf<Double?>(null)
    val displayDriveHistory get() = if (demo) demoDriveHistory else liveDriveHistory
    val demo: Boolean get() = demoFrame != null
    val displayTelemetry get() = demoFrame?.telemetry ?: telemetry
    val displayRangeMetres get() = if (demo) demoRangeMetres else liveRangeMetres
    val lastBikeCharge: BikeChargeSnapshot?
        get() {
            val address = activeBike.controllerAddress?.uppercase() ?: return null
            lastCharge?.takeIf { it.first == address }?.let { return it.second }
            val percent = Double.fromBits(preferences.getLong("battery-charge:$address", Double.NaN.toBits()))
            val measuredAtMs = preferences.getLong("battery-charge-read-at:$address", 0L)
            return if (percent in 0.0..100.0 && measuredAtMs > 0) BikeChargeSnapshot(percent, measuredAtMs) else null
        }
    val displayOdometerMeters: Long?
        get() {
            demoFrame?.let { return it.telemetry.odometerMeters }
            val address = activeBike.controllerAddress ?: return null
            return lastOdometer?.takeIf { it.first == address }?.second
                ?: preferences.getLong("odometer:$address", -1L).takeIf { it >= 0 }
        }
    val displayPedaling get() = demoFrame?.pedaling ?: pedaling
    val displayPulse get() = demoFrame?.pulse ?: bpm
    val offersPulseWorkout get() = displayPulse != null ||
        pulseEnabled && rememberedDevice(SensorProfile.HeartRate) != null
    val displayRide get() = demoFrame?.summary ?: rideSummary
    val displayTripMeters get() = demoFrame?.telemetry?.sessionMeters ?: tripMeters
    val displayPulseRange get() = heartRateRange ?: if (demo) HeartRateRange(115, 145, 155) else null

    var pedaling by mutableStateOf<LivePedaling?>(null)
        private set
    var pedalingSupported by mutableStateOf(false)
        private set
    var pedalChannelResponding by mutableStateOf(false)
        private set
    private var pedalSignal by mutableStateOf<PedalSignal?>(null)
    val canCalibratePedals get() = pedalingSupported && activeBike.supportsRiderPower(connection.device?.address, pedalSignal)
    val pedalCalibrationEnabled get() = canCalibratePedals && activeBike.estimateRiderPower
    private var nextPedalProbeMs = 0L
    private var lastPedalReplyMs = 0L
    private var lastDriveTelemetryMs = 0L
    private var powerEstimate = RiderPowerEstimate()
    private val pedalDisplay = PedalDisplay()
    private var droppedTraceEvents = 0
    private val pasTestSession = PasTestSession()
    private var observingPasTest = false
    var pasTest by mutableStateOf(pasTestSession.status)
        private set

    data class ThrottleInput(val voltage: Double, val percent: Double)

    var diagnosticThrottle by mutableStateOf<ThrottleInput?>(null)
        private set
    var diagnosticPedals by mutableStateOf<RawPedals?>(null)
        private set
    var diagnosticEncoder by mutableStateOf<VescProfileWire.RotorEncoder?>(null)
        private set
    private var observingInputDiagnostics = false
    private var nextDiagnosticThrottleRequestMs = 0L
    private var diagnosticThrottleReplyMs = 0L
    private var nextDiagnosticConfigRequestMs = 0L
    private var diagnosticConfigRequests = 0
    private val inputDiagnosticsActive get() = observingInputDiagnostics && activityVisible && !demo

    fun observeInputDiagnostics(observe: Boolean) {
        observingInputDiagnostics = observe
        clearInputDiagnostics()
        if (observe) nextPedalProbeMs = 0L
    }

    private fun clearInputDiagnostics() {
        diagnosticThrottle = null
        diagnosticPedals = null
        diagnosticEncoder = null
        nextDiagnosticThrottleRequestMs = 0L
        diagnosticThrottleReplyMs = 0L
        nextDiagnosticConfigRequestMs = 0L
        diagnosticConfigRequests = 0
    }

    private fun requestInputDiagnostics(now: Long): ByteArray? {
        if (now - diagnosticThrottleReplyMs > 2_500L) diagnosticThrottle = null
        if (now - lastPedalReplyMs > PEDAL_GAP_MS) diagnosticPedals = null
        if (now >= nextDiagnosticThrottleRequestMs) {
            nextDiagnosticThrottleRequestMs = now + 1_000L
            return VescProtocol.adcRequest()
        }
        if (diagnosticEncoder == null && diagnosticConfigRequests < 2 && now >= nextDiagnosticConfigRequestMs) {
            diagnosticConfigRequests++
            nextDiagnosticConfigRequestMs = now + 5_000L
            return VescProtocol.request(VescProfileWire.MOTOR_CONFIG)
        }
        return null
    }

    fun observePasTest(observe: Boolean) {
        observingPasTest = observe
        if (!observe) returnStockPas()
    }

    fun selectPasPercent(percent: Int) {
        if (percent == 100) {
            returnStockPas()
        } else if (observingPasTest && connection.state == LinkState.Live && !profileBusy && !demo) {
            pasTestSession.select(percent, SystemClock.elapsedRealtime())
            pasTest = pasTestSession.status
        }
    }

    fun returnStockPas() {
        pasTestSession.release()
        pasTest = pasTestSession.status
    }

    private fun requestVescExtra(): ByteArray? {
        if (connection.state != LinkState.Live) return null
        val now = SystemClock.elapsedRealtime()
        val request = pasTestSession.nextRequest(now,
            observingPasTest && !profileBusy && !demo)
        pasTest = pasTestSession.status
        return request ?: (if (inputDiagnosticsActive) requestInputDiagnostics(now) else null)
            ?: (if (vescPollMode() == VescPollMode.Ride) requestPedals() else null)
    }

    fun setMeasuredPedalCalibration(enabled: Boolean) {
        if (!canCalibratePedals || enabled == pedalCalibrationEnabled) return
        breakPedalRecording()
        powerEstimate = RiderPowerEstimate()
        pedaling = null
        saveBikes(bikes.updateActive(activeBike.copy(estimateRiderPower = enabled)))
        traceRide { "event=calibration enabled=$enabled" }
    }

    private fun breakPedalRecording() {
        pedalDisplay.flushPending(::recordWorkoutPedaling)
        workouts.breakPedaling()
        powerEstimate.resetZeroCandidate()
        pedalDisplay.reset()
    }

    private fun requestPedals(): ByteArray? {
        if (connection.state != LinkState.Live) return null
        val now = SystemClock.elapsedRealtime()
        if (pedalingSupported && now - lastPedalReplyMs > PEDAL_GAP_MS && now >= pedalDisplayGraceUntilMs) {
            if (pedalChannelResponding) traceRide(now) { "event=pedal_timeout elapsed_ms=${now - lastPedalReplyMs}" }
            pedaling = null
            pedalChannelResponding = false
            breakPedalRecording()
        }
        if (!pedalingSupported && now < nextPedalProbeMs) return null
        val workout = workouts.active != null
        nextPedalProbeMs = now + if (workout) PEDAL_GAP_MS else 15_000L
        return PedalWire.request
    }

    private fun receivePedals(raw: RawPedals) {
        val now = SystemClock.elapsedRealtime()
        if (profileStatus == ProfileStatus.Applying) {
            tracePedalReply(now, raw, null, "configuration")
            return
        }
        pedalDisplayGraceUntilMs = 0
        if (pedalSignal != null && pedalSignal != raw.signal) {
            breakPedalRecording()
            powerEstimate = RiderPowerEstimate()
        } else if (now - lastPedalReplyMs > PEDAL_GAP_MS) {
            breakPedalRecording()
        }
        pedalSignal = raw.signal
        lastPedalReplyMs = now
        if (inputDiagnosticsActive) diagnosticPedals = raw
        pedalingSupported = true
        pedalChannelResponding = true
        val sample = powerEstimate.sample(raw, now, pedalCalibrationEnabled)
        val status = when {
            !raw.fresh -> "stale"
            sample == null -> "invalid_cadence"
            raw.signal == PedalSignal.AnalogMillivolts -> "analog_millivolts"
            !pedalCalibrationEnabled -> "uncalibrated"
            else -> "accepted"
        }
        tracePedalReply(now, raw, sample, status)
        pedaling = pedalDisplay.show(sample, ::recordWorkoutPedaling)
        if (sample == null) workouts.breakPedaling()
    }

    private fun tracePedalReply(now: Long, raw: RawPedals, estimate: LivePedaling?, status: String) {
        val live = Log.isLoggable(PEDAL_DIAGNOSTIC_TAG, Log.DEBUG)
        if (!live && (workouts.active == null || workouts.active?.pausedSinceMs != null)) return
        val sample = telemetry
        val line = "event=pedals status=$status fresh=${raw.fresh} rpm=${raw.cadence} torque=${raw.count} " +
            "zero=${powerEstimate.zero} nm=${estimate?.torqueNm} watts=${estimate?.sample?.watts} " +
            "mode=${liveRideMode?.name} verified_mode=${verifiedMode?.name} " +
            "drive_age_ms=${sample?.let { now - lastDriveTelemetryMs }} speed_kmh=${sample?.speedKmh} " +
            "battery_watts=${GaugeMetric.Power.value(sample)} " +
            "motor_amps=${sample?.motorAmps}"
        if (live) Log.d(PEDAL_DIAGNOSTIC_TAG, "t=$now $line")
        traceRide(now) { line }
    }

    private fun recordWorkoutPedaling(sample: PedalSample) {
        val saved = workouts.observePedaling(sample) ?: return
        traceRide(sample.timeMs) {
            "event=recorded_pedals rpm=${saved.rpm} watts=${saved.watts} segment_start=${saved.segmentStart}"
        }
    }

    private inline fun traceRide(now: Long = SystemClock.elapsedRealtime(), includePaused: Boolean = false, details: () -> String) {
        val workout = workouts.active ?: return
        if (!includePaused && workout.pausedSinceMs != null) return
        val lost = droppedTraceEvents
        val prefix = if (lost > 0) "dropped_before=$lost " else ""
        val line = "t=$now epoch_ms=${workouts.epochAt(now)} $prefix${details()}"
        droppedTraceEvents = if (traceActions.trySend { traceStore.append(workout.id, line) }.isSuccess) 0 else lost + 1
    }

    suspend fun hasWorkoutTrace(id: String): Boolean = withContext(Dispatchers.IO) { traceStore.contains(id) }

    fun exportWorkoutTrace(id: String, uri: Uri) {
        val app = getApplication<Application>()
        viewModelScope.launch {
            traceActions.send {
                val saved = runCatching {
                    traceStore.copy(id) { checkNotNull(app.contentResolver.openOutputStream(uri, "wt")) }
                }.getOrElse {
                    Log.w(RIDE_DIAGNOSTIC_TAG, "Could not export workout trace", it)
                    false
                }
                if (!saved) viewModelScope.launch {
                    Toast.makeText(app, t(R.string.workout_trace_unavailable), Toast.LENGTH_SHORT).show()
                }
            }
        }
    }

    private fun deleteWorkoutTrace(id: String) {
        viewModelScope.launch { traceActions.send { traceStore.delete(id) } }
    }

    private val frames = VescFrameStream()
    private val vesc = BluetoothTelemetryClient(
        application, ::onConnection, ::onTelemetry, SensorProfile.Vesc,
        { frame ->
            frames.accept(frame).mapNotNull { packet ->
                exchangePackets?.trySend(packet)
                if (inputDiagnosticsActive && connection.state == LinkState.Live) {
                    VescProtocol.adcVoltages(packet)?.let { volts ->
                        VescProtocol.adcThrottle(packet)?.let { level ->
                            diagnosticThrottle = ThrottleInput(volts.first, level * 100)
                            diagnosticThrottleReplyMs = SystemClock.elapsedRealtime()
                        }
                    }
                    VescProfileWire.mt6816Encoder(packet)?.let { diagnosticEncoder = it }
                }
                VescProtocol.motorLimits(packet)?.let {
                    motorLimits = it
                    val confirmed = verifiedLimits
                    if (confirmed != null && exchangePackets == null &&
                        !VescProfileWire.verifiedLimits(packet, confirmed, ignoreAssistScale = true)
                    ) {
                        verifiedLimits = null
                        verifiedMode = null
                        detectedRideMode = null
                        profileStatus = ProfileStatus.Unconfirmed
                    }
                }
                PedalWire.read(packet)?.let(::receivePedals)
                PasTestWire.read(packet)?.let {
                    pasTestSession.receive(it, SystemClock.elapsedRealtime())
                    pasTest = pasTestSession.status
                }
                VescProtocol.telemetry(packet)
            }
        },
        frames::clear,
        ::requestVescExtra,
        vescPollMode = ::vescPollMode,
        watchVescLimits = { verifiedLimits != null && (activityVisible || recordingWorkout) },
    )
    private val heartRateBluetooth = BluetoothTelemetryClient(
        application, ::onPulseConnection, { sample -> onPulse(sample.bpm) }, SensorProfile.HeartRate,
        { bytes -> listOfNotNull(decodeHeartRate(bytes)) },
    )

    fun connectionFor(profile: SensorProfile) = when (profile) {
        SensorProfile.Vesc -> connection
        SensorProfile.HeartRate -> pulseConnection
    }

    private fun savedDevice(profile: SensorProfile) = when (profile) {
        SensorProfile.Vesc -> activeBike.controller
        SensorProfile.HeartRate -> savedPulseDevice
    }

    fun rememberedDevice(profile: SensorProfile): NearbyDevice? = savedDevice(profile)?.device

    fun restoreConnections() {
        if (demo || !isBluetoothEnabled()) return
        for (profile in SensorProfile.entries) {
            val saved = savedDevice(profile) ?: continue
            val state = connectionFor(profile).state
            val enabled = if (profile == SensorProfile.HeartRate) pulseEnabled && recordingWorkout else saved.autoConnect && !autoRidePairing
            if (enabled && (state == LinkState.Idle || state == LinkState.Error)) {
                connect(profile, saved.device)
            }
        }
    }

    fun connectRemembered(profile: SensorProfile) {
        rememberedDevice(profile)?.let { connect(profile, it) }
    }

    fun changePulseEnabled(enabled: Boolean) {
        savePulseEnabled(enabled)
        if (enabled && !demo) connectRemembered(SensorProfile.HeartRate)
        if (!enabled) heartRateBluetooth.disconnect()
    }

    fun selectPulseDevice(device: NearbyDevice) {
        savePulseEnabled(true)
        connect(SensorProfile.HeartRate, device)
    }

    private fun savePulseEnabled(enabled: Boolean) {
        pulseEnabled = enabled
        preferences.edit().putBoolean("pulse-enabled", enabled).apply()
    }

    fun forgetPulseDevice() {
        heartRateBluetooth.disconnect()
        rememberedDevices.forget(SensorProfile.HeartRate)
        savedPulseDevice = null
    }

    private fun rememberLiveDevice(profile: SensorProfile, event: Connection) {
        if (event.state != LinkState.Live) return
        val device = event.device ?: return
        val saved = savedDevice(profile)
        if (profile == SensorProfile.Vesc) {
            if (saved == null && bikeCanUseController(device.address)) {
                saveBikes(bikes.updateActive(activeBike.copy(controller = SavedDevice(device, autoConnect = true))))
            }
        } else if (saved?.device != device || !saved.autoConnect) {
            savedPulseDevice = rememberedDevices.remember(profile, device)
        }
    }

    fun saveRideProfile(mode: RideMode, profile: RideProfile) {
        if (demo) {
            if (demoProfiles[mode] != profile) demoRange.forgetProfile(mode)
            demoProfiles = demoProfiles + (mode to profile)
            return
        }
        if (liveProfiles[mode] != profile) liveRange.forgetProfile(mode)
        rideProfiles.save(mode, profile)
        liveProfiles = liveProfiles + (mode to profile)
        if (mode == verifiedMode || mode == detectedRideMode) {
            verifiedMode = null
            detectedRideMode = null
            verifiedLimits = null
            profileStatus = ProfileStatus.Ready
        }
    }

    fun batteryProfile(pack: BatteryPack): BatteryProfile = savedBatteryProfiles[pack]
        ?: controllerBattery?.takeIf { it.pack == pack && it.profile.validFor(pack) }?.profile
        ?: pack.template()

    fun defaultBatteryProfile(pack: BatteryPack): BatteryProfile {
        val installed = controllerBattery?.takeIf { it.pack == pack }?.profile
        return pack.template().copy(
            capacityAh = installed?.capacityAh,
            dischargeAmps = installed?.dischargeAmps?.takeIf { it > 0.0 },
        )
    }

    fun saveBatteryProfile(pack: BatteryPack, profile: BatteryProfile) {
        if (!profile.validFor(pack)) return
        rideProfiles.saveBatteryProfile(pack, profile)
        savedBatteryProfiles = savedBatteryProfiles + (pack to profile)
    }

    fun loadBatteryFromController() {
        if (!canReadBattery) return
        val previousStatus = profileStatus
        batteryStatus = BatteryApplyStatus.Loading
        if (!runExchange(ProfileStatus.Loading) { session ->
                val battery = session.readBattery()
                if (connection.state == LinkState.Live) {
                    battery?.let(::rememberDischargeCeiling)
                    controllerBattery = battery
                    batteryStatus = if (battery == null) BatteryApplyStatus.Unsupported else BatteryApplyStatus.Ready
                } else {
                    batteryStatus = BatteryApplyStatus.Offline
                }
                previousStatus
            }) {
            batteryStatus = BatteryApplyStatus.Offline
        }
    }

    fun applyBattery(pack: BatteryPack, profile: BatteryProfile) {
        if (!canApplyBattery || !profile.complete || !profile.validFor(pack)) return
        val previousStatus = profileStatus
        batteryStatus = BatteryApplyStatus.Applying
        if (!runExchange(ProfileStatus.Applying) { session ->
                val result = session.applyBattery(pack, profile, ::rememberDischargeCeiling)
                if (connection.state != LinkState.Live) {
                    batteryStatus = BatteryApplyStatus.Unconfirmed
                    return@runExchange previousStatus
                }
                controllerBattery = result.battery
                batteryStatus = result.status
                if (result.status == BatteryApplyStatus.Applied) {
                    result.battery?.profile?.let { saveBatteryProfile(pack, it) }
                    liveRange.reset()
                    liveRangeMetres = null
                }
                if (result.status == BatteryApplyStatus.Applied || result.status == BatteryApplyStatus.Unconfirmed) {
                    verifiedLimits = null
                    verifiedMode = null
                    detectedRideMode = null
                    ProfileStatus.Ready
                } else previousStatus
            }) {
            batteryStatus = BatteryApplyStatus.Offline
        }
    }

    private fun knownDischargeCeiling(battery: ControllerBattery): Double {
        val live = checkNotNull(battery.profile.dischargeAmps)
        val uid = battery.uid ?: return live
        return maxOf(live, preferences.getFloat("battery-current-ceiling:$uid", 0f).toDouble())
    }

    private fun rememberDischargeCeiling(battery: ControllerBattery): Double {
        val ceiling = knownDischargeCeiling(battery)
        battery.uid?.let { uid ->
            val key = "battery-current-ceiling:$uid"
            if (preferences.getFloat(key, 0f).toDouble() != ceiling) {
                preferences.edit().putFloat(key, ceiling.toFloat()).apply()
            }
        }
        return ceiling
    }

    fun loadControllerProfile() = runExchange(ProfileStatus.Loading) { session ->
        val readback = session.snapshot() ?: return@runExchange ProfileStatus.Unsupported
        val actual = VescProfileWire.lunaConfiguredProfile(readback.app, readback.motorConfig, readback.limits)
        controllerProfile = actual ?: readback.profile
        if (actual != null) {
            val matching = profiles.entries.firstOrNull { (mode, profile) ->
                !rideProfiles.hasSaved(mode) && profile.motorAmps == actual.motorAmps && profile.watts == actual.watts
            }
            if (matching != null) {
                val (mode, saved) = matching
                liveProfiles = liveProfiles + (mode to saved.copy(
                    pedalAmps = actual.pedalAmps?.coerceAtMost(actual.motorAmps ?: Double.POSITIVE_INFINITY),
                    tuning = saved.tuning.mapValues { (field, value) -> actual.tuning[field] ?: value },
                ))
            }
        }
        if (verifiedMode == rideMode && verifiedMode != null) ProfileStatus.Applied else ProfileStatus.Ready
    }

    fun readDashboardAssistMode() {
        if (demo || !canSelectDashboardAssist || dashboardAssistMode != null) return
        val previousStatus = profileStatus
        runExchange(ProfileStatus.Loading) { session ->
            val readback = session.readLunaProfile() ?: return@runExchange previousStatus
            if (connection.state != LinkState.Live) return@runExchange ProfileStatus.Offline
            detectedRideMode = VescProfileWire.matchingLunaMode(readback.motorConfig, readback.app, profiles)
            if (detectedRideMode != null) verifiedLimits = readback.limits
            ProfileStatus.Ready
        }
    }

    fun setControllerOdometer(meters: Long) {
        if (workouts.active != null) return
        val previousStatus = profileStatus
        runExchange(ProfileStatus.Applying) {
            odometerStatus = it.setOdometer(meters)
            previousStatus
        }
    }

    fun detectEncoder() = runEncoderExchange(EncoderCalibrationStage.Detecting, VescProfileSession::detectEncoder)

    fun openM600Config(uri: Uri) {
        if (m600ConfigStatus == M600ConfigStatus.Writing) return
        m600ConfigPreset = null
        m600ConfigStatus = M600ConfigStatus.Idle
        viewModelScope.launch {
            m600ConfigPreset = withContext(Dispatchers.IO) {
                runCatching {
                    getApplication<Application>().contentResolver.openInputStream(uri)?.use { input ->
                        val bytes = ByteArray(M600ConfigPreset.MAX_FILE_SIZE + 1)
                        var size = 0
                        while (size < bytes.size) {
                            val count = input.read(bytes, size, bytes.size - size)
                            if (count < 0) break
                            size += count
                        }
                        M600ConfigPreset.read(bytes.copyOf(size))
                    }
                }.getOrNull()
            }
            if (m600ConfigPreset == null) m600ConfigStatus = M600ConfigStatus.FileInvalid
        }
    }

    fun applyM600Config() {
        val preset = m600ConfigPreset ?: return
        if (!canEditControllerOdometer) return
        val previous = m600ConfigStatus
        m600ConfigStatus = M600ConfigStatus.Writing
        if (!runExchange(ProfileStatus.Applying) {
            m600ConfigStatus = it.importM600Config(preset)
            Log.i("SMPLConfig", "Motor/App result=${m600ConfigStatus.name}")
            if (m600ConfigStatus == M600ConfigStatus.Applied) {
                clearInputDiagnostics()
                encoderCalibration = EncoderCalibration()
                controllerBattery = null
                controllerProfile = null
                profileCeiling = null
                verifiedMode = null
                detectedRideMode = null
                verifiedLimits = null
                ProfileStatus.Ready
            } else ProfileStatus.Offline
        }) m600ConfigStatus = previous
    }

    fun saveEncoder() {
        val measurement = encoderCalibration.measurement ?: return
        runEncoderExchange(EncoderCalibrationStage.Saving) { it.saveEncoder(measurement) }
    }

    private fun runEncoderExchange(stage: EncoderCalibrationStage, operation: suspend (VescProfileSession) -> EncoderCalibration) {
        if (!canEditControllerOdometer) return
        val previousCalibration = encoderCalibration
        val previousStatus = profileStatus
        encoderCalibration = EncoderCalibration(stage)
        if (!runExchange(ProfileStatus.Applying) {
            encoderCalibration = operation(it)
            if (encoderCalibration.stage == EncoderCalibrationStage.Saved) clearInputDiagnostics()
            previousStatus
        }) encoderCalibration = previousCalibration
    }

    fun applyRideMode(mode: RideMode) {
        if (demo) {
            demoRideMode = mode
            appliedDemoProfile = demoProfiles.getValue(mode)
            profileStatus = ProfileStatus.Demo
            demoRangeMetres = demoFrame?.let { demoRange.estimate(it.telemetry, mode) }
            return
        }
        traceRide { "event=assist_requested mode=${mode.name} verified_mode=${verifiedMode?.name}" }
        rideProfiles.select(mode)
        liveRideMode = mode
        if (connection.state != LinkState.Live) {
            if (!profileBusy) profileStatus = ProfileStatus.Offline
            return
        }
        pendingRideMode = mode
        applyPendingRideMode()
    }

    private fun applyPendingRideMode() {
        val mode = pendingRideMode ?: return
        if (profileBusy || connection.state != LinkState.Live) return
        if (mode == verifiedMode) {
            pendingRideMode = null
            profileStatus = ProfileStatus.Applied
            return
        }
        pendingRideMode = null
        runExchange(ProfileStatus.Applying) { session ->
            traceRide { "event=assist_profile_start mode=${mode.name}" }
            val saved = profiles.getValue(mode)
            val result = session.applyLuna(mode, saved)
            traceRide { "event=assist_profile_result mode=${mode.name} result=$result" }
            if (result == ProfileStatus.Applied || result == ProfileStatus.Unconfirmed || result == ProfileStatus.Restored) {
                verifiedMode = null
                detectedRideMode = null
                verifiedLimits = null
            }
            session.verifiedLuna?.let { readback ->
                controllerProfile = VescProfileWire.lunaConfiguredProfile(readback.app, readback.motorConfig, readback.limits) ?: readback.profile
                verifiedMode = mode
                verifiedLimits = readback.limits
            }
            result
        }
    }

    private fun runExchange(
        state: ProfileStatus,
        block: suspend (VescProfileSession) -> ProfileStatus,
    ): Boolean {
        if (profileBusy || demo) return false
        if (!vesc.beginVescExchange()) {
            profileStatus = ProfileStatus.Offline
            return false
        }
        profileStatus = state
        if (state == ProfileStatus.Applying) {
            breakPedalRecording()
            traceRide { "event=config_start" }
        }
        val packets = Channel<ByteArray>(32)
        exchangePackets = packets
        viewModelScope.launch {
            try {
                val session = VescProfileSession(vesc::sendVescFrame, packets) { current ->
                    profileCeiling ?: current.also { profileCeiling = it }
                }
                val result = block(session)
                profileStatus = if (connection.state == LinkState.Live) result else ProfileStatus.Offline
            } finally {
                exchangePackets = null
                packets.close()
                if (connection.state == LinkState.Live && pedalChannelResponding) {
                    pedalDisplayGraceUntilMs = SystemClock.elapsedRealtime() + PEDAL_GAP_MS
                }
                vesc.endVescExchange(resumeTelemetry = true)
                if (profileBusy) profileStatus = ProfileStatus.Offline
                if (state == ProfileStatus.Applying) traceRide { "event=config_end status=${profileStatus.name}" }
                applyPendingRideMode()
            }
        }
        return true
    }

    fun isBluetoothEnabled() = vesc.isBluetoothEnabled()

    fun scan(profile: SensorProfile) {
        setDemoEnabled(false)
        when (profile) {
            SensorProfile.Vesc -> vesc.scan()
            SensorProfile.HeartRate -> heartRateBluetooth.scan()
        }
    }

    fun connect(profile: SensorProfile, device: NearbyDevice) {
        if (profile == SensorProfile.Vesc && (profileBusy || autoRidePairing ||
                !bikeCanUseController(device.address))) return
        setDemoEnabled(false)
        if (profile == SensorProfile.HeartRate) {
            if (savedPulseDevice?.device != device) {
                savedPulseDevice = rememberedDevices.remember(profile, device)
            }
            if (!pulseEnabled) {
                heartRateBluetooth.disconnect()
                return
            }
            if (!recordingWorkout) PulseSessionService.start(getApplication(), heartRateBluetooth)
            heartRateBluetooth.connect(device)
            return
        }
        if (tripDevice != device.address) {
            saveTrip()
            powerEstimate = RiderPowerEstimate()
            liveRange.reset()
            liveRangeMetres = null
            trip = TripCounter(Double.fromBits(preferences.getLong("trip:${device.address}", 0L)))
            tripMeters = null
            rideStats.reset()
            rideSummary = rideStats.summary
        }
        tripDevice = device.address
        vesc.connect(device)
    }

    fun disconnect(profile: SensorProfile) {
        if (profile == SensorProfile.Vesc) setBikeAutoConnect(false)
        else savedPulseDevice = rememberedDevices.disableAutoConnect(profile)
        closeConnection(profile)
    }

    private fun closeConnection(profile: SensorProfile) {
        when (profile) {
            SensorProfile.Vesc -> vesc.disconnect()
            SensorProfile.HeartRate -> heartRateBluetooth.disconnect()
        }
    }

    fun disconnectAll() {
        vesc.disconnect()
        heartRateBluetooth.disconnect()
    }

    fun stopScan(profile: SensorProfile) {
        val state = connectionFor(profile).state
        if (state == LinkState.Scanning || state == LinkState.Choosing) closeConnection(profile)
    }

    fun selectHeartRateRange(range: HeartRateRange?) {
        heartRateRange = range
        preferences.edit()
            .putInt("pulse-low", range?.low ?: 0)
            .putInt("pulse-high", range?.high ?: 0)
            .putInt("pulse-alert", range?.alert ?: 0)
            .apply()
        zones.reset()
        onPulse(bpm)
    }

    fun selectGaugeThresholds(metric: GaugeMetric, range: GaugeThresholds?) {
        require(range == null || metric.accepts(range))
        val key = "gauge:${metric.name}"
        preferences.edit().also { editor ->
            if (range == null || range == metric.defaults) {
                editor.remove("$key:warning").remove("$key:upper")
            } else {
                editor.putInt("$key:warning", range.warning).putInt("$key:upper", range.upper)
            }
        }.apply()
        gaugeZones = gaugeZones + (metric to (range ?: metric.defaults))
    }

    private fun loadGaugeThresholds(metric: GaugeMetric): GaugeThresholds? {
        val key = "gauge:${metric.name}"
        return GaugeThresholds(preferences.getInt("$key:warning", Int.MIN_VALUE),
            preferences.getInt("$key:upper", Int.MIN_VALUE)).takeIf(metric::accepts) ?: metric.defaults
    }

    private fun loadHeartRateRange(): HeartRateRange? {
        val low = preferences.getInt("pulse-low", 0)
        val high = preferences.getInt("pulse-high", 0)
        val alert = preferences.getInt("pulse-alert", 0).takeIf { it in (high + 1)..65535 }
        return if (low > 0 && high in (low + 1)..65535) HeartRateRange(low, high, alert) else null
    }

    var keepRideScreenOn by mutableStateOf(preferences.getBoolean("keep-ride-screen-on", true))
        private set
    var portraitLocked by mutableStateOf(preferences.getBoolean("lock-portrait", true))
        private set

    var rideLinearScale by mutableStateOf(preferences.getBoolean("ride-linear-scale", false))
        private set

    var rideDark by mutableStateOf(preferences.getBoolean("ride-dark", true))
        private set

    var rideMaxBrightness by mutableStateOf(preferences.getBoolean("ride-max-brightness", false))
        private set

    fun updateRideDark(dark: Boolean) {
        preferences.edit().putBoolean("ride-dark", dark).apply()
        rideDark = dark
    }

    fun updateRideBrightness(maxBrightness: Boolean) {
        preferences.edit().putBoolean("ride-max-brightness", maxBrightness).apply()
        rideMaxBrightness = maxBrightness
    }

    fun updateRideScale(linear: Boolean) {
        preferences.edit().putBoolean("ride-linear-scale", linear).apply()
        rideLinearScale = linear
    }

    var rideFocus by mutableStateOf(enumPreference("ride-focus", RideFocus.Speed))
        private set

    fun updateRideFocus(focus: RideFocus) {
        rideFocus = focus
        preferences.edit().putString("ride-focus", focus.name).apply()
    }

    var rideScaleSource by mutableStateOf(enumPreference("ride-scale-source", RideScaleSource.FollowCenter))
        private set

    fun updateRideScaleSource(source: RideScaleSource) {
        rideScaleSource = source
        preferences.edit().putString("ride-scale-source", source.name).apply()
    }

    fun updatePortraitLock(locked: Boolean) {
        preferences.edit().putBoolean("lock-portrait", locked).apply()
        portraitLocked = locked
    }

    fun updateKeepRideScreenOn(enabled: Boolean) {
        keepRideScreenOn = enabled
        preferences.edit().putBoolean("keep-ride-screen-on", enabled).apply()
    }

    fun selectTheme(value: ThemeMode) {
        theme = value
        preferences.edit().putString("theme", value.name).apply()
    }

    fun selectLayout(value: DashboardLayout) {
        layout = value
        preferences.edit().putString("layout", value.name).apply()
    }

    fun selectDashboardCards(readings: Set<DashboardReading>) {
        dashboardCards = readings.toSet()
        preferences.edit().putStringSet("dashboard-cards", readings.mapTo(hashSetOf()) { it.name }).apply()
    }

    fun isCardExpanded(id: String) = id !in collapsedCards

    fun toggleCard(id: String) {
        collapsedCards = if (id in collapsedCards) collapsedCards - id else collapsedCards + id
        preferences.edit().putStringSet("collapsed-cards", collapsedCards).apply()
    }

    fun reorderRideCard(card: RideDashboardCard, step: Int) {
        val order = moveRideCard(rideCardOrder, card, step)
        if (order == rideCardOrder) return
        rideCardOrder = order
        preferences.edit().putString("ride-card-order", order.joinToString(",") { it.name }).apply()
    }

    fun moveBikeHomeCard(card: BikeHomeCard, step: Int): Boolean {
        val order = moveDashboardCard(bikeHomeOrder, card, step)
        if (order == bikeHomeOrder) return false
        bikeHomeOrder = order
        preferences.edit().putString("bike-home-order", order.joinToString(",") { it.name }).apply()
        return true
    }

    fun setDemoEnabled(enabled: Boolean) {
        if (enabled == demo || profileBusy ||
            enabled && workouts.active != null
        ) return
        demoJob?.cancel()
        verifiedMode = null
        verifiedLimits = null
        profileStatus = if (enabled) ProfileStatus.Demo else ProfileStatus.Offline
        if (!enabled) {
            demoWorkouts.cancel()
            stopRideVoice()
            demoFrame = null
            return
        }
        disconnectAll()
        profileStatus = ProfileStatus.Demo
        val session = DemoRideSession()
        val demoPedalDisplay = PedalDisplay()
        val demoMotion = AutoRideMotion()
        val startedAt = SystemClock.elapsedRealtime()
        val initial = session.advance(0, appliedDemoProfile)
        demoFrame = initial
        demoRange.reset()
        demoRangeMetres = demoRange.observe(initial.telemetry, startedAt, demoRideMode)
        demoDriveHistory = emptyList<DriveSample>().withDriveSample(initial.telemetry, startedAt)
        demoJob = viewModelScope.launch {
            var pendingDemoWorkout = true
            while (isActive) {
                delay(350)
                val now = SystemClock.elapsedRealtime()
                val frame = session.advance(now - startedAt, appliedDemoProfile)
                if (pendingDemoWorkout) {
                    if (demoWorkouts.active != null) {
                        pendingDemoWorkout = false
                    } else if (canStartWorkout && demoMotion.observe(now, frame.telemetry.speedKmh, frame.telemetry.sessionMeters)) {
                        startWorkout()
                        pendingDemoWorkout = false
                    }
                }
                demoWorkouts.observe(frame.telemetry, now)
                observeRideVoice(demoWorkouts, frame.telemetry)
                demoWorkouts.observePulse(frame.pulse, now)
                demoWorkouts.observePedaling(frame.pedaling.sample.copy(timeMs = now))
                demoFrame = frame.copy(pedaling = checkNotNull(demoPedalDisplay.show(frame.pedaling)))
                demoRangeMetres = demoRange.observe(frame.telemetry, now, demoRideMode)
                demoDriveHistory = demoDriveHistory.withDriveSample(frame.telemetry, now)
            }
        }
    }

    fun resetTrip() {
        trip.reset()
        rideStats.reset()
        rideSummary = rideStats.summary
        saveTrip()
        tripMeters = if (telemetry?.sessionMeters != null) 0.0 else null
    }

    private fun onConnection(event: Connection) {
        if (event.state != connection.state) {
            traceRide(includePaused = true) { "event=link from=${connection.state.name} to=${event.state.name}" }
        }
        if (waitingForAutoRide && event.state == LinkState.Live && connection.state != LinkState.Live &&
            event.device?.address.equals(autoRideWaitingAddress, ignoreCase = true)
        ) {
            reportAutoRideReady()
        }
        connection = event
        rememberLiveDevice(SensorProfile.Vesc, event)
        // Reading also covers a momentary telemetry gap on the same connection.
        if (event.state != LinkState.Live && event.state != LinkState.Reading) bikeConnectionReported = false
        if (event.state == LinkState.Live && !bikeConnectionReported) {
            bikeConnectionReported = true
            if (!demo && rideVoice.enabled) playRideVoice(RideVoiceCue.ConnectionEstablished)
        }
        if (event.state != LinkState.Live) {
            autoRideMotion.resetEvidence()
            clearInputDiagnostics()
            if (encoderCalibrationBusy || m600ConfigStatus == M600ConfigStatus.Writing) exchangePackets?.close()
            else encoderCalibration = EncoderCalibration()
            if (m600ConfigStatus == M600ConfigStatus.Applied) m600ConfigStatus = M600ConfigStatus.Idle
            pedalDisplayGraceUntilMs = 0
            pendingRideMode = null
            pedaling = null
            pedalingSupported = false
            pedalSignal = null
            pedalChannelResponding = false
            pasTestSession.reset()
            pasTest = pasTestSession.status
            nextPedalProbeMs = 0L
            breakPedalRecording()
            telemetry = null
            liveRange.breakSegment()
            liveRangeMetres = null
            liveDriveHistory = emptyList()
            motorLimits = null
            controllerBattery = null
            batteryStatus = when (batteryStatus) {
                BatteryApplyStatus.Applying, BatteryApplyStatus.Unconfirmed -> BatteryApplyStatus.Unconfirmed
                else -> BatteryApplyStatus.Offline
            }
            controllerProfile = null
            profileCeiling = null
            verifiedMode = null
            detectedRideMode = null
            verifiedLimits = null
            if (!profileBusy) profileStatus = ProfileStatus.Offline
            rideStats.breakSegment()
            workouts.breakSegment()
        }
        if (event.state != LinkState.Live && event.state != LinkState.Reading) {
            saveTrip()
            trip.disconnect()
        }
    }

    private fun onPulseConnection(event: Connection) {
        if (event.state == LinkState.Live && pulseConnection.state != LinkState.Live) pulseStats = PulseStats()
        pulseConnection = event
        rememberLiveDevice(SensorProfile.HeartRate, event)
        if (event.state != LinkState.Live) onPulse(null)
        if (event.state !in listOf(LinkState.Connecting, LinkState.Reading, LinkState.Live)) {
            PulseSessionService.finish(getApplication(), heartRateBluetooth)
        }
    }

    private fun onPulse(value: Int?) {
        val now = SystemClock.elapsedRealtime()
        bpm = value
        if (value != null) {
            pulseStats = pulseStats.withSample(value)
            workouts.observePulse(value, now)
        } else workouts.breakPulse()
        zones.observe(value, heartRateRange, System.currentTimeMillis(), now)
        currentZone = zones.current
        zoneChanges = zones.changes
        zoneDurationMs = zones.durationMs
    }

    private fun onTelemetry(sample: Telemetry) {
        telemetry = sample
        val now = SystemClock.elapsedRealtime()
        lastDriveTelemetryMs = now
        val address = connection.device?.address
        val charge = sample.batteryPercent?.takeIf { it in 0.0..100.0 }
        if (address != null && charge != null) {
            val key = address.uppercase()
            val newDevice = lastCharge?.first != key
            if (newDevice) saveBatteryCharge(now)
            lastCharge = key to BikeChargeSnapshot(charge, System.currentTimeMillis())
            chargeNeedsSaving = true
            if (newDevice || now - chargeSavedAtMs >= 10_000L) saveBatteryCharge(now)
        }
        val meters = sample.odometerMeters
        if (address != null && meters != null && lastOdometer != (address to meters)) {
            val newDevice = lastOdometer?.first != address
            lastOdometer = address to meters
            if (newDevice || now - odometerSavedAtMs >= 10_000L) saveOdometer()
        }
        rideStats.observe(sample, now)
        observeAutoRide(sample, now)
        workouts.observe(sample, now, address)
        observeRideVoice(workouts, sample)
        if (profileBusy) liveRange.breakSegment()
        else liveRangeMetres = liveRange.observe(sample, now, verifiedMode)
        liveDriveHistory = liveDriveHistory.withDriveSample(sample, now)
        rideSummary = rideStats.summary
        trip.observe(sample.sessionMeters, sample.uptimeMs)
        tripMeters = trip.meters.takeIf { sample.sessionMeters != null }
    }

    private fun saveTrip() {
        tripDevice?.let { address ->
            preferences.edit().putLong("trip:$address", trip.meters.toBits()).apply()
        }
        saveOdometer()
        saveBatteryCharge(SystemClock.elapsedRealtime())
    }

    private fun saveBatteryCharge(now: Long) {
        val (address, sample) = lastCharge ?: return
        if (!chargeNeedsSaving) return
        preferences.edit()
            .putLong("battery-charge:$address", sample.percent.toBits())
            .putLong("battery-charge-read-at:$address", sample.measuredAtMs)
            .apply()
        chargeNeedsSaving = false
        chargeSavedAtMs = now
    }

    private fun saveOdometer() {
        val (address, meters) = lastOdometer ?: return
        val key = "odometer:$address"
        if (preferences.getLong(key, -1L) == meters) return
        preferences.edit().putLong(key, meters).apply()
        odometerSavedAtMs = SystemClock.elapsedRealtime()
    }

    fun persistRideDistance() = saveTrip()

    override fun onCleared() {
        stopRideVoice()
        pedalDisplay.flushPending(::recordWorkoutPedaling)
        workouts.checkpoint()
        saveTrip()
        disconnectAll()
    }
}
