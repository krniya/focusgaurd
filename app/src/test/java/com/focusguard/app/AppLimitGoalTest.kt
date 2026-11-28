package com.focusguard.app

import com.focusguard.app.data.db.StatEntity
import com.focusguard.app.data.goals.ActiveGoal
import com.focusguard.app.data.goals.GoalEngine
import com.focusguard.app.data.goals.GoalType
import com.focusguard.app.data.goals.LimitSpec
import com.focusguard.app.data.stats.StatKeys
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.LocalDate

class AppLimitGoalTest {
    private val today = LocalDate.of(2026, 11, 24)
    private val min = 60_000L
    private val goals = listOf(ActiveGoal(GoalType.APP_LIMITS, 0))
    private fun use(day: LocalDate, pkg: String, minutes: Long) = StatEntity(day.toString(), StatKeys.USAGE + pkg, minutes * min)

    @Test fun underEveryLimitKeepsStreakAndOverBreaksIt() {
        val limits = listOf(LimitSpec("ig", 60, today.minusDays(10)), LimitSpec("yt", 30, today.minusDays(10)))
        val counters = listOf(
            use(today.minusDays(1), "ig", 50), use(today.minusDays(1), "yt", 30), // both under (30 == limit is fine)
            use(today.minusDays(2), "ig", 10), use(today.minusDays(2), "yt", 5),
            use(today.minusDays(3), "ig", 61),                                    // over -> breaks
            use(today, "ig", 70),
        )
        val s = GoalEngine.snapshot(goals, counters, emptyList(), emptySet(), today, today.minusDays(10), 0L, limits = limits)
        assertEquals(2, s.streak)
        assertEquals(1L, s.today.single().actual) // ig is over today
        assertEquals(false, s.today.single().met)
    }

    @Test fun daysBeforeALimitWasAddedAreNotJudged() {
        val limits = listOf(LimitSpec("ig", 60, today.minusDays(1)))
        val counters = listOf(use(today.minusDays(1), "ig", 20), use(today.minusDays(2), "ig", 300))
        val s = GoalEngine.snapshot(goals, counters, emptyList(), emptySet(), today, today.minusDays(5), 0L, limits = limits)
        // day -2 had no limit yet -> not measured (doesn't count, doesn't break)
        assertNull(s.byDay[today.minusDays(2)]!!.single().met)
        assertEquals(1, s.streak)
    }
}
