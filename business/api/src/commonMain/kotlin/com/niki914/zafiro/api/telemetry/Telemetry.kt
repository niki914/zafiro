package com.niki914.zafiro.api.telemetry

interface Telemetry {
    fun record(
        event: EventDef,
        label: String? = null,
        n: Int = 1,
        custom: Map<String, CustomValue> = emptyMap(),
    )

    fun setEnvelopeCustom(key: CustomKeyDef, value: CustomValue?)

    fun setDayCustom(key: CustomKeyDef, value: CustomValue?)

    fun setDayCustomMax(key: CustomKeyDef, value: Int)

    fun markColdStart(source: String)
}

sealed interface EventDef {
    val wireName: String

    data object AppColdStart : EventDef { override val wireName = "app_cold_start" }
    data object AppForeground : EventDef { override val wireName = "app_foreground" }
    data object AppActiveDuration : EventDef { override val wireName = "app_active_duration" }
    data object OnboardComplete : EventDef { override val wireName = "onboard_complete" }
    data object PageView : EventDef { override val wireName = "page_view" }
    data object ConversationCreate : EventDef { override val wireName = "conversation_create" }
    data object ChatTurnStart : EventDef { override val wireName = "chat_turn_start" }
    data object ChatTurnEnd : EventDef { override val wireName = "chat_turn_end" }
    data object ModelTurn : EventDef { override val wireName = "model_turn" }
    data object ThinkingTurn : EventDef { override val wireName = "thinking_turn" }
    data object ChatCompact : EventDef { override val wireName = "chat_compact" }
    data object LlmRetry : EventDef { override val wireName = "llm_retry" }
    data object LlmFirstTokenMs : EventDef { override val wireName = "llm_first_token_ms" }
    data object TurnDepth : EventDef { override val wireName = "turn_depth" }
    data object ContextBucket : EventDef { override val wireName = "context_bucket" }
    data object ToolCall : EventDef { override val wireName = "tool_call" }
    data object ToolFail : EventDef { override val wireName = "tool_fail" }
    data object ApprovalDecision : EventDef { override val wireName = "approval_decision" }
    data object ScreenOpen : EventDef { override val wireName = "screen_open" }
    data object TakeoverInvoke : EventDef { override val wireName = "takeover_invoke" }
    data object FeatureUse : EventDef { override val wireName = "feature_use" }
    data object HookLoad : EventDef { override val wireName = "hook_load" }
    data object HookLoadFail : EventDef { override val wireName = "hook_load_fail" }

    data object FirstOnboard : EventDef { override val wireName = "first_onboard" }
    data object FirstChat : EventDef { override val wireName = "first_chat" }
    data object FirstTakeover : EventDef { override val wireName = "first_takeover" }
    data object FirstToolCall : EventDef { override val wireName = "first_tool_call" }
    data object FirstPhoneUse : EventDef { override val wireName = "first_phone_use" }
    data object FirstVirtualDisplay : EventDef { override val wireName = "first_virtual_display" }
    data object FirstMcp : EventDef { override val wireName = "first_mcp" }
    data object FirstSkill : EventDef { override val wireName = "first_skill" }
    data object FirstPyTool : EventDef { override val wireName = "first_py_tool" }
    data object FirstMemory : EventDef { override val wireName = "first_memory" }
    data object FirstCodemode : EventDef { override val wireName = "first_codemode" }
    data object FirstAppPatch : EventDef { override val wireName = "first_app_patch" }
}

sealed interface CustomKeyDef {
    val wireName: String

    data object ActiveProvider : CustomKeyDef { override val wireName = "active_provider" }
    data object ActiveModel : CustomKeyDef { override val wireName = "active_model" }
    data object EndpointKind : CustomKeyDef { override val wireName = "endpoint_kind" }
    data object LlmConfigsN : CustomKeyDef { override val wireName = "llm_configs_n" }
    data object McpServersN : CustomKeyDef { override val wireName = "mcp_servers_n" }
    data object SkillsN : CustomKeyDef { override val wireName = "skills_n" }
    data object PyToolsN : CustomKeyDef { override val wireName = "py_tools_n" }
    data object MemoriesN : CustomKeyDef { override val wireName = "memories_n" }
    data object ExecRulesN : CustomKeyDef { override val wireName = "exec_rules_n" }
    data object MaskRulesN : CustomKeyDef { override val wireName = "mask_rules_n" }
    data object TakeoverRulesN : CustomKeyDef { override val wireName = "takeover_rules_n" }
    data object QuickPromptsN : CustomKeyDef { override val wireName = "quick_prompts_n" }
    data object TextActionsN : CustomKeyDef { override val wireName = "text_actions_n" }
    data object PhoneUseConsent : CustomKeyDef { override val wireName = "phone_use_consent" }
    data object AccessibilityOn : CustomKeyDef { override val wireName = "accessibility_on" }
    data object ShizukuReady : CustomKeyDef { override val wireName = "shizuku_ready" }
    data object RootReady : CustomKeyDef { override val wireName = "root_ready" }
    data object McpServiceOn : CustomKeyDef { override val wireName = "mcp_service_on" }
    data object FloatingBallOn : CustomKeyDef { override val wireName = "floating_ball_on" }
    data object TakeoverIsolated : CustomKeyDef { override val wireName = "takeover_isolated" }
    data object ToolScreenOn : CustomKeyDef { override val wireName = "tool_screen_on" }
    data object ToolDevOn : CustomKeyDef { override val wireName = "tool_dev_on" }
    data object CompactionPct : CustomKeyDef { override val wireName = "compaction_pct" }
    data object RepetitionSens : CustomKeyDef { override val wireName = "repetition_sens" }
    data object CodemodeOn : CustomKeyDef { override val wireName = "codemode_on" }
    data object AppPatchSuitesN : CustomKeyDef { override val wireName = "app_patch_suites_n" }

    data object UserCohort : CustomKeyDef { override val wireName = "user_cohort" }
    data object MaxTurnTools : CustomKeyDef { override val wireName = "max_turn_tools" }
}

sealed interface CustomValue {
    data class Str(val value: String) : CustomValue
    data class Num(val value: Int) : CustomValue
    data class Bool(val value: Boolean) : CustomValue
}
