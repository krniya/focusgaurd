package com.focusguard.app.data.health

import android.content.Context
import android.content.pm.PackageManager
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton

data class AppVersion(val code: Long, val name: String)

/**
 * Small device-local health state (SharedPreferences, not backed up):
 *  - heartbeat of the blocking service (to notice when the system killed it),
 *  - the app version each Reels/Shorts rule was last seen working on,
 *  - throttling for alert / report notifications.
 */
@Singleton
class HealthStore @Inject constructor(
    @ApplicationContext private val context: Context,
) {
    private val prefs = context.getSharedPreferences("health", Context.MODE_PRIVATE)
    private val versionCache = HashMap<String, Pair<Long, AppVersion?>>() // pkg -> (checkedAt, version)

    fun heartbeat(now: Long = System.currentTimeMillis()) = prefs.edit().putLong(KEY_HEARTBEAT, now).apply()
    fun lastHeartbeat(): Long = prefs.getLong(KEY_HEARTBEAT, 0L)

    /** The optional accessibility service (Reels/Shorts) is switched on. */
    fun accessibilityOn(): Boolean = com.focusguard.app.Permissions.accessibilityEnabled(context)

    fun installedVersion(pkg: String): AppVersion? = try {
        val info = context.packageManager.getPackageInfo(pkg, 0)
        @Suppress("DEPRECATION")
        val code = if (android.os.Build.VERSION.SDK_INT >= 28) info.longVersionCode else info.versionCode.toLong()
        AppVersion(code, info.versionName ?: code.toString())
    } catch (e: PackageManager.NameNotFoundException) {
        null
    }

    /** Called by the service whenever a rule matched: remembers the version detection works on (cheap, cached). */
    fun markVerified(featureId: String, pkg: String, now: Long = System.currentTimeMillis()) {
        val cached = versionCache[pkg]
        val version = if (cached != null && now - cached.first < 10 * 60_000) cached.second else installedVersion(pkg).also { versionCache[pkg] = now to it }
        version ?: return
        if (prefs.getLong("verified_$featureId", -1) != version.code) {
            prefs.edit().putLong("verified_$featureId", version.code).putString("verified_name_$featureId", version.name).apply()
        }
    }

    fun verifiedVersion(featureId: String): AppVersion? {
        val code = prefs.getLong("verified_$featureId", -1)
        return if (code < 0) null else AppVersion(code, prefs.getString("verified_name_$featureId", null) ?: code.toString())
    }

    fun updateNotified(pkg: String): Long = prefs.getLong("update_notified_$pkg", -1)
    fun setUpdateNotified(pkg: String, code: Long) = prefs.edit().putLong("update_notified_$pkg", code).apply()

    /** True (and records the time) if an alert of this kind wasn't shown within [minGapMs]. */
    fun shouldAlert(kind: String, minGapMs: Long, now: Long = System.currentTimeMillis()): Boolean {
        if (now - prefs.getLong("alert_$kind", 0L) < minGapMs) return false
        prefs.edit().putLong("alert_$kind", now).apply()
        return true
    }

    fun clearAlert(kind: String) = prefs.edit().remove("alert_$kind").apply()

    fun lastReportWeek(): String? = prefs.getString(KEY_REPORT_WEEK, null)
    fun setLastReportWeek(week: String) = prefs.edit().putString(KEY_REPORT_WEEK, week).apply()

    private companion object {
        const val KEY_HEARTBEAT = "heartbeat"
        const val KEY_REPORT_WEEK = "report_week"
    }
}
