package com.niki914.okia.protocol

interface Compat {

    val id: String

    val defaultEndpoint: String?

    val maxTokensField: MaxTokensField

    val thinkingFormat: ThinkingFormat

    val supportsReasoningEffort: Boolean

    val requiresThinkingAsText: Boolean

    val requiresReasoningContentOnAssistantMessages: Boolean

    val requiresAssistantAfterToolResult: Boolean

    val requiresToolResultName: Boolean

    // WHY: Gemini 3 requires extra_content.google.thought_signature replayed on assistant tool_calls (400 if missing); non-Google providers reject unknown fields.
    val replaysToolCallSignature: Boolean get() = false

    val supportsUsageInStreaming: Boolean

    val supportsFinishReason: Boolean

    val retryableStatusCodes: Set<Int>

    // WHY: extra provider-specific header names redacted in HttpRequest.toString() beyond generic substring matching.
    val sensitiveHeaderNames: Set<String> get() = emptySet()
}

enum class MaxTokensField {
    MaxTokens,
    MaxCompletionTokens
}

enum class ThinkingFormat {
    ReasoningContent,
    ReasoningEffort,
    ChatTemplate,
    ThinkingBlocks,
}

class DeepSeekCompat : Compat {
    override val id: String = "deepseek"
    override val defaultEndpoint: String? = "https://api.deepseek.com/chat/completions"
    override val maxTokensField: MaxTokensField = MaxTokensField.MaxTokens
    override val thinkingFormat: ThinkingFormat = ThinkingFormat.ReasoningContent
    override val supportsReasoningEffort: Boolean = true
    override val requiresThinkingAsText: Boolean = false
    override val requiresReasoningContentOnAssistantMessages: Boolean = true
    override val requiresAssistantAfterToolResult: Boolean = false
    override val requiresToolResultName: Boolean = false
    override val supportsUsageInStreaming: Boolean = true
    override val supportsFinishReason: Boolean = true
    override val retryableStatusCodes: Set<Int> = setOf(408, 409, 429) + (500..599).toSet()
}

open class OpenAIChatCompletionCompat : Compat {
    override val id: String = "openai"
    override val defaultEndpoint: String? = "https://api.openai.com/v1/chat/completions"
    override val maxTokensField: MaxTokensField = MaxTokensField.MaxCompletionTokens
    override val thinkingFormat: ThinkingFormat = ThinkingFormat.ReasoningEffort
    override val supportsReasoningEffort: Boolean = true
    override val requiresThinkingAsText: Boolean = true
    override val requiresReasoningContentOnAssistantMessages: Boolean = false
    override val requiresAssistantAfterToolResult: Boolean = false
    override val requiresToolResultName: Boolean = false
    override val supportsUsageInStreaming: Boolean = true
    override val supportsFinishReason: Boolean = true
    override val retryableStatusCodes: Set<Int> = setOf(408, 409, 429) + (500..599).toSet()
}

// WHY: Gemini 3 attaches extra_content.google.thought_signature only to the first parallel tool call (per-call storage, not broadcast to siblings).
class GoogleOpenAiCompat : OpenAIChatCompletionCompat() {
    override val id: String = "google-openai"
    override val defaultEndpoint: String? =
        "https://generativelanguage.googleapis.com/v1beta/openai/chat/completions"
    override val replaysToolCallSignature: Boolean = true
}

class OpenAIResponsesCompat : Compat {
    override val id: String = "openai-responses"
    override val defaultEndpoint: String? = "https://api.openai.com/v1/responses"
    override val maxTokensField: MaxTokensField = MaxTokensField.MaxCompletionTokens
    override val thinkingFormat: ThinkingFormat = ThinkingFormat.ReasoningEffort
    override val supportsReasoningEffort: Boolean = true
    override val requiresThinkingAsText: Boolean = true
    override val requiresReasoningContentOnAssistantMessages: Boolean = false
    override val requiresAssistantAfterToolResult: Boolean = false
    override val requiresToolResultName: Boolean = false
    override val supportsUsageInStreaming: Boolean = true
    override val supportsFinishReason: Boolean = true
    override val retryableStatusCodes: Set<Int> = setOf(408, 409, 429) + (500..599).toSet()
}

class AnthropicMessagesCompat : Compat {
    override val id: String = "anthropic"
    override val defaultEndpoint: String? = "https://api.anthropic.com/v1/messages"
    override val maxTokensField: MaxTokensField = MaxTokensField.MaxTokens
    override val thinkingFormat: ThinkingFormat = ThinkingFormat.ThinkingBlocks
    override val supportsReasoningEffort: Boolean = false
    override val requiresThinkingAsText: Boolean = false
    override val requiresReasoningContentOnAssistantMessages: Boolean = false
    override val requiresAssistantAfterToolResult: Boolean = true
    override val requiresToolResultName: Boolean = false
    override val supportsUsageInStreaming: Boolean = true
    override val supportsFinishReason: Boolean = true
    override val retryableStatusCodes: Set<Int> = setOf(408, 409, 429) + (500..599).toSet()
}

