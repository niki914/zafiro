package com.niki914.zafiro.repo

import com.niki914.zafiro.settings.model.LlmProtocol

object EndpointInference {

    private val KNOWN_API_TAILS = listOf("/chat/completions", "/responses", "/messages")

    private val VERSION_SEGMENT = Regex("""^v\d+[a-z]*$""")

    private fun isDeepSeekHost(endpoint: String): Boolean {
        val host = endpoint.substringAfter("://").substringBefore('/').lowercase()
        return host == "api.deepseek.com" || host.endsWith(".deepseek.com")
    }

    private fun deepSeekBaseOf(endpoint: String): String {
        val scheme = if (endpoint.startsWith("http://")) "http://" else "https://"
        val afterScheme = endpoint.substringAfter("://", endpoint)
        val host = afterScheme.substringBefore('/')
        return "$scheme$host"
    }

    private fun apiTailOf(protocol: LlmProtocol): String = when (protocol) {
        LlmProtocol.OpenAiChatCompletions, LlmProtocol.DeepSeek, LlmProtocol.GoogleOpenAi ->
            "/chat/completions"

        LlmProtocol.OpenAiResponses -> "/responses"
        LlmProtocol.AnthropicMessages -> "/messages"
    }

    fun endpointMatchesProtocol(endpoint: String, protocol: LlmProtocol): Boolean {
        val e = LlmConfigSanitizer.sanitizeEndpoint(endpoint)
        if (e.isBlank()) return false
        if (isDeepSeekHost(e)) {
            return when (protocol) {
                LlmProtocol.OpenAiChatCompletions, LlmProtocol.DeepSeek, LlmProtocol.GoogleOpenAi ->
                    e.endsWith("/chat/completions")

                LlmProtocol.OpenAiResponses -> e.endsWith("/responses")
                LlmProtocol.AnthropicMessages -> e.endsWith("/anthropic/v1/messages")
            }
        }
        return when (protocol) {
            LlmProtocol.OpenAiChatCompletions, LlmProtocol.DeepSeek, LlmProtocol.GoogleOpenAi ->
                e.endsWith("/chat/completions")

            LlmProtocol.OpenAiResponses -> e.endsWith("/responses")
            LlmProtocol.AnthropicMessages -> e.endsWith("/v1/messages")
        }
    }

    // WHY: Anthropic wire format requires /v1 (DeepSeek uses /anthropic/v1/messages); version segments are preserved while replacing only the API tail.
    fun replaceSuffix(currentEndpoint: String, protocol: LlmProtocol): String {
        val e = LlmConfigSanitizer.sanitizeEndpoint(currentEndpoint)
        if (e.isBlank()) return e
        if (isDeepSeekHost(e)) {
            val base = deepSeekBaseOf(e)
            return when (protocol) {
                LlmProtocol.AnthropicMessages -> "$base/anthropic/v1/messages"
                LlmProtocol.OpenAiResponses -> "$base/responses"
                LlmProtocol.OpenAiChatCompletions, LlmProtocol.DeepSeek, LlmProtocol.GoogleOpenAi ->
                    "$base/chat/completions"
            }
        }
        val remainder = KNOWN_API_TAILS.firstOrNull { e.endsWith(it) }
            ?.let { e.removeSuffix(it) }
            ?: e
        val version = remainder.substringAfterLast('/').takeIf { it.matches(VERSION_SEGMENT) }
        val base = version?.let { remainder.removeSuffix("/$it") } ?: remainder
        return when {
            version != null -> "$base/$version${apiTailOf(protocol)}"
            protocol == LlmProtocol.AnthropicMessages -> "$base/v1/messages"
            else -> base + apiTailOf(protocol)
        }
    }

    fun modelsUrl(currentEndpoint: String, protocol: LlmProtocol): String? {
        val e = LlmConfigSanitizer.sanitizeEndpoint(currentEndpoint)
        if (e.isBlank()) return null
        if (isDeepSeekHost(e)) {
            return "${deepSeekBaseOf(e)}/models"
        }
        val remainder = KNOWN_API_TAILS.firstOrNull { e.endsWith(it) }
            ?.let { e.removeSuffix(it) }
            ?: e
        val version = remainder.substringAfterLast('/').takeIf { it.matches(VERSION_SEGMENT) }
        val base = version?.let { remainder.removeSuffix("/$it") } ?: remainder
        if (base.isBlank()) return null
        return when {
            version != null -> "$base/$version/models"
            protocol == LlmProtocol.AnthropicMessages -> "$base/v1/models"
            else -> "$base/models"
        }
    }

    // WHY: prefix matching (host + brand path) ensures preset endpoints remain recognized after protocol suffix rewrites.
    fun isPresetEndpoint(endpoint: String): Boolean {
        val e = LlmConfigSanitizer.sanitizeEndpoint(endpoint)
        if (e.isBlank()) return false
        return LlmProviderPresets.all.any { spec ->
            val prefix = presetPrefixOf(spec.officialEndpoint)
            prefix != null && e.startsWith(prefix)
        }
    }

    private fun presetPrefixOf(officialEndpoint: String): String? {
        val e = officialEndpoint.trim().trimEnd('/')
        val remainder = KNOWN_API_TAILS.firstOrNull { e.endsWith(it) }
            ?.let { e.removeSuffix(it) }
            ?: return null
        val version = remainder.substringAfterLast('/')
        return if (version.matches(VERSION_SEGMENT)) {
            remainder.removeSuffix("/$version")
        } else {
            remainder
        }
    }
}
