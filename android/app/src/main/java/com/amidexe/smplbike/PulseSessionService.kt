package com.amidexe.smplbike

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Handler
import android.os.Looper
import android.util.Log

internal class PulseSessionService : Service() {
    override fun onBind(intent: Intent?) = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val notifications = getSystemService(NotificationManager::class.java)
        notifications.createNotificationChannel(NotificationChannel(
            CHANNEL, t(R.string.bluetooth_heart_rate), NotificationManager.IMPORTANCE_LOW,
        ))
        val notification = Notification.Builder(this, CHANNEL)
            .setContentTitle(t(R.string.app_name))
            .setContentText(t(R.string.pairing_with_heart_rate_sensor))
            .setSmallIcon(R.drawable.ic_bike)
            .setOngoing(true)
            .build()
        startForeground(1001, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE)
        if (client == null) stopSelf(startId)
        return START_NOT_STICKY
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        if ((application as BuddyApplication).dashboardModel.workouts.active != null) return
        val active = client ?: return
        active.disconnect()
        finish(this, active)
    }

    companion object {
        private const val CHANNEL = "pulse_connection"
        private val main = Handler(Looper.getMainLooper())
        private var client: BluetoothTelemetryClient<HeartRateSample>? = null
        private var pendingStop: Runnable? = null

        fun start(context: Context, pulse: BluetoothTelemetryClient<HeartRateSample>) {
            pendingStop?.let(main::removeCallbacks)
            pendingStop = null
            if (client === pulse) return
            client?.disconnect()
            client = pulse
            runCatching { context.startForegroundService(Intent(context, PulseSessionService::class.java)) }
                .onFailure { Log.w("DashboardPulse", "Cannot keep a background pulse session", it) }
        }

        fun finish(context: Context, pulse: BluetoothTelemetryClient<HeartRateSample>) {
            if (client !== pulse || pendingStop != null) return
            val app = context.applicationContext
            // Keep the service alive while Android confirms GATT disconnection.
            pendingStop = Runnable {
                pendingStop = null
                client = null
                app.stopService(Intent(app, PulseSessionService::class.java))
            }.also { main.postDelayed(it, 2300) }
        }
    }
}
