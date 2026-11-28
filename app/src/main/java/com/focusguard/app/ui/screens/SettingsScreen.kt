package com.focusguard.app.ui.screens

import com.focusguard.app.ui.components.LocalBottomBarSpace
import android.Manifest
import android.net.Uri
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.CloudOff
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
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
import com.focusguard.app.backup.BackupManager
import com.focusguard.app.backup.RestoreResult
import com.focusguard.app.data.repo.FocusRepository
import com.focusguard.app.data.settings.AppSettings
import com.focusguard.app.data.settings.SettingsRepository
import com.focusguard.app.data.usage.UsageTracker
import com.focusguard.app.ui.components.FgCard
import com.focusguard.app.ui.components.ListRow
import com.focusguard.app.ui.components.GlowBackground
import com.focusguard.app.ui.components.PageHeader
import com.focusguard.app.ui.components.SectionHeader
import com.focusguard.app.ui.formatMinutes
import com.focusguard.app.ui.theme.Fg
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import javax.inject.Inject

@HiltViewModel
class SettingsViewModel @Inject constructor(
    private val settingsRepo: SettingsRepository,
    private val backupManager: BackupManager,
    val usage: UsageTracker,
    repo: FocusRepository,
) : ViewModel() {
    val settings = settingsRepo.settings.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), AppSettings())
    val strictLocked = repo.strictLocked.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), false)
    private val _status = MutableStateFlow("")
    val status: StateFlow<String> = _status

    fun setStrict(on: Boolean) = viewModelScope.launch { settingsRepo.setStrictMode(on) }
    fun setGoal(min: Int) = viewModelScope.launch { settingsRepo.setFocusGoal(min) }

    fun backup(uri: Uri) = viewModelScope.launch {
        _status.value = backupManager.backup(uri).fold({ "Backup saved." }, { "Backup failed: ${it.message}" })
    }

    fun restore(uri: Uri) = viewModelScope.launch {
        _status.value = when (val r = backupManager.restore(uri)) {
            is RestoreResult.Success -> "Restored ${r.schedules} schedules, ${r.limits} limits, ${r.apps} focus apps."
            is RestoreResult.Failure -> r.reason
        }
    }
}

