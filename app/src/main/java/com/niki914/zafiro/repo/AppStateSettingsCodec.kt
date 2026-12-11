package com.niki914.zafiro.repo

import com.niki914.uikit.base.ThemeStyle
import com.niki914.zafiro.settings.model.RepetitionSensitivity
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json

const val DEFAULT_COMPACTION_THRESHOLD_PERCENT: Int = 70

@Serializable
internal data class AppStateSettings(
    @SerialName("onboarding_completed")
    val onboardingCompleted: Boolean = false,
    @SerialName("phone_use_consent_granted")
    val phoneUseConsentGranted: Boolean = false,
    @SerialName("app_patch_consent_granted")
    val appPatchConsentGranted: Boolean = false,
    @SerialName("last_opened_conversation_id")
    val lastOpenedConversationId: String = "",
    @SerialName("language_tag")
    val languageTag: String = "",
    @SerialName("load_last_conversation_on_startup")
    val loadLastConversationOnStartup: Boolean = true,
    @SerialName("theme_mode")
    val themeMode: String = "light",
    @SerialName("theme_seed_color")
    val themeSeedColor: String = "FFFABD00",
    @SerialName("theme_style")
    val themeStyle: String = ThemeStyle.default().storageKey,
    @SerialName("markdown_scale")
    val markdownScale: Float = 1.0f,
    @SerialName("model_chooser_style")
    val modelChooserStyle: String = "detailed",
    @SerialName("llm_idle_timeout_seconds")
    val llmIdleTimeoutSeconds: Long = 60L,
    @SerialName("llm_retry_max_attempts")
    val llmRetryMaxAttempts: Int = 3,
    @SerialName("repetition_sensitivity")
    val repetitionSensitivity: String = "loose",
    @SerialName("context_compaction_threshold_percent")
    val contextCompactionThresholdPercent: Int = DEFAULT_COMPACTION_THRESHOLD_PERCENT,
    @SerialName("keep_screen_on")
    val keepScreenOn: Boolean = true,
    @SerialName("stop_round_on_command_deny")
    val stopRoundOnCommandDeny: Boolean = true,
    @SerialName("always_show_message_actions")
    val alwaysShowMessageActions: Boolean = true,
    @SerialName("always_show_detailed_tool_output")
    val alwaysShowDetailedToolOutput: Boolean = false,
    @SerialName("floating_ball_enabled")
    val floatingBallEnabled: Boolean = false,
    @SerialName("telemetry_enabled")
    val telemetryEnabled: Boolean = true,
    @SerialName("resident_notification_enabled")
    val residentNotificationEnabled: Boolean = false,
    @SerialName("turn_notification_enabled")
    val turnNotificationEnabled: Boolean = false,
    @SerialName("floating_ball_auto_expand")
    val floatingBallAutoExpand: Boolean = true,
    @SerialName("floating_ball_opacity_percent")
    val floatingBallOpacityPercent: Int = 60,
    @SerialName("floating_ball_submerged_offset_dp")
    val floatingBallSubmergedOffsetDp: Int = 8,
    @SerialName("last_notified_update_version")
    val lastNotifiedUpdateVersion: String = "",
    @SerialName("voice_assistant_isolated_session")
    val voiceAssistantIsolatedSession: Boolean = true,
    @SerialName("pinned_conversations")
    val pinnedConversations: List<PinnedConversation> = emptyList(),
    @SerialName("draft_text")
    val draftText: String = "",
)

@Serializable
data class PinnedConversation(
    @SerialName("id")
    val id: String = "",
    @SerialName("pinned_at")
    val pinnedAt: Long = 0L,
)

internal object AppStateSettingsCodec {
    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    fun parse(jsonString: String): AppStateSettings {
        return try {
            // WHY: explicit serializer required because reified overload is unavailable in this module.
            json.decodeFromString(AppStateSettings.serializer(), jsonString).let {
                val fixed = if (it.themeMode.isBlank()) it.copy(themeMode = "light") else it
                val sanitizedCompactionThreshold = when {
                    fixed.contextCompactionThresholdPercent == 0 -> 0
                    else -> fixed.contextCompactionThresholdPercent.coerceIn(30, 95)
                }
                val sanitizedThemeStyle = when (fixed.themeStyle) {
                    "liquid", "md3", "md3e" -> fixed.themeStyle
                    else -> ThemeStyle.default().storageKey
                }
                val sanitizedModelChooserStyle = when (fixed.modelChooserStyle) {
                    "detailed", "compact" -> fixed.modelChooserStyle
                    else -> "detailed"
                }
                fixed.copy(
                    themeStyle = sanitizedThemeStyle,
                    markdownScale = fixed.markdownScale.coerceIn(0.6f, 1.4f),
                    modelChooserStyle = sanitizedModelChooserStyle,
                    repetitionSensitivity = RepetitionSensitivity.fromWire(
                        fixed.repetitionSensitivity
                    ).wireValue,
                    contextCompactionThresholdPercent = sanitizedCompactionThreshold,
                    floatingBallOpacityPercent = fixed.floatingBallOpacityPercent.coerceIn(10, 100),
                    floatingBallSubmergedOffsetDp = fixed.floatingBallSubmergedOffsetDp.coerceIn(0, 35),
                )
            }
        } catch (_: SerializationException) {
            AppStateSettings()
        } catch (_: IllegalArgumentException) {
            AppStateSettings()
        }
    }

    fun encode(state: AppStateSettings): String =
        json.encodeToString(AppStateSettings.serializer(), state)
}
