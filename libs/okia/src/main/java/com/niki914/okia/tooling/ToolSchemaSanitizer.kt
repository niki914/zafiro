package com.niki914.okia.tooling

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import com.niki914.okia.util.tryOrDefault

// WHY: strips unsafe regex patterns and backfills missing/null required arrays on object schemas for strict OpenAI-compatible relays.
internal object ToolSchemaSanitizer {

    fun sanitize(element: JsonElement): JsonElement = when (element) {
        is JsonObject -> buildJsonObject {
            val isObject = isObjectSchema(element)
            element.forEach { (key, value) ->
                if (key == "pattern" && value is JsonPrimitive && value.isString) {
                    val pattern = value.content
                    if (isSafePattern(pattern)) {
                        put(key, value)
                    }
                } else if (key == "required" && isObject) {
                    if (value is JsonArray) {
                        put(key, sanitize(value))
                    } else {
                        put(key, buildJsonArray { })
                    }
                } else {
                    put(key, sanitize(value))
                }
            }
            if (isObject && !element.containsKey("required")) {
                put("required", buildJsonArray { })
            }
        }

        is JsonArray -> buildJsonArray {
            element.forEach { add(sanitize(it)) }
        }

        else -> element
    }

    private fun isObjectSchema(element: JsonObject): Boolean {
        val type = element["type"]
        return when (type) {
            is JsonPrimitive -> type.isString && type.content == "object"
            is JsonArray -> type.any { (it as? JsonPrimitive)?.content == "object" }
            else -> false
        }
    }

    private fun isSafePattern(pattern: String): Boolean {
        // WHY: NUL bytes or escaped \0 in regex patterns are rejected with HTTP 400 by OpenAI's validator.
        if (pattern.contains("\u0000") || pattern.contains("\\0")) return false
        return tryOrDefault(false) {
            Regex(pattern)
            true
        }
    }
}
