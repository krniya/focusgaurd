package com.focusguard.app.detection

import android.content.Context
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import javax.inject.Inject
import javax.inject.Singleton

@Serializable
data class FeatureSignature(
    val id: String,
    val label: String,
    val packageName: String,
    val viewIds: List<String> = emptyList(),
    /**
     * After one block, don't block again in this app until the user scrolls or taps.
     * Prevents a second BACK (fired while the Reels view is still on screen) from exiting the whole app.
     */
    val requireInteractionToRedetect: Boolean = true,
    /** Matched view must be at least this tall relative to the screen (0 = any). Excludes e.g. YouTube's miniplayer. */
    val minHeightFraction: Float = 0f,
    /** Views to tap shortly after BACK if visible, e.g. YouTube's miniplayer close button. */
    val afterBlockClickIds: List<String> = emptyList(),
    /** If one of these is visible and "Allow Reels from chats" is on, don't block (e.g. a Reel opened from a DM). */
    val chatContextIds: List<String> = emptyList(),
) {
    /** viewIds with ":id/x" shorthand expanded to "<packageName>:id/x". */
    val fullViewIds: List<String> get() = viewIds.map(::expand)
    val fullAfterBlockClickIds: List<String> get() = afterBlockClickIds.map(::expand)
    val fullChatContextIds: List<String> get() = chatContextIds.map(::expand)
    private fun expand(id: String) = if (id.startsWith(":id/")) packageName + id else id
}

@Serializable
data class DetectionRuleSet(
    val version: Int,
    val features: List<FeatureSignature>,
)

/**
 * Detection signatures ship inside the APK (assets/detection_rules.json) because the app is offline.
 * When Instagram/YouTube change their UI, update that file and release a new version.
 */
@Singleton
class DetectionRules @Inject constructor(
    @ApplicationContext private val context: Context,
) {
    private val json = Json { ignoreUnknownKeys = true }

    val ruleSet: DetectionRuleSet by lazy {
        context.assets.open("detection_rules.json").bufferedReader().use {
            json.decodeFromString(DetectionRuleSet.serializer(), it.readText())
        }
    }

    fun signatureFor(featureId: String): FeatureSignature? = ruleSet.features.firstOrNull { it.id == featureId }
}
