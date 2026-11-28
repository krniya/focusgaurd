package com.focusguard.app.ui

import java.time.Instant
import java.time.LocalTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

private val clock = DateTimeFormatter.ofPattern("hh:mm a", Locale.getDefault())

/** 1h 5m / 12m / 0m */
fun formatDuration(ms: Long): String {
    val totalMin = (ms / 60_000).coerceAtLeast(0)
    val h = totalMin / 60
    val m = totalMin % 60
    return when {
        h > 0 && m > 0 -> "${h}h ${m}m"
        h > 0 -> "${h}h"
        else -> "${m}m"
    }
}

fun formatMinutes(min: Int): String = formatDuration(min * 60_000L)

/** 24:59 or 1:02:03 */
fun formatCountdown(ms: Long): String {
    val s = (ms / 1000).coerceAtLeast(0)
    val h = s / 3600
    val m = (s % 3600) / 60
    val sec = s % 60
    return if (h > 0) "%d:%02d:%02d".format(h, m, sec) else "%02d:%02d".format(m, sec)
}

fun formatMinuteOfDay(minute: Int): String = LocalTime.of(minute / 60 % 24, minute % 60).format(clock)

fun formatTime(epochMs: Long): String = Instant.ofEpochMilli(epochMs).atZone(ZoneId.systemDefault()).toLocalTime().format(clock)

/** "Starts in 5h" / "Starts in 20m" */
fun formatStartsIn(minutes: Long): String = when {
    minutes >= 1440 -> "Starts in ${minutes / 1440}d"
    minutes >= 60 -> "Starts in ${minutes / 60}h"
    else -> "Starts in ${minutes}m"
}
