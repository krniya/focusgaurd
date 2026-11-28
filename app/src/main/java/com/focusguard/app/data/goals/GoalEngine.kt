package com.focusguard.app.data.goals

import com.focusguard.app.data.db.BlockEventEntity
import com.focusguard.app.data.db.FocusSessionEntity
import com.focusguard.app.data.db.StatEntity
import com.focusguard.app.data.stats.StatKeys
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

enum class GoalUnit { MINUTES, COUNT }

/**
 * The daily goals. [atMost] = "stay under" (met while actual <= target), otherwise "reach at least".
 * [needsUsage]: measured from Android usage data, unknown on days without it.
 */
enum class GoalType(
    val title: String,
    val atMost: Boolean,
    val unit: GoalUnit,
    val defaultTarget: Int,
    val defaultEnabled: Boolean,
    val range: IntRange,
    val step: Int,
) {
    SCREEN_TIME("Screen time", true, GoalUnit.MINUTES, 240, true, 30..720, 15),
    DISTRACTING_TIME("Time on focus-mode apps", true, GoalUnit.MINUTES, 60, true, 0..300, 5),
    SHORTS_WATCHED("Reels & Shorts watched", true, GoalUnit.COUNT, 0, true, 0..50, 1),
    APP_OPENS("App opens", true, GoalUnit.COUNT, 100, false, 20..300, 10),
    FOCUS_TIME("Focus time", false, GoalUnit.MINUTES, 120, true, 15..480, 15),
    /** Number of apps over their daily limit; met when 0. Not adjustable (range 0..0). */
    APP_LIMITS("Stay under app limits", true, GoalUnit.COUNT, 0, true, 0..0, 1),
}

/** A daily app limit as the goal engine sees it. Days before [since] (when it was added) aren't judged. */
data class LimitSpec(val packageName: String, val minutes: Int, val since: LocalDate)

data class ActiveGoal(val type: GoalType, val target: Int)

/** What happened on one day. Null = not measured that day (e.g. no Usage access yet). */
data class DayData(
    val screenMin: Long?,
    val distractingMin: Long?,
    val shortViews: Long,
    val opens: Long?,
    val focusMin: Long,
    /** Apps over their daily limit; null = no limits that day or no usage data. */
    val appsOverLimit: Int? = null,
)

data class GoalResult(val type: GoalType, val actual: Long, val target: Int, val met: Boolean?) {
    /** 0..1 of the target (for "stay under" goals, how much of the allowance is used). */
    val progress: Float
        get() = when {
            target <= 0 -> if (actual == 0L) 0f else 1f
            else -> (actual.toFloat() / target).coerceIn(0f, 1f)
        }
}

data class GoalsSnapshot(
    val today: List<GoalResult>,
    val byDay: Map<LocalDate, List<GoalResult>>,
    /** Consecutive finished days (ending yesterday) with every measured goal met. */
    val streak: Int,
    val bestStreak: Int,
    val firstDay: LocalDate,
)

data class WeeklyReport(
    val screenMs: Long?,
    val prevScreenMs: Long?,
    val daysMet: Int,
    val daysMeasured: Int,
    val streak: Int,
    val topApp: String?,
    val topAppMs: Long,
    val blocks: Int,
)

object GoalEngine {

    fun results(goals: List<ActiveGoal>, d: DayData): List<GoalResult> = goals.map { g ->
        val actual: Long? = when (g.type) {
            GoalType.SCREEN_TIME -> d.screenMin
            GoalType.DISTRACTING_TIME -> d.distractingMin
            GoalType.SHORTS_WATCHED -> d.shortViews
            GoalType.APP_OPENS -> d.opens
            GoalType.FOCUS_TIME -> d.focusMin
            GoalType.APP_LIMITS -> d.appsOverLimit?.toLong()
        }
        if (actual == null) {
            GoalResult(g.type, 0, g.target, null)
        } else {
            GoalResult(g.type, actual, g.target, if (g.type.atMost) actual <= g.target else actual >= g.target)
        }
    }

    /** True if every measured goal is met, null if nothing was measured. */
    fun allMet(r: List<GoalResult>?): Boolean? {
        val known = r.orEmpty().filter { it.met != null }
        return if (known.isEmpty()) null else known.all { it.met == true }
    }

    /** Share of measured goals met (0..1), null if nothing was measured. */
    fun score(r: List<GoalResult>?): Float? {
        val known = r.orEmpty().filter { it.met != null }
        return if (known.isEmpty()) null else known.count { it.met == true } / known.size.toFloat()
    }

