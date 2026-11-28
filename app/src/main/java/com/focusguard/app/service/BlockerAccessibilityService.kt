package com.focusguard.app.service

import android.accessibilityservice.AccessibilityService
import android.graphics.Rect
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityWindowInfo
import android.view.inputmethod.InputMethodManager
import com.focusguard.app.BlockActivity
import com.focusguard.app.R
import com.focusguard.app.data.health.HealthStore
import com.focusguard.app.data.settings.SettingsRepository
import com.focusguard.app.data.stats.StatKeys
import com.focusguard.app.data.stats.StatsRepository
import com.focusguard.app.data.ScheduleMath
import com.focusguard.app.data.apps.AppIcons
import com.focusguard.app.data.db.AppLimitEntity
import com.focusguard.app.data.db.FocusSessionEntity
import com.focusguard.app.data.db.ScheduleEntity
import com.focusguard.app.data.repo.BlockReason
import com.focusguard.app.data.repo.FocusRepository
import com.focusguard.app.data.usage.UsageTracker
import com.focusguard.app.detection.DetectionRules
import com.focusguard.app.detection.FeatureSignature
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.LocalDate
import android.content.Intent
import com.focusguard.app.pause.PauseActivity
import com.focusguard.app.pause.PauseGrants
import com.focusguard.app.ui.formatDuration
import com.focusguard.app.ui.formatMinutes
import com.focusguard.app.work.Notifier
import com.focusguard.app.widget.WidgetUpdater
import javax.inject.Inject

/**
 * Heart of the app. Runs entirely on-device and never stores or transmits screen content.
 *  1. Whole-app blocks: distracting apps during a focus session or schedule, and apps over their daily limit.
 *  2. Feature blocks: Reels/Shorts -> one BACK, the rest of the app stays usable.
 */
@AndroidEntryPoint
class BlockerAccessibilityService : AccessibilityService() {

    @Inject lateinit var repository: FocusRepository
    @Inject lateinit var detection: DetectionRules
    @Inject lateinit var usage: UsageTracker
    @Inject lateinit var settings: SettingsRepository
    @Inject lateinit var stats: StatsRepository
    @Inject lateinit var health: HealthStore

    private var launchers: Set<String> = emptySet()

    // Reels/Shorts watching (tracked only while they're NOT blocked)
    private var shortPkg: String? = null
    private var shortLastSeenAt = 0L
    private var lastShortViewAt = 0L
    private var pendingShortMs = 0L

    @Volatile private var strictMode = false
    @Volatile private var allowReelsFromChats = false
    @Volatile private var reelsDailyAllowance = 0
    @Volatile private var showReelsCounter = true

    // Reels/Shorts daily allowance + floating counter (BrainPal-style)
    private lateinit var bubble: ReelsCounterBubble
    private var viewsToday = 0L
    private var viewsDay: LocalDate = LocalDate.now()
    private val hideBubble = Runnable { if (::bubble.isInitialized) bubble.hide() }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val mainHandler = Handler(Looper.getMainLooper())

    @Volatile private var enabledFeatureIds: Set<String> = emptySet()
    @Volatile private var distractingPackages: Set<String> = emptySet()
    @Volatile private var openSessions: List<FocusSessionEntity> = emptyList()
    @Volatile private var schedules: List<ScheduleEntity> = emptyList()
    @Volatile private var limits: Map<String, AppLimitEntity> = emptyMap()

    // Main-thread state
    private var ignoredPackages: Set<String> = setOf("com.android.systemui")
    private var currentPkg: String? = null
    private var limitJob: Job? = null

    // Mindful pause + 5-minute usage reminders for apps with a daily limit
    @Volatile private var mindfulPause = true
    private val lastPauseAt = HashMap<String, Long>()
    private val exceededOn = HashMap<String, LocalDate>()
    private val grantEnds = HashMap<String, Runnable>()
    private var reminder: Runnable? = null
    private var reminderPkg: String? = null
    private val reminderAnchor = HashMap<String, Long>() // start of the current 5-minute count, per app
    private val reminderLeftAt = HashMap<String, Long>() // when the app last left the front
    private val lastAppBlockAt = HashMap<String, Long>()
    private var lastReelsActionAt = 0L
    /** Packages where we pressed BACK for Reels/Shorts and wait for a user scroll/tap before blocking again. */
    private val disarmed = mutableSetOf<String>()

