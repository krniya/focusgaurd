package com.focusguard.app.ui.screens

import com.focusguard.app.ui.components.LocalBottomBarSpace
import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material.icons.rounded.Warning
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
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
import com.focusguard.app.data.ScheduleMath
import com.focusguard.app.data.db.FocusSessionEntity
import com.focusguard.app.data.db.ScheduleEntity
import com.focusguard.app.data.repo.FocusRepository
import com.focusguard.app.data.settings.AppSettings
import com.focusguard.app.data.settings.SettingsRepository
import com.focusguard.app.data.usage.UsageTracker
import com.focusguard.app.data.usage.startOfTodayMillis
import com.focusguard.app.service.FocusSessionService
import com.focusguard.app.ui.components.CreamCta
import com.focusguard.app.ui.components.FgCard
import com.focusguard.app.ui.components.FocusRing
import com.focusguard.app.ui.components.GlowBackground
import com.focusguard.app.ui.components.ListRow
import com.focusguard.app.ui.components.Pill
import com.focusguard.app.ui.components.SegmentBar
import com.focusguard.app.ui.formatCountdown
import com.focusguard.app.ui.formatDuration
import com.focusguard.app.ui.formatMinuteOfDay
import com.focusguard.app.ui.formatMinutes
import com.focusguard.app.ui.formatStartsIn
import com.focusguard.app.ui.formatTime
import com.focusguard.app.ui.theme.Fg
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject

data class ScreenTime(val totalMs: Long, val distractingMs: Long)

