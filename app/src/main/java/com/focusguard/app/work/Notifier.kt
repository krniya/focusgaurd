package com.focusguard.app.work

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationCompat
import com.focusguard.app.R

/** Local notifications (no push, no network). */
object Notifier {
    const val CH_ALERTS = "alerts"
    const val CH_REPORTS = "reports"
    const val CH_REMINDERS = "usage_reminders"

    const val ID_SERVICE_OFF = 2001
    const val ID_SERVICE_KILLED = 2002
    const val ID_WEEKLY = 2100
    fun idForUpdate(pkg: String) = 3000 + (pkg.hashCode() and 0xFFF)
    fun idForReminder(pkg: String) = 8000 + (pkg.hashCode() and 0xFFF)

    fun ensureChannels(ctx: Context) {
        val nm = ctx.getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(CH_ALERTS, "Blocking alerts", NotificationManager.IMPORTANCE_DEFAULT))
        nm.createNotificationChannel(NotificationChannel(CH_REPORTS, "Weekly report", NotificationManager.IMPORTANCE_LOW))
        nm.createNotificationChannel(NotificationChannel(CH_REMINDERS, "Usage reminders (every 5 min)", NotificationManager.IMPORTANCE_DEFAULT))
    }

    /** NotificationManager silently drops this if notifications aren't allowed, which is fine. */
    fun show(ctx: Context, id: Int, channel: String, title: String, text: String, tap: Intent) {
        ensureChannels(ctx)
        val pi = PendingIntent.getActivity(ctx, id, tap.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val n = NotificationCompat.Builder(ctx, channel)
            .setSmallIcon(R.drawable.ic_launcher_foreground)
            .setContentTitle(title)
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setContentIntent(pi)
            .setAutoCancel(true)
            .build()
        ctx.getSystemService(NotificationManager::class.java).notify(id, n)
    }

    fun cancel(ctx: Context, id: Int) = ctx.getSystemService(NotificationManager::class.java).cancel(id)
}
