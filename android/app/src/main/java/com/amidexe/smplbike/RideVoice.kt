package com.amidexe.smplbike

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.media.MediaPlayer
import androidx.annotation.RawRes
import kotlin.math.abs

internal val voiceDistanceOptions = listOf(0, 1, 2, 3, 5)
internal val voiceSpeedOptions = listOf(0, 20, 25, 30)

internal data class RideVoiceSettings(
    val enabled: Boolean = false,
    val distanceKm: Int = 1,
    val speedKmh: Int = 0,
    val motorTemperature: Boolean = true,
)

internal enum class RideVoiceCue(@RawRes val clip: Int, val priority: Int, private val value: Int? = null) {
    Distance1(R.raw.ride_distance_1, 0, 1), Distance2(R.raw.ride_distance_2, 0, 2),
    Distance3(R.raw.ride_distance_3, 0, 3), Distance5(R.raw.ride_distance_5, 0, 5),
    Speed20(R.raw.ride_speed_20, 1, 20), Speed25(R.raw.ride_speed_25, 1, 25), Speed30(R.raw.ride_speed_30, 1, 30),
    ConnectionEstablished(R.raw.ride_connection_established, 1), WorkoutStarted(R.raw.ride_workout_started, 1),
    MotorHeating(R.raw.ride_temperature_warning, 2), MotorOverheating(R.raw.ride_temperature_critical, 3);

    val isConfirmation get() = this == ConnectionEstablished || this == WorkoutStarted

    fun caption() = when (this) {
        ConnectionEstablished -> t(R.string.ride_voice_connected)
        WorkoutStarted -> t(R.string.ride_voice_workout_started)
        MotorHeating -> t(R.string.ride_voice_motor_heating)
        MotorOverheating -> t(R.string.ride_panel_motor_overheating)
        Speed20, Speed25, Speed30 -> t(R.string.ride_voice_speed_caption, value)
        else -> t(R.string.ride_voice_distance_caption, value)
    }

    companion object {
        fun distance(km: Int) = entries.firstOrNull { it.priority == 0 && it.value == km }
        fun speed(kmh: Int) = entries.firstOrNull { it.priority == 1 && it.value == kmh }
    }
}

/** Tracks transitions from workout telemetry. Fault and drivetrain settings belong to the controller. */
internal class RideVoiceTracker {
    private var workoutId: String? = null
    private var interval = 0
    private var lap: Long? = null
    private var speedLimit = 0
    private var aboveSpeedLimit = false
    private var heat = RideAlertLevel.Normal

    fun observe(
        id: String,
        settings: RideVoiceSettings,
        distanceMeters: Double?,
        speedKmh: Double?,
        motorC: Double?,
        motorThresholds: GaugeThresholds?,
    ): RideVoiceCue? {
        val newWorkout = workoutId != id
        workoutId = id
        if (newWorkout || interval != settings.distanceKm) {
            interval = settings.distanceKm
            lap = null
        }
        if (newWorkout || speedLimit != settings.speedKmh) {
            speedLimit = settings.speedKmh
            aboveSpeedLimit = false
        }
        if (newWorkout) heat = RideAlertLevel.Normal

        val nextLap = distanceMeters?.takeIf { interval > 0 && it.isFinite() && it >= 0 }
            ?.let { (it / (interval * 1000.0)).toLong() }
        val crossedDistance = nextLap != null && lap?.let { nextLap > it } == true
        if (nextLap != null) lap = maxOf(lap ?: 0, nextLap)

        val speed = speedKmh?.takeIf(Double::isFinite)?.let(::abs)
        val crossedSpeed = speedLimit > 0 && speed != null && !aboveSpeedLimit && speed >= speedLimit
        if (speed != null) aboveSpeedLimit = speedLimit > 0 && speed >= speedLimit - if (aboveSpeedLimit) 2 else 0

        val previousHeat = heat
        if (motorC != null && motorC.isFinite() && motorThresholds != null) {
            val measured = temperatureAlertLevel(motorC, motorThresholds)
            // A short retreat below a displayed limit keeps the same spoken alert latched.
            heat = when {
                previousHeat == RideAlertLevel.Critical && motorC >= motorThresholds.upper - 2 -> RideAlertLevel.Critical
                previousHeat >= RideAlertLevel.Warning && motorC >= motorThresholds.warning - 2 ->
                    maxOf(measured, RideAlertLevel.Warning)
                else -> measured
            }
        }

        if (!settings.enabled) return null
        return when {
            settings.motorTemperature && heat == RideAlertLevel.Critical && previousHeat != heat -> RideVoiceCue.MotorOverheating
            settings.motorTemperature && heat == RideAlertLevel.Warning && previousHeat == RideAlertLevel.Normal -> RideVoiceCue.MotorHeating
            crossedSpeed -> RideVoiceCue.speed(speedLimit)
            crossedDistance -> RideVoiceCue.distance(interval)
            else -> null
        }
    }
}

internal class RideVoicePlayer(context: Context) {
    private val manager = context.getSystemService(AudioManager::class.java)
    private val attributes = AudioAttributes.Builder()
        .setUsage(AudioAttributes.USAGE_ASSISTANCE_NAVIGATION_GUIDANCE)
        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
        .build()
    private val focus = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK)
        .setAudioAttributes(attributes)
        .setOnAudioFocusChangeListener { if (it < 0) stop() }
        .build()
    private var player: MediaPlayer? = null
    private var activeCue: RideVoiceCue? = null
    private var activePriority = -1
    private val pendingConfirmations = ArrayDeque<RideVoiceCue>()

    fun play(cue: RideVoiceCue, preview: Boolean = false) {
        if (!preview && cue.priority <= activePriority) {
            if (cue.isConfirmation && cue != activeCue && cue !in pendingConfirmations) {
                pendingConfirmations.addLast(cue)
            }
            return
        }
        if (preview) stop() else releasePlayback()
        if (manager.requestAudioFocus(focus) != AudioManager.AUDIOFOCUS_REQUEST_GRANTED) {
            pendingConfirmations.clear()
            return
        }
        val next = MediaPlayer.create(BuddyPresentation.localizedContext, cue.clip, attributes,
            AudioManager.AUDIO_SESSION_ID_GENERATE)
        if (next == null) {
            manager.abandonAudioFocusRequest(focus)
            pendingConfirmations.clear()
            return
        }
        player = next
        activeCue = cue
        activePriority = if (preview) 0 else cue.priority
        next.setOnCompletionListener {
            if (player == it) {
                releasePlayback()
                pendingConfirmations.removeFirstOrNull()?.let { cue -> play(cue) }
            }
        }
        next.setOnErrorListener { failed, _, _ ->
            if (player == failed) stop()
            true
        }
        next.start()
    }

    fun stop() {
        pendingConfirmations.clear()
        releasePlayback()
    }

    private fun releasePlayback() {
        val previous = player ?: return
        player = null
        activeCue = null
        activePriority = -1
        previous.release()
        manager.abandonAudioFocusRequest(focus)
    }
}