@HiltViewModel
class FocusViewModel @Inject constructor(
    private val repo: FocusRepository,
    private val settingsRepo: SettingsRepository,
    private val usage: UsageTracker,
    @ApplicationContext private val ctx: Context,
) : ViewModel() {
    private val dayStart = startOfTodayMillis()
    private fun <T> kotlinx.coroutines.flow.Flow<T>.state(initial: T) = stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), initial)

    val sessions = repo.sessionsSince(dayStart).state(emptyList())
    val settings = settingsRepo.settings.state(AppSettings())
    val blockedToday = repo.blockedCountSince(dayStart).state(0)
    val schedules = repo.scheduleList.state(emptyList())
    private val distracting = repo.apps.state(emptyList())

    private val _screenTime = MutableStateFlow<ScreenTime?>(null)
    val screenTime: StateFlow<ScreenTime?> = _screenTime

    fun hasUsageAccess(): Boolean = usage.hasPermission()

    fun refreshUsage() = viewModelScope.launch(Dispatchers.Default) {
        if (!usage.hasPermission()) {
            _screenTime.value = null
            return@launch
        }
        val map = usage.usageToday()
        val set = distracting.value.map { it.packageName }.toSet()
        _screenTime.value = ScreenTime(usage.totalScreenTime(map), map.filterKeys { it in set }.values.sum())
    }

    fun start(minutes: Int) = viewModelScope.launch {
        repo.startSession(minutes)
        FocusSessionService.start(ctx)
    }

    fun stop() = FocusSessionService.stop(ctx)
    fun setStrict(on: Boolean) = viewModelScope.launch { settingsRepo.setStrictMode(on) }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun FocusScreen(vm: FocusViewModel, onOpenSchedule: () -> Unit, onOpenBlocks: () -> Unit) {
    val ctx = LocalContext.current
    val sessions by vm.sessions.collectAsStateWithLifecycle()
    val settings by vm.settings.collectAsStateWithLifecycle()
    val blocked by vm.blockedToday.collectAsStateWithLifecycle()
    val schedules by vm.schedules.collectAsStateWithLifecycle()
    val screenTime by vm.screenTime.collectAsStateWithLifecycle()

    var resumeTick by remember { mutableIntStateOf(0) }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { resumeTick++; vm.refreshUsage() }
    val usageOn = remember(resumeTick) { vm.hasUsageAccess() }
    val overlayOn = remember(resumeTick) { Permissions.canDrawOverlays(ctx) }

    val now by produceState(System.currentTimeMillis()) {
        while (true) {
            value = System.currentTimeMillis()
            delay(1000)
        }
    }
    val active: FocusSessionEntity? = sessions.firstOrNull { !it.completed && it.endsAt > now }
    val focusedToday = sessions.sumOf { (minOf(it.endsAt, now) - it.startedAt).coerceAtLeast(0) }
    var showStart by rememberSaveable { mutableStateOf(false) }

    GlowBackground {
        Column(
            Modifier.fillMaxSize().statusBarsPadding().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Row(Modifier.fillMaxWidth().padding(top = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("FocusGuard", style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f))
                Row(
                    Modifier.clip(CircleShape).background(Fg.Card).clickable(onClick = onOpenBlocks).padding(horizontal = 14.dp, vertical = 9.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(Icons.Rounded.Shield, null, tint = Fg.Gold, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("$blocked blocked today", color = Fg.Text, fontSize = 14.sp)
                }
            }

            Spacer(Modifier.height(28.dp))
            if (active != null) {
                val total = (active.endsAt - active.startedAt).toFloat()
                FocusRing(
                    progress = (now - active.startedAt) / total,
                    big = formatCountdown(active.endsAt - now),
                    small = "Ends at ${formatTime(active.endsAt)}",
                )
            } else {
                FocusRing(
                    progress = focusedToday / (settings.focusGoalMinutes * 60_000f),
                    big = formatDuration(focusedToday),
                    small = "Focus goal ${formatMinutes(settings.focusGoalMinutes)}",
                )
            }
            Spacer(Modifier.height(28.dp))

            if (!usageOn || !overlayOn) {
                FgCard(onClick = { if (!usageOn) Permissions.openUsageAccess(ctx) else Permissions.openOverlaySettings(ctx) }) {
                    ListRow(
                        title = "Blocking is off",
                        subtitle = if (!usageOn) "Allow Usage access so FocusGuard can see which app is open."
                        else "Allow \"Display over other apps\" so FocusGuard can show the block and pause screens.",
                        leading = { Icon(Icons.Rounded.Warning, null, tint = Fg.Orange, modifier = Modifier.size(32.dp)) },
                    )
                }
                Spacer(Modifier.height(14.dp))
            }

            val st = screenTime
            if (st != null) {
                FgCard(onClick = onOpenBlocks) {
                    ListRow(title = formatDuration(st.totalMs), subtitle = "Screen time today")
                    Spacer(Modifier.height(16.dp))
                    val day = 8 * 3600_000f // bar scale: 8h
                    SegmentBar(
                        listOf(
                            (st.distractingMs / day) to Fg.Orange,
                            ((st.totalMs - st.distractingMs) / day) to Fg.Accent,
                        ),
                    )
                    Spacer(Modifier.height(10.dp))
                    Text("${formatDuration(st.distractingMs)} on distracting apps", style = MaterialTheme.typography.bodyMedium)
                }
                Spacer(Modifier.height(14.dp))
            }

            Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                StatTile("$blocked", "Blocks today", Modifier.weight(1f))
                StatTile("${sessions.size}", "Focus sessions", Modifier.weight(1f))
            }

            val upcoming = upcomingSchedule(schedules)
            if (upcoming != null) {
                Text(
                    "Upcoming schedule",
                    style = MaterialTheme.typography.bodyLarge.copy(color = Fg.TextDim),
                    modifier = Modifier.fillMaxWidth().padding(top = 26.dp, bottom = 12.dp, start = 4.dp),
                )
                val (s, status) = upcoming
                FgCard(onClick = onOpenSchedule) {
                    ListRow(
                        title = s.name,
                        subtitle = "${formatMinuteOfDay(s.startMinute)} - ${formatMinuteOfDay(s.endMinute)}",
                        leading = { Text(scheduleEmoji(s.startMinute), fontSize = 36.sp) },
                        trailing = { Pill(status, textColor = if (status == "Active now") Fg.Accent else Fg.Text) },
                    )
                }
            }
            Spacer(Modifier.height(LocalBottomBarSpace.current + 76.dp)) // room for the Start button
        }

        // Bottom CTA
        Box(Modifier.align(Alignment.BottomCenter).padding(start = 20.dp, end = 20.dp, bottom = LocalBottomBarSpace.current)) {
            when {
                active == null -> CreamCta("Start focus timer", onClick = { showStart = true })
                settings.strictMode -> CreamCta("Strict mode · ends ${formatTime(active.endsAt)}", onClick = {}, icon = Icons.Rounded.Lock)
                else -> CreamCta("End session", onClick = vm::stop, icon = Icons.Rounded.Stop)
            }
        }
    }

    if (showStart) {
        StartSessionSheet(
            strict = settings.strictMode,
            onStrictChange = vm::setStrict,
            onDismiss = { showStart = false },
            onStart = { minutes ->
                showStart = false
                vm.start(minutes)
            },
        )
    }
}

@Composable
private fun StatTile(value: String, label: String, modifier: Modifier) {
    FgCard(modifier) {
        Text(value, fontSize = 30.sp, fontWeight = FontWeight.Bold, color = Fg.Text)
        Text(label, style = MaterialTheme.typography.bodyMedium)
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
private fun StartSessionSheet(strict: Boolean, onStrictChange: (Boolean) -> Unit, onDismiss: () -> Unit, onStart: (Int) -> Unit) {
    var minutes by rememberSaveable { mutableIntStateOf(25) }
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true), containerColor = Fg.Card) {
        Column(Modifier.padding(horizontal = 24.dp).padding(bottom = 32.dp)) {
            Text("Focus session", style = MaterialTheme.typography.headlineSmall)
            Text("Your distracting apps are blocked until the timer ends.", style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(top = 6.dp))
            Spacer(Modifier.height(22.dp))
            FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                listOf(5, 15, 25, 45, 60, 90, 120).forEach { m ->
                    val sel = m == minutes
                    Text(
                        formatMinutes(m),
                        color = if (sel) Fg.OnAccent else Fg.Text,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.clip(CircleShape).background(if (sel) Fg.Accent else Fg.CardHigh)
                            .clickable { minutes = m }.padding(horizontal = 20.dp, vertical = 12.dp),
                    )
                }
            }
            Spacer(Modifier.height(22.dp))
            Row(
                Modifier.fillMaxWidth().clip(MaterialTheme.shapes.medium).background(Fg.CardHigh).padding(16.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f)) {
                    Text("Strict mode", style = MaterialTheme.typography.titleMedium)
                    Text("You can't end the session early.", style = MaterialTheme.typography.bodyMedium)
                }
                Switch(strict, onStrictChange, colors = SwitchDefaults.colors(checkedTrackColor = Fg.Accent, checkedThumbColor = Fg.OnAccent))
            }
            Spacer(Modifier.height(24.dp))
            CreamCta("Start ${formatMinutes(minutes)}", onClick = { onStart(minutes) })
        }
    }
}

/** Active schedule first, otherwise the one that starts soonest. */
private fun upcomingSchedule(list: List<ScheduleEntity>): Pair<ScheduleEntity, String>? {
    list.firstOrNull { ScheduleMath.isActive(it) }?.let { return it to "Active now" }
    return list.mapNotNull { s -> ScheduleMath.minutesUntilStart(s)?.let { s to it } }
        .minByOrNull { it.second }?.let { (s, m) -> s to formatStartsIn(m) }
}

fun scheduleEmoji(startMinute: Int): String = when (startMinute / 60) {
    in 5..11 -> "🌅"
    in 12..16 -> "⛅"
    in 17..20 -> "🌇"
    else -> "🌙"
}
