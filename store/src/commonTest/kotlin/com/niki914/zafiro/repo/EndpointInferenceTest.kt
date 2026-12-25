// WHY: 保护协议与 Endpoint 的匹配判断、后缀改写与 /models 地址推导在特殊厂商与版本段下不写错
package com.niki914.zafiro.repo

import com.niki914.zafiro.settings.model.LlmProtocol
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class EndpointInferenceTest {

    @Test
    fun deepSeekRewritesAcrossProtocolsAndDerivesRootModelsUrl() {
        val base = "https://api.deepseek.com/responses"
        val anthropic = EndpointInference.replaceSuffix(base, LlmProtocol.AnthropicMessages)
        assertEquals("https://api.deepseek.com/anthropic/v1/messages", anthropic)
        assertTrue(EndpointInference.endpointMatchesProtocol(anthropic, LlmProtocol.AnthropicMessages))
        assertEquals(
            "https://api.deepseek.com/models",
            EndpointInference.modelsUrl(anthropic, LlmProtocol.AnthropicMessages),
        )
    }

    @Test
    fun replaceSuffixPreservesVersionSegmentAndAddsV1ForBareAnthropicRelay() {
        assertEquals(
            "https://relay.example.com/v3/chat/completions",
            EndpointInference.replaceSuffix(
                "https://relay.example.com/v3/responses",
                LlmProtocol.OpenAiChatCompletions,
            ),
        )
        assertEquals(
            "https://relay.example.com/v1/messages",
            EndpointInference.replaceSuffix(
                "https://relay.example.com/responses",
                LlmProtocol.AnthropicMessages,
            ),
        )
    }

    @Test
    fun modelsUrlPreservesVersionSegmentAndRejectsBlankInput() {
        assertEquals(
            "https://generativelanguage.googleapis.com/v1beta/openai/models",
            EndpointInference.modelsUrl(
                "https://generativelanguage.googleapis.com/v1beta/openai/chat/completions",
                LlmProtocol.GoogleOpenAi,
            ),
        )
        assertEquals(
            "https://relay.example.com/v1/models",
            EndpointInference.modelsUrl(
                "https://relay.example.com",
                LlmProtocol.AnthropicMessages,
            ),
        )
        assertNull(EndpointInference.modelsUrl("   ", LlmProtocol.OpenAiResponses))
    }

    @Test
    fun isPresetEndpointRecognizesOfficialPrefixAfterProtocolRewrite() {
        val rewritten = EndpointInference.replaceSuffix(
            LlmProviderPresets.openai.officialEndpoint,
            LlmProtocol.OpenAiChatCompletions,
        )
        assertTrue(EndpointInference.isPresetEndpoint(rewritten))
        assertFalse(EndpointInference.isPresetEndpoint("https://custom.relay.example/v1/responses"))
    }
}
