package com.focusguard.app.data.db

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import androidx.room.Update
import kotlinx.coroutines.flow.Flow

@Dao
interface FeatureRuleDao {
    @Query("SELECT * FROM feature_rules ORDER BY label")
    fun observeAll(): Flow<List<FeatureRuleEntity>>

    @Query("SELECT * FROM feature_rules")
    suspend fun getAll(): List<FeatureRuleEntity>

    @Query("UPDATE feature_rules SET enabled = :enabled WHERE id = :id")
    suspend fun setEnabled(id: String, enabled: Boolean)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertAll(items: List<FeatureRuleEntity>)

    @Query("DELETE FROM feature_rules")
    suspend fun deleteAll()
}

@Dao
interface DistractingAppDao {
    @Query("SELECT * FROM distracting_apps ORDER BY label")
    fun observeAll(): Flow<List<DistractingAppEntity>>

    @Query("SELECT * FROM distracting_apps")
    suspend fun getAll(): List<DistractingAppEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(item: DistractingAppEntity)

    @Query("DELETE FROM distracting_apps WHERE packageName = :packageName")
    suspend fun delete(packageName: String)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertAll(items: List<DistractingAppEntity>)

    @Query("DELETE FROM distracting_apps")
    suspend fun deleteAll()
}

@Dao
interface ScheduleDao {
    @Query("SELECT * FROM schedules ORDER BY startMinute")
    fun observeAll(): Flow<List<ScheduleEntity>>

    @Query("SELECT * FROM schedules")
    suspend fun getAll(): List<ScheduleEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(item: ScheduleEntity): Long

    @Update
    suspend fun update(item: ScheduleEntity)

    @Query("DELETE FROM schedules WHERE id = :id")
    suspend fun delete(id: Long)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertAll(items: List<ScheduleEntity>)

    @Query("DELETE FROM schedules")
    suspend fun deleteAll()
}

@Dao
interface AppLimitDao {
    @Query("SELECT * FROM app_limits ORDER BY label")
    fun observeAll(): Flow<List<AppLimitEntity>>

    @Query("SELECT * FROM app_limits")
    suspend fun getAll(): List<AppLimitEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(item: AppLimitEntity)

    @Query("DELETE FROM app_limits WHERE packageName = :packageName")
    suspend fun delete(packageName: String)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertAll(items: List<AppLimitEntity>)

    @Query("DELETE FROM app_limits")
    suspend fun deleteAll()
}

@Dao
interface GoalDao {
    @Query("SELECT * FROM goals")
    fun observeAll(): Flow<List<GoalEntity>>

    @Query("SELECT * FROM goals")
    suspend fun getAll(): List<GoalEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(item: GoalEntity)

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertMissing(items: List<GoalEntity>)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertAll(items: List<GoalEntity>)

    @Query("DELETE FROM goals")
    suspend fun deleteAll()
}

@Dao
abstract class StatDao {
    @Insert(onConflict = OnConflictStrategy.IGNORE)
    protected abstract suspend fun insertIgnore(item: StatEntity)

    @Query("UPDATE daily_stats SET value = value + :delta WHERE day = :day AND statKey = :key")
    protected abstract suspend fun add(day: String, key: String, delta: Long)

    /** Atomic "+= delta" that also works on old SQLite versions (no UPSERT before Android 11). */
    @Transaction
    open suspend fun increment(day: String, key: String, delta: Long) {
        insertIgnore(StatEntity(day, key, 0))
        add(day, key, delta)
    }

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    abstract suspend fun upsertAll(items: List<StatEntity>)

    @Query("DELETE FROM daily_stats WHERE day = :day AND statKey LIKE :prefix || '%'")
    abstract suspend fun deletePrefix(day: String, prefix: String)

    /** Replace all "<prefix>*" counters of one day (used for usage snapshots). */
    @Transaction
    open suspend fun replaceDay(day: String, prefix: String, items: List<StatEntity>) {
        deletePrefix(day, prefix)
        upsertAll(items)
    }

    @Query("SELECT * FROM daily_stats WHERE day >= :fromDay")
    abstract fun observeSince(fromDay: String): Flow<List<StatEntity>>

    @Query("SELECT * FROM daily_stats WHERE day >= :fromDay")
    abstract suspend fun getSince(fromDay: String): List<StatEntity>

    @Query("SELECT * FROM daily_stats")
    abstract suspend fun getAll(): List<StatEntity>

    @Query("DELETE FROM daily_stats")
    abstract suspend fun deleteAll()
}

@Dao
interface BlockEventDao {
    @Insert
    suspend fun insert(item: BlockEventEntity)

    @Query("SELECT COUNT(*) FROM block_events WHERE timestamp >= :since")
    fun observeCountSince(since: Long): Flow<Int>

    @Query("SELECT * FROM block_events WHERE timestamp >= :since")
    fun observeSince(since: Long): Flow<List<BlockEventEntity>>

    @Query("SELECT * FROM block_events WHERE timestamp >= :since")
    suspend fun getSince(since: Long): List<BlockEventEntity>

    @Query("SELECT * FROM block_events")
    suspend fun getAll(): List<BlockEventEntity>

    @Query("DELETE FROM block_events WHERE timestamp < :before")
    suspend fun prune(before: Long)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertAll(items: List<BlockEventEntity>)

    @Query("DELETE FROM block_events")
    suspend fun deleteAll()
}

@Dao
interface FocusSessionDao {
    @Query("SELECT * FROM focus_sessions WHERE completed = 0 AND endsAt > :now ORDER BY endsAt DESC LIMIT 1")
    fun observeActive(now: Long): Flow<FocusSessionEntity?>

    @Query("SELECT * FROM focus_sessions WHERE completed = 0 AND endsAt > :now ORDER BY endsAt DESC LIMIT 1")
    suspend fun getActive(now: Long): FocusSessionEntity?

    @Query("SELECT * FROM focus_sessions ORDER BY startedAt DESC")
    fun observeHistory(): Flow<List<FocusSessionEntity>>

    @Query("SELECT * FROM focus_sessions")
    suspend fun getAll(): List<FocusSessionEntity>

    @Insert
    suspend fun insert(item: FocusSessionEntity): Long

    @Query("UPDATE focus_sessions SET completed = 1 WHERE id = :id")
    suspend fun markCompleted(id: Long)

    @Query("UPDATE focus_sessions SET completed = 1, endsAt = :now WHERE id = :id")
    suspend fun endEarly(id: Long, now: Long)

    @Query("SELECT * FROM focus_sessions WHERE completed = 0")
    fun observeOpen(): Flow<List<FocusSessionEntity>>

    @Query("SELECT * FROM focus_sessions WHERE endsAt > :since ORDER BY startedAt")
    fun observeSince(since: Long): Flow<List<FocusSessionEntity>>

    @Query("SELECT * FROM focus_sessions WHERE endsAt > :since ORDER BY startedAt")
    suspend fun getSince(since: Long): List<FocusSessionEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertAll(items: List<FocusSessionEntity>)

    @Query("DELETE FROM focus_sessions")
    suspend fun deleteAll()
}
