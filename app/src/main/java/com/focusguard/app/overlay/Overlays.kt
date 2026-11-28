package com.focusguard.app.overlay

import android.content.Context
import android.content.Intent
import android.os.Handler
import android.os.Looper
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import com.focusguard.app.BlockScreen
import com.focusguard.app.MainActivity
import com.focusguard.app.Permissions
import com.focusguard.app.data.goals.GoalsRepository
import com.focusguard.app.data.repo.BlockReason
import com.focusguard.app.data.repo.FocusRepository
import com.focusguard.app.data.settings.SettingsRepository
import com.focusguard.app.data.stats.StatKeys
import com.focusguard.app.data.stats.StatsRepository
import com.focusguard.app.data.usage.UsageTracker
import com.focusguard.app.pause.PauseActivity
import com.focusguard.app.pause.PauseGrants
import com.focusguard.app.pause.PauseInfo
import com.focusguard.app.pause.PauseSheet
import com.focusguard.app.pause.loadPauseInfo
import com.focusguard.app.ui.theme.FocusGuardTheme
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Regain-style pages drawn over the app in front (no Activity start, so ColorOS & co. can't block them):
 * the mindful pause / "time's up" / "limit reached" sheet, and the "app blocked" page. One at a time.
 * Main thread only.
 */
@Singleton
class Overlays @Inject constructor(
    @ApplicationContext private val ctx: Context,
    private val repo: FocusRepository,
    private val usage: UsageTracker,
    private val stats: StatsRepository,
    private val settings: SettingsRepository,
    private val goals: GoalsRepository,
) {
    private val io = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val main = Handler(Looper.getMainLooper())
    private var window: OverlayWindow? = null
    private var isPause = false

    /** Package the current page is about (null = nothing shown). */
    var shownFor: String? = null
        private set

    val pauseShowing: Boolean get() = window?.isShowing == true && isPause

    fun available(): Boolean = Permissions.canDrawOverlays(ctx)

    fun dismiss() {
        window?.dismiss()
        window = null
        shownFor = null
        isPause = false
    }

    /** Leave the app: [goHome] runs while our window is still visible (that's what allows it), then we go away. */
    private fun closeTo(goHome: () -> Unit) {
        goHome()
        main.postDelayed(::dismiss, 350)
    }

    fun showPause(pkg: String, mode: String, lastMinutes: Int, goHome: () -> Unit): Boolean {
        dismiss()
        val w = OverlayWindow(ctx)
        val close = {
            io.launch { stats.increment(StatKeys.PAUSE_CLOSED + pkg) }
            closeTo(goHome)
        }
        val ok = w.show(onBack = close) {
            FocusGuardTheme {
                var info by remember { mutableStateOf<PauseInfo?>(null) }
                LaunchedEffect(pkg) { info = loadPauseInfo(ctx, pkg, repo, usage, stats, settings, goals) }
                PauseSheet(
                    pkg = pkg,
                    mode = mode,
                    lastMinutes = lastMinutes,
                    info = info,
                    onPick = { minutes ->
                        PauseGrants.grant(pkg, minutes)
                        io.launch { stats.increment(StatKeys.PAUSE_CONTINUED + pkg) }
                        dismiss()
                    },
                    onContinue = {
                        PauseGrants.grant(pkg, PauseActivity.CONTINUE_MINUTES)
                        io.launch {
                            stats.increment(StatKeys.PAUSE_CONTINUED + pkg)
                            stats.increment(StatKeys.LIMIT_OVERRIDE + pkg)
                        }
                        dismiss()
                    },
                    onClose = close,
                    onTurnOff = {
                        PauseGrants.turnOffToday(pkg)
                        dismiss()
                    },
                    onStrict = {
                        runCatching {
                            ctx.startActivity(
                                Intent(ctx, MainActivity::class.java).putExtra(MainActivity.EXTRA_OPEN, "settings")
                                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                            )
                        }
                        main.postDelayed(::dismiss, 350)
                    },
                )
            }
        }
        if (ok) {
            window = w
            shownFor = pkg
            isPause = true
        }
        return ok
    }

    fun showBlock(reason: BlockReason, label: String, pkg: String, until: Long, detail: String?, goHome: () -> Unit): Boolean {
        dismiss()
        val w = OverlayWindow(ctx)
        val home = { closeTo(goHome) }
        val ok = w.show(onBack = home) { BlockScreen(reason, label, pkg, until, detail, onHome = home) }
        if (ok) {
            window = w
            shownFor = pkg
            isPause = false
        }
        return ok
    }
}
