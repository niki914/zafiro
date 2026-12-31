package com.niki914.zafiro.chat.agentic.js

import com.niki914.okia.transport.HttpEngine
import com.niki914.okia.transport.HttpRequest
import com.niki914.okia.transport.HttpTimeouts
import com.niki914.zafiro.api.util.runCatchingCancellable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put

internal class JsHttpHostBridge(
    private val httpEngineProvider: () -> HttpEngine,
    private val json: Json = Json,
) {
    suspend fun fetch(
        rawUrl: String?,
        optionsJson: String?,
        scriptTimeoutMs: Long,
    ): String {
        return runCatchingCancellable {
            val url = rawUrl?.trim().orEmpty()
            val lower = url.lowercase()
            if (!lower.startsWith("http://") && !lower.startsWith("https://")) {
                throw IllegalArgumentException(
                    "Unsupported URL scheme: only http:// and https:// URLs are allowed",
                )
            }

            val options = parseOptions(optionsJson)
            val method = options.stringOrNull("method")?.trim()?.takeIf { it.isNotEmpty() }
                ?.uppercase() ?: "GET"
            val headers = options.headersMap("headers")
            val body = options.stringOrNull("body")
            val requestedTimeout = (options?.get("timeoutMs") as? JsonPrimitive)?.longOrNull
            val effectiveTimeout = minOf(
                requestedTimeout ?: scriptTimeoutMs,
                scriptTimeoutMs,
            ).coerceIn(MIN_TIMEOUT_MS, MAX_TIMEOUT_MS)

            val request = HttpRequest(
                url = url,
                method = method,
                headers = headers,
                body = body,
                timeouts = HttpTimeouts(
                    connectMs = effectiveTimeout,
                    readMs = effectiveTimeout,
                    writeMs = effectiveTimeout,
                ),
                maxResponseBytes = DEFAULT_MAX_RESPONSE_BYTES,
            )

            val response = httpEngineProvider().unary(request)
            val statusCode = response.statusCode
            val errorMessage = response.errorMessage
            if (errorMessage != null || statusCode == null) {
                throw IllegalStateException(errorMessage ?: "HTTP request failed")
            }

            val bodyText = response.body?.decodeToString().orEmpty()
            val payload = buildJsonObject {
                put("status", statusCode)
                put("ok", statusCode in 200..299)
                put(
                    "headers",
                    buildJsonObject {
                        for ((key, value) in response.headers) {
                            put(key, value)
                        }
                    },
                )
                put("bodyText", bodyText)
            }
            encodeOk(payload)
        }.getOrElse { error ->
            encodeError(error.message ?: error::class.simpleName ?: "HTTP request failed")
        }
    }

    private fun parseOptions(optionsJson: String?): JsonObject? {
        if (optionsJson.isNullOrBlank()) return null
        val element = json.parseToJsonElement(optionsJson)
        if (element is JsonNull) return null
        return element as? JsonObject
            ?: throw IllegalArgumentException("fetch options must be an object")
    }

    private fun JsonObject?.stringOrNull(key: String): String? {
        val element = this?.get(key) ?: return null
        if (element is JsonNull) return null
        val primitive = element as? JsonPrimitive
            ?: throw IllegalArgumentException("fetch option '$key' must be a string")
        return primitive.content
    }

    private fun JsonObject?.headersMap(key: String): Map<String, String> {
        val element = this?.get(key) ?: return emptyMap()
        if (element is JsonNull) return emptyMap()
        val obj = element as? JsonObject
            ?: throw IllegalArgumentException("fetch option '$key' must be an object")
        val map = linkedMapOf<String, String>()
        for ((headerKey, value) in obj) {
            if (value is JsonNull) continue
            val primitive = value as? JsonPrimitive
                ?: throw IllegalArgumentException("Header '$headerKey' must be a string")
            map[headerKey] = primitive.content
        }
        return map
    }

    private fun encodeOk(value: JsonObject): String {
        val envelope = buildJsonObject {
            put("ok", true)
            put("value", value)
        }
        return json.encodeToString(JsonObject.serializer(), envelope)
    }

    private fun encodeError(message: String): String {
        val envelope = buildJsonObject {
            put("ok", false)
            put("message", message)
        }
        return json.encodeToString(JsonObject.serializer(), envelope)
    }

    companion object {
        const val DEFAULT_MAX_RESPONSE_BYTES = 5L * 1024L * 1024L
        private const val MIN_TIMEOUT_MS = 1_000L
        private const val MAX_TIMEOUT_MS = 120_000L
    }
}
