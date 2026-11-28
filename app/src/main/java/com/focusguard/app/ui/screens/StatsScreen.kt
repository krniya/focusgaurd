package com.focusguard.app.ui.screens

import com.focusguard.app.ui.components.LocalBottomBarSpace
import android.content.Context
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ArrowDownward
import androidx.compose.material.icons.rounded.ArrowUpward
import androidx.compose.material.icons.rounded.Timer
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.focusguard.app.Permissions
import com.focusguard.app.data.apps.AppIcons
import com.focusguard.app.data.db.BlockEventEntity
import com.focusguard.app.data.db.FocusSessionEntity
import com.focusguard.app.data.db.StatEntity
import com.focusguard.app.data.goals.ActiveGoal
import com.focusguard.app.data.goals.GOAL_HISTORY_DAYS
import com.focusguard.app.data.goals.GoalEngine
import com.focusguard.app.data.goals.toLimitSpecs
import com.focusguard.app.data.goals.LimitSpec
import com.focusguard.app.data.goals.GoalResult
import com.focusguard.app.data.goals.GoalSetting
import com.focusguard.app.data.goals.GoalType
import com.focusguard.app.data.goals.GoalUnit
import com.focusguard.app.data.goals.GoalsRepository
import com.focusguard.app.data.goals.GoalsSnapshot
import com.focusguard.app.data.goals.ReportText
import com.focusguard.app.data.goals.WeeklyReport
import com.focusguard.app.ui.charts.MonthCalendar
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Error
import androidx.compose.material.icons.rounded.HelpOutline
import androidx.compose.material.icons.rounded.LocalFireDepartment
import androidx.compose.material.icons.rounded.Timelapse
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.draw.clip
import com.focusguard.app.data.repo.BlockReason
import com.focusguard.app.data.repo.FocusRepository
import com.focusguard.app.data.settings.SettingsRepository
import com.focusguard.app.data.stats.StatKeys
import com.focusguard.app.data.stats.StatsRepository
import com.focusguard.app.data.stats.dayKey
import com.focusguard.app.data.usage.UsageTracker
import com.focusguard.app.ui.charts.ColumnChart
import com.focusguard.app.ui.charts.HourHeatmap
import com.focusguard.app.ui.charts.StackedColumnChart
import com.focusguard.app.ui.charts.ThinBar
import com.focusguard.app.ui.components.AppIcon
import com.focusguard.app.ui.components.FgCard
import com.focusguard.app.ui.components.GlowBackground
import com.focusguard.app.ui.components.ListRow
import com.focusguard.app.ui.components.PageHeader
import com.focusguard.app.ui.components.Pill
import com.focusguard.app.ui.formatDuration
import com.focusguard.app.ui.formatMinutes
import com.focusguard.app.ui.theme.Fg
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.TextStyle
import java.util.Locale
import javax.inject.Inject
import kotlin.math.abs
import kotlin.math.roundToInt

data class AppRow(val pkg: String, val label: String, val ms: Long, val opens: Long)

data class StatsUi(
    val xLabels: List<String>,
    val fullLabels: List<String>,
    val screenMs: List<Long>,
    val topApps: List<AppRow>,
    val opensToday: Long,
    val blockStacks: List<List<Float>>,
    val blocksToday: Int,
    val reelsBlockedToday: Int,
    val shortViewsToday: Long,
    val shortMsToday: Long,
    val pausesShown: Long,
    val pausesClosed: Long,
    val pausesContinued: Long,
    val hourly: List<Int>,
    val focusMinutes: List<Float>,
    val focusGoal: Int,
    val goals: GoalsSnapshot,
    val goalSettings: List<GoalSetting>,
    val weekly: WeeklyReport,
)

/** Stacked-chart category order (fixed: color follows the reason, never its rank). */
private val ReasonOrder = listOf(BlockReason.REELS, BlockReason.FOCUS, BlockReason.SCHEDULE, BlockReason.LIMIT, BlockReason.STRICT)
private val ReasonNames = listOf("Reels/Shorts", "Focus", "Schedule", "Limit", "Strict")

