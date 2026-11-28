package com.focusguard.app.pause

import android.content.Context
import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.OnBackPressedCallback
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.LocalFireDepartment
import androidx.compose.material.icons.rounded.PowerSettingsNew
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.lifecycleScope
import com.focusguard.app.MainActivity
import com.focusguard.app.data.apps.AppIcons
import com.focusguard.app.data.goals.GoalsRepository
import com.focusguard.app.data.repo.FocusRepository
import com.focusguard.app.data.settings.SettingsRepository
import com.focusguard.app.data.stats.StatKeys
import com.focusguard.app.data.stats.StatsRepository
import com.focusguard.app.data.usage.UsageTracker
import com.focusguard.app.ui.components.AppIcon
import com.focusguard.app.ui.formatDuration
import com.focusguard.app.ui.formatMinutes
import com.focusguard.app.ui.theme.Fg
import com.focusguard.app.ui.theme.FocusGuardTheme
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import javax.inject.Inject

internal data class PauseInfo(
    val label: String,
    val limitMinutes: Int,
    val usedMs: Long,
    /** This app's own streak (days under its limit). */
    val streak: Int,
    /** The daily-goals streak (every goal met, incl. "Stay under app limits"). */
    val dayStreak: Int,
    /** A goal is already missed today, so the streak resets tonight anyway. */
    val brokenToday: Boolean,
    val strictLocked: Boolean,
    val strictOn: Boolean,
)

/** Everything the pause sheet shows (shared by the overlay and this activity). */
internal suspend fun loadPauseInfo(
    ctx: Context,
    pkg: String,
    repo: FocusRepository,
    usage: UsageTracker,
    stats: StatsRepository,
    settings: SettingsRepository,
    goals: GoalsRepository,
): PauseInfo = withContext(Dispatchers.IO) {
    val limit = repo.getLimit(pkg)
    val limitMin = limit?.dailyLimitMinutes ?: 0
    val snap = runCatching { goals.snapshotNow() }.getOrNull()
    PauseInfo(
        dayStreak = snap?.streak ?: 0,
        brokenToday = snap?.today.orEmpty().any { it.met == false },
        label = AppIcons.label(ctx, pkg),
        limitMinutes = limitMin,
        usedMs = usage.usageTodayMs(pkg),
        streak = if (limitMin > 0) appStreak(stats.usageHistory(pkg), limitMin * 60_000L) else 0,
        strictLocked = repo.strictLocked.first(),
        strictOn = settings.current().strictMode,
    )
}

/**
 * Regain-style mindful pause: a sheet over the (dimmed) app asking "How long do you want to use?".
 * Modes: NORMAL (on open), TIMES_UP (picked duration ran out), EXCEEDED (daily limit used up: only Close).
 */
@AndroidEntryPoint
class PauseActivity : ComponentActivity() {
    @Inject lateinit var repo: FocusRepository
    @Inject lateinit var usage: UsageTracker
    @Inject lateinit var stats: StatsRepository
    @Inject lateinit var settings: SettingsRepository
    @Inject lateinit var goals: GoalsRepository

