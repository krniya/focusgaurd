package com.focusguard.app.service

import android.accessibilityservice.AccessibilityService
import android.content.Intent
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
import com.focusguard.app.data.apps.AppIcons
import com.focusguard.app.data.health.HealthStore
import com.focusguard.app.data.repo.BlockReason
import com.focusguard.app.data.repo.FocusRepository
import com.focusguard.app.data.settings.SettingsRepository
import com.focusguard.app.data.stats.StatKeys
import com.focusguard.app.data.stats.StatsRepository
import com.focusguard.app.detection.DetectionRules
import com.focusguard.app.detection.FeatureSignature
import com.focusguard.app.widget.WidgetUpdater
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.LocalDate
import javax.inject.Inject

/**
 * OPTIONAL accessibility service (Regain's design: everything else runs on Usage Access in [GuardService]).
 * Only what needs to read the screen lives here:
 *  1. Reels/Shorts -> one BACK (the rest of the app stays usable), daily allowance + floating counter;
 *  2. split-screen / pop-up windows of blocked apps; strict-mode self-protection (Settings pages about FocusGuard).
 * While on, it also tells [AppGuard] about app switches (faster than the usage monitor) and offers a real HOME press.
 * Runs entirely on-device and never stores or transmits screen content.
 */
@AndroidEntryPoint
class BlockerAccessibilityService : AccessibilityService() {

    @Inject lateinit var repository: FocusRepository
    @Inject lateinit var detection: DetectionRules
    @Inject lateinit var settings: SettingsRepository
    @Inject lateinit var stats: StatsRepository
    @Inject lateinit var health: HealthStore
    @Inject lateinit var guard: AppGuard

    // Reels/Shorts watching (tracked only while they're NOT blocked)
    private var shortPkg: String? = null
    private var shortLastSeenAt = 0L
    private var lastShortViewAt = 0L
    private var pendingShortMs = 0L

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
    private var ignoredPackages: Set<String> = setOf("com.android.systemui")
    private var lastReelsActionAt = 0L
    /** Packages where we pressed BACK for Reels/Shorts and wait for a user scroll/tap before blocking again. */
    private val disarmed = mutableSetOf<String>()

    override fun onServiceConnected() {
        super.onServiceConnected()
        GuardService.start(this) // bound by the system now, so starting the foreground guard is allowed
        guard.start()
        guard.onForegroundChanged = {
            hideBubble.run()
            flushShortWatching()
        }
        guard.globalHome = { performGlobalAction(GLOBAL_ACTION_HOME) }
        bubble = ReelsCounterBubble(this)
        scope.launch {
            val saved = runCatching { stats.sumToday(StatKeys.SHORT_VIEWS) }.getOrDefault(0L)
            withContext(Dispatchers.Main) {
                viewsDay = LocalDate.now()
                viewsToday = saved
            }
        }
        val imes = getSystemService(InputMethodManager::class.java)?.inputMethodList?.map { it.packageName }.orEmpty()
        ignoredPackages = setOf("com.android.systemui") + imes

        scope.launch {
            settings.settings.collect {
                allowReelsFromChats = it.allowReelsFromChats
                reelsDailyAllowance = it.reelsDailyAllowance
                showReelsCounter = it.showReelsCounter
                if (!it.showReelsCounter) mainHandler.post(hideBubble)
            }
        }
        scope.launch { repository.features.collect { l -> enabledFeatureIds = l.filter { it.enabled }.map { it.id }.toSet() } }
        // Split-screen windows can't be seen by the usage monitor: check every window periodically.
        scope.launch {
            while (isActive) {
                delay(30_000)
                withContext(Dispatchers.Main) {
                    scanAllWindows()
                    flushShortWatching()
                }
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

        if (isSettingsLike(pkg) && guard.strictSessionActive()) {
            protectSelfInStrictMode(pkg)
            return
        }

        if (pkg != guard.currentPkg && (
                event.eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED ||
                    event.eventType == AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED
                )
        ) {
            // Ask which app owns the focused window. The STATE_CHANGED event of a launching app can arrive while the
            // previous app is still focused, so re-checking on later events self-corrects. Overlays of other apps
            // (bubbles, floating counters) don't own the focused window, so they don't steal "foreground".
            val fg = rootInActiveWindow?.packageName?.toString()
            if (fg != null && fg != guard.currentPkg && fg != packageName && fg !in ignoredPackages) guard.onForeground(fg)
        }
        if (guard.blockReason(pkg) != null) return
        handleShortForm(event, pkg)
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
            val reason = guard.blockReason(pkg) ?: continue
            Log.i(TAG, "blocked app visible in another window: $pkg")
            guard.blockApp(pkg, reason)
            return
        }
    }

    // ---------- Strict mode self-protection ----------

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
                guard.blockApp(pkg, BlockReason.STRICT)
            }
        } finally {
            @Suppress("DEPRECATION") root.recycle()
        }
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
        guard.onForegroundChanged = null
        guard.globalHome = null
        scope.cancel()
        super.onDestroy()
    }

    private companion object {
        const val TAG = "FocusGuard"
    }
}