    override fun onServiceConnected() {
        super.onServiceConnected()
        health.heartbeat()
        GuardService.start(this) // bound by the system now, so starting the foreground guard is allowed
        bubble = ReelsCounterBubble(this)
        PauseGrants.onGrant = { pkg, until, minutes ->
            mainHandler.post {
                scheduleGrantEnd(pkg, until, minutes)
                if (currentPkg == pkg) startReminders(pkg) // (a "Continue" past the limit had stopped them)
            }
        }
        scope.launch {
            val saved = runCatching { stats.sumToday(StatKeys.SHORT_VIEWS) }.getOrDefault(0L)
            withContext(Dispatchers.Main) {
                viewsDay = LocalDate.now()
                viewsToday = saved
            }
        }
        val imes = getSystemService(InputMethodManager::class.java)?.inputMethodList?.map { it.packageName }.orEmpty()
        ignoredPackages = setOf("com.android.systemui") + imes
        launchers = usage.launcherPackages()

        scope.launch {
            settings.settings.collect {
                strictMode = it.strictMode
                allowReelsFromChats = it.allowReelsFromChats
                reelsDailyAllowance = it.reelsDailyAllowance
                showReelsCounter = it.showReelsCounter
                mindfulPause = it.mindfulPause
                if (!it.showReelsCounter) mainHandler.post(hideBubble)
            }
        }
        scope.launch { repository.features.collect { l -> enabledFeatureIds = l.filter { it.enabled }.map { it.id }.toSet() } }
        scope.launch {
            repository.apps.collect { l ->
                distractingPackages = l.map { it.packageName }.toSet()
                mainHandler.post(::recheckCurrentApp)
            }
        }
        scope.launch { repository.openSessions.collect { openSessions = it; mainHandler.post(::recheckCurrentApp) } }
        scope.launch { repository.scheduleList.collect { schedules = it; mainHandler.post(::recheckCurrentApp) } }
        scope.launch {
            repository.appLimits.collect { l ->
                limits = l.filter { it.enabled }.associateBy { it.packageName }
                mainHandler.post { currentPkg?.let(::restartLimitTimer) }
            }
        }
        // Schedules start/stop by the clock, not by events: re-check the app in front periodically.
        scope.launch {
            var ticks = 0
            while (isActive) {
                delay(30_000)
                withContext(Dispatchers.Main) {
                    recheckCurrentApp()
                    flushShortWatching()
                }
                health.heartbeat() // lets the background check notice if the system kills this service
                // Keep usage snapshots fresh (every 15 min); yesterday too, so the last minutes before midnight count.
                if (ticks++ % 30 == 0) runCatching { stats.snapshotUsage(days = 2) }
            }
        }
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event == null) return
        if (event.eventType == AccessibilityEvent.TYPE_WINDOWS_CHANGED) {
            scanAllWindows()
            return
        }
        val pkg = event.packageName?.toString() ?: return
        if (pkg == packageName || pkg in ignoredPackages) return

        if (isSettingsLike(pkg) && strictSessionActive()) {
            protectSelfInStrictMode(pkg)
            return
        }

