package com.focusguard.app.ui.screens

import com.focusguard.app.ui.components.LocalBottomBarSpace
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Timer
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.focusguard.app.Permissions
import com.focusguard.app.data.apps.InstalledApp
import com.focusguard.app.data.apps.InstalledApps
import com.focusguard.app.data.db.AppLimitEntity
import com.focusguard.app.data.db.DistractingAppEntity
import com.focusguard.app.data.repo.FocusRepository
import com.focusguard.app.data.health.HealthStore
import com.focusguard.app.data.stats.StatKeys
import com.focusguard.app.data.stats.StatsRepository
import com.focusguard.app.data.stats.dayKey
import kotlinx.coroutines.flow.map
import java.time.LocalDate
import kotlin.math.roundToInt
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.HelpOutline
import androidx.compose.material.icons.rounded.Update
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.sp
import com.focusguard.app.data.settings.AppSettings
import com.focusguard.app.data.settings.SettingsRepository
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import com.focusguard.app.data.usage.UsageTracker
import com.focusguard.app.ui.components.AppIcon
import com.focusguard.app.ui.components.FgCard
import com.focusguard.app.ui.components.GlowBackground
import com.focusguard.app.ui.components.ListRow
import com.focusguard.app.ui.components.PageHeader
import com.focusguard.app.ui.components.SectionHeader
import com.focusguard.app.ui.components.StatusFooter
import com.focusguard.app.ui.formatDuration
import com.focusguard.app.ui.formatMinutes
import com.focusguard.app.ui.theme.Fg
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject

@HiltViewModel
class BlocksViewModel @Inject constructor(
    private val repo: FocusRepository,
    private val usage: UsageTracker,
    private val installed: InstalledApps,
    private val settingsRepo: SettingsRepository,
    private val health: HealthStore,
    stats: StatsRepository,
) : ViewModel() {
    /** Reels/Shorts watched today (counts toward the daily allowance). */
    val shortViewsToday = stats.observeSince(LocalDate.now())
        .map { l -> l.filter { it.day == LocalDate.now().dayKey() && it.statKey.startsWith(StatKeys.SHORT_VIEWS) }.sumOf { it.value } }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), 0L)
    fun setAllowance(n: Int) = viewModelScope.launch { settingsRepo.setReelsDailyAllowance(n) }
    fun setShowCounter(on: Boolean) = viewModelScope.launch { settingsRepo.setShowReelsCounter(on) }
    fun setMindfulPause(on: Boolean) = viewModelScope.launch { settingsRepo.setMindfulPause(on) }

    /** featureId -> detection status for the installed app version. */
    private val _detection = MutableStateFlow<Map<String, DetectionStatus>>(emptyMap())
    val detection: StateFlow<Map<String, DetectionStatus>> = _detection

    val settings = settingsRepo.settings.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), AppSettings())
    val strictLocked = repo.strictLocked.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), false)
    fun setAllowReelsFromChats(on: Boolean) = viewModelScope.launch { settingsRepo.setAllowReelsFromChats(on) }
    val features = repo.features.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())
    val distracting = repo.apps.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())
    val limits = repo.appLimits.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    private val _usage = MutableStateFlow<Map<String, Long>>(emptyMap())
    val usageToday: StateFlow<Map<String, Long>> = _usage
    private val _hasUsage = MutableStateFlow(true)
    val hasUsageAccess: StateFlow<Boolean> = _hasUsage
    private val _apps = MutableStateFlow<List<InstalledApp>>(emptyList())
    val installedApps: StateFlow<List<InstalledApp>> = _apps

    fun refresh() = viewModelScope.launch(Dispatchers.Default) {
        _hasUsage.value = usage.hasPermission()
        _usage.value = usage.usageToday()
        if (_apps.value.isEmpty()) _apps.value = installed.list()
        val a11yOn = health.accessibilityOn()
        _detection.value = features.value.associate { f ->
            val what = f.label.substringAfter(' ')
            val app = f.label.substringBefore(' ')
            val installedVersion = health.installedVersion(f.packageName)
            val verified = health.verifiedVersion(f.id)
            f.id to when {
                installedVersion == null -> DetectionStatus(null, "$app isn't installed")
                !a11yOn -> DetectionStatus(false, "Needs the optional accessibility service · Settings → Permissions")
                verified == null -> DetectionStatus(null, "Not checked yet · open $what once to confirm")
                verified.code == installedVersion.code -> DetectionStatus(true, "Working on $app ${installedVersion.name}")
                else -> DetectionStatus(false, "$app updated to ${installedVersion.name} · open $what once to re-check")
            }
        }
    }

    fun toggleFeature(id: String, on: Boolean) = viewModelScope.launch { repo.setFeatureEnabled(id, on) }
    fun addDistracting(app: InstalledApp) = viewModelScope.launch { repo.addDistractingApp(DistractingAppEntity(app.packageName, app.label)) }
    fun removeDistracting(pkg: String) = viewModelScope.launch { repo.removeDistractingApp(pkg) }
    fun saveLimit(pkg: String, label: String, minutes: Int) = viewModelScope.launch { repo.saveLimit(AppLimitEntity(pkg, label, minutes)) }
    fun removeLimit(pkg: String) = viewModelScope.launch { repo.deleteLimit(pkg) }
}

