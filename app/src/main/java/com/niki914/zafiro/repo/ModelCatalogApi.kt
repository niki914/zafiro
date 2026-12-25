package com.niki914.zafiro.repo

import com.niki914.logging.Logger
import com.niki914.zafiro.settings.model.LlmProtocol
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.Request
import java.util.concurrent.TimeUnit

private const val LOG_TAG = "niki914_zafiro_ModelCatalogApi"

internal object ModelCatalogApi {
    suspend fun fetch(
        modelsUrl: String,
        apiKey: String,
        protocol: LlmProtocol,
        headers: Map<String, String> = emptyMap(),
    ): ModelCatalog = withContext(Dispatchers.IO) {
        val mergedHeaders = ModelCatalogClient.buildHeaders(
            apiKey = apiKey,
            protocol = protocol,
            extraHeaders = headers,
        )
        val request = Request.Builder()
            .url(modelsUrl)
            .get()
            .apply {
                mergedHeaders.forEach { (name, value) -> header(name, value) }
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
                "models ok url=$modelsUrl bytes=${body.length} shape=${ModelCatalogClient.describeCatalogShape(body)}",
            )
            ModelCatalogClient.parseCatalog(body)
        }
    }

    internal fun parseCatalogFacts(body: String): Map<String, CloudModelFacts> =
        ModelCatalogClient.parseCatalogFacts(body)
}
