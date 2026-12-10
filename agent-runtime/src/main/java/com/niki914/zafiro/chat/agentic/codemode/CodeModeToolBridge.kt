package com.niki914.zafiro.chat.agentic.codemode

import com.niki914.codemode.CodeModeToolContext
import com.niki914.codemode.CodeModeToolException
import com.niki914.okia.message.ToolCallOutcome
import com.niki914.okia.tooling.RegisteredTool
import com.niki914.okia.tooling.ToolCallContext
import com.niki914.zafiro.chat.agentic.buildin.TextToolResultCodec
import com.niki914.zafiro.api.util.runCatchingCancellable
import com.niki914.zafiro.chat.agentic.AgentTenantContext
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

internal object CodeModeToolBridge {

    suspend fun invoke(
        registered: RegisteredTool,
        args: JsonElement?,
        callContext: CodeModeToolContext,
        tenantContext: AgentTenantContext?,
    ): JsonElement? {
        val argumentsJson = when (args) {
            null, is JsonNull -> "{}"
            else -> args.toString()
        }
        val toolCall = ToolCallContext(
            id = "codemode/${callContext.callId}",
            name = registered.descriptor.wireName,
            descriptor = registered.descriptor,
            argumentsJson = argumentsJson,
        )
        val outcome = if (tenantContext != null) {
            withContext(tenantContext) {
                registered.executor.execute(toolCall)
            }
        } else {
            registered.executor.execute(toolCall)
        }
        return when (outcome) {
            is ToolCallOutcome.Success -> {
                if (outcome.images.isNotEmpty()) {
                    throw CodeModeToolException(
                        "Tool '${registered.descriptor.name}' returned image data, which is not supported inside codemode. " +
                            "Call '${registered.descriptor.name}' directly instead."
                    )
                }
                parseJsonOrText(unwrapEnvelope(outcome.content))
            }

            is ToolCallOutcome.Failure -> {
                val content = outcome.content?.takeIf { it.isNotBlank() }
                val decoded = content?.let { TextToolResultCodec.decode(it) }
                val failureText = decoded?.payload?.takeIf { it.isNotBlank() }
                    ?: decoded?.message?.takeIf { it.isNotBlank() }
                throw CodeModeToolException(failureText ?: content ?: outcome.message)
            }

            is ToolCallOutcome.Intercepted -> {
                if (outcome.isError) {
                    throw CodeModeToolException(outcome.content?.takeIf { it.isNotBlank() } ?: outcome.reason)
                }
                parseJsonOrText(unwrapEnvelope(outcome.content?.takeIf { it.isNotBlank() } ?: outcome.reason))
            }

            is ToolCallOutcome.Interrupted -> {
                throw CodeModeToolException(
                    outcome.content?.takeIf { it.isNotBlank() } ?: "Tool execution was interrupted."
                )
            }

            is ToolCallOutcome.Unknown -> {
                throw CodeModeToolException("Unknown tool '${registered.descriptor.name}'.")
            }
        }
    }

    private fun unwrapEnvelope(raw: String): String =
        TextToolResultCodec.decode(raw)?.payload ?: raw

    private fun parseJsonOrText(raw: String): JsonElement {
        val trimmed = raw.trim()
        if (trimmed.startsWith("{") || trimmed.startsWith("[")) {
            val parsed = runCatchingCancellable { Json.parseToJsonElement(trimmed) }.getOrNull()
            if (parsed is JsonObject || parsed is JsonArray) {
                return parsed
            }
        }
        return JsonPrimitive(raw)
    }
}
