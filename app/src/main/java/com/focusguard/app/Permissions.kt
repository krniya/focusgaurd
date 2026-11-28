package com.focusguard.app

import android.Manifest
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import androidx.core.content.ContextCompat
import com.focusguard.app.service.BlockerAccessibilityService

/** Status checks + settings shortcuts for every permission the app relies on. */
object Permissions {
    fun accessibilityEnabled(ctx: Context): Boolean {
        val enabled = Settings.Secure.getString(ctx.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES)
            ?: return false
        val ours = ComponentName(ctx, BlockerAccessibilityService::class.java)
        return enabled.split(':').any { ComponentName.unflattenFromString(it) == ours }
    }

    fun notificationsAllowed(ctx: Context): Boolean =
        Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
            ContextCompat.checkSelfPermission(ctx, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED

    /** "Display over other apps": lets the background monitor show the block / pause screens (Regain-style). */
    fun canDrawOverlays(ctx: Context): Boolean = Settings.canDrawOverlays(ctx)

    fun openOverlaySettings(ctx: Context) {
        val direct = Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:${ctx.packageName}")).newTask()
        try {
            ctx.startActivity(direct)
        } catch (e: Exception) {
            ctx.startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION).newTask())
        }
    }

    fun batteryUnrestricted(ctx: Context): Boolean =
        ctx.getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(ctx.packageName)

    fun openAccessibility(ctx: Context) = ctx.startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS).newTask())

    fun openUsageAccess(ctx: Context) {
        val direct = Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS, Uri.parse("package:${ctx.packageName}")).newTask()
        try {
            ctx.startActivity(direct)
        } catch (e: Exception) {
            ctx.startActivity(Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS).newTask())
        }
    }

    fun openBatterySettings(ctx: Context) =
        ctx.startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS).newTask())

    fun openAppNotificationSettings(ctx: Context) = ctx.startActivity(
        Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, ctx.packageName).newTask(),
    )

    /** App info page: "Allow restricted settings" (⋮ menu), autostart, battery, etc. live here. */
    fun openAppInfo(ctx: Context) = ctx.startActivity(
        Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${ctx.packageName}")).newTask(),
    )

    /**
     * Phone makers that aggressively kill background apps, with where the user must allow FocusGuard to keep running.
     * Null for stock-like Android where the battery setting is enough.
     */
    fun oemKeepAliveHint(): String? = when (Build.MANUFACTURER.lowercase()) {
        "oneplus", "oppo", "realme" ->
            "1) Open Recents, long-press FocusGuard's card → Lock (swiping it away then won't stop it).\n" +
                "2) App info → Battery usage → Allow background activity, and turn on Auto launch."
        "xiaomi", "redmi", "poco" ->
            "App info → Autostart: on, and Battery saver → No restrictions."
        "vivo", "iqoo" -> "Settings → Battery → Background power consumption → allow FocusGuard."
        "huawei", "honor" -> "Settings → Battery → App launch → FocusGuard → Manage manually, all switches on."
        "samsung" -> "Settings → Battery → Background usage limits → Never sleeping apps → add FocusGuard."
        else -> null
    }

    private fun Intent.newTask() = addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
}
