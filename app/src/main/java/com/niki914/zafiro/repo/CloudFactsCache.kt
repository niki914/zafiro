package com.niki914.zafiro.repo

import com.niki914.logging.Logger
import com.niki914.store.StoreDescriptorRegistry
import com.niki914.zafiro.repo.SettingsJsonCodecUtils.long
import com.niki914.zafiro.repo.SettingsJsonCodecUtils.obj
import com.niki914.zafiro.repo.SettingsJsonCodecUtils.parseObject
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

private const val LOG_TAG = "niki914_zafiro_CloudFactsCache"

data class CloudModelFacts(
    val windowTokens: Long? = null,
    val maxOutputTokens: Long? = null,
)

// WHY: keyed by endpoint|model so unsaved config edits do not pollute cached provider facts.
data class ModelFactsDocument(val facts: Map<String, CloudModelFacts> = emptyMap())

data class OpenRouterCatalogDocument(
    val fetchedAtMillis: Long = 0L,
    val models: Map<String, CloudModelFacts> = emptyMap(),
)

internal object ModelFactsSettingsCodec {
    fun parse(json: String): ModelFactsDocument {
        val root = parseObject(json)
        val facts = root.obj(FACTS_KEY)
            ?.mapNotNull { (key, value) -> (value as? JsonObject)?.let { key to factsOf(it) } }
            ?.toMap()
            .orEmpty()
        return ModelFactsDocument(facts)
    }

    fun encode(document: ModelFactsDocument): String {
        return JsonObject(
            mapOf(
                FACTS_KEY to JsonObject(
                    document.facts.mapValues { (_, facts) -> encodeFacts(facts) }
                ),
            )
        ).toString()
    }

    private fun factsOf(entry: JsonObject): CloudModelFacts {
        return CloudModelFacts(
            windowTokens = entry.long(WINDOW_KEY, 0L).takeIf { it > 0L },
            maxOutputTokens = entry.long(MAX_OUTPUT_KEY, 0L).takeIf { it > 0L },
        )
    }

    private fun encodeFacts(facts: CloudModelFacts): JsonObject {
        return JsonObject(
            buildMap {
                facts.windowTokens?.let { put(WINDOW_KEY, JsonPrimitive(it)) }
                facts.maxOutputTokens?.let { put(MAX_OUTPUT_KEY, JsonPrimitive(it)) }
            }
        )
    }

    private const val FACTS_KEY = "facts"
    private const val WINDOW_KEY = "window"
    private const val MAX_OUTPUT_KEY = "max_output"
}

internal object OpenRouterCatalogSettingsCodec {
    fun parse(json: String): OpenRouterCatalogDocument {
        val root = parseObject(json)
        val models = root.obj(MODELS_KEY)
            ?.mapNotNull { (key, value) -> (value as? JsonObject)?.let { key to factsOf(it) } }
            ?.toMap()
            .orEmpty()
        return OpenRouterCatalogDocument(
            fetchedAtMillis = root.long(FETCHED_AT_KEY, 0L),
            models = models,
        )
    }

    fun encode(document: OpenRouterCatalogDocument): String {
        return JsonObject(
            mapOf(
                FETCHED_AT_KEY to JsonPrimitive(document.fetchedAtMillis),
                MODELS_KEY to JsonObject(
                    document.models.mapValues { (_, facts) -> encodeFacts(facts) }
                ),
            )
        ).toString()
    }

    private fun factsOf(entry: JsonObject): CloudModelFacts {
        return CloudModelFacts(
            windowTokens = entry.long(WINDOW_KEY, 0L).takeIf { it > 0L },
            maxOutputTokens = entry.long(MAX_OUTPUT_KEY, 0L).takeIf { it > 0L },
        )
    }

    private fun encodeFacts(facts: CloudModelFacts): JsonObject {
        return JsonObject(
            buildMap {
                facts.windowTokens?.let { put(WINDOW_KEY, JsonPrimitive(it)) }
                facts.maxOutputTokens?.let { put(MAX_OUTPUT_KEY, JsonPrimitive(it)) }
            }
        )
    }

    private const val FETCHED_AT_KEY = "fetched_at"
    private const val MODELS_KEY = "models"
    private const val WINDOW_KEY = "window"
    private const val MAX_OUTPUT_KEY = "max_output"
}

class CloudFactsApi internal constructor(
    private val repo: XRepo,
) {
    suspend fun providerFacts(endpoint: String?, model: String?): CloudModelFacts? {
        if (endpoint.isNullOrBlank() || model.isNullOrBlank()) return null
        val doc = ModelFactsSettingsCodec.parse(
            repo.readJson(StoreDescriptorRegistry.LLM_MODEL_FACTS_ID)
        )
        return doc.facts[factsKey(endpoint, model)]
    }

    suspend fun saveProviderFacts(endpoint: String, factsByModel: Map<String, CloudModelFacts>) {
        if (endpoint.isBlank() || factsByModel.isEmpty()) return
        repo.updateJson(StoreDescriptorRegistry.LLM_MODEL_FACTS_ID) { json ->
            val doc = ModelFactsSettingsCodec.parse(json)
            val merged = doc.facts.toMutableMap()
            factsByModel.forEach { (model, facts) -> merged[factsKey(endpoint, model)] = facts }
            ModelFactsSettingsCodec.encode(ModelFactsDocument(merged))
        }
    }

    suspend fun openRouter(): OpenRouterCatalogDocument {
        return OpenRouterCatalogSettingsCodec.parse(
            repo.readJson(StoreDescriptorRegistry.OPENROUTER_CATALOG_ID)
        )
    }

    suspend fun saveOpenRouter(document: OpenRouterCatalogDocument) {
        repo.writeJson(
            StoreDescriptorRegistry.OPENROUTER_CATALOG_ID,
            OpenRouterCatalogSettingsCodec.encode(document)
        )
    }

    suspend fun refreshOpenRouterIfStale(nowMillis: Long = System.currentTimeMillis()) {
        val current = openRouter()
        if (current.fetchedAtMillis > 0L &&
            nowMillis - current.fetchedAtMillis < OpenRouterCatalogApi.REFRESH_MIN_INTERVAL_MILLIS
        ) {
            Logger.d(LOG_TAG, "openrouter warm skipped freshAt=${current.fetchedAtMillis}")
            return
        }
        val fresh = runCatching { OpenRouterCatalogApi.fetch() }
            .onFailure { Logger.w(LOG_TAG, "openrouter warm failed: ${it.message}") }
            .getOrNull() ?: return
        // WHY: startup warm-up is fire-and-forget; swallow write failures to avoid crashing app.
        runCatching { saveOpenRouter(fresh) }
            .onFailure { Logger.w(LOG_TAG, "openrouter cache write failed: ${it.message}") }
        Logger.i(
            LOG_TAG,
            "openrouter warm ok models=${fresh.models.size} elapsedMs=${System.currentTimeMillis() - nowMillis}"
        )
    }

    private fun factsKey(endpoint: String, model: String): String {
        return "${endpoint.trim()}|${model.trim()}"
    }
}
