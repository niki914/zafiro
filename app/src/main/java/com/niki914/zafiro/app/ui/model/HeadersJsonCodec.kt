package com.niki914.zafiro.app.ui.model

import androidx.annotation.StringRes
import com.niki914.zafiro.api.util.tryOrNull
import com.niki914.zafiro.app.R
import com.niki914.zafiro.repo.LlmConfigSanitizer
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

internal sealed interface HeadersParseResult {
    data class Success(val headers: Map<String, String>) : HeadersParseResult
    data class Error(@param:StringRes val messageResId: Int) : HeadersParseResult
}

internal object HeadersJsonCodec {
    fun parse(input: String, validateHttpChars: Boolean = false): HeadersParseResult {
        if (input.isBlank()) {
            return HeadersParseResult.Success(emptyMap())
        }
        val element = tryOrNull { Json.parseToJsonElement(input) }
            ?: return HeadersParseResult.Error(R.string.mcp_error_headers_invalid_json)
        val jsonObject = element as? JsonObject
            ?: return HeadersParseResult.Error(R.string.mcp_error_headers_not_object)
        val headers = linkedMapOf<String, String>()
        for ((rawKey, value) in jsonObject) {
            if (rawKey.isBlank()) {
                return HeadersParseResult.Error(R.string.mcp_error_headers_empty_key)
            }
            val primitive = value as? JsonPrimitive
                ?: return HeadersParseResult.Error(R.string.mcp_error_headers_non_string)
            if (!primitive.isString) {
                return HeadersParseResult.Error(R.string.mcp_error_headers_non_string)
            }
            val content = primitive.contentOrNull
                ?: return HeadersParseResult.Error(R.string.mcp_error_headers_non_string)
            if (validateHttpChars) {
                val trimmedKey = rawKey.trim()
                if (!LlmConfigSanitizer.isValidHeaderName(trimmedKey) ||
                    !LlmConfigSanitizer.isValidHeaderValue(content.trim())
                ) {
                    return HeadersParseResult.Error(R.string.ui_settings_configure_error_headers_invalid_chars)
                }
                headers[trimmedKey] = content.trim()
            } else {
                headers[rawKey] = content
            }
        }
        return HeadersParseResult.Success(headers.toSortedMap())
    }

    fun format(headers: Map<String, String>): String {
        if (headers.isEmpty()) return ""
        val normalizedEntries = headers.toSortedMap().entries.toList()
        return buildString {
            appendLine("{")
            normalizedEntries.forEachIndexed { index, (key, value) ->
                append("  ")
                append(JsonPrimitive(key).toString())
                append(": ")
                append(JsonPrimitive(value).toString())
                if (index != normalizedEntries.lastIndex) {
                    append(',')
                }
                appendLine()
            }
            append('}')
        }
    }
}
