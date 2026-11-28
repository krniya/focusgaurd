package com.focusguard.app

import com.focusguard.app.data.ScheduleMath
import com.focusguard.app.data.db.ScheduleEntity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDateTime

class ScheduleMathTest {
    // 2026-11-23 is a Monday.
    private fun at(day: Int, h: Int, m: Int = 0) = LocalDateTime.of(2026, 11, 23 + day, h, m)
    private fun s(start: Int, end: Int, days: Int = ScheduleMath.ALL_DAYS, enabled: Boolean = true) =
        ScheduleEntity(name = "t", daysMask = days, startMinute = start, endMinute = end, enabled = enabled)

    @Test fun sameDayWindow() {
        val study = s(18 * 60, 20 * 60)
        assertTrue(ScheduleMath.isActive(study, at(0, 18)))
        assertTrue(ScheduleMath.isActive(study, at(0, 19, 59)))
        assertFalse(ScheduleMath.isActive(study, at(0, 20)))   // end is exclusive
        assertFalse(ScheduleMath.isActive(study, at(0, 17, 59)))
    }

    @Test fun overnightWindowUsesStartDay() {
        // Mon only, 22:00 -> 07:00: active Mon 23:00 and Tue 06:00, not Mon 06:00.
        val bed = s(22 * 60, 7 * 60, days = 0b0000001)
        assertTrue(ScheduleMath.isActive(bed, at(0, 23)))
        assertTrue(ScheduleMath.isActive(bed, at(1, 6)))
        assertFalse(ScheduleMath.isActive(bed, at(0, 6)))
        assertFalse(ScheduleMath.isActive(bed, at(1, 23)))
    }

    @Test fun weekdaysOnly() {
        val work = s(9 * 60, 17 * 60, days = ScheduleMath.WEEKDAYS)
        assertTrue(ScheduleMath.isActive(work, at(4, 10)))  // Fri
        assertFalse(ScheduleMath.isActive(work, at(5, 10))) // Sat
    }

    @Test fun disabledOrEmptyNeverActive() {
        assertFalse(ScheduleMath.isActive(s(0, 23 * 60, enabled = false), at(0, 12)))
        assertFalse(ScheduleMath.isActive(s(600, 600), at(0, 10)))
        assertNull(ScheduleMath.minutesUntilStart(s(600, 700, days = 0), at(0, 9)))
    }

    @Test fun minutesUntilStart() {
        val study = s(18 * 60, 20 * 60, days = ScheduleMath.WEEKDAYS)
        assertEquals(300L, ScheduleMath.minutesUntilStart(study, at(0, 13)))
        // Friday 21:00 -> next is Monday 18:00 = 3 days - 3h
        assertEquals(3 * 1440L - 180, ScheduleMath.minutesUntilStart(study, at(4, 21)))
    }

    @Test fun daysLabel() {
        assertEquals("Mon - Fri", ScheduleMath.daysLabel(ScheduleMath.WEEKDAYS))
        assertEquals("Every day", ScheduleMath.daysLabel(ScheduleMath.ALL_DAYS))
        assertEquals("Mon, Wed", ScheduleMath.daysLabel(0b0000101))
    }
}
