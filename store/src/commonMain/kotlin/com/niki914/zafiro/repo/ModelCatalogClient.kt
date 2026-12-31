package com.niki914.zafiro.repo

import com.niki914.logging.Logger
import com.niki914.okia.transport.HttpEngine
import com.niki914.okia.transport.HttpRequest
import com.niki914.okia.transport.HttpTimeouts
import com.niki914.zafiro.api.util.runCatchingCancellable
import com.niki914.zafiro.settings.model.LlmProtocol
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull

data class CloudModelFacts(
    val windowTokens: Long? = null,
    val maxOutputTokens: Long? = null,
)

data class ModelCatalog(
    val ids: List<String>,
    val facts: Map<String, CloudModelFacts> = emptyMap(),
)

object ModelCatalogClient {
    private const val LOG_TAG = "niki914_zafiro_ModelCatalogClient"
    private const val CONNECT_TIMEOUT_MS = 10_000L
    private const val READ_TIMEOUT_MS = 15_000L
    private const val WRITE_TIMEOUT_MS = 10_000L

    private val json = Json { ignoreUnknownKeys = true }

    fun buildHeaders(
        apiKey: String,
        protocol: LlmProtocol,
        extraHeaders: Map<String, String> = emptyMap(),
    ): Map<String, String> {
        val merged = linkedMapOf<String, Pair<String, String>>()
        merged["accept"] = "Accept" to "application/json"
        val key = LlmConfigSanitizer.sanitizeApiKey(apiKey)
        if (key.isNotEmpty()) {
            if (protocol == LlmProtocol.AnthropicMessages) {
                merged["x-api-key"] = "x-api-key" to key
                merged["anthropic-version"] = "anthropic-version" to "2023-06-01"
            } else {
                merged["authorization"] = "Authorization" to "Bearer $key"
            }
        }
        LlmConfigSanitizer.sanitizeHeaders(extraHeaders).forEach { (name, value) ->
            merged[name.lowercase()] = name to value
        }
        return merged.values.toMap()
    }

    suspend fun fetch(
        httpEngine: HttpEngine,
        modelsUrl: String,
        apiKey: String,
        protocol: LlmProtocol,
        headers: Map<String, String> = emptyMap(),
    ): ModelCatalog {
        val request = HttpRequest(
            url = modelsUrl,
            method = "GET",
            headers = buildHeaders(apiKey = apiKey, protocol = protocol, extraHeaders = headers),
            body = null,
            timeouts = HttpTimeouts(
                connectMs = CONNECT_TIMEOUT_MS,
                readMs = READ_TIMEOUT_MS,
                writeMs = WRITE_TIMEOUT_MS,
            ),
        )
        val response = httpEngine.unary(request)
        val code = response.statusCode ?: run {
            Logger.w(LOG_TAG, "models network error url=$modelsUrl")
            error("models network error")
        }
        val body = response.body?.decodeToString().orEmpty()
        if (code !in 200..299) {
            Logger.w(LOG_TAG, "models failed url=$modelsUrl code=$code")
            error("models HTTP $code")
        }
        Logger.i(
            LOG_TAG,
            "models ok url=$modelsUrl bytes=${body.length} shape=${describeCatalogShape(body)}",
        )
        return parseCatalog(body)
    }

    fun parseCatalog(body: String): ModelCatalog {
        return runCatchingCancellable {
            val dataEntries = json.parseToJsonElement(body)
                .jsonObject["data"]
                ?.jsonArray
                ?.mapNotNull { it as? JsonObject }
                .orEmpty()
            val ids = dataEntries.mapNotNull { entry ->
                entry["id"]?.jsonPrimitive?.contentOrNull
                    ?.trim()
                    ?.takeIf(String::isNotBlank)
            }.distinct().sorted()
            val facts = dataEntries.mapNotNull { entry ->
                val id = entry["id"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
                if (id.isEmpty()) return@mapNotNull null
                factsOf(entry)?.let { id to it }
            }.toMap()
            ModelCatalog(ids = ids, facts = facts)
        }.getOrDefault(ModelCatalog(emptyList()))
    }

    fun describeCatalogShape(body: String, previewChars: Int = 800): String {
        return runCatchingCancellable {
            val root = json.parseToJsonElement(body).jsonObject
            val entries = root["data"]?.jsonArray ?: root["models"]?.jsonArray
            val first = entries?.firstOrNull()?.jsonObject
            "top=${root.keys} count=${entries?.size ?: -1} " +
                "firstKeys=${first?.keys} first=${first?.toString()?.take(previewChars)}"
        }.getOrElse { "unreadable(${it.message})" }
    }

    fun parseModelIds(body: String): List<String> = parseCatalog(body).ids

    // WHY: field probe order is context_window -> context_length -> max_input_tokens -> top_provider; entries missing both limits are omitted.
    fun parseCatalogFacts(body: String): Map<String, CloudModelFacts> {
        return runCatchingCancellable {
            json.parseToJsonElement(body)
                .jsonObject["data"]
                ?.jsonArray
                ?.mapNotNull { element -> element as? JsonObject }
                ?.mapNotNull { entry ->
                    val id = entry["id"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
                    if (id.isEmpty()) return@mapNotNull null
                    factsOf(entry)?.let { id to it }
                }
                ?.toMap()
                .orEmpty()
        }.getOrDefault(emptyMap())
    }

    fun factsOf(entry: JsonObject): CloudModelFacts? {
        val window = entry.positiveLong("context_window")
            ?: entry.positiveLong("context_length")
            ?: entry.positiveLong("max_input_tokens")
            ?: (entry["top_provider"] as? JsonObject)?.positiveLong("context_length")
        val maxOutput = entry.positiveLong("max_output_tokens")
            ?: entry.positiveLong("max_completion_tokens")
            ?: entry.positiveLong("max_tokens")
            ?: (entry["top_provider"] as? JsonObject)?.positiveLong("max_completion_tokens")
        if (window == null && maxOutput == null) return null
        return CloudModelFacts(windowTokens = window, maxOutputTokens = maxOutput)
    }

    private fun JsonObject.positiveLong(key: String): Long? {
        return (this[key] as? JsonPrimitive)?.longOrNull?.takeIf { it > 0L }
    }
}