private enum class Picker { LIMIT, DISTRACTING }

data class DetectionStatus(val ok: Boolean?, val text: String)

@Composable
fun BlocksScreen(vm: BlocksViewModel) {
    val ctx = LocalContext.current
    val features by vm.features.collectAsStateWithLifecycle()
    val distracting by vm.distracting.collectAsStateWithLifecycle()
    val limits by vm.limits.collectAsStateWithLifecycle()
    val usage by vm.usageToday.collectAsStateWithLifecycle()
    val hasUsage by vm.hasUsageAccess.collectAsStateWithLifecycle()
    val installed by vm.installedApps.collectAsStateWithLifecycle()
    val settings by vm.settings.collectAsStateWithLifecycle()
    val strictLocked by vm.strictLocked.collectAsStateWithLifecycle()
    val detection by vm.detection.collectAsStateWithLifecycle()
    val shortViews by vm.shortViewsToday.collectAsStateWithLifecycle()

    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { vm.refresh() }

    var picker by remember { mutableStateOf<Picker?>(null) }
    var limitEdit by remember { mutableStateOf<AppLimitEntity?>(null) }

    GlowBackground {
        LazyColumn(
            Modifier.fillMaxSize().statusBarsPadding(),
            contentPadding = PaddingValues(start = 20.dp, end = 20.dp, bottom = LocalBottomBarSpace.current),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            item { PageHeader("Blocks") }

            // ---- App limits
            item { SectionHeader("App Limits", action = "Add App") { picker = Picker.LIMIT } }
            if (limits.isNotEmpty()) {
                item {
                    FgCard {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text("Mindful pause", style = MaterialTheme.typography.titleMedium)
                                Text(
                                    "Ask \"How long do you want to use?\" when a limited app opens. Usage reminders arrive every 5 min while it's open.",
                                    style = MaterialTheme.typography.bodyMedium,
                                )
                            }
                            Switch(
                                settings.mindfulPause, vm::setMindfulPause,
                                enabled = !(strictLocked && settings.mindfulPause), // can't switch it off during a strict session
                                colors = SwitchDefaults.colors(checkedTrackColor = Fg.Accent, checkedThumbColor = Fg.OnAccent),
                            )
                        }
                    }
                }
            }
            if (!hasUsage) {
                item {
                    FgCard(onClick = { Permissions.openUsageAccess(ctx) }) {
                        ListRow(
                            "Allow usage access",
                            "Needed to measure how long you've used each app today.",
                            leading = { Icon(Icons.Rounded.Timer, null, tint = Fg.Orange, modifier = Modifier.size(32.dp)) },
                        )
                    }
                }
            }
            if (limits.isEmpty()) {
                item { EmptyHint("Give an app a daily time allowance. When it runs out, the app is blocked until tomorrow.") }
            }
            items(limits, key = { "limit_" + it.packageName }) { l ->
                val used = usage[l.packageName] ?: 0L
                val over = used >= l.dailyLimitMinutes * 60_000L
                FgCard(
                    onClick = { limitEdit = l },
                    footer = {
                        StatusFooter(
                            active = over,
                            activeText = "Blocking until tomorrow",
                            inactiveText = "${formatDuration(l.dailyLimitMinutes * 60_000L - used)} left today",
                        )
                    },
                ) {
                    ListRow(l.label, "${formatDuration(used)} spent / ${formatMinutes(l.dailyLimitMinutes)}", leading = { AppIcon(l.packageName) })
                }
            }

            // ---- Reels / Shorts
            item { SectionHeader("Block Shorts") }
            items(features, key = { "f_" + it.id }) { f ->
                FgCard(
                    onClick = { vm.toggleFeature(f.id, !f.enabled) },
                    footer = { StatusFooter(f.enabled) },
                ) {
                    ListRow(f.label, "Only this screen is blocked, the rest of the app stays usable.", leading = { AppIcon(f.packageName) }, trailing = null)
                    detection[f.id]?.let { d ->
                        Row(Modifier.padding(top = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                            Icon(
                                when (d.ok) { true -> Icons.Rounded.CheckCircle; false -> Icons.Rounded.Update; null -> Icons.Rounded.HelpOutline },
                                null,
                                tint = when (d.ok) { true -> Color(0xFF0CA30C); false -> Color(0xFFEC835A); null -> Fg.TextDim },
                                modifier = Modifier.size(16.dp),
                            )
                            Spacer(Modifier.width(6.dp))
                            Text(d.text, style = MaterialTheme.typography.bodyMedium.copy(fontSize = 12.sp))
                        }
                    }
                }
            }
            if (features.any { it.enabled }) {
                item { AllowanceCard(settings.reelsDailyAllowance, settings.showReelsCounter, shortViews, strictLocked, vm::setAllowance, vm::setShowCounter) }
            }
            if (features.any { it.id == "instagram_reels" && it.enabled }) {
                item {
                    FgCard {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text("Allow Reels from chats", style = MaterialTheme.typography.titleMedium)
                                Text("Reels a friend sends you in DMs still open.", style = MaterialTheme.typography.bodyMedium)
                            }
                            Switch(
                                settings.allowReelsFromChats, vm::setAllowReelsFromChats,
                                colors = SwitchDefaults.colors(checkedTrackColor = Fg.Accent, checkedThumbColor = Fg.OnAccent),
                            )
                        }
                    }
                }
            }

            // ---- Focus mode apps
            item { SectionHeader("Focus Mode Apps", action = "Add App") { picker = Picker.DISTRACTING } }
            item {
                Text(
                    "Blocked completely during focus sessions and schedules.",
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.padding(start = 4.dp),
                )
            }
            if (distracting.isEmpty()) {
                item { EmptyHint("No apps yet. Add the apps that pull you away when you want to focus.") }
            } else {
                item {
                    FgCard {
                        distracting.forEachIndexed { i, a ->
                            if (i > 0) Spacer(Modifier.height(14.dp))
                            ListRow(
                                a.label,
                                leading = { AppIcon(a.packageName, 44.dp) },
                                trailing = {
                                    // Strict session: apps can be added but not removed until it ends.
                                    if (!strictLocked) {
                                        IconButton(onClick = { vm.removeDistracting(a.packageName) }) {
                                            Icon(Icons.Rounded.Close, "Remove", tint = Fg.TextDim)
                                        }
                                    }
                                },
                            )
                        }
                    }
                }
            }
        }
    }

    picker?.let { mode ->
        val exclude = when (mode) {
            Picker.LIMIT -> limits.map { it.packageName }.toSet()
            Picker.DISTRACTING -> distracting.map { it.packageName }.toSet()
        }
        AppPickerSheet(
            title = if (mode == Picker.LIMIT) "Limit an app" else "Add distracting app",
            apps = installed.filter { it.packageName !in exclude },
            onDismiss = { picker = null },
            onPick = { app ->
                picker = null
                if (mode == Picker.LIMIT) limitEdit = AppLimitEntity(app.packageName, app.label, 30) else vm.addDistracting(app)
            },
        )
    }

    limitEdit?.let { l ->
        LimitDialog(
            limit = l,
            isNew = limits.none { it.packageName == l.packageName },
            onDismiss = { limitEdit = null },
            onSave = { minutes -> vm.saveLimit(l.packageName, l.label, minutes); limitEdit = null },
            onRemove = { vm.removeLimit(l.packageName); limitEdit = null },
        )
    }
}

