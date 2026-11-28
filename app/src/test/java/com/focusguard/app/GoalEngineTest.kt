package com.focusguard.app

import com.focusguard.app.data.db.BlockEventEntity
import com.focusguard.app.data.db.FocusSessionEntity
import com.focusguard.app.data.db.StatEntity
import com.focusguard.app.data.goals.ActiveGoal
import com.focusguard.app.data.goals.DayData
import com.focusguard.app.data.goals.GoalEngine
import com.focusguard.app.data.goals.GoalType
import com.focusguard.app.data.goals.ReportText
import com.focusguard.app.data.stats.StatKeys
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneOffset

class GoalEngineTest {
    private val utc = ZoneOffset.UTC
    private val today = LocalDate.of(2026, 11, 26) // Thursday
    private fun ms(day: LocalDate, h: Int = 12) = day.atTime(h, 0).toInstant(utc).toEpochMilli()
    private fun usage(day: LocalDate, pkg: String, min: Long) = StatEntity(day.toString(), StatKeys.USAGE + pkg, min * 60_000)

    private val screenUnder2h = listOf(ActiveGoal(GoalType.SCREEN_TIME, 120))

    @Test fun atMostAndAtLeast() {
        val goals = listOf(ActiveGoal(GoalType.SCREEN_TIME, 120), ActiveGoal(GoalType.FOCUS_TIME, 60))
        val r = GoalEngine.results(goals, DayData(screenMin = 150, distractingMin = null, shortViews = 0, opens = null, focusMin = 60))
        assertEquals(false, r[0].met) // 150 > 120
        assertEquals(true, r[1].met)  // 60 >= 60
        assertEquals(0.5f, GoalEngine.score(r))
    }

    @Test fun missingUsageIsUnknownNotFailed() {
        val r = GoalEngine.results(screenUnder2h, DayData(null, null, 0, null, 0))
        assertNull(r[0].met)
        assertNull(GoalEngine.allMet(r))
    }

    @Test fun streakCountsFinishedDaysOnly() {
        val first = today.minusDays(5)
        val counters = listOf(
            usage(today.minusDays(5), "a", 300), // fail
            usage(today.minusDays(4), "a", 60),  // ok
            usage(today.minusDays(3), "a", 90),  // ok
            usage(today.minusDays(2), "a", 30),  // ok
            usage(today.minusDays(1), "a", 100), // ok
            usage(today, "a", 500),              // today over, but today doesn't break the streak
        )
        val snap = GoalEngine.snapshot(screenUnder2h, counters, emptyList(), emptySet(), today, first, ms(today), utc)
        assertEquals(4, snap.streak)
        assertEquals(4, snap.bestStreak)
        assertEquals(false, snap.today.single().met)
    }

    @Test fun gapWithoutDataBreaksStreak() {
        val counters = listOf(usage(today.minusDays(3), "a", 10), usage(today.minusDays(1), "a", 10))
        val snap = GoalEngine.snapshot(screenUnder2h, counters, emptyList(), emptySet(), today, today.minusDays(3), ms(today), utc)
        assertEquals(1, snap.streak)
    }

    @Test fun distractingTimeUsesFocusModeApps() {
        val day = GoalEngine.dayData(
            listOf(usage(today, "ig", 40), usage(today, "maps", 90)),
            listOf(FocusSessionEntity(1, ms(today, 9), ms(today, 9) + 25 * 60_000, true)),
            setOf("ig"), ms(today),
        )
        assertEquals(130L, day.screenMin)
        assertEquals(40L, day.distractingMin)
        assertEquals(25L, day.focusMin)
    }

    @Test fun weeklyReport() {
        val monday = today.minusDays(3)
        val counters = listOf(
            usage(monday, "yt", 60), usage(today, "yt", 60), usage(today, "ig", 30),
            usage(monday.minusDays(7), "yt", 300), // last week, same weekday range (Mon-Thu): counted
            usage(today.minusDays(4), "yt", 999),  // last Sunday: outside Mon-Thu, NOT compared
        )
        val snap = GoalEngine.snapshot(screenUnder2h, counters, emptyList(), emptySet(), today, monday.minusDays(7), ms(today), utc)
        val blocks = listOf(BlockEventEntity(0, ms(today), "ig", "REELS"), BlockEventEntity(0, ms(monday.minusDays(1)), "ig", "REELS"))
        val r = GoalEngine.weekly(snap, counters, blocks, today, { if (it == "yt") "YouTube" else it }, utc)
        assertEquals(150 * 60_000L, r.screenMs)
        assertEquals(300 * 60_000L, r.prevScreenMs)
        assertEquals("YouTube", r.topApp)
        assertEquals(1, r.blocks) // Sunday's block belongs to last week
        assertEquals(1, r.daysMeasured) // Mon only: Tue/Wed have no data, today isn't finished
        val text = ReportText.body(r)
        assertTrue(text, text.contains("50% less than last week"))
        assertTrue(text, text.contains("Most used: YouTube (2h)"))
    }
}
