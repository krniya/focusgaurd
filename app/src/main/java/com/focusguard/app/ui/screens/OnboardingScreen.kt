package com.focusguard.app.ui.screens

import android.Manifest
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ArrowForward
import androidx.compose.material.icons.rounded.Block
import androidx.compose.material.icons.rounded.CalendarMonth
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.CloudOff
import androidx.compose.material.icons.rounded.HourglassBottom
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material.icons.rounded.Timer
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import com.focusguard.app.Permissions
import com.focusguard.app.data.usage.UsageTracker
import com.focusguard.app.ui.components.CreamCta
import com.focusguard.app.ui.components.FgCard
import com.focusguard.app.ui.components.GlowBackground
import com.focusguard.app.ui.components.PermissionItem
import com.focusguard.app.ui.theme.Fg
import kotlinx.coroutines.launch

private const val PAGES = 3

/** First launch: what the app does -> permissions (live status) -> keep it running. */
@Composable
fun OnboardingScreen(usage: UsageTracker, onFinish: () -> Unit) {
    val pager = rememberPagerState { PAGES }
    val scope = rememberCoroutineScope()
    val ctx = LocalContext.current
    var tick by remember { mutableIntStateOf(0) }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { tick++ }
    val accessibility = remember(tick) { Permissions.accessibilityEnabled(ctx) }
    val required = remember(tick) { usage.hasPermission() && Permissions.canDrawOverlays(ctx) }

    GlowBackground {
        Column(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding()) {
            HorizontalPager(pager, modifier = Modifier.weight(1f), userScrollEnabled = true) { page ->
                Column(
                    Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 24.dp, vertical = 24.dp),
                ) {
                    when (page) {
                        0 -> WelcomePage()
                        1 -> PermissionsPage(usage, tick, accessibility)
                        else -> KeepAlivePage(tick)
                    }
                }
            }
            Row(Modifier.fillMaxWidth().padding(bottom = 16.dp), horizontalArrangement = Arrangement.Center) {
                repeat(PAGES) { i ->
                    val selected = pager.currentPage == i
                    val w by animateDpAsState(if (selected) 26.dp else 8.dp, label = "dot")
                    val c by animateColorAsState(if (selected) Fg.Accent else Fg.CardHigh, label = "dotc")
                    Box(Modifier.padding(horizontal = 4.dp).height(8.dp).width(w).clip(CircleShape).background(c))
                }
            }
            val last = pager.currentPage == PAGES - 1
            val label = when {
                last -> "Get started"
                pager.currentPage == 1 && !required -> "Skip for now"
                else -> "Continue"
            }
            CreamCta(
                label,
                onClick = { if (last) onFinish() else scope.launch { pager.animateScrollToPage(pager.currentPage + 1) } },
                modifier = Modifier.padding(horizontal = 20.dp, vertical = 12.dp),
                icon = if (last) Icons.Rounded.Check else Icons.Rounded.ArrowForward,
            )
        }
    }
}

@Composable
private fun ColumnScope.WelcomePage() {
    Spacer(Modifier.height(24.dp))
    Box(
        Modifier.size(96.dp).clip(CircleShape).background(Brush.linearGradient(listOf(Fg.Accent, Fg.AccentDark))).align(Alignment.CenterHorizontally),
        contentAlignment = Alignment.Center,
    ) { Icon(Icons.Rounded.Shield, null, tint = Fg.Cream, modifier = Modifier.size(52.dp)) }
    Spacer(Modifier.height(28.dp))
    Text("Take back your attention", style = MaterialTheme.typography.headlineSmall.copy(fontSize = 30.sp), textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth())
    Text(
        "FocusGuard blocks the endless scroll, not your whole phone.",
        style = MaterialTheme.typography.bodyLarge.copy(color = Fg.TextDim),
        textAlign = TextAlign.Center,
        modifier = Modifier.fillMaxWidth().padding(top = 10.dp, bottom = 28.dp),
    )
    Feature(Icons.Rounded.Block, "Reels & Shorts off", "Instagram and YouTube stay usable, only the short-video feed is blocked.")
    Feature(Icons.Rounded.HourglassBottom, "Focus sessions", "Distracting apps are locked until the timer ends. Strict mode if you need it.")
    Feature(Icons.Rounded.CalendarMonth, "Schedules", "Automatic focus time for study, work or bedtime.")
    Feature(Icons.Rounded.Timer, "Daily app limits", "Give an app a daily allowance; it locks when the time is up.")
    Feature(Icons.Rounded.CloudOff, "100% offline", "No account, no internet permission. Your data never leaves the phone.")
}