/** BrainPal-style daily allowance: N Reels/Shorts a day, then blocked; plus the floating counter switch. */
@Composable
private fun AllowanceCard(
    allowance: Int,
    showCounter: Boolean,
    watchedToday: Long,
    locked: Boolean,
    onAllowance: (Int) -> Unit,
    onShowCounter: (Boolean) -> Unit,
) {
    var value by remember(allowance) { mutableFloatStateOf(allowance.toFloat()) }
    FgCard {
        Text("Daily allowance", style = MaterialTheme.typography.titleMedium)
        Text(
            if (value.toInt() == 0) "Blocked completely" else "Watch up to ${value.toInt()} Reels & Shorts a day, then they're blocked until midnight",
            style = MaterialTheme.typography.bodyMedium,
            modifier = Modifier.padding(top = 2.dp),
        )
        Slider(
            value = value,
            onValueChange = { value = it.roundToInt().toFloat() },
            onValueChangeFinished = { onAllowance(value.toInt()) },
            valueRange = 0f..50f,
            steps = 49,
            enabled = !locked,
            colors = SliderDefaults.colors(
                thumbColor = Fg.Accent, activeTrackColor = Fg.Accent, inactiveTrackColor = Fg.CardHigh,
                activeTickColor = Color.Transparent, inactiveTickColor = Color.Transparent, // 50 tick dots = noise
            ),
        )
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                if (allowance > 0) "Today: $watchedToday of $allowance watched" else "Today: $watchedToday watched",
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.weight(1f),
            )
            if (locked) Text("Locked (strict)", style = MaterialTheme.typography.bodyMedium.copy(fontSize = 12.sp))
        }
        Spacer(Modifier.height(16.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("Floating counter", style = MaterialTheme.typography.titleMedium)
                Text("Shows today's count over Reels & Shorts. Drag to move, tap for details.", style = MaterialTheme.typography.bodyMedium)
            }
            Switch(showCounter, onShowCounter, colors = SwitchDefaults.colors(checkedTrackColor = Fg.Accent, checkedThumbColor = Fg.OnAccent))
        }
    }
}