@HiltViewModel
class StatsViewModel @Inject constructor(
    repo: FocusRepository,
    private val stats: StatsRepository,
    private val usage: UsageTracker,
    settingsRepo: SettingsRepository,
    private val goalsRepo: GoalsRepository,
    @ApplicationContext private val ctx: Context,
) : ViewModel() {
    private val zone = ZoneId.systemDefault()
    private val today = LocalDate.now()
    private val days = (6 downTo 0).map { today.minusDays(it.toLong()) }
    private val startMs = days.first().atStartOfDay(zone).toInstant().toEpochMilli()
    private val historyStart = today.minusDays(GOAL_HISTORY_DAYS)
    private val historyStartMs = historyStart.atStartOfDay(zone).toInstant().toEpochMilli()
    val firstDay: LocalDate = goalsRepo.firstDay(today)

    private val _hasUsage = MutableStateFlow(true)
    val hasUsageAccess: StateFlow<Boolean> = _hasUsage

    private data class Inputs(
        val counters: List<StatEntity>,
        val blocks: List<BlockEventEntity>,
        val sessions: List<FocusSessionEntity>,
        val focusGoal: Int,
    )

    val ui: StateFlow<StatsUi?> = combine(
        combine(
            stats.observeSince(historyStart),
            repo.blockEventsSince(startMs),
            repo.sessionsSince(historyStartMs),
            settingsRepo.settings,
        ) { c, b, s, set -> Inputs(c, b, s, set.focusGoalMinutes) },
        goalsRepo.goalSettings,
        repo.apps,
        repo.appLimits,
    ) { inp, goalSettings, apps, limits ->
        build(inp.counters, inp.blocks, inp.sessions, inp.focusGoal, goalSettings, apps.map { it.packageName }.toSet(), limits.toLimitSpecs())
    }
        .flowOn(Dispatchers.Default)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    fun refresh() = viewModelScope.launch(Dispatchers.IO) {
        _hasUsage.value = usage.hasPermission()
        runCatching { stats.snapshotUsage(7) }
    }

    fun updateGoal(type: GoalType, target: Int, enabled: Boolean) = viewModelScope.launch { goalsRepo.update(type, target, enabled) }

    private fun build(
        counters: List<StatEntity>,
        blocks: List<BlockEventEntity>,
        sessions: List<FocusSessionEntity>,
        goal: Int,
        goalSettings: List<GoalSetting>,
        distracting: Set<String>,
        limits: List<LimitSpec>,
    ): StatsUi {
        val byDay = counters.groupBy { it.day }
        fun sum(day: LocalDate, prefix: String) = byDay[day.dayKey()].orEmpty().filter { it.statKey.startsWith(prefix) }.sumOf { it.value }
        val todayCounters = byDay[today.dayKey()].orEmpty()
        fun todayMap(prefix: String) = todayCounters.filter { it.statKey.startsWith(prefix) }.associate { it.statKey.removePrefix(prefix) to it.value }

        val usageToday = todayMap(StatKeys.USAGE)
        val opensToday = todayMap(StatKeys.OPEN)
        val top = usageToday.entries.sortedByDescending { it.value }.take(5)
            .map { (pkg, ms) -> AppRow(pkg, AppIcons.label(ctx, pkg), ms, opensToday[pkg] ?: 0) }

        val dayOf = { ts: Long -> Instant.ofEpochMilli(ts).atZone(zone).toLocalDate() }
        val blocksByDay = blocks.groupBy { dayOf(it.timestamp) }
        val stacks = days.map { d ->
            val list = blocksByDay[d].orEmpty()
            // Reels-limit blocks belong to the Reels/Shorts category.
            ReasonOrder.map { r -> list.count { it.reason == r.name || (r == BlockReason.REELS && it.reason == BlockReason.REELS_LIMIT.name) }.toFloat() }
        }
        val hourly = MutableList(24) { 0 }
        blocks.forEach { hourly[Instant.ofEpochMilli(it.timestamp).atZone(zone).hour]++ }

        val now = System.currentTimeMillis()
        val focus = days.map { d ->
            sessions.filter { dayOf(it.startedAt) == d }.sumOf { (minOf(it.endsAt, now) - it.startedAt).coerceAtLeast(0) } / 60_000f
        }
        val todayBlocks = blocksByDay[today].orEmpty()
        val active = goalSettings.filter { it.enabled }.map { ActiveGoal(it.type, it.target) }
        val snapshot = GoalEngine.snapshot(active, counters, sessions, distracting, today, firstDay, now, zone, limits)
        val weekly = GoalEngine.weekly(snapshot, counters, blocks, today, { AppIcons.label(ctx, it) }, zone)
        return StatsUi(
            xLabels = days.map { if (it == today) "Today" else it.dayOfWeek.getDisplayName(TextStyle.SHORT, Locale.getDefault()) },
            fullLabels = days.map { if (it == today) "Today" else "${it.dayOfWeek.getDisplayName(TextStyle.SHORT, Locale.getDefault())} ${it.dayOfMonth}" },
            screenMs = days.map { sum(it, StatKeys.USAGE) },
            topApps = top,
            opensToday = opensToday.values.sum(),
            blockStacks = stacks,
            blocksToday = todayBlocks.size,
            reelsBlockedToday = todayBlocks.count { it.reason == BlockReason.REELS.name || it.reason == BlockReason.REELS_LIMIT.name },
            shortViewsToday = sum(today, StatKeys.SHORT_VIEWS),
            shortMsToday = sum(today, StatKeys.SHORT_MS),
            pausesShown = sum(today, StatKeys.PAUSE_SHOWN),
            pausesClosed = sum(today, StatKeys.PAUSE_CLOSED),
            pausesContinued = sum(today, StatKeys.PAUSE_CONTINUED),
            hourly = hourly,
            focusMinutes = focus,
            focusGoal = goal,
            goals = snapshot,
            goalSettings = goalSettings,
            weekly = weekly,
        )
    }
}

