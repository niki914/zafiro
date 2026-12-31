package com.niki914.zafiro.mcp.service

import android.util.Base64
import com.niki914.logging.Logger
import com.niki914.zafiro.api.util.runCatchingCancellable
import com.niki914.zafiro.chat.AndroidBuiltinTools
import com.niki914.zafiro.chat.LocalTool
import com.niki914.zafiro.chat.agentic.AgentTenantContext
import com.niki914.zafiro.chat.agentic.buildin.BuiltinTool
import com.niki914.zafiro.chat.agentic.buildin.BuiltinToolRegistry
import com.niki914.zafiro.chat.agentic.buildin.BuiltinToolRequest
import com.niki914.zafiro.chat.agentic.buildin.BuiltinToolResult
import com.niki914.zafiro.chat.agentic.buildin.RawJsonBuiltinTool
import com.niki914.zafiro.chat.agentic.buildin.TextToolResult
import com.niki914.zafiro.chat.agentic.python.CustomPyToolExecutor
import com.niki914.zafiro.chat.agentic.stream.ParsedToolResult
import com.niki914.zafiro.settings.model.RuntimeCustomPyTool
import com.niki914.zafiro.settings.model.RuntimeMcpServiceConfig
import io.modelcontextprotocol.kotlin.sdk.server.Server
import io.modelcontextprotocol.kotlin.sdk.server.ServerOptions
import io.modelcontextprotocol.kotlin.sdk.types.CallToolRequest
import io.modelcontextprotocol.kotlin.sdk.types.CallToolResult
import io.modelcontextprotocol.kotlin.sdk.types.ImageContent
import io.modelcontextprotocol.kotlin.sdk.types.Implementation
import io.modelcontextprotocol.kotlin.sdk.types.ServerCapabilities
import io.modelcontextprotocol.kotlin.sdk.types.TextContent
import io.modelcontextprotocol.kotlin.sdk.types.ToolSchema
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import java.io.File

