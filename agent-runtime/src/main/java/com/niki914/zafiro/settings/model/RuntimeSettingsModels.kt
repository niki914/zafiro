package com.niki914.zafiro.settings.model

// WHY: 128k prevents truncating long replies or large tool-call arguments mid-JSON.
const val DEFAULT_MAX_TOKENS: Int = 128_000

// WHY: acts as the ring denominator when unset; oversized values delay compaction triggers.
const val DEFAULT_CONTEXT_WINDOW_TOKENS: Long = 1_000_000L

class ChatGptPlan(val configId: String, val accessToken: suspend () -> String) {
    companion object {
        const val PROVIDER = "chatgpt"
        const val ENDPOINT = "https://api.openai.com/v1/responses"
    }
}

data class RuntimeLlmConfig(
    val provider: String = "",
    val endpoint: String = "",
    val apiKey: String = "",
    val model: String = "",
    val protocol: String = "",
    val supportsImages: Boolean = false,
    val prompt: String = "",
    val proxy: String = "",
    val memoryPrompt: String = "",
    val memories: List<String> = emptyList(),
    val takeoverKeywords: List<String> = emptyList(),
    // WHY: null disables idle timeout (maps to Long.MAX_VALUE).
    val idleTimeoutSeconds: Long? = 60L,
    val retryMaxAttempts: Int = 3,
    val maxTokens: Int = DEFAULT_MAX_TOKENS,
    // WHY: values <= 0 fall back to DEFAULT_CONTEXT_WINDOW_TOKENS in gateway.
    val contextWindowTokens: Long = DEFAULT_CONTEXT_WINDOW_TOKENS,
    // WHY: empty string omits the thinking field so the provider default applies.
    val thinkingLevel: String = "",
    val repetitionSensitivity: RepetitionSensitivity = RepetitionSensitivity.DEFAULT,
    // WHY: percentage (e.g. 70 = 70%); 0 disables auto-compaction.
    val compactionThresholdPercent: Int = 70,
    val envContext: RuntimeEnvContextConfig = RuntimeEnvContextConfig(),
    val chatGptPlan: ChatGptPlan? = null,
    val headers: Map<String, String> = emptyMap(),
)

data class RuntimeEnvContextConfig(
    val enabled: Boolean = true,
    val keys: Set<String> = DEFAULT_KEYS,
    val variables: Map<String, String> = emptyMap(),
) {
    companion object {
        const val KEY_DATE = "date"
        const val KEY_TIME = "time"
        const val KEY_DEVICE = "device"
        const val KEY_VIRTUAL_DISPLAY = "virtual_display"
        val DEFAULT_KEYS = setOf(KEY_DATE, KEY_TIME, KEY_DEVICE, KEY_VIRTUAL_DISPLAY)
    }
}

enum class RuntimeAgentMemoryMode {
    Disabled,
    SharedMain,
}

data class RuntimeAgentProfile(
    val id: String,
    val name: String,
    val alias: String,
    val enabled: Boolean = true,
    val order: Int = 0,
    val memoryMode: RuntimeAgentMemoryMode = RuntimeAgentMemoryMode.SharedMain,
    val createdAt: Long = 0L,
    val updatedAt: Long = 0L,
)

data class RuntimeAgentValidation(
    val field: String,
    val message: String,
)

data class RuntimeSkillMetadata(
    val id: String,
    val name: String,
    val description: String,
    val relativePath: String,
    val absolutePath: String,
    val absoluteDir: String,
    val enabled: Boolean,
)

data class RuntimeLoadedSkill(
    val id: String,
    val name: String,
    val description: String,
    val relativePath: String,
    val absolutePath: String,
    val absoluteDir: String,
    val content: String,
    val enabled: Boolean,
)

data class RuntimeSkillValidation(
    val field: String,
    val message: String,
)

data class RuntimeMcpServer(
    val name: String,
    val url: String,
    val enabled: Boolean = true,
    val headers: Map<String, String> = emptyMap(),
)

