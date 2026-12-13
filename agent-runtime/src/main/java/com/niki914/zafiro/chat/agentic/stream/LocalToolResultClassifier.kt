package com.niki914.zafiro.chat.agentic.stream

import com.niki914.zafiro.chat.agentic.buildin.TextToolResult
import com.niki914.zafiro.chat.agentic.buildin.TextToolResultCodec
import com.niki914.zafiro.chat.agentic.stream.LocalToolResultClassifier.failureMessage
import com.niki914.zafiro.chat.agentic.stream.ParsedToolResult.Companion.TEXT_RESULT_TOOL_NAMES
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive

private fun parseJsonObject(value: String): JsonObject? {
    return runCatching { Json.parseToJsonElement(value) as? JsonObject }.getOrNull()
}

data class ParsedToolResult(
    val status: TextToolResult.Status,
    val code: String?,
    val message: String?,
    val payload: String,
    val protocol: Protocol,
) {
    enum class Protocol { TextProtocol, JsonStructured, LegacyText }

    companion object {
        private val TEXT_RESULT_TOOL_NAMES = setOf(
            "edit",
            "write",
            "app_patch",
            "execute_python",
            "load_skill",
            "screen_operation",
            "screen_operation_accessibility",
            "screen_operation_shell",
            "screens",
            "show",
            "open",
        )

        fun decode(raw: String?, toolName: String? = null): ParsedToolResult {
            val text = raw?.takeIf { it.isNotBlank() }
                ?: return ParsedToolResult(
                    status = TextToolResult.Status.Success, code = null, message = null,
                    payload = "", protocol = Protocol.LegacyText,
                )

            if (toolName in TEXT_RESULT_TOOL_NAMES) {
                val textResult = TextToolResultCodec.decode(text)
                if (textResult != null) {
                    return ParsedToolResult(
                        status = textResult.status,
                        code = textResult.code,
                        message = textResult.message,
                        payload = textResult.payload,
                        protocol = Protocol.TextProtocol,
                    )
                }
            }

            val json = parseJsonObject(text)
            if (json != null) {
                val error = json["error"] as? JsonObject
                val errorCode = error?.get("code")
                    ?.jsonPrimitive
                    ?.contentOrNull
                    ?.takeIf { it.isNotBlank() }
                if (errorCode != null) {
                    val errorMessage = error["message"]
                        ?.jsonPrimitive
                        ?.contentOrNull
                        ?.takeIf { it.isNotBlank() }
                    return ParsedToolResult(
                        status = TextToolResult.Status.Failure,
                        code = errorCode,
                        message = errorMessage ?: errorCode,
                        payload = text,
                        protocol = Protocol.JsonStructured,
                    )
                }

                val ok = json["ok"]?.jsonPrimitive?.booleanOrNull
                if (ok == false) {
                    val statusMsg = listOf("stderr", "message", "code")
                        .firstNotNullOfOrNull { key ->
                            json[key]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() }
                        }
                    return ParsedToolResult(
                        status = TextToolResult.Status.Failure,
                        code = "OK_FALSE",
                        message = statusMsg ?: "Tool returned ok=false.",
                        payload = text,
                        protocol = Protocol.JsonStructured,
                    )
                }

                val exitCode = json["exit_code"]
                    ?.jsonPrimitive
                    ?.contentOrNull
                    ?.toIntOrNull()
                if (exitCode != null && exitCode != 0) {
                    val exitMsg = listOf("stderr", "message", "code")
                        .firstNotNullOfOrNull { key ->
                            json[key]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() }
                        }
                    return ParsedToolResult(
                        status = TextToolResult.Status.Failure,
                        code = "EXIT_CODE_$exitCode",
                        message = exitMsg ?: "Command completed with non-zero exit code $exitCode.",
                        payload = text,
                        protocol = Protocol.JsonStructured,
                    )
                }

                return ParsedToolResult(
                    status = TextToolResult.Status.Success, code = null, message = null,
                    payload = text, protocol = Protocol.JsonStructured,
                )
            }

            return ParsedToolResult(
                status = TextToolResult.Status.Success, code = null, message = null,
                payload = text, protocol = Protocol.LegacyText,
            )
        }
    }
}

object LocalToolResultClassifier {
    // WHY: omits toolName so failureMessage() inspects JSON-structured errors only without text-protocol decoding.
    fun failureMessage(resultJson: String?): String? {
        val parsed = ParsedToolResult.decode(resultJson)
        return if (parsed.status == TextToolResult.Status.Failure) {
            parsed.message ?: parsed.code ?: "Tool failed."
        } else null
    }
}