    fun dayData(
        dayCounters: List<StatEntity>,
        daySessions: List<FocusSessionEntity>,
        distracting: Set<String>,
        now: Long,
        limits: List<LimitSpec> = emptyList(),
        day: LocalDate? = null,
    ): DayData {
        val usage = dayCounters.filter { it.statKey.startsWith(StatKeys.USAGE) }
        val opens = dayCounters.filter { it.statKey.startsWith(StatKeys.OPEN) }
        val screenMs = if (usage.isEmpty()) null else usage.sumOf { it.value }
        val distractingMs = when {
            screenMs == null || distracting.isEmpty() -> null
            else -> usage.filter { it.statKey.removePrefix(StatKeys.USAGE) in distracting }.sumOf { it.value }
        }
        val activeLimits = limits.filter { day == null || !day.isBefore(it.since) }
        val appsOver = if (usage.isEmpty() || activeLimits.isEmpty()) {
            null
        } else {
            val byApp = usage.groupBy { it.statKey.removePrefix(StatKeys.USAGE) }.mapValues { (_, v) -> v.sumOf { it.value } }
            activeLimits.count { (byApp[it.packageName] ?: 0L) > it.minutes * 60_000L }
        }
        return DayData(
            appsOverLimit = appsOver,
            screenMin = screenMs?.div(60_000),
            distractingMin = distractingMs?.div(60_000),
            shortViews = dayCounters.filter { it.statKey.startsWith(StatKeys.SHORT_VIEWS) }.sumOf { it.value },
            opens = if (opens.isEmpty() && usage.isEmpty()) null else opens.sumOf { it.value },
            focusMin = daySessions.sumOf { (minOf(it.endsAt, now) - it.startedAt).coerceAtLeast(0) } / 60_000,
        )
    }

    fun snapshot(
        goals: List<ActiveGoal>,
        counters: List<StatEntity>,
        sessions: List<FocusSessionEntity>,
        distracting: Set<String>,
        today: LocalDate,
        firstDay: LocalDate,
        now: Long,
        zone: ZoneId = ZoneId.systemDefault(),
        limits: List<LimitSpec> = emptyList(),
    ): GoalsSnapshot {
        val countersByDay = counters.groupBy { LocalDate.parse(it.day) }
        val sessionsByDay = sessions.groupBy { Instant.ofEpochMilli(it.startedAt).atZone(zone).toLocalDate() }
        val start = if (firstDay.isAfter(today)) today else firstDay
        val days = generateSequence(start) { it.plusDays(1) }.takeWhile { !it.isAfter(today) }.toList()
        val byDay = days.associateWith { d ->
            results(goals, dayData(countersByDay[d].orEmpty(), sessionsByDay[d].orEmpty(), distracting, now, limits, d))
        }
        // Current streak: yesterday backwards (today isn't finished yet).
        var streak = 0
        var d = today.minusDays(1)
        while (!d.isBefore(start) && allMet(byDay[d]) == true) {
            streak++
            d = d.minusDays(1)
        }
        var best = 0
        var run = 0
        for (day in days) {
            if (day == today) break
            if (allMet(byDay[day]) == true) {
                run++
                best = maxOf(best, run)
            } else {
                run = 0
            }
        }
        return GoalsSnapshot(byDay[today].orEmpty(), byDay, streak, maxOf(best, streak), start)
    }

    /**
     * Monday-to-today summary. Compared with the SAME weekdays of last week (Mon–Wed vs Mon–Wed), so a partial
     * week is never compared with a full one. Goal days count only finished days unless [includeToday]
     * (the Sunday-evening notification includes Sunday).
     */
    fun weekly(
        snapshot: GoalsSnapshot,
        counters: List<StatEntity>,
        blocks: List<BlockEventEntity>,
        today: LocalDate,
        labelOf: (String) -> String,
        zone: ZoneId = ZoneId.systemDefault(),
        includeToday: Boolean = false,
    ): WeeklyReport {
        val monday = today.with(DayOfWeek.MONDAY)
        val thisWeek = generateSequence(monday) { it.plusDays(1) }.takeWhile { !it.isAfter(today) }.toSet()
        val lastWeek = thisWeek.map { it.minusDays(7) }.toSet()
        val usage = counters.filter { it.statKey.startsWith(StatKeys.USAGE) }
        fun screen(days: Set<LocalDate>): Long? =
            usage.filter { LocalDate.parse(it.day) in days }.takeIf { it.isNotEmpty() }?.sumOf { it.value }
        val perApp = usage.filter { LocalDate.parse(it.day) in thisWeek }
            .groupBy { it.statKey.removePrefix(StatKeys.USAGE) }.mapValues { (_, v) -> v.sumOf { it.value } }
        val top = perApp.maxByOrNull { it.value }
        val results = thisWeek.filter { includeToday || it != today }.mapNotNull { snapshot.byDay[it] }
        return WeeklyReport(
            screenMs = screen(thisWeek),
            prevScreenMs = screen(lastWeek),
            daysMet = results.count { allMet(it) == true },
            daysMeasured = results.count { allMet(it) != null },
            streak = snapshot.streak,
            topApp = top?.key?.let(labelOf),
            topAppMs = top?.value ?: 0,
            blocks = blocks.count { Instant.ofEpochMilli(it.timestamp).atZone(zone).toLocalDate() in thisWeek },
        )
    }
}