@Composable
fun StatsScreen(vm: StatsViewModel) {
    val ctx = LocalContext.current
    val ui by vm.ui.collectAsStateWithLifecycle()
    val hasUsage by vm.hasUsageAccess.collectAsStateWithLifecycle()
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { vm.refresh() }
    var editGoals by remember { mutableStateOf(false) }

    GlowBackground {
        LazyColumn(
            Modifier.fillMaxSize().statusBarsPadding(),
            contentPadding = PaddingValues(start = 20.dp, end = 20.dp, bottom = LocalBottomBarSpace.current),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            item { PageHeader("Stats") { Pill("Last 7 days") } }
            if (!hasUsage) {
                item {
                    FgCard(onClick = { Permissions.openUsageAccess(ctx) }) {
                        ListRow(
                            "Allow usage access",
                            "Screen time and most-used apps need it. Blocks and focus stats work without it.",
                            leading = { Icon(Icons.Rounded.Timer, null, tint = Fg.Orange, modifier = Modifier.size(32.dp)) },
                        )
                    }
                }
            }
            val s = ui ?: return@LazyColumn
            item { GoalsCard(s, vm.firstDay, onEdit = { editGoals = true }) }
            item { WeeklyCard(s.weekly) }
            item { ScreenTimeCard(s) }
            item { TopAppsCard(s) }
            item { ShortFormCard(s) }
            if (s.pausesShown > 0) item { PauseCard(s) }
            item {
                FgCard {
                    CardTitle("Blocks", "${s.blocksToday} today · ${s.blockStacks.sumOf { it.sum().toDouble() }.toInt()} this week")
                    StackedColumnChart(
                        stacks = s.blockStacks,
                        categories = ReasonNames,
                        xLabels = s.xLabels,
                        tooltipLabels = s.fullLabels,
                        valueFormat = { it.roundToInt().toString() },
                    )
                }
            }
            item {
                FgCard {
                    CardTitle("When distractions hit", "Blocks by hour of day, last 7 days")
                    HourHeatmap(s.hourly, unit = "blocks")
                }
            }
            item {
                FgCard {
                    val total = s.focusMinutes.sum()
                    CardTitle("Focus time", "${formatMinutes(total.roundToInt())} this week · goal ${formatMinutes(s.focusGoal)} a day")
                    ColumnChart(
                        values = s.focusMinutes,
                        xLabels = s.xLabels,
                        tooltipLabels = s.fullLabels,
                        valueFormat = { formatMinutes(it.roundToInt()) },
                        // One unit per axis: whole minutes up to 3 h, whole/half hours above.
                        axisFormat = { if (maxOf(s.focusMinutes.maxOrNull() ?: 0f, s.focusGoal.toFloat()) <= 180f) "${it.roundToInt()}m" else "${trim(it / 60f)}h" },
                        reference = s.focusGoal.toFloat(),
                        referenceLabel = "Goal",
                    )
                }
            }
        }
    }
    val current = ui
    if (editGoals && current != null) {
        GoalsEditorSheet(current.goalSettings, onDismiss = { editGoals = false }, onChange = vm::updateGoal)
    }
}

