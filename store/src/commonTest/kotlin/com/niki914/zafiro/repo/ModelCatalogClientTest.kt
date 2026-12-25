// WHY: 保护远端模型目录的鉴权头构建、HTTP 失败分类与多厂商 JSON 解析不静默损坏
package com.niki914.zafiro.repo

import com.niki914.okia.transport.HttpEngine
import com.niki914.okia.transport.HttpRequest
import com.niki914.okia.transport.HttpResponse
import com.niki914.okia.transport.StreamResponse
import com.niki914.zafiro.settings.model.LlmProtocol
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class ModelCatalogClientTest {

    @Test
    fun buildHeadersUsesAnthropicAuthHeadersForAnthropicProtocol() {
        val headers = ModelCatalogClient.buildHeaders(
            apiKey = " sk-ant \n",
            protocol = LlmProtocol.AnthropicMessages,
        )
        assertEquals("sk-ant", headers["x-api-key"])
        assertEquals("2023-06-01", headers["anthropic-version"])
        assertEquals(null, headers["Authorization"])
    }

    @Test
    fun buildHeadersUsesBearerAndAllowsCaseInsensitiveCustomOverride() {
        val headers = ModelCatalogClient.buildHeaders(
            apiKey = "sk-openai",
            protocol = LlmProtocol.OpenAiResponses,
            extraHeaders = mapOf("authorization" to "Custom token", "X-Org" to "team-1"),
        )
        assertEquals("Custom token", headers["authorization"])
        assertEquals(null, headers["Authorization"])
        assertEquals("team-1", headers["X-Org"])
    }

    @Test
    fun parseCatalogExtractsSortedDistinctIdsAndSurvivesMalformedJson() {
        val body = """{"data":[{"id":"gpt-b"},{"id":"gpt-a"},{"id":"gpt-b"},{"id":"  "}]}"""
        assertEquals(listOf("gpt-a", "gpt-b"), ModelCatalogClient.parseModelIds(body))
        assertEquals(emptyList(), ModelCatalogClient.parseModelIds("""{"object":"list"}"""))
        assertEquals(emptyList(), ModelCatalogClient.parseModelIds("not json"))
    }

    @Test
    fun parseCatalogFactsFollowsProbePriorityAndDropsInvalidEntries() {
        val body = """
            {
              "data": [
                {"id": "deepseek-chat", "context_window": 1048576, "max_output_tokens": 393216},
                {"id": "openai/gpt-4o", "top_provider": {"context_length": 128000, "max_completion_tokens": 16384}},
                {"id": "id-only"},
                {"id": "non-positive", "context_length": 0, "max_tokens": -5}
              ]
            }
        """.trimIndent()
        val facts = ModelCatalogClient.parseCatalogFacts(body)
        assertEquals(
            mapOf(
                "deepseek-chat" to CloudModelFacts(windowTokens = 1_048_576L, maxOutputTokens = 393_216L),
                "openai/gpt-4o" to CloudModelFacts(windowTokens = 128_000L, maxOutputTokens = 16_384L),
            ),
            facts,
        )
    }

    @Test
    fun fetchSendsGetRequestAndParsesCatalog() = runTest {
        var captured: HttpRequest? = null
        val okEngine = FakeUnaryHttpEngine { req ->
            captured = req
            HttpResponse(
                statusCode = 200,
                headers = emptyMap(),
                body = """{"data":[{"id":"gpt-5","context_window":200000}]}""".encodeToByteArray(),
            )
        }

        val catalog = ModelCatalogClient.fetch(
            httpEngine = okEngine,
            modelsUrl = "https://api.openai.com/v1/models",
            apiKey = "sk-test",
            protocol = LlmProtocol.OpenAiResponses,
        )
        assertEquals("GET", captured?.method)
        assertEquals(listOf("gpt-5"), catalog.ids)
        assertEquals(CloudModelFacts(windowTokens = 200_000L), catalog.facts["gpt-5"])
    }

    @Test
    fun fetchThrowsOnNon2xxStatusOrNetworkError() = runTest {
        val httpErrorEngine = FakeUnaryHttpEngine {
            HttpResponse(statusCode = 401, headers = emptyMap(), body = "unauthorized".encodeToByteArray())
        }
        assertFailsWith<IllegalStateException> {
            ModelCatalogClient.fetch(
                httpErrorEngine,
                "https://api.openai.com/v1/models",
                "bad",
                LlmProtocol.OpenAiResponses,
            )
        }

        val networkErrorEngine = FakeUnaryHttpEngine {
            HttpResponse(statusCode = null, headers = emptyMap(), body = null)
        }
        assertFailsWith<IllegalStateException> {
            ModelCatalogClient.fetch(
                networkErrorEngine,
                "https://api.openai.com/v1/models",
                "sk",
                LlmProtocol.OpenAiResponses,
            )
        }
    }

    private class FakeUnaryHttpEngine(
        private val handler: suspend (HttpRequest) -> HttpResponse,
    ) : HttpEngine {
        override suspend fun stream(request: HttpRequest): StreamResponse {
            error("stream not used in catalog test")
        }

        override suspend fun unary(request: HttpRequest): HttpResponse = handler(request)

        override fun close() = Unit
    }
}
