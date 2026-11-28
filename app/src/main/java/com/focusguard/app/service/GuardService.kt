package com.focusguard.app.service

import android.app.AlarmManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.IBinder
import android.os.SystemClock
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import com.focusguard.app.MainActivity
import com.focusguard.app.R

/**
 * Keeps FocusGuard's process important so phones (especially ColorOS / OxygenOS) don't kill it when it's swiped
 * out of Recents. Same idea as NoScroll's AppMonitorService + its onTaskRemoved "nudge":
 *  - a persistent, silent foreground notification,
 *  - START_STICKY,
 *  - when the task is removed from Recents, schedule an immediate restart.
 * Started from the app, the accessibility service, boot and app-update.
 */
class GuardService : Service() {

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        goForeground()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        goForeground()
        return START_STICKY
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        super.onTaskRemoved(rootIntent)
        Log.i(TAG, "task removed from Recents: scheduling restart")
        scheduleRestart(this)
    }

    private fun goForeground() {
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL, "Blocking active (keeps FocusGuard running)", NotificationManager.IMPORTANCE_MIN).apply {
                setShowBadge(false)
            },
        )
        val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        val n: Notification = NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_launcher_foreground)
            .setContentTitle("FocusGuard is active")
            .setContentText("Blocking Reels, Shorts and limited apps in the background")
            .setPriority(NotificationCompat.PRIORITY_MIN)
            .setOngoing(true)
            .setShowWhen(false)
            .setContentIntent(open)
            .build()
        runCatching {
            ServiceCompat.startForeground(this, NOTIF_ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        }.onFailure { Log.w(TAG, "startForeground failed", it) }
    }

    companion object {
        private const val TAG = "FocusGuardGuard"
        private const val CHANNEL = "guard"
        private const val NOTIF_ID = 1002

        fun start(ctx: Context) {
            runCatching { ContextCompat.startForegroundService(ctx, Intent(ctx, GuardService::class.java)) }
                .onFailure { Log.w(TAG, "start failed (background start not allowed right now)", it) }
        }

        /** Restart shortly after the app's task was swiped away (survives the process being killed). */
        fun scheduleRestart(ctx: Context) {
            val pi = PendingIntent.getForegroundService(
                ctx, 7, Intent(ctx, GuardService::class.java), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            )
            ctx.getSystemService(AlarmManager::class.java)
                .set(AlarmManager.ELAPSED_REALTIME_WAKEUP, SystemClock.elapsedRealtime() + 1500, pi)
        }
    }
}

/** Starts the guard after a reboot or an app update. */
class GuardBootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        GuardService.start(context)
    }
}
