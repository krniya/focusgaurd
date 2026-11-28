package com.focusguard.app.data.usage

import android.app.AppOpsManager
import android.app.usage.UsageEvents
import android.app.usage.UsageStatsManager
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Process
import dagger.hilt.android.qualifiers.ApplicationContext
import java.time.LocalDate
import java.time.ZoneId
import javax.inject.Inject
import javax.inject.Singleton

fun startOfTodayMillis(): Long = LocalDate.now().atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli()

/**
 * Today's foreground time per app, computed from Android's own usage events (needs "Usage access").
 * Accurate even if FocusGuard was killed, and resets at midnight automatically.
 */
@Singleton
class UsageTracker @Inject constructor(
    @ApplicationContext private val context: Context,
) {
    private val usm = context.getSystemService(UsageStatsManager::class.java)

    fun hasPermission(): Boolean {
        val ops = context.getSystemService(AppOpsManager::class.java)
        val mode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ops.unsafeCheckOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), context.packageName)
        } else {
            @Suppress("DEPRECATION")
            ops.checkOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), context.packageName)
        }
        return mode == AppOpsManager.MODE_ALLOWED
    }

    /** package -> foreground milliseconds since midnight. Empty if permission is missing. */
    fun usageToday(): Map<String, Long> = usageBetween(startOfTodayMillis(), System.currentTimeMillis())

    /** package -> foreground milliseconds in [start, end). Empty if permission is missing or Android dropped the events. */
    fun usageBetween(start: Long, end: Long): Map<String, Long> = activityBetween(start, end).foregroundMs

    data class Activity(val foregroundMs: Map<String, Long>, val opens: Map<String, Int>)

    /**
     * Foreground time and opens per app from Android's usage events. An "open" is an app coming to the front after a
     * different app was in front (switching screens inside one app doesn't count).
     */
    fun activityBetween(start: Long, end: Long): Activity {
        if (!hasPermission()) return Activity(emptyMap(), emptyMap())
        val events = usm.queryEvents(start, end) ?: return Activity(emptyMap(), emptyMap())
        val resumedAt = HashMap<String, Long>()
        val total = HashMap<String, Long>()
        val opens = HashMap<String, Int>()
        var lastFront: String? = null
        val e = UsageEvents.Event()
        while (events.hasNextEvent()) {
            events.getNextEvent(e)
            val pkg = e.packageName ?: continue
            when (e.eventType) {
                RESUMED -> {
                    resumedAt[pkg] = e.timeStamp
                    if (pkg != lastFront) opens.merge(pkg, 1, Int::plus)
                    lastFront = pkg
                }
                PAUSED -> resumedAt.remove(pkg)?.let { total.merge(pkg, e.timeStamp - it, Long::plus) }
            }
        }
        // Apps still in the foreground right now.
        resumedAt.forEach { (pkg, t) -> total.merge(pkg, end - t, Long::plus) }
        return Activity(total, opens)
    }

    fun usageTodayMs(pkg: String): Long = usageToday()[pkg] ?: 0L

    /** Total screen time today, ignoring the launcher, System UI and FocusGuard itself. */
    fun totalScreenTime(usage: Map<String, Long>): Long = usage.filterKeys { it !in notCountedPackages() }.values.sum()

    /** Packages that aren't "screen time" (home screen, System UI, FocusGuard itself). */
    fun notCountedPackages(): Set<String> = setOf(context.packageName, "com.android.systemui") + launcherPackages()

    fun launcherPackages(): Set<String> =
        context.packageManager.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME), 0)
            .map { it.activityInfo.packageName }.toSet()

    private companion object {
        // ACTIVITY_RESUMED / ACTIVITY_PAUSED (same values as the pre-Q MOVE_TO_FOREGROUND / MOVE_TO_BACKGROUND).
        const val RESUMED = 1
        const val PAUSED = 2
    }
}
