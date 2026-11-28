package com.focusguard.app.service

import android.content.Context
import android.content.Intent
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.view.inputmethod.InputMethodManager
import com.focusguard.app.BlockActivity
import com.focusguard.app.data.ScheduleMath
import com.focusguard.app.data.apps.AppIcons
import com.focusguard.app.data.db.AppLimitEntity
import com.focusguard.app.data.db.FocusSessionEntity
import com.focusguard.app.data.db.ScheduleEntity
import com.focusguard.app.data.health.HealthStore
import com.focusguard.app.data.repo.BlockReason
import com.focusguard.app.data.repo.FocusRepository
import com.focusguard.app.data.settings.SettingsRepository
import com.focusguard.app.data.stats.StatKeys
import com.focusguard.app.data.stats.StatsRepository
import com.focusguard.app.data.usage.UsageTracker
import com.focusguard.app.pause.PauseActivity
import com.focusguard.app.pause.PauseGrants
import com.focusguard.app.ui.formatDuration
import com.focusguard.app.ui.formatMinutes
import com.focusguard.app.widget.WidgetUpdater
import com.focusguard.app.work.Notifier
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.LocalDate
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Whole-app rules, independent of HOW the app in front is detected (Regain's design):
 *  - focus sessions / schedules block focus-mode apps (BlockActivity),
 *  - daily app limits: mindful pause, "time's up", "limit reached" + Continue (PauseActivity),
 *  - 5-minute usage reminders.
 * Fed by [GuardService]'s Usage-Access monitor (always) and by the optional accessibility service (faster).
 * Showing our screens over other apps needs "Display over other apps" (or the accessibility service).
 * All public functions must be called on the main thread.
 */
@Singleton
class AppGuard @Inject constructor(
    @ApplicationContext private val ctx: Context,
    private val repository: FocusRepository,
    private val usage: UsageTracker,
    private val settings: SettingsRepository,
    private val stats: StatsRepository,
    private val health: HealthStore,
    private val overlays: com.focusguard.app.overlay.Overlays,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val main = Handler(Looper.getMainLooper())
    private var started = false

    @Volatile private var distractingPackages: Set<String> = emptySet()
    @Volatile private var openSessions: List<FocusSessionEntity> = emptyList()
    @Volatile private var schedules: List<ScheduleEntity> = emptyList()
    @Volatile private var limits: Map<String, AppLimitEntity> = emptyMap()
    @Volatile private var mindfulPause = true
    @Volatile private var strictMode = false

    private var launchers: Set<String> = emptySet()
    private var ignored: Set<String> = setOf("com.android.systemui")

    /** App in front (null while the screen is off). */
    var currentPkg: String? = null
        private set
    private var limitJob: Job? = null

    private val lastPauseAt = HashMap<String, Long>()
    private val exceededOn = HashMap<String, LocalDate>()
    private val grantEnds = HashMap<String, Runnable>()
    private val lastAppBlockAt = HashMap<String, Long>()
    private var reminder: Runnable? = null
    private var reminderPkg: String? = null
    private val reminderAnchor = HashMap<String, Long>() // start of the current 5-minute count, per app
    private val reminderLeftAt = HashMap<String, Long>() // when the app last left the front

    /** Set by the accessibility service: called when the app in front changes (hide bubble, flush Shorts time). */
    @Volatile var onForegroundChanged: ((String) -> Unit)? = null

    /** Set by the accessibility service: a real HOME press before the block page (stronger than an intent). */
    @Volatile var globalHome: (() -> Boolean)? = null

    fun start() {
        if (started) return
        started = true
        val imes = ctx.getSystemService(InputMethodManager::class.java)?.inputMethodList?.map { it.packageName }.orEmpty()
        ignored = setOf("com.android.systemui") + imes
        launchers = usage.launcherPackages()

        PauseGrants.onGrant = { pkg, until, minutes ->
            main.post {
                scheduleGrantEnd(pkg, until, minutes)
                if (currentPkg == pkg) startReminders(pkg) // (a "Continue" past the limit had stopped them)
            }
        }
        scope.launch {
            settings.settings.collect {
                strictMode = it.strictMode
                mindfulPause = it.mindfulPause
            }
        }
        scope.launch {
            repository.apps.collect { l ->
                distractingPackages = l.map { it.packageName }.toSet()
                main.post(::recheck)
            }
        }
        scope.launch { repository.openSessions.collect { openSessions = it; main.post(::recheck) } }
        scope.launch { repository.scheduleList.collect { schedules = it; main.post(::recheck) } }
        scope.launch {
            repository.appLimits.collect { l ->
                limits = l.filter { it.enabled }.associateBy { it.packageName }
                main.post { currentPkg?.let(::restartLimitTimer) }
            }
        }
        // Schedules start/stop by the clock, not by events: re-check the app in front periodically.
        scope.launch {
            var ticks = 0
            while (isActive) {
                health.heartbeat() // lets the background check notice if the system kills us
                // Keep usage snapshots fresh (every 15 min); yesterday too, so the last minutes before midnight count.
                if (ticks++ % 30 == 0) runCatching { stats.snapshotUsage(days = 2) }
                delay(30_000)
                withContext(Dispatchers.Main) { recheck() }
            }
        }
        Log.i(TAG, "AppGuard started")
    }

    // ---------- Foreground ----------

    /** The app in front changed (from the usage monitor or the accessibility service). */
    fun onForeground(pkg: String) {
        if (pkg == ctx.packageName || pkg in ignored || pkg == currentPkg) return
        currentPkg = pkg
        // A page about another app (e.g. the user went home or switched apps) goes away.
        if (overlays.shownFor != null && overlays.shownFor != pkg) overlays.dismiss()
        onForegroundChanged?.invoke(pkg)
        // Fallback opens counter; with Usage access the snapshot recounts opens from Android's own events instead.
        if (pkg !in launchers) {
            scope.launch(Dispatchers.IO) { if (!usage.hasPermission()) stats.increment(StatKeys.OPEN + pkg) }
        }
        val reason = blockReason(pkg)
        Log.d(TAG, "foreground=$pkg block=$reason")
        WidgetUpdater.refresh(ctx) // throttled; keeps screen time / limit left fresh
        if (reason != null) blockApp(pkg, reason) else restartLimitTimer(pkg)
    }

    /** Screen off: nothing is "in front"; reminders and limit timers pause. Unlocking reports the app again. */
    fun onScreenOff() {
        if (currentPkg == null) return
        Log.d(TAG, "screen off")
        currentPkg = null
        overlays.dismiss()
        limitJob?.cancel()
        limitJob = null
        stopReminders()
    }

    fun recheck() {
        val pkg = currentPkg ?: return
        blockReason(pkg)?.let { blockApp(pkg, it); return }
        // Escaped the pause sheet without choosing (or the limit is used up): ask again.
        if (limits.containsKey(pkg) && !pauseVisible()) {
            when {
                PauseGrants.activeUntil(pkg) != null -> Unit // picked a time / chose Continue: let it run
                exceededOn[pkg] == LocalDate.now() -> showPause(pkg, PauseActivity.MODE_EXCEEDED)
                mindfulPause && !PauseGrants.isOffToday(pkg) -> showPause(pkg, PauseActivity.MODE_NORMAL)
            }
        }
    }

    fun strictSessionActive(): Boolean {
        val now = System.currentTimeMillis()
        return strictMode && openSessions.any { it.endsAt > now }
    }

    fun blockReason(pkg: String): BlockReason? {
        if (pkg !in distractingPackages) return null
        val now = System.currentTimeMillis()
        return when {
            openSessions.any { it.endsAt > now } -> BlockReason.FOCUS
            schedules.any { ScheduleMath.isActive(it) } -> BlockReason.SCHEDULE
            else -> null
        }
    }

    fun blockApp(pkg: String, reason: BlockReason) {
        val now = System.currentTimeMillis()
        if (now - (lastAppBlockAt[pkg] ?: 0L) < 1500) return
        lastAppBlockAt[pkg] = now
        limitJob?.cancel()
        record(pkg, reason)
        val until = if (reason == BlockReason.FOCUS || reason == BlockReason.STRICT) {
            openSessions.filter { it.endsAt > now }.maxOfOrNull { it.endsAt } ?: 0L
        } else {
            0L
        }
        val label = AppIcons.label(ctx, pkg)
        // Regain-style: draw the page over the app (works on ColorOS, where background activity starts are blocked).
        if (overlays.available() && overlays.showBlock(reason, label, pkg, until, null, ::goHome)) {
            Log.i(TAG, "BLOCK app=$pkg reason=$reason -> overlay")
            return
        }
        val intent = BlockActivity.intent(ctx, reason, label, pkg, until)
        val home = globalHome
        if (home != null && home()) {
            Log.i(TAG, "BLOCK app=$pkg reason=$reason -> HOME + page")
            // Let the HOME transition finish first, otherwise the launcher comes up on top of the block page.
            main.postDelayed({ startSafely(intent) }, 450)
        } else {
            Log.i(TAG, "BLOCK app=$pkg reason=$reason -> page") // the page's Close goes home
            startSafely(intent)
        }
    }

    // ---------- Daily limits: mindful pause ----------

    /**
     * An app with a daily limit came to the front:
     *  - limit used up -> "limit reached" sheet (Close, or Continue after 5 s);
     *  - else the mindful pause ("How long do you want to use?") unless a picked time pass is still running;
     *  - while it stays in front: reminder notification every 5 min, sheet again when the pass or the limit ends.
     */
    private fun restartLimitTimer(pkg: String) {
        limitJob?.cancel()
        limitJob = null
        // Keep the 5-minute cadence running while the same app stays open; a different app or no limit stops it.
        if (reminderPkg != pkg || !limits.containsKey(pkg)) stopReminders()
        val limit = limits[pkg] ?: return
        limitJob = scope.launch {
            val used = usage.usageTodayMs(pkg)
            val remaining = limit.dailyLimitMinutes * 60_000L - used
            Log.i(TAG, "limit $pkg: used=${used / 1000}s remaining=${remaining / 1000}s")
            withContext(Dispatchers.Main) {
                if (currentPkg != pkg) return@withContext
                if (remaining <= 0) {
                    val pass = PauseGrants.activeUntil(pkg)
                    if (pass != null) {
                        // Chose "Continue" past the limit: let the pass run, keep reminding, ask again after it.
                        startReminders(pkg)
                        scheduleGrantEnd(pkg, pass, PauseGrants.minutes(pkg))
                    } else {
                        showPause(pkg, PauseActivity.MODE_EXCEEDED)
                    }
                    return@withContext
                }
                startReminders(pkg)
                val until = PauseGrants.activeUntil(pkg)
                when {
                    until != null -> scheduleGrantEnd(pkg, until, PauseGrants.minutes(pkg))
                    mindfulPause && !PauseGrants.isOffToday(pkg) -> showPause(pkg, PauseActivity.MODE_NORMAL)
                }
            }
            if (remaining <= 0) return@launch
            delay(remaining)
            withContext(Dispatchers.Main) {
                if (currentPkg == pkg && limits.containsKey(pkg)) showPause(pkg, PauseActivity.MODE_EXCEEDED)
            }
        }
    }

    private fun showPause(pkg: String, mode: String, minutes: Int = 0) {
        if (pauseVisible()) return
        val now = System.currentTimeMillis()
        if (now - (lastPauseAt[pkg] ?: 0L) < 1500) return
        lastPauseAt[pkg] = now
        Log.i(TAG, "PAUSE app=$pkg mode=$mode")
        if (mode == PauseActivity.MODE_EXCEEDED) {
            if (exceededOn[pkg] != LocalDate.now()) record(pkg, BlockReason.LIMIT)
            exceededOn[pkg] = LocalDate.now()
            stopReminders()
        } else {
            scope.launch(Dispatchers.IO) { stats.increment(StatKeys.PAUSE_SHOWN + pkg) }
        }
        if (overlays.available() && overlays.showPause(pkg, mode, minutes, ::goHome)) return
        startSafely(PauseActivity.intent(ctx, pkg, mode, minutes))
    }

    private fun pauseVisible(): Boolean = PauseActivity.visible || overlays.pauseShowing

    /** "Close Instagram" / "Back to home": a real HOME press when accessibility is on, otherwise the home intent. */
    private fun goHome() {
        val home = globalHome
        if (home != null && home()) return
        startSafely(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME))
    }

    /** When a picked pass ("5 mins") runs out while the app is still open, ask again. */
    private fun scheduleGrantEnd(pkg: String, until: Long, minutes: Int) {
        grantEnds.remove(pkg)?.let(main::removeCallbacks)
        val r = Runnable {
            grantEnds.remove(pkg)
            if (currentPkg == pkg && limits.containsKey(pkg)) showPause(pkg, PauseActivity.MODE_TIMES_UP, minutes)
        }
        grantEnds[pkg] = r
        main.postDelayed(r, (until - System.currentTimeMillis()).coerceAtLeast(0))
    }

    // ---------- 5-minute reminders ----------

    /**
     * "Instagram · 1h 19m used today · 41m left" every 5 minutes of a visit to the app.
     * Short interruptions (the pause sheet, a caller-ID popup, a quick app switch, screen off < 1 min) don't restart
     * the count; only being away for more than [REMINDER_AWAY_RESET_MS] does.
     */
    private fun startReminders(pkg: String) {
        if (reminderPkg == pkg && reminder != null) return // already counting for this app
        stopReminders()
        val now = System.currentTimeMillis()
        val away = now - (reminderLeftAt[pkg] ?: 0L)
        if (reminderAnchor[pkg] == null || away > REMINDER_AWAY_RESET_MS) {
            reminderAnchor[pkg] = now // a new visit
            Notifier.cancel(ctx, Notifier.idForReminder(pkg))
        }
        Log.i(TAG, "reminders start $pkg away=${away / 1000}s next in ${(REMINDER_EVERY_MS - (now - reminderAnchor[pkg]!!)) / 1000}s")
        reminderPkg = pkg
        val r = object : Runnable {
            override fun run() {
                if (currentPkg != pkg) {
                    stopReminders()
                    return
                }
                val t = System.currentTimeMillis()
                if (t - (reminderAnchor[pkg] ?: t) >= REMINDER_EVERY_MS) {
                    reminderAnchor[pkg] = t
                    Log.i(TAG, "reminder posted $pkg")
                    postReminder(pkg)
                }
                main.postDelayed(this, REMINDER_CHECK_MS)
            }
        }
        reminder = r
        main.postDelayed(r, REMINDER_CHECK_MS)
    }

    private fun stopReminders() {
        if (reminder != null) Log.i(TAG, "reminders pause $reminderPkg")
        reminder?.let(main::removeCallbacks)
        reminder = null
        reminderPkg?.let { reminderLeftAt[it] = System.currentTimeMillis() }
        reminderPkg = null
    }

    private fun postReminder(pkg: String) {
        val limit = limits[pkg] ?: return
        scope.launch(Dispatchers.IO) {
            val used = usage.usageTodayMs(pkg)
            val left = limit.dailyLimitMinutes * 60_000L - used
            val label = AppIcons.label(ctx, pkg)
            Notifier.show(
                ctx, Notifier.idForReminder(pkg), Notifier.CH_REMINDERS,
                "$label · ${formatDuration(used)} used today",
                if (left > 0) "${formatDuration(left)} left of your ${formatMinutes(limit.dailyLimitMinutes)} limit. Tap to close $label."
                else "You're over your ${formatMinutes(limit.dailyLimitMinutes)} limit. Tap to close $label.",
                Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME),
            )
        }
    }

    // ---------- helpers ----------

    /** Starting our screens from the background needs "Display over other apps" (or a bound accessibility service). */
    private fun startSafely(intent: Intent) {
        runCatching { ctx.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
            .onFailure { Log.w(TAG, "couldn't show screen (Display over other apps not allowed?)", it) }
    }

    private fun record(pkg: String, reason: BlockReason) {
        scope.launch(Dispatchers.IO) { repository.recordBlock(pkg, reason) }
    }

    private companion object {
        const val REMINDER_EVERY_MS = 5 * 60_000L
        const val REMINDER_CHECK_MS = 15_000L
        const val REMINDER_AWAY_RESET_MS = 60_000L
        const val TAG = "FocusGuard"
    }
}