        if (pkg != currentPkg && (
                event.eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED ||
                    event.eventType == AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED
                )
        ) {
            // Ask which app owns the focused window. The STATE_CHANGED event of a launching app can arrive while the
            // previous app is still focused, so re-checking on later events self-corrects. Overlays of other apps
            // (bubbles, floating counters) don't own the focused window, so they don't steal "foreground".
            val fg = rootInActiveWindow?.packageName?.toString()
            if (fg != null && fg != currentPkg && fg != packageName && fg !in ignoredPackages) onForegroundChanged(fg)
        }
        if (appBlockReason(pkg) != null) return
        handleShortForm(event, pkg)
    }

    // ---------- Whole-app blocking ----------

    private fun onForegroundChanged(pkg: String) {
        currentPkg = pkg
        hideBubble.run()
        flushShortWatching()
        // Fallback opens counter; with Usage access the snapshot recounts opens from Android's own events instead.
        if (pkg !in launchers) {
            scope.launch(Dispatchers.IO) { if (!usage.hasPermission()) stats.increment(StatKeys.OPEN + pkg) }
        }
        val reason = appBlockReason(pkg)
        Log.d(TAG, "foreground=$pkg block=$reason")
        WidgetUpdater.refresh(this) // throttled; keeps screen time / limit left fresh
        if (reason != null) blockApp(pkg, reason) else restartLimitTimer(pkg)
    }

    private fun recheckCurrentApp() {
        val pkg = currentPkg
        if (pkg != null) appBlockReason(pkg)?.let { blockApp(pkg, it); return }
        // Escaped the pause sheet without choosing (or the limit is used up): ask again.
        if (pkg != null && limits.containsKey(pkg) && !PauseActivity.visible) {
            when {
                PauseGrants.activeUntil(pkg) != null -> Unit // picked a time / chose Continue: let it run
                exceededOn[pkg] == LocalDate.now() -> showPause(pkg, PauseActivity.MODE_EXCEEDED)
                mindfulPause && PauseGrants.activeUntil(pkg) == null && !PauseGrants.isOffToday(pkg) ->
                    showPause(pkg, PauseActivity.MODE_NORMAL)
            }
        }
        scanAllWindows()
    }

    /**
     * Split-screen, freeform and pop-up windows: a blocked app can be visible without owning the focused window.
     * Check every application window on screen.
     */
    private fun scanAllWindows() {
        val wins = try {
            windows
        } catch (e: Exception) {
            return
        }
        for (w in wins) {
            if (w.type != AccessibilityWindowInfo.TYPE_APPLICATION) continue
            val root = w.root ?: continue
            val pkg = root.packageName?.toString()
            @Suppress("DEPRECATION") root.recycle()
            if (pkg == null || pkg == packageName || pkg in ignoredPackages) continue
            val reason = appBlockReason(pkg) ?: continue
            Log.i(TAG, "blocked app visible in another window: $pkg")
            blockApp(pkg, reason)
            return
        }
    }

    // ---------- Strict mode self-protection ----------

    private fun strictSessionActive(): Boolean {
        val now = System.currentTimeMillis()
        return strictMode && openSessions.any { it.endsAt > now }
    }

    private fun isSettingsLike(pkg: String) =
        pkg == "com.android.settings" || pkg.endsWith(".settings") || pkg.contains("packageinstaller")

    /**
     * During a strict session, any Settings / uninstall screen that mentions FocusGuard (accessibility toggle,
     * app info, force stop, uninstall dialog) is closed, so the session can't be bypassed by turning us off.
     */
    private fun protectSelfInStrictMode(pkg: String) {
        val root = rootInActiveWindow ?: return
        try {
            if (root.packageName?.toString() != pkg) return
            if (root.findAccessibilityNodeInfosByText(getString(R.string.app_name)).isNotEmpty()) {
                blockApp(pkg, BlockReason.STRICT)
            }
        } finally {
            @Suppress("DEPRECATION") root.recycle()
        }
    }

    private fun appBlockReason(pkg: String): BlockReason? {
        if (pkg !in distractingPackages) return null
        val now = System.currentTimeMillis()
        return when {
            openSessions.any { it.endsAt > now } -> BlockReason.FOCUS
            schedules.any { ScheduleMath.isActive(it) } -> BlockReason.SCHEDULE
            else -> null
        }
    }

    /**
     * An app with a daily limit came to the front:
     *  - limit used up -> "limit reached" sheet (only Close);
     *  - else the mindful pause ("How long do you want to use?") unless a picked time pass is still running;
     *  - while it stays in front: reminder notification every 5 min, sheet again when the pass or the limit ends.
     */
    private fun restartLimitTimer(pkg: String) {
        limitJob?.cancel()
        limitJob = null
        // Keep the 5-minute cadence running while the same app stays open (the pause sheet coming and going
        // must not reset it); a different app or no limit stops it.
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
                Log.i(
                    TAG,
                    "pause check $pkg: mindful=$mindfulPause passUntil=$until offToday=${PauseGrants.isOffToday(pkg)} sheetVisible=${PauseActivity.visible}",
                )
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
        if (PauseActivity.visible) return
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
        startActivity(PauseActivity.intent(this, pkg, mode, minutes))
    }

    /** When a picked pass ("5 mins") runs out while the app is still open, ask again. */
    private fun scheduleGrantEnd(pkg: String, until: Long, minutes: Int) {
        grantEnds.remove(pkg)?.let(mainHandler::removeCallbacks)
        val r = Runnable {
            grantEnds.remove(pkg)
            if (currentPkg == pkg && limits.containsKey(pkg)) showPause(pkg, PauseActivity.MODE_TIMES_UP, minutes)
        }
        grantEnds[pkg] = r
        mainHandler.postDelayed(r, (until - System.currentTimeMillis()).coerceAtLeast(0))
    }

    /**
     * "Instagram · 1h 19m used today · 41m left" every 5 minutes of a visit to the app.
     * A visit survives short interruptions (the pause sheet, a caller-ID popup, a quick app switch): only being
     * away for more than [REMINDER_AWAY_RESET_MS] starts the 5-minute count over.
     */
    private fun startReminders(pkg: String) {
        if (reminderPkg == pkg && reminder != null) return // already counting for this app
        stopReminders()
        val now = System.currentTimeMillis()
        val away = now - (reminderLeftAt[pkg] ?: 0L)
        if (reminderAnchor[pkg] == null || away > REMINDER_AWAY_RESET_MS) {
            reminderAnchor[pkg] = now // a new visit
            Notifier.cancel(this, Notifier.idForReminder(pkg))
        }
        Log.i(
            TAG,
            "reminders start $pkg away=${away / 1000}s leftAt=${reminderLeftAt[pkg]} anchor=${reminderAnchor[pkg]} " +
                "next in ${(REMINDER_EVERY_MS - (now - reminderAnchor[pkg]!!)) / 1000}s",
        )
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
                mainHandler.postDelayed(this, REMINDER_CHECK_MS)
            }
        }
        reminder = r
        mainHandler.postDelayed(r, REMINDER_CHECK_MS)
    }

    private fun stopReminders() {
        if (reminder != null) Log.i(TAG, "reminders pause $reminderPkg")
        reminder?.let(mainHandler::removeCallbacks)
        reminder = null
        reminderPkg?.let { reminderLeftAt[it] = System.currentTimeMillis() }
        reminderPkg = null
    }

    private fun postReminder(pkg: String) {
        val limit = limits[pkg] ?: return
        scope.launch(Dispatchers.IO) {
            val used = usage.usageTodayMs(pkg)
            val left = limit.dailyLimitMinutes * 60_000L - used
            val label = AppIcons.label(this@BlockerAccessibilityService, pkg)
            Notifier.show(
                this@BlockerAccessibilityService, Notifier.idForReminder(pkg), Notifier.CH_REMINDERS,
                "$label · ${formatDuration(used)} used today",
                if (left > 0) "${formatDuration(left)} left of your ${formatMinutes(limit.dailyLimitMinutes)} limit. Tap to close $label."
                else "You're over your ${formatMinutes(limit.dailyLimitMinutes)} limit. Tap to close $label.",
                Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME),
            )
        }
    }

    private fun blockApp(pkg: String, reason: BlockReason) {
        val now = System.currentTimeMillis()
        if (now - (lastAppBlockAt[pkg] ?: 0L) < 1500) return
        lastAppBlockAt[pkg] = now
        limitJob?.cancel()
        Log.i(TAG, "BLOCK app=$pkg reason=$reason -> HOME")
        record(pkg, reason)
        performGlobalAction(GLOBAL_ACTION_HOME)
        val until = if (reason == BlockReason.FOCUS || reason == BlockReason.STRICT) openSessions.filter { it.endsAt > now }.maxOfOrNull { it.endsAt } ?: 0L else 0L
        val intent = BlockActivity.intent(this, reason, AppIcons.label(this, pkg), pkg, until)
        // Let the HOME transition finish first, otherwise the launcher comes up on top of the block page.
        mainHandler.postDelayed({ startActivity(intent) }, 450)
    }

    // ---------- Reels / Shorts ----------

    private fun handleShortForm(event: AccessibilityEvent, pkg: String) {
        // A user scroll or tap inside the app re-arms detection (e.g. tapping the Reels tab again, or swiping).
        if (event.eventType == AccessibilityEvent.TYPE_VIEW_SCROLLED ||
            event.eventType == AccessibilityEvent.TYPE_VIEW_CLICKED
        ) {
            // Ignore the app's own scroll/settle events right after our BACK.
            if (System.currentTimeMillis() - lastReelsActionAt > 1500 && disarmed.remove(pkg)) {
                Log.i(TAG, "re-armed $pkg (user interaction)")
            }
        }
        if (detection.ruleSet.features.none { it.packageName == pkg }) return

        val root = rootInActiveWindow ?: return
        try {
            if (root.packageName?.toString() != pkg) return
            val hit = matchedFeature(pkg, root) ?: return
            health.markVerified(hit.first.id, pkg) // detection still works on this app version
            val allowedFromChat = allowReelsFromChats && hit.first.fullChatContextIds.any { id ->
                root.findAccessibilityNodeInfosByViewId(id).any { it.isVisibleToUser }
            }
            val allowance = reelsDailyAllowance
            when {
                // Not blocked: just count what's watched.
                hit.first.id !in enabledFeatureIds || allowedFromChat -> watchShort(pkg, event, limit = 0)
                // Daily allowance: watch until the count is used up, then block the next one.
                allowance > 0 -> if (!watchShort(pkg, event, limit = allowance)) blockShort(pkg, hit, limitReached = true)
                else -> blockShort(pkg, hit, limitReached = false)
            }
        } finally {
            @Suppress("DEPRECATION") root.recycle()
        }
    }

    private fun blockShort(pkg: String, hit: Pair<FeatureSignature, String>, limitReached: Boolean) {
        if (pkg in disarmed) return
        val now = System.currentTimeMillis()
        if (now - lastReelsActionAt < 1200) return // same gate NoScroll uses
        lastReelsActionAt = now
        if (hit.first.requireInteractionToRedetect) disarmed += pkg
        Log.i(TAG, "BLOCK feature=${hit.first.id} viewId=${hit.second} limitReached=$limitReached count=$viewsToday -> BACK")
        record(pkg, if (limitReached) BlockReason.REELS_LIMIT else BlockReason.REELS)
        performGlobalAction(GLOBAL_ACTION_BACK)
        val cleanupIds = hit.first.fullAfterBlockClickIds
        if (cleanupIds.isNotEmpty()) mainHandler.postDelayed({ clickIfVisible(pkg, cleanupIds) }, 700)
        if (limitReached) {
            showBubble(reelsDailyAllowance)
            // Explain it once a day with a full page; after that just bounce back quietly.
            val today = LocalDate.now().toString()
            val prefs = getSharedPreferences("bubble", MODE_PRIVATE)
            if (prefs.getString("limit_page_day", null) != today) {
                prefs.edit().putString("limit_page_day", today).apply()
                val intent = BlockActivity.intent(this, BlockReason.REELS_LIMIT, AppIcons.label(this, pkg), pkg, 0L, "all ${reelsDailyAllowance}")
                mainHandler.postDelayed({ startActivity(intent) }, 450)
            }
        }
    }

    /** First short-form feature (enabled or not) with one of its views visible on screen, plus the matching view id. */
    private fun matchedFeature(pkg: String, root: AccessibilityNodeInfo): Pair<FeatureSignature, String>? {
        for (sig in detection.ruleSet.features) {
            if (sig.packageName != pkg) continue
            val minHeight = resources.displayMetrics.heightPixels * sig.minHeightFraction
            val id = sig.fullViewIds.firstOrNull { viewId ->
                root.findAccessibilityNodeInfosByViewId(viewId).any { node ->
                    // Hidden fragments (e.g. Reels kept behind the feed tab) and small players (miniplayer) don't count.
                    node.isVisibleToUser && Rect().also(node::getBoundsInScreen).height() >= minHeight
                }
            }
            if (id != null) return sig to id
        }
        return null
    }

    /**
     * Counts Reels/Shorts while they're allowed: a new viewing stretch (> 5 s since last seen) or a vertical swipe
     * counts as one video; time between consecutive detections counts as watch time.
     * Returns false (and counts nothing) when a NEW video would go over [limit] (0 = no limit).
     */
    private fun watchShort(pkg: String, event: AccessibilityEvent, limit: Int): Boolean {
        rollDay()
        val now = System.currentTimeMillis()
        val newStretch = shortPkg != pkg || now - shortLastSeenAt > 5000
        val swipe = !newStretch && event.eventType == AccessibilityEvent.TYPE_VIEW_SCROLLED && now - lastShortViewAt > 700
        if ((newStretch || swipe) && limit > 0 && viewsToday >= limit) {
            shortLastSeenAt = now
            return false
        }
        if (newStretch) {
            flushShortWatching()
            shortPkg = pkg
            countShortView(now)
        } else {
            pendingShortMs += now - shortLastSeenAt
            if (swipe) countShortView(now)
        }
        shortLastSeenAt = now
        if (pendingShortMs >= 15_000) flushShortWatching()
        showBubble(limit)
        return true
    }

    private fun countShortView(now: Long) {
        viewsToday++
        lastShortViewAt = now
        // Saved right away (not batched) so the daily allowance survives the service being killed.
        val pkg = shortPkg ?: return
        scope.launch(Dispatchers.IO) {
            stats.increment(StatKeys.SHORT_VIEWS + pkg, 1)
            WidgetUpdater.refresh(this@BlockerAccessibilityService, force = true)
        }
    }

    private fun rollDay() {
        val today = LocalDate.now()
        if (today != viewsDay) {
            viewsDay = today
            viewsToday = 0
        }
    }

    /** Shows the floating counter while Reels/Shorts are on screen; hides ~4 s after they disappear. */
    private fun showBubble(limit: Int) {
        if (!::bubble.isInitialized) return
        mainHandler.removeCallbacks(hideBubble)
        if (!showReelsCounter) {
            bubble.hide()
            return
        }
        bubble.show(viewsToday, limit)
        mainHandler.postDelayed(hideBubble, 4000)
    }

    private fun flushShortWatching() {
        val pkg = shortPkg ?: return
        val ms = pendingShortMs
        pendingShortMs = 0
        if (ms == 0L) return
        scope.launch(Dispatchers.IO) { stats.increment(StatKeys.SHORT_MS + pkg, ms) } // views are saved per view
    }

    /** Taps the first visible view among [viewIds] (e.g. close YouTube's miniplayer after leaving Shorts). */
    private fun clickIfVisible(pkg: String, viewIds: List<String>) {
        val root = rootInActiveWindow ?: return
        try {
            if (root.packageName?.toString() != pkg) return
            for (id in viewIds) {
                val node = root.findAccessibilityNodeInfosByViewId(id).firstOrNull { it.isVisibleToUser } ?: continue
                Log.i(TAG, "cleanup: click $id -> ${node.performAction(AccessibilityNodeInfo.ACTION_CLICK)}")
                return
            }
        } finally {
            @Suppress("DEPRECATION") root.recycle()
        }
    }

    private fun record(pkg: String, reason: BlockReason) {
        scope.launch(Dispatchers.IO) { repository.recordBlock(pkg, reason) }
    }

    override fun onInterrupt() = Unit

    /** Same "nudge" NoScroll uses: if our task is swiped from Recents, make sure the guard comes back. */
    override fun onTaskRemoved(rootIntent: Intent?) {
        super.onTaskRemoved(rootIntent)
        GuardService.scheduleRestart(this)
    }

    override fun onDestroy() {
        hideBubble.run()
        stopReminders()
        PauseGrants.onGrant = null
        scope.cancel()
        super.onDestroy()
    }

    private companion object {
        const val REMINDER_EVERY_MS = 5 * 60_000L
        const val REMINDER_CHECK_MS = 15_000L
        const val REMINDER_AWAY_RESET_MS = 60_000L
        const val TAG = "FocusGuard"
    }
}
