package com.focusguard.app.data

import com.focusguard.app.data.db.ScheduleEntity
import java.time.LocalDateTime

/** Days are Mon=bit0 ... Sun=bit6. Windows may cross midnight (start > end), e.g. 22:00-07:00. */
object ScheduleMath {
    const val ALL_DAYS = 0b1111111
    const val WEEKDAYS = 0b0011111
    const val WEEKEND = 0b1100000

    fun isDayOn(mask: Int, dayIndex: Int) = mask and (1 shl dayIndex) != 0

    fun isActive(s: ScheduleEntity, now: LocalDateTime = LocalDateTime.now()): Boolean {
        if (!s.enabled || s.startMinute == s.endMinute) return false
        val minute = now.hour * 60 + now.minute
        val day = now.dayOfWeek.value - 1
        return if (s.startMinute < s.endMinute) {
            isDayOn(s.daysMask, day) && minute >= s.startMinute && minute < s.endMinute
        } else {
            (isDayOn(s.daysMask, day) && minute >= s.startMinute) ||
                (isDayOn(s.daysMask, (day + 6) % 7) && minute < s.endMinute)
        }
    }

    /** Minutes until the next start, or null if the schedule never runs. */
    fun minutesUntilStart(s: ScheduleEntity, now: LocalDateTime = LocalDateTime.now()): Long? {
        if (!s.enabled || s.daysMask == 0) return null
        val nowMinute = now.hour * 60 + now.minute
        val today = now.dayOfWeek.value - 1
        for (offset in 0..7) {
            val day = (today + offset) % 7
            if (!isDayOn(s.daysMask, day)) continue
            val delta = offset * 1440L + s.startMinute - nowMinute
            if (delta > 0) return delta
        }
        return null
    }

    fun daysLabel(mask: Int): String = when (mask) {
        ALL_DAYS -> "Every day"
        WEEKDAYS -> "Mon - Fri"
        WEEKEND -> "Sat - Sun"
        0 -> "Never"
        else -> listOf("Mon", "Tue", "Wed", "Thu", "Fri", "Sat", "Sun").filterIndexed { i, _ -> isDayOn(mask, i) }.joinToString(", ")
    }
}
