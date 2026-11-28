package com.focusguard.app

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import com.focusguard.app.ui.components.LocalBottomBarSpace
import com.focusguard.app.ui.components.bottomBarSpaceFor
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.rememberCoroutineScope
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.focusguard.app.data.settings.SettingsRepository
import com.focusguard.app.data.usage.UsageTracker
import com.focusguard.app.ui.screens.OnboardingScreen
import javax.inject.Inject
import kotlinx.coroutines.launch
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.BarChart
import androidx.compose.material.icons.rounded.Block
import androidx.compose.material.icons.rounded.CalendarMonth
import androidx.compose.material.icons.rounded.HourglassBottom
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material3.Scaffold
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toArgb
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import com.focusguard.app.ui.components.FloatingNavBar
import com.focusguard.app.ui.components.NavItem
import com.focusguard.app.ui.screens.BlocksScreen
import com.focusguard.app.ui.screens.FocusScreen
import com.focusguard.app.ui.screens.ScheduleScreen
import com.focusguard.app.ui.screens.SettingsScreen
import com.focusguard.app.ui.screens.StatsScreen
import com.focusguard.app.ui.theme.Fg
import com.focusguard.app.ui.theme.FocusGuardTheme
import dagger.hilt.android.AndroidEntryPoint

private val Focus = NavItem("focus", "Focus", Icons.Rounded.HourglassBottom)
private val Schedule = NavItem("schedule", "Schedule", Icons.Rounded.CalendarMonth)
private val Blocks = NavItem("blocks", "Blocks", Icons.Rounded.Block)
private val Stats = NavItem("stats", "Stats", Icons.Rounded.BarChart)
private val Settings = NavItem("settings", "Settings", Icons.Rounded.Settings)

@AndroidEntryPoint
class MainActivity : ComponentActivity() {
    @Inject lateinit var settingsRepo: SettingsRepository
    @Inject lateinit var usage: UsageTracker

    companion object {
        /** Route to open on launch, e.g. "stats" from the weekly report notification. */
        const val EXTRA_OPEN = "open"
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT), // content runs under the bar
        )
        super.onCreate(savedInstanceState)
        setContent {
            FocusGuardTheme {
                val onboarded by settingsRepo.onboardingDone.collectAsStateWithLifecycle(initialValue = null)
                val scope = rememberCoroutineScope()
                when (onboarded) {
                    null -> Box(Modifier.fillMaxSize().background(Fg.Bg)) // loading
                    false -> OnboardingScreen(usage) { scope.launch { settingsRepo.setOnboardingDone() } }
                    true -> MainShell(startRoute = intent?.getStringExtra(EXTRA_OPEN))
                }
            }
        }
    }
}

@Composable
private fun MainShell(startRoute: String?) {
    val nav = rememberNavController()
    val current by nav.currentBackStackEntryAsState()
    val go: (String) -> Unit = { route ->
        nav.navigate(route) {
            popUpTo(nav.graph.findStartDestination().id) { saveState = true }
            launchSingleTop = true
            restoreState = true
        }
    }
    LaunchedEffect(startRoute) {
        if (startRoute != null && startRoute != Focus.route) go(startRoute)
    }
    // Screens fill the whole window; the nav bar floats on top and screens leave LocalBottomBarSpace at the end.
    Box(Modifier.fillMaxSize().background(Fg.Bg)) {
        CompositionLocalProvider(LocalBottomBarSpace provides bottomBarSpaceFor()) {
        NavHost(
            nav,
            startDestination = Focus.route,
            modifier = Modifier.fillMaxSize(),
        ) {
            composable(Focus.route) { FocusScreen(hiltViewModel(), onOpenSchedule = { go(Schedule.route) }, onOpenBlocks = { go(Blocks.route) }) }
            composable(Schedule.route) { ScheduleScreen(hiltViewModel()) }
            composable(Blocks.route) { BlocksScreen(hiltViewModel()) }
            composable(Stats.route) { StatsScreen(hiltViewModel()) }
            composable(Settings.route) { SettingsScreen(hiltViewModel()) }
        }
        }
        FloatingNavBar(
            listOf(Focus, Schedule, Stats, Blocks, Settings), current?.destination?.route, go,
            Modifier.align(Alignment.BottomCenter),
        )
    }
}