    private lateinit var pkg: String
    private var decided = false

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge(SystemBarStyle.dark(android.graphics.Color.TRANSPARENT), SystemBarStyle.dark(android.graphics.Color.TRANSPARENT))
        super.onCreate(savedInstanceState)
        pkg = intent.getStringExtra(EXTRA_PKG) ?: return finish()
        val mode = intent.getStringExtra(EXTRA_MODE) ?: MODE_NORMAL
        val lastMinutes = intent.getIntExtra(EXTRA_MINUTES, 0)

        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() = closeApp()
        })

        setContent {
            FocusGuardTheme {
                var info by remember { mutableStateOf<PauseInfo?>(null) }
                LaunchedEffect(pkg) { info = load() }
                PauseSheet(
                    pkg = pkg,
                    mode = mode,
                    lastMinutes = lastMinutes,
                    info = info,
                    onPick = ::useFor,
                    onContinue = ::continueOverLimit,
                    onClose = ::closeApp,
                    onTurnOff = ::turnOff,
                    onStrict = ::openStrictSettings,
                )
            }
        }
    }

    private suspend fun load(): PauseInfo = loadPauseInfo(this, pkg, repo, usage, stats, settings, goals)

    private fun useFor(minutes: Int) {
        decided = true
        PauseGrants.grant(pkg, minutes)
        lifecycleScope.launch(Dispatchers.IO) { stats.increment(StatKeys.PAUSE_CONTINUED + pkg) }
        finish() // the app underneath is right there
    }

    /** Over the limit on purpose: a short pass, then the sheet asks again (each time behind the 5 s wait). */
    private fun continueOverLimit() {
        decided = true
        PauseGrants.grant(pkg, CONTINUE_MINUTES)
        lifecycleScope.launch(Dispatchers.IO) {
            stats.increment(StatKeys.PAUSE_CONTINUED + pkg)
            stats.increment(StatKeys.LIMIT_OVERRIDE + pkg)
        }
        finish()
    }

    private fun closeApp() {
        decided = true
        lifecycleScope.launch(Dispatchers.IO) { stats.increment(StatKeys.PAUSE_CLOSED + pkg) }
        startActivity(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        finish()
    }

    private fun turnOff() {
        decided = true
        PauseGrants.turnOffToday(pkg)
        finish()
    }

    private fun openStrictSettings() {
        decided = true
        startActivity(Intent(this, MainActivity::class.java).putExtra(MainActivity.EXTRA_OPEN, "settings").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        finish()
    }

    override fun onStart() {
        super.onStart()
        visible = true
    }

    override fun onStop() {
        super.onStop()
        visible = false
        // Left without choosing (e.g. Home button): don't leave a stale sheet behind (noHistory finishes us too).
        if (!decided) finish()
    }

    override fun onDestroy() {
        visible = false // never leave the flag stuck (it would silence every later pause)
        super.onDestroy()
    }

    companion object {
        /** True while the sheet is on screen (the service doesn't stack another one). */
        @Volatile var visible = false

        const val MODE_NORMAL = "normal"
        const val MODE_TIMES_UP = "times_up"
        const val MODE_EXCEEDED = "exceeded"
        /** Minutes granted by "Continue" after the limit is used up. */
        const val CONTINUE_MINUTES = 5
        const val CONTINUE_WAIT_SECONDS = 5
        private const val EXTRA_PKG = "pkg"
        private const val EXTRA_MODE = "mode"
        private const val EXTRA_MINUTES = "minutes"

        fun intent(ctx: Context, pkg: String, mode: String, lastMinutes: Int = 0): Intent =
            Intent(ctx, PauseActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
                .putExtra(EXTRA_PKG, pkg)
                .putExtra(EXTRA_MODE, mode)
                .putExtra(EXTRA_MINUTES, lastMinutes)
    }
}

private val SheetBg = Color(0xFF121017)
private val BannerBg = Color(0xFF3A3218)
private val CloseBg = Color(0xFF241A45)

@Composable
internal fun PauseSheet(
    pkg: String,
    mode: String,
    lastMinutes: Int,
    info: PauseInfo?,
    onPick: (Int) -> Unit,
    onContinue: () -> Unit,
    onClose: () -> Unit,
    onTurnOff: () -> Unit,
    onStrict: () -> Unit,
) {
    // Also "exceeded" when a pass ends after the limit ran out (the service asks with TIMES_UP).
    val exceeded = mode == PauseActivity.MODE_EXCEEDED ||
        (info != null && info.limitMinutes > 0 && info.usedMs >= info.limitMinutes * 60_000L)
    Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.62f))) {
        Column(
            Modifier.align(Alignment.BottomCenter).fillMaxWidth()
                .clip(RoundedCornerShape(topStart = 32.dp, topEnd = 32.dp))
                .background(SheetBg)
                .navigationBarsPadding()
                .padding(horizontal = 18.dp, vertical = 20.dp),
        ) {
            // Header: logo + Turn off
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Rounded.Shield, "FocusGuard", tint = Fg.Accent, modifier = Modifier.size(30.dp))
                Spacer(Modifier.weight(1f))
                if (!exceeded && info != null && !info.strictLocked) {
                    Row(
                        Modifier.clip(CircleShape).background(Fg.CardHigh).clickable(onClick = onTurnOff).padding(horizontal = 14.dp, vertical = 9.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(Icons.Rounded.PowerSettingsNew, null, tint = Fg.Text, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Turn off", color = Fg.Text, fontSize = 14.sp)
                    }
                }
            }
            Spacer(Modifier.height(16.dp))

            // Limit used up: the streak at stake + a delayed "Continue" (hidden in a strict session).
            if (exceeded && info != null) {
                StreakAtStake(info, onContinue)
                Spacer(Modifier.height(16.dp))
            }

            // Strict mode banner (only while strict mode is off)
            if (info != null && !info.strictOn && !exceeded) {
                Row(
                    Modifier.fillMaxWidth().clip(RoundedCornerShape(22.dp)).background(BannerBg).clickable(onClick = onStrict)
                        .padding(horizontal = 18.dp, vertical = 16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text("🔒", fontSize = 18.sp)
                    Spacer(Modifier.width(12.dp))
                    Text("Try strict mode", color = Fg.Text, fontSize = 15.sp, modifier = Modifier.weight(1f))
                    Text("Try now", color = Fg.Gold, fontSize = 15.sp)
                    Icon(Icons.Rounded.ChevronRight, null, tint = Fg.Gold)
                }
                Spacer(Modifier.height(16.dp))
            }

            // Limit card
            Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(26.dp)).background(Fg.Card).padding(20.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    AppIcon(pkg, 26.dp)
                    Spacer(Modifier.width(10.dp))
                    Text(
                        info?.let { if (it.limitMinutes > 0) "${formatMinutes(it.limitMinutes)} limit" else it.label } ?: "",
                        color = Fg.TextDim, fontSize = 15.sp, modifier = Modifier.weight(1f),
                    )
                    Box(Modifier.size(26.dp).clip(CircleShape).background(Fg.Gold.copy(alpha = 0.9f)), contentAlignment = Alignment.Center) {
                        Icon(Icons.Rounded.LocalFireDepartment, null, tint = Color(0xFFFFF3D6), modifier = Modifier.size(17.dp))
                    }
                    Spacer(Modifier.width(8.dp))
                    Text("${info?.streak ?: 0} days", color = Fg.TextDim, fontSize = 15.sp)
                }
                Spacer(Modifier.height(18.dp))
                val limitMs = (info?.limitMinutes ?: 0) * 60_000L
                val used = info?.usedMs ?: 0L
                val target = if (limitMs > 0) (used.toFloat() / limitMs).coerceIn(0f, 1f) else 0f
                val f by animateFloatAsState(target, label = "used")
                Box(Modifier.fillMaxWidth().height(52.dp).clip(CircleShape).background(Fg.CardHigh)) {
                    if (f > 0f) {
                        Box(
                            Modifier.fillMaxWidth(f.coerceAtLeast(0.08f)).height(52.dp).clip(CircleShape)
                                .background(if (exceeded || f >= 1f) Fg.Red else Fg.Orange),
                        )
                    }
                }
                Spacer(Modifier.height(14.dp))
                Row {
                    Column(Modifier.weight(1f)) {
                        Text(formatDuration(used), color = Fg.Text, fontSize = 24.sp, fontWeight = FontWeight.Bold)
                        Text("Spent today", color = Fg.TextDim, fontSize = 13.sp)
                    }
                    Column(horizontalAlignment = Alignment.End) {
                        Text(formatDuration((limitMs - used).coerceAtLeast(0)), color = Fg.Text, fontSize = 24.sp, fontWeight = FontWeight.Bold)
                        Text("Limit left", color = Fg.TextDim, fontSize = 13.sp)
                    }
                }
            }
            Spacer(Modifier.height(26.dp))

            val question = when {
                exceeded -> "You've reached today's limit"
                mode == PauseActivity.MODE_TIMES_UP && lastMinutes > 0 -> "Your $lastMinutes minutes are up.\nHow long do you want to use?"
                else -> "How long do you want to use?"
            }
            Text(question, color = Fg.Text, fontSize = 18.sp, fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth())
            Spacer(Modifier.height(18.dp))

            if (!exceeded) {
                listOf(listOf(2, 5), listOf(10, 20)).forEach { row ->
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.padding(bottom = 10.dp)) {
                        row.forEach { m ->
                            Box(
                                Modifier.weight(1f).height(64.dp).clip(CircleShape).background(Fg.CardHigh).clickable { onPick(m) },
                                contentAlignment = Alignment.Center,
                            ) { Text("$m mins", color = Fg.Text, fontSize = 17.sp, fontWeight = FontWeight.SemiBold) }
                        }
                    }
                }
            } else {
                Text(
                    "It unlocks again at midnight.",
                    color = Fg.TextDim, fontSize = 15.sp, textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth().padding(bottom = 16.dp),
                )
            }
            Spacer(Modifier.height(6.dp))
            Box(
                Modifier.fillMaxWidth().height(64.dp).clip(CircleShape).background(CloseBg).clickable(onClick = onClose),
                contentAlignment = Alignment.Center,
            ) { Text("Close ${info?.label ?: ""}", color = Fg.Accent, fontSize = 18.sp, fontWeight = FontWeight.SemiBold) }
        }
    }
}

