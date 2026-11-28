package com.focusguard.app

import com.focusguard.app.pause.PauseGrants
import com.focusguard.app.pause.appStreak
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

class PauseTest {
    private val today = LocalDate.of(2026, 11, 24)
    private val hour = 3_600_000L

    @Test fun streakCountsDaysWithinLimitEndingYesterday() {
        val usage = mapOf(
            today to 5 * hour,              // today doesn't count (not finished)
            today.minusDays(1) to 50 * 60_000L,
            today.minusDays(2) to 0L,       // had data, app unused -> within
            today.minusDays(3) to 2 * hour, // over 1h -> stops
            today.minusDays(4) to 0L,
        )
        assertEquals(2, appStreak(usage, hour, today))
    }

    @Test fun missingDayBreaksStreak() {
        val usage = mapOf(today.minusDays(1) to 10L, today.minusDays(3) to 10L)
        assertEquals(1, appStreak(usage, hour, today))
        assertEquals(0, appStreak(emptyMap(), hour, today))
    }

    @Test fun grantsExpireAndReportMinutes() {
        val now = 1_000_000L
        var got: Triple<String, Long, Int>? = null
        PauseGrants.onGrant = { p, u, m -> got = Triple(p, u, m) }
        PauseGrants.grant("ig", 5, now)
        assertEquals(Triple("ig", now + 5 * 60_000L, 5), got)
        assertNotNull(PauseGrants.activeUntil("ig", now + 4 * 60_000L))
        assertNull(PauseGrants.activeUntil("ig", now + 5 * 60_000L + 1))
        assertEquals(5, PauseGrants.minutes("ig"))
        PauseGrants.onGrant = null
    }

    @Test fun turnOffIsForToday() {
        PauseGrants.turnOffToday("yt")
        assertTrue(PauseGrants.isOffToday("yt"))
    }
}
