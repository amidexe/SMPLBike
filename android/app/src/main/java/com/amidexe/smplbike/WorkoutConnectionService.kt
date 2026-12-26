package com.amidexe.smplbike

import android.Manifest
import android.app.Notification
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import android.util.Log

internal class WorkoutConnectionService : Service() {
    private val main = Handler(Looper.getMainLooper())
    private val model get() = (application as BuddyApplication).dashboardModel
    private val notifications get() = getSystemService(NotificationManager::class.java)
    private var wakeLock: PowerManager.WakeLock? = null
    private var waitWindow: AutoRideWaitWindow? = null
    private var waitAddress: String? = null
    private var workoutWhenMs: Long? = null
    private var lastWorkoutText: String? = null

    private val timeout = Runnable {
        val recording = model.workouts.active?.let { it.pausedSinceMs == null } == true
        if (waitWindow != null && !recording) {
            Log.i(AUTO_RIDE_LOG, "waiting_for_motion_timeout")
            stopSelf()
        }
    }

    override fun onBind(intent: Intent?) = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (!hasBluetoothAccess(this)) {
            stopSelf(startId)
            return START_NOT_STICKY
        }

        model.reconcileAutoPause()
        val active = model.workouts.snapshot()?.takeIf { it.pausedSinceMs == null }
        if (active != null) {
            val started = System.currentTimeMillis() - active.durationMs
            val message = RideNotification.distance(active)
            startRideNotification(RideNotification.recording(this, active, started, message))
            clearWait()
            workoutWhenMs = started
            lastWorkoutText = message
            if (wakeLock?.isHeld != true) {
                wakeLock = newWakeLock().apply { acquire() }
            }
            model.onWorkoutCheckpoint = ::refreshWorkoutNotification
            model.resumeWorkoutLinks()
            return START_STICKY
        }

        if (waitWindow != null) return START_NOT_STICKY
        val address = intent?.getStringExtra(EXTRA_ADDRESS)
        if (address == null || !model.canWaitForAutoRide(address)) {
            stopSelf(startId)
            return START_NOT_STICKY
        }
        startRideNotification(waitNotification(R.string.auto_ride_connecting))
        waitAddress = address
        waitWindow = AutoRideWaitWindow(SystemClock.elapsedRealtime())
        scheduleWaitTimeout()
        model.beginAutoRideWait(address) {
            waitWindow?.connected(SystemClock.elapsedRealtime())
            scheduleWaitTimeout()
            notifications.notify(RideNotification.ID, waitNotification(R.string.auto_ride_waiting))
        }
        return START_NOT_STICKY
    }

    private fun waitNotification(message: Int): Notification =
        model.workouts.active?.takeIf { it.autoResumeUntilMs != null }?.let { RideNotification.paused(this, it) }
            ?: RideNotification.waiting(this, message)

    private fun startRideNotification(notification: Notification) {
        RideNotification.ensureChannel(this)
        startForeground(RideNotification.ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE)
    }

    private fun refreshWorkoutNotification(session: CyclingWorkout) {
        val started = workoutWhenMs ?: return
        val message = RideNotification.distance(session)
        if (message == lastWorkoutText) return
        notifications.notify(RideNotification.ID, RideNotification.recording(this, session, started, message))
        lastWorkoutText = message
    }

    private fun scheduleWaitTimeout() {
        val window = waitWindow ?: return
        val remaining = (window.deadlineMs - SystemClock.elapsedRealtime()).coerceAtLeast(1L)
        clearWakeLock()
        wakeLock = newWakeLock().apply { acquire(remaining) }
        main.removeCallbacks(timeout)
        main.postDelayed(timeout, remaining)
    }

    private fun clearWait() {
        if (waitWindow == null) return
        main.removeCallbacks(timeout)
        waitWindow = null
        waitAddress?.let(model::endAutoRideWait)
        waitAddress = null
        clearWakeLock()
    }

    private fun newWakeLock() = getSystemService(PowerManager::class.java)
        .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "SMPLBike:ride")

    private fun clearWakeLock() {
        wakeLock?.let { if (it.isHeld) it.release() }
        wakeLock = null
    }

    override fun onDestroy() {
        model.onWorkoutCheckpoint = null
        clearWait()
        clearWakeLock()
        stopForeground(STOP_FOREGROUND_REMOVE)
        RideNotification.syncStopped(this)
        super.onDestroy()
    }

    companion object {
        private const val EXTRA_ADDRESS = "bike_address"

        private fun hasBluetoothAccess(context: Context) =
            context.checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED

        fun waitForBike(context: Context, address: String) {
            if (!hasBluetoothAccess(context)) return
            runCatching {
                context.startForegroundService(Intent(context, WorkoutConnectionService::class.java).putExtra(EXTRA_ADDRESS, address))
            }.onFailure { Log.w(AUTO_RIDE_LOG, "background_start_failed", it) }
        }

        fun start(context: Context) {
            if (!hasBluetoothAccess(context)) return
            runCatching { context.startForegroundService(Intent(context, WorkoutConnectionService::class.java)) }
                .onFailure { Log.w("WorkoutConnection", "Foreground workout service could not start", it) }
        }

        fun finish(context: Context) {
            if (!context.stopService(Intent(context, WorkoutConnectionService::class.java))) {
                RideNotification.syncStopped(context)
            }
        }
    }
}
