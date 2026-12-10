package com.niki914.zafiro.repo

import com.niki914.logging.Logger
import com.niki914.zafiro.settings.model.LlmProtocol
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import okhttp3.Request
import java.util.concurrent.TimeUnit

private const val LOG_TAG = "niki914_zafiro_ModelCatalogApi"

data class ModelCatalog(
    val ids: List<String>,
    val facts: Map<String, CloudModelFacts> = emptyMap(),
)

internal object ModelCatalogApi {
    private val json = Json { ignoreUnknownKeys = true }

    suspend fun fetch(
        modelsUrl: String,
        apiKey: String,
        protocol: LlmProtocol,
        headers: Map<String, String> = emptyMap(),
    ): ModelCatalog = withContext(Dispatchers.IO) {
        val mergedHeaders = linkedMapOf<String, Pair<String, String>>()
        mergedHeaders["accept"] = "Accept" to "application/json"
        val key = LlmConfigSanitizer.sanitizeApiKey(apiKey)
        if (key.isNotEmpty()) {
            if (protocol == LlmProtocol.AnthropicMessages) {
                mergedHeaders["x-api-key"] = "x-api-key" to key
                mergedHeaders["anthropic-version"] = "anthropic-version" to "2023-06-01"
            } else {
                mergedHeaders["authorization"] = "Authorization" to "Bearer $key"
            }
        }
        LlmConfigSanitizer.sanitizeHeaders(headers).forEach { (name, value) ->
            mergedHeaders[name.lowercase()] = name to value
        }
        val request = Request.Builder()
            .url(modelsUrl)
            .get()
            .apply {
                mergedHeaders.values.forEach { (name, value) -> header(name, value) }
            }
            .build()
        // WHY: short timeouts for settings UI catalog probe; clones SharedHttp to reuse connection pool.
        val client = SharedHttp.client.newBuilder()
            .connectTimeout(10, TimeUnit.SECONDS)
            .readTimeout(15, TimeUnit.SECONDS)
            .build()
        client.newCall(request).execute().use { response ->
            val body = response.body?.string().orEmpty()
            if (!response.isSuccessful) {
                Logger.w(LOG_TAG, "models failed url=$modelsUrl code=${response.code}")
                error("models HTTP ${response.code}")
            }
            Logger.i(
                LOG_TAG,
                "models ok url=$modelsUrl bytes=${body.length} shape=${describeCatalogShape(body)}"
            )
            parseCatalog(body)
        }
    }

    internal fun parseCatalog(body: String): ModelCatalog {
        return runCatching {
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

    internal fun describeCatalogShape(body: String, previewChars: Int = 800): String {
        return runCatching {
            val root = json.parseToJsonElement(body).jsonObject
            val entries = root["data"]?.jsonArray ?: root["models"]?.jsonArray
            val first = entries?.firstOrNull()?.jsonObject
            "top=${root.keys} count=${entries?.size ?: -1} " +
                    "firstKeys=${first?.keys} first=${first?.toString()?.take(previewChars)}"
        }.getOrElse { "unreadable(${it.message})" }
    }

    internal fun parseModelIds(body: String): List<String> = parseCatalog(body).ids

    // WHY: field probe order is context_window -> context_length -> max_input_tokens -> top_provider; entries missing both limits are omitted.
    internal fun parseCatalogFacts(body: String): Map<String, CloudModelFacts> {
        return runCatching {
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

    internal fun factsOf(entry: JsonObject): CloudModelFacts? {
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
