package com.focusguard.app.widget

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.SystemClock
import android.util.Log
import android.view.View
import android.widget.RemoteViews
import com.focusguard.app.MainActivity
import com.focusguard.app.R
import com.focusguard.app.data.apps.AppIcons
import com.focusguard.app.data.goals.GoalsRepository
import com.focusguard.app.data.repo.FocusRepository
import com.focusguard.app.data.settings.SettingsRepository
import com.focusguard.app.data.stats.StatKeys
import com.focusguard.app.data.stats.StatsRepository
import com.focusguard.app.data.usage.UsageTracker
import com.focusguard.app.ui.formatDuration
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.android.EntryPointAccessors
import dagger.hilt.components.SingletonComponent
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

@EntryPoint
@InstallIn(SingletonComponent::class)
interface WidgetDeps {
    fun repo(): FocusRepository
    fun settings(): SettingsRepository
    fun stats(): StatsRepository
    fun goals(): GoalsRepository
    fun usage(): UsageTracker
}

/** Home-screen widget: today's screen time, streak, Reels/Shorts, the tightest app limit, focus. */
class TodayWidget : AppWidgetProvider() {
    override fun onUpdate(context: Context, manager: AppWidgetManager, appWidgetIds: IntArray) {
        WidgetUpdater.refresh(context, force = true)
    }
}

object WidgetUpdater {
    private const val TAG = "FocusGuardWidget"
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    @Volatile private var lastRefresh = 0L

    /**
     * Recomputes and pushes the widget. Cheap no-op without widgets on the home screen; otherwise throttled to once
     * every 30 s unless [force] (e.g. a focus session just started or ended).
     */
    fun refresh(ctx: Context, force: Boolean = false) {
        val app = ctx.applicationContext
        val manager = AppWidgetManager.getInstance(app)
        val ids = manager.getAppWidgetIds(ComponentName(app, TodayWidget::class.java))
        if (ids.isEmpty()) return
        val now = System.currentTimeMillis()
        if (!force && now - lastRefresh < 30_000) return
        lastRefresh = now
        scope.launch {
            runCatching { manager.updateAppWidget(ids, build(app)) }
                .onFailure { Log.w(TAG, "widget update failed", it) }
        }
    }

    private suspend fun build(ctx: Context): RemoteViews {
        val d = EntryPointAccessors.fromApplication(ctx, WidgetDeps::class.java)
        val v = RemoteViews(ctx.packageName, R.layout.widget_today)
        val now = System.currentTimeMillis()

        // Screen time
        val usage = d.usage()
        val perApp = if (usage.hasPermission()) usage.usageToday() else null
        if (perApp != null) {
            v.setTextViewText(R.id.w_screen, formatDuration(usage.totalScreenTime(perApp)))
            v.setTextViewText(R.id.w_screen_label, "screen time today")
        } else {
            v.setTextViewText(R.id.w_screen, "–")
            v.setTextViewText(R.id.w_screen_label, "allow usage access in FocusGuard")
        }

        // Streak
        val snap = runCatching { d.goals().snapshotNow() }.getOrNull()
        val streak = snap?.streak ?: 0
        val met = snap?.today.orEmpty().filter { it.met != null }
        v.setTextViewText(
            R.id.w_streak,
            "🔥 $streak" + if (met.isNotEmpty()) "  ·  ${met.count { it.met == true }}/${met.size}" else "",
        )

        // Reels & Shorts
        val s = d.settings().current()
        val views = d.stats().sumToday(StatKeys.SHORT_VIEWS)
        v.setTextViewText(R.id.w_reels, if (s.reelsDailyAllowance > 0) "$views/${s.reelsDailyAllowance}" else "$views")
        v.setTextViewText(R.id.w_reels_label, if (s.reelsDailyAllowance > 0) "Reels allowed" else "Reels watched")

        // The app limit closest to running out
        val limits = d.repo().appLimits.first().filter { it.enabled }
        if (limits.isEmpty() || perApp == null) {
            v.setTextViewText(R.id.w_limit, "–")
            v.setTextViewText(R.id.w_limit_label, if (limits.isEmpty()) "No app limits" else "Needs usage access")
        } else {
            val tightest = limits.minBy { it.dailyLimitMinutes * 60_000L - (perApp[it.packageName] ?: 0L) }
            val left = tightest.dailyLimitMinutes * 60_000L - (perApp[tightest.packageName] ?: 0L)
            val label = AppIcons.label(ctx, tightest.packageName)
            v.setTextViewText(R.id.w_limit, if (left > 0) "${formatDuration(left)} left" else "Over")
            v.setTextViewText(R.id.w_limit_label, label)
        }

        // Focus: live countdown while a session runs, otherwise a Start button
        val session = d.repo().openSessions.first().firstOrNull { it.endsAt > now }
        if (session != null) {
            v.setViewVisibility(R.id.w_focus_timer, View.VISIBLE)
            v.setViewVisibility(R.id.w_focus_start, View.GONE)
            v.setChronometer(R.id.w_focus_timer, SystemClock.elapsedRealtime() + (session.endsAt - now), null, true)
            v.setChronometerCountDown(R.id.w_focus_timer, true)
            v.setTextViewText(R.id.w_focus_label, "Focus left")
        } else {
            v.setChronometer(R.id.w_focus_timer, SystemClock.elapsedRealtime(), null, false)
            v.setViewVisibility(R.id.w_focus_timer, View.GONE)
            v.setViewVisibility(R.id.w_focus_start, View.VISIBLE)
            v.setTextViewText(R.id.w_focus_label, "Focus")
        }

        v.setOnClickPendingIntent(R.id.w_root, open(ctx, "stats", 1))
        v.setOnClickPendingIntent(R.id.w_focus_cell, open(ctx, "focus", 2))
        return v
    }

    /** Asks the launcher to place the widget (system dialog). Falls back to a hint where pinning isn't supported. */
    fun requestPin(ctx: Context) {
        val manager = AppWidgetManager.getInstance(ctx)
        if (manager.isRequestPinAppWidgetSupported) {
            manager.requestPinAppWidget(ComponentName(ctx, TodayWidget::class.java), null, null)
        } else {
            android.widget.Toast.makeText(ctx, "Long-press the home screen → Widgets → FocusGuard", android.widget.Toast.LENGTH_LONG).show()
        }
    }

    private fun open(ctx: Context, route: String, code: Int): PendingIntent = PendingIntent.getActivity(
        ctx, code,
        Intent(ctx, MainActivity::class.java).putExtra(MainActivity.EXTRA_OPEN, route)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )
}