// WHY: description and schemaJson cache reflection output and are recomputed when code changes.
data class RuntimeCustomPyTool(
    val name: String,
    val code: String,
    val description: String = "",
    val schemaJson: String = "",
    val enabled: Boolean = true,
    val timeoutMs: Long = DEFAULT_CUSTOM_PY_TOOL_TIMEOUT_MS,
) {
    companion object {
        const val DEFAULT_CUSTOM_PY_TOOL_TIMEOUT_MS: Long = 30_000L
        const val MIN_CUSTOM_PY_TOOL_TIMEOUT_MS: Long = 1_000L
        const val MAX_CUSTOM_PY_TOOL_TIMEOUT_MS: Long = 120_000L
    }
}

data class RuntimeBuiltinToolSetting(
    val name: String,
    val description: String,
    val enabled: Boolean,
)

enum class RuntimeExecutionRuleEnabledMode {
    ALWAYS,
    LOCKED_ONLY,
    DISABLED,

    // WHY: suspends for user confirmation; host paths without a confirmation UI reject.
    CONFIRM,
}

data class RuntimeExecutionRule(
    val id: String,
    val name: String,
    val enabledMode: RuntimeExecutionRuleEnabledMode,
    val patterns: List<String>,
)

enum class RuntimeTakeoverTarget {
    NATIVE_ASSISTANT,
    ZAFIRO,
}

data class RuntimeTakeoverRule(
    val id: String,
    val name: String,
    val target: RuntimeTakeoverTarget,
    val enabled: Boolean = true,
    val patterns: List<String>,
)

data class RuntimeMaskingRule(
    val id: String,
    val name: String,
    val enabled: Boolean = true,
    val kind: String = "API_KEY",
    val patterns: List<String>,
) {
    companion object {
        const val FALLBACK_KIND = "UNDEFINED"

        fun isValidKind(kind: String): Boolean {
            val trimmed = kind.trim()
            if (trimmed.isEmpty()) return false
            if (trimmed.contains("{{") || trimmed.contains("}}")) return false
            if (trimmed.contains('\n') || trimmed.contains('\r')) return false
            return true
        }

        fun sanitizeKind(kind: String): String {
            val trimmed = kind.trim()
            return if (isValidKind(trimmed)) trimmed else FALLBACK_KIND
        }
    }
}

data class RuntimeTakeoverSettings(
    val defaultTarget: RuntimeTakeoverTarget = RuntimeTakeoverTarget.ZAFIRO,
    val rules: List<RuntimeTakeoverRule> = emptyList(),
)

const val TAKEOVER_FIELD_NAME: String = "name"
const val TAKEOVER_FIELD_PATTERNS: String = "patterns"

data class RuntimeTakeoverRuleValidation(
    val field: String,
    val message: String,
)

// WHY: distinguishes user code/config errors from internal errors for UI messaging.
enum class RuntimeToolValidationOrigin {
    Code,
    Internal,
}

data class RuntimeToolValidation(
    val field: String,
    val message: String,
    val origin: RuntimeToolValidationOrigin = RuntimeToolValidationOrigin.Code,
)

// WHY: keepScreenOn only holds a CPU wake lock while Running; MCP calls do not require the screen on.
data class RuntimeMcpServiceConfig(
    val enabled: Boolean = false,
    val port: Int = DEFAULT_PORT,
    val host: String = DEFAULT_HOST,
    val bearerToken: String = "",
    val exposedTools: Set<String> = DEFAULT_EXPOSED_TOOLS,
    val keepScreenOn: Boolean = true,
) {
    fun isToolExposed(toolName: String): Boolean {
        if (toolName.startsWith("mcp__")) {
            return false
        }
        return toolName in exposedTools
    }

    companion object {
        const val DEFAULT_PORT: Int = 8791
        const val MIN_PORT: Int = 1024
        const val MAX_PORT: Int = 65535
        const val DEFAULT_HOST: String = "127.0.0.1"

        val DEFAULT_EXPOSED_TOOLS: Set<String> = setOf(
            "screen_operation",
            "open",
            "screens",
            "screenshot",
            "find_installed_apps",
            "load_skill",
            "notify",
            "view_image",
            "memory",
            "shell",
            "ssh",
        )
    }
}
