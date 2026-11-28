package com.focusguard.app

import android.content.Context
import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.OnBackPressedCallback
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.focusguard.app.data.repo.BlockReason
import com.focusguard.app.ui.components.AppIcon
import com.focusguard.app.ui.components.CreamCta
import com.focusguard.app.ui.components.GlowBackground
import com.focusguard.app.ui.formatTime
import com.focusguard.app.ui.theme.Fg
import com.focusguard.app.ui.theme.FocusGuardTheme

/** Full-screen "this app is blocked" page. Back and the button both go to the home screen. */
class BlockActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge(SystemBarStyle.dark(android.graphics.Color.TRANSPARENT), SystemBarStyle.dark(android.graphics.Color.TRANSPARENT))
        super.onCreate(savedInstanceState)
        val reason = runCatching { BlockReason.valueOf(intent.getStringExtra(EXTRA_REASON).orEmpty()) }.getOrDefault(BlockReason.FOCUS)
        val appLabel = intent.getStringExtra(EXTRA_APP_LABEL) ?: "This app"
        val pkg = intent.getStringExtra(EXTRA_PACKAGE)
        val until = intent.getLongExtra(EXTRA_UNTIL, 0L)
        val detail = intent.getStringExtra(EXTRA_DETAIL)

        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() = goHome()
        })

        setContent {
            BlockScreen(reason, appLabel, pkg, until, detail, onHome = ::goHome)
        }
    }

    private fun goHome() {
        startActivity(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        finish()
    }

    companion object {
        private const val EXTRA_REASON = "reason"
        private const val EXTRA_APP_LABEL = "app_label"
        private const val EXTRA_PACKAGE = "package"
        private const val EXTRA_UNTIL = "until"
        private const val EXTRA_DETAIL = "detail"

        fun intent(ctx: Context, reason: BlockReason, appLabel: String, pkg: String, until: Long, detail: String? = null): Intent =
            Intent(ctx, BlockActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
                .putExtra(EXTRA_REASON, reason.name)
                .putExtra(EXTRA_APP_LABEL, appLabel)
                .putExtra(EXTRA_PACKAGE, pkg)
                .putExtra(EXTRA_UNTIL, until)
                .putExtra(EXTRA_DETAIL, detail)
    }
}

/** The "this app is blocked" page: used by [BlockActivity] and by the Regain-style overlay. */
@Composable
internal fun BlockScreen(reason: BlockReason, appLabel: String, pkg: String?, until: Long, detail: String?, onHome: () -> Unit) {
    val (title, body) = when (reason) {
        BlockReason.FOCUS -> "You're in focus mode" to
            if (until > 0) "$appLabel is blocked until ${formatTime(until)}." else "$appLabel is blocked during your focus session."
        BlockReason.SCHEDULE -> "Scheduled focus time" to "$appLabel is blocked by one of your schedules."
        BlockReason.LIMIT -> "Time's up for today" to "You've used your daily time on $appLabel. It unlocks again at midnight."
        BlockReason.REELS -> "Short videos are blocked" to "Reels and Shorts are turned off."
        BlockReason.REELS_LIMIT -> "Reels limit reached" to
            "You've watched ${detail ?: "your"} Reels & Shorts for today. They unlock again at midnight; the rest of the app still works."
        BlockReason.STRICT -> "Strict mode is on" to
            (if (until > 0) "FocusGuard settings are locked until ${formatTime(until)}." else "FocusGuard settings are locked until your session ends.")
    }

    FocusGuardTheme {
        GlowBackground {
            Column(
                Modifier.fillMaxSize().padding(32.dp),
                verticalArrangement = Arrangement.Center,
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                if (pkg != null && reason != BlockReason.STRICT) AppIcon(pkg, 84.dp)
                Spacer(Modifier.height(28.dp))
                Text(title, style = MaterialTheme.typography.headlineSmall, textAlign = TextAlign.Center)
                Spacer(Modifier.height(12.dp))
                Text(body, color = Fg.TextDim, fontSize = 17.sp, textAlign = TextAlign.Center)
            }
            Box(Modifier.align(Alignment.BottomCenter).navigationBarsPadding().padding(24.dp)) {
                CreamCta("Back to home", onClick = onHome, icon = Icons.Rounded.Home)
            }
        }
    }
}