@Composable
private fun EmptyHint(text: String) {
    FgCard { Text(text, style = MaterialTheme.typography.bodyMedium) }
}

@Composable
private fun LimitDialog(limit: AppLimitEntity, isNew: Boolean, onDismiss: () -> Unit, onSave: (Int) -> Unit, onRemove: () -> Unit) {
    // 5 min .. 4 h in 5 min steps
    var minutes by remember { mutableFloatStateOf(limit.dailyLimitMinutes.toFloat()) }
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = Fg.Card,
        title = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                AppIcon(limit.packageName, 40.dp)
                Spacer(Modifier.width(12.dp))
                Text(limit.label, style = MaterialTheme.typography.titleLarge)
            }
        },
        text = {
            Column {
                Text("Daily limit", style = MaterialTheme.typography.bodyMedium)
                Text(formatMinutes(minutes.toInt()), style = MaterialTheme.typography.headlineSmall, modifier = Modifier.padding(vertical = 8.dp))
                Slider(
                    value = minutes,
                    onValueChange = { minutes = (Math.round(it / 5f) * 5f).coerceIn(5f, 240f) },
                    valueRange = 5f..240f,
                    steps = 46,
                    colors = SliderDefaults.colors(thumbColor = Fg.Accent, activeTrackColor = Fg.Accent, inactiveTrackColor = Fg.CardHigh),
                )
                Text("Resets every day at midnight.", style = MaterialTheme.typography.bodyMedium)
            }
        },
        confirmButton = { TextButton(onClick = { onSave(minutes.toInt()) }) { Text("Save", color = Fg.Accent) } },
        dismissButton = {
            if (isNew) {
                TextButton(onClick = onDismiss) { Text("Cancel", color = Fg.TextDim) }
            } else {
                TextButton(onClick = onRemove) { Text("Remove limit", color = Fg.Red) }
            }
        },
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AppPickerSheet(title: String, apps: List<InstalledApp>, onDismiss: () -> Unit, onPick: (InstalledApp) -> Unit) {
    var query by remember { mutableStateOf("") }
    val filtered = remember(query, apps) { apps.filter { it.label.contains(query, ignoreCase = true) } }
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true), containerColor = Fg.Card) {
        Column(Modifier.fillMaxHeight(0.9f).padding(horizontal = 20.dp)) {
            Text(title, style = MaterialTheme.typography.headlineSmall)
            Spacer(Modifier.height(14.dp))
            OutlinedTextField(
                query, { query = it },
                placeholder = { Text("Search apps") },
                leadingIcon = { Icon(Icons.Rounded.Search, null) },
                singleLine = true,
                shape = MaterialTheme.shapes.medium,
                modifier = Modifier.fillMaxWidth(),
                colors = OutlinedTextFieldDefaults.colors(focusedBorderColor = Fg.Accent, cursorColor = Fg.Accent),
            )
            Spacer(Modifier.height(8.dp))
            if (apps.isEmpty()) Text("Loading apps…", style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(16.dp))
            LazyColumn(contentPadding = PaddingValues(bottom = 32.dp)) {
                items(filtered, key = { it.packageName }) { app ->
                    Row(
                        Modifier.fillMaxWidth().clickable { onPick(app) }.padding(vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        AppIcon(app.packageName, 44.dp)
                        Spacer(Modifier.width(16.dp))
                        Text(app.label, style = MaterialTheme.typography.bodyLarge)
                    }
                }
            }
        }
    }
}
