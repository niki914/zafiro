package com.niki914.codemode

import com.niki914.codemode.internal.runCatchingCancellable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject

const val CODEMODE_OPTIONS_PREFIX = "// @options:"

private val SUPPORTED_OPTION_FIELDS = setOf("max_output_tokens", "timeout_ms")
private const val SUPPORTED_OPTION_FIELDS_TEXT = "`max_output_tokens` and `timeout_ms`"

data class CodeModeSourceOptions(
    val maxOutputTokens: Int? = null,
    val timeoutMs: Int? = null,
)

data class ParsedCodeModeSource(
    val code: String,
    val options: CodeModeSourceOptions,
)

class CodeModeSourceError(message: String) : IllegalArgumentException(message)

fun toCodemodeIdentifier(name: String): String {
    if (name.isEmpty()) return "_"
    val builder = StringBuilder(name.length)
    for (ch in name) {
        val valid = if (builder.isEmpty()) {
            ch in 'A'..'Z' || ch in 'a'..'z' || ch == '_' || ch == '$'
        } else {
            ch in 'A'..'Z' || ch in 'a'..'z' || ch in '0'..'9' || ch == '_' || ch == '$'
        }
        builder.append(if (valid) ch else '_')
    }
    return if (builder.isEmpty()) "_" else builder.toString()
}

fun parseCodemodeSource(input: String): ParsedCodeModeSource {
    if (input.isBlank()) {
        throw CodeModeSourceError(
            "Expected JavaScript source text (non-empty). Provide JS only, optionally with a first line `// @options: {\"max_output_tokens\": 1000}`.",
        )
    }
    val lines = input.split('\n')
    val misplacedIndex = lines.withIndex().indexOfFirst { (index, line) ->
        index > 0 && line.trimStart().startsWith(CODEMODE_OPTIONS_PREFIX)
    }
    if (misplacedIndex != -1) {
        throw CodeModeSourceError(
            "The $CODEMODE_OPTIONS_PREFIX line must be the first line of the input; found one on line ${misplacedIndex + 1}",
        )
    }
    val newlineIndex = input.indexOf('\n')
    val firstLine = lines[0].removeSuffix("\r")
    val trimmed = firstLine.trimStart()
    if (!trimmed.startsWith(CODEMODE_OPTIONS_PREFIX)) {
        return ParsedCodeModeSource(code = input, options = CodeModeSourceOptions())
    }
    val code = if (newlineIndex == -1) "" else input.substring(newlineIndex)
    if (code.isBlank()) {
        throw CodeModeSourceError("The @options line must be followed by JavaScript source on subsequent lines")
    }
    val directive = trimmed.substring(CODEMODE_OPTIONS_PREFIX.length).trim()
    return ParsedCodeModeSource(code = code, options = parseDirectiveOptions(directive))
}

private fun parseDirectiveOptions(directive: String): CodeModeSourceOptions {
    if (directive.isEmpty()) {
        throw CodeModeSourceError("@options must be a JSON object with supported fields $SUPPORTED_OPTION_FIELDS_TEXT")
    }
    val parsed = runCatchingCancellable { Json.parseToJsonElement(directive) }.getOrElse { error ->
        throw CodeModeSourceError(
            "@options must be valid JSON with supported fields $SUPPORTED_OPTION_FIELDS_TEXT: ${error.message}",
        )
    }
    val fields = (parsed as? JsonObject)?.jsonObject
        ?: throw CodeModeSourceError("@options must be a JSON object with supported fields $SUPPORTED_OPTION_FIELDS_TEXT")
    for (key in fields.keys) {
        if (key !in SUPPORTED_OPTION_FIELDS) {
            throw CodeModeSourceError("@options only supports $SUPPORTED_OPTION_FIELDS_TEXT; got `$key`")
        }
    }
    val maxOutputTokens = fields["max_output_tokens"]?.let { element ->
        val num = parseNonNegativeInt(element)
            ?: throw CodeModeSourceError("@options field `max_output_tokens` must be a non-negative safe integer")
        num
    }
    val timeoutMs = fields["timeout_ms"]?.let { element ->
        val num = parseNonNegativeInt(element)
        if (num == null || num == 0) {
            throw CodeModeSourceError("@options field `timeout_ms` must be a positive integer up to ${Int.MAX_VALUE}")
        }
        num
    }
    return CodeModeSourceOptions(maxOutputTokens = maxOutputTokens, timeoutMs = timeoutMs)
}

private fun parseNonNegativeInt(element: JsonElement): Int? {
    val primitive = element as? JsonPrimitive ?: return null
    if (primitive.isString) return null
    val content = primitive.content
    val parsedLong = content.toLongOrNull() ?: return null
    if (parsedLong < 0L || parsedLong > Int.MAX_VALUE.toLong()) return null
    return parsedLong.toInt()
}
