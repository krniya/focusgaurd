package com.focusguard.app.debug

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import com.focusguard.app.work.HealthWorker

/**
 * DEBUG BUILDS ONLY (src/debug): runs the background health check once, right now.
 *   adb shell am broadcast -a com.focusguard.app.DEBUG_HEALTH_CHECK -n com.focusguard.app/.debug.DebugHealthReceiver
 * WorkManager refuses forced runs of periodic work before its slot, so this is how the check is tested on a device.
 */
class DebugHealthReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        WorkManager.getInstance(context).enqueue(OneTimeWorkRequestBuilder<HealthWorker>().build())
    }
}
