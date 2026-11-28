package com.focusguard.app.data.db

import androidx.room.Database
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

@Database(
    entities = [
        FeatureRuleEntity::class,
        DistractingAppEntity::class,
        ScheduleEntity::class,
        FocusSessionEntity::class,
        AppLimitEntity::class,
        BlockEventEntity::class,
        StatEntity::class,
        GoalEntity::class,
    ],
    version = 5,
    exportSchema = false,
)
abstract class AppDatabase : RoomDatabase() {
    abstract fun featureRuleDao(): FeatureRuleDao
    abstract fun distractingAppDao(): DistractingAppDao
    abstract fun scheduleDao(): ScheduleDao
    abstract fun focusSessionDao(): FocusSessionDao
    abstract fun appLimitDao(): AppLimitDao
    abstract fun blockEventDao(): BlockEventDao
    abstract fun statDao(): StatDao
    abstract fun goalDao(): GoalDao

    companion object {
        /** v1 -> v2: adds app time limits and block history. Existing data is kept. */
        val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `app_limits` (`packageName` TEXT NOT NULL, `label` TEXT NOT NULL, " +
                        "`dailyLimitMinutes` INTEGER NOT NULL, `enabled` INTEGER NOT NULL, PRIMARY KEY(`packageName`))",
                )
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `block_events` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
                        "`timestamp` INTEGER NOT NULL, `packageName` TEXT NOT NULL, `reason` TEXT NOT NULL)",
                )
            }
        }

        /** v3 -> v4: daily goals. */
        /** app_limits.createdDay; existing limits count from the day of the update. */
        val MIGRATION_4_5 = object : Migration(4, 5) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE `app_limits` ADD COLUMN `createdDay` TEXT")
                db.execSQL("UPDATE `app_limits` SET `createdDay` = date('now', 'localtime')")
            }
        }

        val MIGRATION_3_4 = object : Migration(3, 4) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `goals` (`type` TEXT NOT NULL, `target` INTEGER NOT NULL, " +
                        "`enabled` INTEGER NOT NULL, PRIMARY KEY(`type`))",
                )
            }
        }

        /** v2 -> v3: daily stats counters. */
        val MIGRATION_2_3 = object : Migration(2, 3) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `daily_stats` (`day` TEXT NOT NULL, `statKey` TEXT NOT NULL, " +
                        "`value` INTEGER NOT NULL, PRIMARY KEY(`day`, `statKey`))",
                )
            }
        }
    }
}