class McpToolAdapter(
    private val builtinRegistry: BuiltinToolRegistry = AndroidBuiltinTools.registry(),
    private val tenantId: String = "mcp-host",
    private val customPyToolExecutor: CustomPyToolExecutor = CustomPyToolExecutor(),
) {
    private companion object {
        private const val LOG_TAG = "niki914_zafiro_McpToolAdapter"
    }

    fun buildServer(
        config: RuntimeMcpServiceConfig,
        customPyTools: List<RuntimeCustomPyTool> = emptyList(),
    ): Server {
        val server = Server(
            serverInfo = Implementation(
                name = "zafiro-mcp-server",
                version = "1.0.0",
            ),
            options = ServerOptions(
                capabilities = ServerCapabilities(
                    tools = ServerCapabilities.Tools(listChanged = false),
                ),
            ),
        )

        val exposedBuiltins = builtinRegistry.all().filter { tool ->
            !tool.name.startsWith("mcp__") &&
                    config.isToolExposed(tool.name)
        }
        val registeredNames = LinkedHashSet<String>(exposedBuiltins.size)

        for (tool in exposedBuiltins) {
            val schema = parseInputSchema(tool.inputSchemaJson)
            server.addTool(
                name = tool.name,
                description = tool.description,
                inputSchema = schema,
            ) { request: CallToolRequest ->
                executeTool(tool, request)
            }
            registeredNames.add(tool.name)
        }

        // WHY: builtin tools take precedence over custom Python tools on name collision to avoid duplicate registration conflicts.
        val exposedCustomPyTools = customPyTools.filter { tool ->
            tool.enabled &&
                    tool.name.isNotBlank() &&
                    !tool.name.startsWith("mcp__") &&
                    config.isToolExposed(tool.name) &&
                    registeredNames.add(tool.name)
        }

        Logger.i(
            LOG_TAG,
            "building MCP server with ${exposedBuiltins.size} builtin tools and ${exposedCustomPyTools.size} custom python tools",
        )

        for (tool in exposedCustomPyTools) {
            val pyTool = LocalTool.Py(
                name = tool.name,
                description = tool.description.ifBlank { "Python tool ${tool.name}." },
                code = tool.code,
                inputSchemaJson = tool.schemaJson.ifBlank { null },
                timeoutMs = tool.timeoutMs,
            )
            val schema = parseInputSchema(pyTool.inputSchemaJson)
            server.addTool(
                name = pyTool.name,
                description = pyTool.description,
                inputSchema = schema,
            ) { request: CallToolRequest ->
                executeCustomPyTool(pyTool, request)
            }
        }

        return server
    }

    private suspend fun executeTool(tool: BuiltinTool, request: CallToolRequest): CallToolResult =
        withContext(AgentTenantContext(tenantId)) {
            val argsJson = request.arguments?.toString() ?: "{}"
            Logger.i(LOG_TAG, "tool invoke start: ${tool.name} args=$argsJson")
            val startTime = System.currentTimeMillis()

            try {
                val req = BuiltinToolRequest(name = tool.name, argumentsJson = argsJson)
                val (output, isError) = if (tool is RawJsonBuiltinTool) {
                    val raw = tool.invokeRawJson(req)
                    val parsed = ParsedToolResult.decode(raw, tool.name)
                    val isFail = parsed.status == TextToolResult.Status.Failure
                    raw to isFail
                } else {
                    val result = tool.invoke(req)
                    if (!result.ok) {
                        result.toJsonString() to true
                    } else {
                        val imageContent = tryExtractImageContent(result)
                        if (imageContent != null) {
                            val durationMs = System.currentTimeMillis() - startTime
                            Logger.i(
                                LOG_TAG,
                                "tool invoke end: ${tool.name} ok=true image=true durationMs=$durationMs"
                            )
                            return@withContext CallToolResult(
                                content = listOf(
                                    imageContent,
                                    TextContent(text = result.message.ifBlank { "Image loaded" }),
                                ),
                                isError = false,
                            )
                        }
                        result.toJsonString() to false
                    }
                }

                val jsonText = ensureJson(output)
                val durationMs = System.currentTimeMillis() - startTime
                Logger.i(
                    LOG_TAG,
                    "tool invoke end: ${tool.name} isError=$isError durationMs=$durationMs"
                )
                CallToolResult(
                    content = listOf(TextContent(text = jsonText)),
                    isError = isError,
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                val durationMs = System.currentTimeMillis() - startTime
                Logger.e(
                    LOG_TAG,
                    "tool invoke exception: ${tool.name}: ${e.message} durationMs=$durationMs",
                    e
                )
                val errJson = JsonObject(
                    mapOf(
                        "ok" to JsonPrimitive(false),
                        "code" to JsonPrimitive("EXCEPTION"),
                        "message" to JsonPrimitive(e.message ?: "Tool execution exception"),
                    )
                ).toString()
                CallToolResult(
                    content = listOf(TextContent(text = errJson)),
                    isError = true,
                )
            }
        }

    private suspend fun executeCustomPyTool(
        tool: LocalTool.Py,
        request: CallToolRequest,
    ): CallToolResult = withContext(AgentTenantContext(tenantId)) {
        val argsJson = request.arguments?.toString() ?: "{}"
        Logger.i(LOG_TAG, "custom python tool invoke start: ${tool.name} args=$argsJson")
        val startTime = System.currentTimeMillis()

        runCatchingCancellable {
            val raw = customPyToolExecutor.execute(tool, argsJson)
            val isError = isCustomPyToolError(raw)
            val jsonText = ensureJson(raw)
            val durationMs = System.currentTimeMillis() - startTime
            Logger.i(
                LOG_TAG,
                "custom python tool invoke end: ${tool.name} isError=$isError durationMs=$durationMs",
            )
            CallToolResult(
                content = listOf(TextContent(text = jsonText)),
                isError = isError,
            )
        }.getOrElse { e ->
            val durationMs = System.currentTimeMillis() - startTime
            Logger.e(
                LOG_TAG,
                "custom python tool invoke exception: ${tool.name}: ${e.message} durationMs=$durationMs",
                e,
            )
            val errJson = JsonObject(
                mapOf(
                    "ok" to JsonPrimitive(false),
                    "code" to JsonPrimitive("EXCEPTION"),
                    "message" to JsonPrimitive(e.message ?: "Tool execution exception"),
                )
            ).toString()
            CallToolResult(
                content = listOf(TextContent(text = errJson)),
                isError = true,
            )
        }
    }

    private fun isCustomPyToolError(output: String): Boolean {
        val obj = runCatchingCancellable {
            Json.parseToJsonElement(output.trim()) as? JsonObject
        }.getOrNull() ?: return false
        return (obj["ok"] as? JsonPrimitive)?.booleanOrNull == false
    }

    private fun ensureJson(output: String): String {
        val trimmed = output.trim()
        val isLikelyJson = (trimmed.startsWith("{") && trimmed.endsWith("}")) ||
                (trimmed.startsWith("[") && trimmed.endsWith("]"))
        if (isLikelyJson) {
            val isValid = runCatching { Json.parseToJsonElement(trimmed) }.isSuccess
            if (isValid) {
                return trimmed
            }
        }
        return JsonObject(mapOf("raw" to JsonPrimitive(output))).toString()
    }

    private fun tryExtractImageContent(result: BuiltinToolResult): ImageContent? {
        val imageObj = result.data["image"] as? JsonObject ?: return null
        val path = (imageObj["path"] as? JsonPrimitive)?.contentOrNull ?: return null
        val mimeType = (imageObj["mime_type"] as? JsonPrimitive)?.contentOrNull ?: "image/png"
        val file = File(path)
        if (!file.exists() || !file.canRead()) return null
        return try {
            val bytes = file.readBytes()
            val base64 = Base64.encodeToString(bytes, Base64.NO_WRAP)
            ImageContent(data = base64, mimeType = mimeType)
        } catch (e: Exception) {
            Logger.w(LOG_TAG, "failed to read image file $path: ${e.message}")
            null
        }
    }

    private fun parseInputSchema(schemaJson: String?): ToolSchema {
        if (schemaJson.isNullOrBlank()) {
            return ToolSchema(properties = JsonObject(emptyMap()), required = emptyList())
        }
        return try {
            val jsonElement = Json.parseToJsonElement(schemaJson)
            val obj = jsonElement as? JsonObject ?: return ToolSchema()
            val schema = (obj["\$schema"] as? JsonPrimitive)?.contentOrNull
            val properties = obj["properties"] as? JsonObject
            val required =
                (obj["required"] as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull }
            val defs = obj["\$defs"] as? JsonObject
            ToolSchema(
                schema = schema,
                properties = properties,
                required = required,
                defs = defs,
            )
        } catch (e: Exception) {
            Logger.w(LOG_TAG, "failed to parse input schema: ${e.message}")
            ToolSchema(properties = JsonObject(emptyMap()), required = emptyList())
        }
    }
}
