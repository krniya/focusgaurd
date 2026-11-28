package com.focusguard.app.data.db

import androidx.room.Entity
import androidx.room.PrimaryKey
import kotlinx.serialization.Serializable

/** A toggleable "block this feature" rule, e.g. instagram_reels / youtube_shorts. */
@Serializable
@Entity(tableName = "feature_rules")
data class FeatureRuleEntity(
    @PrimaryKey val id: String,
    val packageName: String,
    val label: String,
    val enabled: Boolean = true,
)

/** An app the user marked as distracting; blocked entirely during a focus session. */
@Serializable
@Entity(tableName = "distracting_apps")
data class DistractingAppEntity(
    @PrimaryKey val packageName: String,
    val label: String,
)

/** Recurring window in which blocking is active. daysMask: bit0 = Monday ... bit6 = Sunday. */
@Serializable
@Entity(tableName = "schedules")
data class ScheduleEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val name: String,
    val daysMask: Int,
    val startMinute: Int,
    val endMinute: Int,
    val enabled: Boolean = true,
)

/** Daily time allowance for an app. Once today's foreground time reaches it, the app is blocked until midnight. */
@Serializable
@Entity(tableName = "app_limits")
data class AppLimitEntity(
    @PrimaryKey val packageName: String,
    val label: String,
    val dailyLimitMinutes: Int,
    val enabled: Boolean = true,
    /** ISO day the limit was added; the "Stay under app limits" goal only judges days from then on. */
    val createdDay: String? = null,
)

/** One block action (for stats). reason = BlockReason.name. */
@Serializable
@Entity(tableName = "block_events")
data class BlockEventEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val timestamp: Long,
    val packageName: String,
    val reason: String,
)

/**
 * One daily counter. day = ISO date ("2026-11-24"); statKey examples:
 * "usage:<pkg>" (ms in foreground), "open:<pkg>" (launches), "short_views:<pkg>", "short_ms:<pkg>".
 * Stored locally so history outlives Android's own ~7-10 days of usage events.
 */
@Serializable
@Entity(tableName = "daily_stats", primaryKeys = ["day", "statKey"])
data class StatEntity(
    val day: String,
    val statKey: String,
    val value: Long,
)

/** A daily goal. type = GoalType.name. For FOCUS_TIME the target lives in settings (focusGoalMinutes). */
@Serializable
@Entity(tableName = "goals")
data class GoalEntity(
    @PrimaryKey val type: String,
    val target: Int,
    val enabled: Boolean = true,
)

/** A focus session. Active while now < endsAt and completed == false. */
@Serializable
@Entity(tableName = "focus_sessions")
data class FocusSessionEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val startedAt: Long,
    val endsAt: Long,
    val completed: Boolean = false,
)