@Composable
private fun Feature(icon: ImageVector, title: String, body: String) {
    Row(Modifier.padding(vertical = 9.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(48.dp).clip(CircleShape).background(Fg.CardHigh), contentAlignment = Alignment.Center) {
            Icon(icon, null, tint = Fg.Accent)
        }
        Spacer(Modifier.width(16.dp))
        Column {
            Text(title, style = MaterialTheme.typography.titleMedium)
            Text(body, style = MaterialTheme.typography.bodyMedium)
        }
    }
}

@Composable
private fun PermissionsPage(usage: UsageTracker, tick: Int, accessibility: Boolean) {
    val ctx = LocalContext.current
    val usageAccess = remember(tick) { usage.hasPermission() }
    val overlay = remember(tick) { Permissions.canDrawOverlays(ctx) }
    val notifications = remember(tick) { Permissions.notificationsAllowed(ctx) }
    val notifLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {}

    Text("Permissions", style = MaterialTheme.typography.headlineSmall)
    Text(
        "Everything runs on your phone, nothing is sent anywhere. The first two are needed for app limits, focus mode and schedules; accessibility is only for blocking Reels & Shorts.",
        style = MaterialTheme.typography.bodyMedium,
        modifier = Modifier.padding(top = 8.dp, bottom = 20.dp),
    )
    FgCard {
        PermissionItem("Usage access", "Required. Sees which app is open, for limits, focus mode and screen time.", usageAccess) { Permissions.openUsageAccess(ctx) }
        Spacer(Modifier.height(18.dp))
        PermissionItem("Display over other apps", "Required. Shows the block and pause screens.", overlay) { Permissions.openOverlaySettings(ctx) }
        Spacer(Modifier.height(18.dp))
        PermissionItem("Accessibility service (optional)", "Only for blocking Reels & Shorts. Some banking apps won't open while it's on.", accessibility) { Permissions.openAccessibility(ctx) }
        Spacer(Modifier.height(18.dp))
        PermissionItem("Notifications", "Focus timer, alerts if blocking stops, weekly report.", notifications) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) notifLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            else Permissions.openAppNotificationSettings(ctx)
        }
    }
    if (!accessibility && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        Spacer(Modifier.height(14.dp))
        FgCard(onClick = { Permissions.openAppInfo(ctx) }) {
            Text("Switch greyed out?", style = MaterialTheme.typography.titleMedium)
            Text(
                "Android restricts apps installed outside the Play Store. Open App info → ⋮ (top right) → Allow restricted settings, then come back and turn on the service.",
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.padding(top = 4.dp),
            )
            Text("Open App info", color = Fg.Accent, modifier = Modifier.padding(top = 10.dp))
        }
    }
}

@Composable
private fun KeepAlivePage(tick: Int) {
    val ctx = LocalContext.current
    val battery = remember(tick) { Permissions.batteryUnrestricted(ctx) }
    Text("Keep it running", style = MaterialTheme.typography.headlineSmall)
    Text(
        "Some phones close background apps to save battery, which silently turns blocking off.",
        style = MaterialTheme.typography.bodyMedium,
        modifier = Modifier.padding(top = 8.dp, bottom = 20.dp),
    )
    FgCard {
        PermissionItem("Unrestricted battery", "Stops Android from pausing FocusGuard.", battery) { Permissions.openBatterySettings(ctx) }
    }
    Permissions.oemKeepAliveHint()?.let { hint ->
        Spacer(Modifier.height(14.dp))
        FgCard(onClick = { Permissions.openAppInfo(ctx) }) {
            Text("On your ${android.os.Build.MANUFACTURER.replaceFirstChar { it.uppercase() }}", style = MaterialTheme.typography.titleMedium)
            Text(hint, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(top = 4.dp))
            Text("Open App info", color = Fg.Accent, modifier = Modifier.padding(top = 10.dp))
        }
    }
}
