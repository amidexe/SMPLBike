package com.amidexe.smplbike

import android.Manifest
import android.app.AlarmManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.SystemClock
import android.text.format.DateUtils

internal enum class WorkoutNotificationAction(val label: Int) {
    Pause(R.string.workout_pause),
    Resume(R.string.workout_resume),
    Finish(R.string.workout_finish_short),
}

internal object RideNotification {
    const val ID = 1002
    private const val CHANNEL = "cycling_workout"

    fun ensureChannel(context: Context) {
        context.getSystemService(NotificationManager::class.java).createNotificationChannel(NotificationChannel(
            CHANNEL, t(R.string.workout_title), NotificationManager.IMPORTANCE_LOW,
        ))
    }

    fun waiting(context: Context, message: Int): Notification =
        builder(context, R.string.app_name)
            .setContentText(t(message))
            .setOngoing(true)
            .build()

    fun updateWaiting(context: Context, ready: Boolean) {
        val message = if (ready) R.string.auto_ride_waiting else R.string.auto_ride_connecting
        context.getSystemService(NotificationManager::class.java).notify(ID, waiting(context, message))
    }

    fun recording(context: Context, session: CyclingWorkout, startedMs: Long, text: String?): Notification =
        builder(context, R.string.workout_foreground)
            .setContentText(text)
            .setOngoing(true)
            .setShowWhen(true)
            .setWhen(startedMs)
            .setUsesChronometer(true)
            .addAction(action(context, session, WorkoutNotificationAction.Pause))
            .addAction(action(context, session, WorkoutNotificationAction.Finish))
            .build()

    fun distance(session: CyclingWorkout): String? = session.meters?.let {
        val units = BuddyPresentation.units
        val unit = displayedUnit(t(R.string.unit_km))
        "${format(units.distance(it / 1_000), 2)} $unit"
    }

    fun syncStopped(context: Context) {
        val session = (context.applicationContext as BuddyApplication).dashboardModel.workouts.active
        val manager = context.getSystemService(NotificationManager::class.java)
        if (session == null) {
            manager.cancel(ID)
            return
        }
        if (session.pausedSinceMs == null || Build.VERSION.SDK_INT >= 33 &&
            context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) return

        ensureChannel(context)
        manager.notify(ID, paused(context, session))
    }

    fun paused(context: Context, session: CyclingWorkout): Notification {
        val elapsed = DateUtils.formatElapsedTime(session.durationMs / 1_000)
        val text = listOfNotNull(distance(session), elapsed).joinToString(" · ")
        val title = if (session.autoResumeUntilMs == null) R.string.workout_paused_title else R.string.workout_auto_paused_title
        return builder(context, title)
            .setContentText(text)
            .addAction(action(context, session, WorkoutNotificationAction.Resume))
            .addAction(action(context, session, WorkoutNotificationAction.Finish))
            .build()
    }

    private fun builder(context: Context, title: Int): Notification.Builder {
        val open = PendingIntent.getActivity(context, 0,
            Intent(context, MainActivity::class.java)
                .setAction(ACTION_OPEN_RIDE)
                .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE)
        return Notification.Builder(context, CHANNEL)
            .setSmallIcon(R.drawable.ic_bike)
            .setContentTitle(t(title))
            .setContentIntent(open)
            .setVisibility(Notification.VISIBILITY_PUBLIC)
            .setForegroundServiceBehavior(Notification.FOREGROUND_SERVICE_IMMEDIATE)
            .setOnlyAlertOnce(true)
            .setShowWhen(false)
    }

    private fun action(context: Context, session: CyclingWorkout, command: WorkoutNotificationAction): Notification.Action {
        val pending = PendingIntent.getBroadcast(context, 0,
            Intent(context, WorkoutNotificationReceiver::class.java)
                .setAction(command.name)
                .setData(Uri.fromParts("smpl-bike-workout", session.id, null)),
            PendingIntent.FLAG_IMMUTABLE)
        return Notification.Action.Builder(null, t(command.label), pending)
            .setAuthenticationRequired(command == WorkoutNotificationAction.Finish)
            .build()
    }
}

internal object WorkoutPauseAlarm {
    const val ACTION = "com.amidexe.smplbike.WORKOUT_PAUSE_EXPIRED"

    fun schedule(context: Context, remainingMs: Long) {
        val operation = pending(context, PendingIntent.FLAG_UPDATE_CURRENT) ?: return
        context.getSystemService(AlarmManager::class.java).setAndAllowWhileIdle(
            AlarmManager.ELAPSED_REALTIME_WAKEUP, SystemClock.elapsedRealtime() + remainingMs, operation,
        )
    }

    fun cancel(context: Context) {
        val operation = pending(context, PendingIntent.FLAG_NO_CREATE) ?: return
        context.getSystemService(AlarmManager::class.java).cancel(operation)
        operation.cancel()
    }

    private fun pending(context: Context, flag: Int): PendingIntent? = PendingIntent.getBroadcast(
        context, 0, Intent(context, WorkoutNotificationReceiver::class.java).setAction(ACTION),
        flag or PendingIntent.FLAG_IMMUTABLE,
    )
}

internal class WorkoutNotificationReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val model = (context.applicationContext as BuddyApplication).dashboardModel
        model.reconcileAutoPause()
        when (intent.action) {
            Intent.ACTION_MY_PACKAGE_REPLACED, Intent.ACTION_BOOT_COMPLETED, WorkoutPauseAlarm.ACTION -> {
                if (!model.waitingForAutoRide) RideNotification.syncStopped(context)
                return
            }
        }
        val workout = model.workouts.active ?: return
        if (workout.id != intent.data?.schemeSpecificPart) return
        when (intent.action) {
            WorkoutNotificationAction.Pause.name -> if (workout.pausedSinceMs == null) model.pauseWorkout()
            WorkoutNotificationAction.Resume.name -> model.resumeWorkout()
            WorkoutNotificationAction.Finish.name -> model.finishWorkout()
        }
    }
}
