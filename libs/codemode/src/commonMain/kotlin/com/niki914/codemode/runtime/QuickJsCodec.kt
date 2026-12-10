package com.niki914.codemode.runtime

import com.dokar.quickjs.QuickJsException
import com.niki914.codemode.CodeModeCall
import com.niki914.codemode.CodeModeError
import com.niki914.codemode.CodeModeErrorKind
import com.niki914.codemode.CodeModeOutputItem
import com.niki914.codemode.CodeModeResult
import com.niki914.codemode.CodeModeSandboxConfig
import com.niki914.codemode.CodeModeStoreWrites
import com.niki914.codemode.CodeModeTool
import com.niki914.codemode.internal.runCatchingCancellable
import com.niki914.codemode.toCodemodeIdentifier
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

internal class QuickJsCodec(
    private val json: Json = Json,
) {
    fun buildInitJson(
        tools: List<CodeModeTool>,
        globals: List<CodeModeTool>,
        store: Map<String, JsonElement>,
        config: CodeModeSandboxConfig,
    ): String {
        val payload = buildJsonObject {
            put(
                "tools",
                JsonArray(
                    tools.map { tool ->
                        buildJsonObject {
                            put("name", tool.name)
                            put("jsName", toCodemodeIdentifier(tool.name))
                            put("description", tool.description ?: "")
                        }
                    },
                ),
            )
            put(
                "globals",
                JsonArray(
                    globals.map { global ->
                        buildJsonObject {
                            put("name", global.name)
                            put("spread", global.spread)
                        }
                    },
                ),
            )
            put(
                "store",
                buildJsonObject {
                    for ((key, value) in store) {
                        put(key, json.encodeToString(JsonElement.serializer(), value))
                    }
                },
            )
            put(
                "limits",
                buildJsonObject {
                    put("maxOutputChars", config.maxOutputChars)
                    put("maxOutputItems", config.maxOutputItems)
                    put("maxStoreValueChars", config.maxStoreValueChars)
                    put("maxStoreTotalChars", config.maxStoreTotalChars)
                },
            )
        }
        return json.encodeToString(JsonObject.serializer(), payload)
    }

    fun encodeSuccessOutcome(value: JsonElement?): String {
        val obj = buildJsonObject {
            put("ok", true)
            if (value != null) {
                put("hasValue", true)
                put("value", value)
            } else {
                put("hasValue", false)
            }
        }
        return json.encodeToString(JsonObject.serializer(), obj)
    }

    fun encodeErrorOutcome(message: String, properties: JsonObject?): String {
        val obj = buildJsonObject {
            put("ok", false)
            put("message", message)
            if (properties != null) {
                put("properties", properties)
            }
        }
        return json.encodeToString(JsonObject.serializer(), obj)
    }

    fun buildSuccessResult(
        valueJson: String?,
        writesJson: String,
        output: List<CodeModeOutputItem>,
        calls: List<CodeModeCall>,
    ): CodeModeResult {
        val value = if (valueJson == null) {
            null
        } else {
            runCatchingCancellable { json.parseToJsonElement(valueJson) }.getOrElse {
                return sandboxBridgeFailure("return value is not valid JSON", output, calls)
            }
        }
        val writes = parseStoreWrites(writesJson)
            ?: return sandboxBridgeFailure("store writes are malformed", output, calls)
        return CodeModeResult.Success(
            value = value,
            output = output,
            calls = calls,
            storeWrites = writes,
        )
    }

    fun buildScriptFailureResult(
        errorJson: String,
        output: List<CodeModeOutputItem>,
        calls: List<CodeModeCall>,
    ): CodeModeResult {
        val parsed = runCatchingCancellable { json.parseToJsonElement(errorJson) }.getOrNull() as? JsonObject
            ?: return sandboxBridgeFailure("script error is malformed", output, calls)
        val message = (parsed["message"] as? JsonPrimitive)?.takeIf { it.isString }?.content
            ?: return sandboxBridgeFailure("script error is missing message", output, calls)
        val name = (parsed["name"] as? JsonPrimitive)?.takeIf { it.isString }?.content
        val stack = (parsed["stack"] as? JsonPrimitive)?.takeIf { it.isString }?.content
        return CodeModeResult.Failure(
            error = CodeModeError(
                kind = CodeModeErrorKind.SCRIPT,
                message = message,
                name = name,
                stack = stack,
            ),
            output = output,
            calls = calls,
        )
    }

    fun parseQuickJsException(e: QuickJsException): CodeModeError {
        val rawMessage = e.message?.trim().orEmpty().ifEmpty { "JavaScript execution error" }
        val colonIndex = rawMessage.indexOf(':')
        val parsedName = if (colonIndex > 0) {
            val candidate = rawMessage.substring(0, colonIndex).trim()
            if (candidate.endsWith("Error")) candidate else null
        } else {
            null
        }
        val cleanMessage = if (parsedName != null) {
            rawMessage.substring(colonIndex + 1).trim()
        } else {
            rawMessage
        }
        val cleanStack = e.stack
            ?.lines()
            ?.filter { it.isNotBlank() && !it.contains(PreludeSource.PRELUDE_FILENAME) }
            ?.takeIf { it.isNotEmpty() }
            ?.let { lines ->
                val head = if (parsedName != null) "$parsedName: $cleanMessage" else cleanMessage
                (listOf(head) + lines).joinToString("\n")
            }
        return CodeModeError(
            kind = CodeModeErrorKind.SCRIPT,
            message = cleanMessage,
            name = parsedName,
            stack = cleanStack,
        )
    }

    private fun parseStoreWrites(writesJson: String): CodeModeStoreWrites? {
        val array = runCatchingCancellable { json.parseToJsonElement(writesJson) }.getOrNull() as? JsonArray
            ?: return null
        val setMap = linkedMapOf<String, JsonElement>()
        val deleteList = mutableListOf<String>()
        for (entryElement in array) {
            val entry = entryElement as? JsonArray ?: return null
            if (entry.size !in 1..2) return null
            val keyPrimitive = entry[0] as? JsonPrimitive ?: return null
            if (!keyPrimitive.isString) return null
            val key = keyPrimitive.content
            if (entry.size == 1) {
                deleteList.add(key)
            } else {
                val rawValue = (entry[1] as? JsonPrimitive)?.takeIf { it.isString }?.content ?: return null
                val value = runCatchingCancellable { json.parseToJsonElement(rawValue) }.getOrNull() ?: return null
                setMap[key] = value
            }
        }
        return CodeModeStoreWrites(set = setMap, delete = deleteList)
    }

    private fun sandboxBridgeFailure(
        detail: String,
        output: List<CodeModeOutputItem>,
        calls: List<CodeModeCall>,
    ): CodeModeResult.Failure {
        return CodeModeResult.Failure(
            error = CodeModeError(
                kind = CodeModeErrorKind.SANDBOX,
                message = "Sandbox bridge broken: $detail",
            ),
            output = output,
            calls = calls,
        )
    }
}