// ---------- Goals ----------

private fun goalValue(type: GoalType, v: Long): String = if (type.unit == GoalUnit.MINUTES) formatMinutes(v.toInt()) else "$v"

private val Good = Color(0xFF0CA30C)
private val Serious = Color(0xFFEC835A)

@Composable
private fun GoalsCard(s: StatsUi, firstDay: LocalDate, onEdit: () -> Unit) {
    val g = s.goals
    FgCard {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Rounded.LocalFireDepartment, null, tint = Fg.Gold, modifier = Modifier.size(34.dp))
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                Text(if (g.streak == 1) "1-day streak" else "${g.streak}-day streak", style = MaterialTheme.typography.titleLarge)
                Text("Best ${g.bestStreak} · days with every goal met", style = MaterialTheme.typography.bodyMedium)
            }
            Pill("Edit goals", modifier = Modifier.clickable(onClick = onEdit))
        }
        Spacer(Modifier.height(18.dp))
        Text("Today", style = MaterialTheme.typography.titleMedium)
        Spacer(Modifier.height(8.dp))
        if (g.today.isEmpty()) {
            Text("No goals switched on. Tap Edit goals to add some.", style = MaterialTheme.typography.bodyMedium)
        }
        g.today.forEachIndexed { i, r ->
            if (i > 0) Spacer(Modifier.height(14.dp))
            GoalRow(r)
        }
        Spacer(Modifier.height(22.dp))
        val today = LocalDate.now()
        MonthCalendar(
            scoreOf = { GoalEngine.score(g.byDay[it]) },
            detailOf = { d ->
                val r = g.byDay[d].orEmpty().filter { it.met != null }
                val label = d.format(java.time.format.DateTimeFormatter.ofPattern("EEE, MMM d", Locale.getDefault()))
                if (r.isEmpty()) "$label · no data" else "$label · ${r.count { it.met == true }} of ${r.size} goals met" + if (d == today) " so far" else ""
            },
            today = today,
            firstDay = firstDay,
        )
    }
}

