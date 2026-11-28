package com.focusguard.app.pause

import java.time.LocalDate
import java.util.concurrent.ConcurrentHashMap

/**
 * Shared, in-process state for the mindful pause (pause sheet <-> blocking service):
 *  - time-boxed passes ("let me use Instagram for 5 minutes"),
 *  - "turned off for today" per app.
 * In memory on purpose: a restart simply asks again, which is the safe direction.
 */
object PauseGrants {
    private val grantedUntil = ConcurrentHashMap<String, Long>()
    private val grantedMinutes = ConcurrentHashMap<String, Int>()
    private val offOn = ConcurrentHashMap<String, LocalDate>()

    /** Service callback: (package, untilMillis, minutes) when the user picks a duration. */
    @Volatile var onGrant: ((String, Long, Int) -> Unit)? = null

    fun grant(pkg: String, minutes: Int, now: Long = System.currentTimeMillis()) {
        val until = now + minutes * 60_000L
        grantedUntil[pkg] = until
        grantedMinutes[pkg] = minutes
        onGrant?.invoke(pkg, until, minutes)
    }

    fun activeUntil(pkg: String, now: Long = System.currentTimeMillis()): Long? =
        grantedUntil[pkg]?.takeIf { it > now }

    fun minutes(pkg: String): Int = grantedMinutes[pkg] ?: 0

    fun turnOffToday(pkg: String) {
        offOn[pkg] = LocalDate.now()
    }

    fun isOffToday(pkg: String): Boolean = offOn[pkg] == LocalDate.now()
}

/**
 * Days in a row (ending yesterday) the app stayed within its limit. A day with no usage data at all breaks the
 * streak (we don't know); a day with data but no use of this app counts as within.
 */
fun appStreak(usageByDay: Map<LocalDate, Long?>, limitMs: Long, today: LocalDate = LocalDate.now()): Int {
    var streak = 0
    var d = today.minusDays(1)
    while (true) {
        if (!usageByDay.containsKey(d)) break
        val used = usageByDay[d] ?: 0L
        if (used > limitMs) break
        streak++
        d = d.minusDays(1)
    }
    return streak
}