@Composable
fun SettingsScreen(vm: SettingsViewModel) {
    val ctx = LocalContext.current
    val settings by vm.settings.collectAsStateWithLifecycle()
    val strictLocked by vm.strictLocked.collectAsStateWithLifecycle()
    val status by vm.status.collectAsStateWithLifecycle()

    var tick by remember { mutableIntStateOf(0) }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { tick++ }
    val accessibility = remember(tick) { Permissions.accessibilityEnabled(ctx) }
    val overlay = remember(tick) { Permissions.canDrawOverlays(ctx) }
    val usageAccess = remember(tick) { vm.usage.hasPermission() }
    val notifications = remember(tick) { Permissions.notificationsAllowed(ctx) }
    val battery = remember(tick) { Permissions.batteryUnrestricted(ctx) }

    val notifLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { tick++ }
    val createLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { it?.let(vm::backup) }
    val openLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { it?.let(vm::restore) }

    GlowBackground {
        Column(Modifier.fillMaxSize().statusBarsPadding().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp)) {
            PageHeader("Settings")

            SectionHeader("Permissions")
            FgCard {
                PermissionRow("Usage access", "Required. Sees which app is open, measures screen time.", usageAccess) { Permissions.openUsageAccess(ctx) }
                Spacer(Modifier.height(18.dp))
                PermissionRow("Display over other apps", "Required. Shows the block and pause screens over other apps.", overlay) { Permissions.openOverlaySettings(ctx) }
                Spacer(Modifier.height(18.dp))
                PermissionRow(
                    "Accessibility service (optional)",
                    "Only for blocking Reels & Shorts and the Reels counter. Some banking apps won't open while it's on.",
                    accessibility,
                ) { Permissions.openAccessibility(ctx) }
                Spacer(Modifier.height(18.dp))
                PermissionRow("Notifications", "Focus timer, \"blocking is off\" alerts and the weekly report.", notifications) {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) notifLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                    else Permissions.openAppNotificationSettings(ctx)
                }
                Spacer(Modifier.height(18.dp))
                PermissionRow("Unrestricted battery", "Stops the phone from killing blocking in the background.", battery) { Permissions.openBatterySettings(ctx) }
            }
            Permissions.oemKeepAliveHint()?.let { hint ->
                Spacer(Modifier.height(14.dp))
                FgCard(onClick = { Permissions.openAppInfo(ctx) }) {
                    Text("Keep it running on ${Build.MANUFACTURER.replaceFirstChar { it.uppercase() }}", style = MaterialTheme.typography.titleMedium)
                    Text(hint, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(top = 4.dp))
                    Text("Open App info", color = Fg.Accent, modifier = Modifier.padding(top = 10.dp))
                }
            }

            SectionHeader("Focus")
            FgCard {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("Strict mode", style = MaterialTheme.typography.titleMedium)
                        Text(
                            "Sessions can't be ended early, and FocusGuard can't be turned off or uninstalled until they finish.",
                            style = MaterialTheme.typography.bodyMedium,
                        )
                    }
                    Switch(
                        settings.strictMode, vm::setStrict,
                        enabled = !strictLocked, // can't switch strict off during a strict session
                        colors = SwitchDefaults.colors(checkedTrackColor = Fg.Accent, checkedThumbColor = Fg.OnAccent),
                    )
                }
                Spacer(Modifier.height(20.dp))
                Text("Daily focus goal", style = MaterialTheme.typography.titleMedium)
                Spacer(Modifier.height(10.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(60, 120, 180, 240).forEach { m ->
                        val sel = settings.focusGoalMinutes == m
                        Text(
                            formatMinutes(m),
                            color = if (sel) Fg.OnAccent else Fg.Text,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.clip(CircleShape).background(if (sel) Fg.Accent else Fg.CardHigh)
                                .clickable { vm.setGoal(m) }.padding(horizontal = 18.dp, vertical = 10.dp),
                        )
                    }
                }
            }

            SectionHeader("Home screen")
            FgCard(onClick = { com.focusguard.app.widget.WidgetUpdater.requestPin(ctx) }) {
                ListRow(
                    "Add widget to home screen",
                    "Screen time, streak, Reels, the app limit closest to running out, and focus.",
                )
            }

            SectionHeader("Your data")
            FgCard {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Rounded.CloudOff, null, tint = Fg.Accent, modifier = Modifier.size(28.dp))
                    Spacer(Modifier.width(14.dp))
                    Text(
                        "FocusGuard works fully offline. Nothing leaves your phone unless you save a backup file.",
                        style = MaterialTheme.typography.bodyMedium,
                    )
                }
                Spacer(Modifier.height(18.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    ActionChip("Create backup", Modifier.weight(1f)) {
                        val stamp = SimpleDateFormat("yyyyMMdd-HHmm", Locale.US).format(Date())
                        createLauncher.launch("focusguard-backup-$stamp.json")
                    }
                    ActionChip(if (strictLocked) "Restore (locked)" else "Restore", Modifier.weight(1f)) {
                        if (!strictLocked) openLauncher.launch(arrayOf("application/json", "application/octet-stream", "*/*"))
                    }
                }
                if (status.isNotEmpty()) Text(status, color = Fg.Accent, fontSize = 14.sp, modifier = Modifier.padding(top = 14.dp))
            }

            Text(
                "FocusGuard 0.2 · All blocking happens on this device.",
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.fillMaxWidth().padding(vertical = 28.dp),
            )
            Spacer(Modifier.height(LocalBottomBarSpace.current))
        }
    }
}

@Composable
private fun PermissionRow(title: String, subtitle: String, granted: Boolean, onGrant: () -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.titleMedium)
            Text(subtitle, style = MaterialTheme.typography.bodyMedium)
        }
        Spacer(Modifier.width(12.dp))
        if (granted) {
            Icon(Icons.Rounded.CheckCircle, "Granted", tint = Fg.Accent, modifier = Modifier.size(28.dp))
        } else {
            Text(
                "Allow",
                color = Fg.OnCream,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.clip(CircleShape).background(Fg.Cream).clickable(onClick = onGrant).padding(horizontal = 18.dp, vertical = 9.dp),
            )
        }
    }
}

@Composable
private fun ActionChip(text: String, modifier: Modifier, onClick: () -> Unit) {
    Box(
        modifier.clip(MaterialTheme.shapes.medium).background(Fg.CardHigh).clickable(onClick = onClick).padding(vertical = 16.dp),
        contentAlignment = Alignment.Center,
    ) { Text(text, color = Fg.Text, fontWeight = FontWeight.SemiBold) }
}
