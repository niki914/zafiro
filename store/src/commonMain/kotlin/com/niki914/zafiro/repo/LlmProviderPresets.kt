package com.niki914.zafiro.repo

import com.niki914.zafiro.settings.model.LlmProtocol

data class LlmProviderPreset(
    val id: String,
    val brandName: String,
    val officialEndpoint: String,
    val exampleModelId: String,
    val initialModelId: String? = null,
    val allowsCustomEndpointInNewConfig: Boolean = false,
    val defaultProtocol: String,
) {
    val defaultLlmProtocol: LlmProtocol
        get() = LlmProtocol.fromWire(defaultProtocol)
}

object LlmProviderPresets {

    val anthropic: LlmProviderPreset = LlmProviderPreset(
        id = "anthropic",
        brandName = "Anthropic",
        officialEndpoint = "https://api.anthropic.com/v1/messages",
        exampleModelId = "claude-sonnet-4-6",
        allowsCustomEndpointInNewConfig = true,
        defaultProtocol = LlmProtocol.AnthropicMessages.wireId,
    )

    val openai: LlmProviderPreset = LlmProviderPreset(
        id = "openai",
        brandName = "OpenAI",
        officialEndpoint = "https://api.openai.com/v1/responses",
        exampleModelId = "gpt-5.4",
        allowsCustomEndpointInNewConfig = true,
        defaultProtocol = LlmProtocol.OpenAiResponses.wireId,
    )

    val openrouter: LlmProviderPreset = LlmProviderPreset(
        id = "openrouter",
        brandName = "OpenRouter",
        officialEndpoint = "https://openrouter.ai/api/v1/chat/completions",
        exampleModelId = "auto",
        allowsCustomEndpointInNewConfig = false,
        defaultProtocol = LlmProtocol.OpenAiChatCompletions.wireId,
    )

    // WHY: DeepSeek's /responses gateway implements the OpenAI Responses wire protocol.
    val deepseek: LlmProviderPreset = LlmProviderPreset(
        id = "deepseek",
        brandName = "DeepSeek",
        officialEndpoint = "https://api.deepseek.com/responses",
        exampleModelId = "deepseek-v4-pro",
        allowsCustomEndpointInNewConfig = false,
        defaultProtocol = LlmProtocol.OpenAiResponses.wireId,
    )

    // WHY: Google's OpenAI-compatible endpoint requires google-openai (not openai-chat-completions) to round-trip tool-call signatures.
    val google: LlmProviderPreset = LlmProviderPreset(
        id = "google",
        brandName = "Google",
        officialEndpoint = "https://generativelanguage.googleapis.com/v1beta/openai/chat/completions",
        exampleModelId = "gemini-3.5-flash",
        allowsCustomEndpointInNewConfig = true,
        defaultProtocol = LlmProtocol.GoogleOpenAi.wireId,
    )

    val kimi: LlmProviderPreset = LlmProviderPreset(
        id = "kimi",
        brandName = "Kimi",
        officialEndpoint = "https://api.moonshot.cn/v1/chat/completions",
        exampleModelId = "kimi-latest",
        allowsCustomEndpointInNewConfig = false,
        defaultProtocol = LlmProtocol.OpenAiChatCompletions.wireId,
    )

    val bailian: LlmProviderPreset = LlmProviderPreset(
        id = "bailian",
        brandName = "阿里百炼",
        officialEndpoint = "https://dashscope.aliyuncs.com/compatible-mode/v1/chat/completions",
        exampleModelId = "qwen-max",
        allowsCustomEndpointInNewConfig = false,
        defaultProtocol = LlmProtocol.OpenAiChatCompletions.wireId,
    )

    val siliconflow: LlmProviderPreset = LlmProviderPreset(
        id = "siliconflow",
        brandName = "硅基流动",
        officialEndpoint = "https://api.siliconflow.cn/v1/chat/completions",
        exampleModelId = "Qwen3-72B",
        allowsCustomEndpointInNewConfig = false,
        defaultProtocol = LlmProtocol.OpenAiChatCompletions.wireId,
    )

    val volcengine: LlmProviderPreset = LlmProviderPreset(
        id = "volcengine",
        brandName = "火山引擎",
        officialEndpoint = "https://ark.cn-beijing.volces.com/api/coding/v3/responses",
        exampleModelId = "ark-code-latest",
        initialModelId = "ark-code-latest",
        allowsCustomEndpointInNewConfig = false,
        defaultProtocol = LlmProtocol.OpenAiResponses.wireId,
    )

    val opencode: LlmProviderPreset = LlmProviderPreset(
        id = "opencode",
        brandName = "OpenCode",
        officialEndpoint = "https://opencode.ai/zen/go/v1/chat/completions",
        exampleModelId = "deepseek-v4-flash",
        allowsCustomEndpointInNewConfig = false,
        defaultProtocol = LlmProtocol.OpenAiChatCompletions.wireId,
    )

    val commandCode: LlmProviderPreset = LlmProviderPreset(
        id = "command-code",
        brandName = "Command Code",
        officialEndpoint = "https://api.commandcode.ai/provider/v1/chat/completions",
        exampleModelId = "z-ai/glm-5.3-flash",
        allowsCustomEndpointInNewConfig = false,
        defaultProtocol = LlmProtocol.OpenAiChatCompletions.wireId,
    )

    val default: LlmProviderPreset = deepseek

    val all: List<LlmProviderPreset> = listOf(
        anthropic,
        openai,
        openrouter,
        deepseek,
        google,
        kimi,
        bailian,
        siliconflow,
        volcengine,
        opencode,
        commandCode,
    )

    fun findOrNull(providerId: String?): LlmProviderPreset? {
        val target = providerId?.trim()?.takeIf(String::isNotBlank) ?: return null
        return all.firstOrNull { it.id == target }
    }

    fun find(providerId: String?): LlmProviderPreset {
        return findOrNull(providerId) ?: default
    }
}
