package com.niki914.zafiro.repo

import com.niki914.logging.Logger
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.Request
import java.util.concurrent.TimeUnit

private const val LOG_TAG = "niki914_zafiro_OpenRouterCatalogApi"

internal object OpenRouterCatalogApi {
    private const val CATALOG_URL = "https://openrouter.ai/api/v1/models"

    internal const val REFRESH_MIN_INTERVAL_MILLIS = 30L * 60_000L

    suspend fun fetch(): OpenRouterCatalogDocument = withContext(Dispatchers.IO) {
        val request = Request.Builder()
            .url(CATALOG_URL)
            .get()
            .header("Accept", "application/json")
            .build()
        val client = SharedHttp.client.newBuilder()
            .connectTimeout(10, TimeUnit.SECONDS)
            .readTimeout(20, TimeUnit.SECONDS)
            .build()
        client.newCall(request).execute().use { response ->
            val body = response.body?.string().orEmpty()
            if (!response.isSuccessful) {
                Logger.w(LOG_TAG, "openrouter failed code=${response.code}")
                error("openrouter HTTP ${response.code}")
            }
            // WHY: variant suffixes (:free/:batch/:extended) collapse to one key; first entry wins.
            val models = mutableMapOf<String, CloudModelFacts>()
            ModelCatalogApi.parseCatalogFacts(body).forEach { (id, facts) ->
                models.putIfAbsent(catalogKey(id), facts)
            }
            Logger.i(LOG_TAG, "openrouter ok bytes=${body.length} models=${models.size}")
            OpenRouterCatalogDocument(
                fetchedAtMillis = System.currentTimeMillis(),
                models = models,
            )
        }
    }

    internal fun normalize(modelId: String): String {
        return modelId.lowercase().filter(Char::isLetterOrDigit)
    }

    internal fun catalogKey(modelId: String): String {
        return normalize(modelId.substringBefore(':'))
    }

    internal fun match(
        models: Map<String, CloudModelFacts>,
        modelId: String,
    ): CloudModelFacts? = matchEntry(models, modelId)?.value

    internal fun matchEntry(
        models: Map<String, CloudModelFacts>,
        modelId: String,
    ): Map.Entry<String, CloudModelFacts>? {
        val full = normalize(modelId.substringBefore(':'))
        if (full.isEmpty()) return null
        models.entries.firstOrNull { it.key == full }?.let { return it }
        // WHY: bare-name suffix fallback can match another org's model with the same suffix; acceptable for fallback tier.
        val bare = normalize(modelId.substringBefore(':').substringAfterLast('/'))
        if (bare.isEmpty()) return null
        return models.entries.firstOrNull { (key, _) -> key.endsWith(bare) }
    }
}
