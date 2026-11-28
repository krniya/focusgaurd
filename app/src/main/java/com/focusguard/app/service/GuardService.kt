package com.focusguard.app.service

import android.app.AlarmManager
import android.app.KeyguardManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.app.usage.UsageEvents
import android.app.usage.UsageStatsManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ServiceInfo
import android.os.Handler
import android.os.HandlerThread
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import com.focusguard.app.MainActivity
import com.focusguard.app.R
import com.focusguard.app.data.usage.UsageTracker
import dagger.hilt.android.AndroidEntryPoint
import javax.inject.Inject

/**
 * Regain-style core service (cf. Regain's `MyMonitorService`):
 *  - a persistent, silent foreground notification; START_STICKY; restart when swiped from Recents;
 *  - a Usage-Access monitor that finds the app in front from Android's app-switch events (no accessibility needed),
 *    polling only while the screen is on and unlocked, and feeds [AppGuard] (blocks, limits, pause, reminders).
 * Started from the app, the accessibility service, boot / app update and every health check.
 */
@AndroidEntryPoint
class GuardService : Service() {

    @Inject lateinit var guard: AppGuard
    @Inject lateinit var usage: UsageTracker

    private val main = Handler(Looper.getMainLooper())
    private lateinit var monitorThread: HandlerThread
    private lateinit var monitor: Handler
    private var polling = false

    // Monitor-thread state
    private var lastQueryEnd = 0L
    private var lastResumed: String? = null
    private var lastPermissionCheck = 0L
    private var hasUsage = false

    private val poll = object : Runnable {
        override fun run() {
            if (!polling) return
            runCatching { tick() }.onFailure { Log.w(TAG, "monitor tick failed", it) }
            monitor.postDelayed(this, POLL_MS)
        }
    }

    private val screenReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            when (intent.action) {
                Intent.ACTION_SCREEN_OFF -> {
                    stopPolling()
                    guard.onScreenOff()
                }
                Intent.ACTION_SCREEN_ON, Intent.ACTION_USER_PRESENT -> startPolling()
            }
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        goForeground()
        guard.start()
        monitorThread = HandlerThread("fg-monitor").also { it.start() }
        monitor = Handler(monitorThread.looper)
        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_SCREEN_ON)
            addAction(Intent.ACTION_SCREEN_OFF)
            addAction(Intent.ACTION_USER_PRESENT)
        }
        ContextCompat.registerReceiver(this, screenReceiver, filter, ContextCompat.RECEIVER_NOT_EXPORTED)
        if (getSystemService(PowerManager::class.java).isInteractive) startPolling()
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

    override fun onDestroy() {
        stopPolling()
        runCatching { unregisterReceiver(screenReceiver) }
        monitorThread.quitSafely()
        super.onDestroy()
    }

    // ---------- Usage-Access foreground monitor ----------

    private fun startPolling() {
        if (polling) return
        polling = true
        lastQueryEnd = 0L // re-read the recent past so the app in front is reported right after unlock
        lastResumed = null
        monitor.post(poll)
    }

    private fun stopPolling() {
        polling = false
        if (::monitor.isInitialized) monitor.removeCallbacks(poll)
    }

    /** Latest ACTIVITY_RESUMED since the last query = the app in front. Reports changes to [AppGuard]. */
    private fun tick() {
        val now = System.currentTimeMillis()
        if (now - lastPermissionCheck > 5_000) {
            hasUsage = usage.hasPermission()
            lastPermissionCheck = now
        }
        if (!hasUsage) return
        if (getSystemService(KeyguardManager::class.java).isKeyguardLocked) return

        // First query after (re)start looks back further; then small overlapping windows.
        val from = if (lastQueryEnd == 0L) now - LOOKBACK_MS else lastQueryEnd - OVERLAP_MS
        val events = getSystemService(UsageStatsManager::class.java).queryEvents(from, now)
        lastQueryEnd = now
        var latestPkg: String? = null
        var latestTime = 0L
        val e = UsageEvents.Event()
        while (events.hasNextEvent()) {
            events.getNextEvent(e)
            if (e.eventType == UsageEvents.Event.ACTIVITY_RESUMED && e.timeStamp >= latestTime) {
                latestTime = e.timeStamp
                latestPkg = e.packageName
            }
        }
        val pkg = latestPkg ?: return
        if (pkg == lastResumed) return
        lastResumed = pkg
        main.post { guard.onForeground(pkg) }
    }

    // ---------- Notification ----------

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
            .setContentText("Watching app limits, focus mode and schedules")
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
        private const val POLL_MS = 700L
        private const val LOOKBACK_MS = 60 * 60_000L
        private const val OVERLAP_MS = 2_000L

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
