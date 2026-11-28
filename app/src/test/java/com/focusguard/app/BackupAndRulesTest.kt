package com.focusguard.app

import com.focusguard.app.backup.BackupFile
import com.focusguard.app.data.db.AppLimitEntity
import com.focusguard.app.data.settings.AppSettings
import com.focusguard.app.detection.DetectionRuleSet
import com.focusguard.app.ui.formatCountdown
import com.focusguard.app.ui.formatDuration
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class BackupAndRulesTest {
    private val json = Json { ignoreUnknownKeys = true }

    /** A v1 backup (before limits/history existed) must still restore. */
    @Test fun v1BackupStillDecodes() {
        val v1 = """
            {"formatVersion":1,"createdAt":1,"featureRules":[{"id":"instagram_reels","packageName":"com.instagram.android","label":"IG","enabled":true}],
             "distractingApps":[],"schedules":[],"sessions":[],"settings":{"strictMode":true}}
        """.trimIndent()
        val f = json.decodeFromString(BackupFile.serializer(), v1)
        assertEquals(1, f.featureRules.size)
        assertTrue(f.appLimits.isEmpty())
        assertTrue(f.settings.strictMode)
        assertEquals(120, f.settings.focusGoalMinutes) // default filled in
        assertFalse(f.settings.allowReelsFromChats)
    }

    @Test fun backupRoundTrip() {
        val original = BackupFile(
            formatVersion = 2, createdAt = 42, featureRules = emptyList(), distractingApps = emptyList(),
            schedules = emptyList(), sessions = emptyList(), settings = AppSettings(focusGoalMinutes = 180),
            appLimits = listOf(AppLimitEntity("com.example", "Example", 30)),
        )
        val back = json.decodeFromString(BackupFile.serializer(), json.encodeToString(BackupFile.serializer(), original))
        assertEquals(original, back)
    }

    /** The shipped rules file parses and every id uses the ":id/" shorthand correctly. */
    @Test fun bundledDetectionRulesParse() {
        val text = File("src/main/assets/detection_rules.json").readText()
        val rules = json.decodeFromString(DetectionRuleSet.serializer(), text)
        assertTrue(rules.features.isNotEmpty())
        rules.features.forEach { f ->
            assertTrue(f.fullViewIds.isNotEmpty())
            f.fullViewIds.forEach { assertTrue(it, it.startsWith(f.packageName + ":id/")) }
        }
        val yt = rules.features.first { it.id == "youtube_shorts" }
        assertTrue(yt.minHeightFraction > 0f) // miniplayer must not count as Shorts
    }

    @Test fun formatting() {
        assertEquals("0m", formatDuration(30_000))
        assertEquals("1h 5m", formatDuration(65 * 60_000L))
        assertEquals("2h", formatDuration(120 * 60_000L))
        assertEquals("24:59", formatCountdown((24 * 60 + 59) * 1000L))
        assertEquals("1:02:03", formatCountdown((3600 + 2 * 60 + 3) * 1000L))
    }
}
