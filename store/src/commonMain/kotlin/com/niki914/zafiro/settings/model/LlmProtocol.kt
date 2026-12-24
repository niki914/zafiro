package com.niki914.zafiro.settings.model

// WHY: wireId doubles as storage key and UI label, decoupled from ProviderSpec.
enum class LlmProtocol(val wireId: String) {
    DeepSeek("deepseek"),
    OpenAiChatCompletions("openai-chat-completions"),

    // WHY: Gemini's OpenAI-compatible endpoint requires extra_content.google.thought_signature on assistant tool_calls (missing causes 400).
    GoogleOpenAi("google-openai"),
    OpenAiResponses("openai-responses"),
    AnthropicMessages("anthropic-messages");

    companion object {
        val Default = OpenAiResponses

        fun fromWire(value: String?): LlmProtocol {
            val trimmed = value?.trim().orEmpty()
            return entries.firstOrNull { it.wireId == trimmed } ?: Default
        }
    }
}