/** Big streak + what continuing costs, and a Continue button that unlocks after a 5-second countdown. */
@Composable
private fun StreakAtStake(info: PauseInfo, onContinue: () -> Unit) {
    var secondsLeft by remember { mutableStateOf(PauseActivity.CONTINUE_WAIT_SECONDS) }
    LaunchedEffect(Unit) {
        while (secondsLeft > 0) {
            delay(1_000)
            secondsLeft--
        }
    }
    val streak = info.dayStreak
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(26.dp)).background(StreakBg).padding(20.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Rounded.LocalFireDepartment, null, tint = Fg.Gold, modifier = Modifier.size(40.dp))
            Spacer(Modifier.width(6.dp))
            Text("$streak", color = Fg.Text, fontSize = 44.sp, fontWeight = FontWeight.Bold)
            Spacer(Modifier.width(8.dp))
            Text(if (streak == 1) "day\nstreak" else "day\nstreak", color = Fg.TextDim, fontSize = 15.sp, lineHeight = 17.sp)
        }
        Spacer(Modifier.height(6.dp))
        Text(
            when {
                info.brokenToday && streak > 0 -> "Another goal is already missed today, so this streak ends tonight."
                info.brokenToday -> "A goal is already missed today."
                streak > 0 -> "Continuing breaks your $streak-day streak.\nIt goes back to 0 tonight."
                else -> "Stay under today and tomorrow starts a 1-day streak. Continuing means starting over."
            },
            color = Fg.Text, fontSize = 15.sp, textAlign = TextAlign.Center,
        )
        if (!info.strictLocked) {
            Spacer(Modifier.height(14.dp))
            val ready = secondsLeft == 0
            Box(
                Modifier.fillMaxWidth().height(52.dp).clip(CircleShape)
                    .background(if (ready) Fg.Red.copy(alpha = 0.18f) else Fg.CardHigh)
                    .then(if (ready) Modifier.clickable(onClick = onContinue) else Modifier),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    if (ready) "Continue ${PauseActivity.CONTINUE_MINUTES} more min · breaks streak" else "Continue anyway in ${secondsLeft}s",
                    color = if (ready) Fg.Red else Fg.TextDim, fontSize = 15.sp, fontWeight = FontWeight.SemiBold,
                )
            }
        }
    }
}

private val StreakBg = Color(0xFF2A1720)