@Composable
private fun GoalRow(r: GoalResult) {
    val t = r.type
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(t.title, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
        Text(
            when {
                r.met == null -> "–"
                t == GoalType.APP_LIMITS -> if (r.actual == 0L) "All under" else "${r.actual} over"
                else -> "${goalValue(t, r.actual)} / ${goalValue(t, r.target.toLong())}"
            },
            style = MaterialTheme.typography.bodyLarge,
        )
    }
    Spacer(Modifier.height(6.dp))
    ThinBar(r.progress, color = if (r.met == false && t.atMost) Serious else Fg.Accent)
    // Status = icon + words (never color alone).
    val (icon, tint, text) = when {
        r.met == null -> Triple(Icons.Rounded.HelpOutline, Fg.TextDim,
            when (t) {
                GoalType.DISTRACTING_TIME -> "Add focus-mode apps in Blocks to measure this"
                GoalType.APP_LIMITS -> "Add app limits in Blocks (needs usage access)"
                else -> "Needs usage access"
            })
        t == GoalType.APP_LIMITS && r.met == true -> Triple(Icons.Rounded.CheckCircle, Good, "On track · every limited app is under its limit")
        t == GoalType.APP_LIMITS -> Triple(Icons.Rounded.Error, Serious,
            if (r.actual == 1L) "1 app went over its limit" else "${r.actual} apps went over their limits")
        t.atMost && r.met == true -> Triple(Icons.Rounded.CheckCircle, Good,
            if (r.target == 0) "On track" else "On track · ${goalValue(t, r.target - r.actual)} left")
        t.atMost -> Triple(Icons.Rounded.Error, Serious, "Over by ${goalValue(t, r.actual - r.target)}")
        r.met == true -> Triple(Icons.Rounded.CheckCircle, Good, "Done")
        else -> Triple(Icons.Rounded.Timelapse, Fg.TextDim, "${goalValue(t, r.target - r.actual)} to go")
    }
    Row(Modifier.padding(top = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Icon(icon, null, tint = tint, modifier = Modifier.size(14.dp))
        Spacer(Modifier.width(5.dp))
        Text(text, style = MaterialTheme.typography.bodyMedium.copy(fontSize = 12.sp))
    }
}

@Composable
private fun WeeklyCard(r: WeeklyReport) {
    FgCard {
        CardTitle("This week", "Also sent as a notification on Sunday evening")
        Text(ReportText.title(r), style = MaterialTheme.typography.bodyLarge)
        ReportText.lines(r).forEach { line ->
            Row(Modifier.padding(top = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(6.dp).clip(CircleShape).background(Fg.Accent))
                Spacer(Modifier.width(10.dp))
                Text(line, style = MaterialTheme.typography.bodyMedium)
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun GoalsEditorSheet(settings: List<GoalSetting>, onDismiss: () -> Unit, onChange: (GoalType, Int, Boolean) -> Unit) {
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true), containerColor = Fg.Card) {
        Column(Modifier.padding(horizontal = 24.dp).padding(bottom = 32.dp).verticalScroll(rememberScrollState())) {
            Text("Daily goals", style = MaterialTheme.typography.headlineSmall)
            Text("A day counts toward your streak when every goal that's on is met.", style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(top = 6.dp, bottom = 12.dp))
            settings.forEach { g ->
                var target by remember(g.type, g.target) { mutableFloatStateOf(g.target.toFloat()) }
                Column(Modifier.padding(vertical = 10.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(g.type.title, style = MaterialTheme.typography.titleMedium)
                            Text(
                                if (g.type == GoalType.APP_LIMITS) "Every app with a daily limit stays under it"
                                else (if (g.type.atMost) "At most " else "At least ") + goalValue(g.type, target.toLong()) + " a day",
                                style = MaterialTheme.typography.bodyMedium,
                            )
                        }
                        Switch(
                            g.enabled, { onChange(g.type, target.toInt(), it) },
                            colors = SwitchDefaults.colors(checkedTrackColor = Fg.Accent, checkedThumbColor = Fg.OnAccent),
                        )
                    }
                    if (g.enabled && g.type.range.first != g.type.range.last) {
                        val r = g.type.range
                        Slider(
                            value = target,
                            onValueChange = { target = (Math.round((it - r.first) / g.type.step) * g.type.step + r.first).toFloat().coerceIn(r.first.toFloat(), r.last.toFloat()) },
                            onValueChangeFinished = { onChange(g.type, target.toInt(), true) },
                            valueRange = r.first.toFloat()..r.last.toFloat(),
                            colors = SliderDefaults.colors(thumbColor = Fg.Accent, activeTrackColor = Fg.Accent, inactiveTrackColor = Fg.CardHigh),
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun CardTitle(title: String, subtitle: String? = null) {
    Text(title, style = MaterialTheme.typography.titleMedium)
    if (subtitle != null) Text(subtitle, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(top = 2.dp))
    Spacer(Modifier.height(14.dp))
}

/** Hero figure (today) + delta vs the average of earlier days, then the 7-day columns. */
@Composable
private fun ScreenTimeCard(s: StatsUi) {
    FgCard {
        Text("Screen time today", style = MaterialTheme.typography.bodyMedium)
        Text(formatDuration(s.screenMs.last()), fontSize = 48.sp, fontWeight = FontWeight.SemiBold, color = Fg.Text)
        val earlier = s.screenMs.dropLast(1).filter { it > 0 }
        if (earlier.isNotEmpty()) {
            val avg = earlier.average()
            val pct = ((s.screenMs.last() - avg) / avg * 100).roundToInt()
            val down = pct <= 0
            Row(verticalAlignment = Alignment.CenterVertically) {
                // Status color on the icon (with the words carrying the meaning), never on the text.
                Icon(
                    if (down) Icons.Rounded.ArrowDownward else Icons.Rounded.ArrowUpward, null,
                    tint = if (down) Color(0xFF0CA30C) else Color(0xFFEC835A), modifier = Modifier.size(16.dp),
                )
                Spacer(Modifier.width(4.dp))
                Text(
                    "${abs(pct)}% ${if (down) "below" else "above"} your daily average (${formatDuration(avg.toLong())})",
                    style = MaterialTheme.typography.bodyMedium,
                )
            }
        }
        Spacer(Modifier.height(16.dp))
        ColumnChart(
            values = s.screenMs.map { it / 3_600_000f },
            xLabels = s.xLabels,
            tooltipLabels = s.fullLabels,
            valueFormat = { formatDuration((it * 3_600_000).toLong()) },
            axisFormat = { "${trim(it)}h" },
        )
    }
}

@Composable
private fun TopAppsCard(s: StatsUi) {
    FgCard {
        CardTitle("Most used today", "${s.opensToday} app opens")
        if (s.topApps.isEmpty()) {
            Text("No usage recorded yet today.", style = MaterialTheme.typography.bodyMedium)
            return@FgCard
        }
        val max = s.topApps.first().ms.coerceAtLeast(1)
        s.topApps.forEachIndexed { i, a ->
            if (i > 0) Spacer(Modifier.height(14.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                AppIcon(a.pkg, 36.dp)
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Row {
                        Text(a.label, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
                        Text(formatDuration(a.ms), style = MaterialTheme.typography.bodyLarge)
                    }
                    Spacer(Modifier.height(6.dp))
                    ThinBar(a.ms / max.toFloat())
                    Text("${a.opens} opens", style = MaterialTheme.typography.bodyMedium.copy(fontSize = 12.sp), modifier = Modifier.padding(top = 4.dp))
                }
            }
        }
    }
}

@Composable
private fun ShortFormCard(s: StatsUi) {
    FgCard {
        CardTitle("Reels & Shorts today")
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Figure("${s.reelsBlockedToday}", "blocked", Modifier.weight(1f))
            Figure("${s.shortViewsToday}", "watched", Modifier.weight(1f))
            Figure(formatDuration(s.shortMsToday), "watching", Modifier.weight(1f))
        }
        Text(
            "Watched and watch time count while Reels/Shorts are allowed (daily allowance or blocking off).",
            style = MaterialTheme.typography.bodyMedium.copy(fontSize = 12.sp),
            modifier = Modifier.padding(top = 12.dp),
        )
    }
}

@Composable
private fun PauseCard(s: StatsUi) {
    FgCard {
        CardTitle("Mindful pauses today", "How often you turned back when a limited app asked")
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Figure("${s.pausesShown}", "asked", Modifier.weight(1f))
            Figure("${s.pausesClosed}", "closed the app", Modifier.weight(1f))
            Figure("${s.pausesContinued}", "kept going", Modifier.weight(1f))
        }
    }
}

@Composable
private fun Figure(value: String, label: String, modifier: Modifier) {
    Column(modifier) {
        Text(value, fontSize = 28.sp, fontWeight = FontWeight.SemiBold, color = Fg.Text)
        Text(label, style = MaterialTheme.typography.bodyMedium)
    }
}

private fun trim(v: Float): String = if (v == v.toInt().toFloat()) v.toInt().toString() else "%.1f".format(v)
