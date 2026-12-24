package com.niki914.store

import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

internal object JsonMutator {

    fun mutate(json: String, path: String, valueJson: String): String {
        val segments = path.split('.').map { it.trim() }.filter { it.isNotEmpty() }
        require(segments.isNotEmpty()) { "key must not be blank" }

        val root = (parseOrNull(json) as? JsonObject)?.toMutableMap() ?: mutableMapOf()
        set(root, segments, 0, valueJson)
        return JsonObject(root).toString()
    }

    private fun set(container: MutableMap<String, JsonElement>, segments: List<String>, depth: Int, valueJson: String) {
        val segment = segments[depth]
        if (depth == segments.lastIndex) {
            container[segment] = parseValue(valueJson)
        } else {
            val next = (container[segment] as? JsonObject)?.toMutableMap() ?: mutableMapOf()
            set(next, segments, depth + 1, valueJson)
            container[segment] = JsonObject(next)
        }
    }

    private fun parseOrNull(json: String): JsonElement? {
        if (json.isBlank()) return null
        return try {
            Json.parseToJsonElement(json)
        } catch (_: SerializationException) {
            null
        } catch (_: IllegalArgumentException) {
            null
        }
    }

    private fun parseValue(valueJson: String): JsonElement {
        return try {
            Json.parseToJsonElement(valueJson)
        } catch (_: SerializationException) {
            JsonPrimitive(valueJson)
        } catch (_: IllegalArgumentException) {
            JsonPrimitive(valueJson)
        }
    }
}
