package com.focusguard.app.data.stats

import com.focusguard.app.data.db.StatDao
import com.focusguard.app.data.db.StatEntity
import com.focusguard.app.data.usage.UsageTracker
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.withContext
import java.time.LocalDate
import java.time.ZoneId
import javax.inject.Inject
import javax.inject.Singleton

object StatKeys {
    const val USAGE = "usage:"        // ms in foreground
    const val OPEN = "open:"          // app launches
    const val SHORT_VIEWS = "short_views:" // Reels/Shorts watched (only when not blocked)
    const val SHORT_MS = "short_ms:"  // time in Reels/Shorts (only when not blocked)
    const val PAUSE_SHOWN = "pause_shown:"       // mindful pause sheet shown
    const val PAUSE_CLOSED = "pause_closed:"     // ...and the user chose "Close <app>"
    /** "Continue" past a used-up daily limit (breaks the streak). */
    const val LIMIT_OVERRIDE = "limit_override:"
    const val PAUSE_CONTINUED = "pause_continued:" // ...or picked a duration
}

fun LocalDate.dayKey(): String = toString() // ISO yyyy-MM-dd sorts correctly as text

/** Local, offline daily counters + usage snapshots. */
@Singleton
class StatsRepository @Inject constructor(
    private val dao: StatDao,
    private val usage: UsageTracker,
) {
    fun observeSince(from: LocalDate): Flow<List<StatEntity>> = dao.observeSince(from.dayKey())

    /** Sum of today's counters with this prefix (e.g. all Reels/Shorts views today). */
    suspend fun sumToday(prefix: String): Long =
        dao.getSince(LocalDate.now().dayKey()).filter { it.day == LocalDate.now().dayKey() && it.statKey.startsWith(prefix) }.sumOf { it.value }

    /**
     * Per-day foreground ms of [pkg] for the last [days] days. A day is present only if any usage was recorded
     * that day (value 0 when the app wasn't used); absent = no data.
     */
    suspend fun usageHistory(pkg: String, days: Long = 60): Map<LocalDate, Long> {
        val rows = dao.getSince(LocalDate.now().minusDays(days).dayKey()).filter { it.statKey.startsWith(StatKeys.USAGE) }
        return rows.groupBy { LocalDate.parse(it.day) }
            .mapValues { (_, v) -> v.firstOrNull { it.statKey == StatKeys.USAGE + pkg }?.value ?: 0L }
    }

    suspend fun increment(key: String, delta: Long = 1, day: LocalDate = LocalDate.now()) {
        if (delta != 0L) dao.increment(day.dayKey(), key, delta)
    }

    /**
     * Copies Android's per-app foreground time for the last [days] days into our own table, so charts keep working
     * after Android discards old usage events. Days Android has already forgotten are left untouched.
     */
    suspend fun snapshotUsage(days: Int = 7) = withContext(Dispatchers.IO) {
        if (!usage.hasPermission()) return@withContext
        val zone = ZoneId.systemDefault()
        val ignore = usage.notCountedPackages()
        val today = LocalDate.now()
        for (i in 0 until days) {
            val day = today.minusDays(i.toLong())
            val start = day.atStartOfDay(zone).toInstant().toEpochMilli()
            val end = minOf(day.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli(), System.currentTimeMillis())
            val activity = usage.activityBetween(start, end)
            val map = activity.foregroundMs.filter { (pkg, ms) -> pkg !in ignore && ms >= 1000 }
            if (map.isEmpty() && i > 0) continue
            dao.replaceDay(day.dayKey(), StatKeys.USAGE, map.map { (pkg, ms) -> StatEntity(day.dayKey(), StatKeys.USAGE + pkg, ms) })
            val opens = activity.opens.filterKeys { it !in ignore }
            dao.replaceDay(day.dayKey(), StatKeys.OPEN, opens.map { (pkg, n) -> StatEntity(day.dayKey(), StatKeys.OPEN + pkg, n.toLong()) })
        }
    }
}
