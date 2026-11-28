package com.focusguard.app.data.repo

import com.focusguard.app.data.db.AppLimitDao
import com.focusguard.app.data.db.AppLimitEntity
import com.focusguard.app.data.db.BlockEventDao
import com.focusguard.app.data.db.BlockEventEntity
import com.focusguard.app.data.db.DistractingAppDao
import com.focusguard.app.data.db.DistractingAppEntity
import com.focusguard.app.data.db.FeatureRuleDao
import com.focusguard.app.data.db.FeatureRuleEntity
import com.focusguard.app.data.db.FocusSessionDao
import com.focusguard.app.data.db.FocusSessionEntity
import com.focusguard.app.data.db.ScheduleDao
import com.focusguard.app.data.db.ScheduleEntity
import com.focusguard.app.detection.DetectionRules
import com.focusguard.app.data.settings.SettingsRepository
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import javax.inject.Inject
import javax.inject.Singleton

enum class BlockReason { FOCUS, SCHEDULE, LIMIT, REELS, STRICT, REELS_LIMIT }

@Singleton
class FocusRepository @Inject constructor(
    private val featureRules: FeatureRuleDao,
    private val distractingApps: DistractingAppDao,
    private val schedules: ScheduleDao,
    private val sessions: FocusSessionDao,
    private val limits: AppLimitDao,
    private val blocks: BlockEventDao,
    private val detection: DetectionRules,
    private val settings: SettingsRepository,
) {
    /** True while a strict-mode session runs: nothing that weakens blocking may be changed. */
    val strictLocked: Flow<Boolean> = combine(settings.settings, sessions.observeOpen()) { s, open ->
        val now = System.currentTimeMillis()
        s.strictMode && open.any { it.endsAt > now }
    }

    val features: Flow<List<FeatureRuleEntity>> = featureRules.observeAll()
    val apps: Flow<List<DistractingAppEntity>> = distractingApps.observeAll()
    val scheduleList: Flow<List<ScheduleEntity>> = schedules.observeAll()
    val appLimits: Flow<List<AppLimitEntity>> = limits.observeAll()

    /** Sessions not yet marked completed. Callers must still check endsAt against the current time. */
    val openSessions: Flow<List<FocusSessionEntity>> = sessions.observeOpen()
    fun sessionsSince(since: Long): Flow<List<FocusSessionEntity>> = sessions.observeSince(since)
    fun blockedCountSince(since: Long): Flow<Int> = blocks.observeCountSince(since)
    fun blockEventsSince(since: Long): Flow<List<BlockEventEntity>> = blocks.observeSince(since)

    suspend fun setFeatureEnabled(id: String, enabled: Boolean) = featureRules.setEnabled(id, enabled)
    suspend fun addDistractingApp(app: DistractingAppEntity) = distractingApps.insert(app)
    suspend fun removeDistractingApp(packageName: String) = distractingApps.delete(packageName)
    suspend fun saveSchedule(s: ScheduleEntity) = schedules.upsert(s)
    suspend fun deleteSchedule(id: Long) = schedules.delete(id)
    /** Editing a limit keeps the day it was first added (streak history depends on it). */
    suspend fun saveLimit(l: AppLimitEntity) {
        val old = getLimit(l.packageName)
        limits.upsert(l.copy(createdDay = old?.createdDay ?: l.createdDay ?: java.time.LocalDate.now().toString()))
    }
    suspend fun getLimit(packageName: String): AppLimitEntity? = limits.getAll().firstOrNull { it.packageName == packageName }
    suspend fun deleteLimit(packageName: String) = limits.delete(packageName)

    suspend fun startSession(durationMinutes: Int, now: Long = System.currentTimeMillis()): FocusSessionEntity {
        val s = FocusSessionEntity(startedAt = now, endsAt = now + durationMinutes * 60_000L)
        return s.copy(id = sessions.insert(s))
    }

    suspend fun completeSession(id: Long) = sessions.markCompleted(id)
    suspend fun endSessionEarly(id: Long) = sessions.endEarly(id, System.currentTimeMillis())
    suspend fun getActiveSession(now: Long = System.currentTimeMillis()) = sessions.getActive(now)

    suspend fun recordBlock(packageName: String, reason: BlockReason) {
        val now = System.currentTimeMillis()
        blocks.insert(BlockEventEntity(timestamp = now, packageName = packageName, reason = reason.name))
        blocks.prune(now - 90L * 24 * 3600 * 1000) // keep 90 days of history
    }

    /** Adds any Reels/Shorts rule shipped in the app that isn't in the database yet (first run or app update). */
    suspend fun seedDefaultsIfNeeded() {
        val existing = featureRules.getAll().map { it.id }.toSet()
        val missing = detection.ruleSet.features.filter { it.id !in existing }
        if (missing.isNotEmpty()) {
            featureRules.insertAll(missing.map { FeatureRuleEntity(it.id, it.packageName, it.label, enabled = true) })
        }
    }
}
