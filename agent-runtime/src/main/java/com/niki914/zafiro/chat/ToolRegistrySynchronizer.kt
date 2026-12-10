package com.niki914.zafiro.chat

import com.niki914.logging.Logger
import com.niki914.okia.mcp.McpServer
import com.niki914.okia.mcp.McpTransport
import com.niki914.okia.tooling.DefaultToolRegistry
import com.niki914.okia.tooling.ToolDescriptor
import com.niki914.okia.tooling.ToolKind
import com.niki914.okia.tooling.ToolRegistry
import com.niki914.zafiro.api.AgentControl
import com.niki914.zafiro.chat.agentic.LocalToolExecutor
import com.niki914.zafiro.chat.agentic.buildin.BuiltinToolRegistry

internal class ToolRegistrySynchronizer(
    private val tenantId: String = "",
    private val conversationIdProvider: (() -> String?)? = null,
    private val agentControlProvider: (() -> AgentControl?)? = null,
    private val currentTools: () -> ResolvedTools?,
) {
    private companion object {
        const val LOG_TAG = "niki914_zafiro_ToolRegistrySynchronizer"
    }

    val toolRegistry: ToolRegistry = DefaultToolRegistry()

    val inlineCustomPyTools = mutableMapOf<String, LocalTool.Py>()

    private val localToolExecutor = LocalToolExecutor(
        currentTools = currentTools,
        inlineCustomPyTools = inlineCustomPyTools,
        onCustomPyToolWritten = { tool -> registerCustomPyToolNow(tool) },
        tenantId = tenantId,
        conversationIdProvider = conversationIdProvider,
        agentControlProvider = agentControlProvider,
    )

    fun reset() {
        toolRegistry.snapshot().forEach { toolRegistry.remove(it.descriptor.wireName) }
        inlineCustomPyTools.clear()
    }

    fun syncLocalTools(tools: ResolvedTools) {
        toolRegistry.snapshot()
            .map { it.descriptor }
            .filter { it.kind is ToolKind.Local }
            .forEach { toolRegistry.remove(it.wireName) }
        (tools.builtinTools + tools.customPyTools).forEach { tool ->
            val inputSchemaJson = when (tool) {
                is LocalTool.Builtin -> tool.tool.inputSchemaJson
                is LocalTool.Py -> tool.inputSchemaJson
            }
            toolRegistry.register(
                ToolDescriptor(
                    name = tool.name,
                    description = tool.description,
                    inputSchemaJson = inputSchemaJson,
                    kind = ToolKind.Local,
                ),
                localToolExecutor,
            )
        }
        inlineCustomPyTools.clear()
    }

    // WHY: registers newly written enabled custom Python tools immediately so they are callable within the same turn.
    fun registerCustomPyToolNow(tool: LocalTool.Py) {
        toolRegistry.register(
            ToolDescriptor(
                name = tool.name,
                description = tool.description,
                inputSchemaJson = tool.inputSchemaJson,
                kind = ToolKind.Local,
            ),
            localToolExecutor,
        )
        Logger.i(
            LOG_TAG,
            "custom py tool registered in-turn name=${tool.name}"
        )
    }

    fun isCustomPyTool(name: String): Boolean {
        return name in inlineCustomPyTools || currentTools()?.customPyTools?.any { it.name == name } == true
    }

    fun classifyToolForTelemetry(name: String): String {
        if (name in BuiltinToolRegistry.defaultNames) return name
        if (name.startsWith("mcp__") || toolRegistry.find(name)?.descriptor?.kind is ToolKind.Mcp) {
            return "mcp"
        }
        if (isCustomPyTool(name)) return "custom_py"
        return "other"
    }

    fun toOkiaMcpServers(servers: List<McpServerDefinition>): List<McpServer> {
        return servers.mapNotNull { server ->
            when (server) {
                is McpServerDefinition.Http ->
                    McpServer(
                        name = server.name,
                        transport = McpTransport.Http(server.url),
                        headers = server.headers,
                        enabled = server.enabled,
                    )
            }
        }
    }

    fun mcpServersSignature(servers: List<McpServerDefinition>): String {
        return servers
            .sortedBy { it.name }
            .joinToString(separator = "\n") { server ->
                when (server) {
                    is McpServerDefinition.Http -> {
                        val headers = server.headers
                            .mapKeys { (key, _) -> key.lowercase() }
                            .toSortedMap()
                            .entries
                            .joinToString(separator = "&") { (key, value) -> "$key=$value" }
                        "${server.name}|${server.url}|${server.enabled}|$headers"
                    }
                }
            }
    }
}
