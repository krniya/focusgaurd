package com.focusguard.app.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import com.focusguard.app.MainActivity
import com.focusguard.app.R
import com.focusguard.app.data.repo.FocusRepository
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import javax.inject.Inject

/** Keeps the process alive and shows a live countdown while a focus session is running. */
@AndroidEntryPoint
class FocusSessionService : Service() {

    @Inject lateinit var repository: FocusRepository
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var job: Job? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        ensureChannel()
        ServiceCompat.startForeground(
            this, NOTIF_ID, buildNotification(System.currentTimeMillis()),
            ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE,
        )
        job?.cancel()
        job = scope.launch {
            val session = repository.getActiveSession()
            if (session == null) {
                stopSelf()
                return@launch
            }
            if (intent?.action == ACTION_STOP) {
                repository.endSessionEarly(session.id)
                com.focusguard.app.widget.WidgetUpdater.refresh(this@FocusSessionService, force = true)
                stopSelf()
                return@launch
            }
            getSystemService(NotificationManager::class.java).notify(NOTIF_ID, buildNotification(session.endsAt))
            com.focusguard.app.widget.WidgetUpdater.refresh(this@FocusSessionService, force = true) // show the countdown
            val remaining = session.endsAt - System.currentTimeMillis()
            if (remaining > 0) delay(remaining)
            repository.completeSession(session.id)
            com.focusguard.app.widget.WidgetUpdater.refresh(this@FocusSessionService, force = true)
            stopSelf()
        }
        return START_STICKY
    }

    private fun buildNotification(endsAt: Long): Notification {
        val open = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE,
        )
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_lock_idle_lock)
            .setContentTitle("Focus session")
            .setContentText("Distracting apps are blocked")
            .setWhen(endsAt)
            .setShowWhen(true)
            .setUsesChronometer(true)
            .setChronometerCountDown(true)
            .setContentIntent(open)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .build()
    }

    private fun ensureChannel() {
        getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel(CHANNEL_ID, getString(R.string.focus_channel_name), NotificationManager.IMPORTANCE_LOW),
        )
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }

    companion object {
        private const val CHANNEL_ID = "focus_session"
        private const val NOTIF_ID = 1001
        private const val ACTION_STOP = "com.focusguard.app.STOP_SESSION"

        fun start(context: Context) {
            context.startForegroundService(Intent(context, FocusSessionService::class.java))
        }

        fun stop(context: Context) {
            context.startForegroundService(Intent(context, FocusSessionService::class.java).setAction(ACTION_STOP))
        }
    }
}
