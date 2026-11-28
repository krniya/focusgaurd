package com.focusguard.app.backup

import android.content.Context
import android.net.Uri
import androidx.room.withTransaction
import com.focusguard.app.data.db.AppDatabase
import com.focusguard.app.data.db.AppLimitEntity
import com.focusguard.app.data.db.BlockEventEntity
import com.focusguard.app.data.db.DistractingAppEntity
import com.focusguard.app.data.db.FeatureRuleEntity
import com.focusguard.app.data.db.FocusSessionEntity
import com.focusguard.app.data.db.GoalEntity
import com.focusguard.app.data.db.ScheduleEntity
import com.focusguard.app.data.db.StatEntity
import com.focusguard.app.data.settings.AppSettings
import com.focusguard.app.data.settings.SettingsRepository
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import javax.inject.Inject
import javax.inject.Singleton

/** v2 added appLimits + blockEvents, v3 added daily stats, v4 goals. Fields added later must have defaults so older backups still restore. */
const val BACKUP_FORMAT_VERSION = 4

@Serializable
data class BackupFile(
    val formatVersion: Int,
    val createdAt: Long,
    val featureRules: List<FeatureRuleEntity>,
    val distractingApps: List<DistractingAppEntity>,
    val schedules: List<ScheduleEntity>,
    val sessions: List<FocusSessionEntity>,
    val settings: AppSettings,
    val appLimits: List<AppLimitEntity> = emptyList(),
    val blockEvents: List<BlockEventEntity> = emptyList(),
    val stats: List<StatEntity> = emptyList(),
    val goals: List<GoalEntity> = emptyList(),
)

sealed interface RestoreResult {
    data class Success(val rules: Int, val apps: Int, val schedules: Int, val limits: Int) : RestoreResult
    data class Failure(val reason: String) : RestoreResult
}

/**
 * Offline backup/restore using the Storage Access Framework: the user picks the file location through
 * the system picker (Downloads, SD card, USB...), so no storage permission and no internet needed.
 */
@Singleton
class BackupManager @Inject constructor(
    @ApplicationContext private val context: Context,
    private val db: AppDatabase,
    private val settings: SettingsRepository,
) {
    private val json = Json { prettyPrint = true; ignoreUnknownKeys = true }

    suspend fun backup(target: Uri): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            val snapshot = db.withTransaction {
                BackupFile(
                    formatVersion = BACKUP_FORMAT_VERSION,
                    createdAt = System.currentTimeMillis(),
                    featureRules = db.featureRuleDao().getAll(),
                    distractingApps = db.distractingAppDao().getAll(),
                    schedules = db.scheduleDao().getAll(),
                    sessions = db.focusSessionDao().getAll(),
                    settings = settings.current(),
                    appLimits = db.appLimitDao().getAll(),
                    blockEvents = db.blockEventDao().getAll(),
                    stats = db.statDao().getAll(),
                    goals = db.goalDao().getAll(),
                )
            }
            val text = json.encodeToString(BackupFile.serializer(), snapshot)
            // "wt" truncates, so overwriting an existing file never leaves stale trailing bytes.
            context.contentResolver.openOutputStream(target, "wt")?.bufferedWriter()?.use { it.write(text) }
                ?: error("Could not open the destination file")
        }
    }

    suspend fun restore(source: Uri): RestoreResult = withContext(Dispatchers.IO) {
        // 1) Read + validate completely BEFORE touching existing data.
        val file = try {
            val text = context.contentResolver.openInputStream(source)?.bufferedReader()?.use { it.readText() }
                ?: return@withContext RestoreResult.Failure("Could not open the selected file")
            json.decodeFromString(BackupFile.serializer(), text)
        } catch (e: Exception) {
            return@withContext RestoreResult.Failure("Not a valid FocusGuard backup file")
        }
        if (file.formatVersion > BACKUP_FORMAT_VERSION) {
            return@withContext RestoreResult.Failure("This backup was made by a newer version of the app")
        }

        // 2) Replace everything atomically: a failure rolls back and leaves current data intact.
        try {
            db.withTransaction {
                db.featureRuleDao().deleteAll()
                db.distractingAppDao().deleteAll()
                db.scheduleDao().deleteAll()
                db.focusSessionDao().deleteAll()
                db.appLimitDao().deleteAll()
                db.blockEventDao().deleteAll()
                db.statDao().deleteAll()
                db.goalDao().deleteAll()
                db.featureRuleDao().insertAll(file.featureRules)
                db.distractingAppDao().insertAll(file.distractingApps)
                db.scheduleDao().insertAll(file.schedules)
                db.focusSessionDao().insertAll(file.sessions)
                db.appLimitDao().insertAll(file.appLimits)
                db.blockEventDao().insertAll(file.blockEvents)
                db.statDao().upsertAll(file.stats)
                db.goalDao().insertAll(file.goals)
            }
            settings.replace(file.settings)
            RestoreResult.Success(file.featureRules.size, file.distractingApps.size, file.schedules.size, file.appLimits.size)
        } catch (e: Exception) {
            RestoreResult.Failure("Restore failed; your existing data was not changed")
        }
    }
}
