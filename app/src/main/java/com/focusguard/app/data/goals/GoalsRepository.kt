package com.focusguard.app.data.goals

import android.content.Context
import com.focusguard.app.data.apps.AppIcons
import com.focusguard.app.data.db.AppLimitDao
import com.focusguard.app.data.db.AppLimitEntity
import com.focusguard.app.data.db.BlockEventDao
import com.focusguard.app.data.db.DistractingAppDao
import com.focusguard.app.data.db.FocusSessionDao
import com.focusguard.app.data.db.GoalDao
import com.focusguard.app.data.db.GoalEntity
import com.focusguard.app.data.db.StatDao
import com.focusguard.app.data.settings.SettingsRepository
import com.focusguard.app.data.stats.dayKey
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import javax.inject.Inject
import javax.inject.Singleton

/** How far back streaks and the calendar look. */
const val GOAL_HISTORY_DAYS = 120L

data class GoalSetting(val type: GoalType, val target: Int, val enabled: Boolean)

/** Enabled app limits as goal-engine specs (limits saved before v5 count from [today]). */
fun List<AppLimitEntity>.toLimitSpecs(today: LocalDate = LocalDate.now()): List<LimitSpec> =
    filter { it.enabled }.map { l ->
        LimitSpec(l.packageName, l.dailyLimitMinutes, l.createdDay?.let { runCatching { LocalDate.parse(it) }.getOrNull() } ?: today)
    }

@Singleton
class GoalsRepository @Inject constructor(
    @ApplicationContext private val context: Context,
    private val goalDao: GoalDao,
    private val statDao: StatDao,
    private val sessionDao: FocusSessionDao,
    private val blockDao: BlockEventDao,
    private val distractingDao: DistractingAppDao,
    private val limitDao: AppLimitDao,
    private val settings: SettingsRepository,
) {
    /** All goal types with their current target / on-off state (focus target comes from settings). */
    val goalSettings: Flow<List<GoalSetting>> = combine(goalDao.observeAll(), settings.settings) { rows, s ->
        val byType = rows.associateBy { it.type }
        GoalType.entries.map { t ->
            val row = byType[t.name]
            val target = if (t == GoalType.FOCUS_TIME) s.focusGoalMinutes else row?.target ?: t.defaultTarget
            GoalSetting(t, target, row?.enabled ?: t.defaultEnabled)
        }
    }

    suspend fun seedDefaults() {
        goalDao.insertMissing(GoalType.entries.map { GoalEntity(it.name, it.defaultTarget, it.defaultEnabled) })
    }

    suspend fun update(type: GoalType, target: Int, enabled: Boolean) {
        goalDao.upsert(GoalEntity(type.name, target, enabled))
        if (type == GoalType.FOCUS_TIME) settings.setFocusGoal(target)
    }

    /** First day goals are scored: install day, at most [GOAL_HISTORY_DAYS] back. */
    fun firstDay(today: LocalDate = LocalDate.now()): LocalDate {
        val installed = runCatching {
            Instant.ofEpochMilli(context.packageManager.getPackageInfo(context.packageName, 0).firstInstallTime)
                .atZone(ZoneId.systemDefault()).toLocalDate()
        }.getOrDefault(today)
        return maxOf(installed, today.minusDays(GOAL_HISTORY_DAYS))
    }

    /** One-shot goals snapshot (streak, today's results); used by the pause sheet and the weekly report. */
    suspend fun snapshotNow(today: LocalDate = LocalDate.now()): GoalsSnapshot {
        val zone = ZoneId.systemDefault()
        val since = today.minusDays(GOAL_HISTORY_DAYS)
        val sinceMs = since.atStartOfDay(zone).toInstant().toEpochMilli()
        val s = settings.current()
        val rows = goalDao.getAll().associateBy { it.type }
        val goals = GoalType.entries.mapNotNull { t ->
            val row = rows[t.name]
            val enabled = row?.enabled ?: t.defaultEnabled
            if (!enabled) null else ActiveGoal(t, if (t == GoalType.FOCUS_TIME) s.focusGoalMinutes else row?.target ?: t.defaultTarget)
        }
        return GoalEngine.snapshot(
            goals, statDao.getSince(since.dayKey()), sessionDao.getSince(sinceMs), distractingDao.getAll().map { it.packageName }.toSet(),
            today, firstDay(today), System.currentTimeMillis(), zone, limitDao.getAll().toLimitSpecs(today),
        )
    }

    /** Snapshot + weekly report (used by the background worker). */
    suspend fun weeklyReport(today: LocalDate = LocalDate.now()): WeeklyReport {
        val zone = ZoneId.systemDefault()
        val snapshot = snapshotNow(today)
        val counters = statDao.getSince(today.minusDays(GOAL_HISTORY_DAYS).dayKey())
        val weekStartMs = today.minusDays(7).atStartOfDay(zone).toInstant().toEpochMilli()
        return GoalEngine.weekly(snapshot, counters, blockDao.getSince(weekStartMs), today, { AppIcons.label(context, it) }, includeToday = true)
    }
}
