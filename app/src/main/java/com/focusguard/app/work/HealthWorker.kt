package com.focusguard.app.work

import android.content.Context
import android.content.Intent
import android.provider.Settings
import android.util.Log
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.focusguard.app.MainActivity
import com.focusguard.app.Permissions
import com.focusguard.app.data.goals.GoalsRepository
import com.focusguard.app.data.goals.ReportText
import com.focusguard.app.data.health.HealthStore
import com.focusguard.app.detection.DetectionRules
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.android.EntryPointAccessors
import dagger.hilt.components.SingletonComponent
import java.time.DayOfWeek
import java.time.LocalDateTime
import java.time.temporal.IsoFields
import java.util.concurrent.TimeUnit

@EntryPoint
@InstallIn(SingletonComponent::class)
interface WorkerDeps {
    fun health(): HealthStore
    fun detection(): DetectionRules
    fun goals(): GoalsRepository
    fun usage(): com.focusguard.app.data.usage.UsageTracker
}

/**
 * Runs every ~15 minutes, fully offline:
 *  1. Blocking health: alert if the accessibility service was turned off or killed by the system.
 *  2. App updates: when Instagram/YouTube update, ask the user to open Reels/Shorts once to confirm detection.
 *  3. Weekly report: Sunday from 19:00, once per week.
 */
class HealthWorker(ctx: Context, params: WorkerParameters) : CoroutineWorker(ctx, params) {

    override suspend fun doWork(): Result {
        com.focusguard.app.service.GuardService.start(applicationContext) // Regain-style: bring the keep-alive service back
        com.focusguard.app.widget.WidgetUpdater.refresh(applicationContext, force = true)
        val deps = EntryPointAccessors.fromApplication(applicationContext, WorkerDeps::class.java)
        // Without notification permission Android drops alerts silently. Don't record anything as "sent" then,
        // so the alerts still arrive once the user allows notifications.
        if (!Permissions.notificationsAllowed(applicationContext)) {
            Log.i(TAG, "notifications not allowed; skipping alerts")
            return Result.success()
        }
        runCatching { checkService(deps.health()) }.onFailure { Log.w(TAG, "service check", it) }
        runCatching { checkAppUpdates(deps.health(), deps.detection()) }.onFailure { Log.w(TAG, "update check", it) }
        runCatching { maybeWeeklyReport(deps.health(), deps.goals()) }.onFailure { Log.w(TAG, "weekly report", it) }
        return Result.success()
    }

    private fun checkService(health: HealthStore) {
        val ctx = applicationContext
        val lastBeat = health.lastHeartbeat()
        if (lastBeat == 0L) return // never set up yet: onboarding handles that, don't nag
        // Regain-style: Usage access + "Display over other apps" are required; accessibility (Reels/Shorts) is optional.
        val usageOk = EntryPointAccessors.fromApplication(ctx, WorkerDeps::class.java).usage().hasPermission()
        val overlayOk = Permissions.canDrawOverlays(ctx)
        val stale = System.currentTimeMillis() - lastBeat > STALE_MS
        when {
            !usageOk || !overlayOk -> {
                Notifier.cancel(ctx, Notifier.ID_SERVICE_KILLED)
                if (health.shouldAlert("off", ALERT_GAP_MS)) {
                    Notifier.show(
                        ctx, Notifier.ID_SERVICE_OFF, Notifier.CH_ALERTS,
                        "Blocking is off",
                        if (!usageOk) "Usage access for FocusGuard was turned off, so app limits, focus mode and schedules aren't working. Tap to turn it back on."
                        else "\"Display over other apps\" for FocusGuard is off, so block and pause screens can't appear. Tap to allow it.",
                        if (!usageOk) Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS)
                        else Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, android.net.Uri.parse("package:${ctx.packageName}")),
                    )
                }
            }
            stale -> {
                Notifier.cancel(ctx, Notifier.ID_SERVICE_OFF)
                if (health.shouldAlert("killed", ALERT_GAP_MS)) {
                    Notifier.show(
                        ctx, Notifier.ID_SERVICE_KILLED, Notifier.CH_ALERTS,
                        "FocusGuard was stopped",
                        "Your phone paused FocusGuard in the background. Tap to open it, then allow unrestricted battery / auto-launch in Settings.",
                        Intent(ctx, MainActivity::class.java),
                    )
                }
            }
            else -> { // healthy: clear any old alert so the next problem notifies right away
                Notifier.cancel(ctx, Notifier.ID_SERVICE_OFF)
                Notifier.cancel(ctx, Notifier.ID_SERVICE_KILLED)
                health.clearAlert("off")
                health.clearAlert("killed")
            }
        }
    }

    private fun checkAppUpdates(health: HealthStore, detection: DetectionRules) {
        val ctx = applicationContext
        detection.ruleSet.features.groupBy { it.packageName }.forEach { (pkg, features) ->
            val installed = health.installedVersion(pkg) ?: return@forEach
            // Only rules we've seen working before; a version change since then needs a re-check.
            val outdated = features.filter { f -> health.verifiedVersion(f.id)?.let { it.code != installed.code } ?: false }
            if (outdated.isEmpty() || health.updateNotified(pkg) == installed.code) return@forEach
            health.setUpdateNotified(pkg, installed.code)
            val launch = ctx.packageManager.getLaunchIntentForPackage(pkg) ?: Intent(ctx, MainActivity::class.java)
            val what = outdated.joinToString(" / ") { it.label.substringAfter(' ') }
            Notifier.show(
                ctx, Notifier.idForUpdate(pkg), Notifier.CH_ALERTS,
                "${outdated.first().label.substringBefore(' ')} was updated",
                "Open $what once so FocusGuard can confirm blocking still works on version ${installed.name}.",
                launch,
            )
        }
    }

    private suspend fun maybeWeeklyReport(health: HealthStore, goals: GoalsRepository) {
        val now = LocalDateTime.now()
        if (now.dayOfWeek != DayOfWeek.SUNDAY || now.hour < 19) return
        val week = "${now.get(IsoFields.WEEK_BASED_YEAR)}-W${now.get(IsoFields.WEEK_OF_WEEK_BASED_YEAR)}"
        if (health.lastReportWeek() == week) return
        val report = goals.weeklyReport()
        Notifier.show(
            applicationContext, Notifier.ID_WEEKLY, Notifier.CH_REPORTS,
            ReportText.title(report), ReportText.body(report),
            Intent(applicationContext, MainActivity::class.java).putExtra(MainActivity.EXTRA_OPEN, "stats"),
        )
        health.setLastReportWeek(week)
    }

    companion object {
        private const val TAG = "FocusGuardWorker"
        private const val STALE_MS = 3 * 60_000L       // service heartbeats every 30 s
        private const val ALERT_GAP_MS = 6 * 3600_000L // don't repeat the same alert more than every 6 h

        fun schedule(ctx: Context) {
            WorkManager.getInstance(ctx).enqueueUniquePeriodicWork(
                "health",
                ExistingPeriodicWorkPolicy.KEEP,
                PeriodicWorkRequestBuilder<HealthWorker>(15, TimeUnit.MINUTES).build(),
            )
        }
    }
}
