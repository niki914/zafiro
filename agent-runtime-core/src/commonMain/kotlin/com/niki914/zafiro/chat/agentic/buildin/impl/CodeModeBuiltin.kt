package com.niki914.zafiro.chat.agentic.buildin.impl

import com.niki914.codemode.discovery.DiscoveryEngine
import com.niki914.okia.tooling.DefaultToolRegistry
import com.niki914.okia.tooling.ToolDescriptor
import com.niki914.okia.tooling.ToolKind
import com.niki914.zafiro.chat.CODEMODE_TOOL_NAME
import com.niki914.zafiro.chat.LocalTool
import com.niki914.zafiro.chat.ResolvedTools
import com.niki914.zafiro.chat.agentic.LocalToolExecutor
import com.niki914.zafiro.chat.agentic.buildin.BuiltinTool
import com.niki914.zafiro.chat.agentic.buildin.BuiltinToolRequest
import com.niki914.zafiro.chat.agentic.buildin.BuiltinToolsProvider
import com.niki914.zafiro.chat.agentic.buildin.TextResultBuiltinTool
import com.niki914.zafiro.chat.agentic.buildin.TextToolResult
import com.niki914.zafiro.chat.agentic.codemode.CodeModeOutputExporter
import com.niki914.zafiro.chat.agentic.codemode.CodeModeRuntime
import com.niki914.zafiro.chat.agentic.codemode.CodeModeSessionContext
import com.niki914.zafiro.service.findService
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

class CodeModeBuiltin(
    private val outputExporter: CodeModeOutputExporter? = null,
    private val standaloneToolsProvider: (() -> List<BuiltinTool>)? = null,
) : TextResultBuiltinTool() {

    override val name: String = NAME

    override val description: String = DiscoveryEngine.CODEMODE_DESCRIPTION
        .replace(", `image(dataUrlOrImageBlock)`", "")

    override val defaultEnabled: Boolean = true

    override val inputSchemaJson: String? get() = SCHEMA

    // WHY: standalone runtime lives on this instance (one MCP server rebuild = store reset, same as chat resetConversation); lift to server/session scope only if cross-rebuild persistence is needed.
    private val standaloneContext by lazy { buildStandaloneContext() }

    override suspend fun invokeText(request: BuiltinToolRequest): TextToolResult {
        val code = when (val parsed = parseCode(request.argumentsJson)) {
            is ParseResult.Success -> parsed.code
            is ParseResult.InvalidJson -> return TextToolResult.failure(
                code = "INVALID_ARGUMENTS_JSON",
                message = parsed.message,
            )

            ParseResult.MissingCode -> return TextToolResult.failure(
                code = "MISSING_CODE",
                message = "Field 'code' is required.",
            )
        }

        val sessionContext = currentCoroutineContext()[CodeModeSessionContext]
        if (sessionContext != null) {
            return sessionContext.runtime.execute(
                rawSource = code,
                toolRegistry = sessionContext.toolRegistry,
                isCustomPyTool = sessionContext.isCustomPyTool,
                outputExporter = outputExporter,
            )
        }

        return standaloneContext.runtime.execute(
            rawSource = code,
            toolRegistry = standaloneContext.toolRegistry,
            isCustomPyTool = standaloneContext.isCustomPyTool,
            outputExporter = outputExporter,
        )
    }

    private fun buildStandaloneContext(): CodeModeSessionContext {
        val resolvedTools = standaloneToolsProvider?.invoke()
            ?: findService<BuiltinToolsProvider>()?.tools().orEmpty()
        val builtins = resolvedTools
            .filter { it.name != NAME }
            .map { tool ->
                LocalTool.Builtin(
                    name = tool.name,
                    description = tool.description,
                    tool = tool,
                )
            }
        val resolved = ResolvedTools(builtinTools = builtins)
        val registry = DefaultToolRegistry()
        val executor = LocalToolExecutor(currentTools = { resolved })
        for (item in builtins) {
            registry.register(
                ToolDescriptor(
                    name = item.name,
                    description = item.description,
                    inputSchemaJson = item.tool.inputSchemaJson,
                    kind = ToolKind.Local,
                ),
                executor,
            )
        }
        return CodeModeSessionContext(
            runtime = CodeModeRuntime(),
            toolRegistry = registry,
            isCustomPyTool = { false },
        )
    }

    private fun parseCode(argumentsJson: String): ParseResult {
        val obj = try {
            Json.parseToJsonElement(argumentsJson.ifBlank { "{}" })
        } catch (e: SerializationException) {
            return ParseResult.InvalidJson("argumentsJson is not valid JSON.")
        } catch (e: IllegalArgumentException) {
            return ParseResult.InvalidJson("argumentsJson is not valid JSON.")
        }
        if (obj !is JsonObject) {
            return ParseResult.InvalidJson("argumentsJson must be a JSON object.")
        }
        val code = (obj["code"] as? JsonPrimitive)?.takeIf { it.isString }?.content
            ?.takeIf { it.isNotBlank() }
            ?: return ParseResult.MissingCode
        return ParseResult.Success(code)
    }

    private sealed interface ParseResult {
        data class Success(val code: String) : ParseResult
        data class InvalidJson(val message: String) : ParseResult
        data object MissingCode : ParseResult
    }

    companion object {
        const val NAME = CODEMODE_TOOL_NAME

        private const val SCHEMA = """
{
  "type": "object",
  "properties": {
    "code": {
      "type": "string",
      "description": "JavaScript body of an async function to execute in the QuickJS sandbox."
    },
    "ui_intent": {
      "type": "string"
    }
  },
  "required": ["code"]
}
        """
    }
}
