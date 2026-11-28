package com.focusguard.app.data.settings

import android.content.Context
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.serialization.Serializable
import javax.inject.Inject
import javax.inject.Singleton

private val Context.dataStore by preferencesDataStore(name = "settings")

/** User-facing settings. Included in backups; new fields need defaults so old backups still load. */
@Serializable
data class AppSettings(
    /** When on, a running focus session can't be ended early. */
    val strictMode: Boolean = false,
    val blockMessage: String = "Stay focused. You've got this.",
    val focusGoalMinutes: Int = 120,
    /** Don't block a Reel that a friend sent you in a chat (Instagram DM reel viewer). */
    val allowReelsFromChats: Boolean = false,
    /** Reels/Shorts allowed per day before blocking (0 = block right away). Like BrainPal's reelsAllowedCount. */
    val reelsDailyAllowance: Int = 0,
    /** Floating counter bubble over Reels/Shorts showing today's count. */
    val showReelsCounter: Boolean = true,
    /** Regain-style "How long do you want to use?" sheet whenever an app with a daily limit opens. */
    val mindfulPause: Boolean = true,
)

@Singleton
class SettingsRepository @Inject constructor(
    @ApplicationContext private val context: Context,
) {
    private object Keys {
        val strict = booleanPreferencesKey("strict_mode")
        val message = stringPreferencesKey("block_message")
        val goal = intPreferencesKey("focus_goal_minutes")
        val reelsFromChats = booleanPreferencesKey("allow_reels_from_chats")
        val reelsAllowance = intPreferencesKey("reels_daily_allowance")
        val reelsCounter = booleanPreferencesKey("show_reels_counter")
        val mindfulPause = booleanPreferencesKey("mindful_pause")
        val onboardingDone = booleanPreferencesKey("onboarding_done") // device-specific, not backed up
    }

    val settings: Flow<AppSettings> = context.dataStore.data.map { p ->
        val d = AppSettings()
        AppSettings(
            strictMode = p[Keys.strict] ?: d.strictMode,
            blockMessage = p[Keys.message] ?: d.blockMessage,
            focusGoalMinutes = p[Keys.goal] ?: d.focusGoalMinutes,
            allowReelsFromChats = p[Keys.reelsFromChats] ?: d.allowReelsFromChats,
            reelsDailyAllowance = p[Keys.reelsAllowance] ?: d.reelsDailyAllowance,
            showReelsCounter = p[Keys.reelsCounter] ?: d.showReelsCounter,
            mindfulPause = p[Keys.mindfulPause] ?: d.mindfulPause,
        )
    }

    val onboardingDone: Flow<Boolean> = context.dataStore.data.map { it[Keys.onboardingDone] ?: false }

    suspend fun current(): AppSettings = settings.first()

    suspend fun replace(s: AppSettings) {
        context.dataStore.edit {
            it[Keys.strict] = s.strictMode
            it[Keys.message] = s.blockMessage
            it[Keys.goal] = s.focusGoalMinutes
            it[Keys.reelsFromChats] = s.allowReelsFromChats
            it[Keys.reelsAllowance] = s.reelsDailyAllowance
            it[Keys.reelsCounter] = s.showReelsCounter
            it[Keys.mindfulPause] = s.mindfulPause
        }
    }

    suspend fun setStrictMode(on: Boolean) = context.dataStore.edit { it[Keys.strict] = on }
    suspend fun setFocusGoal(minutes: Int) = context.dataStore.edit { it[Keys.goal] = minutes }
    suspend fun setAllowReelsFromChats(on: Boolean) = context.dataStore.edit { it[Keys.reelsFromChats] = on }
    suspend fun setReelsDailyAllowance(n: Int) = context.dataStore.edit { it[Keys.reelsAllowance] = n }
    suspend fun setShowReelsCounter(on: Boolean) = context.dataStore.edit { it[Keys.reelsCounter] = on }
    suspend fun setMindfulPause(on: Boolean) = context.dataStore.edit { it[Keys.mindfulPause] = on }
    suspend fun setOnboardingDone() = context.dataStore.edit { it[Keys.onboardingDone] = true }
}
