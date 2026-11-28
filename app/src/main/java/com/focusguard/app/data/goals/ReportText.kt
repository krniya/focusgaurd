package com.focusguard.app.data.goals

import com.focusguard.app.ui.formatDuration
import kotlin.math.abs
import kotlin.math.roundToInt

/** Human text for the weekly report (shared by the notification and the in-app card). */
object ReportText {
    fun title(r: WeeklyReport): String =
        r.screenMs?.let { "This week: ${formatDuration(it)} of screen time" } ?: "Your week in FocusGuard"

    fun lines(r: WeeklyReport): List<String> = buildList {
        if (r.screenMs != null && r.prevScreenMs != null && r.prevScreenMs > 0) {
            val pct = ((r.screenMs - r.prevScreenMs) * 100.0 / r.prevScreenMs).roundToInt()
            add(if (pct <= 0) "${abs(pct)}% less than last week" else "$pct% more than last week")
        }
        if (r.daysMeasured > 0) add("Goals met on ${r.daysMet} of ${r.daysMeasured} days")
        if (r.streak > 0) add("${r.streak}-day streak")
        if (r.topApp != null && r.topAppMs > 0) add("Most used: ${r.topApp} (${formatDuration(r.topAppMs)})")
        add("${r.blocks} distraction${if (r.blocks == 1) "" else "s"} blocked")
    }

    fun body(r: WeeklyReport): String = lines(r).joinToString(" · ")
}
